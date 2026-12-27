pub mod ai;
pub mod auth;
pub mod backup;
pub mod capacity;
pub mod config;
pub mod db;
pub mod demo;
pub mod error;
pub mod health_probe;
pub mod images;
pub mod inventories;
pub mod items;
pub mod labels;
pub mod mail;
pub mod metrics;
pub mod openapi;
pub mod panic;
pub mod printing;
pub mod receipts;
pub mod reminders;
pub mod search;
pub mod tasks;
pub mod tls;
pub mod validate;

/// Re-exported so the integration tests, a separate crate, can build image fixtures against the
/// exact version the API decodes with.
pub use image;

use axum::body::{Body, Bytes, HttpBody};
use axum::extract::{DefaultBodyLimit, Request, State};
use axum::http::{Method, header};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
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
use tower_http::catch_panic::CatchPanicLayer;
use tower_http::compression::predicate::{NotForContentType, Predicate};
use tower_http::compression::{CompressionLayer, DefaultPredicate};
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
    /// The process-wide memory budget every argon2 operation and image decode draws from. One per
    /// process: every clone of the state shares it.
    pub budget: capacity::Budget,
    /// What sends mail, or `None` when `TALDRO_SMTP_HOST` is unset and every mail feature is off.
    /// Always present together with `config.mail`; `mail()` hands out the pair.
    pub mailer: Option<Arc<dyn mail::Mailer>>,
    /// The per-IP limiter of the mail-triggering routes. Process-wide, like the budget: every
    /// clone shares it.
    pub ip_limiter: mail::limit::IpLimiter,
    /// `TALDRO_SIGNUP_IP_LIMIT`: registrations per client network on an open server, whether or
    /// not mail is on. Consulted only in `open` mode (`auth::handlers::register`).
    pub signup_limiter: mail::limit::IpLimiter,
    /// What drafts from a photo, or `None` when `TALDRO_AI_PROVIDER` is unset and every AI
    /// feature is off. Always present together with `config.ai`; `ai()` hands out the pair.
    pub ai: Option<Arc<dyn ai::provider::AiProvider>>,
    /// One per process, shared by every clone of the state: the per-user brake on AI drafts.
    pub ai_limiter: Arc<ai::limit::UserLimiter>,
    /// The same brake for questions, and deliberately its own: a person asking where the drill is
    /// has not spent the photograph they are about to take, and one shared counter would let a
    /// chat window lock the camera button.
    pub ai_ask_limiter: Arc<ai::limit::UserLimiter>,
    /// Confirm, cancel and undo of AI proposals (#460): free, and braked on their own so a loop
    /// of them cannot become a write storm.
    pub ai_action_limiter: Arc<ai::limit::UserLimiter>,
    /// What keeps `item_embeddings` current, or `None` when `TALDRO_EMBEDDINGS=off` and this
    /// server neither computes nor uses vectors. Unlike `ai`, it is not paired with a
    /// configuration field: `config.embeddings` says whether an operator asked for embeddings and
    /// this says whether a model was loaded, and only the second decides whether an item write
    /// enqueues anything.
    pub embeddings: Option<Arc<ai::embed::store::Embeddings>>,
    /// One import at a time in this process. Not a limiter but a gate: the spool is up to
    /// [`inventories::import::MAX_IMPORT_BYTES`] of the pod's `/tmp`, and the rebuild behind it
    /// pegs a worker for as long as it runs.
    pub import_slots: inventories::import::Slots,
    /// How many import bodies are being read, or held, at once
    /// ([`inventories::import::UPLOAD_SLOTS`]). Taken before the body, held to the end.
    pub import_uploads: inventories::import::UploadSlots,
    /// How many CSV dry runs read and plan at once ([`inventories::import::sheet::DRY_RUN_SLOTS`]).
    pub csv_dry_runs: inventories::import::sheet::DryRuns,
    /// How many exports stream at once in this process ([`inventories::export::SLOTS`]). Shared by
    /// every clone of the state, so a test holds the one gate the route takes from.
    pub export_slots: inventories::export::Slots,
    /// The mail a handler started without waiting for it -- `POST /auth/forgot` and nothing else
    /// today. Shared by every clone of the state, so a test holds the one list the server fills.
    pub mail_tasks: mail::Background,
    /// Wrong pairing codes per address (label printers plan, decided question 14): its own
    /// limiter, so a wrong code typed twice never costs anything else its quota.
    pub pairing_limiter: mail::limit::IpLimiter,
    /// `POST /auth/login` per network ([`config::IpLimit::LOGIN_NETWORK`]), hit before argon2.
    pub login_network_limiter: mail::limit::IpLimiter,
    /// `POST /auth/login` per email ([`config::IpLimit::LOGIN_EMAIL`]), hit before argon2 and
    /// refunded when the password was right.
    pub login_email_limiter: mail::limit::IpLimiter,
    /// Wakes a print agent's long-poll when a job for it is made (label printers plan, decided
    /// question 4). Shared by every clone of the state.
    pub print_wake: printing::wake::Wake,
    /// `POST /me/reminders/test`, five a minute per account: each one is up to three outbound
    /// requests to addresses the account chose.
    pub reminder_test_limiter: Arc<ai::limit::UserLimiter>,
}

