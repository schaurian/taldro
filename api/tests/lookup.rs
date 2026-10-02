use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn per_inventory_lookup_finds_live_and_trashed_items(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Drill", "tags": ["04a1b2c3", "qr:https://x/y?z=1"] }),
    )
    .await;

    let found = app
        .get(&format!("/inventories/{inv}/lookup/04a1b2c3"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], id.to_string());
    assert!(found["deleted_at"].is_null());

    let encoded = "qr%3Ahttps%3A%2F%2Fx%2Fy%3Fz%3D1";
    let found = app
        .get(&format!("/inventories/{inv}/lookup/{encoded}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], id.to_string());

    let res = app
        .get(&format!("/inventories/{inv}/lookup/unknown"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(
        res.json()["error"]["details"]["resource"],
        "tag",
        "an unknown tag is a missing tag, not a missing item"
    );

    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let found = app
        .get(&format!("/inventories/{inv}/lookup/04a1b2c3"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        found["deleted_at"].is_string(),
        "trashed items are returned so the app can offer restore"
    );

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    app.get(
        &format!("/inventories/{inv}/lookup/04a1b2c3"),
        &viewer.token,
    )
    .await
    .expect(StatusCode::OK);
}

#[sqlx::test]
async fn cross_inventory_lookup_searches_all_memberships(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let home = s.inventory_id;
    let garage = create_inventory(&app, &s, "Garage").await;
    let foreign = {
        let other_owner_inv = create_inventory(&app, &s, "Foreign").await;
        let stranger = direct_member(&pool, other_owner_inv, "x@example.com", "owner").await;
        app.delete(
            &format!("/inventories/{other_owner_inv}/members/{}", s.user_id),
            &stranger.token,
        )
        .await
        .expect(StatusCode::NO_CONTENT);
        (other_owner_inv, stranger)
    };
    let a = create_item(&app, &s, home, json!({ "name": "A", "tags": ["shared"] })).await;
    let b = create_item(&app, &s, garage, json!({ "name": "B", "tags": ["shared"] })).await;
    create_item(
        &app,
        &foreign.1,
        foreign.0,
        json!({ "name": "C", "tags": ["shared"] }),
    )
    .await;

    let res = app
        .get("/lookup/shared", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let matches = res["matches"].as_array().unwrap();
    assert_eq!(matches.len(), 2, "the foreign inventory must not appear");
    let ids: Vec<&str> = matches
        .iter()
        .map(|m| m["item"]["id"].as_str().unwrap())
        .collect();
    assert!(ids.contains(&a.to_string().as_str()));
    assert!(ids.contains(&b.to_string().as_str()));
    let inv_names: Vec<&str> = matches
        .iter()
        .map(|m| m["inventory"]["name"].as_str().unwrap())
        .collect();
    assert!(inv_names.contains(&"Home") && inv_names.contains(&"Garage"));

    let res = app
        .get("/lookup/nothing", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(res["matches"].as_array().unwrap().len(), 0);
    let anon = app.req("GET", "/api/v1/lookup/shared", None, None).await;
    assert_eq!(anon.status, StatusCode::UNAUTHORIZED);
    assert_eq!(anon.code(), "unauthorized");
}
