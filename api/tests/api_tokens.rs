//! API tokens (design, "API tokens"): the extractor's rules and the sweep in this task; creation
//! in Task 11.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

/// Inserts an `api` token the way `POST /me/tokens` will, and returns the bearer.
pub async fn insert_api_token(
    pool: &PgPool,
    user_id: Uuid,
    name: &str,
    expires_in: Option<&str>,
    read_only: bool,
) -> String {
    let t = taldro::auth::token::generate();
    sqlx::query(
        "insert into api_tokens (id, user_id, token_hash, name, kind, expires_at, read_only)
         values ($1, $2, $3, $4, 'api', case when $5::text is null then null else now() + $5::interval end, $6)",
    )
    .bind(Uuid::now_v7())
    .bind(user_id)
    .bind(t.hash)
    .bind(name)
    .bind(expires_in)
    .bind(read_only)
    .execute(pool)
    .await
    .unwrap();
    t.plain
}

/// Mutation: drop the `delete` in the extractor -> the row survives; drop the `expired` check
/// -> a 200.
#[sqlx::test]
async fn an_expired_token_is_refused_with_its_reason_and_deleted(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let expired = insert_api_token(&pool, s.user_id, "old", Some("-1 minute"), false).await;
    let res = app.get("/me", &expired).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
    assert_eq!(res.code(), "unauthorized");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");
    let left: i64 = sqlx::query_scalar("select count(*) from api_tokens where name = 'old'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        left, 0,
        "an expired token is deleted on the request that met it"
    );
    let live = insert_api_token(&pool, s.user_id, "fresh", Some("1 hour"), false).await;
    app.get("/me", &live).await.expect(StatusCode::OK);
}

/// Every method but GET and HEAD, on routes the token could otherwise use, and on routes it never
/// could: the refusal comes from the extractor, so it is the same 403 before any handler.
/// Mutation: enforce it in one handler instead -> every other route answers something else.
#[sqlx::test]
async fn a_read_only_token_may_only_get_and_head(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let ro = insert_api_token(&pool, s.user_id, "reader", None, true).await;
    let inv = s.inventory_id;
    let item = create_item(&app, &s, inv, json!({ "name": "Drill" })).await;

    app.get("/me", &ro).await.expect(StatusCode::OK);
    app.get(&format!("/inventories/{inv}/items"), &ro)
        .await
        .expect(StatusCode::OK);
    app.req("HEAD", "/api/v1/me", Some(&ro), None)
        .await
        .expect(StatusCode::OK);

    let attempts: Vec<(&str, String, Option<serde_json::Value>)> = vec![
        (
            "POST",
            "/api/v1/inventories".to_owned(),
            Some(json!({ "name": "Shed" })),
        ),
        (
            "PATCH",
            "/api/v1/me".to_owned(),
            Some(json!({ "display_name": "Hacked" })),
        ),
        (
            "DELETE",
            format!("/api/v1/inventories/{inv}/items/{item}"),
            None,
        ),
        ("POST", "/api/v1/auth/logout".to_owned(), None),
        ("POST", "/api/v1/me/verification/resend".to_owned(), None),
        (
            "POST",
            "/api/v1/me/tokens".to_owned(),
            Some(json!({ "name": "x" })),
        ),
    ];
    for (method, path, body) in attempts {
        let res = app.req(method, &path, Some(&ro), body).await;
        assert_eq!(
            res.status,
            StatusCode::FORBIDDEN,
            "{method} {path}: {}",
            res.text()
        );
        assert_eq!(res.code(), "forbidden", "{method} {path}");
        assert_eq!(
            res.json()["error"]["details"]["reason"],
            "token_read_only",
            "{method} {path}"
        );
    }
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["display_name"], "Owner", "nothing was written");
    app.get("/me", &ro).await.expect(StatusCode::OK);
}

