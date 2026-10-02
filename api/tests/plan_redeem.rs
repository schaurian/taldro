//! `POST /me/plan/redeem` and `DELETE /me/plan`: a key becomes a claim, a renewal replaces its
//! predecessor, and no account can take a customer another account holds.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::{Connection, PgPool};
use std::sync::Arc;
use taldro::config::{Config, IpLimit};
use taldro::plan::key::{Claims, Plan};
use taldro::plan::testing::TestSigner;
use time::Duration;
use uuid::Uuid;

fn app_trusting(pool: PgPool, signer: &TestSigner) -> App {
    App::with_config(pool, plan::trusting(Config::for_tests(), signer))
}

async fn redeem(app: &App, s: &Session, key: &str) -> Resp {
    app.post("/me/plan/redeem", &s.token, json!({ "key": key }))
        .await
}

async fn live_claims(pool: &PgPool) -> Vec<(String, Uuid)> {
    sqlx::query_as(
        "select key_id, user_id from plan_claims where released_at is null order by key_id",
    )
    .fetch_all(pool)
    .await
    .unwrap()
}

/// A second account, a viewer somewhere, for the tests about two accounts.
async fn second(app: &App, pool: &PgPool, s: &Session, email: &str) -> Session {
    let inv = create_inventory(app, s, &format!("for {email}")).await;
    direct_member(pool, inv, email, "viewer").await
}

/// A renewal of `c`: the same customer, a new key, starting `days` later and running thirty days
/// longer. Still in force today, so it can be redeemed: a key whose term has not started is
/// refused, whatever it renews.
fn renewal_by(c: &Claims, days: i64) -> Claims {
    let mut r = c.clone();
    r.jti = format!("test-{}", Uuid::now_v7().simple());
    r.nbf += Duration::days(days);
    r.exp += Duration::days(30);
    r.prev = Some(c.jti.clone());
    r
}

/// The renewal of `c`, starting five days after it.
fn renewal(c: &Claims) -> Claims {
    renewal_by(c, 5)
}

fn reason(res: &Resp) -> String {
    res.json()["error"]["details"]["reason"]
        .as_str()
        .unwrap_or_default()
        .to_owned()
}

/// A redemption on its own task, for the race tests: it runs until it queues on a lock the test
/// holds.
fn fire(app: &Arc<App>, token: &str, key: String) -> tokio::task::JoinHandle<Resp> {
    let (app, token) = (Arc::clone(app), token.to_owned());
    tokio::spawn(async move {
        app.post("/me/plan/redeem", &token, json!({ "key": key }))
            .await
    })
}

