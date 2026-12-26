//! Tests for the integration-test harness itself -- the part of it that a loaded build host broke.
//!
//! Every job in this repository now runs on four runner containers on one 16-core box. At load
//! 30-40 there, `#[sqlx::test]`'s own pool deadline (sqlx's thirty seconds, with a reaper that
//! closes an idle connection after one) started failing the *setup* of tests that are not about
//! timeouts at all, with `PoolTimedOut` out of `tests/common/mod.rs:276`. `common::acquire` is what
//! replaced that deadline with one chosen for this machine; these are its tests.
//!
//! The pools here are built with a deliberately tiny `acquire_timeout` and a single connection, so
//! what takes two minutes to demonstrate in CI takes half a second to demonstrate here: the
//! quantity under test is "does the harness outlast the pool's own deadline", not how long either
//! one is.

use crate::common;

use common::*;
use sqlx::PgPool;
use sqlx::postgres::PgPoolOptions;
use std::time::Duration;

/// A pool against the same database as `pool`, holding one connection and giving up on handing it
/// out after `acquire_timeout` -- with that connection already open and idle when this returns.
///
/// `acquire_timeout` bounds everything `pool.acquire()` does, not just the wait for a busy
/// connection: opening one (a fork on the server) and, by sqlx's default `test_before_acquire`,
/// pinging an idle one before handing it out. At 50 ms on a loaded CI runner neither fits. A ping
/// cut off by the deadline closes the connection, so every retry of `common::acquire` after that
/// had to open a fresh one in 50 ms, never did, and the harness gave up at its own two minutes
/// (PRs #228 and #232). So the one connection is opened outside the deadline -- by sqlx's
/// `min_connections` task, which allows itself five minutes, and only runs at once with no reaper
/// configured -- and handed out without a ping. What is left under `acquire_timeout` is the wait
/// for the connection while it is held, which is the one thing these tests are about.
async fn strict_pool(pool: &PgPool, acquire_timeout: Duration) -> PgPool {
    let strict = PgPoolOptions::new()
        .max_connections(1)
        .min_connections(1)
        .idle_timeout(None)
        .max_lifetime(None)
        .test_before_acquire(false)
        .acquire_timeout(acquire_timeout)
        .connect_lazy_with((*pool.connect_options()).clone());
    wait_until_idle(&strict, 1, LOCK_WAIT).await;
    strict
}

/// Releases `held` after `after`, and hands back the join handle so the test can be sure the
/// release happened rather than leaving a task to be cancelled at the end.
fn release_after<T: Send + 'static>(held: T, after: Duration) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        tokio::time::sleep(after).await;
        drop(held);
    })
}

/// `common::acquire` waits past the pool's own `acquire_timeout`; `pool.acquire()` does not.
///
/// Both halves are asserted, because only the pair says anything: without the first the test could
/// pass against a pool that was never busy, and without the second it would not say that the
/// harness differs from sqlx at all.
#[sqlx::test]
async fn acquire_outlasts_the_pools_own_deadline(pool: PgPool) {
    let strict = strict_pool(&pool, Duration::from_millis(50)).await;
    // Through the generous path, so this test's own setup cannot fail on the 50 ms deadline it is
    // about. `strict_pool` has opened the connection already; this takes it.
    let held = acquire(&strict).await;

    // The pool gives up while its only connection is held. Asserted BEFORE anything is scheduled
    // to release it, so no amount of load can let the connection come back early and turn this
    // into a pass that proves nothing.
    assert!(
        matches!(strict.acquire().await, Err(sqlx::Error::PoolTimedOut)),
        "the pool under test must be one that times out, or the next assertion proves nothing"
    );

    // The harness does not give up: it retries until the connection is free again, ten times the
    // pool's own deadline later.
    let releasing = release_after(held, Duration::from_millis(500));
    drop(acquire(&strict).await);

    releasing.await.unwrap();
}

/// `direct_member` is the helper whose first `.unwrap()` is `tests/common/mod.rs:276`, the line CI
/// reported `PoolTimedOut` from. It must survive a pool that has nothing to hand out yet.
#[sqlx::test]
async fn direct_member_survives_a_pool_with_nothing_to_give(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;

    let strict = strict_pool(&pool, Duration::from_millis(50)).await;
    let held = acquire(&strict).await;
    let releasing = release_after(held, Duration::from_millis(500));

    // Half a second of a busy pool against a 50 ms pool deadline: on `.execute(pool)` this panicked
    // with `PoolTimedOut` before the first insert ever ran.
    let member = direct_member(&strict, owner.inventory_id, "editor@example.com", "editor").await;
    assert!(!member.token.is_empty(), "the member got a usable token");

    // And the token it made is real: the helper wrote all three rows on the connection it took,
    // not just the first. Reading the inventory back needs the user, the membership and the token
    // together, so one 200 covers all three inserts.
    app.get(
        &format!("/inventories/{}", owner.inventory_id),
        &member.token,
    )
    .await
    .expect(http::StatusCode::OK);

    releasing.await.unwrap();
}

/// The harness's waits are deadlines for a hang, not calibrations against a machine.
///
/// The same guard `config.rs` puts on `Config::for_tests`. It is what stops someone "tidying" these
/// back to a value that looks reasonable on an idle laptop: on the CI host an individual test takes
/// 50-76 s under load, so anything under a minute here is a timing assertion about the build box
/// wearing the clothes of a correctness one.
#[test]
fn every_harness_wait_outlasts_a_loaded_build_host() {
    for (what, wait) in [
        ("a connection from the test pool", ACQUIRE_WAIT),
        ("a lock, or a request to reach one", LOCK_WAIT),
    ] {
        assert!(
            wait >= Duration::from_secs(120),
            "the harness waits {wait:?} for {what}; under two minutes is a calibration against an \
             idle machine, and CI does not run on one"
        );
    }
}
