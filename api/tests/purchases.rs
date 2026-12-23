//! Purchases on items (#377, receipt plan Task 9, Decided question 9): a write replaces the whole
//! purchase, `null` deletes it, absent leaves it, and a purchase never points at another
//! inventory's receipt.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn purchase() -> Value {
    json!({ "price_minor": 12900, "currency": "EUR", "purchased_on": "2026-09-30",
            "shop": "  Baumarkt Kessler ", "warranty_until": "2028-09-30",
            "warranty_source": "default" })
}

fn item_path(inv: Uuid, id: Uuid) -> String {
    format!("/inventories/{inv}/items/{id}")
}

async fn purchase_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from item_purchases")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// A text receipt stored in `inv`, by the API.
async fn stored_receipt(app: &App, s: &Session, inv: Uuid) -> Uuid {
    app.post(
        &format!("/inventories/{inv}/receipts"),
        &s.token,
        json!({ "source": { "kind": "text", "text": "Baumarkt Kessler\nBohrer 129,00 EUR" } }),
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

#[sqlx::test]
async fn create_with_a_purchase(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let receipt = stored_receipt(&app, &s, inv).await;
    let mut body = purchase();
    body["receipt_id"] = json!(receipt);
    let created = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Bohrer", "purchase": body }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let p = &created["purchase"];
    assert_eq!(p["price_minor"], json!(12900));
    assert_eq!(p["currency"], json!("EUR"));
    assert_eq!(p["purchased_on"], json!("2026-09-30"));
    assert_eq!(p["shop"], json!("Baumarkt Kessler"), "trimmed");
    assert_eq!(p["warranty_until"], json!("2028-09-30"));
    assert_eq!(p["warranty_source"], json!("default"));
    assert_eq!(p["receipt_id"], json!(receipt));
    assert_eq!(
        p["receipt_url"],
        json!(format!(
            "/api/v1/inventories/{inv}/receipts/{receipt}/document"
        ))
    );
    // The same on every read: the detail and the list.
    let id = created["id"].as_str().unwrap();
    let got = app
        .get(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["purchase"], created["purchase"]);
    let list = app
        .get(&format!("/inventories/{inv}/items"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list["items"][0]["purchase"], created["purchase"]);
}

/// An object replaces the whole purchase: a field left out of the second write is gone.
#[sqlx::test]
async fn patch_replaces_the_purchase(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase() }),
    )
    .await;
    let got = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "purchase": { "shop": "Kessler" } }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        got["purchase"],
        json!({ "price_minor": null, "currency": null, "purchased_on": null,
                "shop": "Kessler", "warranty_until": null, "warranty_source": null,
                "receipt_id": null, "receipt_url": null })
    );
    assert_eq!(purchase_rows(&pool).await, 1);
}

#[sqlx::test]
async fn null_clears_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase() }),
    )
    .await;
    let got = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "purchase": null }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["purchase"], Value::Null);
    assert_eq!(purchase_rows(&pool).await, 0);
}

#[sqlx::test]
async fn absent_leaves_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase() }),
    )
    .await;
    let got = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "name": "Akkubohrer" }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["name"], json!("Akkubohrer"));
    assert_eq!(got["purchase"]["price_minor"], json!(12900));
}

#[sqlx::test]
async fn a_price_needs_a_currency(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "Bohrer", "purchase": { "price_minor": 100 } }),
        )
        .await;
    expect_field_message(&res, "purchase.currency", "is required with a price");
    let res = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "Bohrer", "purchase": { "price_minor": 100, "currency": "eur" } }),
        )
        .await;
    expect_field(&res, "purchase.currency");
    let res = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "Bohrer", "purchase": { "price_minor": -1, "currency": "EUR" } }),
        )
        .await;
    expect_field(&res, "purchase.price_minor");
    assert_eq!(purchase_rows(&pool).await, 0);
    let items: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(items, 0, "a refused purchase writes no item either");
}

#[sqlx::test]
async fn a_future_date_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrer" })).await;
    let in_three_days =
        (time::OffsetDateTime::now_utc().date() + time::Duration::days(3)).to_string();
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "purchase": { "purchased_on": in_three_days } }),
        )
        .await;
    expect_field(&res, "purchase.purchased_on");
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "purchase": { "purchased_on": "1989-12-31" } }),
        )
        .await;
    expect_field(&res, "purchase.purchased_on");
    // Tomorrow is allowed: a person a timezone ahead.
    let tomorrow = (time::OffsetDateTime::now_utc().date() + time::Duration::days(1)).to_string();
    app.patch(
        &item_path(s.inventory_id, id),
        &s.token,
        json!({ "purchase": { "purchased_on": tomorrow } }),
    )
    .await
    .expect(StatusCode::OK);
}

#[sqlx::test]
async fn warranty_needs_its_source(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrer" })).await;
    let path = item_path(s.inventory_id, id);
    let res = app
        .patch(
            &path,
            &s.token,
            json!({ "purchase": { "warranty_until": "2028-01-01" } }),
        )
        .await;
    expect_field_message(
        &res,
        "purchase.warranty_source",
        "is required with warranty_until",
    );
    let res = app
        .patch(
            &path,
            &s.token,
            json!({ "purchase": { "warranty_source": "manual" } }),
        )
        .await;
    expect_field(&res, "purchase.warranty_until");
    let res = app
        .patch(
            &path,
            &s.token,
            json!({ "purchase": { "purchased_on": "2026-01-10", "warranty_until": "2026-01-09",
                                  "warranty_source": "manual" } }),
        )
        .await;
    expect_field(&res, "purchase.warranty_until");
    let res = app
        .patch(
            &path,
            &s.token,
            json!({ "purchase": { "warranty_until": "2101-01-01", "warranty_source": "manual" } }),
        )
        .await;
    expect_field(&res, "purchase.warranty_until");
    assert_eq!(purchase_rows(&pool).await, 0);
}

