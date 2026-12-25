use crate::common;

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

/// A look-alike is the same tag (security review 2026-12-25): another case, or the fullwidth
/// spelling, of a tag a live item holds is `tag_taken` naming the holder and its spelling.
/// **MUST-RUN.** Mutation: `holders` back to `t.tag = any($2)` -> `BOX` is a 201.
#[sqlx::test]
async fn a_tag_that_differs_only_in_case_or_width_is_taken(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let first = create_item(&app, &s, inv, json!({ "name": "A", "tags": ["box"] })).await;
    for twin in ["BOX", "\u{FF42}\u{FF4F}\u{FF58}"] {
        let res = app
            .post(
                &format!("/inventories/{inv}/items"),
                &s.token,
                json!({ "name": "B", "tags": [twin] }),
            )
            .await;
        assert_eq!(res.status, StatusCode::CONFLICT, "{twin}: {}", res.text());
        assert_eq!(
            res.json()["error"]["details"],
            json!({ "tag": "box", "item_id": first })
        );
    }
    // The item itself may change the case of its own tag.
    app.patch(
        &format!("/inventories/{inv}/items/{first}"),
        &s.token,
        json!({ "tags": ["Box"] }),
    )
    .await
    .expect(StatusCode::OK);
}

/// The invariant `items::tags::replace_tags` states: at most one holder per `(inventory_id, tag)`.
/// The primary key of `item_tags` enforces it, so this can only ever fail if the schema changes;
/// it is here so each scenario below asserts the rule it relies on rather than assuming it.
async fn assert_one_holder_per_tag(pool: &PgPool) {
    let doubled: i64 = sqlx::query_scalar(
        "select count(*) from (select 1 from item_tags group by inventory_id, tag having count(*) > 1) d",
    )
    .fetch_one(pool)
    .await
    .unwrap();
    assert_eq!(doubled, 0, "a tag with two holders in one inventory");
}

