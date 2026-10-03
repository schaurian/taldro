//! The absence gate (#408): on a "maybe", and only then, one more provider call asks whether any
//! of the floored top five is the thing in the photograph. "None" makes the answer "nothing"; any
//! pick leaves the shipped list exactly as it was; any failure leaves the "maybe".
//!
//! `FakeEmbedder` is a bag of hashed words: two items named and described exactly as the drafted
//! term are both at cosine 1.0, which `decide` answers "maybe" with both (no margin); one such item
//! alone is `sure`.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::provider::Usage;
use taldro::config::{AiAccess, Config};

/// A draft whose search term is its name and nothing else.
fn drafted(name: &str) -> String {
    json!({
        "name": name,
        "description": "",
        "properties": {},
        "tags": [],
        "confidence": 0.8,
        "from_image": ["name"],
        "alternatives": [],
    })
    .to_string()
}

const VERIFY_USAGE: Usage = Usage {
    input_tokens: 1417,
    output_tokens: 8,
};

/// An inventory holding `n` items that all read exactly like the drafted term, its id, and the
/// item ids in creation order.
async fn household(app: &App, s: &Session, n: usize) -> (uuid::Uuid, Vec<String>) {
    let inv = create_inventory(app, s, "Haushalt").await;
    let mut ids = Vec::new();
    for _ in 0..n {
        let id = create_item(
            app,
            s,
            inv,
            json!({ "name": "Cordless drill", "description": "Cordless drill" }),
        )
        .await;
        ids.push(id.to_string());
    }
    create_item(
        app,
        s,
        inv,
        json!({ "name": "Kerzen", "description": "Haushaltskerzen" }),
    )
    .await;
    app.settle_embeddings().await;
    app.ai().set_body(&drafted("Cordless drill"));
    (inv, ids)
}

async fn find(app: &App, s: &Session, inv: uuid::Uuid) -> Value {
    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK)
    .json()
}

fn ids(body: &Value) -> Vec<String> {
    let mut ids: Vec<String> = body["candidates"]
        .as_array()
        .expect("a list")
        .iter()
        .map(|c| c["id"].as_str().unwrap().to_owned())
        .collect();
    ids.sort();
    ids
}

