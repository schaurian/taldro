//! The person's permission to send their content to the AI provider (App Store 5.1.2(i)):
//! `PUT`/`DELETE /me/ai-consent`, shown in `GET /me/ai`, and enforced by the server on every AI
//! route -- a client that never asks cannot send anything.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn photo() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

/// Every route that dials the provider, with a body it would otherwise answer.
fn ai_routes(inv: Uuid) -> Vec<(String, Value)> {
    vec![
        (format!("/inventories/{inv}/ai/draft"), photo()),
        (format!("/inventories/{inv}/ai/find"), photo()),
        (
            format!("/inventories/{inv}/ai/ask"),
            json!({ "question": "Where is the drill?" }),
        ),
        (
            format!("/inventories/{inv}/ai/receipt"),
            json!({ "source": { "kind": "text", "text": "Baumarkt Kessler\nAkku-Bohrschrauber 129,00\nSumme 129,00 EUR" } }),
        ),
    ]
}

async fn usage_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn assert_all_refused(app: &App, s: &Session, pool: &PgPool) {
    for (path, body) in ai_routes(s.inventory_id) {
        let res = app.post(&path, &s.token, body).await;
        assert_eq!(res.status, StatusCode::FORBIDDEN, "{path}: {}", res.text());
        assert_eq!(
            res.json()["error"]["details"]["reason"],
            json!("ai_consent_required"),
            "{path}"
        );
    }
    assert_eq!(app.ai().calls(), 0, "nothing reached the provider");
    assert_eq!(usage_rows(pool).await, 0, "nothing was reserved");
}

/// A new account (and an existing one: nothing is backfilled) has not allowed AI, so every AI
/// route refuses it with the reason a client turns into the permission dialog, and NOTHING is sent
/// or reserved. Granting opens them; `GET /me/ai` says so.
/// Mutation (must-run, privacy): drop the `consent::require` call in `ledger::reserve` -> the draft
/// answers 200 and `assert_eq!(res.status, StatusCode::FORBIDDEN, ...)` fails.
#[sqlx::test]
async fn ai_routes_refuse_until_the_account_allows_ai(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap_without_ai_consent(&app).await;

    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["ai_consent_at"], Value::Null, "not asked yet is null");
    assert_all_refused(&app, &s, &pool).await;

    app.req("PUT", "/api/v1/me/ai-consent", Some(&s.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(mine["ai_consent_at"].is_string(), "{mine}");

    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        photo(),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(app.ai().calls(), 1);
}

/// Taking it back closes every route again from the next request on, and `GET /me/ai` goes back
/// to null; granting again opens them.
/// Mutation (must-run, privacy): make `revoke` a no-op (`set ai_consent_at = ai_consent_at`) ->
/// the draft after the DELETE answers 200 and the FORBIDDEN assertion fails.
#[sqlx::test]
async fn revoking_closes_every_ai_route_again(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;

    app.delete("/me/ai-consent", &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["ai_consent_at"], Value::Null);
    assert_all_refused(&app, &s, &pool).await;

    app.req("PUT", "/api/v1/me/ai-consent", Some(&s.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.post(
        &format!("/inventories/{}/ai/draft", s.inventory_id),
        &s.token,
        photo(),
    )
    .await
    .expect(StatusCode::OK);
}

/// A second grant keeps the time of the first: that is when the person said yes. And the
/// permission is one account's, never another's.
/// Mutation: `set ai_consent_at = now()` in `grant` -> the timestamps differ.
#[sqlx::test]
async fn a_grant_is_idempotent_and_per_account(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap_without_ai_consent(&app).await;
    let other = direct_member(&pool, s.inventory_id, "b@example.com", "editor").await;
    sqlx::query("update users set ai_consent_at = null where id = $1")
        .bind(other.user_id)
        .execute(&pool)
        .await
        .unwrap();

    app.req("PUT", "/api/v1/me/ai-consent", Some(&s.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    let first = app.get("/me/ai", &s.token).await.json()["ai_consent_at"].clone();
    tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    app.req("PUT", "/api/v1/me/ai-consent", Some(&s.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me/ai", &s.token).await.json()["ai_consent_at"],
        first
    );

    let theirs = app.get("/me/ai", &other.token).await.json();
    assert_eq!(
        theirs["ai_consent_at"],
        Value::Null,
        "the owner's yes is not theirs"
    );
}