/// The tags of the trash entry for `id`, or a panic if it is not a trash root.
async fn trashed_tags(app: &App, s: &Session, inv: Uuid, id: Uuid) -> Value {
    let trash = app
        .get(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let entry = trash
        .as_array()
        .unwrap()
        .iter()
        .find(|e| e["item"]["id"] == id.to_string())
        .unwrap_or_else(|| panic!("{id} is not in the trash: {trash}"));
    entry["item"]["tags"].clone()
}

/// The owner's rule: "when I delete something it should be gone. I want the option to find the
/// old one or create a new one. If I create a new one the old should not be found anymore with the
/// NFC or QR code or number." So a tag a trashed item holds is not taken: creating an item with it
/// moves the tag, the trashed item stays in the trash without it, and both lookups resolve the
/// tag to the new item only.
#[sqlx::test]
async fn creating_with_a_trashed_holders_tag_moves_the_tag(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Holder", "tags": ["nfc1", "kept"] }),
    )
    .await;
    app.delete(&format!("/inventories/{inv}/items/{holder}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let taker = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Taker", "tags": ["nfc1"] }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(taker["tags"], json!(["nfc1"]));
    let taker_id = taker["id"].as_str().unwrap();

    assert_eq!(
        trashed_tags(&app, &s, inv, holder).await,
        json!(["kept"]),
        "the trashed holder stays in the trash, keeping only the tag nobody took"
    );
    let found = app
        .get(&format!("/inventories/{inv}/lookup/nfc1"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], taker_id, "the tag now leads to the new item");
    assert!(found["deleted_at"].is_null());
    let everywhere = app
        .get("/lookup/nfc1", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let matches = everywhere["matches"].as_array().unwrap();
    assert_eq!(
        matches.len(),
        1,
        "one holder, not the trashed one too: {everywhere}"
    );
    assert_eq!(matches[0]["item"]["id"], taker_id);
    assert_one_holder_per_tag(&pool).await;
}

/// A LIVE holder keeps the tag: still 409 naming it, on create and on update, and in a list that
/// mixes a live holder's tag with a trashed holder's tag nothing moves -- the trashed item keeps
/// its tag because the whole write failed.
#[sqlx::test]
async fn a_live_holders_tag_is_still_taken(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let live = create_item(&app, &s, inv, json!({ "name": "Live", "tags": ["zzz"] })).await;
    let trashed = create_item(&app, &s, inv, json!({ "name": "Gone", "tags": ["aaa"] })).await;
    let other = create_item(&app, &s, inv, json!({ "name": "Other" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let created = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Taker", "tags": ["aaa", "zzz"] }),
        )
        .await;
    let updated = app
        .patch(
            &format!("/inventories/{inv}/items/{other}"),
            &s.token,
            json!({ "tags": ["aaa", "zzz"] }),
        )
        .await;
    for (route, res) in [("create", created), ("update", updated)] {
        assert_eq!(res.status, StatusCode::CONFLICT, "{route}: {}", res.text());
        assert_eq!(res.code(), "tag_taken", "{route}");
        assert_eq!(
            res.json()["error"]["details"],
            json!({ "tag": "zzz", "item_id": live }),
            "{route}: details name the live holder, not the trashed one"
        );
    }
    assert_eq!(
        trashed_tags(&app, &s, inv, trashed).await,
        json!(["aaa"]),
        "a refused write moves nothing"
    );
    let found = app
        .get(&format!("/inventories/{inv}/lookup/zzz"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], live.to_string());
    assert_one_holder_per_tag(&pool).await;
}

/// The same move through the whole-list PATCH.
#[sqlx::test]
async fn updating_with_a_trashed_holders_tag_moves_the_tag(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "Holder", "tags": ["nfc1"] })).await;
    let other = create_item(&app, &s, inv, json!({ "name": "Other", "tags": ["own"] })).await;
    app.delete(&format!("/inventories/{inv}/items/{holder}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let updated = app
        .patch(
            &format!("/inventories/{inv}/items/{other}"),
            &s.token,
            json!({ "tags": ["own", "nfc1"] }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(updated["tags"], json!(["nfc1", "own"]));
    assert_eq!(
        trashed_tags(&app, &s, inv, holder).await,
        json!([]),
        "the trashed holder is still in the trash, now tagless"
    );
    let found = app
        .get(&format!("/inventories/{inv}/lookup/nfc1"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], other.to_string());
    assert_one_holder_per_tag(&pool).await;
}

/// "I want the option to find the old one": the trashed item is still restorable after its tag
/// was taken. It comes back without that tag and without a 409, the new holder keeps the tag,
/// and the restored item asking for it back gets the live holder's 409 like anyone else.
#[sqlx::test]
async fn a_holder_restored_after_its_tag_was_taken_comes_back_without_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Holder", "tags": ["nfc1", "kept"] }),
    )
    .await;
    app.delete(&format!("/inventories/{inv}/items/{holder}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let taker = create_item(&app, &s, inv, json!({ "name": "Taker", "tags": ["nfc1"] })).await;

    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{holder}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(restored["tags"], json!(["kept"]));
    assert!(restored["deleted_at"].is_null());
    let found = app
        .get(&format!("/inventories/{inv}/lookup/nfc1"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], taker.to_string(), "the taker keeps the tag");

    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{holder}"),
            &s.token,
            json!({ "tags": ["kept", "nfc1"] }),
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "tag": "nfc1", "item_id": taker })
    );
    assert_one_holder_per_tag(&pool).await;
}

/// Two creates racing for one trashed holder's tag: exactly one wins. `lock_inventory`
/// serialises them, so the second sees the first's live item and answers 409 naming it; the
/// primary key would refuse a second holder even without the lock, so what this pins is that the
/// move is a claim on a free tag and never a "last writer wins" over a live one.
#[sqlx::test]
async fn two_creates_racing_for_a_trashed_holders_tag_leave_one_holder(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "Holder", "tags": ["nfc1"] })).await;
    app.delete(&format!("/inventories/{inv}/items/{holder}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let path = format!("/inventories/{inv}/items");
    let (a, b) = tokio::join!(
        app.post(&path, &s.token, json!({ "name": "A", "tags": ["nfc1"] })),
        app.post(&path, &s.token, json!({ "name": "B", "tags": ["nfc1"] })),
    );
    let mut statuses = [a.status, b.status];
    statuses.sort();
    assert_eq!(
        statuses,
        [StatusCode::CREATED, StatusCode::CONFLICT],
        "a: {} / b: {}",
        a.text(),
        b.text()
    );
    let (won, lost) = if a.status == StatusCode::CREATED {
        (a, b)
    } else {
        (b, a)
    };
    let winner = won.id();
    assert_eq!(lost.code(), "tag_taken");
    assert_eq!(
        lost.json()["error"]["details"],
        json!({ "tag": "nfc1", "item_id": winner }),
        "the loser is told who won"
    );
    let found = app
        .get(&format!("/inventories/{inv}/lookup/nfc1"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], winner.to_string());
    assert_eq!(trashed_tags(&app, &s, inv, holder).await, json!([]));
    assert_one_holder_per_tag(&pool).await;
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

/// There are no paid plans and so no item limit off the demo: an inventory past the old Free
/// limit of 2 000 items still takes a new one, and a restore from its trash still works.
/// Mutation: in `demo::items::check`, `config.item_limit` -> `config.item_limit.or(Some(2000))`
/// -> the create is a 403 `demo_item_limit`.
#[sqlx::test]
async fn an_inventory_past_two_thousand_items_takes_another(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query(
        "insert into items (id, inventory_id, name)
         select gen_random_uuid(), $1, 'Item ' || n from generate_series(1, 2001) n",
    )
    .bind(s.inventory_id)
    .execute(&pool)
    .await
    .unwrap();
    let created = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "Two thousand and second" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let id = created["id"].as_str().expect("an id").to_owned();
    app.delete(
        &format!("/inventories/{}/items/{id}", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.post(
        &format!("/inventories/{}/items/{id}/restore", s.inventory_id),
        &s.token,
        json!({}),
    )
    .await
    .expect(StatusCode::OK);
}

/// The demo's cap after a restore (`When::After`): a subtree may land exactly ON the cap, and is
/// refused, with the restored rows rolled back, only when it lands past it.
/// Mutations: in `demo::items::check`, `used > limit` -> `used >= limit` or `used == limit` -> the
/// restore onto the cap is a 403; -> `used < limit` (or `==`) -> the restore past it is a 200.
#[sqlx::test]
async fn a_restore_may_land_on_the_demo_cap_but_not_past_it(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests();
    config.item_limit = Some(3);
    let app = App::with_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let items = format!("/inventories/{}/items", s.inventory_id);
    let create = |body: Value| {
        let (app, items, token) = (&app, &items, &s.token);
        async move {
            app.post(items, token, body)
                .await
                .expect(StatusCode::CREATED)
                .json()["id"]
                .as_str()
                .expect("an id")
                .to_owned()
        }
    };
    let holder = create(json!({ "name": "Box" })).await;
    create(json!({ "name": "Drill", "parent_id": holder })).await;
    create(json!({ "name": "Lamp" })).await;
    let trash = |id: String| {
        let (app, inv, token) = (&app, s.inventory_id, &s.token);
        async move {
            app.delete(&format!("/inventories/{inv}/items/{id}"), token)
                .await
                .expect(StatusCode::NO_CONTENT);
        }
    };
    let restore = format!("/inventories/{}/items/{holder}/restore", s.inventory_id);

    // 3 live; the box and its drill go to the trash (1 live) and come back: 3, the cap itself.
    trash(holder.clone()).await;
    app.post(&restore, &s.token, json!({}))
        .await
        .expect(StatusCode::OK);

    // Out again (1 live), a second lamp takes a slot (2), and the restore would make it 4.
    trash(holder.clone()).await;
    create(json!({ "name": "Second lamp" })).await;
    let res = app.post(&restore, &s.token, json!({})).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "body: {}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "demo_item_limit");
    let live: i64 = sqlx::query_scalar(
        "select count(*) from items where inventory_id = $1 and deleted_at is null",
    )
    .bind(s.inventory_id)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(live, 2, "the refused restore was rolled back");
}
