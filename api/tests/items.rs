mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::error::AppError;
use uuid::Uuid;

#[sqlx::test]
async fn create_returns_the_full_item(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({
                "name": " Drill ", "description": "cordless", "quantity": 2,
                "tags": ["04a1b2", " qr:abc "], "properties": { " brand ": "Makita", "volt": "18" }
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    let item = res.json();
    assert_eq!(item["name"], "Drill");
    assert_eq!(item["description"], "cordless");
    assert_eq!(item["quantity"], 2);
    assert_eq!(item["inventory_id"], inv.to_string());
    assert!(item["parent_id"].is_null());
    assert_eq!(item["tags"], json!(["04a1b2", "qr:abc"]));
    assert_eq!(
        item["properties"],
        json!({ "brand": "Makita", "volt": "18" })
    );
    assert!(item["image"].is_null());
    assert_eq!(item["child_count"], 0);
    assert!(item["deleted_at"].is_null());
    assert!(item["created_at"].as_str().unwrap().ends_with('Z'));
    let id = res.id();
    let got = app
        .get(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["name"], "Drill");
    assert_eq!(got["path"], json!([]));
}

#[sqlx::test]
async fn defaults_and_validation(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Minimal" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(item["description"], "");
    assert_eq!(item["quantity"], 1);
    assert_eq!(item["tags"], json!([]));
    assert_eq!(item["properties"], json!({}));

    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({
                "name": "", "quantity": -1, "tags": ["", "a\tb"], "properties": { "": "x" }
            }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let fields: Vec<String> = res.json()["error"]["details"]
        .as_array()
        .unwrap()
        .iter()
        .map(|d| d["field"].as_str().unwrap().to_owned())
        .collect();
    assert!(fields.contains(&"name".to_owned()));
    assert!(fields.contains(&"quantity".to_owned()));
    assert!(fields.iter().any(|f| f.starts_with("tags")));
    assert!(fields.iter().any(|f| f.starts_with("properties")));

    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "X", "properties": { "k": 1 } }),
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

/// Spec section 9: "Sending `null` for `name`, `description`, `quantity`, `tags` or
/// `properties` is a 422." An absent field keeps its default; only `parent_id` may be null.
#[sqlx::test]
async fn explicit_nulls_are_rejected(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    for field in ["name", "description", "quantity", "tags", "properties"] {
        let mut body = json!({ "name": "Nulled" });
        body[field] = Value::Null;
        let res = app
            .post(&format!("/inventories/{inv}/items"), &s.token, body)
            .await;
        assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY, "{field}");
        assert_eq!(res.json()["error"]["details"][0]["field"], field, "{field}");
    }

    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Every", "description": null, "quantity": null, "tags": null, "properties": null }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let fields: Vec<String> = res.json()["error"]["details"]
        .as_array()
        .unwrap()
        .iter()
        .map(|d| d["field"].as_str().unwrap().to_owned())
        .collect();
    assert_eq!(fields, ["description", "quantity", "tags", "properties"]);

    // A missing `name` is a malformed body, not a validation failure.
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "description": "no name" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);

    // `parent_id: null` is the root, not a failure.
    let item = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Root", "parent_id": null }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert!(item["parent_id"].is_null());
}

