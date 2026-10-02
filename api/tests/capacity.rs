//! The process as a whole, not one request: the pixel budget, the memory budget every argon2
//! operation and image decode draws from, and the database waits that answer 503 instead of
//! hanging or failing as a 500. Spec sections 10, 11 and 12.

use crate::common;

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
///
/// A tripwire for a wait that nothing ends, not a measurement of one that does: the request it
/// wraps is meant to give up in a fraction of this, and what it is guarding against is a wait with
/// no bound at all.
///
/// It used to allow five seconds, and five seconds is inside the noise of a single write on the CI
/// host. Measured there against Postgres 18.6 with nothing contending and the box quiet: an
/// uncontended PATCH returning 200 took 1.023 s and 1.423 s, against 0.637 ms for a GET on the same
/// pool and token, with `pg_stat_activity` showing the backend in `wait_event=WalSync`. The cost is
/// the write's WAL fsync, and a backend inside fsync cannot be preempted by `statement_timeout` --
/// it is not executing a statement that can be cancelled. So a correctly bounded 1 s lock wait plus
/// one commit already approaches five seconds, and CI duly tripped the old tripwire on a request
/// that was being bounded exactly as designed.
///
/// The bound itself was never in doubt and was verified separately: `statement_timeout` arrives as a
/// client-source startup parameter, survives a transaction, a rollback, an aborted transaction and a
/// return to the pool, and does bound a row-lock wait -- a blocked `update inventories` aborts at
/// 1.0011 s with SQLSTATE 57014, and at 10.011 s on the production 10 s setting.
async fn bounded(what: &str, fut: impl std::future::Future<Output = Resp>) -> Resp {
    tokio::time::timeout(LOCK_WAIT, fut)
        .await
        .unwrap_or_else(|_| {
            panic!("still waiting on {what} after {LOCK_WAIT:?}: nothing bounded the wait")
        })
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
///
/// The production pool, with the one thing this test needs changed about it -- how many
/// connections it may open -- and nothing else. The acquire timeout used to be 200 ms, and that is
/// what made this test fail on loaded CI runners while the code it guards was working:
/// `acquire_timeout` bounds *getting* a connection, which is opening the first one and sqlx's ping
/// before it hands one out as much as it is waiting for a busy one, and the registration below ran
/// through the same deadline. Caught in the act while fixing #62, on w0 at 32-way parallelism under
/// coverage: `PoolTimedOut` out of the line that *builds* the pool, 200 ms not being enough to open
/// one connection. The refusals now cost `db::ACQUIRE_TIMEOUT` instead, so they are fired together
/// -- two clients meeting a server at capacity, which is the situation anyway -- and the test waits
/// that out once rather than twice.
#[sqlx::test]
async fn an_exhausted_pool_answers_503_not_500(
    _pool_options: PgPoolOptions,
    connect_options: PgConnectOptions,
) {
    // The production acquire timeout, which is the deadline under test here and the one value
    // `Config::for_tests` puts out of reach -- no test that is not this one has any business
    // meeting it. Everything else is the test configuration.
    let config = Config {
        acquire_timeout: taldro::db::ACQUIRE_TIMEOUT,
        ..Config::for_tests()
    };
    let pool = taldro::db::pool_options(&config)
        .max_connections(1)
        .connect_lazy_with(taldro::db::connect_options(&config, connect_options));
    let app = App::on_pool(pool.clone(), config);
    // This pool's one connection, opened before anything below is under a deadline. Its own
    // `acquire_timeout` -- the subject of this test -- would otherwise bound the open, and on w0
    // under load an open has taken longer than the five seconds production allows for it.
    wait_until_connected(&pool, LOCK_WAIT).await;
    let s = bootstrap(&app).await;

    // Held for longer than either acquire below can wait, so both of them can only time out. The
    // connection is idle first, so taking it is a pop off the pool rather than another open.
    wait_until_idle(&pool, 1, LOCK_WAIT).await;
    let held = pool.acquire().await.unwrap();
    let (authenticated, anonymous) = tokio::join!(
        app.get("/me", &s.token),
        app.post_anon("/auth/login", login_body("owner@example.com")),
    );
    expect_unavailable(&authenticated);
    expect_unavailable(&anonymous);
    drop(held);

    // The refusal is not sticky: the connection goes back to the pool, and the same pool serves the
    // same request again. Waiting for it to be idle first leaves the acquire below nothing to wait
    // on, rather than racing the task that returns it.
    wait_until_idle(&pool, 1, LOCK_WAIT).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);

    // This pool is the test's own, so closing it is the test's own job: `#[sqlx::test]` drops the
    // database next, and a connection still open on it would fail that `drop database`.
    pool.close().await;
}