/// The list carries the three new fields and leaves an expired token out.
#[sqlx::test]
async fn the_list_shows_kind_expiry_and_read_only_and_omits_the_expired(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    insert_api_token(&pool, s.user_id, "ci", Some("30 days"), true).await;
    insert_api_token(&pool, s.user_id, "gone", Some("-1 day"), false).await;
    let list = app
        .get("/me/tokens", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let names: Vec<&str> = list
        .as_array()
        .unwrap()
        .iter()
        .map(|t| t["name"].as_str().unwrap())
        .collect();
    assert_eq!(
        names,
        ["test", "ci"],
        "created order, the expired one absent"
    );
    let session = &list[0];
    assert_eq!(session["kind"], "session");
    assert!(
        session["expires_at"]
            .as_str()
            .is_some_and(|t| t.ends_with('Z')),
        "a session expires (audit L4)"
    );
    assert_eq!(session["read_only"], false);
    assert_eq!(session["current"], true);
    let ci = &list[1];
    assert_eq!(ci["kind"], "api");
    assert!(ci["expires_at"].as_str().is_some_and(|t| t.ends_with('Z')));
    assert_eq!(ci["read_only"], true);
    assert!(ci.get("token").is_none(), "the secret is never listed");
}

/// Mutation: drop `- interval '7 days'` on the mail_tokens delete -> 3 rows, not 2.
#[sqlx::test]
async fn the_hourly_sweep_purges_expired_tokens_and_week_old_links(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    insert_api_token(&pool, s.user_id, "expired", Some("-1 minute"), false).await;
    let live = insert_api_token(&pool, s.user_id, "live", Some("1 day"), false).await;
    for (age, label) in [("-8 days", "old"), ("-1 day", "recent"), ("1 hour", "live")] {
        sqlx::query("insert into mail_tokens (id, user_id, kind, token_hash, expires_at) values ($1, $2, 'verify', $3, now() + $4::interval)")
            .bind(Uuid::now_v7())
            .bind(s.user_id)
            .bind(format!("hash-{label}").into_bytes())
            .bind(age)
            .execute(&pool)
            .await
            .unwrap();
    }
    let removed = taldro::auth::tokens::purge_expired(&pool).await.unwrap();
    assert_eq!(removed, 2, "one expired bearer, one week-old link");
    app.get("/me", &live).await.expect(StatusCode::OK);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let links: i64 = sqlx::query_scalar("select count(*) from mail_tokens")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        links, 2,
        "the recent and the live link stay, so a late click still reads token_expired"
    );
    assert_eq!(taldro::auth::tokens::purge_expired(&pool).await.unwrap(), 0);
}

async fn create(app: &App, token: &str, body: serde_json::Value) -> Resp {
    app.post("/me/tokens", token, body).await
}

/// Mutation: return the secret from `GET /me/tokens` too -> the "never listed" assertion fails.
#[sqlx::test]
async fn a_session_creates_an_api_token_whose_secret_is_shown_once(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = create(
        &app,
        &s.token,
        json!({ "name": " CI ", "expires_in_days": 30, "read_only": true }),
    )
    .await
    .expect(StatusCode::CREATED)
    .json();
    let secret = created["token"].as_str().unwrap();
    assert!(secret.starts_with("tal_") && secret.len() == 47, "{secret}");
    assert_eq!(created["name"], "CI");
    assert_eq!(created["kind"], "api");
    assert_eq!(created["read_only"], true);
    let created_at = time::OffsetDateTime::parse(
        created["created_at"].as_str().unwrap(),
        &time::format_description::well_known::Rfc3339,
    )
    .unwrap();
    let expires_at = time::OffsetDateTime::parse(
        created["expires_at"].as_str().unwrap(),
        &time::format_description::well_known::Rfc3339,
    )
    .unwrap();
    let life = expires_at - created_at;
    assert!(
        life > time::Duration::days(29) && life <= time::Duration::days(30),
        "{life}"
    );

    let list = app
        .get("/me/tokens", secret)
        .await
        .expect(StatusCode::OK)
        .json();
    let mine = list
        .as_array()
        .unwrap()
        .iter()
        .find(|t| t["name"] == "CI")
        .unwrap();
    assert_eq!(mine["current"], true);
    assert_eq!(mine["id"], created["id"]);
    assert!(mine.get("token").is_none(), "the secret is never listed");

    let forever = create(&app, &s.token, json!({ "name": "forever" }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert!(forever["expires_at"].is_null());
    assert_eq!(forever["read_only"], false);
}

/// Mutation: drop the kind check -> a 201.
#[sqlx::test]
async fn an_api_token_cannot_mint_tokens(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let api = create(&app, &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    let res = create(&app, &api, json!({ "name": "another" })).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "session_required");
}

/// Mutation: drop the partial index's `where kind = 'api'` from the `on conflict` -> a session
/// named "phone" twice is what breaks, in `login_issues_a_new_token...` (tests/auth.rs).
#[sqlx::test]
async fn names_are_unique_among_an_accounts_api_tokens(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create(&app, &s.token, json!({ "name": "phone" }))
        .await
        .expect(StatusCode::CREATED);
    let res = create(&app, &s.token, json!({ "name": "phone" })).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), "token_name_taken");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_name_taken");
    // A session may share the name, and so may another account's API token.
    app.post_anon(
        "/auth/login",
        json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "phone" }),
    )
    .await
    .expect(StatusCode::OK);
    let other = direct_member(&pool, s.inventory_id, "other@example.com", "viewer").await;
    create(&app, &other.token, json!({ "name": "phone" }))
        .await
        .expect(StatusCode::CREATED);
}

#[sqlx::test]
async fn token_creation_validates_name_and_expiry(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    create(&app, &s.token, json!({ "name": "" }))
        .await
        .expect_invalid("name");
    create(&app, &s.token, json!({ "name": "n".repeat(65) }))
        .await
        .expect_invalid("name");
    create(&app, &s.token, json!({ "name": "bell\u{7}" }))
        .await
        .expect_invalid("name");
    create(
        &app,
        &s.token,
        json!({ "name": "ok", "expires_in_days": 0 }),
    )
    .await
    .expect_invalid("expires_in_days");
    create(
        &app,
        &s.token,
        json!({ "name": "ok", "expires_in_days": 3651 }),
    )
    .await
    .expect_invalid("expires_in_days");
    create(
        &app,
        &s.token,
        json!({ "name": "n".repeat(64), "expires_in_days": 3650 }),
    )
    .await
    .expect(StatusCode::CREATED);
}