impl AppState {
    /// The state a real process runs on: SMTP when the configuration says so, and the embedding
    /// model when `TALDRO_EMBEDDINGS=on`.
    ///
    /// Fallible, because a configuration that names a relay whose transport cannot be built is a
    /// process that would boot, look healthy, and answer 503 to every password reset — and because
    /// a server that started without the model it was told to load and answered every search from
    /// word matches alone would be a server that silently lost a feature.
    pub fn new(pool: sqlx::PgPool, config: config::Config) -> anyhow::Result<AppState> {
        let embeddings = if config.embeddings {
            let embedder = Arc::new(ai::embed::bert::BertEmbedder::load(&config.embeddings_dir)?)
                as Arc<dyn ai::embed::Embedder>;
            Some(ai::embed::store::Embeddings::new(pool.clone(), embedder))
        } else {
            tracing::info!("TALDRO_EMBEDDINGS=off: search by meaning is disabled");
            None
        };
        AppState::assemble(pool, config, embeddings)
    }

    /// [`AppState::new`] without the embedding model: what `taldro openapi` and every integration
    /// test build.
    ///
    /// The 467 MB of weights exist only inside the container image, so a state that loaded them
    /// here would make the document generator and the whole test suite depend on a file neither
    /// has. `Config::for_tests` has embeddings OFF for the same reason. A test that wants the
    /// store hands in a fake embedder itself, through [`AppState::with_parts`].
    pub fn without_embeddings(
        pool: sqlx::PgPool,
        config: config::Config,
    ) -> anyhow::Result<AppState> {
        AppState::assemble(pool, config, None)
    }

    /// The mailer and the provider the configuration names, plus an embedding store the caller has
    /// already decided about.
    fn assemble(
        pool: sqlx::PgPool,
        config: config::Config,
        embeddings: Option<Arc<ai::embed::store::Embeddings>>,
    ) -> anyhow::Result<AppState> {
        let mailer = match &config.mail {
            Some(mail) => {
                Some(Arc::new(mail::smtp::SmtpMailer::new(mail)?) as Arc<dyn mail::Mailer>)
            }
            None => None,
        };
        let ai = match &config.ai {
            Some(cfg) => Some(ai::provider::build(cfg)?),
            None => None,
        };
        Ok(AppState::with_parts(pool, config, mailer, ai, embeddings))
    }

    /// The state with a mailer of the caller's choosing and no AI: what the mail tests build.
    pub fn with_mailer(
        pool: sqlx::PgPool,
        config: config::Config,
        mailer: Option<Arc<dyn mail::Mailer>>,
    ) -> AppState {
        AppState::with_parts(pool, config, mailer, None, None)
    }