/// The app under test keeps the connection it opened, so no request of any test pays for opening
/// one -- which is the only thing that can spend a pool's `acquire_timeout` when one request runs
/// at a time, and therefore the only way a test that is about the trash or a NUL byte can read
/// back 503 `unavailable` on a busy machine.
///
/// `#[sqlx::test]`'s own pool closes a connection one second after it goes idle and keeps no
/// minimum, which is right for a test's own queries and wrong under an app: it makes nearly every
/// request a fresh connect, and a connect is a fork on the server bounded by a deadline the test
/// never chose. This fails if the app is ever handed that pool again: three idle seconds and the
/// connection would be gone.
#[sqlx::test]
async fn the_app_keeps_its_pooled_connection_rather_than_reopening_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let app_pool = app.state.pool.clone();
    wait_until_idle(&app_pool, 1, LOCK_WAIT).await;
    // The harness's pool given a connection of its own, so both are measured over the same three
    // seconds. Nothing waits for it to go idle: an idle connection it has already reaped reads as
    // zero here too, and only *keeping* one can fail the assertion below.
    sqlx::query("select 1").execute(&pool).await.unwrap();

    // Three seconds: past `#[sqlx::test]`'s one-second idle timeout and past the reaper's period,
    // which is that timeout, several times over.
    tokio::time::sleep(Duration::from_secs(3)).await;
    assert!(
        app_pool.num_idle() >= 1,
        "the app's pool closed its connection while it sat idle, so the next request has to open \
         one -- and opening one is what a busy server cannot do inside any deadline"
    );
    // And the reason it has a pool of its own, pinned so that it is noticed if sqlx ever changes
    // it: under the harness's pool the same three seconds leave nothing to serve the next request.
    assert_eq!(
        pool.num_idle(),
        0,
        "`#[sqlx::test]`'s pool kept its idle connection; if that is now its behaviour, the pool \
         the app builds for itself may no longer be needed"
    );

    // Only *how many* are idle is asserted, never how many the pool holds: a request can be
    // holding two at once and legitimately open a second. `/me` does -- the auth extractor's
    // connection is returned by the task that drops it, which can run after the handler has
    // already asked for the one it reads the account with.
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

/// The statement timeout the test below watches fire, on a pool of its own.
///
/// It has to be short, because the test waits it out; there is no value it could be too *short*
/// for, because the statement it fires on queues on a row lock held until afterwards. A second
/// rather than the 300 ms this used to be: it costs the test nothing, it stays well under
/// `LOCK_TIMEOUT` so a cancellation here can only be the statement timeout and never a lock one,
/// and it leaves three orders of magnitude between the deadline and the housekeeping statements
/// sqlx runs on that pool on the side.
const STRICT_STATEMENT_TIMEOUT: Duration = Duration::from_secs(1);