/// Spec section 10's item limits at both edges: the maximum is accepted and stored whole, and one
/// more is a 422 naming the field, on create and update alike. The numbers are the spec's,
/// written out here rather than read from `items::queries`, which is what this checks.
#[sqlx::test]
async fn item_limits_accept_the_maximum_and_refuse_one_more(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let target = create_item(&app, &s, inv, json!({ "name": "Target" })).await;
    let properties = |n: usize| -> Value {
        (0..n)
            .map(|i| (format!("k{i}"), json!("v")))
            .collect::<serde_json::Map<_, _>>()
            .into()
    };
    let (key_at_max, key_over) = ("k".repeat(64), "k".repeat(65));

    // (field sent, value at the maximum, value one past it, field the 422 names)
    for (sent, at_max, over, named) in [
        (
            "name",
            json!("n".repeat(200)),
            json!("n".repeat(201)),
            "name".to_owned(),
        ),
        (
            "description",
            json!("d".repeat(10_000)),
            json!("d".repeat(10_001)),
            "description".to_owned(),
        ),
        (
            "quantity",
            json!(1_000_000),
            json!(1_000_001),
            "quantity".to_owned(),
        ),
        (
            "properties",
            properties(100),
            properties(101),
            "properties".to_owned(),
        ),
        (
            "properties",
            json!({ key_at_max: "v" }),
            json!({ &key_over: "v" }),
            format!("properties.{key_over}"),
        ),
        (
            "properties",
            json!({ "k": "v".repeat(4096) }),
            json!({ "k": "v".repeat(4097) }),
            "properties.k".to_owned(),
        ),
    ] {
        let mut body = json!({ "name": "Bounded" });
        body[sent] = at_max.clone();
        let created = app
            .post(&format!("/inventories/{inv}/items"), &s.token, body)
            .await
            .expect(StatusCode::CREATED)
            .json();
        assert_eq!(created[sent], at_max, "{named}: created");
        let updated = app
            .patch(
                &format!("/inventories/{inv}/items/{target}"),
                &s.token,
                json!({ sent: at_max }),
            )
            .await
            .expect(StatusCode::OK)
            .json();
        assert_eq!(updated[sent], at_max, "{named}: updated");

        let mut body = json!({ "name": "Bounded" });
        body[sent] = over.clone();
        app.post(&format!("/inventories/{inv}/items"), &s.token, body)
            .await
            .expect_invalid(&named);
        app.patch(
            &format!("/inventories/{inv}/items/{target}"),
            &s.token,
            json!({ sent: over }),
        )
        .await
        .expect_invalid(&named);
    }
}

#[sqlx::test]
async fn nesting_builds_path_and_child_count(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let room = create_item(&app, &s, inv, json!({ "name": "Garage" })).await;
    let shelf = create_item(&app, &s, inv, json!({ "name": "Shelf", "parent_id": room })).await;
    let bin = create_item(&app, &s, inv, json!({ "name": "Bin", "parent_id": shelf })).await;
    let got = app
        .get(&format!("/inventories/{inv}/items/{bin}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        got["path"],
        json!([{ "id": room, "name": "Garage" }, { "id": shelf, "name": "Shelf" }])
    );
    let room_dto = app
        .get(&format!("/inventories/{inv}/items/{room}"), &s.token)
        .await
        .json();
    assert_eq!(room_dto["child_count"], 1);

    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Orphan", "parent_id": Uuid::now_v7() }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");

    let other = create_inventory(&app, &s, "Other").await;
    let res = app
        .post(
            &format!("/inventories/{other}/items"),
            &s.token,
            json!({ "name": "Cross", "parent_id": room }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");
}

#[sqlx::test]
async fn tags_are_unique_per_inventory(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let first = create_item(&app, &s, inv, json!({ "name": "A", "tags": ["nfc1"] })).await;
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "B", "tags": ["nfc1"] }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "tag_taken");
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "tag": "nfc1", "item_id": first })
    );
    let other = create_inventory(&app, &s, "Other").await;
    create_item(&app, &s, other, json!({ "name": "B", "tags": ["nfc1"] })).await;
}

/// Spec section 9: uniqueness is per inventory across live *and* trashed items. A trashed item
/// keeps its tags, so that restoring it can never conflict, which leaves them taken: assigning one
/// elsewhere is the same 409 naming the trashed holder, on create and on update alike -- not the
/// unique index's violation surfacing as a 500.
#[sqlx::test]
async fn a_tag_held_by_a_trashed_item_is_still_taken(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "Holder", "tags": ["nfc1"] })).await;
    let other = create_item(&app, &s, inv, json!({ "name": "Other" })).await;
    app.delete(&format!("/inventories/{inv}/items/{holder}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let created = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Taker", "tags": ["nfc1"] }),
        )
        .await;
    let updated = app
        .patch(
            &format!("/inventories/{inv}/items/{other}"),
            &s.token,
            json!({ "tags": ["nfc1"] }),
        )
        .await;
    for (route, res) in [("create", created), ("update", updated)] {
        assert_eq!(res.status, StatusCode::CONFLICT, "{route}: {}", res.text());
        assert_eq!(res.code(), "tag_taken", "{route}");
        assert_eq!(
            res.json()["error"]["details"],
            json!({ "tag": "nfc1", "item_id": holder }),
            "{route}"
        );
    }

    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{holder}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        restored["tags"],
        json!(["nfc1"]),
        "the holder comes back with its tag"
    );
}