    /// Every optional part, chosen by the caller. One constructor with five arguments rather than
    /// eight constructors with two: the tests need mail without AI, AI without mail, AI with an
    /// embedding store, and none of the three, and a constructor per combination is a
    /// combinatorial pile nobody keeps in step.
    pub fn with_parts(
        pool: sqlx::PgPool,
        config: config::Config,
        mailer: Option<Arc<dyn mail::Mailer>>,
        ai: Option<Arc<dyn ai::provider::AiProvider>>,
        embeddings: Option<Arc<ai::embed::store::Embeddings>>,
    ) -> AppState {
        let budget = capacity::Budget::new(capacity::BLOCKING_BUDGET_MIB, config.blocking_wait);
        let ip_limiter = mail::limit::IpLimiter::new(
            config
                .mail
                .as_ref()
                .map(|m| m.ip_limit)
                .unwrap_or(config::IpLimit::UNLIMITED),
        );
        // Sized from the configuration it was built with. A limiter on a server with no provider
        // is never consulted, so 1 is the honest value for "not in use".
        let ai_limiter = Arc::new(ai::limit::UserLimiter::new(
            config.ai.as_ref().map_or(1, |a| a.drafts_per_min),
        ));
        let ai_ask_limiter = Arc::new(ai::limit::UserLimiter::new(
            config.ai.as_ref().map_or(1, |a| a.asks_per_min),
        ));
        // Undo takes from it before looking at the AI configuration, so a server with no provider
        // keeps the default rather than the "not in use" 1 above.
        let ai_action_limiter = Arc::new(ai::limit::UserLimiter::new(
            config
                .ai
                .as_ref()
                .map_or(ai::actions::ACTIONS_PER_MIN, |a| a.actions_per_min),
        ));
        let signup_limiter = mail::limit::IpLimiter::new(config.signup_ip_limit);
        let pairing_limiter = mail::limit::IpLimiter::new(config::IpLimit {
            count: printing::pairing::ATTEMPTS,
            window: printing::pairing::ATTEMPT_WINDOW,
        });
        AppState {
            pool,
            config: Arc::new(config),
            budget,
            mailer,
            ip_limiter,
            signup_limiter,
            ai,
            ai_limiter,
            ai_ask_limiter,
            ai_action_limiter,
            embeddings,
            import_slots: inventories::import::Slots::new(),
            import_uploads: inventories::import::UploadSlots::default(),
            csv_dry_runs: inventories::import::sheet::DryRuns::new(),
            export_slots: inventories::export::Slots::new(),
            mail_tasks: mail::Background::default(),
            pairing_limiter,
            login_network_limiter: mail::limit::IpLimiter::new(config::IpLimit::LOGIN_NETWORK),
            login_email_limiter: mail::limit::IpLimiter::new(config::IpLimit::LOGIN_EMAIL),
            print_wake: printing::wake::Wake::default(),
            reminder_test_limiter: Arc::new(ai::limit::UserLimiter::new(5)),
        }
    }

    /// The mail configuration and the mailer, together or not at all.
    ///
    /// Both halves, not just the configuration: a handler asking this is about to send something,
    /// and a configuration with no transport behind it would have it build a token for a mail that
    /// can never leave. Every mail-sending route starts with this and answers
    /// [`error::AppError::EmailDisabled`] on `None`.
    pub fn mail(&self) -> Option<(&config::MailConfig, &Arc<dyn mail::Mailer>)> {
        self.config.mail.as_ref().zip(self.mailer.as_ref())
    }

    /// The AI configuration and the provider, together or not at all -- the same pairing `mail()`
    /// makes, and for the same reason: a handler asking this is about to spend money, and a
    /// configuration with no provider behind it would let it reserve an action for a call that
    /// can never leave. Every AI route starts here and answers [`error::AppError::AiDisabled`]
    /// on `None`.
    pub fn ai(&self) -> Option<(&config::AiConfig, &Arc<dyn ai::provider::AiProvider>)> {
        self.config.ai.as_ref().zip(self.ai.as_ref())
    }
}