/// Every connection the production pool opens carries `statement_timeout`, and a statement that
/// runs into it -- here an inventory rename waiting on a row lock, whose `lock_timeout` is the test
/// configuration's ten minutes, so only the statement timeout can end the wait -- answers 503, not
/// 500. Migrations run without it and do not leave it lifted.
///
/// Two pools, because a statement timeout is a deadline on *every* statement its connection runs,
/// and this test needs one statement cancelled and a dozen others left alone. It used to put
/// 300 ms on the single pool it had, which is a 300 ms server-side deadline on the registration
/// that sets the test up, on the rename that must succeed at the end, and on every statement
/// inside them. On a CI runner sharing a node with two other jobs an ordinary insert takes longer
/// than that, and the test went red with nothing wrong: the failure in issue #62 is this test's
/// own last assertion reading back a 503 its own timeout had produced. So the short timeout now
/// lives on a pool that runs exactly one request, the one that has to be cancelled -- and if that
/// request's earlier statements are cancelled too, on a machine slow enough for it, the answer is
/// still the same 503 this asserts. Everything that must succeed runs on a pool carrying the
/// production timeout, the one every other test in this suite already runs under.
#[sqlx::test]
async fn pooled_connections_carry_the_statement_timeout(
    _pool_options: PgPoolOptions,
    connect_options: PgConnectOptions,
) {
    let config = Config::for_tests();
    let pool = taldro::db::pool_options(&config).connect_lazy_with(taldro::db::connect_options(
        &config,
        connect_options.clone(),
    ));
    wait_until_connected(&pool, LOCK_WAIT).await;
    taldro::db::migrate(&pool).await.unwrap();
    // `pg_settings` reports the value in milliseconds; `show` picks a unit and would tie this
    // assertion to which one Postgres thinks is nicest for the number configured.
    let setting: String =
        sqlx::query_scalar("select setting from pg_settings where name = 'statement_timeout'")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        setting,
        config.statement_timeout.as_millis().to_string(),
        "a pooled connection carries the timeout, and still carries it after migrating"
    );

    let app = App::on_pool(pool.clone(), config.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    // The same pool the production code builds, with the one value under test made short, and its
    // connection opened here rather than inside the request below: opening one is a fork on the
    // server, and on a loaded runner that is seconds the cancellation under test would otherwise
    // be blamed for.
    let strict = Config {
        statement_timeout: STRICT_STATEMENT_TIMEOUT,
        ..config.clone()
    };
    let strict_pool = taldro::db::pool_options(&strict)
        .connect_lazy_with(taldro::db::connect_options(&strict, connect_options));
    wait_until_connected(&strict_pool, LOCK_WAIT).await;
    let strict_app = App::on_pool(strict_pool.clone(), strict);

    let mut holder = pool.begin().await.unwrap();
    sqlx::query("select 1 from inventories where id = $1 for update")
        .bind(inv)
        .execute(&mut *holder)
        .await
        .unwrap();
    let res = bounded(
        "the inventory row lock",
        strict_app.patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": "Loft" }),
        ),
    )
    .await;
    expect_unavailable(&res);
    holder.rollback().await.unwrap();

    // Nothing was wrong but the lock: with it gone the same rename goes through. On the production
    // pool, not the strict one -- a request that has to succeed has no business running under a
    // deadline this test invented, and that a pool goes on serving after answering a 503 is what
    // `a_writer_waiting_past_the_lock_timeout_answers_503` above proves, on one pool, with no
    // deadline on the request that must succeed at all.
    app.patch(
        &format!("/inventories/{inv}"),
        &s.token,
        json!({ "name": "Loft" }),
    )
    .await
    .expect(StatusCode::OK);

    // Both pools are the test's own, so closing them is the test's own job: `#[sqlx::test]` drops
    // the database next, and a connection still open on it would fail that `drop database`.
    pool.close().await;
    strict_pool.close().await;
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
///
/// **Who is cancelled is decided by the test, not by the scheduler (#308).** Postgres cancels the
/// backend whose deadlock check finds the cycle, and each backend checks ONCE, `deadlock_timeout`
/// after it starts a wait. This test used to let the deletion start waiting first and close the
/// cycle from the test's own transaction afterwards: when that took longer than the deletion's
/// one second -- a loaded CI host -- the deletion's one check had already run on half a cycle,
/// the test's own check found the whole one, and the test's transaction was the one cancelled.
/// Two things now make the deletion the only possible victim:
///
/// - The DELETION closes the cycle. A third transaction holds the `users` row first, so the
///   deletion's freeze queues on it and heads that row's queue; the test's half-insert queues
///   behind the deletion; and only then is the row let go. The deletion takes it and goes on to the
///   inventory the half-insert holds -- the last edge of the cycle is its own wait, so its check,
///   a second later, always sees the whole cycle, however long the setup took.
/// - The half-insert never checks: its `deadlock_timeout` is an hour, far past anything here.
///
/// Mutation: answer 40P01 as a 500 (drop `DEADLOCK_DETECTED` from `From<sqlx::Error>`) -> the
/// status assertion in `expect_unavailable` reads 500.
#[sqlx::test]
async fn a_deadlocked_request_answers_503_rather_than_500(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    // A second owner, so the deletion is not stopped by `last_owner` before it reaches the lock.
    direct_member(&pool, inv, "o2@example.com", "owner").await;

    // The half-insert's first half: `inventories` in KEY SHARE, as a referential-integrity trigger
    // takes it. Its own deadlock check is pushed out of this test's reach, so it cannot be the
    // backend that finds the cycle -- and so it cannot be the one cancelled.
    let mut inserting = pool.begin().await.unwrap();
    sqlx::query("set local deadlock_timeout = '1h'")
        .execute(&mut *inserting)
        .await
        .unwrap();
    sqlx::query("select id from inventories where id = $1 for key share")
        .bind(inv)
        .execute(&mut *inserting)
        .await
        .unwrap();

    // Something else already holds the account row, so the deletion's freeze has to queue.
    let mut holding = pool.begin().await.unwrap();
    sqlx::query("select id from users where id = $1 for update")
        .bind(s.user_id)
        .execute(&mut *holding)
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
    // The deletion is first in the account row's queue.
    wait_until_blocked(&pool, 1).await;

    // The half-insert's second half: `users` in KEY SHARE. It queues behind the deletion, and
    // returns only once the deletion has been cancelled and has rolled its lock back.
    let user_id = s.user_id;
    let second_half = tokio::spawn(async move {
        sqlx::query("select id from users where id = $1 for key share")
            .bind(user_id)
            .execute(&mut *inserting)
            .await
            .map(|_| inserting)
    });
    wait_until_blocked(&pool, 2).await;

    // Let the row go. The deletion takes it, then waits on the inventory the half-insert holds:
    // its own wait closes the cycle.
    holding.rollback().await.unwrap();

    expect_unavailable(&bounded("the deadlock", async { deleting.await.unwrap() }).await);
    let inserting = second_half
        .await
        .unwrap()
        .expect("the half-insert is never the one cancelled");
    inserting.rollback().await.unwrap();
    // And the account is still there: a cancelled transaction deleted nothing.
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// Waits until `n` backends of this test's database are waiting on a lock. The deadlock test's
/// setup is an order of queued waits, and each step must be queued before the next one starts.
async fn wait_until_blocked(pool: &PgPool, n: i64) {
    let deadline = Instant::now() + LOCK_WAIT;
    // One connection for the whole poll, through `acquire`, for the reason
    // `wait_until_lock_blocked` gives: a loaded box must fail this on its own deadline, not on the
    // pool's.
    let mut conn = acquire(pool).await;
    loop {
        let blocked: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
              where datname = current_database()
                and wait_event_type = 'Lock'
                and pid <> pg_backend_pid()",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if blocked >= n {
            return;
        }
        assert!(
            Instant::now() < deadline,
            "{blocked} of {n} backends were waiting on a lock after {LOCK_WAIT:?}"
        );
        tokio::time::sleep(Duration::from_millis(20)).await;
    }
}

