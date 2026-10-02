//! `quantity_delta` on `PATCH /inventories/{inv}/items/{id}` (#378, coordinator ruling 2): a
//! relative change applied in SQL, so two people adding at once both count.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn item_path(inv: Uuid, id: Uuid) -> String {
    format!("/inventories/{inv}/items/{id}")
}

async fn item_with(app: &App, s: &Session, quantity: i32) -> Uuid {
    create_item(
        app,
        s,
        s.inventory_id,
        json!({ "name": "Bohrmaschine", "quantity": quantity }),
    )
    .await
}

async fn stored(app: &App, s: &Session, id: Uuid) -> Value {
    app.get(&item_path(s.inventory_id, id), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()
}

#[sqlx::test]
async fn a_delta_adds_to_what_is_there(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 3).await;
    let got = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "quantity_delta": 2 }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["quantity"], json!(5));
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(5));
}

/// Mutation (MC2, MUST-RUN): `quantity = coalesce($5, $9, quantity)` -- the delta becomes an
/// absolute set -> both requests set 1 and the GET reads 1, not 5.
#[sqlx::test]
async fn two_concurrent_adds_both_count(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 3).await;
    let path = item_path(s.inventory_id, id);
    let (a, b) = tokio::join!(
        app.patch(&path, &s.token, json!({ "quantity_delta": 1 })),
        app.patch(&path, &s.token, json!({ "quantity_delta": 1 })),
    );
    a.expect(StatusCode::OK);
    b.expect(StatusCode::OK);
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(5));
}

#[sqlx::test]
async fn a_negative_delta_takes_away(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 5).await;
    app.patch(
        &item_path(s.inventory_id, id),
        &s.token,
        json!({ "quantity_delta": -2 }),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(3));
}

/// Mutation (MC3, MUST-RUN): drop the `and ($9::int is null or quantity + $9 between 0 and
/// 1000000)` line -> the update goes through, the database's own check (quantity >= 0) or the
/// handler answers something other than this 422, and the name is written.
#[sqlx::test]
async fn a_delta_below_zero_is_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 1).await;
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "quantity_delta": -2, "name": "Akkuschrauber" }),
        )
        .await;
    expect_field_message(
        &res,
        "quantity_delta",
        "would take the quantity outside 0 to 1000000",
    );
    let item = stored(&app, &s, id).await;
    assert_eq!(item["quantity"], json!(1));
    assert_eq!(item["name"], json!("Bohrmaschine"));
}

#[sqlx::test]
async fn a_delta_above_the_max_is_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 999_999).await;
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "quantity_delta": 2 }),
        )
        .await;
    expect_field_message(
        &res,
        "quantity_delta",
        "would take the quantity outside 0 to 1000000",
    );
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(999_999));
    // And a delta past its own range is refused before the statement.
    app.patch(
        &item_path(s.inventory_id, id),
        &s.token,
        json!({ "quantity_delta": 1_000_001 }),
    )
    .await
    .expect_invalid("quantity_delta");
}

/// Mutation (MC4, not run): drop the both-given check -> the absolute `quantity` wins in the
/// `coalesce` and this gets a 200.
#[sqlx::test]
async fn quantity_and_delta_together_are_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 3).await;
    let res = app
        .patch(
            &item_path(s.inventory_id, id),
            &s.token,
            json!({ "quantity": 7, "quantity_delta": 1 }),
        )
        .await;
    expect_field_message(&res, "quantity_delta", "must not be sent with quantity");
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(3));
}

#[sqlx::test]
async fn a_null_delta_is_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = item_with(&app, &s, 3).await;
    app.patch(
        &item_path(s.inventory_id, id),
        &s.token,
        json!({ "quantity_delta": null }),
    )
    .await
    .expect_invalid("quantity_delta");
    assert_eq!(stored(&app, &s, id).await["quantity"], json!(3));
}

#[sqlx::test]
async fn a_viewer_cannot_add(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let id = item_with(&app, &owner, 3).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    app.patch(
        &item_path(owner.inventory_id, id),
        &viewer.token,
        json!({ "quantity_delta": 1 }),
    )
    .await
    .expect(StatusCode::FORBIDDEN);
    assert_eq!(stored(&app, &owner, id).await["quantity"], json!(3));
}
