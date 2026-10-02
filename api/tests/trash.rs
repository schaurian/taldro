use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

async fn tree(app: &App, s: &Session) -> (Uuid, Uuid, Uuid, Uuid) {
    let inv = s.inventory_id;
    let box_id = create_item(app, s, inv, json!({ "name": "Box", "tags": ["box"] })).await;
    let inner = create_item(
        app,
        s,
        inv,
        json!({ "name": "Inner", "parent_id": box_id, "tags": ["inner"] }),
    )
    .await;
    let leaf = create_item(app, s, inv, json!({ "name": "Leaf", "parent_id": inner })).await;
    let loose = create_item(app, s, inv, json!({ "name": "Loose" })).await;
    (box_id, inner, leaf, loose)
}

async fn get_item(app: &App, s: &Session, id: Uuid) -> Resp {
    app.get(
        &format!("/inventories/{}/items/{id}", s.inventory_id),
        &s.token,
    )
    .await
}

/// Asserts the item is live and visible.
async fn assert_visible(app: &App, s: &Session, id: Uuid, why: &str) {
    assert_eq!(get_item(app, s, id).await.status, StatusCode::OK, "{why}");
}

/// Asserts the item is hidden, with the 404 naming its code and the resource it could not find.
async fn assert_hidden(app: &App, s: &Session, id: Uuid, why: &str) {
    let res = get_item(app, s, id).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{why}");
    assert_eq!(res.code(), "not_found", "{why}");
    assert_eq!(res.json()["error"]["details"]["resource"], "item", "{why}");
}

#[sqlx::test]
async fn delete_trashes_the_subtree_and_hides_it(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, inner, leaf, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    for id in [box_id, inner, leaf] {
        assert_hidden(&app, &s, id, "the whole subtree is trashed").await;
    }
    assert_visible(&app, &s, loose, "a sibling outside the subtree stays live").await;
    let list = app
        .get(&format!("/inventories/{inv}/items"), &s.token)
        .await
        .json();
    assert_eq!(list["items"].as_array().unwrap().len(), 1);
    let res = app
        .delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found", "deleting a trashed item again");
    assert_eq!(res.json()["error"]["details"]["resource"], "item");

    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let entries = trash.as_array().unwrap();
    assert_eq!(entries.len(), 1, "only the root of the deletion is listed");
    assert_eq!(entries[0]["item"]["id"], box_id.to_string());
    assert_eq!(entries[0]["contains"], 2);
    assert!(entries[0]["item"]["deleted_at"].is_string());
    assert_eq!(
        entries[0]["item"]["tags"],
        json!(["box"]),
        "trashed items keep their tags"
    );
}

