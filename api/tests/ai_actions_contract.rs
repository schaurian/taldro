//! The contract of actions from Ask taldro (#460): who may call the four routes, and that none of
//! them spends an AI action.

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

/// An editor reaches every handler; an id that names nothing is a 404, and nothing is billed:
/// reading, confirming, cancelling and undoing spend nothing.
/// Mutation (MC2): insert an `ai_usage` row in `confirm_proposal` before the load -> the count
/// assertion fails.
#[sqlx::test]
async fn every_action_route_on_an_unknown_id_is_404_and_spends_nothing(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests_with_ai();
    config.ai.as_mut().unwrap().actions = true;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    for (method, path, body) in routes(s.inventory_id) {
        let e = app
            .req(method, &path, Some(&s.token), body)
            .await
            .expect(StatusCode::NOT_FOUND)
            .json();
        assert_eq!(e["error"]["code"], json!("not_found"), "{method} {path}");
    }
    assert_eq!(ai_usage_rows(&pool).await, 0, "the routes spend nothing");
}

/// A proposal changes an inventory, so only an editor reads, confirms, cancels or undoes one; a
/// viewer is refused before any of it, the GET included.
/// Mutation: `Member<Viewer>` in `cancel_proposal` -> the viewer reaches the 404 and the cancel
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
/// reaches the handler; it answers 404 too, so this row is kept for the extractor's sake.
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
