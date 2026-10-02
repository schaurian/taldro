use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use time::OffsetDateTime;
use time::format_description::well_known::Rfc3339;

#[sqlx::test]
async fn patch_is_partial_and_replaces_sets_wholesale(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({
        "name": "Drill", "description": "old", "quantity": 1, "tags": ["a", "b"], "properties": { "k1": "v1", "k2": "v2" }
    })).await;
    let path = format!("/inventories/{inv}/items/{id}");

    let item = app
        .patch(&path, &s.token, json!({ "quantity": 3 }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["name"], "Drill");
    assert_eq!(item["description"], "old");
    assert_eq!(item["quantity"], 3);
    assert_eq!(item["tags"], json!(["a", "b"]));

    let item = app
        .patch(
            &path,
            &s.token,
            json!({ "tags": ["c"], "properties": { "k3": "v3" } }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["tags"], json!(["c"]));
    assert_eq!(item["properties"], json!({ "k3": "v3" }));
    let before = OffsetDateTime::parse(item["updated_at"].as_str().unwrap(), &Rfc3339).unwrap();

    let item = app
        .patch(&path, &s.token, json!({ "tags": [], "properties": {} }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["tags"], json!([]));
    assert_eq!(item["properties"], json!({}));
    let updated = OffsetDateTime::parse(item["updated_at"].as_str().unwrap(), &Rfc3339).unwrap();
    assert!(updated > before, "{updated} !> {before}");
}

#[sqlx::test]
async fn null_is_rejected_for_required_fields(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "X" })).await;
    let path = format!("/inventories/{inv}/items/{id}");
    for field in ["name", "description", "quantity", "tags", "properties"] {
        let res = app.patch(&path, &s.token, json!({ field: null })).await;
        assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY, "{field}");
        assert_eq!(res.json()["error"]["details"][0]["field"], field);
    }
    let res = app.patch(&path, &s.token, json!({ "name": "" })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "name");
    app.patch(&path, &s.token, json!({}))
        .await
        .expect(StatusCode::OK);
}

#[sqlx::test]
async fn moves_reparent_and_null_moves_to_root(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let a = create_item(&app, &s, inv, json!({ "name": "A" })).await;
    let b = create_item(&app, &s, inv, json!({ "name": "B" })).await;
    let c = create_item(&app, &s, inv, json!({ "name": "C", "parent_id": a })).await;

    let item = app
        .patch(
            &format!("/inventories/{inv}/items/{c}"),
            &s.token,
            json!({ "parent_id": b }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["parent_id"], b.to_string());
    let detail = app
        .get(&format!("/inventories/{inv}/items/{c}"), &s.token)
        .await
        .json();
    assert_eq!(detail["path"][0]["id"], b.to_string());

    let item = app
        .patch(
            &format!("/inventories/{inv}/items/{c}"),
            &s.token,
            json!({ "parent_id": null }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(item["parent_id"].is_null());

    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{c}"),
            &s.token,
            json!({ "parent_id": uuid::Uuid::now_v7() }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");
}

/// Spec section 9: a field that is absent is left alone, and `parent_id` is the one field where
/// absent and `null` differ -- `null` moves the item to the root. So a PATCH that does not mention
/// `parent_id` must leave a nested item where it is, whatever else it changes.
#[sqlx::test]
async fn a_patch_without_parent_id_leaves_the_item_where_it_is(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let shelf = create_item(&app, &s, inv, json!({ "name": "Shelf" })).await;
    let bin = create_item(&app, &s, inv, json!({ "name": "Bin", "parent_id": shelf })).await;
    let path = format!("/inventories/{inv}/items/{bin}");

    for body in [
        json!({ "name": "Blue bin" }),
        json!({ "quantity": 4, "tags": ["bin"], "properties": { "colour": "blue" } }),
        json!({}),
    ] {
        let item = app
            .patch(&path, &s.token, body.clone())
            .await
            .expect(StatusCode::OK)
            .json();
        assert_eq!(
            item["parent_id"],
            shelf.to_string(),
            "{body} moved the item"
        );
    }
    let detail = app.get(&path, &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(detail["path"], json!([{ "id": shelf, "name": "Shelf" }]));
    let shelf_dto = app
        .get(&format!("/inventories/{inv}/items/{shelf}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(shelf_dto["child_count"], 1);
}

#[sqlx::test]
async fn cycles_are_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let a = create_item(&app, &s, inv, json!({ "name": "A" })).await;
    let b = create_item(&app, &s, inv, json!({ "name": "B", "parent_id": a })).await;
    let c = create_item(&app, &s, inv, json!({ "name": "C", "parent_id": b })).await;

    for target in [a, c] {
        let res = app
            .patch(
                &format!("/inventories/{inv}/items/{a}"),
                &s.token,
                json!({ "parent_id": target }),
            )
            .await;
        assert_eq!(res.status, StatusCode::CONFLICT, "moving A under {target}");
        assert_eq!(res.code(), "cycle");
    }
    // moving B under C (its own child) is also a cycle
    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{b}"),
            &s.token,
            json!({ "parent_id": c }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "cycle");
    // moving C under A (its grandparent) is fine
    app.patch(
        &format!("/inventories/{inv}/items/{c}"),
        &s.token,
        json!({ "parent_id": a }),
    )
    .await
    .expect(StatusCode::OK);
}

#[sqlx::test]
async fn tag_replacement_reports_the_holder(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "H", "tags": ["taken"] })).await;
    let other = create_item(&app, &s, inv, json!({ "name": "O" })).await;
    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{other}"),
            &s.token,
            json!({ "tags": ["free", "taken"] }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(
        res.json()["error"]["details"]["item_id"],
        holder.to_string()
    );
    assert_eq!(res.json()["error"]["details"]["tag"], "taken");
    // nothing was written
    let item = app
        .get(&format!("/inventories/{inv}/items/{other}"), &s.token)
        .await
        .json();
    assert_eq!(item["tags"], json!([]));
    // re-sending an item's own tags is not a conflict
    app.patch(
        &format!("/inventories/{inv}/items/{holder}"),
        &s.token,
        json!({ "tags": ["taken", "new"] }),
    )
    .await
    .expect(StatusCode::OK);

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    assert_eq!(
        app.patch(
            &format!("/inventories/{inv}/items/{other}"),
            &viewer.token,
            json!({ "name": "x" })
        )
        .await
        .status,
        StatusCode::FORBIDDEN
    );
    assert_eq!(
        app.patch(
            &format!("/inventories/{inv}/items/{}", uuid::Uuid::now_v7()),
            &s.token,
            json!({ "name": "x" })
        )
        .await
        .status,
        StatusCode::NOT_FOUND
    );
}
