//! The two duplicate statements, below the route, each scope on its own (#378, P2). Two
//! inventories A and B of one owner; nothing above the statement filters by inventory or by
//! trash here, so each assertion is the statement's own.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::items::duplicates::{Candidate, candidates_by_id, exact_candidates};
use uuid::Uuid;

fn s(v: &[&str]) -> Vec<String> {
    v.iter().map(|x| (*x).to_owned()).collect()
}

fn ids(c: &[Candidate]) -> Vec<Uuid> {
    c.iter().map(|c| c.id).collect()
}

async fn trash(app: &App, s: &Session, inv: Uuid, id: Uuid) {
    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

/// B's drill carries every exact signal A's probe asks about; A is told nothing.
/// Mutation (MA1, MUST-RUN): drop `i.inventory_id = $1` from `exact_candidates` -> the tag
/// subqueries stay scoped, but the name, `serial` and `barcode` branches return B's item and
/// `assert!(got.is_empty())` fails.
#[sqlx::test]
async fn another_inventorys_item_is_never_a_candidate(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let a = owner.inventory_id;
    let b = create_inventory(&app, &owner, "B").await;
    create_item(
        &app,
        &owner,
        b,
        json!({ "name": "Bohrmaschine", "tags": ["T-9"],
                "properties": { "serial": "X", "barcode": "4006381333931" } }),
    )
    .await;

    let got = exact_candidates(&pool, a, &s(&["T-9"]), &s(&["Bohrmaschine"]))
        .await
        .unwrap();
    assert!(got.is_empty(), "{:?}", ids(&got));
}

/// A trashed drill, and a live-looking child of a trashed box, are never candidates.
/// Mutation (MA2, MUST-RUN): drop `and i.deleted_at is null` from `exact_candidates` -> both
/// trashed rows come back and `assert!(got.is_empty())` fails.
#[sqlx::test]
async fn a_trashed_item_is_never_a_candidate(pool: PgPool) {
    let app = App::new(pool.clone());
    let s_ = bootstrap(&app).await;
    let a = s_.inventory_id;
    let drill = create_item(&app, &s_, a, json!({ "name": "Bohrmaschine" })).await;
    trash(&app, &s_, a, drill).await;
    let shelf = create_item(&app, &s_, a, json!({ "name": "Regal" })).await;
    create_item(
        &app,
        &s_,
        a,
        json!({ "name": "Bohrmaschine", "parent_id": shelf }),
    )
    .await;
    trash(&app, &s_, a, shelf).await;

    let got = exact_candidates(&pool, a, &[], &s(&["Bohrmaschine"]))
        .await
        .unwrap();
    assert!(got.is_empty(), "{:?}", ids(&got));
}

/// An id from B, and A's own trashed id, hydrate nothing.
/// Mutation (MA3, MUST-RUN): drop `i.inventory_id = $1` from `candidates_by_id` -> B's item
/// comes back and the first `assert!` fails.
#[sqlx::test]
async fn an_id_from_another_inventory_hydrates_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let a = owner.inventory_id;
    let b = create_inventory(&app, &owner, "B").await;
    let theirs = create_item(&app, &owner, b, json!({ "name": "Bohrmaschine" })).await;
    let gone = create_item(&app, &owner, a, json!({ "name": "Akkubohrer" })).await;
    trash(&app, &owner, a, gone).await;

    let got = candidates_by_id(&pool, a, &[theirs]).await.unwrap();
    assert!(got.is_empty(), "{:?}", ids(&got));
    let got = candidates_by_id(&pool, a, &[gone]).await.unwrap();
    assert!(got.is_empty(), "{:?}", ids(&got));
    // The positive half: B's own scope reads it.
    let got = candidates_by_id(&pool, b, &[theirs]).await.unwrap();
    assert_eq!(ids(&got), vec![theirs]);
}

/// A box is returned and marked, never dropped by the statement: the rule decides what a box
/// may match. A box whose only child is trashed is not a box.
/// Mutation: `c.deleted_at is null` dropped from the `is_box` subquery -> the emptied box reads
/// `is_box = true` and the second assertion fails.
#[sqlx::test]
async fn a_box_is_marked_not_dropped(pool: PgPool) {
    let app = App::new(pool.clone());
    let s_ = bootstrap(&app).await;
    let a = s_.inventory_id;
    let full = create_item(&app, &s_, a, json!({ "name": "Kiste" })).await;
    create_item(
        &app,
        &s_,
        a,
        json!({ "name": "Schraube", "parent_id": full }),
    )
    .await;
    let emptied = create_item(&app, &s_, a, json!({ "name": "Kiste" })).await;
    let child = create_item(
        &app,
        &s_,
        a,
        json!({ "name": "Mutter", "parent_id": emptied }),
    )
    .await;
    trash(&app, &s_, a, child).await;

    let got = exact_candidates(&pool, a, &[], &s(&["  kiste "]))
        .await
        .unwrap();
    let by = |id: Uuid| got.iter().find(|c| c.id == id).expect("returned");
    assert!(by(full).is_box);
    assert!(!by(emptied).is_box);
}

/// Numbers live in `item_tags` too: a typed number finds its holder and comes back in `tags`.
/// Mutation: restrict the tag subquery to `t.kind = 'tag'` -> the item is not returned.
#[sqlx::test]
async fn numbers_are_tags_here(pool: PgPool) {
    let app = App::new(pool.clone());
    let s_ = bootstrap(&app).await;
    let a = s_.inventory_id;
    let held = create_item(
        &app,
        &s_,
        a,
        json!({ "name": "Leiter", "number": "000-042" }),
    )
    .await;

    let got = exact_candidates(&pool, a, &s(&["000-042"]), &[])
        .await
        .unwrap();
    assert_eq!(ids(&got), vec![held]);
    assert!(
        got[0].tags.contains(&"000-042".to_owned()),
        "{:?}",
        got[0].tags
    );
}
