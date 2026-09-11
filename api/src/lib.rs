pub mod auth;
pub mod config;
pub mod db;
pub mod error;
pub mod images;
pub mod inventories;
pub mod items;
pub mod metrics;
pub mod openapi;
pub mod tasks;
pub mod validate;

/// Re-exported so the integration tests, a separate crate, can build image fixtures against the
/// exact version the API decodes with.
pub use image;

use axum::body::{Body, Bytes, HttpBody};
use axum::extract::{Request, State};
use axum::http::header;
use axum::middleware::Next;
use axum::response::Response;
use axum::routing::get;
use axum::{Json, Router};
use http_body::{Frame, SizeHint};
use serde_json::{Value, json};
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::task::{Context, Poll};
use std::time::Duration;
use tower::ServiceBuilder;
use tower_http::request_id::{MakeRequestUuid, PropagateRequestIdLayer, SetRequestIdLayer};
use tower_http::trace::TraceLayer;
use utoipa::OpenApi;
use utoipa_axum::router::OpenApiRouter;
use utoipa_swagger_ui::SwaggerUi;

use crate::error::AppError;

#[derive(Clone)]
pub struct AppState {
    pub pool: sqlx::PgPool,
    pub config: Arc<config::Config>,
}

/// Builds the application router and the OpenAPI document that describes it.
///
/// The operational routes are deliberately outside the document: `/healthz`, `/readyz`,
/// `/metrics`, `/docs` and `/openapi.json` are registered on the plain axum router, below the
/// split, so only the `/api/v1` surface is described.
pub fn build(state: AppState) -> (Router, utoipa::openapi::OpenApi) {
    // Before the first request: the recorder has to be the global one by the time `track` records
    // anything, and every metric emitted before it is installed is dropped.
    metrics::install();
    let (api, openapi) = OpenApiRouter::with_openapi(openapi::ApiDoc::openapi())
        .nest("/api/v1", api_routes())
        .split_for_parts();

    let docs_enabled = state.config.docs;
    let mut app = api
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .route("/metrics", get(metrics::render));
    if docs_enabled {
        app = app.merge(SwaggerUi::new("/docs").url("/openapi.json", openapi.clone()));
    }
    let app = app
        .fallback(fallback)
        // Answers a wrong method like an unknown path: spec section 11 has no 405 row. Keep this
        // after every `route` call — it only reaches the routes registered before it.
        .method_not_allowed_fallback(fallback)
        .layer(
            ServiceBuilder::new()
                .layer(SetRequestIdLayer::x_request_id(MakeRequestUuid))
                .layer(PropagateRequestIdLayer::x_request_id())
                .layer(TraceLayer::new_for_http().make_span_with(|req: &Request| {
                    let request_id = req
                        .headers()
                        .get("x-request-id")
                        .and_then(|v| v.to_str().ok())
                        .unwrap_or_default();
                    tracing::info_span!(
                        "request",
                        method = %req.method(),
                        path = %req.uri().path(),
                        request_id = %request_id,
                        user_id = tracing::field::Empty,
                    )
                }))
                .layer(axum::middleware::from_fn(error::error_finalizer))
                // Below the finalizer, so the status it counts is the one the client sees.
                .layer(axum::middleware::from_fn(metrics::track))
                // Innermost, so the body it hands down is the one every route and extractor sees
                // and the flag it reads afterwards reflects what they did with it.
                .layer(axum::middleware::from_fn(close_on_unread_body)),
        )
        .with_state(state);

    (app, openapi)
}

