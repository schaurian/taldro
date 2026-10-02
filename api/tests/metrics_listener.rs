//! `/metrics` stays off the public host (security audit M2): its own listener serves it, and the
//! public listener answers it only to a caller with no proxy in front.

use crate::common;

use common::*;
use http::StatusCode;
use http_body_util::BodyExt;
use sqlx::PgPool;
use tower::ServiceExt;

/// MUST-RUN mutation: route `/metrics` on the public router to `metrics::render` again -> the
/// request through the ingress (`x-forwarded-for`) is a 200 with every series in it.
#[sqlx::test]
async fn metrics_are_not_served_through_the_ingress(pool: PgPool) {
    let app = App::new(pool);
    for header in ["x-forwarded-for", "forwarded", "x-real-ip"] {
        let res = app
            .req_with_headers("GET", "/metrics", None, None, &[(header, "203.0.113.9")])
            .await;
        assert_eq!(res.status, StatusCode::NOT_FOUND, "{header}");
        assert_eq!(res.code(), "not_found");
        assert!(!res.text().contains("taldro_"), "{header}");
    }
    // The in-cluster scraper of today dials the pod with no proxy header.
    let direct = app
        .req("GET", "/metrics", None, None)
        .await
        .expect(StatusCode::OK);
    assert!(direct.text().contains("taldro_db_pool_size"));
}

/// The metrics listener's router serves the same document and nothing else.
/// Mutation: drop the `/metrics` route from `metrics::router` -> 404.
#[sqlx::test]
async fn the_metrics_listener_serves_metrics_and_nothing_else(pool: PgPool) {
    let app = App::new(pool);
    let router = taldro::metrics::router(app.state.clone());
    let get = |path: &'static str| {
        let router = router.clone();
        async move {
            let res = router
                .oneshot(
                    http::Request::get(path)
                        .body(axum::body::Body::empty())
                        .unwrap(),
                )
                .await
                .unwrap();
            let status = res.status();
            let body = res.into_body().collect().await.unwrap().to_bytes();
            (status, String::from_utf8_lossy(&body).into_owned())
        }
    };
    let (status, body) = get("/metrics").await;
    assert_eq!(status, StatusCode::OK);
    assert!(body.contains("taldro_db_pool_size"), "{body}");
    assert_eq!(get("/api/v1/server").await.0, StatusCode::NOT_FOUND);
    assert_eq!(get("/healthz").await.0, StatusCode::NOT_FOUND);
}
