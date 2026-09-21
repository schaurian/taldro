//! Plans: the published contract (PR 1), then resolution, instance mode and `GET /me/plan` (PR 3).

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use taldro::plan::cover::{self, Pool};
use taldro::plan::key::Plan;
use taldro::plan::testing::TestSigner;
use time::OffsetDateTime;
use uuid::Uuid;

/// The additions are additive: a Free account on a server with no plan reads the Free tier, and
/// the fields a client read before are where they were.
/// Mutation: leave `plans` out of `ServerInfo` -> the first assertion fails.
#[sqlx::test]
async fn the_new_fields_say_free_and_account_mode(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["plans"], json!({ "mode": "account" }));
    let mine = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine,
        json!({
            "access": "all", "taste_remaining": null,
            "plan": "free", "plan_status": "none", "allowance": null, "seat": null
        })
    );
}

/// `?inventory=` narrows `/me/ai` to one inventory, and an inventory the caller is not a member
/// of does not exist -- the rule every inventory route keeps, so `/me/ai` cannot be used to learn
/// which inventories exist or what pays for them.
/// MUST-RUN mutation: delete `.ok_or(AppError::NotFound("inventory"))?` in `my_ai` -> the
/// stranger's request answers 200 and its `.expect(StatusCode::NOT_FOUND)` fails. Nothing else
/// refuses it: `CurrentUser` accepts any valid bearer, and nothing else in the handler reads the
/// inventory in this PR.
#[sqlx::test]
async fn me_ai_for_an_inventory_the_caller_is_not_in_is_a_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "viewer").await;
    app.get(
        &format!("/me/ai?inventory={}", owner.inventory_id),
        &stranger.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    app.get(&format!("/me/ai?inventory={other}"), &stranger.token)
        .await
        .expect(StatusCode::OK);
    app.get(
        &format!("/me/ai?inventory={}", Uuid::now_v7()),
        &owner.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    app.get("/me/ai?inventory=not-a-uuid", &owner.token)
        .await
        .expect(StatusCode::BAD_REQUEST);
}

/// The two redemption routes are published and answer 501 until their implementation lands
/// (PR 4), and each needs a bearer like every `/me` route: a redemption is a write against an
/// account. `GET /me/plan` answers for real since PR 3; its 401 is the anonymous row of
/// `openapi_document_lists_every_route_with_security` and of the tests below.
/// MUST-RUN mutation: drop the `_user: CurrentUser` argument from `redeem_plan` -> the anonymous
/// redemption answers 501 and `assert_eq!(anonymous.status, StatusCode::UNAUTHORIZED, …)` fails.
/// Nothing else authenticates the route: it is mounted on the plain API router, below no auth
/// layer -- authentication in this crate is the extractor.
#[sqlx::test]
async fn the_redemption_routes_are_a_contract_behind_a_bearer(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let routes = [
        (
            "POST",
            "/api/v1/me/plan/redeem",
            Some(json!({ "key": "taldro-plan-v1.e30.AA" })),
        ),
        ("DELETE", "/api/v1/me/plan", None),
    ];
    for (method, path, body) in routes {
        let res = app.req(method, path, Some(&s.token), body.clone()).await;
        assert_eq!(
            res.status,
            StatusCode::NOT_IMPLEMENTED,
            "{method} {path}: {}",
            res.text()
        );
        assert_eq!(res.code(), "not_implemented");
        let anonymous = app.req(method, path, None, body).await;
        assert_eq!(
            anonymous.status,
            StatusCode::UNAUTHORIZED,
            "{method} {path}"
        );
    }
}

/// Instance mode is derived, never configured: a server with `TALDRO_PLAN_KEY` says so on
/// `/server`, anonymously, and one without says account (the PR 1 test).
/// Mutation: `Plans::mode` always `Account` -> the assertion reads "account".
#[sqlx::test]
async fn a_server_with_a_plan_key_says_instance(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let app = App::with_config(pool, plan::instance(Config::for_tests(), &signer, &key));
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["plans"]["mode"], "instance");
}

/// A plan pools every inventory it covers, and a co-owner's stronger plan takes an inventory out
/// of the weaker plan's pool: A (Home) owns X and Y, B (Teams) co-owns X. X is Teams', Y is A's
/// Home.
/// Mutation: drop the `jti ==` filter in `plan_pool` -> A's Home pool holds X too and the count
/// reads 8.
#[sqlx::test]
async fn a_plan_pools_what_it_covers_and_a_stronger_co_owner_takes_an_inventory(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let y = create_inventory(&app, &a, "Y").await;
    let b = direct_member(&pool, x, "b@example.com", "owner").await;
    for n in 0..5 {
        create_item(&app, &a, x, json!({ "name": format!("x{n}") })).await;
    }
    for n in 0..3 {
        create_item(&app, &a, y, json!({ "name": format!("y{n}") })).await;
    }
    plan::hold(&pool, &signer, a.user_id, &signer.claims(Plan::Home)).await;
    plan::hold(&pool, &signer, b.user_id, &signer.claims(Plan::Teams)).await;

    let mut conn = pool.acquire().await.unwrap();
    let now = OffsetDateTime::now_utc();
    let on_x = cover::item_limits(&mut conn, &app.state.plans, x, now)
        .await
        .unwrap();
    assert_eq!(on_x.len(), 1);
    assert_eq!(on_x[0].limit, 20_000, "Teams' number");
    assert_eq!(on_x[0].pool, Pool::Inventories(vec![x]));
    assert_eq!(
        cover::count_items(&mut conn, &on_x[0].pool, None)
            .await
            .unwrap(),
        5
    );
    assert_eq!(
        cover::count_writers(&mut conn, &on_x[0].pool)
            .await
            .unwrap(),
        2
    );
    let on_y = cover::item_limits(&mut conn, &app.state.plans, y, now)
        .await
        .unwrap();
    assert_eq!(on_y[0].limit, 2_000, "Home's number");
    assert_eq!(
        cover::count_items(&mut conn, &on_y[0].pool, None)
            .await
            .unwrap(),
        3
    );
}