// ---- A permit is held for as long as its blocking work runs, and no longer (items 2's promise) --
//
// Both tests below fail if the permit is released too early. `capacity::acquire` moves the permit
// into the `spawn_blocking` closure so it is dropped when that thread is done with the memory --
// not the instant it is acquired, and not when the request future is dropped, which on a timeout
// or a client disconnect is earlier. The exhausted-budget tests above cannot see this: they hold
// the budget from the outside, so acquisition fails whether or not the permit is then held, and a
// permit dropped right after acquiring gives the budget straight back either way. These watch the
// budget's free MiB while the blocking work is pending.
//
// Neither may race the blocking work. Until 2026-09-28 they watched a real hash (or decode) run and
// aborted the request "mid-hash", which assumed the watching task reaches `abort` before the
// blocking thread finishes. On a starved CI runner it does not: run 36375636487 spent 33 s in the
// login test, the hash finished first and gave its permit back, and line 800 saw a whole budget --
// a correct product failing its own test. So the blocking work is now made to WAIT: every thread
// the blocking pool may start is parked first (`ParkedBlockingPool`), the request's closure queues
// behind them holding its permit, and it runs only when the test lets it. No wall-clock ordering
// is assumed anywhere; the remaining time bounds are hang detectors.

/// A hang detector for the waits below, not a performance budget: generous, because a starved
/// runner stretches every wall-clock interval by an unknown factor.
const HANG: Duration = Duration::from_secs(120);

