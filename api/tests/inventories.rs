use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use time::OffsetDateTime;
use time::format_description::well_known::Rfc3339;
use uuid::Uuid;

#[sqlx::test]
async fn list_shows_my_inventories_with_role_and_count(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let list = app
        .get("/inventories", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let list = list.as_array().unwrap();
    assert_eq!(list.len(), 1);
    assert_eq!(list[0]["name"], "Home");
    assert_eq!(list[0]["role"], "owner");
    assert_eq!(list[0]["item_count"], 0);

    let other = create_inventory(&app, &s, "Garage").await;
    let viewer = direct_member(&pool, other, "v@example.com", "viewer").await;
    let list = app
        .get("/inventories", &viewer.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list.as_array().unwrap().len(), 1);
    assert_eq!(list[0]["name"], "Garage");
    assert_eq!(list[0]["role"], "viewer");
}

#[sqlx::test]
async fn create_makes_the_caller_owner(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post("/inventories", &s.token, json!({ "name": "  Garage " }))
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["name"], "Garage");
    assert_eq!(res.json()["role"], "owner");
    for name in ["", "  ", &"x".repeat(101)] {
        let res = app
            .post("/inventories", &s.token, json!({ "name": name }))
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "{}",
            res.text()
        );
        assert_eq!(res.json()["error"]["details"][0]["field"], "name");
    }

    // The same limits apply to a rename.
    let inv = create_inventory(&app, &s, "Shed").await;
    let res = app
        .patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": "x".repeat(101) }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.code(), "validation_failed");
    assert_eq!(res.json()["error"]["details"][0]["field"], "name");
}

#[sqlx::test]
async fn non_members_get_404_and_low_roles_get_403(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let stranger = {
        let other = create_inventory(&app, &s, "Other").await;
        direct_member(&pool, other, "stranger@example.com", "owner").await
    };
    let res = app
        .get(&format!("/inventories/{inv}"), &stranger.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "inventory");

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    app.get(&format!("/inventories/{inv}"), &editor.token)
        .await
        .expect(StatusCode::OK);
    let res = app
        .patch(
            &format!("/inventories/{inv}"),
            &editor.token,
            json!({ "name": "X" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    let res = app
        .delete(&format!("/inventories/{inv}"), &editor.token)
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);

    let res = app.get("/inventories/not-a-uuid", &s.token).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

#[sqlx::test]
async fn owner_can_rename_and_delete(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Garage").await;
    let res = app
        .patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": "Shed" }),
        )
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["name"], "Shed");
    let updated =
        OffsetDateTime::parse(res.json()["updated_at"].as_str().unwrap(), &Rfc3339).unwrap();
    let created =
        OffsetDateTime::parse(res.json()["created_at"].as_str().unwrap(), &Rfc3339).unwrap();
    assert!(updated >= created, "{updated} < {created}");
    // The rename must be committed, not just echoed back out of the writing transaction.
    let stored: String = sqlx::query_scalar("select name from inventories where id = $1")
        .bind(inv)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(stored, "Shed");

    app.delete(&format!("/inventories/{inv}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get(&format!("/inventories/{inv}"), &s.token)
            .await
            .status,
        StatusCode::NOT_FOUND
    );
    let n: i64 = sqlx::query_scalar("select count(*) from memberships where inventory_id = $1")
        .bind(inv)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(n, 0);
}

/// `item_count` means "live items" and both routes must answer with the same definition of live.
/// The guard exists because the projection used to be written out twice, once per handler.
#[sqlx::test]
async fn item_count_agrees_between_the_list_and_the_detail_route(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Garage").await;
    for (name, trashed) in [("hammer", false), ("nails", false), ("gone", true)] {
        sqlx::query(
            "insert into items (id, inventory_id, name, deleted_at, deletion_id)
             values ($1, $2, $3, case when $4 then now() end, case when $4 then $1 end)",
        )
        .bind(Uuid::now_v7())
        .bind(inv)
        .bind(name)
        .bind(trashed)
        .execute(&pool)
        .await
        .unwrap();
    }

    let list = app
        .get("/inventories", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let listed = list
        .as_array()
        .unwrap()
        .iter()
        .find(|i| i["id"] == inv.to_string())
        .expect("the new inventory is listed")
        .clone();
    let detail = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(listed["item_count"], 2);
    assert_eq!(detail["item_count"], listed["item_count"]);
}
