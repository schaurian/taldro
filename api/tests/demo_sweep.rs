//! Deleting demo guests at 30 minutes and the nightly reset (spec D4, D10, D11; plan Task 8).
//!
//! Each test names, in its doc comment, the change to the implementation it exists to catch.

use crate::common;

use common::demo::{Guest, demo_ai_config, demo_config, guest};
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::demo::{sweep, template};
use time::OffsetDateTime;
use time::macros::datetime;
use uuid::Uuid;

async fn demo_app(pool: &PgPool) -> App {
    let app = App::with_config(pool.clone(), demo_config());
    template::ensure_all(&app.state)
        .await
        .expect("the templates build");
    app
}

async fn count(pool: &PgPool, sql: &str, id: Uuid) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .bind(id)
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn expire(pool: &PgPool, g: &Guest) {
    sqlx::query(
        "update demo_guests set expires_at = now() - interval '1 second' where user_id = $1",
    )
    .bind(g.user_id)
    .execute(pool)
    .await
    .unwrap();
}

/// Every row that names the account or its inventory, by table: what must be zero after it goes.
async fn traces(pool: &PgPool, g: &Guest) -> Vec<(&'static str, i64)> {
    let mut out = Vec::new();
    for (table, sql) in [
        ("users", "select count(*) from users where id = $1"),
        (
            "api_tokens",
            "select count(*) from api_tokens where user_id = $1",
        ),
        (
            "memberships",
            "select count(*) from memberships where user_id = $1",
        ),
        (
            "demo_guests",
            "select count(*) from demo_guests where user_id = $1",
        ),
    ] {
        out.push((table, count(pool, sql, g.user_id).await));
    }
    for (table, sql) in [
        (
            "inventories",
            "select count(*) from inventories where id = $1",
        ),
        (
            "items",
            "select count(*) from items where inventory_id = $1",
        ),
        (
            "item_images",
            "select count(*) from item_images g join items i on i.id = g.item_id where i.inventory_id = $1",
        ),
        (
            "item_tags",
            "select count(*) from item_tags where inventory_id = $1",
        ),
        (
            "ai_threads",
            "select count(*) from ai_threads where inventory_id = $1",
        ),
    ] {
        out.push((table, count(pool, sql, g.inventory_id).await));
    }
    out
}

async fn templates_intact(pool: &PgPool) {
    let rows: Vec<(String, i64)> = sqlx::query_as(
        "select t.lang, (select count(*) from items i where i.inventory_id = t.inventory_id
                                                    and i.deleted_at is null)
           from demo_templates t order by t.lang",
    )
    .fetch_all(pool)
    .await
    .unwrap();
    assert_eq!(rows, [("de".to_owned(), 38), ("en".to_owned(), 38)]);
}