/// The tag list is capped, so one request can neither pin a worker in validation nor write an
/// unbounded number of rows while it holds the inventory lock.
#[sqlx::test]
async fn too_many_tags_are_rejected(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    // One over the cap of 100.
    let many: Vec<String> = (0..101).map(|i| format!("t{i}")).collect();
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Many", "tags": many }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let details = res.json()["error"]["details"].clone();
    assert_eq!(details.as_array().unwrap().len(), 1, "{details}");
    assert_eq!(details[0]["field"], "tags");

    let at_the_cap: Vec<String> = (0..100).map(|i| format!("t{i}")).collect();
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "At the cap", "tags": at_the_cap }),
    )
    .await;
}

/// Spec section 9's fallback: the pre-insert check names the holder, and a conflict that still
/// slips through — a writer without `lock_inventory` committing between the check and the
/// insert — is the same 409, never a 500. The two transactions below reproduce exactly that:
/// neither sees the other's uncommitted tag row when it runs its own check.
#[sqlx::test]
async fn a_tag_conflict_that_slips_past_the_check_is_still_a_conflict(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "Holder" })).await;
    let racer = create_item(&app, &s, inv, json!({ "name": "Racer" })).await;

    let mut first = pool.begin().await.unwrap();
    taldro::items::tags::replace_tags(&mut first, inv, holder, &["nfc9".to_owned()])
        .await
        .unwrap();

    let watch = pool.clone();
    let second = tokio::spawn(async move {
        let mut tx = pool.begin().await.unwrap();
        taldro::items::tags::replace_tags(&mut tx, inv, racer, &["nfc9".to_owned()]).await
    });
    // Commit only once the racer is blocked on the unique index: by then it has passed its own
    // check, so the conflict can be caught by the insert alone. Each `sqlx::test` runs in its
    // own database, so no other test's backend can show up here.
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10);
    loop {
        let blocked: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
             where datname = current_database() and wait_event_type = 'Lock'",
        )
        .fetch_one(&watch)
        .await
        .unwrap();
        if blocked > 0 {
            break;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "the racer never blocked on the unique index"
        );
        tokio::time::sleep(std::time::Duration::from_millis(10)).await;
    }
    first.commit().await.unwrap();

    let err = second.await.unwrap().unwrap_err();
    assert_eq!(err.status(), StatusCode::CONFLICT);
    assert_eq!(err.code(), "tag_taken");
    let AppError::TagTaken { tag, item_id } = err else {
        panic!("expected TagTaken")
    };
    assert_eq!(tag, "nfc9");
    assert_eq!(item_id, holder);
}

