//! The contract of actions from Ask taldro (#460), as a client reads it while the API lane is
//! being written: who may call the four routes, and that the window answers 501 and does
//! nothing else.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

/// The four routes, as method, path and body.
fn routes(inv: Uuid) -> Vec<(&'static str, String, Option<Value>)> {
    let id = Uuid::new_v4();
    vec![
        (
            "GET",
            format!("/api/v1/inventories/{inv}/ai/proposals/{id}"),
            None,
        ),
        (
            "POST",
            format!("/api/v1/inventories/{inv}/ai/proposals/{id}/confirm"),
            Some(json!({ "picks": [], "skip": [] })),
        ),
        (
            "POST",
            format!("/api/v1/inventories/{inv}/ai/proposals/{id}/cancel"),
            None,
        ),
        (
            "POST",
            format!("/api/v1/inventories/{inv}/ai/changes/{id}/undo"),
            None,
        ),
    ]
}

async fn ai_usage_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// An editor reaches every handler and is told it is not there yet, and nothing is billed: the
/// contract window reads nothing, writes nothing and spends nothing.
/// Mutation (MC2): insert an `ai_usage` row in `confirm_proposal` before the 501 -> the count
/// assertion fails.
#[sqlx::test]
async fn every_action_route_answers_501_and_writes_nothing(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    for (method, path, body) in routes(s.inventory_id) {
        let e = app
            .req(method, &path, Some(&s.token), body)
            .await
            .expect(StatusCode::NOT_IMPLEMENTED)
            .json();
        assert_eq!(
            e["error"]["code"],
            json!("not_implemented"),
            "{method} {path}"
        );
    }
    assert_eq!(ai_usage_rows(&pool).await, 0, "the window spends nothing");
}

/// A proposal changes an inventory, so only an editor reads, confirms, cancels or undoes one; a
/// viewer is refused before any of it, the GET included.
/// Mutation: `Member<Viewer>` in `cancel_proposal` -> the viewer reaches the 501 and the cancel
/// row fails.
#[sqlx::test]
async fn a_viewer_gets_403_on_the_three_posts_and_the_get(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    for (method, path, body) in routes(owner.inventory_id) {
        let e = app
            .req(method, &path, Some(&viewer.token), body)
            .await
            .expect(StatusCode::FORBIDDEN)
            .json();
        assert_eq!(e["error"]["code"], json!("forbidden"), "{method} {path}");
    }
}

/// A member of another inventory is told nothing: the 404 every inventory route gives.
/// Mutation: take `CurrentUser` instead of `Member<Editor>` in `get_proposal` -> the stranger
/// reaches the 501 and the GET row fails.
#[sqlx::test]
async fn a_stranger_gets_404(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "editor").await;
    for (method, path, body) in routes(owner.inventory_id) {
        app.req(method, &path, Some(&stranger.token), body)
            .await
            .expect(StatusCode::NOT_FOUND);
    }
}