/// Waits until at least `n` backends of this test's database are waiting on a lock --
/// `wait_until_lock_blocked` with a count, for the races that queue two requests. The poll
/// excludes its own backend, and the transaction a test holds open is idle.
async fn lock_waiters(pool: &PgPool, n: i64) {
    let deadline = std::time::Instant::now() + LOCK_WAIT;
    let mut conn = acquire(pool).await;
    loop {
        let waiting: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
              where datname = current_database() and wait_event_type = 'Lock'
                and pid <> pg_backend_pid()",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if waiting >= n {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "{waiting} of {n} backends were waiting on a lock within {LOCK_WAIT:?}"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

/// The happy path: the key is stored as it verified (whitespace stripped) and is the plan.
/// Mutation: store `raw` instead of `v.key` -> the stored-key assertion fails for the wrapped key.
#[sqlx::test]
async fn a_key_is_redeemed_and_answers_the_plan(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let claims = signer.claims(Plan::Teams);
    let key = signer.sign(&claims);
    let body = redeem(&app, &s, &key).await.expect(StatusCode::OK).json();
    assert_eq!(body["plan"], "teams");
    assert_eq!(body["key_id"], claims.jti.as_str());
    let stored: String = sqlx::query_scalar("select key from plan_claims where key_id = $1")
        .bind(&claims.jti)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(stored, key);
    assert_eq!(
        app.get("/me/plan", &s.token)
            .await
            .expect(StatusCode::OK)
            .json()["plan"],
        "teams"
    );
}

/// A key arrives by mail, and mail clients wrap lines.
/// Mutation: `raw.trim()` instead of the module's whitespace strip -> 400 plan_key_malformed.
#[sqlx::test]
async fn a_key_wrapped_by_a_mail_client_still_redeems(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let key = signer.sign(&signer.claims(Plan::Home));
    let wrapped: String = key
        .as_bytes()
        .chunks(60)
        .map(|c| std::str::from_utf8(c).unwrap())
        .collect::<Vec<_>>()
        .join("\r\n  ");
    redeem(&app, &s, &format!("  {wrapped}\n"))
        .await
        .expect(StatusCode::OK);
    let stored: String = sqlx::query_scalar("select key from plan_claims")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(stored, key, "stored as it verified, without the wrapping");
}

/// Redeeming your own key again changes nothing and says so with a 200.
/// Mutation: answer the idempotent case with `plan_key_claimed` -> the second redemption is a 409.
#[sqlx::test]
async fn redeeming_your_own_key_again_is_a_no_op(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let key = signer.sign(&signer.claims(Plan::Home));
    redeem(&app, &s, &key).await.expect(StatusCode::OK);
    redeem(&app, &s, &key).await.expect(StatusCode::OK);
    assert_eq!(live_claims(&pool).await.len(), 1);
}

/// A key is claimed at most once on a server: a second account pasting it is refused, and the
/// first account keeps it.
/// MUST-RUN mutation: in `claims::redeem`, answer a live row held by anyone with `Ok(v)` (the
/// idempotent branch for everybody) -> B's redemption answers 200 and the `CONFLICT` assertion
/// fails. The same-key branch is the only check that runs for a key already claimed: the
/// live-by-subject check below it is never reached, and the unique index is never tried.
#[sqlx::test]
async fn a_key_another_account_holds_is_refused(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let a = bootstrap(&app).await;
    let b = second(&app, &pool, &a, "b@example.com").await;
    let claims = signer.claims(Plan::Teams);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    let res = redeem(&app, &b, &key).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "conflict");
    assert_eq!(reason(&res), "plan_key_claimed");
    assert_eq!(live_claims(&pool).await, vec![(claims.jti, a.user_id)]);
}

/// A renewal is the whole renewal flow of the by-hand phase: the owner mails a new key of the
/// same customer, the customer pastes it, and it replaces the old claim in one transaction.
/// Mutation: skip releasing the live claim -> the insert meets the unique index and answers 409.
#[sqlx::test]
async fn a_renewal_replaces_the_claim_it_renews(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let old = signer.claims(Plan::Teams);
    let new = renewal(&old);
    redeem(&app, &s, &signer.sign(&old))
        .await
        .expect(StatusCode::OK);
    let body = redeem(&app, &s, &signer.sign(&new))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["key_id"], new.jti.as_str());
    assert_eq!(live_claims(&pool).await, vec![(new.jti.clone(), s.user_id)]);
    let released: bool =
        sqlx::query_scalar("select released_at is not null from plan_claims where key_id = $1")
            .bind(&old.jti)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(released, "the renewed key's claim is released, not deleted");
}

/// A renewal only goes forward: an older key of a customer the caller holds is refused, so a
/// stale key found in an old mail cannot replace the key that renewed it.
/// MUST-RUN mutation: delete the `c.nbf < current.claims.nbf` comparison -> the old key replaces
/// the new one, 200, and the `plan_key_superseded` assertion fails. Nothing else compares terms.
#[sqlx::test]
async fn an_older_key_of_a_customer_you_hold_is_superseded(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let old = signer.claims(Plan::Teams);
    let new = renewal(&old);
    redeem(&app, &s, &signer.sign(&new))
        .await
        .expect(StatusCode::OK);
    let res = redeem(&app, &s, &signer.sign(&old)).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(reason(&res), "plan_key_superseded");
    assert_eq!(live_claims(&pool).await, vec![(new.jti, s.user_id)]);
}

/// A renewal cannot take a customer whose live claim another account holds: the owner resolves
/// that by hand, or the holder releases first.
/// Mutation: drop the `live.user_id != user_id` check -> B's renewal releases A's claim, 200.
#[sqlx::test]
async fn a_renewal_cannot_take_a_customer_another_account_holds(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let a = bootstrap(&app).await;
    let b = second(&app, &pool, &a, "b@example.com").await;
    let old = signer.claims(Plan::Teams);
    redeem(&app, &a, &signer.sign(&old))
        .await
        .expect(StatusCode::OK);
    let res = redeem(&app, &b, &signer.sign(&renewal(&old))).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(reason(&res), "plan_key_claimed");
    assert_eq!(live_claims(&pool).await, vec![(old.jti, a.user_id)]);
}