#[sqlx::test]
async fn roles_on_items(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &viewer.token,
            json!({ "name": "X" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    let id = create_item(&app, &s, inv, json!({ "name": "X" })).await;
    app.get(&format!("/inventories/{inv}/items/{id}"), &viewer.token)
        .await
        .expect(StatusCode::OK);
    let other = create_inventory(&app, &s, "Other").await;
    assert_eq!(
        app.get(&format!("/inventories/{other}/items/{id}"), &s.token)
            .await
            .status,
        StatusCode::NOT_FOUND
    );
}

#[sqlx::test]
async fn listing_filters_searches_and_paginates(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let box_id = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
    let mut ids = Vec::new();
    for i in 0..5 {
        ids.push(create_item(&app, &s, inv, json!({ "name": format!("Cable {i}"), "parent_id": box_id, "description": if i == 2 { "50% off_sale" } else { "" } })).await);
    }
    let loose = create_item(&app, &s, inv, json!({ "name": "Loose" })).await;

    let all = app
        .get(&format!("/inventories/{inv}/items"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(all["items"].as_array().unwrap().len(), 7);
    assert!(all["next_cursor"].is_null());

    let root = app
        .get(&format!("/inventories/{inv}/items?parent=root"), &s.token)
        .await
        .json();
    let names: Vec<&str> = root["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["name"].as_str().unwrap())
        .collect();
    assert_eq!(names, ["Box", "Loose"]);

    let children = app
        .get(
            &format!("/inventories/{inv}/items?parent={box_id}"),
            &s.token,
        )
        .await
        .json();
    assert_eq!(children["items"].as_array().unwrap().len(), 5);

    let page1 = app
        .get(
            &format!("/inventories/{inv}/items?parent={box_id}&limit=2"),
            &s.token,
        )
        .await
        .json();
    assert_eq!(page1["items"].as_array().unwrap().len(), 2);
    let cursor = page1["next_cursor"].as_str().unwrap().to_owned();
    assert_eq!(cursor, ids[1].to_string());
    let page2 = app
        .get(
            &format!("/inventories/{inv}/items?parent={box_id}&limit=2&cursor={cursor}"),
            &s.token,
        )
        .await
        .json();
    assert_eq!(page2["items"][0]["id"], ids[2].to_string());
    let page3 = app
        .get(
            &format!(
                "/inventories/{inv}/items?parent={box_id}&limit=2&cursor={}",
                page2["next_cursor"].as_str().unwrap()
            ),
            &s.token,
        )
        .await
        .json();
    assert_eq!(page3["items"].as_array().unwrap().len(), 1);
    assert!(page3["next_cursor"].is_null());

    let q = app
        .get(&format!("/inventories/{inv}/items?q=CABLE"), &s.token)
        .await
        .json();
    assert_eq!(q["items"].as_array().unwrap().len(), 5);
    let q = app
        .get(&format!("/inventories/{inv}/items?q=%25%20off_"), &s.token)
        .await
        .json();
    assert_eq!(
        q["items"].as_array().unwrap().len(),
        1,
        "escaped % and _ must match literally"
    );
    let q = app
        .get(&format!("/inventories/{inv}/items?q=off%25"), &s.token)
        .await
        .json();
    assert_eq!(q["items"].as_array().unwrap().len(), 0);

    for limit in ["0", "1001"] {
        let res = app
            .get(&format!("/inventories/{inv}/items?limit={limit}"), &s.token)
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "limit={limit}"
        );
        assert_eq!(
            res.json()["error"]["details"][0]["field"],
            "limit",
            "limit={limit}"
        );
    }
    assert_eq!(
        app.get(&format!("/inventories/{inv}/items?parent=nope"), &s.token)
            .await
            .status,
        StatusCode::BAD_REQUEST
    );
    let _ = loose;
}

/// `get_item` answers with the item and with its ancestor path, and it reads them in two
/// statements. Off the bare pool those are two snapshots — two pooled connections, even — so a
/// move committing between them returns a `parent_id` and a `path` that contradict each other:
/// the client is told the item hangs under A and shown a path ending at B. Every other
/// multi-statement read handler takes `db::begin_snapshot_read` for exactly this; this one did not.
///
/// The window is one round trip wide and nothing in the process can widen it on demand, so the
/// test is a race rather than an interleaving: a writer flips one item between two roots while the
/// route is read two hundred times, and every answer must agree with itself. It is one-sided by
/// construction — under REPEATABLE READ both statements read one snapshot, so a fixed handler can
/// never fail it, while the unfixed one has two hundred chances to be caught. Measured on this
/// branch before the fix it was caught on every run.
#[sqlx::test]
async fn an_item_and_its_path_are_read_from_one_snapshot(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let a = create_item(&app, &s, inv, json!({ "name": "A" })).await;
    let b = create_item(&app, &s, inv, json!({ "name": "B" })).await;
    let x = create_item(&app, &s, inv, json!({ "name": "X", "parent_id": a })).await;

    // Straight SQL rather than PATCH: the move is the noise, not the subject, and an update per
    // round trip keeps the window busy where a handler's validation and advisory lock would not.
    let stop = std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false));
    let mover = tokio::spawn({
        let (pool, stop) = (pool.clone(), std::sync::Arc::clone(&stop));
        async move {
            let mut to = b;
            while !stop.load(std::sync::atomic::Ordering::Relaxed) {
                sqlx::query("update items set parent_id = $2 where id = $1")
                    .bind(x)
                    .bind(to)
                    .execute(&pool)
                    .await
                    .unwrap();
                to = if to == a { b } else { a };
            }
        }
    });

    for _ in 0..200 {
        let got = app
            .get(&format!("/inventories/{inv}/items/{x}"), &s.token)
            .await
            .expect(StatusCode::OK)
            .json();
        // `ItemDetail` flattens the item, so the parent is at the top level beside `path`.
        let parent = got["parent_id"].as_str().map(str::to_owned);
        let last = got["path"]
            .as_array()
            .expect("path is an array")
            .last()
            .map(|e| e["id"].as_str().expect("a path entry has an id").to_owned());
        assert_eq!(
            parent, last,
            "the item's parent and the last step of its path came from different snapshots: {got}"
        );
    }

    stop.store(true, std::sync::atomic::Ordering::Relaxed);
    mover.await.unwrap();
}
