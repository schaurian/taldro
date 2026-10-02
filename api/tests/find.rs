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

use crate::common;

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

/// A draft with no description and no properties, so `query_of` builds a term that is the NAME
/// and nothing else -- and so does `query_named` for each alternative. `FakeEmbedder` is a bag of
/// hashed words, so two terms that share no word share no score, which is what lets a test say
/// "only the alternative could have found this".
fn drafted(name: &str, alternatives: &[&str]) -> String {
    json!({
        "name": name,
        "description": "",
        "properties": {},
        "tags": [],
        "confidence": 0.8,
        "from_image": ["name"],
        "alternatives": alternatives,
    })
    .to_string()
}

/// The one provider call is still ONE call, with the draft's rules and the draft's photograph --
/// and with this route's own user turn and its own schema, which is what the alternatives are
/// asked for in. The draft route's call is unchanged, and this is where the two are compared.
/// **MUST-RUN mutation:** point `find::request` at `prompt::schema()` and `prompt::USER` -> the
/// `last_schema_name`, the schema and the prompt assertions all fail; point `draft::request` at
/// `prompt::find_schema()` -> the last assertion fails.
#[sqlx::test]
async fn a_find_asks_for_the_draft_plus_the_names_this_inventory_uses(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrmaschine", "description": "Akku-Bohrmaschine" }),
    )
    .await;

    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    let find_prompt = app.ai().last_prompt().expect("a prompt");
    let find_schema = app.ai().last_schema().expect("a schema");
    let find_photo = app.ai().last_photo();
    assert_eq!(app.ai().last_schema_name(), Some("find"));
    // The drafting rules are the draft's, verbatim: a photograph is drafted by the same rules
    // whatever the answer is then used for.
    assert!(
        find_prompt.starts_with(taldro::ai::prompt::SYSTEM),
        "{find_prompt}"
    );
    // ...and this route's own user turn: the sample, and the ask.
    assert!(find_prompt.contains("- Bohrmaschine\n"), "{find_prompt}");
    assert!(
        find_prompt.contains(taldro::ai::prompt::FIND_ASK),
        "{find_prompt}"
    );
    assert!(find_schema.contains("\"alternatives\""), "{find_schema}");

    app.post(
        &format!("/inventories/{inv}/ai/draft"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(app.ai().last_schema_name(), Some("draft"));
    assert_eq!(
        app.ai().last_photo(),
        find_photo,
        "and the same photograph either way"
    );
    let draft_prompt = app.ai().last_prompt().expect("a prompt");
    let draft_schema = app.ai().last_schema().expect("a schema");
    assert!(
        !draft_prompt.contains("Bohrmaschine"),
        "an item name reached the DRAFT route's prompt: {draft_prompt}"
    );
    assert!(
        !draft_schema.contains("alternatives"),
        "the draft route asked for the find route's field: {draft_schema}"
    );
}

/// The alternative names are searched beside the drafted one.
///
/// `Bohrmaschine` shares no word with `Cordless drill`, so the bag-of-words embedder scores that
/// item at 0 against the drafted term: the ONLY way it can be in the answer is that the
/// alternative was searched too. This is #342's whole finding, as a test.
/// **MUST-RUN mutation:** `terms_of` returns `vec![query_of(draft)]` -> the German item is not in
/// the answer and the ids assertion fails.
#[sqlx::test]
async fn a_find_searches_the_alternative_names_too(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let german = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrmaschine", "description": "Bohrmaschine" }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Kerzen", "description": "Kerzen" }),
    )
    .await;
    app.settle_embeddings().await;
    app.ai()
        .set_body(&drafted("Cordless drill", &["Bohrmaschine"]));

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();

    assert_eq!(app.ai().calls(), 1, "still one provider call per find");
    let ids: Vec<String> = body["candidates"]
        .as_array()
        .expect("a list")
        .iter()
        .map(|c| c["id"].as_str().unwrap().to_owned())
        .collect();
    assert_eq!(ids, vec![german.to_string()], "{body}");
    assert_eq!(body["sure"], json!(true), "{body}");
    // And the draft a client receives is the drafted name, not the alternative: the alternatives
    // are a search term and they never leave the handler.
    assert_eq!(body["draft"]["name"], json!("Cordless drill"));
    assert!(
        body["draft"]["alternatives"].is_null(),
        "the alternatives are internal to the search: {body}"
    );
    assert!(body.get("alternatives").is_none(), "{body}");
}

/// Each item keeps its BEST score across the terms, not the first one and not an average.
///
/// The item's passage is `Bohrmaschine Bohrmaschine drill`: the drafted term (`Cordless drill`)
/// scores it 0.32 and the alternative (`Bohrmaschine`) scores it 0.89. Best-of offers it; first
/// wins -- the drafted term runs first -- leaves it under the floor and offers nothing.
/// **MUST-RUN mutation:** replace the `and_modify(max)` merge in `find::search` with a plain
/// `or_insert` (first term wins) -> the candidates list is empty and the length assertion fails.
#[sqlx::test]
async fn an_item_keeps_its_best_score_across_the_terms(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let german = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrmaschine", "description": "Bohrmaschine drill" }),
    )
    .await;
    app.settle_embeddings().await;
    app.ai()
        .set_body(&drafted("Cordless drill", &["Bohrmaschine"]));

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let candidates = body["candidates"].as_array().expect("a list");
    assert_eq!(candidates.len(), 1, "{body}");
    assert_eq!(candidates[0]["id"], json!(german.to_string()));
    let score = candidates[0]["score"].as_f64().expect("a number");
    assert!(
        score > 0.85,
        "the best of the two terms is 0.894 and the first is 0.316; got {score}"
    );
}

/// The best score wins wherever the best name sits. Above, the best name is also the LAST term,
/// so "the last term wins" passed it; here the best name is in the middle, between two that
/// score the item low, so neither "first wins" nor "last wins" keeps it above the floor.
/// Mutation (A3): replace the `and_modify(max)` merge in `find::search` with `best.insert(id,
/// score)` (last term wins) -> `Akkuschrauber` scores it near 0 last, and the length assertion
/// fails.
#[sqlx::test]
async fn an_item_keeps_its_best_score_when_the_best_name_is_not_last(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let german = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrmaschine", "description": "Bohrmaschine drill" }),
    )
    .await;
    app.settle_embeddings().await;
    app.ai().set_body(&drafted(
        "Cordless drill",
        &["Bohrmaschine", "Akkuschrauber"],
    ));

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let candidates = body["candidates"].as_array().expect("a list");
    assert_eq!(candidates.len(), 1, "{body}");
    assert_eq!(candidates[0]["id"], json!(german.to_string()));
    let score = candidates[0]["score"].as_f64().expect("a number");
    assert!(
        score > 0.85,
        "the middle term's 0.894 is the best; got {score}"
    );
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
