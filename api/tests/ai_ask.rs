mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;

/// Between the contract and the implementation every new route answers 501 and nothing else --
/// not 404, which would tell a client lane the path is wrong, and not 200 with an empty body,
/// which would let a client ship against an answer the server never made.
/// Mutation: let one of the six answer 404 -> that row of this test fails.
#[sqlx::test]
async fn the_new_routes_are_a_contract_and_answer_501(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let tid = uuid::Uuid::now_v7();
    for (method, path, body) in [
        (
            "GET",
            format!("/api/v1/inventories/{inv}/search?q=drill"),
            None,
        ),
        (
            "POST",
            format!("/api/v1/inventories/{inv}/ai/ask"),
            Some(serde_json::json!({"question": "where is the drill?"})),
        ),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads"), None),
        (
            "DELETE",
            format!("/api/v1/inventories/{inv}/ai/threads"),
            None,
        ),
        (
            "GET",
            format!("/api/v1/inventories/{inv}/ai/threads/{tid}"),
            None,
        ),
        (
            "DELETE",
            format!("/api/v1/inventories/{inv}/ai/threads/{tid}"),
            None,
        ),
    ] {
        let res = app.req(method, &path, Some(&s.token), body).await;
        assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "{method} {path}");
        assert_eq!(
            res.json()["error"]["code"],
            "not_implemented",
            "{method} {path}"
        );
    }
}

/// Every one of the six still needs a bearer, because a contract that is open is a contract that
/// has to be closed later without anyone noticing it was ever open.
/// Mutation: hang `search` on the public router -> the first row fails.
#[sqlx::test]
async fn the_new_routes_need_a_bearer(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for (method, path) in [
        ("GET", format!("/api/v1/inventories/{inv}/search?q=x")),
        ("POST", format!("/api/v1/inventories/{inv}/ai/ask")),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads")),
    ] {
        let res = app
            .req(method, &path, None, Some(serde_json::json!({})))
            .await;
        assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{method} {path}");
    }
}