/// Builds the application router and the OpenAPI document that describes it.
///
/// The operational routes are deliberately outside the document: `/healthz`, `/readyz`, `/docs`
/// and `/openapi.json` are registered on the plain axum router, below the split, so only the
/// `/api/v1` surface is described. `/metrics` is on the metrics listener ([`metrics::router`]).
pub fn build(state: AppState) -> (Router, utoipa::openapi::OpenApi) {
    // Before the first request: the recorder has to be the global one by the time `track` records
    // anything, and every metric emitted before it is installed is dropped.
    metrics::install();
    panic::register_counter();
    let (api, openapi) = OpenApiRouter::with_openapi(openapi::ApiDoc::openapi())
        .nest(
            "/api/v1",
            // The demo's refusals (demo spec D7). A route layer, so it sees the matched route and
            // runs before every extractor; off demo it passes everything on.
            api_routes(state.config.body_limit()).route_layer(
                axum::middleware::from_fn_with_state(state.clone(), demo::block::refuse_blocked),
            ),
        )
        .split_for_parts();

    let docs_enabled = state.config.docs;
    // No `/metrics` here: it is served on the metrics listener alone (`TALDRO_METRICS_BIND`).
    // The public listener used to answer a caller with no proxy header, which on a self-hosted
    // API published on its own port was anybody (security review 2026-12-25).
    let mut app = api
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz));
    if state.config.test_routes {
        app = app
            .route("/__slow", get(slow))
            .route("/__panic", get(panicking));
    }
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
                .layer(
                    TraceLayer::new_for_http()
                        .make_span_with(|req: &Request| {
                            let request_id = req
                                .headers()
                                .get("x-request-id")
                                .and_then(|v| v.to_str().ok())
                                .unwrap_or_default();
                            // The route template, not the path: `/api/v1/items/{id}` is one
                            // series in a log aggregator, while the path makes one per item.
                            let route = req
                                .extensions()
                                .get::<axum::extract::MatchedPath>()
                                .map(|p| p.as_str().to_owned())
                                .unwrap_or_else(|| req.uri().path().to_owned());
                            tracing::info_span!(
                                "request",
                                method = %req.method(),
                                route = %route,
                                request_id = %request_id,
                                user_id = tracing::field::Empty,
                            )
                        })
                        .on_response(AccessLog),
                )
                // Compresses responses only. Its default predicate skips anything under 32 bytes
                // and every `image/*` body, which is why an item photo is served as it is stored.
                //
                // Above `error_finalizer`, deliberately. Spec section 12 compresses every response
                // the client accepts it on except image bytes, and an error document is not that
                // exception -- but below the finalizer this layer would never see one: a failure
                // arrives there as an empty body plus an `ErrorPayload` extension, which the size
                // predicate skips, and the JSON the finalizer builds from that extension is above
                // it. The finalizer's header allowlist is what makes this order safe: a
                // `content-encoding` set below it would describe the body it threw away, and the
                // allowlist drops it. Set above, it describes the body that is actually sent.
                //
                // The default predicate plus one exemption, for the same reason it already exempts
                // images: an export is a zip, whose entries are deflated or are already-compressed
                // photographs, so gzipping it spends CPU on a body that cannot shrink -- and does
                // it while streaming, on every chunk, for as long as the download lasts.
                .layer(CompressionLayer::new().compress_when(
                    DefaultPredicate::new().and(NotForContentType::const_new("application/zip")),
                ))
                .layer(axum::middleware::from_fn(error::error_finalizer))
                // Below the finalizer, so the status it counts is the one the client sees.
                .layer(axum::middleware::from_fn(metrics::track))
                // Below the finalizer and the counter, so a panic anywhere beneath -- a handler, an
                // extractor, the layers under this one -- is answered as a 500 in the shared shape
                // and counted as one, instead of hyper dropping the connection with no response
                // and nothing above ever seeing a status. `panic.rs` has the rest.
                .layer(CatchPanicLayer::custom(panic::respond))
                // Below both, so a timed-out request is counted as the 408 it answers and that
                // 408 is rendered in the shared error shape.
                .layer(axum::middleware::from_fn_with_state(
                    state.clone(),
                    timeout_layer,
                ))
                // The default request limit, small: nothing enforces it by itself, it puts the
                // limit in the request extensions and the body extractors apply it, which is what
                // turns an oversized body into the `BytesRejection` mapped to 413. The two routes
                // that carry an image raise it to `body_limit()` for themselves (see
                // `items::routes`); every other route keeps this small cap, so a flood of
                // large-body requests -- anonymous on the auth routes especially -- cannot buffer
                // past the pod's memory limit. An inner per-route limit overrides this outer one.
                .layer(DefaultBodyLimit::max(config::SMALL_BODY_LIMIT))
                // Innermost, so the body it hands down is the one every route and extractor sees
                // and the flag it reads afterwards reflects what they did with it. Below the body
                // limit in particular: a body the limit cut short was not read to the end, and
                // this is what says so on the response.
                .layer(axum::middleware::from_fn(close_on_unread_body)),
        )
        .with_state(state);

    (app, openapi)
}

