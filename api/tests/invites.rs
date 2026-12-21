use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use time::format_description::well_known::Rfc3339;
use time::{Duration, OffsetDateTime};

#[sqlx::test]
async fn owner_creates_lists_and_revokes_invites(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "editor", "expires_in_hours": 24, "max_uses": 3 }),
        )
        .await
        .expect(StatusCode::CREATED);
    let created = res.json();
    assert_eq!(created["role"], "editor");
    assert_eq!(created["max_uses"], 3);
    assert_eq!(created["uses"], 0);
    let created_at =
        OffsetDateTime::parse(created["created_at"].as_str().unwrap(), &Rfc3339).unwrap();
    let expires_at =
        OffsetDateTime::parse(created["expires_at"].as_str().unwrap(), &Rfc3339).unwrap();
    let lifetime = expires_at - created_at;
    assert!(
        lifetime > Duration::hours(23) && lifetime < Duration::hours(25),
        "expires_in_hours: 24 gave a lifetime of {lifetime}"
    );
    assert_eq!(created["code"].as_str().unwrap().len(), 10);
    // `Config::for_tests` has no public UI URL, so there is no link to hand out.
    assert!(
        created["url"].is_null(),
        "no public UI URL, no link: {created}"
    );

    let list = app
        .get(&format!("/inventories/{inv}/invites"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list.as_array().unwrap().len(), 1);

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    assert_eq!(
        app.get(&format!("/inventories/{inv}/invites"), &editor.token)
            .await
            .status,
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        app.post(
            &format!("/inventories/{inv}/invites"),
            &editor.token,
            json!({ "role": "viewer" })
        )
        .await
        .status,
        StatusCode::FORBIDDEN
    );

    let id = created["id"].as_str().unwrap();
    app.delete(&format!("/inventories/{inv}/invites/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.delete(&format!("/inventories/{inv}/invites/{id}"), &s.token)
            .await
            .status,
        StatusCode::NOT_FOUND
    );
}

/// Revoking an invite is owner work (spec section 6), like listing and creating them: an editor
/// and a viewer are both refused, and the invite survives both refusals for its owner to revoke.
#[sqlx::test]
async fn only_an_owner_revokes_an_invite(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let created = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "viewer" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let id = created["id"].as_str().unwrap();
    let code = created["code"].as_str().unwrap();

    for role in ["editor", "viewer"] {
        let member = direct_member(&pool, inv, &format!("{role}@example.com"), role).await;
        let res = app
            .delete(&format!("/inventories/{inv}/invites/{id}"), &member.token)
            .await;
        assert_eq!(res.status, StatusCode::FORBIDDEN, "{role}: {}", res.text());
        assert_eq!(res.code(), "forbidden", "{role}");
    }
    app.req("GET", &format!("/api/v1/invites/{code}"), None, None)
        .await
        .expect(StatusCode::OK);

    app.delete(&format!("/inventories/{inv}/invites/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

#[sqlx::test]
async fn invite_validation(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for (body, field) in [
        (
            json!({ "role": "viewer", "expires_in_hours": 0 }),
            "expires_in_hours",
        ),
        (
            json!({ "role": "viewer", "expires_in_hours": 8761 }),
            "expires_in_hours",
        ),
        (json!({ "role": "viewer", "max_uses": 0 }), "max_uses"),
        (json!({ "role": "viewer", "max_uses": 1001 }), "max_uses"),
    ] {
        let res = app
            .post(
                &format!("/inventories/{inv}/invites"),
                &s.token,
                body.clone(),
            )
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "{body}: {}",
            res.text()
        );
        assert_eq!(res.json()["error"]["details"][0]["field"], field, "{body}");
    }
    // Every failing field is reported, not only the first one.
    let res = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "viewer", "expires_in_hours": 0, "max_uses": 1001 }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "{}",
        res.text()
    );
    let fields: Vec<String> = res.json()["error"]["details"]
        .as_array()
        .unwrap()
        .iter()
        .map(|d| d["field"].as_str().unwrap().to_owned())
        .collect();
    assert!(
        fields.contains(&"expires_in_hours".to_owned()),
        "{fields:?}"
    );
    assert!(fields.contains(&"max_uses".to_owned()), "{fields:?}");

    // An unknown role never reaches the validator: the body does not deserialise.
    let res = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "admin" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
    assert_eq!(res.code(), "bad_request");
}

#[sqlx::test]
async fn preview_is_public_and_accept_is_idempotent(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let other_inv = create_inventory(&app, &s, "Garage").await;
    let code = invite(&app, &s, other_inv, "viewer").await;

    let preview = app
        .req("GET", &format!("/api/v1/invites/{code}"), None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        preview,
        json!({ "inventory_name": "Garage", "role": "viewer" })
    );
    assert_eq!(
        app.req("GET", "/api/v1/invites/NOPE000000", None, None)
            .await
            .status,
        StatusCode::NOT_FOUND
    );

    let joiner = {
        let home_code = invite(&app, &s, s.inventory_id, "viewer").await;
        register_with_invite(&app, &home_code, "j@example.com").await
    };
    let res = app
        .post(&format!("/invites/{code}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["id"], other_inv.to_string());
    assert_eq!(res.json()["role"], "viewer");
    app.post(&format!("/invites/{code}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);
    let uses: i32 = sqlx::query_scalar("select uses from invites where code = $1")
        .bind(&code)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(uses, 1);
    let list = app.get("/inventories", &joiner.token).await.json();
    assert_eq!(list.as_array().unwrap().len(), 2);
}

#[sqlx::test]
async fn expired_preview_and_accept_are_gone(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    sqlx::query("update invites set expires_at = now() - interval '1 minute' where code = $1")
        .bind(&code)
        .execute(&pool)
        .await
        .unwrap();
    let res = app
        .req("GET", &format!("/api/v1/invites/{code}"), None, None)
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    let other = create_inventory(&app, &s, "X").await;
    let u = direct_member(&pool, other, "u@example.com", "owner").await;
    assert_eq!(
        app.post(&format!("/invites/{code}/accept"), &u.token, json!({}))
            .await
            .status,
        StatusCode::GONE
    );
}

#[sqlx::test]
async fn an_exhausted_invite_is_gone(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Garage").await;
    let code = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "viewer", "max_uses": 1 }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json()["code"]
        .as_str()
        .unwrap()
        .to_owned();

    let first = direct_member(&pool, s.inventory_id, "a@example.com", "viewer").await;
    app.post(&format!("/invites/{code}/accept"), &first.token, json!({}))
        .await
        .expect(StatusCode::OK);

    let second = direct_member(&pool, s.inventory_id, "b@example.com", "viewer").await;
    assert_eq!(
        app.req("GET", &format!("/api/v1/invites/{code}"), None, None)
            .await
            .status,
        StatusCode::GONE
    );
    let res = app
        .post(&format!("/invites/{code}/accept"), &second.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::GONE);
    assert_eq!(res.code(), "invite_expired");
}

/// A member who already joined keeps getting 200 from `accept`, even once the invite itself is
/// gone: the second call changes nothing, so there is nothing left to be expired or exhausted.
#[sqlx::test]
async fn accepting_again_is_idempotent_for_a_member_of_a_spent_invite(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Garage").await;
    let code = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "viewer", "max_uses": 1 }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json()["code"]
        .as_str()
        .unwrap()
        .to_owned();

    let joiner = direct_member(&pool, s.inventory_id, "j@example.com", "viewer").await;
    app.post(&format!("/invites/{code}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);

    // The single use is spent, so the invite is gone for anybody else.
    let res = app
        .post(&format!("/invites/{code}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["id"], inv.to_string());
    assert_eq!(res.json()["role"], "viewer");

    // Expiry is no different for a member who is already in.
    sqlx::query("update invites set expires_at = now() - interval '1 minute' where code = $1")
        .bind(&code)
        .execute(&pool)
        .await
        .unwrap();
    app.post(&format!("/invites/{code}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);

    let uses: i32 = sqlx::query_scalar("select uses from invites where code = $1")
        .bind(&code)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(uses, 1);
}

/// Security audit M3: a member an owner removed cannot rejoin on the invite that let them in (an
/// open-ended one here, the old Android default), but a NEW invite admits them; and a member who
/// left of their own accord is not locked out of the old one.
/// MUST-RUN mutation: delete the `removed_since` refusal in `invites::redeem` -> the second accept
/// is a 200 and the removed member is back.
#[sqlx::test]
async fn a_removed_member_cannot_rejoin_on_the_invite_that_let_them_in(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    let old = invite(&app, &s, garage, "editor").await;
    let joiner = register_with_invite(&app, &old, "j@example.com").await;
    assert_eq!(joiner.inventory_id, garage);

    app.delete(
        &format!("/inventories/{garage}/members/{}", joiner.user_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let res = app
        .post(&format!("/invites/{old}/accept"), &joiner.token, json!({}))
        .await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.code(), "invite_expired");
    let members: i64 =
        sqlx::query_scalar("select count(*) from memberships where inventory_id = $1")
            .bind(garage)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(members, 1, "only the owner is left");

    // The owner's fresh decision: a new invite works.
    let new = invite(&app, &s, garage, "viewer").await;
    app.post(&format!("/invites/{new}/accept"), &joiner.token, json!({}))
        .await
        .expect(StatusCode::OK);
}

/// Leaving is not a removal: the old invite still takes back somebody who walked out, and the
/// preview still offers it to them. Nothing is recorded for a leave, under either key.
/// Mutation: record the removal for a leave too (`if !leaving` -> `if true` in
/// `members::remove_member`) -> the accept is a 410.
#[sqlx::test]
async fn a_member_who_left_can_rejoin_on_the_same_invite(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    let old = invite(&app, &s, garage, "editor").await;
    let leaver = register_with_invite(&app, &old, "l@example.com").await;
    app.delete(
        &format!("/inventories/{garage}/members/{}", leaver.user_id),
        &leaver.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    for table in ["member_removals", "member_removal_mailboxes"] {
        let n: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(n, 0, "a leave records nothing in {table}");
    }
    app.get(&format!("/invites/{old}"), &leaver.token)
        .await
        .expect(StatusCode::OK);
    app.post(&format!("/invites/{old}/accept"), &leaver.token, json!({}))
        .await
        .expect(StatusCode::OK);
}

/// M3 follow-up: the removal also remembers the mailbox, so deleting the account and registering
/// again -- on the same address, or a `+tag` / case spelling of it -- does not reopen the old
/// invite. The table holds a keyed hash, never the address. Somebody else still joins on it.
/// MUST-RUN mutation: drop the `member_removal_mailboxes` half of `invites::removed_since` -> the
/// re-registration is a 201 and the removed person is back.
#[sqlx::test]
async fn a_removed_member_cannot_rejoin_on_a_new_account_with_the_same_mailbox(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    let old = invite(&app, &s, garage, "editor").await;
    let joiner = register_with_invite(&app, &old, "j@example.com").await;
    app.delete(
        &format!("/inventories/{garage}/members/{}", joiner.user_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    let stored: Vec<u8> = sqlx::query_scalar("select mailbox_hmac from member_removal_mailboxes")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(stored.len(), 32, "an HMAC-SHA256");
    assert!(
        !String::from_utf8_lossy(&stored).contains("example.com"),
        "never the address"
    );

    app.delete_with("/me", &joiner.token, json!({ "password": "correct horse" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let left: i64 = sqlx::query_scalar("select count(*) from member_removals")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(left, 0, "the account half went with the account");

    for email in ["j@example.com", "J+again@Example.com"] {
        let res = app
            .post_anon(
                "/auth/register",
                json!({ "email": email, "password": "correct horse", "display_name": "J", "invite_code": old }),
            )
            .await;
        assert_eq!(res.status, StatusCode::GONE, "{email}: {}", res.text());
        assert_eq!(res.code(), "invite_expired");
    }
    let users: i64 = sqlx::query_scalar("select count(*) from users")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(users, 1, "both registrations rolled back");

    register_with_invite(&app, &old, "k@example.com").await;
}

/// M3 follow-up: the preview refuses a signed-in removed member with the accept's own 410, so
/// it never offers a join the accept refuses. Anonymous, it still previews (it cannot know who
/// is asking; the accept decides then), and so does a stale bearer.
/// MUST-RUN mutation: drop the `removed_since` check from `invites::preview_invite` -> the
/// removed member's preview is a 200.
#[sqlx::test]
async fn the_preview_refuses_a_removed_member_like_the_accept(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    let old = invite(&app, &s, garage, "viewer").await;
    let joiner = register_with_invite(&app, &old, "j@example.com").await;
    app.delete(
        &format!("/inventories/{garage}/members/{}", joiner.user_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    let res = app.get(&format!("/invites/{old}"), &joiner.token).await;
    assert_eq!(res.status, StatusCode::GONE, "{}", res.text());
    assert_eq!(res.code(), "invite_expired");
    let accept = app
        .post(&format!("/invites/{old}/accept"), &joiner.token, json!({}))
        .await;
    assert_eq!(accept.status, res.status);
    assert_eq!(accept.code(), res.code());

    app.req("GET", &format!("/api/v1/invites/{old}"), None, None)
        .await
        .expect(StatusCode::OK);
    app.get(&format!("/invites/{old}"), "tal_not_a_live_token")
        .await
        .expect(StatusCode::OK);
    // A newer invite is an owner's fresh decision, and the preview offers it.
    let new = invite(&app, &s, garage, "viewer").await;
    app.get(&format!("/invites/{new}"), &joiner.token)
        .await
        .expect(StatusCode::OK);
}

/// An invite carries the link to hand a person, `<TALDRO_PUBLIC_UI_URL>/invite/<code>` -- the
/// string the web builds from its own origin -- on the create and on the list, so the app (which
/// knows only the API's origin) can show it and draw its QR. A server without a public UI URL
/// sends null, and the app falls back to the bare code.
#[sqlx::test]
async fn an_invite_carries_its_link_when_the_server_has_a_public_ui_url(pool: PgPool) {
    let config = Config {
        public_ui_url: Some("https://ui.example.com".to_owned()),
        ..Config::for_tests()
    };
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let created = app
        .post(
            &format!("/inventories/{inv}/invites"),
            &s.token,
            json!({ "role": "viewer" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let code = created["code"].as_str().unwrap();
    let link = format!("https://ui.example.com/invite/{code}");
    assert_eq!(created["url"], link.as_str());
    let list = app
        .get(&format!("/inventories/{inv}/invites"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list[0]["url"], link.as_str());
}