/// Every thread tokio's blocking pool may start, occupied until this is dropped, so blocking work
/// handed to the pool in the meantime QUEUES instead of running.
///
/// `#[sqlx::test]` runs the test on `tokio::runtime::Builder::new_current_thread().enable_all()`
/// (sqlx-core 0.8 `rt::test_block_on`), whose blocking pool is capped at tokio's default
/// `max_blocking_threads`, 512 (`runtime/builder.rs`: "The default value is 512."). A queued
/// closure still owns what was moved into it: dropping the request future drops only the
/// `JoinHandle`, which detaches the task rather than cancelling it.
///
/// Dropped on every way out, a panic included, so a failing test never leaves the runtime's
/// shutdown waiting on parked threads.
struct ParkedBlockingPool {
    release: std::sync::Arc<(std::sync::Mutex<bool>, std::sync::Condvar)>,
}

const MAX_BLOCKING_THREADS: usize = 512;

impl ParkedBlockingPool {
    async fn park() -> ParkedBlockingPool {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use std::sync::{Arc, Condvar, Mutex};
        let release = Arc::new((Mutex::new(false), Condvar::new()));
        let started = Arc::new(AtomicUsize::new(0));
        for _ in 0..MAX_BLOCKING_THREADS {
            let release = Arc::clone(&release);
            let started = Arc::clone(&started);
            // Detached on purpose: each returns as soon as `release` is set.
            drop(tokio::task::spawn_blocking(move || {
                started.fetch_add(1, Ordering::SeqCst);
                let (lock, cvar) = &*release;
                let mut go = lock.lock().unwrap();
                while !*go {
                    go = cvar.wait(go).unwrap();
                }
            }));
        }
        let parked = ParkedBlockingPool { release };
        // All of them RUNNING at once is the proof that every thread is taken: a closure only
        // starts on a thread of its own, and none of these gives its thread back until released.
        let t = Instant::now();
        while started.load(Ordering::SeqCst) < MAX_BLOCKING_THREADS {
            assert!(
                t.elapsed() < HANG,
                "only {} of {MAX_BLOCKING_THREADS} blocking threads started",
                started.load(Ordering::SeqCst)
            );
            tokio::time::sleep(Duration::from_millis(5)).await;
        }
        parked
    }
}

impl Drop for ParkedBlockingPool {
    fn drop(&mut self) {
        let (lock, cvar) = &*self.release;
        // A poisoned lock still holds the flag; set it either way.
        *lock.lock().unwrap_or_else(|e| e.into_inner()) = true;
        cvar.notify_all();
    }
}

/// Polls until `done` holds, failing after [`HANG`] with `what`.
async fn until(what: &str, mut done: impl FnMut() -> bool) {
    let t = Instant::now();
    while !done() {
        assert!(t.elapsed() < HANG, "{what}");
        tokio::time::sleep(Duration::from_millis(1)).await;
    }
}

