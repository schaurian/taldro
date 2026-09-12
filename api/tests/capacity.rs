//! The process as a whole, not one request: the pixel budget, the memory budget every argon2
//! operation and image decode draws from, and the database waits that answer 503 instead of
//! hanging or failing as a 500. Spec sections 10, 11 and 12.

mod common;

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use sqlx::postgres::{PgConnectOptions, PgPoolOptions};
use std::sync::LazyLock;
use std::time::{Duration, Instant};
use taldro::capacity::{ARGON2_MIB, BLOCKING_BUDGET_MIB, RETRY_AFTER_SECS};
use taldro::config::Config;
use taldro::image::{GrayImage, ImageFormat, Luma, Rgba, RgbaImage};
use taldro::images::decode::{self, MAX_IMAGE_PIXELS};

/// A grayscale PNG, one byte a pixel: the cheapest real image to encode and to decode at a given
/// pixel count, which matters in an unoptimised build. Whether it is accepted depends on its
/// width times height alone.
fn gray_png_base64(w: u32, h: u32) -> String {
    let img = GrayImage::from_pixel(w, h, Luma([90u8]));
    let mut buf = std::io::Cursor::new(Vec::new());
    img.write_to(&mut buf, ImageFormat::Png).unwrap();
    STANDARD.encode(buf.into_inner())
}

/// Exactly the budget: 4 000 x 2 000 = 8 000 000 pixels, the largest image the API accepts.
static AT_BUDGET: LazyLock<String> = LazyLock::new(|| {
    assert_eq!(4_000 * 2_000, MAX_IMAGE_PIXELS);
    gray_png_base64(4_000, 2_000)
});

/// One pixel over it: 13 267 x 603 = 8 000 001.
static OVER_BUDGET: LazyLock<String> = LazyLock::new(|| {
    assert_eq!(13_267 * 603, MAX_IMAGE_PIXELS + 1);
    gray_png_base64(13_267, 603)
});

/// A test app whose budget wait is short, so the 503 it produces costs 100 ms rather than two
/// seconds. The total is the production one; the tests exhaust it by holding it.
fn app_with_short_wait(pool: PgPool) -> App {
    App::with_config(
        pool,
        Config {
            blocking_wait: Duration::from_millis(100),
            ..Config::for_tests()
        },
    )
}

#[track_caller]
fn expect_unavailable(res: &Resp) {
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(
        res.headers.get("retry-after").map(|v| v.to_str().unwrap()),
        Some(RETRY_AFTER_SECS.to_string().as_str()),
        "every 503 says when to come back"
    );
}

/// Fails the test, instead of hanging it, when a request waits on the database past any timeout
/// that should have bounded it.
async fn bounded(what: &str, fut: impl std::future::Future<Output = Resp>) -> Resp {
    tokio::time::timeout(Duration::from_secs(5), fut)
        .await
        .unwrap_or_else(|_| panic!("still waiting on {what} after 5 s: nothing bounded the wait"))
}

fn login_body(email: &str) -> Value {
    json!({ "email": email, "password": "correct horse", "token_name": "phone" })
}

// ---- The pixel budget (item 1) ----------------------------------------------------------------