/// Releasing resets nothing: the same key can be redeemed again -- by the same account or, once
/// released, by another -- and it is the same row, so the customer's ledger resumes where it was.
/// Mutation: `delete from plan_claims` in `release` -> the row count after re-redemption is 1 but
/// `redeemed_at` history is gone; the `released_at` assertion fails first.
#[sqlx::test]
async fn releasing_and_redeeming_again_resumes_the_same_claim(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let a = bootstrap(&app).await;
    let b = second(&app, &pool, &a, "b@example.com").await;
    let claims = signer.claims(Plan::Home);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    app.delete("/me/plan", &a.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let released: bool =
        sqlx::query_scalar("select released_at is not null from plan_claims where key_id = $1")
            .bind(&claims.jti)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(released);
    assert_eq!(
        app.get("/me/plan", &a.token)
            .await
            .expect(StatusCode::OK)
            .json()["plan"],
        "free"
    );
    redeem(&app, &b, &key).await.expect(StatusCode::OK);
    app.delete("/me/plan", &b.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    let rows: i64 = sqlx::query_scalar("select count(*) from plan_claims")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 1, "one key, one row, whoever holds it");
    assert_eq!(live_claims(&pool).await, vec![(claims.jti, a.user_id)]);
}

/// Releasing names a key, or takes the one `/me/plan` shows; a key the caller does not hold is a
/// 404 and nothing held is a 204.
/// Mutation: answer 204 for an unknown `key_id` -> the 404 assertion fails.
#[sqlx::test]
async fn release_takes_a_named_key_or_the_shown_one(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let home = signer.claims(Plan::Home);
    let teams = signer.claims(Plan::Teams);
    redeem(&app, &s, &signer.sign(&home))
        .await
        .expect(StatusCode::OK);
    redeem(&app, &s, &signer.sign(&teams))
        .await
        .expect(StatusCode::OK);
    app.delete(&format!("/me/plan?key_id={}", home.jti), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me/plan", &s.token)
            .await
            .expect(StatusCode::OK)
            .json()["plan"],
        "teams"
    );
    app.delete("/me/plan?key_id=nope", &s.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    app.delete("/me/plan", &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me/plan", &s.token)
            .await
            .expect(StatusCode::OK)
            .json()["plan"],
        "free"
    );
    app.delete("/me/plan", &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

/// `DELETE /me/plan` with no `key_id` releases a lapsed key when a lapsed key is all the account
/// holds. Nothing is in force, so the plan the route "shows" is Free and `strongest` finds
/// nothing; without the fallback to the strongest LAPSED claim the call would answer 204 and
/// release nothing, and the account would be stuck holding a key it cannot get rid of without
/// naming its id -- which `GET /me/plan` does give it, but no client asks for.
/// Mutation: drop the `strongest_lapsed` fallback from `claims::release` (`cover::strongest(&held,
/// now)` alone) -> the 204 still comes back and the claim is still live, so the last assertion
/// fails.
#[sqlx::test]
async fn releasing_without_a_key_id_releases_a_lapsed_claim(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let late = plan::lapsed(signer.claims(Plan::Teams));
    redeem(&app, &s, &signer.sign(&late))
        .await
        .expect(StatusCode::OK);
    assert_eq!(
        live_claims(&pool).await,
        vec![(late.jti.clone(), s.user_id)]
    );
    app.delete("/me/plan", &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert!(
        live_claims(&pool).await.is_empty(),
        "the lapsed claim is the one the route shows, so it is the one it releases"
    );
}

/// A `key_id` carrying U+0000 names no key -- none can be stored -- so it is the 404 of any key the
/// caller does not hold, and never reaches the database, where the bind would be a 500.
/// Mutation: drop the `has_nul` arm from `claims::release` -> 500 `internal`.
#[sqlx::test]
async fn a_key_id_with_a_nul_names_no_key(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let res = app.delete("/me/plan?key_id=a%00b", &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
}

/// Instance mode: the operator's key is the plan, and nothing is redeemed or released here.
/// MUST-RUN mutation: delete the instance-mode refusal from `redeem_plan` -> the test key is
/// trusted, `claims::redeem` writes a claim and answers 200, and the `CONFLICT` assertion fails.
/// `claims::redeem` does not look at the mode: the handler is the only refusal.
#[sqlx::test]
async fn instance_mode_refuses_redemption_and_release(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let app = App::with_config(
        pool.clone(),
        plan::instance(Config::for_tests(), &signer, &key),
    );
    let s = bootstrap(&app).await;
    let other = signer.sign(&signer.claims(Plan::Home));
    let res = redeem(&app, &s, &other).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(reason(&res), "plan_instance_key");
    let res = app.delete("/me/plan", &s.token).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(reason(&res), "plan_instance_key");
    assert!(live_claims(&pool).await.is_empty());
}

/// A key whose term has not started is refused by name; a lapsed one is accepted and reported as
/// lapsed -- a customer pasting a key that arrived late is told what it is.
/// MUST-RUN mutation: delete the `Status::NotYetValid` refusal in `claims::redeem` -> 200 and the
/// `FORBIDDEN` assertion fails. `verify` does not look at the clock; this is the only term check
/// on the way in.
#[sqlx::test]
async fn a_key_not_yet_valid_is_refused_and_a_lapsed_one_accepted(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let future = signer.sign(&plan::not_yet_valid(signer.claims(Plan::Teams)));
    let res = redeem(&app, &s, &future).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(reason(&res), "plan_key_not_yet_valid");
    assert!(live_claims(&pool).await.is_empty());
    let late = signer.sign(&plan::lapsed(signer.claims(Plan::Teams)));
    let body = redeem(&app, &s, &late).await.expect(StatusCode::OK).json();
    assert_eq!(body["plan"], "free");
    assert_eq!(body["status"], "lapsed");
}

/// Every refusal names its reason, and none repeats the key.
/// Mutation: `From<KeyError>` answers `PlanKeyMalformed` for everything -> the signature row
/// reads 400.
#[sqlx::test]
async fn what_is_not_a_trusted_key_is_refused_by_name(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let s = bootstrap(&app).await;
    let good = signer.sign(&signer.claims(Plan::Teams));
    let at = good.rfind('.').unwrap() + 1;
    let mut bytes = good.clone().into_bytes();
    bytes[at] = if bytes[at] == b'A' { b'B' } else { b'A' };
    let tampered = String::from_utf8(bytes).unwrap();
    let stranger = TestSigner::new();
    let untrusted = stranger.sign(&stranger.claims(Plan::Teams));
    for (key, status, why) in [
        ("hello", StatusCode::BAD_REQUEST, "plan_key_malformed"),
        (
            "taldro-plan-v2.e30.AA",
            StatusCode::FORBIDDEN,
            "plan_key_unknown_version",
        ),
        (
            tampered.as_str(),
            StatusCode::FORBIDDEN,
            "plan_key_signature",
        ),
        (
            untrusted.as_str(),
            StatusCode::FORBIDDEN,
            "plan_key_signature",
        ),
    ] {
        let res = redeem(&app, &s, key).await;
        assert_eq!(res.status, status, "{why}: {}", res.text());
        assert_eq!(reason(&res), why);
        assert!(
            key.len() < 20 || !res.text().contains(&key[15..]),
            "the key is echoed"
        );
    }
    assert!(live_claims(&pool).await.is_empty());
}

/// Two accounts pasting one key at the same moment get one claim between them. The subject lock
/// is what orders them; the primary key would refuse the second even without it.
/// Mutation: remove `lock_subject` from `claims::redeem` -> nothing queues and `lock_waiters`
/// panics.
#[sqlx::test]
async fn two_accounts_redeeming_one_key_at_once_get_one_claim(pool: PgPool) {
    let signer = TestSigner::new();
    let app = app_trusting(pool.clone(), &signer);
    let a = bootstrap(&app).await;
    let b = second(&app, &pool, &a, "b@example.com").await;
    let claims = signer.claims(Plan::Teams);
    let key = signer.sign(&claims);
    let mut tx = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(&claims.sub)
        .execute(&mut *tx)
        .await
        .unwrap();
    let fire = |s: &Session| {
        let (router, state, token, key) = (
            app.router.clone(),
            app.state.clone(),
            s.token.clone(),
            key.clone(),
        );
        tokio::spawn(async move {
            let app = App {
                router,
                state,
                mail: None,
                ai: None,
            };
            app.post("/me/plan/redeem", &token, json!({ "key": key }))
                .await
                .status
        })
    };
    let (first, other) = (fire(&a), fire(&b));
    // Both, not either: the second request's insert waits briefly on the first's uncommitted row
    // even with no lock at all, and that wait alone would satisfy a wait for one.
    lock_waiters(&pool, 2).await;
    tx.commit().await.unwrap();
    let mut statuses = vec![first.await.unwrap(), other.await.unwrap()];
    statuses.sort();
    assert_eq!(statuses, vec![StatusCode::OK, StatusCode::CONFLICT]);
    assert_eq!(live_claims(&pool).await.len(), 1);
}

/// Two renewals of one customer pasted at once -- two devices, one mail -- end with the newer key
/// live and neither refused: the customer's lock makes the second read the claim the first wrote
/// and renew THAT. Without it both read the old claim, both release it, and the second's insert
/// meets the unique index: a 409 `plan_key_claimed` for the customer's own newer key, and the older
/// renewal left live.
///
/// The test holds the old claim's row, which the first renewal must update, so the first stops
/// there with the customer's lock taken; the second then queues.
///
/// MUST-RUN mutation (with the test above): remove `lock_subject` from `claims::redeem` -> the
/// second answers 409 and the `second` assertion fails.
#[sqlx::test]
async fn two_renewals_of_one_customer_at_once_leave_the_newer_live(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(app_trusting(pool.clone(), &signer));
    let s = bootstrap(&app).await;
    let old = signer.claims(Plan::Teams);
    let (sooner, later) = (renewal_by(&old, 2), renewal_by(&old, 4));
    redeem(&app, &s, &signer.sign(&old))
        .await
        .expect(StatusCode::OK);
    let mut conn = acquire(&pool).await;
    let mut hold = conn.begin().await.unwrap();
    sqlx::query("select 1 from plan_claims where key_id = $1 for update")
        .bind(&old.jti)
        .execute(&mut *hold)
        .await
        .unwrap();
    let first = fire(&app, &s.token, signer.sign(&sooner));
    lock_waiters(&pool, 1).await;
    let second = fire(&app, &s.token, signer.sign(&later));
    lock_waiters(&pool, 2).await;
    hold.commit().await.unwrap();
    let (first, second) = (first.await.unwrap(), second.await.unwrap());
    assert_eq!(first.status, StatusCode::OK, "first: {}", first.text());
    assert_eq!(second.status, StatusCode::OK, "second: {}", second.text());
    assert_eq!(live_claims(&pool).await, vec![(later.jti, s.user_id)]);
}

/// A released key claimed again by two accounts at once: one gets it. This is the path the unique
/// index cannot see -- the row exists, and claiming it is an update -- so the upsert's own `where`
/// refuses a row that went live under it, and the customer's lock makes the second read the
/// first's claim before it gets that far. Each alone keeps it to one holder.
///
/// The test holds the released row, so both requests get as far as they can before either writes.
///
/// MUST-RUN mutation (a pair, because each half alone is covered by the other): remove
/// `lock_subject` from `claims::redeem` AND the upsert's `where plan_claims.released_at is not
/// null` -> both answer 200, the second silently taking the key from the first, and the
/// `statuses` assertion fails.
#[sqlx::test]
async fn two_accounts_reclaiming_a_released_key_at_once_get_one_claim(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(app_trusting(pool.clone(), &signer));
    let a = bootstrap(&app).await;
    let b = second(&app, &pool, &a, "b@example.com").await;
    let c = second(&app, &pool, &a, "c@example.com").await;
    let claims = signer.claims(Plan::Teams);
    let key = signer.sign(&claims);
    redeem(&app, &a, &key).await.expect(StatusCode::OK);
    app.delete("/me/plan", &a.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let mut conn = acquire(&pool).await;
    let mut hold = conn.begin().await.unwrap();
    sqlx::query("select 1 from plan_claims where key_id = $1 for update")
        .bind(&claims.jti)
        .execute(&mut *hold)
        .await
        .unwrap();
    let (for_b, for_c) = (fire(&app, &b.token, key.clone()), fire(&app, &c.token, key));
    lock_waiters(&pool, 2).await;
    hold.commit().await.unwrap();
    let (rb, rc) = (for_b.await.unwrap(), for_c.await.unwrap());
    let mut statuses = vec![rb.status, rc.status];
    statuses.sort();
    assert_eq!(
        statuses,
        vec![StatusCode::OK, StatusCode::CONFLICT],
        "b: {} / c: {}",
        rb.text(),
        rc.text()
    );
    let winner = if rb.status == StatusCode::OK {
        b.user_id
    } else {
        c.user_id
    };
    assert_eq!(live_claims(&pool).await, vec![(claims.jti, winner)]);
}

/// A released key whose last holder deletes the account while it is being claimed again: the
/// cascade takes the row, and the claim is written anyway rather than answered 200 over nothing.
///
/// The test's transaction is the deletion, holding the row the redemption must write; the
/// redemption queues on it and the deletion commits.
///
/// Mutation: claim a released row with `update … where key_id = $1` alone (the plan's first
/// draft) -> the update finds no row, the answer is still 200, and the `live_claims` assertion
/// finds nothing.
#[sqlx::test]
async fn a_claim_whose_row_vanishes_under_it_is_still_written(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(app_trusting(pool.clone(), &signer));
    let a = bootstrap(&app).await;
    let c = second(&app, &pool, &a, "c@example.com").await;
    let claims = signer.claims(Plan::Home);
    let key = signer.sign(&claims);
    redeem(&app, &c, &key).await.expect(StatusCode::OK);
    app.delete("/me/plan", &c.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let mut conn = acquire(&pool).await;
    let mut deletion = conn.begin().await.unwrap();
    sqlx::query("delete from users where id = $1")
        .bind(c.user_id)
        .execute(&mut *deletion)
        .await
        .unwrap();
    let task = fire(&app, &a.token, key);
    lock_waiters(&pool, 1).await;
    deletion.commit().await.unwrap();
    let res = task.await.unwrap();
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
    assert_eq!(live_claims(&pool).await, vec![(claims.jti, a.user_id)]);
}

/// The account row comes before the customer's lock. A password change holds the account row
/// while a redemption of that account queues behind it; if the redemption held the customer's
/// lock while it waited, anything holding an account row and then asking for a customer's lock
/// would close a cycle, and Postgres would end one side with a deadlock.
///
/// The test's transaction is the change: it takes the row as `set-password` and `link::consume`
/// do, waits for the redemption to queue, then asks for the customer's lock itself.
///
/// MUST-RUN mutation: in `redeem_plan`, call `account_then_session` after `claims::redeem`
/// instead of before -> the redemption takes the customer's lock and then waits for the row (its
/// insert's foreign-key check); the test's lock request deadlocks with it, and either the
/// `expect` on that request or the redemption's 503 fails the test.
#[sqlx::test]
async fn a_redemption_waiting_for_the_account_holds_no_customer_lock(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(app_trusting(pool.clone(), &signer));
    let s = bootstrap(&app).await;
    let claims = signer.claims(Plan::Teams);
    let mut conn = acquire(&pool).await;
    let mut change = conn.begin().await.unwrap();
    sqlx::query("select id from users where id = $1 for update")
        .bind(s.user_id)
        .execute(&mut *change)
        .await
        .unwrap();
    let task = fire(&app, &s.token, signer.sign(&claims));
    lock_waiters(&pool, 1).await;
    sqlx::query("select pg_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(&claims.sub)
        .execute(&mut *change)
        .await
        .expect("the customer's lock is free while the redemption waits for the account");
    change.commit().await.unwrap();
    let res = task.await.unwrap();
    assert_eq!(res.status, StatusCode::OK, "{}", res.text());
    assert_eq!(live_claims(&pool).await, vec![(claims.jti, s.user_id)]);
}

/// Runs `request` across a password change: the change takes the account row first, as
/// `replace_password` does, the request is started and queues on that row, the change deletes every
/// token of the account and commits, and then the request finishes with what it had.
async fn across_a_password_change(
    pool: &PgPool,
    user_id: Uuid,
    request: impl FnOnce() -> tokio::task::JoinHandle<Resp>,
) -> Resp {
    let mut conn = acquire(pool).await;
    let mut change = conn.begin().await.unwrap();
    sqlx::query("select id from users where id = $1 for update")
        .bind(user_id)
        .execute(&mut *change)
        .await
        .unwrap();
    let task = request();
    lock_waiters(pool, 1).await;
    sqlx::query("delete from api_tokens where user_id = $1")
        .bind(user_id)
        .execute(&mut *change)
        .await
        .unwrap();
    change.commit().await.unwrap();
    task.await.unwrap()
}

/// A redemption or a release in flight when a password change ended its session does nothing:
/// the change is exactly the step that evicts whoever held that session (#312).
///
/// MUST-RUN mutation: drop `guard::session_live` from `account_then_session` -> the redemption
/// answers 200 and the first `UNAUTHORIZED` assertion fails.
#[sqlx::test]
async fn a_session_ended_while_the_request_waits_redeems_and_releases_nothing(pool: PgPool) {
    let signer = TestSigner::new();
    let app = Arc::new(app_trusting(pool.clone(), &signer));
    let s = bootstrap(&app).await;
    let held = signer.claims(Plan::Home);
    redeem(&app, &s, &signer.sign(&held))
        .await
        .expect(StatusCode::OK);

    let other = signer.sign(&signer.claims(Plan::Teams));
    let res = across_a_password_change(&pool, s.user_id, || fire(&app, &s.token, other)).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(
        live_claims(&pool).await,
        vec![(held.jti.clone(), s.user_id)]
    );

    let token = app
        .post_anon(
            "/auth/login",
            json!({ "email": s.email, "password": "correct horse", "token_name": "again" }),
        )
        .await
        .expect(StatusCode::OK)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let res = across_a_password_change(&pool, s.user_id, || {
        let app = Arc::clone(&app);
        tokio::spawn(async move { app.delete("/me/plan", &token).await })
    })
    .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(live_claims(&pool).await, vec![(held.jti, s.user_id)]);
}

/// Redemption is limited per address, every attempt counting: brute-forcing a signature is
/// hopeless, but each attempt is a database write.
/// MUST-RUN mutation: delete `state.plan_redeem_limiter.hit(&ip.0)?;` -> the third attempt answers
/// 400 and the `TOO_MANY_REQUESTS` assertion fails. Nothing else limits this route.
#[sqlx::test]
async fn redemption_is_rate_limited_per_address(pool: PgPool) {
    let signer = TestSigner::new();
    let mut config = plan::trusting(Config::for_tests(), &signer);
    config.plan_redeem_limit = IpLimit {
        count: 2,
        window: std::time::Duration::from_secs(3600),
    };
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    for _ in 0..2 {
        app.post_from(
            "203.0.113.7",
            "/me/plan/redeem",
            &s.token,
            json!({ "key": "x" }),
        )
        .await
        .expect(StatusCode::BAD_REQUEST);
    }
    let res = app
        .post_from(
            "203.0.113.7",
            "/me/plan/redeem",
            &s.token,
            json!({ "key": "x" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert!(
        res.json()["error"]["details"]["retry_after_seconds"]
            .as_u64()
            .is_some_and(|n| n >= 1)
    );
    app.post_from(
        "198.51.100.9",
        "/me/plan/redeem",
        &s.token,
        json!({ "key": "x" }),
    )
    .await
    .expect(StatusCode::BAD_REQUEST);
}

/// A redemption and a release are writes against an account: both need a bearer.
/// Mutation: none that compiles -- both handlers read `user.id` -- so this pins the answer the
/// extractor gives: `401`, not the `400` a malformed key would get.
#[sqlx::test]
async fn the_redemption_routes_need_a_bearer(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .req(
            "POST",
            "/api/v1/me/plan/redeem",
            None,
            Some(json!({ "key": "x" })),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    let res = app.req("DELETE", "/api/v1/me/plan", None, None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}
