//! What a client asks before it draws an AI button, and what it shows beside one.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};

/// A server with no provider says so in three booleans, and says nothing else different: this is
/// the "AI is invisible when no provider is configured" rule, as a client reads it.
/// Mutation: report `drafts: true` unconditionally -> the first assertion fails.
#[sqlx::test]
async fn without_a_provider_the_server_offers_no_ai(pool: PgPool) {
    let app = App::new(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info["ai"],
        json!({ "drafts": false, "ask": false, "smart_search": false, "generic": false })
    );
    let s = bootstrap(&app).await;
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine, json!({ "access": "all", "taste_remaining": null }));
}

/// With a provider: drafts on, ask still off -- it is not in this release and a client must not
/// draw a chat that answers 404 -- and the generic label as configured.
/// Mutation: report `ask: state.ai.is_some()` -> the `"ask": false` assertion fails.
#[sqlx::test]
async fn with_a_provider_drafts_are_on_and_ask_is_not(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info["ai"],
        json!({ "drafts": true, "ask": false, "smart_search": false, "generic": true })
    );
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").generic = false;
    let frontier = App::with_ai_config(pool, config);
    let info = frontier
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["generic"], false);
}

/// The counter a client shows as "12 free drafts left": it falls with every action and stops at
/// zero rather than going negative.
/// Mutation: report `taste_actions` instead of the remainder -> the `2` assertion fails.
#[sqlx::test]
async fn me_ai_counts_down_the_taste_allowance(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 3;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine, json!({ "access": "taste", "taste_remaining": 3 }));
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        json!({ "image": { "base64": png_base64() } }),
    )
    .await
    .expect(StatusCode::OK);
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["taste_remaining"], 2);

    // Spend the rest and one more: the counter floors at zero, because "-1 drafts left" is not a
    // sentence.
    for _ in 0..2 {
        app.post(
            &format!("/inventories/{}/ai/draft", s.inventory_id),
            &s.token,
            json!({ "image": { "base64": png_base64() } }),
        )
        .await;
    }
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["taste_remaining"], 0);
}

/// An unlimited address has no counter to show, which is `null` and not a large number: a client
/// that reads a number draws a number.
/// Mutation: return `Some(actions)` for an unlimited address -> the `null` assertion fails.
#[sqlx::test]
async fn an_unlimited_address_has_no_counter(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.unlimited_emails = vec!["owner@example.com".to_owned()];
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine, json!({ "access": "taste", "taste_remaining": null }));
}

/// `/me/ai` is about the caller, so it needs the caller.
/// Mutation: take no extractor -> the 401 assertion fails.
#[sqlx::test]
async fn me_ai_needs_a_bearer(pool: PgPool) {
    let app = App::with_ai(pool);
    let res = app.req("GET", "/api/v1/me/ai", None, None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
}
