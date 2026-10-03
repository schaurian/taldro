//! Who may reach a proposal or a change (#460): its creator, in its inventory, while an editor.
//! MA2 and MA7 are must-run.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;

fn move_drill(h: &Household) -> Value {
    json!([{ "op": "move", "item_ids": [h.drill.to_string()], "pick_one": false,
             "to_ids": [h.attic.to_string()], "value": "" }])
}

async fn ask(app: &App, s: &Session, inv: uuid::Uuid) -> Value {
    app.post(
        &format!("/inventories/{inv}/ai/ask"),
        &s.token,
        json!({ "question": "Move the drill to the attic" }),
    )
    .await
    .expect(StatusCode::OK)
    .json()
}

async fn parent_of(app: &App, h: &Household, id: uuid::Uuid) -> Value {
    app.get(&format!("/inventories/{}/items/{id}", h.inv), &h.s.token)
        .await
        .expect(StatusCode::OK)
        .json()["parent_id"]
        .clone()
}

/// MA2 (must-run). A proposal is reachable only through its own inventory.
/// Mutation: drop `and inventory_id = $3` from `store::load_proposal` -> 409 stale, not 404.
#[sqlx::test]
async fn a_proposal_confirmed_through_another_inventory_is_404_and_writes_nothing(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let other = create_inventory(&app, &h.s, "Other").await;
    fake_proposes(&app, move_drill(&h));
    let id = ask(&app, &h.s, h.inv).await["proposal"]["id"]
        .as_str()
        .unwrap()
        .to_owned();
    let e = app
        .post(
            &format!("/inventories/{other}/ai/proposals/{id}/confirm"),
            &h.s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::NOT_FOUND)
        .json();
    assert_eq!(e["error"]["code"], "not_found");
    assert_eq!(parent_of(&app, &h, h.drill).await, json!(h.shelf_a));
    app.get(
        &format!("/inventories/{other}/ai/proposals/{id}"),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}

/// Another member's proposal in the same inventory is not theirs to read or confirm.
/// Mutation: drop `and user_id = $2` from `store::load_proposal` -> 200.
#[sqlx::test]
async fn another_users_proposal_is_404(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let editor = direct_member(&pool, h.inv, "editor@example.com", "editor").await;
    fake_proposes(&app, move_drill(&h));
    let id = ask(&app, &h.s, h.inv).await["proposal"]["id"]
        .as_str()
        .unwrap()
        .to_owned();
    app.get(
        &format!("/inventories/{}/ai/proposals/{id}", h.inv),
        &editor.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    app.post(
        &format!("/inventories/{}/ai/proposals/{id}/confirm", h.inv),
        &editor.token,
        json!({}),
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    assert_eq!(parent_of(&app, &h, h.drill).await, json!(h.shelf_a));
}

/// MA13. An editor lowered to viewer cannot confirm what they were proposed as an editor.
/// Mutation: `confirm_proposal` takes `Member<Viewer>` -> 200.
#[sqlx::test]
async fn an_editor_lowered_to_viewer_gets_403_on_confirm(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let editor = direct_member(&pool, h.inv, "editor@example.com", "editor").await;
    fake_proposes(&app, move_drill(&h));
    let id = ask(&app, &editor, h.inv).await["proposal"]["id"]
        .as_str()
        .unwrap()
        .to_owned();
    sqlx::query("update memberships set role = 'viewer' where user_id = $1")
        .bind(editor.user_id)
        .execute(&pool)
        .await
        .unwrap();
    app.post(
        &format!("/inventories/{}/ai/proposals/{id}/confirm", h.inv),
        &editor.token,
        json!({}),
    )
    .await
    .expect(StatusCode::FORBIDDEN);
    assert_eq!(parent_of(&app, &h, h.drill).await, json!(h.shelf_a));
}

/// MA7 (must-run). Undo only by its confirmer: another editor's undo is a 404 and puts nothing
/// back, in this inventory or through another.
/// Mutation: drop `and user_id = $2` from the change load in `undo` -> 200, the drill goes back.
#[sqlx::test]
async fn another_editors_undo_is_404_and_puts_nothing_back(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let editor = direct_member(&pool, h.inv, "editor@example.com", "editor").await;
    fake_proposes(&app, move_drill(&h));
    let id = ask(&app, &h.s, h.inv).await["proposal"]["id"]
        .as_str()
        .unwrap()
        .to_owned();
    let v = app
        .post(
            &format!("/inventories/{}/ai/proposals/{id}/confirm", h.inv),
            &h.s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    app.post(
        &format!("/inventories/{}/ai/changes/{change}/undo", h.inv),
        &editor.token,
        json!({}),
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    assert_eq!(parent_of(&app, &h, h.drill).await, json!(h.attic));
    let other = create_inventory(&app, &h.s, "Other").await;
    app.post(
        &format!("/inventories/{other}/ai/changes/{change}/undo"),
        &h.s.token,
        json!({}),
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    assert_eq!(parent_of(&app, &h, h.drill).await, json!(h.attic));
}