/// One line per response, at the level the deployed filter passes.
///
/// `TraceLayer`'s own response hook emits at DEBUG and the pod's filter is `info`, so before this
/// the only request that left any trace at all was one that failed: `AppError::into_response` logs
/// the `Internal` variant, `From<sqlx::Error>` logs the 503s, and the timeout layer logs the 408s.
/// Everything else -- every 2xx, every 4xx, every request a capacity event is actually made of --
/// produced nothing, and an operator had the metrics and no way to get from a spike in them to
/// which caller or which route caused it.
///
/// Only the status and the latency: `make_span_with` above puts the method, the route template and
/// the request id on the surrounding span, tower-http enters that span before calling this, and the
/// JSON formatter writes its fields onto every event inside it. Repeating them here would double
/// them in the line.
///
/// The latency is milliseconds as a float rather than `as_millis`, which would report `0` for
/// every request this API is fast at, and rather than `Duration`'s own `Debug` ("1.23ms"), which a
/// log aggregator cannot sum.
#[derive(Clone, Copy)]
struct AccessLog;

impl<B> tower_http::trace::OnResponse<B> for AccessLog {
    fn on_response(self, res: &Response<B>, latency: Duration, _span: &tracing::Span) {
        tracing::info!(
            status = res.status().as_u16(),
            latency_ms = latency.as_secs_f64() * 1e3,
            "response"
        );
    }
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

/// Answers 408 rather than letting a request hang forever. Inside `error_finalizer`, so the
/// `AppError::Timeout` it produces is rendered in the shared error shape; the handler's future is
/// dropped, which cancels it and releases whatever it held.
///
/// The 408 announces the close, as RFC 9110 section 15.5.9 asks it to. It has to: dropping the
/// handler abandons whatever it was reading, so the rest of the request body is left in the
/// socket and hyper cannot reuse the connection -- the failure mode `close_on_unread_body`
/// exists for. That layer cannot report it here, because it runs below this one and is dropped
/// along with the handler, so this is the only place that can. `error_finalizer` carries the
/// header across the body it builds.
///
/// Hand-rolled rather than `tower_http::timeout::TimeoutLayer` (whose feature is therefore not
/// enabled) because that layer takes its `Duration` when the router is built and answers a bare
/// 408 with no body: this one reads the duration from `AppState`, so a test can vary it, and it
/// sets the `Connection: close` header above, which a `Layer` cannot do.
/// How long this request may take. Every route gets the configured deadline; the one import route
/// gets its own, because it rebuilds a whole inventory behind a 12 MiB body.
///
/// Keyed on the method and the exact path rather than on a matched route, because this layer runs
/// above the router and there is no match yet. `inventories::import::IMPORT_PATH` is the one
/// string that says so, and `the_import_path_constant_is_the_route_the_document_publishes` ties
/// it to what the router serves and the document publishes.
///
/// The three routes that call the provider derive theirs from `ai_timeout` (`TALDRO_AI_TIMEOUT`,
/// [`crate::config::DEFAULT_AI_TIMEOUT`] when no provider is configured), so the provider's own
/// timeout always fires first and a slow model is a 502 with a settled ledger row, never a 408
/// with none (#379): `ai/draft` and `ai/ask` get [`AI_ROUTE_MARGIN`] over it, `ai/find`
/// [`FIND_MARGIN`], because its budget also holds the search after the call. Never less than
/// `configured`. At the default 25 s that is the plain 30 s and find's 40 s, as before.
///
/// `ai_budget` is what draft, ask and find measure from instead of `ai_timeout`: the provider's
/// whole budget for one call ([`crate::config::AiConfig::provider_budget`]), twice the timeout on
/// a local host whose first call after idle is retried once. The receipt call is never retried,
/// so its route keeps `ai_timeout`.
pub fn deadline_for(
    method: &Method,
    path: &str,
    configured: Duration,
    ai_timeout: Duration,
    ai_budget: Duration,
) -> Duration {
    if method == Method::POST
        && (path == crate::inventories::import::IMPORT_PATH
            || path == crate::inventories::import::sheet::CSV_IMPORT_PATH)
    {
        crate::inventories::import::IMPORT_TIMEOUT
    } else if method == Method::POST && is_ai_path(path, "find") {
        configured.max(ai_budget + FIND_MARGIN)
    } else if method == Method::POST && (is_ai_path(path, "draft") || is_ai_path(path, "ask")) {
        configured.max(ai_budget + AI_ROUTE_MARGIN)
    } else if method == Method::POST && is_ai_path(path, "receipt") {
        configured.max(crate::config::receipt_timeout(ai_timeout) + RECEIPT_MARGIN)
    } else if method == Method::GET && path == crate::printing::agent::NEXT_JOB_PATH {
        // The print agent's long-poll holds up to 25 s by design (label printers plan).
        configured + crate::printing::agent::LONG_POLL_EXTRA
    } else {
        configured
    }
}

/// What `ai/draft` and `ai/ask` get over the provider's timeout: the photograph's decode, the
/// retrieval before an answer and the writes after it.
pub const AI_ROUTE_MARGIN: Duration = Duration::from_secs(5);

/// What `ai/find` gets over the provider's timeout: a slow upload of the photograph and the
/// search after the call. At the default 25 s that is 40 s, under the UI proxy's 45 s for the same
/// route (`ui/server/src/proxy.rs`, `AI_PROXY_MARGIN`, 20 s over the same variable), so the API
/// still writes the answer a browser sees rather than the proxy deciding it with a 504.
pub const FIND_MARGIN: Duration = Duration::from_secs(15);

/// What `ai/receipt` gets over its provider call ([`crate::config::receipt_timeout`]): a PDF's
/// text extraction (bounded at 5 s) before the call and the duplicate check after it. 70 s at the
/// default 25 s, under the UI proxy's 75 s for the same route (`RECEIPT_PROXY_MARGIN`).
pub const RECEIPT_MARGIN: Duration = Duration::from_secs(10);

/// `/api/v1/inventories/<one segment>/ai/<route>`, and nothing longer or shorter.
fn is_ai_path(path: &str, route: &str) -> bool {
    path.strip_prefix("/api/v1/inventories/")
        .and_then(|rest| rest.strip_suffix(route))
        .and_then(|rest| rest.strip_suffix("/ai/"))
        .is_some_and(|inv| !inv.is_empty() && !inv.contains('/'))
}

/// `TALDRO_AI_TIMEOUT` and the provider's whole budget for one call, its one retry included
/// (`AiConfig::provider_budget`), so the outer layer never cuts a retry off. The default timeout
/// for both when no provider is configured.
fn ai_deadline_inputs(config: &crate::config::Config) -> (Duration, Duration) {
    config.ai.as_ref().map_or(
        (
            crate::config::DEFAULT_AI_TIMEOUT,
            crate::config::DEFAULT_AI_TIMEOUT,
        ),
        |ai| (ai.timeout, ai.provider_budget()),
    )
}

async fn timeout_layer(State(state): State<AppState>, req: Request, next: Next) -> Response {
    let (ai_timeout, ai_budget) = ai_deadline_inputs(&state.config);
    let deadline = deadline_for(
        req.method(),
        req.uri().path(),
        state.config.request_timeout,
        ai_timeout,
        ai_budget,
    );
    match tokio::time::timeout(deadline, next.run(req)).await {
        Ok(res) => res,
        Err(_) => {
            // The only line that says a request was cut off. `AppError::into_response` logs the
            // `Internal` variant and nothing else, and `TraceLayer`'s response hook emits at
            // DEBUG while the deployed filter is `info`, so without this the backstop against a
            // hung handler fires in silence: the Prometheus counter ticks and no log says which
            // route hung. Route, method and request id are already fields of the surrounding
            // span, so only the deadline is added here.
            tracing::warn!(
                timeout_ms = deadline.as_millis(),
                "request timed out; the handler was dropped"
            );
            let mut res = AppError::Timeout.into_response();
            res.headers_mut().insert(
                header::CONNECTION,
                header::HeaderValue::from_static("close"),
            );
            res
        }
    }
}

/// Mounted only when `Config::test_routes` is set, which is only in `Config::for_tests`. It
/// sleeps past the configured timeout whatever that timeout is, so a test can assert what the
/// timeout layer answers without a handler that is slow by accident. The sleep never finishes:
/// the layer drops this future at the deadline, so the test costs the timeout, not the sleep.
async fn slow(State(state): State<AppState>) -> &'static str {
    // Far past the timeout, not merely twice it: `Timeout` polls the inner future before its
    // deadline, so on a starved runner a scheduling stall longer than the sleep let this handler
    // finish first and the 408 test saw a 200. The layer drops the future at the deadline, so the
    // test still costs one timeout, never the sleep.
    tokio::time::sleep(state.config.request_timeout + std::time::Duration::from_secs(60)).await;
    "done"
}