/// A receipt of inventory B on an item of A: 404 `not_found` naming the receipt, and no row.
/// Mutation (MA1, MUST-RUN): drop `and inventory_id = $2` from `purchase::receipt_exists` -> the
/// check passes, the composite foreign key refuses the insert, and the answer is a 500, not this
/// 404 -- the status assertion fails.
#[sqlx::test]
async fn another_inventorys_receipt_is_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "Garage").await;
    let foreign = stored_receipt(&app, &s, other).await;
    let id = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrer" })).await;
    let mut body = purchase();
    body["receipt_id"] = json!(foreign);
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "purchase": body }),
        )
        .await
        .expect(StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], json!("receipt"));
    assert_eq!(purchase_rows(&pool).await, 0);
    // Not even through create.
    app.post(
        &format!("/inventories/{}/items", s.inventory_id),
        &s.token,
        json!({ "name": "Zweiter", "purchase": body }),
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    assert_eq!(purchase_rows(&pool).await, 0);
}

#[sqlx::test]
async fn a_purge_removes_the_purchase(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrer", "purchase": purchase() }),
    )
    .await;
    app.delete(&item_path(inv, id), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(purchase_rows(&pool).await, 1, "the trash keeps it");
    app.delete(&format!("/inventories/{inv}/trash/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(purchase_rows(&pool).await, 0);
}

/// The view's first 17 columns are 0002's, unchanged, in their order: the previous release reads
/// them by name through the rolling deploy.
#[sqlx::test]
async fn items_view_old_columns_unchanged(pool: PgPool) {
    let cols: Vec<(String, String)> = sqlx::query_as(
        "select column_name::text, data_type::text from information_schema.columns
         where table_name = 'items_view' order by ordinal_position",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    let names: Vec<&str> = cols.iter().map(|(n, _)| n.as_str()).collect();
    assert_eq!(
        names,
        [
            "id",
            "inventory_id",
            "parent_id",
            "name",
            "description",
            "quantity",
            "properties",
            "deleted_at",
            "deletion_id",
            "created_at",
            "updated_at",
            "tags",
            "child_count",
            "image_mime",
            "image_size",
            "image_width",
            "image_height",
            "image_updated_at",
            "number",
            "has_purchase",
            "purchase_price_minor",
            "purchase_currency",
            "purchase_purchased_on",
            "purchase_shop",
            "purchase_warranty_until",
            "purchase_warranty_source",
            "purchase_receipt_id",
        ]
    );
    assert_eq!(cols[11].1, "ARRAY", "tags");
    assert_eq!(cols[12].1, "bigint", "child_count");
}

#[sqlx::test]
async fn default_warranty_months_owner_only_and_in_range(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let path = format!("/inventories/{inv}");
    let got = app
        .patch(
            &path,
            &owner.token,
            json!({ "name": "Home", "default_warranty_months": 36 }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["default_warranty_months"], json!(36));
    // Absent leaves it.
    let got = app
        .patch(&path, &owner.token, json!({ "name": "Home" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["default_warranty_months"], json!(36));
    app.patch(
        &path,
        &editor.token,
        json!({ "name": "Home", "default_warranty_months": 0 }),
    )
    .await
    .expect(StatusCode::FORBIDDEN);
    for bad in [-1, 121] {
        let res = app
            .patch(
                &path,
                &owner.token,
                json!({ "name": "Home", "default_warranty_months": bad }),
            )
            .await;
        expect_field(&res, "default_warranty_months");
    }
    let created = app
        .post(
            "/inventories",
            &owner.token,
            json!({ "name": "Garage", "default_warranty_months": 0 }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["default_warranty_months"], json!(0));
    let after = app
        .get(&path, &editor.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(after["default_warranty_months"], json!(36));
}

/// The previous release inserts inventories without the new column, through the rolling deploy.
#[sqlx::test]
async fn the_old_release_insert_still_works(pool: PgPool) {
    let id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Old')")
        .bind(id)
        .execute(&pool)
        .await
        .unwrap();
    let months: i16 =
        sqlx::query_scalar("select default_warranty_months from inventories where id = $1")
            .bind(id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(months, 24);
}

/// Sweep 2026-12-23 #7: `purchase: {}` -- or every field null, or a shop of only spaces -- stored
/// an all-null purchase row, and the item read back with a purchase of nulls. It is the same as
/// `null` now: on create nothing is stored, on PATCH the purchase it had is removed.
/// Mutation: drop the `Patch::Value(p) if p.is_empty()` arm of `purchase::write` -> a row is
/// stored and `purchase` reads back as an object.
#[sqlx::test]
async fn an_empty_purchase_is_no_purchase(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for empty in [
        json!({}),
        json!({ "price_minor": null, "currency": null, "shop": "   " }),
    ] {
        let created = app
            .post(
                &format!("/inventories/{inv}/items"),
                &s.token,
                json!({ "name": "Bohrer", "purchase": empty.clone() }),
            )
            .await
            .expect(StatusCode::CREATED)
            .json();
        assert_eq!(created["purchase"], Value::Null, "{empty}");
    }
    assert_eq!(purchase_rows(&pool).await, 0, "nothing stored on create");

    let id = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Säge", "purchase": purchase() }),
    )
    .await;
    assert_eq!(purchase_rows(&pool).await, 1);
    let got = app
        .patch(&item_path(inv, id), &s.token, json!({ "purchase": {} }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["purchase"], Value::Null);
    assert_eq!(purchase_rows(&pool).await, 0, "an empty PATCH removes it");
}