/// Without a plan, the Free pool is every inventory an account owns, and an inventory with two
/// owners must fit the pool of each (decided question 10). The trash does not count, and a capped
/// count stops at one past the cap.
/// Mutation: drop `and deleted_at is null` from the uncapped pool count -> the trash assertion
/// reads 3.
#[sqlx::test]
async fn the_free_pool_is_every_inventory_an_account_owns(pool: PgPool) {
    let app = App::new(pool.clone());
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let y = create_inventory(&app, &a, "Y").await;
    let c = direct_member(&pool, y, "c@example.com", "owner").await;
    let z = create_inventory(&app, &c, "Z").await;

    let mut conn = pool.acquire().await.unwrap();
    let now = OffsetDateTime::now_utc();
    let mut limits = cover::item_limits(&mut conn, &app.state.plans, y, now)
        .await
        .unwrap();
    assert_eq!(limits.len(), 2, "one Free pool per owner of Y");
    let mut pools: Vec<Vec<Uuid>> = limits
        .drain(..)
        .map(|l| match l.pool {
            Pool::Inventories(mut ids) => {
                ids.sort();
                ids
            }
            Pool::Everything => panic!("account mode never pools everything"),
        })
        .collect();
    pools.sort();
    let mut a_pool = vec![x, y];
    a_pool.sort();
    let mut c_pool = vec![y, z];
    c_pool.sort();
    let mut want = vec![a_pool, c_pool];
    want.sort();
    assert_eq!(pools, want);

    let ids: Vec<_> = make_items(&app, &a, x, 3).await;
    app.delete(&format!("/inventories/{x}/items/{}", ids[0]), &a.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let only_x = Pool::Inventories(vec![x]);
    assert_eq!(
        cover::count_items(&mut conn, &only_x, None).await.unwrap(),
        2,
        "the trash does not count"
    );
    assert_eq!(
        cover::count_items(&mut conn, &only_x, Some(1))
            .await
            .unwrap(),
        2,
        "capped at cap + 1"
    );
}

async fn make_items(app: &App, s: &Session, inventory_id: Uuid, n: usize) -> Vec<Uuid> {
    let mut ids = Vec::with_capacity(n);
    for i in 0..n {
        ids.push(create_item(app, s, inventory_id, json!({ "name": format!("item {i}") })).await);
    }
    ids
}

/// Instance mode pools the whole server under the operator's key, whoever owns what.
/// Mutation: `plan_pool` answers the holder's inventories for `holder: None` too -> the pool is
/// not `Everything`.
#[sqlx::test]
async fn instance_mode_pools_the_whole_server(pool: PgPool) {
    let signer = TestSigner::new();
    let mut claims = signer.claims(Plan::Teams);
    claims.items = 7;
    let key = signer.sign(&claims);
    let app = App::with_config(
        pool.clone(),
        plan::instance(Config::for_tests(), &signer, &key),
    );
    let a = bootstrap(&app).await;
    let mut conn = pool.acquire().await.unwrap();
    let limits = cover::item_limits(
        &mut conn,
        &app.state.plans,
        a.inventory_id,
        OffsetDateTime::now_utc(),
    )
    .await
    .unwrap();
    assert_eq!(limits.len(), 1);
    assert_eq!(limits[0].limit, 7);
    assert_eq!(limits[0].pool, Pool::Everything);
}

/// Free, with nothing redeemed: the account's own Free pool, and a field to enter a key.
/// Mutation: `redeemable: plans.mode() == PlanMode::Instance` -> the body reads
/// `"redeemable": false` and the whole-body assertion fails; so does any field a Free account
/// must not carry (a licensee, seats, a key id).
#[sqlx::test]
async fn a_free_account_reads_its_own_free_pool(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    for n in 0..3 {
        create_item(&app, &s, s.inventory_id, json!({ "name": format!("n{n}") })).await;
    }
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        mine,
        json!({
            "plan": "free", "source": "none", "status": "none", "licensee": null,
            "starts_at": null, "expires_at": null, "grace_until": null, "key_id": null,
            "redeemable": true, "seats": null,
            "items": { "limit": 2000, "used": 3, "read_only": false },
            "ai": null, "held": []
        })
    );
}