/// A "maybe" the verification answers "none of them" is "nothing": no candidates, not sure, and
/// the draft still comes back for "Create it from this photo".
/// **MUST-RUN mutation:** ignore the verification (`if verified_absent(..)` -> `if false`) -> the
/// two candidates come back and the emptiness assertion fails.
#[sqlx::test]
async fn a_maybe_the_verification_rejects_is_nothing(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let (inv, _) = household(&app, &s, 2).await;
    app.ai().set_verify_body(r#"{"match":0}"#, VERIFY_USAGE);

    let body = find(&app, &s, inv).await;

    assert_eq!(app.ai().schema_names(), ["find", "find_verify"]);
    assert_eq!(body["candidates"], json!([]), "{body}");
    assert_eq!(body["sure"], json!(false));
    assert_eq!(body["matched"], json!("meaning"));
    assert_eq!(body["draft"]["name"], json!("Cordless drill"));
    // Names only, numbered: the question the provider saw.
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(
        prompt.ends_with(
            "The entries:\n1. Cordless drill\n2. Cordless drill\n\nWhich entry is the thing in the photograph? 0 if none is."
        ),
        "{prompt}"
    );
}

/// Any pick leaves the shipped "maybe" exactly as it was: the same candidates, still not sure.
/// **MUST-RUN mutation:** narrow to the pick (`Vec::new()` branch keeps only `kept[pick]`, or the
/// pick sets `sure`) -> the ids or the `sure` assertion fails.
#[sqlx::test]
async fn a_maybe_the_verification_picks_from_is_unchanged(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let (inv, mut items) = household(&app, &s, 2).await;
    app.ai().set_verify_body(r#"{"match":2}"#, VERIFY_USAGE);

    let body = find(&app, &s, inv).await;

    assert_eq!(app.ai().schema_names(), ["find", "find_verify"]);
    items.sort();
    assert_eq!(ids(&body), items, "{body}");
    assert_eq!(body["sure"], json!(false));
}

/// `sure` and an empty answer never make the second call.
/// **MUST-RUN mutation:** drop `!sure &&` from the gate's condition -> the sure find calls
/// `find_verify` and, answered "none", loses its answer; the first assertion fails.
#[sqlx::test]
async fn only_a_maybe_is_verified(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let (inv, items) = household(&app, &s, 1).await;
    app.ai().set_verify_body(r#"{"match":0}"#, VERIFY_USAGE);

    let body = find(&app, &s, inv).await;
    assert_eq!(app.ai().schema_names(), ["find"], "sure: {body}");
    assert_eq!(body["sure"], json!(true));
    assert_eq!(ids(&body), items);

    // Nothing near: an empty answer has nothing to verify.
    app.ai().set_body(&drafted("Fahrradhelm"));
    let body = find(&app, &s, inv).await;
    assert_eq!(body["candidates"], json!([]), "{body}");
    assert_eq!(app.ai().schema_names(), ["find", "find"]);
}

/// The word path (no embeddings) is never `sure` and never verified: its scores are reciprocal
/// ranks, and the gate was measured on the meaning path only.
/// Guarded twice: the gate's `matched == FindMatch::Meaning`, and `verify_shown`'s cosine floor,
/// which no reciprocal-rank score reaches, so the shown list is empty and no call is made.
/// Mutation (run 2026-10-03): dropping the first guard alone SURVIVES, because of the second.
#[sqlx::test]
async fn the_word_path_is_never_verified(pool: PgPool) {
    let words = App::with_ai(pool);
    let w = bootstrap(&words).await;
    let winv = create_inventory(&words, &w, "Haushalt").await;
    for _ in 0..2 {
        create_item(&words, &w, winv, json!({ "name": "Cordless drill" })).await;
    }
    words.ai().set_body(&drafted("Cordless drill"));
    words.ai().set_verify_body(r#"{"match":0}"#, VERIFY_USAGE);
    let body = find(&words, &w, winv).await;
    assert_eq!(body["matched"], json!("words"));
    assert_eq!(ids(&body).len(), 2, "{body}");
    assert_eq!(words.ai().schema_names(), ["find"]);
}

/// Whatever goes wrong with the verification, the "maybe" stands: a timeout, a provider failure,
/// and an answer outside the list. A failure the provider billed is still on the bill.
/// **MUST-RUN mutation:** fail closed (`Err(e) => ... Ok(true)` in `verified_absent`) -> the
/// timeout's find comes back empty and the first ids assertion fails.
#[sqlx::test]
async fn a_failed_verification_keeps_the_maybe(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let (inv, mut items) = household(&app, &s, 2).await;
    items.sort();

    app.ai().fail_verify_timeout();
    let body = find(&app, &s, inv).await;
    assert_eq!(ids(&body), items, "timeout: {body}");

    app.ai()
        .fail_verify_upstream("overloaded", Some(VERIFY_USAGE));
    let body = find(&app, &s, inv).await;
    assert_eq!(ids(&body), items, "upstream: {body}");

    app.ai().set_verify_body(r#"{"match":7}"#, VERIFY_USAGE);
    let body = find(&app, &s, inv).await;
    assert_eq!(ids(&body), items, "out of range: {body}");
    assert_eq!(body["sure"], json!(false));

    // Three finds, three actions; the timeout reported no tokens and adds no row, the other two
    // were billed and each adds one under its own action.
    let (rows, actions): (i64, i64) =
        sqlx::query_as("select count(*), count(distinct action_id) from ai_usage")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!((rows, actions), (5, 3));
}

/// A verified find is ONE action: the second call is attached to the first's reservation, with
/// its own tokens, and the allowance moves by one.
/// **MUST-RUN mutation (money):** record the verification with `ledger::reserve` + settle instead
/// of `ledger::attach` -> the second find is refused `ai_allowance_used` and the distinct-action
/// count is 2.
#[sqlx::test]
async fn a_verified_find_is_one_action(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 2;
    let (app, _embedder) = App::with_ai_and_embeddings_config(
        pool.clone(),
        config,
        taldro::ai::embed::fake::FakeEmbedder::new(),
    );
    let s = bootstrap(&app).await;
    let (inv, _) = household(&app, &s, 2).await;
    app.ai().set_verify_body(r#"{"match":0}"#, VERIFY_USAGE);

    find(&app, &s, inv).await;

    let rows: Vec<(uuid::Uuid, uuid::Uuid, String, String, i32, i32)> = sqlx::query_as(
        "select id, action_id, kind, outcome, input_tokens, output_tokens from ai_usage order by id",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    assert_eq!(rows.len(), 2, "two calls, two rows: {rows:?}");
    assert_eq!(rows[0].0, rows[0].1, "the first row is the action");
    assert_eq!(rows[1].1, rows[0].0, "the second is attached to it");
    assert_eq!((rows[1].2.as_str(), rows[1].3.as_str()), ("find", "ok"));
    assert_eq!(
        (rows[1].4, rows[1].5),
        (1417, 8),
        "with the verification's own tokens"
    );
    assert_eq!(
        taldro::ai::ledger::taste_remaining(&pool, app.ai_config(), s.user_id)
            .await
            .unwrap(),
        Some(1),
        "one action of two spent"
    );
    // The second action still fits.
    find(&app, &s, inv).await;
}
