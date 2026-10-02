//! Teams seats: a member who can write, counted once per plan; the count gates growth only.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use taldro::plan::key::Plan;
use taldro::plan::testing::TestSigner;
use uuid::Uuid;

/// A Teams plan with `seats` seats, held by the bootstrap owner, covering their inventory.
async fn teams(pool: &PgPool, signer: &TestSigner, holder: Uuid, seats: u32) -> String {
    let mut claims = signer.claims(Plan::Teams);
    claims.seats = seats;
    plan::hold(pool, signer, holder, &claims).await;
    claims.sub
}

/// An account of its own, registered openly (it owns a `Home` of its own and is a member of
/// nothing else).
async fn register(app: &App, email: &str) -> Session {
    let body = app
        .post_anon(
            "/auth/register",
            json!({ "email": email, "password": "correct horse", "display_name": email, "token_name": "test" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
        email: email.to_owned(),
    }
}

async fn accept(app: &App, s: &Session, code: &str) -> Resp {
    app.post(&format!("/invites/{code}/accept"), &s.token, json!({}))
        .await
}

async fn set_role(app: &App, owner: &Session, inventory_id: Uuid, who: Uuid, role: &str) -> Resp {
    app.patch(
        &format!("/inventories/{inventory_id}/members/{who}"),
        &owner.token,
        json!({ "role": role }),
    )
    .await
}

async fn is_member(pool: &PgPool, inventory_id: Uuid, user_id: Uuid) -> bool {
    sqlx::query_scalar(
        "select exists(select 1 from memberships where inventory_id = $1 and user_id = $2)",
    )
    .bind(inventory_id)
    .bind(user_id)
    .fetch_one(pool)
    .await
    .unwrap()
}

#[track_caller]
fn seats_used(res: &Resp, seats: u64, used: u64) {
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_seats_used", "seats": seats, "used": used })
    );
}

/// Two seats: the owner and one editor fill them; a third writer is refused and is not a member;
/// a viewer joins freely.
/// MUST-RUN mutation: delete the `seats::after` call from `invites::redeem` -> C's accept answers
/// 200 and `seats_used` fails. `before` only counts; `after` is the only refusal.
#[sqlx::test]
async fn a_writer_joining_a_full_plan_is_refused_and_a_viewer_is_not(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    teams(&pool, &signer, a.user_id, 2).await;
    let b = register(&app, "b@example.com").await;
    accept(&app, &b, &invite(&app, &a, x, "editor").await)
        .await
        .expect(StatusCode::OK);
    let c = register(&app, "c@example.com").await;
    seats_used(
        &accept(&app, &c, &invite(&app, &a, x, "editor").await).await,
        2,
        2,
    );
    assert!(!is_member(&pool, x, c.user_id).await);
    let d = register(&app, "d@example.com").await;
    accept(&app, &d, &invite(&app, &a, x, "viewer").await)
        .await
        .expect(StatusCode::OK);
}

/// Promoting a viewer on a full plan is refused; demoting a writer frees a seat at once, and the
/// same promotion then succeeds.
/// MUST-RUN mutation: delete the `seats::after` call from `update_member` -> the first promotion
/// answers 200. Nothing else gates a role change but the last-owner rule, which is about demotion.
#[sqlx::test]
async fn promoting_on_a_full_plan_is_refused_and_demoting_frees_a_seat(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    teams(&pool, &signer, a.user_id, 2).await;
    let b = direct_member(&pool, x, "b@example.com", "editor").await;
    let d = direct_member(&pool, x, "d@example.com", "viewer").await;
    seats_used(&set_role(&app, &a, x, d.user_id, "editor").await, 2, 2);
    set_role(&app, &a, x, b.user_id, "viewer")
        .await
        .expect(StatusCode::OK);
    set_role(&app, &a, x, d.user_id, "editor")
        .await
        .expect(StatusCode::OK);
}

/// A registration whose invite would take a seat that does not exist is refused whole: the invite
/// is what the account was for, so no account is left behind.
/// Mutation: register creates the account and skips the membership on `PlanSeatsUsed` -> the
/// user-count assertion reads 1.
#[sqlx::test]
async fn registering_with_an_invite_to_a_full_plan_creates_no_account(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    teams(&pool, &signer, a.user_id, 1).await;
    let code = invite(&app, &a, a.inventory_id, "editor").await;
    let res = app
        .post_anon(
            "/auth/register",
            json!({ "email": "late@example.com", "password": "correct horse",
                    "display_name": "Late", "token_name": "test", "invite_code": code }),
        )
        .await;
    seats_used(&res, 1, 1);
    let accounts: i64 =
        sqlx::query_scalar("select count(*) from users where email = 'late@example.com'")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(accounts, 0);
}

/// A viewer is free: five viewers and the owner leave one of two seats for an editor.
/// MUST-RUN mutation: count every role in `cover::count_writers` (drop `role in ('owner',
/// 'editor') and` from the pooled variant) -> the editor's accept is refused (7 writers after, 6
/// before). `count_writers` is the only seat count.
#[sqlx::test]
async fn viewers_take_no_seat(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    teams(&pool, &signer, a.user_id, 2).await;
    for n in 0..5 {
        direct_member(&pool, x, &format!("viewer{n}@example.com"), "viewer").await;
    }
    let b = register(&app, "b@example.com").await;
    accept(&app, &b, &invite(&app, &a, x, "editor").await)
        .await
        .expect(StatusCode::OK);
}

/// Over is reported, not punished: a plan reissued with fewer seats leaves every member working,
/// `/me/plan` says so, and only growth is refused.
/// Mutation: gate item writes on seats too -> B's create answers 403.
#[sqlx::test]
async fn members_already_over_keep_working(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let b = direct_member(&pool, x, "b@example.com", "editor").await;
    direct_member(&pool, x, "c@example.com", "editor").await;
    teams(&pool, &signer, a.user_id, 1).await;
    create_item(&app, &b, x, json!({ "name": "still working" })).await;
    let mine = app
        .get("/me/plan", &a.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine["seats"],
        json!({ "of": 1, "used": 3, "counts": "members" })
    );
    let d = register(&app, "d@example.com").await;
    seats_used(
        &accept(&app, &d, &invite(&app, &a, x, "editor").await).await,
        1,
        3,
    );
}

/// A plan already over its seats still admits a writer it is ALREADY counting: adding an existing
/// editor to a second inventory of the same pool takes no new seat -- a seat is a person, counted
/// once however many of the plan's inventories they are in -- so the gate, which refuses growth
/// and not existing state, lets it through. Without the growth clause every such write would be
/// refused on a plan that is over, and a customer who is over could not reorganise their way back
/// under.
/// Mutation: drop `&& used > was` from `seats::after` -> B's accept answers 403 plan_seats_used
/// although the pool still holds the same three writers.
#[sqlx::test]
async fn an_existing_writer_joins_a_second_inventory_of_a_full_plan(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let b = direct_member(&pool, x, "b@example.com", "editor").await;
    direct_member(&pool, x, "c@example.com", "editor").await;
    teams(&pool, &signer, a.user_id, 1).await;
    // A second inventory of the same pool: A owns it, so the same key covers it.
    let y = create_inventory(&app, &a, "Y").await;
    accept(&app, &b, &invite(&app, &a, y, "editor").await)
        .await
        .expect(StatusCode::OK);
    assert!(is_member(&pool, y, b.user_id).await);
    assert_eq!(
        app.get("/me/plan", &a.token)
            .await
            .expect(StatusCode::OK)
            .json()["seats"],
        json!({ "of": 1, "used": 3, "counts": "members" }),
        "three writers before and three after: B was already one of them"
    );
}

/// `seats: 0` is unlimited: nobody is ever refused a seat.
/// Mutation: `counts_members` without `claims.seats > 0` -> the first editor is refused.
#[sqlx::test]
async fn an_unlimited_plan_counts_no_seats(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    plan::hold(&pool, &signer, a.user_id, &signer.claims(Plan::Enterprise)).await;
    for n in 0..3 {
        let who = register(&app, &format!("e{n}@example.com")).await;
        accept(
            &app,
            &who,
            &invite(&app, &a, a.inventory_id, "editor").await,
        )
        .await
        .expect(StatusCode::OK);
    }
}

/// A new owner who brings a plan brings the inventory under it: if that pushes the plan past its
/// seats, the join is refused like any other growth.
/// Mutation: gate only `editor` invites (`invite.role == Role::Editor`) -> the owner invite
/// answers 200.
#[sqlx::test]
async fn a_new_owner_bringing_a_plan_cannot_push_it_past_its_seats(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    direct_member(&pool, x, "b@example.com", "editor").await;
    direct_member(&pool, x, "e@example.com", "editor").await;
    let c = register(&app, "c@example.com").await;
    teams(&pool, &signer, c.user_id, 2).await;
    let res = accept(&app, &c, &invite(&app, &a, x, "owner").await).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "plan_seats_used");
    assert!(!is_member(&pool, x, c.user_id).await);
}