/// Mounted only with `Config::test_routes`, like `slow`: a handler that panics, so a test can
/// assert what `CatchPanicLayer` answers. The message is formatted on purpose -- it carries a
/// marker the test checks never reaches the log (see `panic::loggable_message`).
async fn panicking() -> &'static str {
    let marker = "secret-from-the-request";
    panic!("handler panicked while holding {marker}")
}

pub fn router(state: AppState) -> Router {
    build(state).0
}

fn api_routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .merge(auth::routes())
        .merge(inventories::routes())
        .merge(items::routes(image_body_limit))
        .merge(images::routes())
        .merge(items::user_routes())
        .merge(ai::routes(image_body_limit))
        .merge(ai::text_routes())
        .merge(ai::user_routes())
        .merge(receipts::routes(image_body_limit))
        .merge(printing::routes())
        .merge(demo::routes())
        .merge(backup::routes())
        .merge(reminders::routes())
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

#[cfg(test)]
mod deadline_tests {
    use super::*;

    const AI: Duration = crate::config::DEFAULT_AI_TIMEOUT;

    /// The hosted default is what it was before #379: draft and ask the plain 30 s, find 40 s.
    /// A self-hoster's `TALDRO_AI_TIMEOUT=60s` moves all three past the provider's own timeout,
    /// and moves nothing else.
    /// Mutation: return `configured` for draft and ask (drop their arm) -> the 65 s assertion
    /// fails on 30 s. Mutation: `FIND_MARGIN` 15 s -> 5 s -> the 40 s assertion fails on 30 s.
    /// Mutation: `configured.max(..)` -> `ai_timeout + ..` alone for find -> the configured
    /// 3600 s assertion fails.
    #[test]
    fn the_ai_routes_follow_the_provider_timeout() {
        let configured = Duration::from_secs(30);
        let inv = "/api/v1/inventories/0194e7c2-0000-7000-8000-000000000000";
        let at = |method: &Method, tail: &str, ai: Duration| {
            deadline_for(method, &format!("{inv}{tail}"), configured, ai, ai)
        };
        // The hosted default, unchanged.
        assert_eq!(at(&Method::POST, "/ai/draft", AI), Duration::from_secs(30));
        assert_eq!(at(&Method::POST, "/ai/ask", AI), Duration::from_secs(30));
        assert_eq!(at(&Method::POST, "/ai/find", AI), Duration::from_secs(40));
        // A slow local model.
        let slow = Duration::from_secs(60);
        assert_eq!(
            at(&Method::POST, "/ai/draft", slow),
            Duration::from_secs(65)
        );
        assert_eq!(at(&Method::POST, "/ai/ask", slow), Duration::from_secs(65));
        assert_eq!(at(&Method::POST, "/ai/find", slow), Duration::from_secs(75));
        // Nothing else moves: not a GET, not the threads, not another inventory route.
        assert_eq!(at(&Method::GET, "/ai/ask", slow), configured);
        assert_eq!(at(&Method::POST, "/ai/threads", slow), configured);
        assert_eq!(at(&Method::POST, "/items", slow), configured);
        assert_eq!(
            deadline_for(
                &Method::POST,
                "/api/v1/inventories//ai/draft",
                configured,
                slow,
                slow
            ),
            configured
        );
        assert_eq!(
            deadline_for(
                &Method::POST,
                "/api/v1/inventories/a/b/ai/draft",
                configured,
                slow,
                slow
            ),
            configured
        );
        // Never below what the configuration asks for (a test's hour, say).
        let hour = Duration::from_secs(3600);
        assert_eq!(
            deadline_for(&Method::POST, &format!("{inv}/ai/find"), hour, slow, slow),
            hour
        );
    }