/// The header is enough: an image one pixel over the budget is refused before a pixel of it is
/// decoded, on create and on update alike, and neither leaves anything behind.
#[sqlx::test]
async fn an_image_one_pixel_over_the_budget_is_413_on_create_and_update(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    let res = app
        .post(
            &items,
            &s.token,
            json!({ "name": "Panorama", "image": { "base64": *OVER_BUDGET } }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");
    let listed = app.get(&items, &s.token).await.json();
    assert_eq!(
        listed["items"].as_array().unwrap().len(),
        0,
        "a refused image must not leave an item behind"
    );

    let id = create_item(&app, &s, inv, json!({ "name": "Panorama" })).await;
    let res = app
        .patch(
            &format!("{items}/{id}"),
            &s.token,
            json!({ "name": "Renamed", "image": { "base64": *OVER_BUDGET } }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");
    let item = app.get(&format!("{items}/{id}"), &s.token).await.json();
    assert_eq!(item["name"], "Panorama", "a refused update writes nothing");
    assert!(item["image"].is_null());
}

/// The boundary is inclusive: an image of exactly the budget decodes and is stored, on create and
/// on update. This is the guard against a budget that refuses what it promises to take.
#[sqlx::test]
async fn an_image_exactly_at_the_budget_is_accepted_on_create_and_update(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    let created = app
        .post(
            &items,
            &s.token,
            json!({ "name": "Wide", "image": { "base64": *AT_BUDGET } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["image"]["width"], 4_000);
    assert_eq!(created["image"]["height"], 2_000);

    let id = create_item(&app, &s, inv, json!({ "name": "Later" })).await;
    let updated = app
        .patch(
            &format!("{items}/{id}"),
            &s.token,
            json!({ "image": { "base64": *AT_BUDGET } }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(updated["image"]["width"], 4_000);
    assert_eq!(updated["image"]["height"], 2_000);
    // The whole budget came back once both decodes were done.
    assert_eq!(
        app.state.budget.available_mib(),
        BLOCKING_BUDGET_MIB as usize
    );
}

// ---- The memory budget (item 2) ---------------------------------------------------------------

/// Held to the last MiB, the budget refuses every operation that hashes a password or decodes an
/// image with 503 `unavailable` and `Retry-After`, after waiting its bounded time rather than at
/// once. Released, the same requests succeed.
#[sqlx::test]
async fn an_exhausted_budget_answers_503_with_retry_after(pool: PgPool) {
    let app = app_with_short_wait(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let code = invite(&app, &s, inv, "editor").await;
    let image = json!({ "base64": png_base64() });

    let everything = app.state.budget.hold(BLOCKING_BUDGET_MIB).await;
    let started = Instant::now();
    let res = app
        .post_anon("/auth/login", login_body("owner@example.com"))
        .await;
    expect_unavailable(&res);
    assert!(
        started.elapsed() >= Duration::from_millis(100),
        "the budget waits its bounded time before refusing"
    );
    expect_unavailable(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "new@example.com", "password": "correct horse",
                    "display_name": "New", "invite_code": code }),
        )
        .await,
    );
    expect_unavailable(
        &app.post(
            "/me/password",
            &s.token,
            json!({ "current_password": "correct horse", "new_password": "battery staple" }),
        )
        .await,
    );
    expect_unavailable(
        &app.delete_with("/me", &s.token, json!({ "password": "correct horse" }))
            .await,
    );
    expect_unavailable(
        &app.post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Pic", "image": image }),
        )
        .await,
    );
    let id = create_item(&app, &s, inv, json!({ "name": "No image needs no budget" })).await;
    expect_unavailable(
        &app.patch(
            &format!("/inventories/{inv}/items/{id}"),
            &s.token,
            json!({ "image": image }),
        )
        .await,
    );

    drop(everything);
    app.post_anon("/auth/login", login_body("owner@example.com"))
        .await
        .expect(StatusCode::OK);
    app.post(
        &format!("/inventories/{inv}/items"),
        &s.token,
        json!({ "name": "Pic", "image": image }),
    )
    .await
    .expect(StatusCode::CREATED);
    register_with_invite(&app, &code, "new@example.com").await;
    assert_eq!(
        app.state.budget.available_mib(),
        BLOCKING_BUDGET_MIB as usize
    );
}

/// Spec section 5 has login verify an unknown email against a dummy hash so the answer does not
/// say whether the email exists; the budget must not undo that. Both paths ask for the same
/// permits through the same call: with one MiB less than an argon2 operation free, a known email,
/// an unknown one and a malformed one are all refused alike -- same status, same body, same
/// headers, same wait -- and with exactly an argon2 operation free, all are served.
#[sqlx::test]
async fn known_and_unknown_emails_take_the_same_permit(pool: PgPool) {
    let app = app_with_short_wait(pool);
    bootstrap(&app).await;
    let emails = ["owner@example.com", "nobody@example.com", "not an email"];

    let held = app
        .state
        .budget
        .hold(BLOCKING_BUDGET_MIB - (ARGON2_MIB - 1))
        .await;
    let mut refusals = Vec::new();
    for email in emails {
        let started = Instant::now();
        let res = app.post_anon("/auth/login", login_body(email)).await;
        expect_unavailable(&res);
        assert!(
            started.elapsed() >= Duration::from_millis(100),
            "{email}: refused only after the same bounded wait"
        );
        let mut body = res.json();
        body["error"]["request_id"] = Value::Null;
        let mut headers = res.headers.clone();
        headers.remove("x-request-id");
        refusals.push((body, headers));
    }
    assert!(
        refusals.windows(2).all(|w| w[0] == w[1]),
        "a known and an unknown email must be refused indistinguishably: {refusals:#?}"
    );
    drop(held);

    let _held = app
        .state
        .budget
        .hold(BLOCKING_BUDGET_MIB - ARGON2_MIB)
        .await;
    app.post_anon("/auth/login", login_body("owner@example.com"))
        .await
        .expect(StatusCode::OK);
    for email in &emails[1..] {
        let res = app.post_anon("/auth/login", login_body(email)).await;
        assert_eq!(
            res.status,
            StatusCode::UNAUTHORIZED,
            "{email}: {}",
            res.text()
        );
        assert_eq!(res.code(), "invalid_credentials");
    }
}

// ---- Pool exhaustion (item 3) -----------------------------------------------------------------

/// No connection free within the acquire timeout is the server at capacity, not a bug: 503
/// `unavailable` with `Retry-After`, on an authenticated route and on the anonymous login alike.
#[sqlx::test]
async fn an_exhausted_pool_answers_503_not_500(
    pool_options: PgPoolOptions,
    connect_options: PgConnectOptions,
) {
    let pool = pool_options
        .max_connections(1)
        .acquire_timeout(Duration::from_millis(200))
        .connect_with(connect_options)
        .await
        .unwrap();
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    let held = pool.acquire().await.unwrap();
    expect_unavailable(&app.get("/me", &s.token).await);
    expect_unavailable(
        &app.post_anon("/auth/login", login_body("owner@example.com"))
            .await,
    );
    drop(held);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

// ---- Bounded database waits (item 4) ----------------------------------------------------------

/// A writer queued behind the inventory lock gives up at `lock_timeout` with 503, instead of
/// holding its pooled connection for as long as the holder likes. The request is itself bounded
/// here, so a missing lock timeout fails this test rather than hanging it.
#[sqlx::test]
async fn a_writer_waiting_past_the_lock_timeout_answers_503(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        Config {
            lock_timeout: Duration::from_millis(200),
            ..Config::for_tests()
        },
    );
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Box" })).await;

    // What `lock_inventory` takes, held by another transaction.
    let mut holder = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(inv.to_string())
        .execute(&mut *holder)
        .await
        .unwrap();

    let started = Instant::now();
    expect_unavailable(
        &bounded(
            "the inventory lock",
            app.post(
                &format!("/inventories/{inv}/items"),
                &s.token,
                json!({ "name": "Queued" }),
            ),
        )
        .await,
    );
    assert!(started.elapsed() >= Duration::from_millis(200));
    expect_unavailable(
        &bounded(
            "the inventory lock",
            app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token),
        )
        .await,
    );

    holder.rollback().await.unwrap();
    app.post(
        &format!("/inventories/{inv}/items"),
        &s.token,
        json!({ "name": "Queued" }),
    )
    .await
    .expect(StatusCode::CREATED);
}

/// Every connection the production pool opens carries `statement_timeout`, and a statement that
/// runs into it -- here an inventory rename waiting on a row lock, which no `lock_timeout`
/// covers -- answers 503, not 500. Migrations run without it and do not leave it lifted.
#[sqlx::test]
async fn pooled_connections_carry_the_statement_timeout(
    _pool_options: PgPoolOptions,
    connect_options: PgConnectOptions,
) {
    let config = Config {
        statement_timeout: Duration::from_millis(300),
        ..Config::for_tests()
    };
    let pool = taldro::db::pool_options(&config)
        .connect_with(taldro::db::connect_options(&config, connect_options))
        .await
        .unwrap();
    taldro::db::migrate(&pool).await.unwrap();
    let setting: String = sqlx::query_scalar("show statement_timeout")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(setting, "300ms", "and still set after migrating");

    let app = App::with_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let mut holder = pool.begin().await.unwrap();
    sqlx::query("select 1 from inventories where id = $1 for update")
        .bind(inv)
        .execute(&mut *holder)
        .await
        .unwrap();
    let res = bounded(
        "the inventory row lock",
        app.patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": "Loft" }),
        ),
    )
    .await;
    expect_unavailable(&res);
    holder.rollback().await.unwrap();
    app.patch(
        &format!("/inventories/{inv}"),
        &s.token,
        json!({ "name": "Loft" }),
    )
    .await
    .expect(StatusCode::OK);
}

/// A lock wait that Postgres breaks itself, rather than one that runs out `lock_timeout`, is the
/// same 503: SQLSTATE 40P01 is the database saying this pair of transactions cannot both proceed,
/// not a bug in the handler.
///
/// `DELETE /me` is the one route that can meet it. It freezes the account's `users` row before it
/// locks the inventories that row leads to, and that is the reverse of the order every insert
/// referencing both tables takes -- `invites` and `memberships` each declare `inventory_id` before
/// their `users` column, so their referential-integrity triggers fire inventory first and take
/// `inventories` in KEY SHARE before `users`. The inversion is deliberate (the freeze is what makes
/// the membership set final) but it means a client firing a delete and an invite for the same
/// account at once can produce a cycle. Left unclassified that cycle is a 500 `internal`: a page
/// for an operator, and a code no client retries. Here it must be 503 `unavailable` with
/// `Retry-After`, which is exactly what it is -- transient, and correct on the next attempt.
#[sqlx::test]
async fn a_deadlocked_request_answers_503_rather_than_500(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    // A second owner, so the deletion is not stopped by `last_owner` before it reaches the lock.
    direct_member(&pool, inv, "o2@example.com", "owner").await;

    // The first half of an insert referencing both tables: `inventories` in KEY SHARE.
    let mut inserting = pool.begin().await.unwrap();
    sqlx::query("select id from inventories where id = $1 for key share")
        .bind(inv)
        .execute(&mut *inserting)
        .await
        .unwrap();

    let deleting = tokio::spawn({
        let app = App::new(pool.clone());
        let token = s.token.clone();
        async move {
            app.delete_with("/me", &token, json!({ "password": "correct horse" }))
                .await
        }
    });
    // The deletion now holds `users` FOR UPDATE and is queued on the inventory row above. Which of
    // the two backends Postgres cancels is the one whose `deadlock_timeout` fires with the cycle
    // already in place, and that is the deletion's: it starts waiting a full second (the default
    // `deadlock_timeout`) before the statement below closes the cycle, and the check is one-shot.
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;

    // The second half of that insert: `users` in KEY SHARE, which the deletion holds exclusively.
    // Returns once the deletion has been cancelled and has rolled its lock back.
    sqlx::query("select id from users where id = $1 for key share")
        .bind(s.user_id)
        .execute(&mut *inserting)
        .await
        .unwrap();
    inserting.rollback().await.unwrap();

    expect_unavailable(&deleting.await.unwrap());
    // And the account is still there: a cancelled transaction deleted nothing.
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

// ---- A permit is held for as long as its blocking work runs, and no longer (items 2's promise) --
//
// Both tests below fail if the permit is released too early. `capacity::acquire` moves the permit
// into the `spawn_blocking` closure so it is dropped when that thread is done with the memory --
// not the instant it is acquired, and not when the request future is dropped, which on a timeout
// or a client disconnect is earlier. The exhausted-budget tests above cannot see this: they hold
// the budget from the outside, so acquisition fails whether or not the permit is then held, and a
// permit dropped right after acquiring gives the budget straight back either way. These watch the
// budget's free MiB while real work runs.

/// A nearly-8 MP RGBA PNG whose smooth horizontal gradient compresses to ~160 KB -- well under the
/// image limit as base64 -- yet still takes a fifth of a second or more to decode, since a decode
/// writes all 8 million pixels whatever the file compressed to. That gives a wide window in which
/// its permit is observably held.
fn big_gradient_png_base64() -> String {
    let (w, h) = (3266u32, 2449u32); // 7 998 434 px, just under the 8 MP budget
    let img = RgbaImage::from_fn(w, h, |x, _| {
        let v = (x >> 4) as u8;
        Rgba([v, v, 128, 255])
    });
    let mut buf = std::io::Cursor::new(Vec::new());
    img.write_to(&mut buf, ImageFormat::Png).unwrap();
    STANDARD.encode(buf.into_inner())
}

/// A login holds its argon2 permit for the whole verify and does not give it back when the request
/// is abandoned mid-hash. Fails under a permit dropped right after acquiring (the budget never
/// drops), and under a permit held by the request future rather than the blocking thread (aborting
/// the request releases memory the hash still uses).
#[sqlx::test]
async fn a_login_holds_its_argon2_permit_until_the_hash_is_done(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    let budget = app.state.budget.clone();
    let total = BLOCKING_BUDGET_MIB as usize;
    assert_eq!(budget.available_mib(), total, "the budget starts whole");

    // Drive the login on another task so this one can watch the budget while it runs.
    let driver = App {
        router: app.router.clone(),
        state: app.state.clone(),
    };
    let login = tokio::spawn(async move {
        driver
            .post_anon("/auth/login", login_body("owner@example.com"))
            .await
            .status
    });

    // While the hash runs, exactly one argon2 weight is held.
    let started = Instant::now();
    while budget.available_mib() == total {
        assert!(
            !login.is_finished(),
            "the login finished without ever holding the budget: the permit is not held while \
             the hash runs"
        );
        assert!(
            started.elapsed() < Duration::from_secs(30),
            "the hash never started"
        );
        tokio::time::sleep(Duration::from_micros(200)).await;
    }
    assert_eq!(
        budget.available_mib(),
        total - ARGON2_MIB as usize,
        "one argon2 weight is held while the hash runs"
    );

    // Abandon the request mid-hash. The blocking thread cannot be cancelled and still holds the
    // memory, so the permit -- moved into it -- must not come back yet.
    login.abort();
    let _ = login.await;
    assert_eq!(
        budget.available_mib(),
        total - ARGON2_MIB as usize,
        "an aborted request must not release the memory its blocking thread is still using"
    );

    // But it is released once that thread finishes: nothing leaks.
    let started = Instant::now();
    while budget.available_mib() != total {
        assert!(
            started.elapsed() < Duration::from_secs(30),
            "the permit was never released: the budget leaked {} MiB",
            total - budget.available_mib()
        );
        tokio::time::sleep(Duration::from_millis(5)).await;
    }
}

/// The same contract for an image decode, whose permit is far larger (over 100 MiB). Holding a
/// decode's permit in the request future rather than its blocking thread would let an abandoned
/// upload free memory a live decode still uses -- the very thing the memory budget must not allow.
#[sqlx::test]
async fn a_decode_holds_its_permit_until_the_decode_is_done(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let budget = app.state.budget.clone();
    let total = BLOCKING_BUDGET_MIB as usize;

    let image = big_gradient_png_base64();
    // The permit a decode of this image takes is well over half the budget: an unmistakable drop.
    let bytes = STANDARD.decode(&image).unwrap();
    let cost = decode::probe(&bytes).unwrap().cost_mib(bytes.len()) as usize;
    assert!(
        cost >= 100,
        "an 8 MP decode should weigh over 100 MiB, weighed {cost}"
    );
    // Wait for the whole budget back after bootstrap's hash.
    while budget.available_mib() != total {
        tokio::time::sleep(Duration::from_millis(5)).await;
    }

    let driver = App {
        router: app.router.clone(),
        state: app.state.clone(),
    };
    let create = tokio::spawn(async move {
        driver
            .post(
                &format!("/inventories/{inv}/items"),
                &s.token,
                json!({ "name": "Big", "image": { "base64": image } }),
            )
            .await
            .status
    });

    let started = Instant::now();
    while budget.available_mib() == total {
        assert!(
            !create.is_finished(),
            "the decode finished without ever holding the budget"
        );
        assert!(
            started.elapsed() < Duration::from_secs(30),
            "the decode never started"
        );
        tokio::time::sleep(Duration::from_micros(200)).await;
    }
    assert_eq!(
        budget.available_mib(),
        total - cost,
        "the decode's whole weight is held while it runs"
    );

    // Abandon the request mid-decode; the blocking thread runs on and still holds the pixels.
    create.abort();
    let _ = create.await;
    assert_eq!(
        budget.available_mib(),
        total - cost,
        "an aborted upload must not release the memory its decode is still using"
    );

    let started = Instant::now();
    while budget.available_mib() != total {
        assert!(
            started.elapsed() < Duration::from_secs(30),
            "the decode's permit was never released"
        );
        tokio::time::sleep(Duration::from_millis(5)).await;
    }
}
