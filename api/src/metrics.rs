use axum::extract::{MatchedPath, Request, State};
use axum::http::Method;
use axum::middleware::Next;
use axum::response::Response;
use metrics::Label;
use metrics_exporter_prometheus::{Matcher, PrometheusBuilder, PrometheusHandle};
use std::sync::OnceLock;
use std::time::Instant;

use crate::AppState;

static HANDLE: OnceLock<PrometheusHandle> = OnceLock::new();

/// Installs the global recorder once per process and returns the render handle.
pub fn install() -> &'static PrometheusHandle {
    HANDLE.get_or_init(|| {
        PrometheusBuilder::new()
            .set_buckets_for_metric(
                Matcher::Full("http_request_duration_seconds".into()),
                &[
                    0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0,
                ],
            )
            .expect("valid buckets")
            .install_recorder()
            .expect("installing the prometheus recorder")
    })
}

/// The standard methods, one label value each, and a single bucket for everything else. `Method`
/// accepts any RFC 9110 token as an extension method, so an unbucketed label lets an anonymous
/// caller mint a fresh series per request -- and the recorder keeps every series it has ever seen
/// for the life of the process. A `&'static str` also reaches the label without allocating.
fn method_label(method: &Method) -> &'static str {
    match *method {
        Method::GET => "GET",
        Method::POST => "POST",
        Method::PUT => "PUT",
        Method::PATCH => "PATCH",
        Method::DELETE => "DELETE",
        Method::HEAD => "HEAD",
        Method::OPTIONS => "OPTIONS",
        _ => "other",
    }
}

/// Records one counter and one histogram per request, labelled by matched route template.
///
/// Every label is drawn from a bounded set: the method bucket above, the route template (or the
/// literal `unmatched`) and the status code.
pub async fn track(req: Request, next: Next) -> Response {
    let route = req
        .extensions()
        .get::<MatchedPath>()
        .map(|p| p.as_str().to_owned())
        .unwrap_or_else(|| "unmatched".to_owned());
    let method = method_label(req.method());
    let start = Instant::now();
    let res = next.run(req).await;
    let status = res.status().as_u16().to_string();
    let labels = [
        Label::from_static_parts("method", method),
        Label::new("route", route),
        Label::new("status", status),
    ];
    // `iter()`, not `&labels`: `IntoLabels` is implemented for a slice iterator over `Label`, not
    // for a reference to one.
    metrics::counter!("http_requests_total", labels.iter()).increment(1);
    metrics::histogram!("http_request_duration_seconds", labels.iter())
        .record(start.elapsed().as_secs_f64());
    res
}

/// `/metrics` on the public listener, kept only for the scraper that reads it there today and
/// only for a caller no proxy stands in front of. Every request through the ingress carries the
/// `x-forwarded-for` Traefik appends, and gets the 404 of a route that does not exist (security
/// audit M2); the in-cluster scraper dials the pod directly and sends none. The metrics listener
/// ([`router`]) is where scraping belongs; this goes once the cluster scrapes that port.
pub async fn render_unproxied(
    state: State<AppState>,
    headers: axum::http::HeaderMap,
) -> Result<String, crate::error::AppError> {
    if ["x-forwarded-for", "forwarded", "x-real-ip"]
        .iter()
        .any(|h| headers.contains_key(*h))
    {
        return Err(crate::error::AppError::NotFound("route"));
    }
    Ok(render(state).await)
}

/// The metrics listener's whole surface: `/metrics`, and a 404 for anything else.
pub fn router(state: AppState) -> axum::Router {
    axum::Router::new()
        .route("/metrics", axum::routing::get(render))
        .with_state(state)
}

pub async fn render(State(state): State<AppState>) -> String {
    metrics::gauge!("taldro_db_pool_size").set(state.pool.size() as f64);
    metrics::gauge!("taldro_db_pool_idle").set(state.pool.num_idle() as f64);
    metrics::gauge!("taldro_blocking_budget_available_mib")
        .set(state.budget.available_mib() as f64);
    // Agents whose last request was under 90 s ago (label printers). Bounded like readiness: a
    // slow database must not hang the scrape.
    let online = tokio::time::timeout(
        std::time::Duration::from_secs(1),
        sqlx::query_scalar!(
            r#"select count(*) as "n!" from print_agents
               where revoked_at is null and last_seen_at > now() - interval '90 seconds'"#
        )
        .fetch_one(&state.pool),
    )
    .await;
    if let Ok(Ok(n)) = online {
        metrics::gauge!("taldro_print_agents_online").set(n as f64);
    }
    install().render()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// An extension method is whatever the caller typed, so it must not reach a label.
    #[test]
    fn extension_methods_share_one_label() {
        assert_eq!(method_label(&Method::GET), "GET");
        assert_eq!(method_label(&Method::DELETE), "DELETE");
        assert_eq!(
            method_label(&Method::from_bytes(b"ZZZZZ1").unwrap()),
            "other"
        );
        assert_eq!(method_label(&Method::TRACE), "other");
    }
}