    /// A local host's first call after idle is retried once (`ai::openai`), so draft, ask and find
    /// measure from the provider's whole budget -- twice the timeout there -- and the outer layer
    /// never cuts a retry off; Anthropic, never retried, keeps the timeout; the receipt route,
    /// whose call is never retried, keeps the timeout on both.
    /// Mutation: `ai_deadline_inputs` hands `ai.timeout` as the budget -> the 125 s assertion fails
    /// on 65 s. Mutation: `provider_budget` returns the timeout for openai-compatible -> the same.
    /// Mutation: the draft arm measures from `ai_timeout` -> the same.
    #[test]
    fn a_local_hosts_retry_fits_inside_the_route_deadline() {
        let configured = Duration::from_secs(30);
        let inv = "/api/v1/inventories/0194e7c2-0000-7000-8000-000000000000";
        let mut config = crate::config::Config::for_tests_with_ai();
        let ai = config.ai.as_mut().expect("AI on");
        ai.timeout = Duration::from_secs(60);
        let (timeout, budget) = ai_deadline_inputs(&config);
        assert_eq!(timeout, Duration::from_secs(60));
        assert_eq!(budget, Duration::from_secs(120));
        let at = |tail: &str| {
            deadline_for(
                &Method::POST,
                &format!("{inv}{tail}"),
                configured,
                timeout,
                budget,
            )
        };
        assert_eq!(at("/ai/draft"), Duration::from_secs(125));
        assert_eq!(at("/ai/ask"), Duration::from_secs(125));
        assert_eq!(at("/ai/find"), Duration::from_secs(135));
        assert_eq!(at("/ai/receipt"), Duration::from_secs(105));

        let ai = config.ai.as_mut().expect("AI on");
        ai.provider = crate::config::AiProviderKind::Anthropic;
        assert_eq!(
            ai_deadline_inputs(&config),
            (Duration::from_secs(60), Duration::from_secs(60)),
            "Anthropic is never retried"
        );
        config.ai = None;
        assert_eq!(ai_deadline_inputs(&config), (AI, AI));
    }

