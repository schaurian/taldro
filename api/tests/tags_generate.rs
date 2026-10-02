use crate::common;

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

/// Two generates for one item at once — a double tap, or two tabs printing the same sheet — mint ONE tag.
///
/// The test holds the inventory's advisory lock (`lock_inventory`'s `hashtext(inventory id)`), fires both
/// requests, and waits for one to queue on it: that is the proof the generate takes the lock, so the second
/// request re-reads the item's tags under it and answers the first one's tag.
///
/// Mutation: remove `lock_inventory` from `generate_tag` -> nothing ever queues, and
/// `wait_until_lock_blocked` panics with "nothing was waiting on a lock within ...".
#[sqlx::test]
async fn two_generates_at_once_mint_one_tag(pool: PgPool) {
    let app = std::sync::Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": [] })).await;

    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(inv.to_string())
        .execute(&mut *gate)
        .await
        .unwrap();
    let spawn = || {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.post(
                &format!("/inventories/{inv}/items/{id}/tags/generate"),
                &token,
                json!({}),
            )
            .await
        })
    };
    let (a, b) = (spawn(), spawn());
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    gate.commit().await.unwrap();

    let mut tags = Vec::new();
    for task in [a, b] {
        let body = task.await.unwrap().expect(StatusCode::CREATED).json();
        tags.push(body["tag"].as_str().unwrap().to_owned());
    }
    assert_eq!(
        tags[0], tags[1],
        "both callers must be answered the same label"
    );
    let held: Vec<String> =
        sqlx::query_scalar("select tag from item_tags where item_id = $1 and kind = 'tag'")
            .bind(id)
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(
        held,
        vec![tags[0].clone()],
        "one generated tag on the item, not two"
    );
}

/// A trashed item gets no label: the generate answers 404, as every other write on a trashed item does,
/// and nothing is written onto the row in the trash.
///
/// Mutation: remove `ensure_live_item` from `generate_tag` -> the POST answers 201 with a fresh tag.
#[sqlx::test]
async fn generate_on_a_trashed_item_is_a_404_and_writes_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": [] })).await;
    trash_item(&pool, id).await;

    let res = app
        .post(
            &format!("/inventories/{inv}/items/{id}/tags/generate"),
            &s.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "body: {}", res.text());
    let held: i64 =
        sqlx::query_scalar("select count(*) from item_tags where item_id = $1 and kind = 'tag'")
            .bind(id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(held, 0, "the trashed item must not have gained a tag");
}
