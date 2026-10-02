use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use time::OffsetDateTime;
use time::format_description::well_known::Rfc3339;

#[sqlx::test]
async fn members_are_listed_with_roles(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let v = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let list = app
        .get(&format!("/inventories/{inv}/members"), &v.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let list = list.as_array().unwrap();
    assert_eq!(list.len(), 2);
    let owner = list.iter().find(|m| m["role"] == "owner").unwrap();
    assert_eq!(owner["user_id"], s.user_id.to_string());
    assert_eq!(owner["display_name"], "Owner");
    let viewer = list.iter().find(|m| m["role"] == "viewer").unwrap();
    assert_eq!(viewer["user_id"], v.user_id.to_string());
    // Oldest membership first, and both timestamps are RFC 3339.
    let joined = |m: &serde_json::Value| {
        OffsetDateTime::parse(m["joined_at"].as_str().expect("joined_at"), &Rfc3339).unwrap()
    };
    assert!(joined(owner) <= joined(viewer));
    assert_eq!(list[0]["user_id"], s.user_id.to_string());
}

#[sqlx::test]
async fn owner_changes_roles_and_removes_members(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let v = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let e = direct_member(&pool, inv, "e@example.com", "editor").await;

    let res = app
        .patch(
            &format!("/inventories/{inv}/members/{}", v.user_id),
            &s.token,
            json!({ "role": "editor" }),
        )
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["role"], "editor");
    assert_eq!(
        app.patch(
            &format!("/inventories/{inv}/members/{}", v.user_id),
            &e.token,
            json!({ "role": "owner" })
        )
        .await
        .status,
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        app.patch(
            &format!("/inventories/{inv}/members/{}", uuid::Uuid::now_v7()),
            &s.token,
            json!({ "role": "owner" })
        )
        .await
        .status,
        StatusCode::NOT_FOUND
    );

    app.delete(
        &format!("/inventories/{inv}/members/{}", v.user_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get(&format!("/inventories/{inv}"), &v.token)
            .await
            .status,
        StatusCode::NOT_FOUND
    );
    assert_eq!(
        app.delete(
            &format!("/inventories/{inv}/members/{}", s.user_id),
            &e.token
        )
        .await
        .status,
        StatusCode::FORBIDDEN
    );
}

#[sqlx::test]
async fn anyone_can_leave_except_the_last_owner(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let e = direct_member(&pool, inv, "e@example.com", "editor").await;
    app.delete(
        &format!("/inventories/{inv}/members/{}", e.user_id),
        &e.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    let res = app
        .delete(
            &format!("/inventories/{inv}/members/{}", s.user_id),
            &s.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "last_owner");
    let res = app
        .patch(
            &format!("/inventories/{inv}/members/{}", s.user_id),
            &s.token,
            json!({ "role": "viewer" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);

    let o2 = direct_member(&pool, inv, "o2@example.com", "owner").await;
    app.delete(
        &format!("/inventories/{inv}/members/{}", s.user_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let res = app
        .patch(
            &format!("/inventories/{inv}/members/{}", o2.user_id),
            &o2.token,
            json!({ "role": "editor" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
}

#[sqlx::test]
async fn delete_me_needs_password_and_refuses_last_owners(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .delete_with("/me", &s.token, json!({ "password": "wrong" }))
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    let res = app
        .delete_with("/me", &s.token, json!({ "password": "correct horse" }))
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "last_owner");
    assert_eq!(
        res.json()["error"]["details"]["inventory_ids"][0],
        s.inventory_id.to_string()
    );

    let o2 = direct_member(&pool, s.inventory_id, "o2@example.com", "owner").await;
    app.delete_with("/me", &s.token, json!({ "password": "correct horse" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get("/me", &s.token).await.status,
        StatusCode::UNAUTHORIZED
    );
    let members = app
        .get(
            &format!("/inventories/{}/members", s.inventory_id),
            &o2.token,
        )
        .await
        .json();
    assert_eq!(members.as_array().unwrap().len(), 1);
}

/// Owner count after the dust settles: the invariant the last-owner rule exists to protect.
async fn owner_count(pool: &PgPool, inventory_id: uuid::Uuid) -> i64 {
    sqlx::query_scalar(
        "select count(*) from memberships where inventory_id = $1 and role = 'owner'",
    )
    .bind(inventory_id)
    .fetch_one(pool)
    .await
    .unwrap()
}

/// One owner halfway out of `inventory_id`: the lock the last-owner guard takes and the delete it
/// makes, in a transaction the caller commits when it wants the other request to see them.
async fn owner_leaving(
    pool: &PgPool,
    inventory_id: uuid::Uuid,
    user_id: uuid::Uuid,
) -> sqlx::Transaction<'static, sqlx::Postgres> {
    let mut tx = pool.begin().await.unwrap();
    sqlx::query("select 1 from inventories where id = $1 for update")
        .bind(inventory_id)
        .execute(&mut *tx)
        .await
        .unwrap();
    sqlx::query("delete from memberships where inventory_id = $1 and user_id = $2")
        .bind(inventory_id)
        .bind(user_id)
        .execute(&mut *tx)
        .await
        .unwrap();
    tx
}

/// The second of two owners leaving at the same instant has to wait for the first one to commit and
/// then be refused: an uncommitted departure is invisible to a plain read, so a guard that does not
/// lock lets both leave and the inventory ends up ownerless.
#[sqlx::test]
async fn leaving_waits_for_an_owner_leaving_alongside(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let o2 = direct_member(&pool, inv, "o2@example.com", "owner").await;

    let tx = owner_leaving(&pool, inv, s.user_id).await;
    let leaving = tokio::spawn({
        let app = App::new(pool.clone());
        let path = format!("/inventories/{inv}/members/{}", o2.user_id);
        let token = o2.token.clone();
        async move { app.delete(&path, &token).await }
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    assert!(
        !leaving.is_finished(),
        "the second owner left without waiting for the first one's transaction"
    );

    tx.commit().await.unwrap();
    let res = leaving.await.unwrap();
    assert_eq!(res.status, StatusCode::CONFLICT, "body: {}", res.text());
    assert_eq!(res.code(), "last_owner");
    assert_eq!(owner_count(&pool, inv).await, 1);
}

/// The same race one step up: demoting yourself while the other owner is leaving.
#[sqlx::test]
async fn demotion_waits_for_an_owner_leaving_alongside(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let o2 = direct_member(&pool, inv, "o2@example.com", "owner").await;

    let tx = owner_leaving(&pool, inv, s.user_id).await;
    let demoting = tokio::spawn({
        let app = App::new(pool.clone());
        let path = format!("/inventories/{inv}/members/{}", o2.user_id);
        let token = o2.token.clone();
        async move { app.patch(&path, &token, json!({ "role": "viewer" })).await }
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    assert!(
        !demoting.is_finished(),
        "the last owner demoted itself without waiting for the other owner's transaction"
    );

    tx.commit().await.unwrap();
    let res = demoting.await.unwrap();
    assert_eq!(res.status, StatusCode::CONFLICT, "body: {}", res.text());
    assert_eq!(res.code(), "last_owner");
    assert_eq!(owner_count(&pool, inv).await, 1);
}

/// And through `DELETE /me`, which decides the same question with its own query.
#[sqlx::test]
async fn deleting_an_account_waits_for_an_owner_leaving_alongside(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let o2 = direct_member(&pool, inv, "o2@example.com", "owner").await;

    let tx = owner_leaving(&pool, inv, s.user_id).await;
    let deleting = tokio::spawn({
        let app = App::new(pool.clone());
        let token = o2.token.clone();
        async move {
            app.delete_with("/me", &token, json!({ "password": "correct horse" }))
                .await
        }
    });
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    assert!(
        !deleting.is_finished(),
        "the account was deleted without waiting for the other owner's transaction"
    );

    tx.commit().await.unwrap();
    let res = deleting.await.unwrap();
    assert_eq!(res.status, StatusCode::CONFLICT, "body: {}", res.text());
    assert_eq!(res.code(), "last_owner");
    assert_eq!(
        res.json()["error"]["details"]["inventory_ids"][0],
        inv.to_string()
    );
    assert_eq!(owner_count(&pool, inv).await, 1);
}

/// `delete_me` decides which inventories it must guard from one read, and locked only what that
/// read returned. An inventory the account was promoted into afterwards was therefore neither
/// locked nor re-checked, and the account could be deleted out of it as its last owner.
///
/// The interleaving is deterministic rather than a race. A transaction holds the account's `users`
/// row `for share`, and every ordering of the handler has to queue behind it — the fixed one at
/// the freeze it takes before reading anything, the unfixed one at `delete from users`, which is
/// after its guard has already passed. While the deletion waits there, that transaction makes the
/// account the sole owner of a second inventory and commits. A handler that reads its owned set
/// after the wait sees the new inventory and answers 409; the unfixed one had already decided, and
/// deleted, leaving `Loft` with no owner at all.
#[sqlx::test]
async fn deleting_an_account_sees_an_inventory_it_was_promoted_into(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let o2 = direct_member(&pool, s.inventory_id, "o2@example.com", "owner").await;
    // A second inventory, owned by o2 alone. The account being deleted is not a member of it yet,
    // so no read `delete_me` takes before the promotion can name it.
    let loft = create_inventory(&app, &o2, "Loft").await;

    let mut hold = pool.begin().await.unwrap();
    sqlx::query("select id from users where id = $1 for share")
        .bind(s.user_id)
        .execute(&mut *hold)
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
    // Not a sleep: the fixed one this replaced was shorter than the argon2 verify that runs before
    // the handler opens its transaction, so it expired while the deletion was still hashing and the
    // promotion below committed before any handler -- fixed or not -- had read anything. Waiting
    // for the lock is what puts the promotion after the freeze.
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    assert!(
        !deleting.is_finished(),
        "the deletion must queue behind the transaction holding the account's row"
    );

    // The promotion the old guard could not see: the account becomes the only owner of `Loft`.
    sqlx::query("insert into memberships (inventory_id, user_id, role) values ($1, $2, 'owner')")
        .bind(loft)
        .bind(s.user_id)
        .execute(&mut *hold)
        .await
        .unwrap();
    sqlx::query("delete from memberships where inventory_id = $1 and user_id = $2")
        .bind(loft)
        .bind(o2.user_id)
        .execute(&mut *hold)
        .await
        .unwrap();
    hold.commit().await.unwrap();

    let res = deleting.await.unwrap();
    assert_eq!(res.status, StatusCode::CONFLICT, "body: {}", res.text());
    assert_eq!(res.code(), "last_owner");
    assert_eq!(
        res.json()["error"]["details"]["inventory_ids"][0],
        loft.to_string(),
        "the 409 has to name the inventory that would have been left ownerless: {}",
        res.text()
    );
    assert_eq!(owner_count(&pool, loft).await, 1);
}

/// Security audit L7: a viewer sees every member's name and role but no address; an editor and an
/// owner see the addresses. MUST-RUN mutation: select `u.email` unconditionally in `list_members`
/// -> the viewer reads "owner@example.com".
#[sqlx::test]
async fn a_viewer_sees_names_and_roles_but_no_addresses(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let v = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let e = direct_member(&pool, inv, "e@example.com", "editor").await;
    let emails = |token: String| {
        let app = &app;
        async move {
            let list = app
                .get(&format!("/inventories/{inv}/members"), &token)
                .await
                .expect(StatusCode::OK)
                .json();
            list.as_array()
                .unwrap()
                .iter()
                .map(|m| {
                    assert!(m["display_name"].is_string() && m["role"].is_string());
                    m["email"].clone()
                })
                .collect::<Vec<_>>()
        }
    };
    let seen = emails(v.token.clone()).await;
    assert_eq!(seen.len(), 3);
    assert!(seen.iter().all(serde_json::Value::is_null), "{seen:?}");
    for token in [e.token.clone(), s.token.clone()] {
        let seen = emails(token).await;
        assert_eq!(
            seen,
            vec![
                json!("owner@example.com"),
                json!("v@example.com"),
                json!("e@example.com")
            ]
        );
    }
}