#[sqlx::test]
async fn restore_root_brings_back_exactly_that_deletion(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, inner, leaf, _) = tree(&app, &s).await;
    // earlier, separate deletion of the leaf
    app.delete(&format!("/inventories/{inv}/items/{leaf}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .json();
    assert_eq!(trash.as_array().unwrap().len(), 2);

    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{box_id}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(restored["deleted_at"].is_null());
    assert_visible(&app, &s, box_id, "the restored root is live").await;
    assert_visible(&app, &s, inner, "its descendant came back with it").await;
    assert_hidden(&app, &s, leaf, "earlier deletion stays trashed").await;
    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .json();
    assert_eq!(trash.as_array().unwrap().len(), 1);
    assert_eq!(trash[0]["item"]["id"], leaf.to_string());

    let res = app
        .post(
            &format!("/inventories/{inv}/items/{box_id}/restore"),
            &s.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "not_trashed");
}

#[sqlx::test]
async fn restore_nested_item_whose_parent_is_still_trashed_reparents_it(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let room = create_item(&app, &s, inv, json!({ "name": "Room" })).await;
    let (box_id, inner, leaf, _) = {
        let box_id = create_item(&app, &s, inv, json!({ "name": "Box", "parent_id": room })).await;
        let inner = create_item(
            &app,
            &s,
            inv,
            json!({ "name": "Inner", "parent_id": box_id }),
        )
        .await;
        let leaf = create_item(&app, &s, inv, json!({ "name": "Leaf", "parent_id": inner })).await;
        (box_id, inner, leaf, ())
    };
    app.delete(&format!("/inventories/{inv}/items/{inner}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    // Inner was trashed on its own; its parent Box is trashed by a later operation.
    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{inner}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        restored["parent_id"],
        room.to_string(),
        "re-parented to the nearest live ancestor"
    );
    assert_visible(&app, &s, leaf, "Leaf shared Inner's deletion").await;
    assert_hidden(&app, &s, box_id, "the later deletion is untouched").await;

    // Now trash Room too and restore Box: no live ancestor at all → root.
    app.delete(&format!("/inventories/{inv}/items/{room}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{box_id}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(restored["parent_id"].is_null());
}

#[sqlx::test]
async fn moving_under_a_trashed_parent_is_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{loose}"),
            &s.token,
            json!({ "parent_id": box_id }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.code(), "validation_failed");
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "New", "parent_id": box_id }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.code(), "validation_failed");
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");
}

#[sqlx::test]
async fn purge_one_and_purge_all(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{loose}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let live = create_item(&app, &s, inv, json!({ "name": "Live" })).await;
    let res = app
        .delete(&format!("/inventories/{inv}/trash/{live}"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "not_trashed");
    let res = app
        .delete(
            &format!("/inventories/{inv}/trash/{}", Uuid::now_v7()),
            &s.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found", "purging an id that does not exist");
    assert_eq!(res.json()["error"]["details"]["resource"], "item");

    app.delete(&format!("/inventories/{inv}/trash/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let n: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1")
        .bind(inv)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(n, 2, "box subtree hard-deleted, loose and live remain");
    // Tags only: the subtree's numbers outlive it as retired numbers, and the live items keep
    // theirs. `tests/numbers.rs` is about those rows.
    let tags: i64 = sqlx::query_scalar(
        "select count(*) from item_tags where inventory_id = $1 and kind = 'tag'",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(tags, 0);

    app.delete(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let n: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1")
        .bind(inv)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(n, 1);

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    app.get(&format!("/inventories/{inv}/trash"), &viewer.token)
        .await
        .expect(StatusCode::OK);
    let res = app
        .delete(&format!("/inventories/{inv}/trash"), &viewer.token)
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden", "a viewer may not purge the trash");
    let res = app
        .delete(&format!("/inventories/{inv}/items/{live}"), &viewer.token)
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden", "a viewer may not trash an item");
}

/// Restoring and purging one entry are editor work (spec section 6): a viewer may read the trash
/// but not change it, and each refusal leaves the entry where it was. An editor may do both.
#[sqlx::test]
async fn a_viewer_can_neither_restore_nor_purge(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    for id in [box_id, loose] {
        app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
            .await
            .expect(StatusCode::NO_CONTENT);
    }
    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let trashed = |trash: serde_json::Value| -> Vec<String> {
        let mut ids: Vec<String> = trash
            .as_array()
            .unwrap()
            .iter()
            .map(|e| e["item"]["id"].as_str().unwrap().to_owned())
            .collect();
        ids.sort();
        ids
    };
    let both = {
        let mut ids = vec![box_id.to_string(), loose.to_string()];
        ids.sort();
        ids
    };

    let res = app
        .post(
            &format!("/inventories/{inv}/items/{box_id}/restore"),
            &viewer.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "restore: {}", res.text());
    assert_eq!(res.code(), "forbidden", "a viewer may not restore");
    let res = app
        .delete(&format!("/inventories/{inv}/trash/{loose}"), &viewer.token)
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "purge: {}", res.text());
    assert_eq!(res.code(), "forbidden", "a viewer may not purge");
    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &viewer.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        trashed(trash),
        both,
        "both refusals left the trash as it was"
    );

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    app.post(
        &format!("/inventories/{inv}/items/{box_id}/restore"),
        &editor.token,
        json!({}),
    )
    .await
    .expect(StatusCode::OK);
    app.delete(&format!("/inventories/{inv}/trash/{loose}"), &editor.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(trashed(trash), Vec::<String>::new());
}

#[sqlx::test]
async fn purge_older_than_removes_only_old_trash(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{loose}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    // Age the trash the way the API writes it: one delete stamps the same `deleted_at` on every
    // row of the subtree, so the whole deletion expires at once, never a root on its own.
    let backdated = sqlx::query(
        "update items set deleted_at = now() - interval '31 days'
         where deletion_id = (select deletion_id from items where id = $1)",
    )
    .bind(box_id)
    .execute(&pool)
    .await
    .unwrap()
    .rows_affected();
    assert_eq!(backdated, 3, "Box, Inner and Leaf share one deletion");

    let removed = taldro::items::trash::purge_older_than(&pool, 30)
        .await
        .unwrap();
    assert_eq!(
        removed, 3,
        "every row of the expired deletion is matched by the statement itself"
    );
    let survivors: Vec<Uuid> = sqlx::query_scalar("select id from items where inventory_id = $1")
        .bind(inv)
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(
        survivors,
        vec![loose],
        "the younger deletion is still inside its retention window"
    );
    assert_eq!(
        taldro::items::trash::purge_older_than(&pool, 30)
            .await
            .unwrap(),
        0
    );
}

/// Task 8 finding 10: restoring an item this inventory has never held is a 404 naming `item`,
/// not a 409. The item row is what is missing, so `details.resource` has to say so.
#[sqlx::test]
async fn restoring_an_unknown_item_is_a_404_naming_the_item(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let unknown = Uuid::now_v7();
    let res = app
        .post(
            &format!("/inventories/{inv}/items/{unknown}/restore"),
            &s.token,
            json!({}),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], "item");
}

/// `Config` accepts every retention up to `MAX_TRASH_RETENTION_DAYS`, so the sweep has to survive
/// the largest one. Postgres answers `now() - make_interval(days => $1)` with `timestamp out of
/// range` long before `i32::MAX` days, which would make the hourly purge an hourly error.
#[sqlx::test]
async fn the_largest_accepted_retention_is_one_postgres_can_subtract(pool: PgPool) {
    let removed =
        taldro::items::trash::purge_older_than(&pool, taldro::config::MAX_TRASH_RETENTION_DAYS)
            .await
            .expect("the largest configurable retention must reach Postgres intact");
    assert_eq!(removed, 0, "nothing in a fresh database is a century old");
}