/// Says `Connection: close` when the request carried a body nothing read to the end.
///
/// An extractor that rejects never touches the body: the auth extractor answers 401 and the
/// fallback answers 404 with the body still in the socket. hyper cannot reuse a connection whose
/// request was not consumed, so it closes -- and it sends no `Connection: close` on the response
/// that did it. A client with a connection pool therefore gets a correct answer, keeps the
/// connection, and dies on the *next* request with "remote end closed connection without
/// response". Measured against a real listener on this branch: a 401 answered with up to 16 KiB
/// unread leaves the connection usable, and from 64 KiB up the next request on it fails.
///
/// So tell the truth instead of forcing the read. RFC 9110 section 7.6.1 exists for exactly this:
/// the header announces that this connection ends with this response, and a client that honours
/// it never puts the socket back in its pool and never sees the spurious failure. Draining
/// instead would mean buffering every unauthenticated body before anything checks a credential,
/// which is a memory denial of service against a pod with a fixed limit; this costs one atomic
/// flag and no allocation.
///
/// The test is the request body, not the method and not the status. A request that arrives
/// already at end of stream is passed through untouched -- which is every GET, HEAD and DELETE
/// that carries no body, but a GET that does carry one is wrapped like anything else and can be
/// marked. A 2xx can be marked too, if a handler answered without reading what it was sent.
async fn close_on_unread_body(req: Request, next: Next) -> Response {
    let (parts, body) = req.into_parts();
    if body.is_end_stream() {
        return next.run(Request::from_parts(parts, body)).await;
    }
    let read_to_end = Arc::new(AtomicBool::new(false));
    let watched = Body::new(WatchedBody {
        inner: body,
        read_to_end: Arc::clone(&read_to_end),
    });
    let mut res = next.run(Request::from_parts(parts, watched)).await;
    if !read_to_end.load(Ordering::SeqCst) {
        res.headers_mut().insert(
            header::CONNECTION,
            header::HeaderValue::from_static("close"),
        );
    }
    res
}

/// A request body that records reaching its end, and otherwise delegates everything.
///
/// Nothing is buffered and nothing is copied: a handler polls the same frames it would have
/// polled, and the only addition is a flag set once the stream is exhausted. `is_end_stream`
/// sets it too, because a body that reports the end has nothing left in the socket whether or
/// not anybody polls again for the `None`.
struct WatchedBody {
    inner: Body,
    read_to_end: Arc<AtomicBool>,
}

impl HttpBody for WatchedBody {
    type Data = Bytes;
    type Error = axum::Error;

    fn poll_frame(
        self: Pin<&mut Self>,
        cx: &mut Context<'_>,
    ) -> Poll<Option<Result<Frame<Self::Data>, Self::Error>>> {
        // `axum::body::Body` boxes a pinned body, so it is `Unpin` and so is this wrapper.
        let this = self.get_mut();
        let polled = Pin::new(&mut this.inner).poll_frame(cx);
        if matches!(polled, Poll::Ready(None)) || this.inner.is_end_stream() {
            this.read_to_end.store(true, Ordering::SeqCst);
        }
        polled
    }

    fn is_end_stream(&self) -> bool {
        let end = self.inner.is_end_stream();
        if end {
            self.read_to_end.store(true, Ordering::SeqCst);
        }
        end
    }

    fn size_hint(&self) -> SizeHint {
        self.inner.size_hint()
    }
}

pub fn router(state: AppState) -> Router {
    build(state).0
}

fn api_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .merge(auth::routes())
        .merge(inventories::routes())
        .merge(items::routes())
        .merge(images::routes())
        .merge(items::user_routes())
}

async fn healthz() -> Json<Value> {
    Json(json!({ "status": "ok" }))
}

/// Liveness says the process is up; readiness says the database answers. A probe that hangs is
/// as bad as one that fails, so the query is bounded and a timeout is reported as unavailable.
async fn readyz(State(state): State<AppState>) -> Result<Json<Value>, AppError> {
    let probe = sqlx::query("select 1").execute(&state.pool);
    match tokio::time::timeout(Duration::from_secs(2), probe).await {
        Ok(Ok(_)) => Ok(Json(json!({ "status": "ready" }))),
        Ok(Err(e)) => {
            tracing::warn!(error = %e, "readiness probe failed");
            Err(AppError::Unavailable)
        }
        Err(_) => {
            tracing::warn!("readiness probe timed out");
            Err(AppError::Unavailable)
        }
    }
}

async fn fallback() -> AppError {
    AppError::NotFound("route")
}

/// The version the binary reports: `TALDRO_VERSION` set at build time by CI, else the crate version.
pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or(env!("CARGO_PKG_VERSION"))
}

#[cfg(test)]
mod version_tests {
    #[test]
    fn version_is_never_empty() {
        assert!(!super::version().is_empty());
    }
}