    /// The receipt route (#377): 70 s at the default AI timeout, the provider's own receipt
    /// timeout plus [`RECEIPT_MARGIN`] for a slow model, never under the configured deadline.
    /// Mutation: drop the receipt arm -> the 70 s assertion fails on 30 s. Mutation:
    /// `RECEIPT_EXTRA` 35 s -> 25 s -> it fails on 60 s.
    #[test]
    fn deadline_for_receipt_is_70s() {
        let configured = Duration::from_secs(30);
        let path = "/api/v1/inventories/0194e7c2-0000-7000-8000-000000000000/ai/receipt";
        assert_eq!(
            deadline_for(&Method::POST, path, configured, AI, AI),
            Duration::from_secs(70)
        );
        // The provider's timeout fires first, so a slow model is a settled 502, never a 408.
        assert!(crate::config::receipt_timeout(AI) < Duration::from_secs(70));
        let slow = Duration::from_secs(60);
        assert_eq!(
            deadline_for(&Method::POST, path, configured, slow, slow),
            Duration::from_secs(105)
        );
        assert_eq!(
            deadline_for(&Method::GET, path, configured, slow, slow),
            configured
        );
        assert_eq!(
            deadline_for(
                &Method::POST,
                "/api/v1/inventories/a/b/ai/receipt",
                configured,
                slow,
                slow
            ),
            configured
        );
        let hour = Duration::from_secs(3600);
        assert_eq!(deadline_for(&Method::POST, path, hour, AI, AI), hour);
    }

    /// Mutation (MP21): drop the `NEXT_JOB_PATH` arm of `deadline_for` -> the long-poll gets the
    /// plain 30 s and the first assertion fails.
    #[test]
    fn the_long_poll_outlives_the_request_timeout() {
        let configured = Duration::from_secs(30);
        assert_eq!(
            deadline_for(&Method::GET, "/api/v1/agent/jobs/next", configured, AI, AI),
            Duration::from_secs(60)
        );
        assert_eq!(
            deadline_for(&Method::GET, "/api/v1/agent/printers", configured, AI, AI),
            configured
        );
        assert_eq!(
            deadline_for(&Method::POST, "/api/v1/agent/jobs/next", configured, AI, AI),
            configured
        );
    }
}
