//! `POST /inventories/{inv}/placement` end to end: the three rules, the two paths, no provider,
//! nothing written.
//!
//! The fake embedder is a bag of hashed words: "HDMI cable" against "HDMI cable" is a similarity
//! of 1, against "Cables" or "Spoon" 0. That is all these tests need of it.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/placement")
}

/// Garage holds Cables, which holds three HDMI cables; Kitchen, created last, holds a spoon.
async fn household(app: &App, s: &Session) -> (Uuid, Uuid, Uuid) {
    let inv = s.inventory_id;
    let garage = create_item(app, s, inv, json!({ "name": "Garage" })).await;
    let cables = create_item(
        app,
        s,
        inv,
        json!({ "name": "Cables", "parent_id": garage }),
    )
    .await;
    for _ in 0..3 {
        create_item(
            app,
            s,
            inv,
            json!({ "name": "HDMI cable", "parent_id": cables }),
        )
        .await;
    }
    let kitchen = create_item(app, s, inv, json!({ "name": "Kitchen" })).await;
    create_item(
        app,
        s,
        inv,
        json!({ "name": "Spoon", "parent_id": kitchen }),
    )
    .await;
    (garage, cables, kitchen)
}

async fn ask(app: &App, s: &Session, body: Value) -> Value {
    app.post(&path(s.inventory_id), &s.token, body)
        .await
        .expect(StatusCode::OK)
        .json()
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The owner's cables, on a server with embeddings and no provider at all.
/// Mutation (MP7, MUST-RUN): `let _ = state.ai().ok_or(AppError::AiDisabled)?;` first in the
/// handler -> 503 where 200 was expected, at `expect(StatusCode::OK)`. Nothing else on this
/// route consults the provider, so nothing else could make a provider-less server refuse.
#[sqlx::test]
async fn the_box_its_likes_live_in_is_offered_with_no_provider(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let (garage, cables, _) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    let s_ = &got["suggestion"];
    assert_eq!(s_["rule"], json!("likes"));
    assert_eq!(s_["place"]["id"], json!(cables));
    assert_eq!(s_["place"]["name"], json!("Cables"));
    assert_eq!(
        s_["place"]["path"],
        json!([{ "id": garage, "name": "Garage" }])
    );
    // The three cables in a row, then the first thing elsewhere (the spoon) they lead: 3 of 4.
    assert_eq!(
        (s_["likes"].clone(), s_["of"].clone()),
        (json!(3), json!(4))
    );
    assert_eq!(count(&pool, "ai_usage").await, 0, "a placement was billed");
}

/// `TALDRO_EMBEDDINGS=off` and no provider: the word search's neighbours vote.
/// Mutation (MP6, MUST-RUN): `None => (Vec::new(), FindMatch::Words),` in `neighbours` -> no
/// likes, the newest box (Kitchen) answers, and `rule` is "newest" where "likes" was expected.
/// Nothing else yields "likes" here: the meaning path does not exist on this server.
#[sqlx::test]
async fn without_embeddings_the_word_neighbours_vote(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let (_, cables, _) = household(&app, &s).await;

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("likes"));
    assert_eq!(got["suggestion"]["place"]["id"], json!(cables));
}

/// Nothing alike: the box created most recently.
#[sqlx::test]
async fn nothing_alike_falls_back_to_the_newest_box(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "Bicycle pump" })).await;
    assert_eq!(
        got["suggestion"],
        json!({ "rule": "newest", "place": { "id": kitchen, "name": "Kitchen",
                "number": got["suggestion"]["place"]["number"], "path": [] },
                "likes": 0, "of": 0 })
    );
}

/// Loose likes: the top level, with no box.
#[sqlx::test]
async fn the_top_level_can_be_where_the_likes_live(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    household(&app, &s).await;
    for _ in 0..3 {
        create_item(&app, &s, s.inventory_id, json!({ "name": "Torch" })).await;
    }
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "Torch" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("top"));
    assert!(got["suggestion"]["place"].is_null());
    assert_eq!(got["suggestion"]["likes"], json!(3));
}

/// A new inventory with no box: nothing to suggest, and the form keeps the top level.
#[sqlx::test]
async fn an_inventory_without_boxes_gets_nothing(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Torch" })).await;
    app.settle_embeddings().await;

    assert_eq!(
        ask(&app, &s, json!({ "name": "Bicycle pump" })).await,
        json!({ "suggestion": null })
    );
}

/// Embeddings on, but the backfill has not reached these items yet: the newest box, not an error.
#[sqlx::test]
async fn before_anything_is_embedded_the_newest_box_answers(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;
    sqlx::query("delete from item_embeddings")
        .execute(&pool)
        .await
        .unwrap();

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("newest"));
    assert_eq!(got["suggestion"]["place"]["id"], json!(kitchen));
}

/// Asking is a read. Mutation (MP13): structural -- the module has no write statement to
/// remove; this is the net for the day somebody adds one.
#[sqlx::test]
async fn asking_writes_nothing(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    household(&app, &s).await;
    app.settle_embeddings().await;
    let snapshot = || async {
        let items: (i64, Option<String>) =
            sqlx::query_as("select count(*), max(updated_at)::text from items")
                .fetch_one(&pool)
                .await
                .unwrap();
        (
            items,
            count(&pool, "ai_usage").await,
            count(&pool, "item_embeddings").await,
        )
    };
    let before = snapshot().await;
    for name in ["HDMI cable", "Bicycle pump", ""] {
        ask(&app, &s, json!({ "name": name })).await;
    }
    assert_eq!(snapshot().await, before);
}

/// Empty words skip the likes; NUL and a long description are answered, not a 500.
#[sqlx::test]
async fn empty_and_awkward_words_are_answered(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "" })).await;
    assert_eq!(got["suggestion"]["place"]["id"], json!(kitchen));
    ask(
        &app,
        &s,
        json!({ "name": "HDMI\u{0} cable", "description": "x".repeat(5000),
                "properties": { "brand": "Belkin\u{0}" } }),
    )
    .await;
}