/// MS4 (must-run): at 30 minutes the guest goes with everything it owned -- a new photo, a
/// trashed item, an Ask thread, its tags, numbers, tokens and membership.
/// Mutation: delete the `delete from inventories …` statement in `delete_guest` -> the user goes
/// but its inventory, items and images stay (inventories have no foreign key to users).
#[sqlx::test]
async fn expiry_deletes_every_row_the_guest_owned(pool: PgPool) {
    let app = demo_app(&pool).await;
    let g = guest(&app, "203.0.113.5", "en").await;
    let items = format!("/inventories/{}/items", g.inventory_id);
    app.post(
        &items,
        &g.token,
        json!({ "name": "My bike", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await
    .expect(StatusCode::CREATED);
    let trashed = app
        .post(&items, &g.token, json!({ "name": "Old lamp" }))
        .await
        .expect(StatusCode::CREATED)
        .id();
    app.delete(&format!("{items}/{trashed}"), &g.token).await;
    sqlx::query(
        "insert into ai_threads (id, inventory_id, user_id, title) values ($1, $2, $3, 'Where is the drill?')",
    )
    .bind(Uuid::now_v7())
    .bind(g.inventory_id)
    .bind(g.user_id)
    .execute(&pool)
    .await
    .unwrap();
    let before = traces(&pool, &g).await;
    assert!(
        before.iter().all(|(_, n)| *n > 0),
        "the guest has a row in every table: {before:?}"
    );

    expire(&pool, &g).await;
    assert_eq!(sweep::delete_expired(&pool).await.unwrap(), 1);
    let after = traces(&pool, &g).await;
    assert!(after.iter().all(|(_, n)| *n == 0), "left behind: {after:?}");
    app.get("/me", &g.token)
        .await
        .expect(StatusCode::UNAUTHORIZED);
}

/// Deleting one guest touches nobody else: another, live guest and both templates keep every row.
/// Mutation: drop `where user_id = $1` from the membership subquery of `delete_guest` -> the live
/// guest's inventory goes too.
#[sqlx::test]
async fn expiry_leaves_others_alone(pool: PgPool) {
    let app = demo_app(&pool).await;
    let gone = guest(&app, "203.0.113.1", "en").await;
    let stays = guest(&app, "203.0.113.2", "de").await;
    let before = traces(&pool, &stays).await;
    expire(&pool, &gone).await;
    assert_eq!(sweep::delete_expired(&pool).await.unwrap(), 1);
    assert_eq!(traces(&pool, &stays).await, before);
    templates_intact(&pool).await;
    app.get("/me", &stays.token).await.expect(StatusCode::OK);
}

/// A guest inside its 30 minutes is not swept.
/// Mutation: `expires_at > now()` in the sweep's select -> the live guest goes.
#[sqlx::test]
async fn a_live_guest_is_not_swept(pool: PgPool) {
    let app = demo_app(&pool).await;
    let g = guest(&app, "203.0.113.5", "en").await;
    assert_eq!(sweep::delete_expired(&pool).await.unwrap(), 0);
    assert_eq!(
        count(
            &pool,
            "select count(*) from demo_guests where user_id = $1",
            g.user_id
        )
        .await,
        1
    );
}

/// `delete_guest` deletes guests only: a registered account is never touched.
/// Mutation: drop the `demo_guests` lookup -> the account is deleted.
#[sqlx::test]
async fn only_guests_are_deleted(pool: PgPool) {
    let app = demo_app(&pool).await;
    let inventory_id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Home')")
        .bind(inventory_id)
        .execute(&pool)
        .await
        .unwrap();
    let s = direct_member(&pool, inventory_id, "owner@example.com", "owner").await;
    assert!(!sweep::delete_guest(&pool, s.user_id).await.unwrap());
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// MS5 (must-run): a deleted guest's AI actions still fill the instance's day, so deleting guests
/// cannot reopen the cap; and no account id stays on the ledger (privacy: `forget_account`).
/// Mutation: add `delete from ai_usage where user_id = $1` to `delete_guest` -> the day's count
/// empties and B's draft is 200. (Removing the `forget_account` call instead leaves A's id in
/// `spender` and the last assertion fails.)
#[sqlx::test]
async fn a_deleted_guest_still_counts_toward_the_ai_day(pool: PgPool) {
    let app = App::with_ai_config(pool.clone(), demo_ai_config(3, 2));
    template::ensure_all(&app.state).await.unwrap();
    let a = guest(&app, "203.0.113.1", "en").await;
    // Guests are asked like any account before their first AI action (App Store 5.1.2(i)).
    app.req("PUT", "/api/v1/me/ai-consent", Some(&a.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    let draft = |g: &Guest| format!("/inventories/{}/ai/draft", g.inventory_id);
    for _ in 0..2 {
        app.post(&draft(&a), &a.token, photo_body())
            .await
            .expect(StatusCode::OK);
    }
    assert!(sweep::delete_guest(&pool, a.user_id).await.unwrap());
    let b = guest(&app, "203.0.113.2", "en").await;
    app.req("PUT", "/api/v1/me/ai-consent", Some(&b.token), None)
        .await
        .expect(StatusCode::NO_CONTENT);
    let res = app.post(&draft(&b), &b.token, photo_body()).await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
    let (rows, named): (i64, i64) = sqlx::query_as(
        "select count(*), count(*) filter (where user_id = $1 or spender = $1) from ai_usage",
    )
    .bind(a.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(rows, 2, "the spend record is kept");
    assert_eq!(named, 0, "and no longer names the deleted guest");
}

async fn guests(pool: &PgPool) -> i64 {
    sqlx::query_scalar("select count(*) from demo_guests")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// MS7: the reset waits for 03:00 in Berlin, then runs once that day.
/// Mutation: drop `and extract(hour …) >= 3` from the claim -> the 02:30 call runs it.
#[sqlx::test]
async fn no_reset_before_three(pool: PgPool) {
    let app = demo_app(&pool).await;
    guest(&app, "203.0.113.5", "en").await;
    // 02:30 in Berlin (CEST, UTC+2).
    assert!(
        !sweep::reset_if_due(&app.state, datetime!(2026-10-14 00:30 UTC))
            .await
            .unwrap()
    );
    assert_eq!(guests(&pool).await, 1, "nothing ran");
    // 03:05 in Berlin.
    assert!(
        sweep::reset_if_due(&app.state, datetime!(2026-10-14 01:05 UTC))
            .await
            .unwrap()
    );
    assert_eq!(guests(&pool).await, 0, "every guest, live ones too");
    assert!(
        !sweep::reset_if_due(&app.state, datetime!(2026-10-14 05:00 UTC))
            .await
            .unwrap()
    );
}

/// Once per Berlin calendar day, the day taken from Postgres' time zone data -- across midnight
/// UTC and across the end of summer time.
/// Mutation: read the hour in UTC (drop `at time zone 'Europe/Berlin'` from the hour check) ->
/// 01:05 UTC is hour 1 and the first call is refused.
#[sqlx::test]
async fn the_reset_runs_once_per_berlin_day(pool: PgPool) {
    let app = demo_app(&pool).await;
    let due = |at: OffsetDateTime| {
        let state = app.state.clone();
        async move { sweep::reset_if_due(&state, at).await.unwrap() }
    };
    assert!(due(datetime!(2026-10-14 01:05 UTC)).await);
    assert!(
        !due(datetime!(2026-10-14 21:59 UTC)).await,
        "23:59 Berlin, same day"
    );
    assert!(
        due(datetime!(2026-10-15 01:00 UTC)).await,
        "03:00 Berlin, the next day"
    );
    // Summer time ends on 2026-10-25: 02:30 UTC is 03:30 CET.
    assert!(due(datetime!(2026-10-25 02:30 UTC)).await);
    assert!(!due(datetime!(2026-10-25 02:45 UTC)).await, "once");
}

/// MS8: the reset deletes inventories nobody is a member of, but never the templates (which have
/// no members either).
/// Mutation: drop the `not exists (… demo_templates …)` clause of the orphan delete -> the
/// templates go and only the final `ensure` would bring new ones back, under new ids.
#[sqlx::test]
async fn the_reset_keeps_the_templates(pool: PgPool) {
    let app = demo_app(&pool).await;
    let before: Vec<Uuid> =
        sqlx::query_scalar("select inventory_id from demo_templates order by lang")
            .fetch_all(&pool)
            .await
            .unwrap();
    let orphan = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Left behind')")
        .bind(orphan)
        .execute(&pool)
        .await
        .unwrap();
    assert!(
        sweep::reset_if_due(&app.state, datetime!(2026-10-14 01:05 UTC))
            .await
            .unwrap()
    );
    let after: Vec<Uuid> =
        sqlx::query_scalar("select inventory_id from demo_templates order by lang")
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(
        after, before,
        "the same template inventories, not rebuilt ones"
    );
    templates_intact(&pool).await;
    assert_eq!(
        count(
            &pool,
            "select count(*) from inventories where id = $1",
            orphan
        )
        .await,
        0
    );
}

/// Start records live two days, for the per-network window, and then go.
/// Mutation: drop the `demo_starts` delete -> the three-day-old row stays.
#[sqlx::test]
async fn the_reset_drops_old_starts(pool: PgPool) {
    let app = demo_app(&pool).await;
    for age in ["3 days", "1 hour"] {
        sqlx::query(sqlx::AssertSqlSafe(format!(
            "insert into demo_starts (id, network, created_at)
             values ($1, '\\x00'::bytea, now() - interval '{age}')"
        )))
        .bind(Uuid::now_v7())
        .execute(&pool)
        .await
        .unwrap();
    }
    assert!(
        sweep::reset_if_due(&app.state, datetime!(2026-10-14 01:05 UTC))
            .await
            .unwrap()
    );
    let left: i64 = sqlx::query_scalar(
        "select count(*) from demo_starts where created_at > now() - interval '2 hours'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    let all: i64 = sqlx::query_scalar("select count(*) from demo_starts")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!((left, all), (1, 1));
}

/// The reset re-verifies the templates and rebuilds a damaged one.
/// Mutation: drop the `ensure_all` call from the reset -> the template stays one item short.
#[sqlx::test]
async fn the_reset_rebuilds_a_damaged_template(pool: PgPool) {
    let app = demo_app(&pool).await;
    sqlx::query(
        "delete from items where id = (select i.id from items i join demo_templates t
                                         on t.inventory_id = i.inventory_id
                                        where t.lang = 'en'
                                          and not exists (select 1 from items c where c.parent_id = i.id)
                                        order by i.id limit 1)",
    )
    .execute(&pool)
    .await
    .unwrap();
    assert!(
        sweep::reset_if_due(&app.state, datetime!(2026-10-14 01:05 UTC))
            .await
            .unwrap()
    );
    let count: i32 = sqlx::query_scalar("select item_count from demo_templates where lang = 'en'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(count, 38);
    templates_intact(&pool).await;
}
