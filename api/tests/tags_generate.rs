mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;

fn generated(tag: &str) -> bool {
    tag.strip_prefix("tt-").is_some_and(|b| {
        b.len() == 16
            && b.bytes()
                .all(|c| c.is_ascii_lowercase() || (b'2'..=b'7').contains(&c))
    })
}

#[sqlx::test]
async fn generate_allocates_once_and_returns_the_same_tag_again(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": [] })).await;
    let path = format!("/inventories/{inv}/items/{id}/tags/generate");

    let first = app
        .post(&path, &s.token, json!({}))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let tag = first["tag"].as_str().unwrap().to_owned();
    assert!(generated(&tag), "{tag}");
    assert!(
        first["url"].is_null(),
        "no TALDRO_PUBLIC_UI_URL means no link"
    );

    let again = app
        .post(&path, &s.token, json!({}))
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(
        again["tag"], tag,
        "a second call must not print a second label for the same thing"
    );

    let item = app
        .get(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["tags"], json!([tag]), "`ItemDetail` flattens the item");

    let found = app
        .get(&format!("/inventories/{inv}/lookup/{tag}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], id.to_string());
}

#[sqlx::test]
async fn generate_carries_the_label_link_when_the_public_ui_url_is_set(pool: PgPool) {
    let mut config = Config::for_tests();
    config.public_ui_url = Some("https://ui.example".to_owned());
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": [] })).await;
    let body = app
        .post(
            &format!("/inventories/{inv}/items/{id}/tags/generate"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(
        body["url"],
        format!("https://ui.example/t/{}", body["tag"].as_str().unwrap())
    );
}

#[sqlx::test]
async fn generate_respects_the_tag_limit_and_the_roles(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let tags: Vec<String> = (0..100).map(|i| format!("t{i}")).collect();
    let full = create_item(&app, &s, inv, json!({ "name": "Full", "tags": tags })).await;
    let res = app
        .post(
            &format!("/inventories/{inv}/items/{full}/tags/generate"),
            &s.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    expect_field_message(&res, "tags", "must have at most 100 tags");

    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": [] })).await;
    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let res = app
        .post(
            &format!("/inventories/{inv}/items/{id}/tags/generate"),
            &viewer.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "body: {}", res.text());

    // Someone with an account but no membership here: a miss must not leak that the item exists.
    let elsewhere = create_inventory(&app, &s, "Elsewhere").await;
    let outsider = direct_member(&pool, elsewhere, "outsider@example.com", "owner").await;
    let res = app
        .post(
            &format!("/inventories/{inv}/items/{id}/tags/generate"),
            &outsider.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "body: {}", res.text());
}
