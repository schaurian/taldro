//! Plans: the published contract (PR 1), then resolution, instance mode and `GET /me/plan` (PR 3).

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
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

/// The three plan routes are published and answer 501 until their implementation lands, and each
/// needs a bearer like every `/me` route: a redemption is a write against an account.
/// MUST-RUN mutation: drop the `_user: CurrentUser` argument from `redeem_plan` -> the anonymous
/// redemption answers 501 and `assert_eq!(anonymous.status, StatusCode::UNAUTHORIZED, …)` fails.
/// Nothing else authenticates the route: it is mounted on the plain API router, below no auth
/// layer -- authentication in this crate is the extractor.
#[sqlx::test]
async fn the_plan_routes_are_a_contract_behind_a_bearer(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let routes = [
        ("GET", "/api/v1/me/plan", None),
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
