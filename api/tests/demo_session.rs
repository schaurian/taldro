//! `POST /demo/session` (spec D3, D5, D8; plan Task 7): the guest, its copy, its session, and the
//! three limits on starting one. Every test builds both templates first, as boot does.
//!
//! Each test names, in its doc comment, the change to the implementation it exists to catch.

use crate::common;

use common::demo::{demo_ai_config, demo_config, guest, start};
use common::*;
use http::StatusCode;
use serde_json::json;
use sha2::{Digest, Sha256};
use sqlx::PgPool;
use std::time::{Duration, Instant};
use taldro::config::{Config, DemoConfig};
use taldro::demo::sweep;
use taldro::demo::template;
use time::OffsetDateTime;
use time::format_description::well_known::Rfc3339;

async fn demo_app(pool: &PgPool, config: Config) -> App {
    let app = App::with_config(pool.clone(), config);
    template::ensure_all(&app.state)
        .await
        .expect("the templates build");
    app
}

fn limits(starts_per_hour: u32, starts_per_day: u32, live_guests: u32) -> Config {
    Config {
        demo: Some(DemoConfig {
            starts_per_hour,
            starts_per_day,
            live_guests,
        }),
        ..demo_config()
    }
}

async fn count(pool: &PgPool, sql: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// A German demo: the guest, its "Zuhause" of 38 items, and a session that ends with it.
/// Mutation: `fetch_user` back to `demo_expires_at: None` -> the `demo_expires_at` assertions fail.
#[sqlx::test]
async fn a_demo_starts(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let res = start(&app, "203.0.113.5", "de").await;
    assert_eq!(res.status, StatusCode::CREATED, "body: {}", res.text());
    let body = res.json();
    assert_eq!(body["inventory"]["name"], "Zuhause");
    let token = body["token"].as_str().unwrap();
    let inv: uuid::Uuid = body["inventory"]["id"].as_str().unwrap().parse().unwrap();

    let list = app
        .get("/inventories", token)
        .await
        .expect(StatusCode::OK)
        .json();
    let list = list.as_array().unwrap();
    assert_eq!(list.len(), 1, "exactly the guest's copy: {list:?}");
    assert_eq!(list[0]["id"], inv.to_string());
    let items: i64 = sqlx::query_scalar(
        "select count(*) from items where inventory_id = $1 and deleted_at is null",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(items, 38);

    assert!(
        body["user"]["email"]
            .as_str()
            .unwrap()
            .ends_with("@demo.invalid"),
        "{}",
        body["user"]
    );
    assert_eq!(body["user"]["demo_expires_at"], body["expires_at"]);
    let expires = OffsetDateTime::parse(body["expires_at"].as_str().unwrap(), &Rfc3339).unwrap();
    let expected = OffsetDateTime::now_utc() + time::Duration::minutes(30);
    assert!(
        (expires - expected).abs() < time::Duration::seconds(5),
        "expires_at {expires} is not now + 30 minutes ({expected})"
    );
    let me = app.get("/me", token).await.expect(StatusCode::OK).json();
    assert_eq!(me["demo_expires_at"], body["expires_at"]);
}

/// `PATCH /me` answers the same `UserDto` as `GET /me`, the guest's end included.
/// Mutation: `update_me` back to `demo_expires_at: None` -> the assertion sees null.
#[sqlx::test]
async fn patch_me_says_when_the_guest_ends(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let g = guest(&app, "203.0.113.5", "en").await;
    let me = app
        .patch("/me", &g.token, json!({ "display_name": "Visitor" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(me["display_name"], "Visitor");
    assert_eq!(me["demo_expires_at"], g.expires_at.as_str());
}

/// MS3 (must-run): the session ends when the guest does, so the token extractor refuses it at
/// minute 30 without a line of new code on the request path.
/// Mutation: issue the token with `issue_token` (30 days) instead of `issue_token_until` -> the
/// token's expiry is now + 30 days and the equality breaks. Nothing else writes that column.
#[sqlx::test]
async fn the_token_dies_with_the_guest(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let g = guest(&app, "203.0.113.5", "en").await;
    let (token_expiry, guest_expiry): (OffsetDateTime, OffsetDateTime) = sqlx::query_as(
        "select t.expires_at, g.expires_at from api_tokens t join demo_guests g on g.user_id = t.user_id
          where t.user_id = $1",
    )
    .bind(g.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(token_expiry, guest_expiry);
    // And the extractor does refuse it once that moment has passed.
    sqlx::query(
        "update api_tokens set expires_at = now() - interval '1 second' where user_id = $1",
    )
    .bind(g.user_id)
    .execute(&pool)
    .await
    .unwrap();
    app.get("/me", &g.token)
        .await
        .expect(StatusCode::UNAUTHORIZED);
}

/// MS1 (must-run): five starts per rolling hour per /64, whatever addresses inside it are used.
/// Mutation: hash `ip.0` instead of `ip.network_key()` -> the sixth address is a new key and gets
/// 201.
#[sqlx::test]
async fn the_sixth_start_from_one_64_is_refused(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    for n in 1..=5 {
        guest(&app, &format!("2001:db8:1:2::{n}"), "en").await;
    }
    let res = start(&app, "2001:db8:1:2::ffff", "en").await;
    assert_eq!(
        res.status,
        StatusCode::TOO_MANY_REQUESTS,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "rate_limited");
    let retry = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .expect("retry_after_seconds");
    assert!((1..=3600).contains(&retry), "retry_after_seconds {retry}");
    assert_eq!(res.headers["retry-after"], retry.to_string());
    // The next /64 is somebody else.
    guest(&app, "2001:db8:1:3::1", "en").await;
}

/// MS2 (must-run): the day's starts are capped for the whole instance, and the answer says until
/// when: the next Europe/Berlin midnight.
/// Mutation: delete the `starts_today >= per_day` check -> the third start is 201 (neither the
/// per-network nor the live cap is reached).
#[sqlx::test]
async fn the_day_cap_says_demo_full(pool: PgPool) {
    let app = demo_app(&pool, limits(5, 2, 25)).await;
    guest(&app, "203.0.113.1", "en").await;
    guest(&app, "203.0.113.2", "de").await;
    let res = start(&app, "203.0.113.3", "en").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "demo_full");
    let retry: u64 = res.headers["retry-after"]
        .to_str()
        .unwrap()
        .parse()
        .unwrap();
    assert!(
        (1..=86_400 + 3_600).contains(&retry),
        "Retry-After {retry} is not until the next Berlin midnight"
    );
}

/// MS6: at most `live_guests` demos at once; a deleted guest frees its place.
/// Mutation: delete the `live >= live_guests` check -> the second start is 201.
#[sqlx::test]
async fn the_live_cap_says_demo_busy(pool: PgPool) {
    let app = demo_app(&pool, limits(5, 200, 1)).await;
    let first = guest(&app, "203.0.113.1", "en").await;
    let res = start(&app, "203.0.113.2", "en").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "demo_busy");
    assert_eq!(res.headers["retry-after"], "60");
    assert!(sweep::delete_guest(&pool, first.user_id).await.unwrap());
    guest(&app, "203.0.113.2", "en").await;
}

/// A refused start leaves no trace: no account, no guest, no start record.
/// Mutation: insert the start record before the per-network check -> `demo_starts` grows.
#[sqlx::test]
async fn a_refused_start_writes_nothing(pool: PgPool) {
    let app = demo_app(&pool, limits(1, 200, 25)).await;
    guest(&app, "203.0.113.5", "en").await;
    let before = (
        count(&pool, "select count(*) from users").await,
        count(&pool, "select count(*) from demo_guests").await,
        count(&pool, "select count(*) from demo_starts").await,
        count(&pool, "select count(*) from inventories").await,
    );
    start(&app, "203.0.113.5", "en")
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS);
    let after = (
        count(&pool, "select count(*) from users").await,
        count(&pool, "select count(*) from demo_guests").await,
        count(&pool, "select count(*) from demo_starts").await,
        count(&pool, "select count(*) from inventories").await,
    );
    assert_eq!(before, after);
}

/// The network is kept as a SHA-256 of its key, never as the address (spec *Privacy*).
/// Mutation: store the key itself -> the length and the hash assertions fail.
#[sqlx::test]
async fn the_address_is_not_stored(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    guest(&app, "203.0.113.5", "en").await;
    let network: Vec<u8> = sqlx::query_scalar("select network from demo_starts")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(network.len(), 32);
    assert_eq!(network, Sha256::digest(b"203.0.113.5").to_vec());
    let columns: Vec<String> = sqlx::query_scalar(
        "select column_name::text from information_schema.columns where table_name = 'demo_starts'",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    let mut columns = columns;
    columns.sort();
    assert_eq!(columns, ["created_at", "id", "network"]);
}

/// A guest has the taste's three AI actions, which needs a verified account: the taste refuses
/// an unconfirmed address.
/// Mutation: insert the guest with `email_verified_at` null -> the first draft is 403
/// `email_unverified`.
#[sqlx::test]
async fn a_guest_has_three_ai_actions(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), demo_ai_config(3, 50));
    template::ensure_all(&app.state).await.unwrap();
    let g = guest(&app, "203.0.113.5", "en").await;
    // A guest is asked like any account before its first AI action (App Store 5.1.2(i)).
    app.req("PUT", "/api/v1/me/ai-consent", Some(&g.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    let draft = format!("/inventories/{}/ai/draft", g.inventory_id);
    for _ in 0..3 {
        app.post(&draft, &g.token, photo_body())
            .await
            .expect(StatusCode::OK);
    }
    let res = app.post(&draft, &g.token, photo_body()).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "body: {}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
    let left = app
        .get("/me/ai", &g.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(left["taste_remaining"], 0);
}

/// A guest's copy can grow to 60 items, the demo's limit (spec D9), and no further.
/// Mutation: drop the `demo::items::check` call from the item create -> the 23rd create is 201.
#[sqlx::test]
async fn the_item_limit_is_sixty(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let g = guest(&app, "203.0.113.5", "en").await;
    let items = format!("/inventories/{}/items", g.inventory_id);
    for n in 0..22 {
        app.post(&items, &g.token, json!({ "name": format!("Extra {n}") }))
            .await
            .expect(StatusCode::CREATED);
    }
    let res = app
        .post(&items, &g.token, json!({ "name": "One too many" }))
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "body: {}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "demo_item_limit"
    );
    assert_eq!(res.json()["error"]["details"]["limit"], 60);
}

/// Two guests are two strangers: one's token does not reach the other's inventory.
/// Mutation: `copy_into` hands every guest the same inventory -> B reads A's.
#[sqlx::test]
async fn two_guests_do_not_see_each_other(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let a = guest(&app, "203.0.113.1", "en").await;
    let b = guest(&app, "203.0.113.2", "en").await;
    assert_ne!(a.inventory_id, b.inventory_id);
    app.get(&format!("/inventories/{}", a.inventory_id), &b.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    app.get(&format!("/inventories/{}/items", a.inventory_id), &b.token)
        .await
        .expect(StatusCode::NOT_FOUND);
}

/// The spec wants a start well under a second in a release build; the debug test build gets 3 s.
#[sqlx::test]
async fn a_start_is_fast(pool: PgPool) {
    let app = demo_app(&pool, demo_config()).await;
    let started = Instant::now();
    guest(&app, "203.0.113.5", "en").await;
    let took = started.elapsed();
    assert!(
        took < Duration::from_secs(3),
        "a start took {took:?} in the debug build (spec: < 1 s in release)"
    );
}

/// Without its templates a demo cannot start: the boot was broken, which is not the visitor's
/// doing, so the answer is 503 `unavailable` with no demo reason.
#[sqlx::test]
async fn without_templates_a_start_is_503(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let res = start(&app, "203.0.113.5", "en").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(count(&pool, "select count(*) from users").await, 0);
}
