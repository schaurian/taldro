//! Find by photo, end to end, against the in-process fake provider.
//!
//! **About the item text in the meaning tests.** `FakeEmbedder` is a bag of hashed words, not a
//! language model, and `find::FLOOR` is a cosine similarity of 0.82 -- so the only passage that
//! can clear the floor here is one whose WORDS are the draft's words. The items below therefore
//! read back the canned draft rather than a German household's own sentences; what the real
//! model does with a real inventory is measured once, in
//! `api/tests/fixtures/find_calibration.json`, and the rule that reads those numbers is
//! `api/tests/find_rule.rs`. What is being tested here is the plumbing: one provider call, the
//! draft becoming a search term, this inventory's own vectors answering it, and the shape of what
//! comes back.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// The words of `fake::CANNED_DRAFT`, as `query_of` lays them out: the name, the brand, the other
/// property values and then the description. An item whose passage is this text is at cosine 1.0
/// from the term the handler builds, and every other item is at 0.
const DRAFTED_WORDS: &str =
    "Bosch green plastic PSB 1800 18V An 18 V cordless drill with a keyless chuck.";

/// The whole happy path: one provider call, a draft, candidates from THIS inventory, and an
/// answer whose `matched` says which half found them.
#[sqlx::test]
async fn a_photograph_finds_the_thing_you_already_have(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let drill = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Cordless drill", "description": DRAFTED_WORDS }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Kerzen", "description": "Haushaltskerzen, weiss" }),
    )
    .await;
    app.settle_embeddings().await;

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();

    assert_eq!(app.ai().calls(), 1, "one provider call per find");
    assert_eq!(body["matched"], json!("meaning"));
    assert_eq!(body["draft"]["name"], json!("Cordless drill")); // fake::CANNED_DRAFT
    let candidates = body["candidates"].as_array().expect("a list");
    assert_eq!(candidates.len(), 1, "{body}");
    let first = &candidates[0];
    assert_eq!(first["id"], json!(drill.to_string()));
    // The candidate IS an item row: the flattened ItemDto's own fields are there.
    assert_eq!(first["name"], json!("Cordless drill"));
    assert!(first["path"].is_array());
    assert!(first["score"].is_number());
    // One candidate at cosine 1.0 and nothing else above the floor, which is the one shape
    // `decide` calls sure without a margin to measure.
    assert_eq!(body["sure"], json!(true), "{body}");
}

/// The one provider call is the DRAFT's call: the same prompt, the same schema and the same
/// schema name, because a second prompt is a second thing to keep in step and a second thing to
/// pay for.
/// Mutation: give `find` its own `Completion` with a different `schema_name` -> the
/// `last_schema_name` assertion fails.
#[sqlx::test]
async fn a_find_asks_the_provider_exactly_what_a_draft_asks(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;

    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    let find_prompt = app.ai().last_prompt();
    let find_schema = app.ai().last_schema();
    let find_photo = app.ai().last_photo();
    assert_eq!(app.ai().last_schema_name(), Some("draft"));

    app.post(
        &format!("/inventories/{inv}/ai/draft"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(app.ai().last_prompt(), find_prompt);
    assert_eq!(app.ai().last_schema(), find_schema);
    assert_eq!(app.ai().last_photo(), find_photo, "and the same photograph");
}

/// Nothing near enough: an empty list, `sure` false, and the draft still there -- which is what
/// makes "Create it from this photo" possible without a second AI call.
/// Mutation: answer the candidates below `FLOOR` anyway -> the length assertion fails.
#[sqlx::test]
async fn nothing_you_have_matches_still_hands_back_the_draft(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Kerzen", "description": "Haushaltskerzen, weiss" }),
    )
    .await;
    app.settle_embeddings().await;

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 0, "{body}");
    assert_eq!(body["sure"], json!(false));
    assert_eq!(body["draft"]["name"], json!("Cordless drill"));
    assert_eq!(body["matched"], json!("meaning"));
}

/// An empty inventory answers, rather than failing. There is nothing to be near.
#[sqlx::test]
async fn an_empty_inventory_answers_an_empty_list(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 0);
    assert_eq!(body["sure"], json!(false));
}

/// A candidate is only ever an item of THIS inventory, through the route.
///
/// The same rule `find_scope.rs` holds one predicate at a time, here with a matching item in each
/// of two inventories: the answer names this one's and never the other's, however near the other
/// one's vector is. Not a substitute for that file -- through the route all three scopes hold at
/// once, so no single mutation goes red here -- and the reason it exists anyway is that this is
/// the shape a disclosure would actually take.
/// Mutation (MF4's route-level twin): drop `inventory_id` from `meaning_scored` AND from
/// `hydrate` -> the second assertion fails.
#[sqlx::test]
async fn a_candidate_is_never_another_inventorys_item(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let mine = create_inventory(&app, &s, "Haushalt").await;
    let theirs = create_inventory(&app, &s, "Werkstatt").await;
    let ours = create_item(
        &app,
        &s,
        mine,
        json!({ "name": "Cordless drill", "description": DRAFTED_WORDS }),
    )
    .await;
    let elsewhere = create_item(
        &app,
        &s,
        theirs,
        json!({ "name": "Cordless drill", "description": DRAFTED_WORDS }),
    )
    .await;
    app.settle_embeddings().await;

    let body = app
        .post(
            &format!("/inventories/{mine}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let ids: Vec<String> = body["candidates"]
        .as_array()
        .unwrap()
        .iter()
        .map(|c| c["id"].as_str().unwrap().to_owned())
        .collect();
    assert_eq!(ids, vec![ours.to_string()], "{body}");
    assert!(
        !ids.contains(&elsewhere.to_string()),
        "an item of another inventory reached the answer"
    );
}