/// Brings `request` to the point where it has taken its permit and handed its blocking work to the
/// pool -- which cannot run it -- and returns the parked pool.
///
/// The request is parked on the budget first, by holding all of it, so everything it does before
/// its blocking work (reading the account, probing the image, and the one `spawn_blocking` a decode
/// runs before its permit) happens while the pool is still free; nothing but the permitted closure
/// is left for after the park. Releasing the hold then hands the waiter its permit, and
/// `waiting()` falling to zero says the request's task has been polled past `acquire` -- and,
/// since `spawn_blocking` follows `acquire` in the same poll on this single-threaded runtime,
/// past handing its closure over.
async fn park_at_blocking_work(
    budget: &taldro::capacity::Budget,
    request: &tokio::task::JoinHandle<StatusCode>,
) -> ParkedBlockingPool {
    let total = BLOCKING_BUDGET_MIB;
    let hold = budget.hold(total).await;
    // `hold` itself counted as waiting until it was granted; from here the count is the request.
    until("the request never queued for its permit", || {
        budget.waiting() == 1 || request.is_finished()
    })
    .await;
    assert!(
        !request.is_finished(),
        "the request finished without asking the budget for a permit"
    );
    let parked = ParkedBlockingPool::park().await;
    drop(hold);
    until("the request never took its permit", || {
        budget.waiting() == 0
    })
    .await;
    parked
}

/// A nearly-8 MP RGBA PNG whose smooth horizontal gradient compresses to ~160 KB -- well under the
/// image limit as base64 -- and whose decode weighs well over half the budget: an unmistakable
/// drop when its permit is taken.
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
/// is abandoned before the hash is done. Fails under a permit dropped right after acquiring (the
/// budget never drops), and under a permit held by the request future rather than the blocking
/// thread (aborting the request releases memory the hash still needs).
#[sqlx::test]
async fn a_login_holds_its_argon2_permit_until_the_hash_is_done(pool: PgPool) {
    let app = App::new(pool);
    bootstrap(&app).await;
    let budget = app.state.budget.clone();
    let total = BLOCKING_BUDGET_MIB as usize;
    assert_eq!(budget.available_mib(), total, "the budget starts whole");

    // Drive the login on another task so this one can watch the budget while it is pending.
    let driver = App {
        router: app.router.clone(),
        state: app.state.clone(),
        mail: app.mail.clone(),
        ai: app.ai.clone(),
    };
    let login = tokio::spawn(async move {
        driver
            .post_anon("/auth/login", login_body("owner@example.com"))
            .await
            .status
    });
    let parked = park_at_blocking_work(&budget, &login).await;

    // The hash is handed over and cannot have run: exactly one argon2 weight is held for it.
    assert!(
        !login.is_finished(),
        "the login finished while no blocking thread was free"
    );
    assert_eq!(
        budget.available_mib(),
        total - ARGON2_MIB as usize,
        "one argon2 weight is held while the hash is pending"
    );

    // Abandon the request. The blocking work cannot be cancelled and will still need the memory,
    // so the permit -- moved into it -- must not come back.
    login.abort();
    let _ = login.await;
    assert_eq!(
        budget.available_mib(),
        total - ARGON2_MIB as usize,
        "an aborted request must not release the memory its blocking thread is still using"
    );

    // But it is released once that work has run: nothing leaks.
    drop(parked);
    until(
        "the argon2 permit was never released: the budget leaked",
        || budget.available_mib() == total,
    )
    .await;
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
    until("bootstrap's hash never gave the budget back", || {
        budget.available_mib() == total
    })
    .await;

    let driver = App {
        router: app.router.clone(),
        state: app.state.clone(),
        mail: app.mail.clone(),
        ai: app.ai.clone(),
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
    let parked = park_at_blocking_work(&budget, &create).await;

    assert!(
        !create.is_finished(),
        "the upload finished while no blocking thread was free"
    );
    assert_eq!(
        budget.available_mib(),
        total - cost,
        "the decode's whole weight is held while it is pending"
    );

    // Abandon the request; the decode will still run and still needs the pixels' memory.
    create.abort();
    let _ = create.await;
    assert_eq!(
        budget.available_mib(),
        total - cost,
        "an aborted upload must not release the memory its decode is still using"
    );

    drop(parked);
    until("the decode's permit was never released", || {
        budget.available_mib() == total
    })
    .await;
}