/// A redeemed key is the account's plan, and the key itself never leaves the server: the body
/// names it by `key_id` and carries no part of its payload or its signature.
/// MUST-RUN mutation: `key_id: Some(verified.key.clone())` in `plan_view` -> the `key_id`
/// assertion and the `!body.contains(signature)` assertion fail. Nothing else in the body is
/// derived from the key string; every other field is a claim.
#[sqlx::test]
async fn a_claim_is_the_plan_and_the_key_never_leaves(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let s = bootstrap(&app).await;
    let claims = signer.claims(Plan::Teams);
    let key = plan::hold(&pool, &signer, s.user_id, &claims).await;
    let res = app.get("/me/plan", &s.token).await.expect(StatusCode::OK);
    let body = res.text();
    let mine = res.json();
    assert_eq!(mine["plan"], "teams");
    assert_eq!(mine["source"], "account");
    assert_eq!(mine["status"], "active");
    assert_eq!(mine["licensee"], "Test Customer");
    assert_eq!(mine["key_id"], claims.jti.as_str());
    assert_eq!(
        mine["seats"],
        json!({ "of": 8, "used": 1, "counts": "members" })
    );
    assert_eq!(
        mine["items"],
        json!({ "limit": 20000, "used": 0, "read_only": false })
    );
    assert_eq!(mine["held"].as_array().map(Vec::len), Some(1));
    let signature = key.rsplit('.').next().expect("a signature segment");
    assert!(
        !body.contains(signature),
        "the key's signature is in the body: {body}"
    );
    let payload = key.split('.').nth(1).expect("a payload segment");
    assert!(!body.contains(payload), "the key's payload is in the body");
}

/// A lapsed key grants Free, and still says whose plan it was and when it expired, so a client
/// can write "Acme GmbH's plan expired on 1 October".
/// Mutation: report `c.plan` whatever the status -> `plan` reads "teams".
#[sqlx::test]
async fn a_lapsed_claim_is_free_and_says_whose_plan_lapsed(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let s = bootstrap(&app).await;
    plan::hold(
        &pool,
        &signer,
        s.user_id,
        &plan::lapsed(signer.claims(Plan::Teams)),
    )
    .await;
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "free");
    assert_eq!(mine["status"], "lapsed");
    assert_eq!(mine["licensee"], "Test Customer");
    assert!(mine["expires_at"].is_string());
    assert_eq!(mine["items"]["limit"], 2000);
    assert!(mine["seats"].is_null());
}

/// In grace nothing changes: the plan is the plan, with the date its grace ends.
/// Mutation: `in_force` without `Status::Grace` -> `plan` reads "free".
#[sqlx::test]
async fn a_claim_in_grace_changes_nothing(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let s = bootstrap(&app).await;
    plan::hold(
        &pool,
        &signer,
        s.user_id,
        &plan::in_grace(signer.claims(Plan::Teams)),
    )
    .await;
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "teams");
    assert_eq!(mine["status"], "grace");
    assert!(mine["grace_until"].is_string());
}

/// One person may hold several plans (owner, 2026-09-19): the strongest is shown, all are listed.
/// Mutation: list only the shown key in `held` -> the length reads 1.
#[sqlx::test]
async fn several_keys_show_the_strongest_and_list_every_one(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(Config::for_tests(), &signer));
    let s = bootstrap(&app).await;
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Home)).await;
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Teams)).await;
    let mine = app
        .get("/me/plan", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(mine["plan"], "teams");
    assert_eq!(mine["held"].as_array().map(Vec::len), Some(2));
}

/// Instance mode: every account on the server is under the operator's key, nothing is
/// redeemable, and a claim left over from account mode changes nothing.
/// MUST-RUN mutation: in `plan_view`, `match None::<&Arc<Verified>>` instead of
/// `match plans.instance()` -> the second account's `plan` reads "free": `held_by` answers
/// nothing in instance mode, so nothing else can produce the operator's plan for it.
#[sqlx::test]
async fn a_server_with_a_plan_key_covers_every_account(pool: PgPool) {
    let signer = TestSigner::new();
    let key = signer.sign(&signer.claims(Plan::Teams));
    let app = App::with_config(
        pool.clone(),
        plan::instance(Config::for_tests(), &signer, &key),
    );
    let a = bootstrap(&app).await;
    let other = create_inventory(&app, &a, "Other").await;
    let b = direct_member(&pool, other, "b@example.com", "owner").await;
    plan::hold(&pool, &signer, b.user_id, &signer.claims(Plan::Home)).await;
    for s in [&a, &b] {
        let mine = app
            .get("/me/plan", &s.token)
            .await
            .expect(StatusCode::OK)
            .json();
        assert_eq!(mine["plan"], "teams", "{mine}");
        assert_eq!(mine["source"], "instance");
        assert_eq!(mine["redeemable"], false);
        assert_eq!(mine["held"], json!([]));
    }
}