/// Two writers taking the last seat at once get one: the plan's lock orders them.
/// MUST-RUN mutation: delete `lock_subject` from `seats::before` -> nothing queues and
/// `wait_until_lock_blocked` panics. Without the lock both would count the seat free.
#[sqlx::test]
async fn two_writers_taking_the_last_seat_at_once_get_one(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let sub = teams(&pool, &signer, a.user_id, 2).await;
    let c = register(&app, "c@example.com").await;
    let d = register(&app, "d@example.com").await;
    let code = invite(&app, &a, x, "editor").await;

    let mut tx = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(&sub)
        .execute(&mut *tx)
        .await
        .unwrap();
    let (router, state, token) = (app.router.clone(), app.state.clone(), c.token.clone());
    let request = tokio::spawn(async move {
        let app = App {
            router,
            state,
            mail: None,
            ai: None,
        };
        app.post(&format!("/invites/{code}/accept"), &token, json!({}))
            .await
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    // The other writer, who got there first: the last seat, taken inside the lock.
    sqlx::query("insert into memberships (inventory_id, user_id, role) values ($1, $2, 'editor')")
        .bind(x)
        .bind(d.user_id)
        .execute(&mut *tx)
        .await
        .unwrap();
    tx.commit().await.unwrap();
    seats_used(&request.await.unwrap(), 2, 2);
}

/// Members of `inventory_id` who can write.
async fn writers(pool: &PgPool, inventory_id: Uuid) -> i64 {
    sqlx::query_scalar(
        "select count(*) from memberships
          where inventory_id = $1 and role in ('owner', 'editor')",
    )
    .bind(inventory_id)
    .fetch_one(pool)
    .await
    .unwrap()
}

/// Takes the customer's lock (class 3) in `tx`, the way `plan::lock_subject` does, and holds it
/// until the transaction ends: the starting gate these tests line requests up behind.
async fn hold_subject(tx: &mut sqlx::Transaction<'_, sqlx::Postgres>, sub: &str) {
    sqlx::query("select pg_advisory_xact_lock($1, hashtext($2))")
        .bind(taldro::plan::PLAN_LOCK_CLASS)
        .bind(sub)
        .execute(&mut **tx)
        .await
        .unwrap();
}

fn accept_in_flight(app: &App, code: String, token: String) -> tokio::task::JoinHandle<Resp> {
    let (router, state) = (app.router.clone(), app.state.clone());
    tokio::spawn(async move {
        let app = App {
            router,
            state,
            mail: None,
            ai: None,
        };
        app.post(&format!("/invites/{code}/accept"), &token, json!({}))
            .await
    })
}

/// Waits until `n` backends of this test's own database are waiting on a lock. One connection for
/// the whole poll, and its own backend excluded, for the reasons `common::wait_until_lock_blocked`
/// gives.
async fn wait_until_queued(pool: &PgPool, n: i64) {
    let deadline = std::time::Instant::now() + LOCK_WAIT;
    let mut conn = acquire(pool).await;
    loop {
        let waiting: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
              where datname = current_database()
                and wait_event_type = 'Lock' and pid <> pg_backend_pid()",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if waiting >= n {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "only {waiting} of {n} requests queued on a lock within {LOCK_WAIT:?}"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

/// Waits until some backend HOLDS one customer's lock and is waiting for another -- the state a
/// write that locks two plans is in between its two `lock_subject` calls. The gates hold one lock
/// each and wait for none, so nothing else can satisfy it.
async fn wait_until_holding_and_waiting(pool: &PgPool) {
    let deadline = std::time::Instant::now() + LOCK_WAIT;
    let mut conn = acquire(pool).await;
    loop {
        let reached: bool = sqlx::query_scalar(
            "select exists (
               select 1 from pg_locks w
                where w.locktype = 'advisory' and not w.granted
                  and w.database = (select oid from pg_database where datname = current_database())
                  and exists (select 1 from pg_locks g
                               where g.locktype = 'advisory' and g.granted
                                 and g.pid = w.pid and g.objid <> w.objid))",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if reached {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "no write held one customer's lock and waited for another within {LOCK_WAIT:?}"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

/// Two people accepting an editor invite to the last seat at the same instant: one lands, one is
/// refused, and the plan never goes over its seats. Two real requests, each in its own
/// transaction, released together from the customer's lock -- what decides the seat is the gate
/// rather than the scheduler.
/// MUST-RUN mutation: delete `lock_subject` from `seats::before` -> neither request queues,
/// `wait_until_queued` fails, and released together both count the seat free and land (two of two
/// seats plus one). The lock is the only thing that orders them.
#[sqlx::test]
async fn two_accepts_of_the_last_seat_at_once_land_once(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let sub = teams(&pool, &signer, a.user_id, 2).await;
    let c = register(&app, "c@example.com").await;
    let d = register(&app, "d@example.com").await;
    let one = invite(&app, &a, x, "editor").await;
    let two = invite(&app, &a, x, "editor").await;

    let mut gate = pool.begin().await.unwrap();
    hold_subject(&mut gate, &sub).await;
    let flight = vec![
        accept_in_flight(&app, one, c.token.clone()),
        accept_in_flight(&app, two, d.token.clone()),
    ];
    wait_until_queued(&pool, 2).await;
    gate.commit().await.unwrap();

    let (mut landed, mut refused) = (0, 0);
    for h in flight {
        let res = h.await.unwrap();
        if res.status == StatusCode::OK {
            landed += 1;
        } else {
            seats_used(&res, 2, 2);
            refused += 1;
        }
    }
    assert_eq!(
        (landed, refused),
        (1, 1),
        "exactly one of them got the seat"
    );
    assert_eq!(
        writers(&pool, x).await,
        2,
        "the plan never goes over its seats"
    );
}

/// Two membership writes that each lock two customers, in opposite natural orders: both queue and
/// both answer. `before` sorts its candidates by `sub`, so every write takes the locks in one
/// global order and no two of them can close a cycle.
/// Mutation: delete the `sort_by` from `seats::before` -> each write locks in the order it found
/// its candidates, Postgres detects the deadlock and one accept answers 5xx instead of 200.
#[sqlx::test]
async fn two_writes_locking_two_plans_each_cannot_deadlock(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let c = register(&app, "c@example.com").await;
    let (x, y) = (a.inventory_id, c.inventory_id);
    // Seats nobody can exhaust: this is about the locks, not about the refusal.
    let p1 = teams(&pool, &signer, a.user_id, 9).await;
    let p2 = teams(&pool, &signer, c.user_id, 9).await;
    // C joining A's inventory finds (A's plan, C's own) = (P1, P2); A joining C's finds (P2, P1).
    // One of the two orders is ascending by `sub` and the other is not.
    let into_x = invite(&app, &a, x, "editor").await;
    let into_y = invite(&app, &c, y, "editor").await;
    let (lo, hi) = if p1 < p2 { (p1, p2) } else { (p2, p1) };

    let mut first = pool.begin().await.unwrap();
    let mut second = pool.begin().await.unwrap();
    hold_subject(&mut first, &lo).await;
    hold_subject(&mut second, &hi).await;

    let c_into_x = accept_in_flight(&app, into_x, c.token.clone());
    wait_until_queued(&pool, 1).await;
    let a_into_y = accept_in_flight(&app, into_y, a.token.clone());
    wait_until_queued(&pool, 2).await;

    // Let one of them take its first lock and reach the second, which the other gate still holds:
    // unsorted, that second lock is the one the other write already holds.
    first.commit().await.unwrap();
    wait_until_holding_and_waiting(&pool).await;
    second.commit().await.unwrap();

    c_into_x.await.unwrap().expect(StatusCode::OK);
    a_into_y.await.unwrap().expect(StatusCode::OK);
}
