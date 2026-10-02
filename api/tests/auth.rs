use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

#[sqlx::test]
async fn first_registration_bootstraps_an_owner_with_a_home_inventory(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .post_anon(
            "/auth/register",
            json!({
                "email": " First@Example.com ",
                "password": "correct horse",
                "display_name": "  First  "
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    let body = res.json();
    assert!(body["token"].as_str().unwrap().starts_with("tal_"));
    assert_eq!(body["token"].as_str().unwrap().len(), 47);
    assert_eq!(body["user"]["email"], "first@example.com");
    assert_eq!(body["user"]["display_name"], "First");
    assert!(body["user"]["created_at"].as_str().unwrap().ends_with('Z'));
    assert_eq!(body["inventory"]["name"], "Home");
    assert_eq!(body["inventory"]["role"], "owner");
    assert_eq!(body["inventory"]["item_count"], 0);
}

/// A second registration under `open` -- which is what `App::new` runs -- joins by code where one
/// is given and otherwise gets a `Home` of its own. An invite names a particular inventory and a
/// role in it, and `open` does not make that meaningless; the mode only decides what happens when
/// there is no code.
#[sqlx::test]
async fn a_second_registration_joins_by_code_or_gets_its_own_home(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    let own = app
        .post_anon(
            "/auth/register",
            json!({
                "email": "c@example.com", "password": "correct horse", "display_name": "C"
            }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(own["inventory"]["name"], "Home");

    let res = app
        .post_anon(
            "/auth/register",
            json!({
                "email": "b@example.com", "password": "correct horse", "display_name": "B",
                "invite_code": "NOPE123456"
            }),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "invite");

    // The invite endpoints arrive in Task 5; insert one directly.
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by) values ($1, $2, 'ABCDEFGHJK', 'editor', $3)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id)
        .execute(&pool).await.unwrap();
    let res = app
        .post_anon(
            "/auth/register",
            json!({
                "email": "b@example.com", "password": "correct horse", "display_name": "B",
                "invite_code": " abcdefghjk "
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["inventory"]["id"], s.inventory_id.to_string());
    assert_eq!(res.json()["inventory"]["role"], "editor");
    let uses: i32 = sqlx::query_scalar("select uses from invites where code = 'ABCDEFGHJK'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(uses, 1);
}

#[sqlx::test]
async fn expired_or_exhausted_invites_are_gone(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, expires_at) values ($1, $2, 'EXPIRED000', 'viewer', $3, now() - interval '1 hour')")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, max_uses, uses) values ($1, $2, 'USEDUP0000', 'viewer', $3, 1, 1)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    for code in ["EXPIRED000", "USEDUP0000"] {
        let res = app
            .post_anon(
                "/auth/register",
                json!({
                    "email": format!("{code}@example.com"), "password": "correct horse", "display_name": "X", "invite_code": code
                }),
            )
            .await;
        assert_eq!(res.status, StatusCode::GONE, "{code}");
        assert_eq!(res.code(), "invite_expired");
    }
}

#[sqlx::test]
async fn registration_validates_every_field_at_once(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .post_anon(
            "/auth/register",
            json!({ "email": "nope", "password": "short", "display_name": "" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let fields: Vec<String> = res.json()["error"]["details"]
        .as_array()
        .unwrap()
        .iter()
        .map(|d| d["field"].as_str().unwrap().to_owned())
        .collect();
    assert_eq!(fields, ["email", "display_name", "password"]);
}

/// Spec section 10's account limits at both edges: the maximum is accepted, and one character
/// more is a 422 naming the field, on every route that takes it. The numbers are the spec's,
/// written out here rather than read from the handlers, which are what this checks.
#[sqlx::test]
async fn account_limits_accept_the_maximum_and_refuse_one_more(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    // "@example.com" is 12 of the 254 characters an email may have.
    let email = |n: usize| format!("{}@example.com", "e".repeat(n - 12));

    // Registration: (field, value at the maximum, value one past it).
    for (i, (field, at_max, over)) in [
        ("email", email(254), email(255)),
        ("password", "p".repeat(128), "p".repeat(129)),
        ("display_name", "d".repeat(100), "d".repeat(101)),
        ("token_name", "t".repeat(100), "t".repeat(101)),
    ]
    .into_iter()
    .enumerate()
    {
        let mut body = json!({
            "email": format!("bound{i}@example.com"), "password": "correct horse",
            "display_name": "Bound", "token_name": "phone", "invite_code": code
        });
        body[field] = json!(at_max);
        let created = app
            .post_anon("/auth/register", body.clone())
            .await
            .expect(StatusCode::CREATED)
            .json();
        if field == "email" || field == "display_name" {
            assert_eq!(
                created["user"][field],
                at_max.as_str(),
                "{field} stored whole"
            );
        }
        body["email"] = json!(format!("over{i}@example.com"));
        body[field] = json!(over);
        app.post_anon("/auth/register", body)
            .await
            .expect_invalid(field);
    }

    // Login names its token too.
    let login = |token_name: String| {
        json!({
            "email": "owner@example.com", "password": "correct horse", "token_name": token_name
        })
    };
    app.post_anon("/auth/login", login("t".repeat(100)))
        .await
        .expect(StatusCode::OK);
    app.post_anon("/auth/login", login("t".repeat(101)))
        .await
        .expect_invalid("token_name");

    // Renaming the account.
    let me = app
        .patch("/me", &s.token, json!({ "display_name": "d".repeat(100) }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(me["display_name"], "d".repeat(100));
    app.patch("/me", &s.token, json!({ "display_name": "d".repeat(101) }))
        .await
        .expect_invalid("display_name");

    // Changing the password: last, because it replaces the one the logins above use.
    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "correct horse", "new_password": "p".repeat(128) }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "p".repeat(128), "new_password": "p".repeat(129) }),
    )
    .await
    .expect_invalid("new_password");
}

#[sqlx::test]
async fn duplicate_email_conflicts(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by) values ($1, $2, 'DUPE000000', 'viewer', $3)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    let res = app
        .post_anon(
            "/auth/register",
            json!({
                "email": "OWNER@example.com", "password": "correct horse", "display_name": "Dup", "invite_code": "DUPE000000"
            }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "email_taken");
}

#[sqlx::test]
async fn login_issues_a_new_token_and_rejects_bad_credentials(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "phone" }),
        )
        .await
        .expect(StatusCode::OK);
    let token = res.json()["token"].as_str().unwrap().to_owned();
    assert_ne!(token, s.token);
    app.get("/me", &token).await.expect(StatusCode::OK);

    for (email, password) in [
        ("owner@example.com", "wrong"),
        ("nobody@example.com", "correct horse"),
    ] {
        let res = app
            .post_anon(
                "/auth/login",
                json!({ "email": email, "password": password, "token_name": "x" }),
            )
            .await;
        assert_eq!(res.status, StatusCode::UNAUTHORIZED);
        assert_eq!(res.code(), "invalid_credentials");
    }
}

#[sqlx::test]
async fn me_requires_a_valid_bearer_token(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
    assert_eq!(me["id"], s.user_id.to_string());

    let res = app.req("GET", "/api/v1/me", None, None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    assert_eq!(res.code(), "unauthorized");
    let res = app.get("/me", "tal_definitelynotatoken").await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    let res = app.req("GET", "/api/v1/me", Some("Basic abc"), None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}

/// RFC 9110 section 11.1: the authentication scheme is case-insensitive, so a client that sends
/// `bearer` -- several HTTP libraries lowercase it -- has to authenticate like one sending `Bearer`.
#[sqlx::test]
async fn the_bearer_scheme_is_case_insensitive(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    for scheme in ["Bearer", "bearer", "BEARER", "BeArEr"] {
        let req = http::Request::get("/api/v1/me")
            .header("authorization", format!("{scheme} {}", s.token))
            .body(axum::body::Body::empty())
            .unwrap();
        let res = tower::ServiceExt::oneshot(app.router.clone(), req)
            .await
            .unwrap();
        assert_eq!(res.status(), StatusCode::OK, "scheme {scheme}");
    }
    // Case-insensitive is not prefix-insensitive: a scheme that merely starts with the letters
    // of `Bearer` is a different scheme and carries no credential this API accepts. Each of these
    // names its code as well as its status: the extractor has two other 401s to give
    // (`invalid_credentials` among them), and a rejection that started returning one of those
    // would still be a 401.
    for scheme in ["Bearerish", "Basic", "Bear"] {
        let req = http::Request::get("/api/v1/me")
            .header("authorization", format!("{scheme} {}", s.token))
            .body(axum::body::Body::empty())
            .unwrap();
        let res = tower::ServiceExt::oneshot(app.router.clone(), req)
            .await
            .unwrap();
        assert_eq!(res.status(), StatusCode::UNAUTHORIZED, "scheme {scheme}");
        let body = http_body_util::BodyExt::collect(res.into_body())
            .await
            .unwrap()
            .to_bytes();
        let v: serde_json::Value = serde_json::from_slice(&body).unwrap();
        assert_eq!(v["error"]["code"], "unauthorized", "scheme {scheme}");
    }
}

#[sqlx::test]
async fn patch_me_changes_display_name(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app
        .patch("/me", &s.token, json!({ "display_name": " New Name " }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(me["display_name"], "New Name");
    let res = app
        .patch("/me", &s.token, json!({ "display_name": "" }))
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
}

/// Each concurrent PATCH must return the name it wrote itself, never a sibling's.
/// Only holds if the write and the read of the result are one atomic statement.
#[sqlx::test]
async fn concurrent_patch_me_each_returns_its_own_write(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    for round in 0..20 {
        let (a, b, c, d) = (
            format!("Alpha {round}"),
            format!("Bravo {round}"),
            format!("Delta {round}"),
            format!("Echo {round}"),
        );
        let (ra, rb, rc, rd) = tokio::join!(
            app.patch("/me", &s.token, json!({ "display_name": a })),
            app.patch("/me", &s.token, json!({ "display_name": b })),
            app.patch("/me", &s.token, json!({ "display_name": c })),
            app.patch("/me", &s.token, json!({ "display_name": d })),
        );
        for (res, want) in [(ra, a), (rb, b), (rc, c), (rd, d)] {
            assert_eq!(res.expect(StatusCode::OK).json()["display_name"], want);
        }
    }
}

#[sqlx::test]
async fn logout_revokes_only_the_current_token(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "other" }),
        )
        .await
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    app.post("/auth/logout", &s.token, json!({}))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me", &s.token).await.status,
        StatusCode::UNAUTHORIZED
    );
    app.get("/me", &other).await.expect(StatusCode::OK);
}

#[sqlx::test]
async fn tokens_can_be_listed_and_revoked(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "tablet" }),
        )
        .await
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let list = app
        .get("/me/tokens", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let tokens = list.as_array().unwrap();
    assert_eq!(tokens.len(), 2);
    let current = tokens.iter().find(|t| t["current"] == true).unwrap();
    assert_eq!(current["name"], "test");
    let tablet = tokens.iter().find(|t| t["name"] == "tablet").unwrap();
    assert_eq!(tablet["current"], false);
    assert!(tablet["last_used_at"].is_null());
    let tablet_id = tablet["id"].as_str().unwrap();

    app.delete(&format!("/me/tokens/{tablet_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me", &other).await.status,
        StatusCode::UNAUTHORIZED
    );
    let res = app
        .delete(&format!("/me/tokens/{tablet_id}"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    let res = app.delete("/me/tokens/not-a-uuid", &s.token).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

/// `DELETE /me/tokens/{id}` revokes the caller's own tokens and nobody else's. A token id is not a
/// capability: another account's id gets the 404 an id that never existed gets, and the token it
/// names keeps working.
#[sqlx::test]
async fn another_accounts_token_cannot_be_revoked(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "other@example.com", "viewer").await;
    let theirs = app
        .get("/me/tokens", &other.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let their_id = theirs[0]["id"].as_str().unwrap().to_owned();

    let res = app
        .delete(&format!("/me/tokens/{their_id}"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "body: {}", res.text());
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], "token");

    app.get("/me", &other.token).await.expect(StatusCode::OK);
    let theirs = app
        .get("/me/tokens", &other.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        theirs[0]["id"],
        their_id.as_str(),
        "the token is still listed"
    );
}

/// Two tokens minted in the same instant share a `created_at`, and `order by created_at` alone
/// leaves their relative order up to the plan: the list can come back in one order now and the
/// other after a vacuum. The id breaks the tie, so a client paging or diffing the list sees the
/// same sequence every time.
#[sqlx::test]
async fn tokens_sharing_a_created_at_list_in_a_stable_order(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    let mut ids: Vec<Uuid> = (0..4).map(|_| Uuid::now_v7()).collect();
    ids.sort();
    // Inserted largest id first so an unordered scan returns them backwards.
    //
    // One connection for the whole loop. On `.execute(&pool)` each iteration was its own acquire
    // against `#[sqlx::test]`'s pool, whose reaper closes a connection a second after it goes idle
    // -- so on a loaded box every insert could have to open one, and this loop is where a 12-thread
    // run failed at 71.5 s with `PoolTimedOut`. Fixture rows are setup, not the thing under test.
    let mut conn = acquire(&pool).await;
    for id in ids.iter().rev() {
        sqlx::query(
            "insert into api_tokens (id, user_id, token_hash, name, created_at)
             values ($1, $2, $3, 'tied', timestamptz '2020-01-01 00:00:00+00')",
        )
        .bind(id)
        .bind(s.user_id)
        .bind(taldro::auth::token::generate().hash)
        .execute(&mut *conn)
        .await
        .unwrap();
    }
    drop(conn);

    let list = app
        .get("/me/tokens", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let listed: Vec<Uuid> = list
        .as_array()
        .unwrap()
        .iter()
        .filter(|t| t["name"] == "tied")
        .map(|t| Uuid::parse_str(t["id"].as_str().unwrap()).unwrap())
        .collect();
    assert_eq!(listed, ids, "tied timestamps must be ordered by id");
}

#[sqlx::test]
async fn using_a_token_records_last_used_at_once_per_five_minutes(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let before: Option<time::OffsetDateTime> =
        sqlx::query_scalar("select last_used_at from api_tokens")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(before.is_none(), "registration must not count as a use");
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let first: Option<time::OffsetDateTime> =
        sqlx::query_scalar("select last_used_at from api_tokens")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(first.is_some());
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let second: Option<time::OffsetDateTime> =
        sqlx::query_scalar("select last_used_at from api_tokens")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        first, second,
        "a second use within five minutes must not write"
    );
}

/// Every other bearer goes: a second session, a named API token and a read-only one alike. Only
/// the session that asked stays.
///
/// MUST-RUN mutations (#312's MEDIUM): in the `Session` arm of `replace_password`,
/// * B: delete only `kind = 'session'` rows -> "an API token still works".
/// * E: spare `read_only` rows -> "a read-only token still works".
#[sqlx::test]
async fn changing_the_password_revokes_other_tokens(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "other" }),
        )
        .await
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let script = app
        .post("/me/tokens", &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let reader = read_only_token(&app, &s).await;

    let res = app
        .post(
            "/me/password",
            &s.token,
            json!({ "current_password": "wrong", "new_password": "new password 1" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    assert_eq!(res.code(), "invalid_credentials");

    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "correct horse", "new_password": "new password 1" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    for (what, token) in [
        ("a second session", &other),
        ("an API token", &script),
        ("a read-only token", &reader),
    ] {
        assert_eq!(
            app.get("/me", token).await.status,
            StatusCode::UNAUTHORIZED,
            "{what} still works"
        );
    }
    app.post_anon(
        "/auth/login",
        json!({ "email": "owner@example.com", "password": "new password 1", "token_name": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}

/// With no mail configured an account counts as verified from the moment it exists (design,
/// "Email disabled"), and `GET /me` says so.
///
/// Mutation: write `null` instead of `now()` in the register insert -> `email_verified_at` is not
/// an RFC 3339 instant.
#[sqlx::test]
async fn without_mail_an_account_is_verified_at_registration(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert!(
        me["email_verified_at"]
            .as_str()
            .is_some_and(|t| t.ends_with('Z')),
        "email_verified_at has to be an RFC 3339 instant: {me}"
    );
}