/// The design's own note: a read-only token cannot log itself out; a session revokes it.
#[sqlx::test]
async fn a_read_only_token_is_revoked_from_a_session(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let created = create(
        &app,
        &s.token,
        json!({ "name": "reader", "read_only": true }),
    )
    .await
    .expect(StatusCode::CREATED)
    .json();
    let ro = created["token"].as_str().unwrap();
    let res = app.post("/auth/logout", ro, json!({})).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_read_only");
    app.delete(
        &format!("/me/tokens/{}", created["id"].as_str().unwrap()),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", ro).await.status, StatusCode::UNAUTHORIZED);
}

/// "Every token" in the reset includes API tokens. Mutation: `delete ... where kind = 'session'`
/// in `reset` -> the API token survives.
#[sqlx::test]
async fn a_password_reset_revokes_api_tokens_as_well(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap_verified(&app).await;
    let api = create(&app, &s.token, json!({ "name": "script" }))
        .await
        .expect(StatusCode::CREATED)
        .json()["token"]
        .as_str()
        .unwrap()
        .to_owned();
    app.post_anon("/auth/forgot", json!({ "email": "owner@example.com" }))
        .await
        .expect(StatusCode::ACCEPTED);
    app.settle().await;
    let token = link_token(&app.mail().last_to("owner@example.com").unwrap());
    app.post_anon(
        "/auth/reset",
        json!({ "token": token, "new_password": "brand new pass" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &api).await.status, StatusCode::UNAUTHORIZED);
}

/// The list and the revoke are the account's own, not the instance's.
///
/// Both queries carry `user_id`, and nothing else stands between one member and another's
/// bearers: the path of `DELETE /me/tokens/{id}` is a raw uuid, so without that predicate any
/// member could list the ids of the whole instance and delete them.
///
/// Mutation: drop `where user_id = $1` from `list_tokens` -> B's list holds A's two rows and the
/// name assertion reads `["test", "test", "scripts"]`. Drop `and user_id = $2` from
/// `revoke_token` -> the delete answers 204 and A's token stops working.
#[sqlx::test]
async fn the_token_list_and_revoke_are_the_callers_own(pool: PgPool) {
    let app = App::new(pool.clone());
    let a = bootstrap(&app).await;
    let b = direct_member(&pool, a.inventory_id, "b@example.com", "editor").await;
    let scripts = create(&app, &a.token, json!({ "name": "scripts" }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let scripts_id = scripts["id"].as_str().unwrap().to_owned();
    let scripts_secret = scripts["token"].as_str().unwrap().to_owned();
    let a_session_id = app
        .get("/me/tokens", &a.token)
        .await
        .expect(StatusCode::OK)
        .json()[0]["id"]
        .as_str()
        .unwrap()
        .to_owned();

    let list = app
        .get("/me/tokens", &b.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let rows = list.as_array().unwrap().clone();
    let names: Vec<&str> = rows.iter().map(|t| t["name"].as_str().unwrap()).collect();
    assert_eq!(names, ["test"], "B sees B's one session and nothing of A's");
    for id in [&a_session_id, &scripts_id] {
        assert!(
            !rows.iter().any(|t| t["id"] == id.as_str()),
            "A's token {id} is in B's list: {list}"
        );
    }

    for id in [&a_session_id, &scripts_id] {
        let res = app.delete(&format!("/me/tokens/{id}"), &b.token).await;
        assert_eq!(
            res.status,
            StatusCode::NOT_FOUND,
            "B revoked A's token {id}: {}",
            res.text()
        );
        assert_eq!(res.json()["error"]["details"]["resource"], "token");
    }
    app.get("/me", &a.token).await.expect(StatusCode::OK);
    app.get("/me", &scripts_secret).await.expect(StatusCode::OK);
}

/// Audit L4: a login session expires on the server 30 days after the login, the web cookie's
/// lifetime, and past that the bearer is a 401 `token_expired` like any expired token.
/// MUST-RUN mutation: insert the session in `issue_token` without `expires_at` -> the first
/// assertion reads `None`.
#[sqlx::test]
async fn a_login_session_expires_thirty_days_after_the_login(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let days: Option<f64> = sqlx::query_scalar(
        "select extract(epoch from expires_at - created_at)::float8 / 86400 from api_tokens
         where user_id = $1 and kind = 'session'",
    )
    .bind(s.user_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    let days = days.expect("a session token carries an expiry");
    assert!((29.99..=30.01).contains(&days), "{days}");
    assert_eq!(taldro::auth::handlers::SESSION_TTL_DAYS, 30);

    sqlx::query(
        "update api_tokens set expires_at = now() - interval '1 second' where user_id = $1",
    )
    .bind(s.user_id)
    .execute(&pool)
    .await
    .unwrap();
    let res = app.get("/me", &s.token).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_expired");
}
