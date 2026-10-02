//! Item numbers, spec section 9 "Numbers": the owner's request, verbatim -- "every item added gets
//! a number uniq id starting from 000-000 to 999-999. That is the default. It can be changed to
//! something else though via the api or in the app. Its per Inventory." -- and the rule that came
//! after it: "every id is only used once. So if something gets deleted, the number is still taken.
//! That can be changed though also in the settings."
//!
//! Each test names, in its doc comment, the change to the implementation it exists to catch.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use std::sync::Arc;
use taldro::items::numbers::{parse_number, render_number};
use uuid::Uuid;

const EXHAUSTED: &str = "this inventory has used every number up to 999-999; switch numbering off or set a custom number";

async fn create(app: &App, s: &Session, inv: Uuid, body: Value) -> Value {
    app.post(&format!("/inventories/{inv}/items"), &s.token, body)
        .await
        .expect(StatusCode::CREATED)
        .json()
}

fn id_of(item: &Value) -> Uuid {
    Uuid::parse_str(item["id"].as_str().expect("an item id")).expect("a uuid")
}

async fn patch_item(app: &App, s: &Session, inv: Uuid, id: Uuid, body: Value) -> Resp {
    app.patch(&format!("/inventories/{inv}/items/{id}"), &s.token, body)
        .await
}

/// `PATCH /inventories/{inv}` with the bootstrap inventory's own name beside `settings`: the body
/// requires a name, and repeating the current one changes nothing else.
async fn settings(app: &App, s: &Session, inv: Uuid, settings: Value) -> Value {
    let mut body = json!({ "name": "Home" });
    body.as_object_mut()
        .unwrap()
        .extend(settings.as_object().unwrap().clone());
    app.patch(&format!("/inventories/{inv}"), &s.token, body)
        .await
        .expect(StatusCode::OK)
        .json()
}

async fn inventory(app: &App, s: &Session, inv: Uuid) -> Value {
    app.get(&format!("/inventories/{inv}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()
}

async fn trash(app: &App, s: &Session, inv: Uuid, id: Uuid) {
    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

async fn purge(app: &App, s: &Session, inv: Uuid, id: Uuid) {
    app.delete(&format!("/inventories/{inv}/trash/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

/// The item's number as stored, trashed items included -- the API only shows a trashed item in the
/// trash listing and the lookup.
async fn stored_number(pool: &PgPool, item: Uuid) -> Option<String> {
    sqlx::query_scalar("select tag from item_tags where item_id = $1 and kind = 'number'")
        .bind(item)
        .fetch_optional(pool)
        .await
        .unwrap()
}

/// True when `tag` is a retired number of `inv`: a row that outlived its item.
async fn is_retired(pool: &PgPool, inv: Uuid, tag: &str) -> bool {
    sqlx::query_scalar(
        "select exists(select 1 from item_tags
           where inventory_id = $1 and tag = $2 and item_id is null and kind = 'number')",
    )
    .bind(inv)
    .bind(tag)
    .fetch_one(pool)
    .await
    .unwrap()
}

/// Blocks until `n` backends of this test's database are waiting on a lock, and panics if they are
/// not within [`LOCK_WAIT`]. `wait_until_lock_blocked` answers for one waiter; the race tests here
/// need to know that *both* sides reached the lock, or the interleaving they set up never happened.
///
/// `#[sqlx::test]` gives every test its own database, so the only backends that can be waiting are
/// the requests under test; the transaction the test holds open is idle, not waiting, and this
/// poll excludes its own connection.
async fn wait_for_lock_waiters(pool: &PgPool, n: i64) {
    let deadline = std::time::Instant::now() + LOCK_WAIT;
    loop {
        let waiting: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
             where datname = current_database() and wait_event_type = 'Lock'
               and pid <> pg_backend_pid()",
        )
        .fetch_one(pool)
        .await
        .unwrap();
        if waiting >= n {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "{n} backends should be waiting on a lock; {waiting} are"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

#[track_caller]
fn expect_conflict(res: &Resp, code: &str) {
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.code(), code, "{}", res.text());
}

/// The first item is `000-000`, the next `000-001`, and the counter is per inventory and visible
/// on the inventory. Catches: dropping the `update inventories set next_number` in
/// `numbers::assign_next` (`next_number` stays 0), or a rendering that is not `{:03}-{:03}`.
#[sqlx::test]
async fn auto_numbers_count_up_from_000_000(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let first = create(&app, &s, inv, json!({ "name": "First" })).await;
    assert_eq!(first["number"], "000-000");
    assert_eq!(first["tags"], json!([]), "a number is not a tag");
    let second = create(&app, &s, inv, json!({ "name": "Second" })).await;
    assert_eq!(second["number"], "000-001");

    let summary = inventory(&app, &s, inv).await;
    assert_eq!(summary["numbering"], "auto");
    assert_eq!(summary["next_number"], 2);
    assert_eq!(summary["reuse_numbers"], false);
    let listed = app
        .get("/inventories", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        listed[0]["next_number"], 2,
        "the list agrees with the detail"
    );

    let got = app
        .get(
            &format!("/inventories/{inv}/items/{}", id_of(&first)),
            &s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["number"], "000-000");
    let page = app
        .get(&format!("/inventories/{inv}/items"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(page["items"][1]["number"], "000-001");

    let other = create_inventory(&app, &s, "Other").await;
    let elsewhere = create(&app, &s, other, json!({ "name": "Elsewhere" })).await;
    assert_eq!(
        elsewhere["number"], "000-000",
        "each inventory counts on its own"
    );
}

/// A custom number and a tag that read like counter numbers are simply taken, and the counter goes
/// past them -- the item's own tags included, because they are written first. Catches: a counter
/// that does not look at what the inventory holds (the insert of `000-000` fails on the primary
/// key), or numbering before the tags (the item's own tag `000-001` then collides with its number).
#[sqlx::test]
async fn the_counter_skips_a_taken_string(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let custom = create(
        &app,
        &s,
        inv,
        json!({ "name": "Custom", "number": "000-000" }),
    )
    .await;
    assert_eq!(custom["number"], "000-000");
    assert_eq!(
        inventory(&app, &s, inv).await["next_number"],
        0,
        "a custom number does not move the counter"
    );
    let tagged = create(
        &app,
        &s,
        inv,
        json!({ "name": "Tagged", "tags": ["000-001"] }),
    )
    .await;
    assert_eq!(tagged["tags"], json!(["000-001"]));
    assert_eq!(tagged["number"], "000-002");
    let next = create(&app, &s, inv, json!({ "name": "Next" })).await;
    assert_eq!(next["number"], "000-003");
    assert_eq!(inventory(&app, &s, inv).await["next_number"], 4);
}

/// The counter skips a trashed item's number and never takes it: yielding is for a person who
/// claims it, not for the counter. Catches: a counter that only counts live holders as taken, or
/// one that yields like `tags::claim` does.
#[sqlx::test]
async fn a_trashed_items_number_is_skipped_not_yielded_by_the_counter(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let old = id_of(&create(&app, &s, inv, json!({ "name": "Old" })).await);
    trash(&app, &s, inv, old).await;
    settings(&app, &s, inv, json!({ "next_number": 0 })).await;

    let new = create(&app, &s, inv, json!({ "name": "New" })).await;
    assert_eq!(new["number"], "000-001");
    assert_eq!(stored_number(&pool, old).await.as_deref(), Some("000-000"));
    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{old}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        restored["number"], "000-000",
        "the trashed item comes back with its number"
    );
}

/// "Every id is only used once": after a purge the counter goes on, and even wound back by the
/// owner it steps over the retired number. Catches: a purge that lets the cascade delete the
/// number row (the wound-back counter then re-issues `000-000`).
#[sqlx::test]
async fn the_counter_never_reissues_a_purged_number(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let gone = id_of(&create(&app, &s, inv, json!({ "name": "Gone" })).await);
    trash(&app, &s, inv, gone).await;
    purge(&app, &s, inv, gone).await;
    let after = create(&app, &s, inv, json!({ "name": "After" })).await;
    assert_eq!(after["number"], "000-001", "the counter only moves forward");

    settings(&app, &s, inv, json!({ "next_number": 0 })).await;
    let wound_back = create(&app, &s, inv, json!({ "name": "Wound back" })).await;
    assert_eq!(
        wound_back["number"], "000-002",
        "000-000 is retired and 000-001 is live: both are skipped"
    );
}

/// Every hard delete retires the numbers it takes: one entry with its whole subtree, the whole
/// trash, and the hourly sweep. A lookup of a retired number is a 404 that says why; the global
/// lookup matches nothing. Deleting the inventory takes its retired numbers with it. Catches:
/// removing the retiring statement from `purge_item`, `purge_all` or `purge_older_than`, retiring
/// only the purged root and not its subtree, or a missing inventory foreign key on `item_tags`.
#[sqlx::test]
async fn every_purge_retires_the_numbers_it_deletes(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let boxed = id_of(&create(&app, &s, inv, json!({ "name": "Box" })).await);
    create(
        &app,
        &s,
        inv,
        json!({ "name": "Inner", "parent_id": boxed }),
    )
    .await;
    let loose = id_of(&create(&app, &s, inv, json!({ "name": "Loose" })).await);
    let old = id_of(&create(&app, &s, inv, json!({ "name": "Old" })).await);
    let live = create(&app, &s, inv, json!({ "name": "Live" })).await;
    assert_eq!(live["number"], "000-004");

    trash(&app, &s, inv, boxed).await;
    purge(&app, &s, inv, boxed).await;
    for tag in ["000-000", "000-001"] {
        assert!(is_retired(&pool, inv, tag).await, "{tag}: purge one entry");
    }

    trash(&app, &s, inv, loose).await;
    app.delete(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert!(is_retired(&pool, inv, "000-002").await, "purge all");

    trash(&app, &s, inv, old).await;
    sqlx::query("update items set deleted_at = now() - interval '31 days' where id = $1")
        .bind(old)
        .execute(&pool)
        .await
        .unwrap();
    let swept = taldro::items::trash::purge_older_than(&pool, 30)
        .await
        .unwrap();
    assert_eq!(swept, 1);
    assert!(is_retired(&pool, inv, "000-003").await, "the hourly sweep");
    assert_eq!(
        stored_number(&pool, id_of(&live)).await.as_deref(),
        Some("000-004"),
        "a live item's number is never retired"
    );

    let res = app
        .get(&format!("/inventories/{inv}/lookup/000-000"), &s.token)
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    assert_eq!(res.code(), "not_found");
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "resource": "tag", "reason": "retired" })
    );
    let unknown = app
        .get(&format!("/inventories/{inv}/lookup/000-999"), &s.token)
        .await;
    assert_eq!(
        unknown.json()["error"]["details"],
        json!({ "resource": "tag" }),
        "an unknown string has no reason to give"
    );
    let everywhere = app
        .get("/lookup/000-001", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(everywhere["matches"], json!([]));

    let doomed = create_inventory(&app, &s, "Doomed").await;
    let item = id_of(&create(&app, &s, doomed, json!({ "name": "Item" })).await);
    trash(&app, &s, doomed, item).await;
    purge(&app, &s, doomed, item).await;
    assert!(is_retired(&pool, doomed, "000-000").await);
    app.delete(&format!("/inventories/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let left: i64 = sqlx::query_scalar("select count(*) from item_tags where inventory_id = $1")
        .bind(doomed)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        left, 0,
        "a deleted inventory takes its retired numbers along"
    );
}

/// A person asking for a retired number is told it belonged to a deleted item, as a number and as
/// a tag, on create and on update. Catches: a claim that treats a retired row as free.
#[sqlx::test]
async fn a_retired_number_is_refused_as_number_retired(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    let gone = id_of(&create(&app, &s, inv, json!({ "name": "Gone" })).await);
    trash(&app, &s, inv, gone).await;
    purge(&app, &s, inv, gone).await;
    let other = id_of(&create(&app, &s, inv, json!({ "name": "Other" })).await);

    for res in [
        app.post(
            &items,
            &s.token,
            json!({ "name": "New", "number": "000-000" }),
        )
        .await,
        app.post(
            &items,
            &s.token,
            json!({ "name": "New", "tags": ["000-000"] }),
        )
        .await,
        patch_item(&app, &s, inv, other, json!({ "number": "000-000" })).await,
        patch_item(&app, &s, inv, other, json!({ "tags": ["000-000"] })).await,
    ] {
        expect_conflict(&res, "number_retired");
        let error = &res.json()["error"];
        assert_eq!(error["details"], json!({ "tag": "000-000" }));
        assert_eq!(
            error["message"],
            "000-000 belonged to an item that was deleted; numbers of deleted items stay taken in this inventory"
        );
    }
}

/// With `reuse_numbers` on, a purge frees the number and a person may set it again -- a number
/// retired before the setting changed as well -- but the counter still never goes back. Catches:
/// a purge that ignores the setting, or a claim that refuses a retired number whatever it says.
#[sqlx::test]
async fn reuse_numbers_frees_a_purged_number_but_the_counter_moves_on(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let before = id_of(&create(&app, &s, inv, json!({ "name": "Before" })).await);
    trash(&app, &s, inv, before).await;
    purge(&app, &s, inv, before).await;
    assert!(is_retired(&pool, inv, "000-000").await);

    let summary = settings(&app, &s, inv, json!({ "reuse_numbers": true })).await;
    assert_eq!(summary["reuse_numbers"], true);
    let after = id_of(&create(&app, &s, inv, json!({ "name": "After" })).await);
    trash(&app, &s, inv, after).await;
    purge(&app, &s, inv, after).await;
    let freed: i64 = sqlx::query_scalar("select count(*) from item_tags where tag = '000-001'")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(freed, 0, "purged with reuse on: no retired row");

    let counted = create(&app, &s, inv, json!({ "name": "Counted" })).await;
    assert_eq!(counted["number"], "000-002", "the counter never goes back");
    let reused = create(
        &app,
        &s,
        inv,
        json!({ "name": "Reused", "number": "000-001" }),
    )
    .await;
    assert_eq!(reused["number"], "000-001");
    let revived = create(
        &app,
        &s,
        inv,
        json!({ "name": "Revived", "number": "000-000" }),
    )
    .await;
    assert_eq!(
        revived["number"], "000-000",
        "a number retired before reuse was switched on is replaced too"
    );
    assert!(!is_retired(&pool, inv, "000-000").await);
}

/// `numbering: off` numbers nothing, a custom number still works, and switching back on resumes.
/// Catches: `assign_next` ignoring the setting.
#[sqlx::test]
async fn numbering_off_assigns_nothing(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    assert_eq!(
        settings(&app, &s, inv, json!({ "numbering": "off" })).await["numbering"],
        "off"
    );
    let plain = create(&app, &s, inv, json!({ "name": "Plain" })).await;
    assert!(plain["number"].is_null(), "{plain}");
    let custom = create(&app, &s, inv, json!({ "name": "Custom", "number": "X-1" })).await;
    assert_eq!(custom["number"], "X-1");
    assert_eq!(inventory(&app, &s, inv).await["next_number"], 0);

    settings(&app, &s, inv, json!({ "numbering": "auto" })).await;
    let numbered = create(&app, &s, inv, json!({ "name": "Numbered" })).await;
    assert_eq!(numbered["number"], "000-000");
}

/// A custom number on create, replaced and cleared on update, validated as short text. Replacing
/// frees the old number; an absent field leaves it. Catches: a `set_number` that does not drop the
/// previous number (the one-number-per-item index refuses the insert and the update is a 500).
#[sqlx::test]
async fn a_custom_number_is_set_replaced_and_cleared(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    let item = create(
        &app,
        &s,
        inv,
        json!({ "name": "A", "number": "  Shelf 4  " }),
    )
    .await;
    assert_eq!(item["number"], "Shelf 4", "trimmed");
    let id = id_of(&item);

    let replaced = patch_item(&app, &s, inv, id, json!({ "number": "Shelf 5" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(replaced["number"], "Shelf 5");
    let taker = create(&app, &s, inv, json!({ "name": "B", "number": "Shelf 4" })).await;
    assert_eq!(
        taker["number"], "Shelf 4",
        "the replaced number is free again"
    );

    let renamed = patch_item(&app, &s, inv, id, json!({ "name": "Renamed" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(renamed["number"], "Shelf 5", "absent leaves the number");
    patch_item(&app, &s, inv, id, json!({ "number": "Shelf 5" }))
        .await
        .expect(StatusCode::OK);

    let cleared = patch_item(&app, &s, inv, id, json!({ "number": null }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(cleared["number"].is_null(), "{cleared}");
    assert_eq!(stored_number(&pool, id).await, None);

    for bad in [
        json!(""),
        json!("   "),
        json!("n".repeat(65)),
        json!("a\u{7}b"),
        json!("a\u{0}b"),
    ] {
        app.post(&items, &s.token, json!({ "name": "Bad", "number": bad }))
            .await
            .expect_invalid("number");
        patch_item(&app, &s, inv, id, json!({ "number": bad }))
            .await
            .expect_invalid("number");
    }
    create(
        &app,
        &s,
        inv,
        json!({ "name": "Long", "number": "n".repeat(64) }),
    )
    .await;
    app.post(
        &items,
        &s.token,
        json!({ "name": "Both", "number": "same", "tags": ["same"] }),
    )
    .await
    .expect_invalid("number");
}

/// A number is held like a tag: another live item's number is `tag_taken` naming it, to a number
/// and to a tag alike; a trashed item's number moves to the item that claims it. Catches: a claim
/// that only yields a trashed holder's tags (the number row then refuses the insert and the create
/// is a 409).
#[sqlx::test]
async fn a_live_holders_number_is_taken_and_a_trashed_holders_is_yielded(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    let holder = id_of(&create(&app, &s, inv, json!({ "name": "Holder" })).await);
    let other = id_of(&create(&app, &s, inv, json!({ "name": "Other" })).await);
    let taken = json!({ "tag": "000-000", "item_id": holder });
    for res in [
        app.post(
            &items,
            &s.token,
            json!({ "name": "B", "number": "000-000" }),
        )
        .await,
        app.post(
            &items,
            &s.token,
            json!({ "name": "B", "tags": ["000-000"] }),
        )
        .await,
        patch_item(&app, &s, inv, other, json!({ "number": "000-000" })).await,
        patch_item(&app, &s, inv, other, json!({ "tags": ["000-000"] })).await,
    ] {
        expect_conflict(&res, "tag_taken");
        assert_eq!(res.json()["error"]["details"], taken);
    }

    trash(&app, &s, inv, holder).await;
    let claimer = create(
        &app,
        &s,
        inv,
        json!({ "name": "Claimer", "number": "000-000" }),
    )
    .await;
    assert_eq!(claimer["number"], "000-000");
    assert_eq!(stored_number(&pool, holder).await, None);
    let found = app
        .get(&format!("/inventories/{inv}/lookup/000-000"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        found["id"], claimer["id"],
        "the number leads to its new holder"
    );
    let restored = app
        .post(
            &format!("/inventories/{inv}/items/{holder}/restore"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        restored["number"].is_null(),
        "restored without the number it gave up"
    );
}

/// Editing tags never touches the number: a tag list does not contain it, replacing the list keeps
/// it, and one request can move a string between the item's tags and its number either way.
/// Catches: `tags::clear_tags` without its `kind = 'tag'` filter, which wipes the number.
#[sqlx::test]
async fn replacing_tags_leaves_the_number(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let item = create(&app, &s, inv, json!({ "name": "Drill", "tags": ["nfc1"] })).await;
    assert_eq!(item["number"], "000-000");
    let id = id_of(&item);
    for tags in [json!(["nfc2", "qr"]), json!([])] {
        let patched = patch_item(&app, &s, inv, id, json!({ "tags": tags }))
            .await
            .expect(StatusCode::OK)
            .json();
        assert_eq!(patched["tags"], tags);
        assert_eq!(patched["number"], "000-000", "tags {tags}");
    }

    patch_item(&app, &s, inv, id, json!({ "tags": ["000-000"] }))
        .await
        .expect_invalid("tags");
    let moved = patch_item(
        &app,
        &s,
        inv,
        id,
        json!({ "tags": ["000-000"], "number": "N-1" }),
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(moved["tags"], json!(["000-000"]));
    assert_eq!(moved["number"], "N-1");
    let back = patch_item(
        &app,
        &s,
        inv,
        id,
        json!({ "tags": [], "number": "000-000" }),
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(back["tags"], json!([]));
    assert_eq!(back["number"], "000-000");
}

/// The owner sets where the counter goes on, and nobody else may; out of range and `null` are
/// 422s, an unknown `numbering` a 400, and a rename alone keeps the settings. A new inventory can
/// be created with them. Catches: `assign_next` reading anything but the stored `next_number`, or
/// `update_inventory` dropping a setting.
#[sqlx::test]
async fn the_owners_numbering_settings_are_honoured(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let path = format!("/inventories/{inv}");

    assert_eq!(
        settings(&app, &s, inv, json!({ "next_number": 42 })).await["next_number"],
        42
    );
    let item = create(&app, &s, inv, json!({ "name": "Answer" })).await;
    assert_eq!(item["number"], "000-042");
    assert_eq!(parse_number("000-042"), Some(42));
    assert_eq!(inventory(&app, &s, inv).await["next_number"], 43);

    settings(&app, &s, inv, json!({ "next_number": 1000 })).await;
    let thousandth = create(&app, &s, inv, json!({ "name": "Thousand" })).await;
    assert_eq!(thousandth["number"], render_number(1000));

    let renamed = app
        .patch(&path, &s.token, json!({ "name": "House" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(renamed["next_number"], 1001, "a rename keeps the counter");
    assert_eq!(renamed["numbering"], "auto");

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    let res = app
        .patch(
            &path,
            &editor.token,
            json!({ "name": "House", "next_number": 0 }),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);

    for (body, field) in [
        (json!({ "name": "House", "next_number": -1 }), "next_number"),
        (
            json!({ "name": "House", "next_number": 1_000_001 }),
            "next_number",
        ),
        (
            json!({ "name": "House", "next_number": null }),
            "next_number",
        ),
        (json!({ "name": "House", "numbering": null }), "numbering"),
        (
            json!({ "name": "House", "reuse_numbers": null }),
            "reuse_numbers",
        ),
    ] {
        app.patch(&path, &s.token, body.clone())
            .await
            .expect_invalid(field);
        app.post("/inventories", &s.token, body)
            .await
            .expect_invalid(field);
    }
    let res = app
        .patch(
            &path,
            &s.token,
            json!({ "name": "House", "numbering": "sometimes" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());

    let garage = app
        .post(
            "/inventories",
            &s.token,
            json!({ "name": "Garage", "numbering": "off", "next_number": 7, "reuse_numbers": true }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(garage["numbering"], "off");
    assert_eq!(garage["next_number"], 7);
    assert_eq!(garage["reuse_numbers"], true);
}

/// Past `999-999` the create fails as a whole with a message a person can act on, and the two ways
/// out it names both work. Catches: an `assign_next` that does not stop at the end of the space.
#[sqlx::test]
async fn an_exhausted_counter_is_409_numbers_exhausted(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    settings(&app, &s, inv, json!({ "next_number": 999_998 })).await;
    create(
        &app,
        &s,
        inv,
        json!({ "name": "Custom", "number": "999-999" }),
    )
    .await;
    let last = create(&app, &s, inv, json!({ "name": "Last" })).await;
    assert_eq!(last["number"], "999-998");

    let res = app
        .post(&items, &s.token, json!({ "name": "One more" }))
        .await;
    expect_conflict(&res, "numbers_exhausted");
    assert_eq!(res.json()["error"]["message"], EXHAUSTED);
    let page = app
        .get(&items, &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        page["items"].as_array().unwrap().len(),
        2,
        "the refused create wrote nothing"
    );

    create(
        &app,
        &s,
        inv,
        json!({ "name": "Custom", "number": "extra" }),
    )
    .await;
    settings(&app, &s, inv, json!({ "numbering": "off" })).await;
    let plain = create(&app, &s, inv, json!({ "name": "Plain" })).await;
    assert!(plain["number"].is_null());

    settings(
        &app,
        &s,
        inv,
        json!({ "numbering": "auto", "next_number": 1_000_000 }),
    )
    .await;
    let res = app.post(&items, &s.token, json!({ "name": "Full" })).await;
    expect_conflict(&res, "numbers_exhausted");
}

/// Two creates racing in one inventory get two numbers. Both are held at the inventory lock until
/// both wait on it, so they really do run into each other. Catches: `create_item` without
/// `lock_inventory` (neither request ever waits, and the wait below times out).
#[sqlx::test]
async fn two_concurrent_creates_get_different_numbers(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(inv.to_string())
        .execute(&mut *gate)
        .await
        .unwrap();
    let spawn = |name: &'static str| {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.post(
                &format!("/inventories/{inv}/items"),
                &token,
                json!({ "name": name }),
            )
            .await
        })
    };
    let (a, b) = (spawn("A"), spawn("B"));
    wait_for_lock_waiters(&pool, 2).await;
    gate.commit().await.unwrap();

    let mut numbers: Vec<String> = Vec::new();
    for task in [a, b] {
        let item = task.await.unwrap().expect(StatusCode::CREATED).json();
        numbers.push(item["number"].as_str().unwrap().to_owned());
    }
    numbers.sort();
    assert_eq!(numbers, ["000-000", "000-001"]);
}

/// A lookup finds an item by its number exactly as by a tag: per inventory, across inventories,
/// and in the trash. Catches: a lookup restricted to `kind = 'tag'`.
#[sqlx::test]
async fn lookup_by_number_finds_the_item(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let item = create(&app, &s, inv, json!({ "name": "Drill", "tags": ["nfc1"] })).await;
    let found = app
        .get(&format!("/inventories/{inv}/lookup/000-000"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(found["id"], item["id"]);
    let everywhere = app
        .get("/lookup/000-000", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(everywhere["matches"].as_array().unwrap().len(), 1);
    assert_eq!(everywhere["matches"][0]["item"]["id"], item["id"]);

    trash(&app, &s, inv, id_of(&item)).await;
    let trashed = app
        .get(&format!("/inventories/{inv}/lookup/000-000"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(trashed["deleted_at"].is_string(), "{trashed}");
    assert_eq!(trashed["number"], "000-000");
}

/// The backfill in `0002_item_numbers.sql`, run on numberless items. A migration that has run
/// cannot be run again by `#[sqlx::test]`, which applies every migration before the test starts,
/// so this runs the migration's own statement -- read out of the file between its markers, not a
/// copy -- against rows written the way pre-0002 code wrote them. Catches: numbering trashed
/// items, ordering by anything but `created_at, id`, not skipping a held string (the insert fails
/// on the primary key), or not moving each inventory's counter past its last number.
#[sqlx::test]
async fn the_backfill_numbers_live_items_in_creation_order_skipping_taken_strings(pool: PgPool) {
    let migration = include_str!("../migrations/0002_item_numbers.sql");
    let backfill = migration
        .split_once("-- backfill:begin")
        .and_then(|(_, rest)| rest.split_once("-- backfill:end"))
        .map(|(statement, _)| statement)
        .expect("the backfill markers are in the migration");

    let (one, two, empty) = (Uuid::now_v7(), Uuid::now_v7(), Uuid::now_v7());
    for (id, name) in [(one, "One"), (two, "Two"), (empty, "Empty")] {
        sqlx::query("insert into inventories (id, name) values ($1, $2)")
            .bind(id)
            .bind(name)
            .execute(&pool)
            .await
            .unwrap();
    }
    // Ids chosen to disagree with `created_at`, so an `order by id` would hand out different
    // numbers than the migration promises; the two items created at the same instant are ordered
    // by id, low first.
    let last = Uuid::from_u128(1);
    let first = Uuid::from_u128(2);
    let tagged = Uuid::from_u128(3);
    let trashed = Uuid::from_u128(4);
    let numbered = Uuid::from_u128(5);
    let tie_low = Uuid::from_u128(6);
    let tie_high = Uuid::from_u128(7);
    let lone = Uuid::from_u128(8);
    let rows: [(Uuid, Uuid, &str, bool); 8] = [
        (last, one, "0 minutes", false),
        (first, one, "240 minutes", false),
        (tagged, one, "180 minutes", false),
        (trashed, one, "120 minutes", true),
        (numbered, one, "60 minutes", false),
        (tie_high, one, "30 minutes", false),
        (tie_low, one, "30 minutes", false),
        (lone, two, "5 minutes", false),
    ];
    for (id, inventory, age, is_trashed) in rows {
        sqlx::query(
            "insert into items (id, inventory_id, name, created_at, deleted_at, deletion_id)
             values ($1, $2, 'x', timestamptz '2026-09-01 12:00:00Z' - $3::interval,
                     case when $4 then now() end, case when $4 then $1 end)",
        )
        .bind(id)
        .bind(inventory)
        .bind(age)
        .bind(is_trashed)
        .execute(&pool)
        .await
        .unwrap();
    }
    for (item, tag, kind) in [(tagged, "000-001", "tag"), (numbered, "N-7", "number")] {
        sqlx::query(
            "insert into item_tags (inventory_id, tag, item_id, kind) values ($1, $2, $3, $4)",
        )
        .bind(one)
        .bind(tag)
        .bind(item)
        .bind(kind)
        .execute(&pool)
        .await
        .unwrap();
    }

    for run in ["first", "second"] {
        sqlx::raw_sql(backfill).execute(&pool).await.unwrap();
        let expected: [(Uuid, Option<String>); 8] = [
            (first, Some(render_number(0))),
            (tagged, Some(render_number(2))),
            (trashed, None),
            (numbered, Some("N-7".to_owned())),
            (tie_low, Some(render_number(3))),
            (tie_high, Some(render_number(4))),
            (last, Some(render_number(5))),
            (lone, Some(render_number(0))),
        ];
        for (item, number) in expected {
            assert_eq!(
                stored_number(&pool, item).await,
                number,
                "{run} run: {item}"
            );
        }
        for (inventory, next) in [(one, 6), (two, 1), (empty, 0)] {
            let stored: i32 =
                sqlx::query_scalar("select next_number from inventories where id = $1")
                    .bind(inventory)
                    .fetch_one(&pool)
                    .await
                    .unwrap();
            assert_eq!(stored, next, "{run} run: next_number of {inventory}");
        }
    }
}

/// `PATCH /inventories/{inv}` takes the inventory's item lock before it writes. Every create reads
/// `next_number` and moves it under that lock, so without one the two interleave: a create that
/// read 5 writes 6 over an owner who set 100 in between, and the owner's setting is silently gone.
/// Catches: dropping `lock_inventory` from `update_inventory` -- the PATCH then never queues and
/// the wait below fails with "the request under test never queued".
#[sqlx::test]
async fn the_inventory_patch_waits_for_the_inventory_lock(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    // One item first, so the counter has moved and "the owner's value stood" is not the default.
    let first = create(&app, &s, inv, json!({ "name": "A" })).await;
    assert_eq!(first["number"], "000-000");
    assert_eq!(inventory(&app, &s, inv).await["next_number"], 1);

    // The lock a create holds for the whole of its transaction, taken here instead: while this is
    // open, an owner's `PATCH` must not be able to write.
    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(inv.to_string())
        .execute(&mut *gate)
        .await
        .unwrap();

    let patch = {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.patch(
                &format!("/inventories/{inv}"),
                &token,
                json!({ "name": "Home", "next_number": 100_000 }),
            )
            .await
        })
    };
    wait_for_lock_waiters(&pool, 1).await;
    assert!(
        !patch.is_finished(),
        "the PATCH wrote while another writer held the inventory lock"
    );
    gate.commit().await.unwrap();

    let updated = patch.await.unwrap().expect(StatusCode::OK).json();
    assert_eq!(updated["next_number"], 100_000, "{updated}");

    // The owner's value stands, and the counter goes on from it rather than from 1.
    let next = create(&app, &s, inv, json!({ "name": "B" })).await;
    assert_eq!(next["number"], "100-000");
    assert_eq!(inventory(&app, &s, inv).await["next_number"], 100_001);
}

/// A manual purge and the retention sweep take `items` and then `item_tags`, in `id` order, so two
/// of them on one subtree never close a lock cycle. The sweep is cross-inventory and so holds no
/// inventory lock: it is the one writer that can be *inside* a `purge_item` of an item already
/// past its retention.
///
/// Both are parked on the same item row, the sweep queued first, and released together -- so the
/// interleaving is set up rather than raced for, and one round is enough. Catches: `purge_item`
/// retiring numbers before it locks the items it is about to delete, the order it had. The sweep
/// is then served first, holds the item row and wants the `item_tags` row the purge already took,
/// while the purge wants the item row; Postgres breaks the cycle with `40P01`. That is 503
/// `unavailable` from a purge nothing was too busy to serve, or `Err` from the sweep and an hour's
/// retention pass lost. Whichever side is cancelled, this test fails.
#[sqlx::test]
async fn a_manual_purge_and_the_sweep_never_deadlock(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let item = create(&app, &s, inv, json!({ "name": "Doomed" })).await;
    let id = id_of(&item);
    let number = item["number"].as_str().expect("a number").to_owned();
    trash(&app, &s, inv, id).await;
    // Older than the retention the sweep is given below, without waiting a day for it.
    sqlx::query("update items set deleted_at = now() - interval '400 days' where id = $1")
        .bind(id)
        .execute(&pool)
        .await
        .unwrap();

    // Both purges queue on this row, and the order they queue in is what makes the test exact
    // rather than a race run enough times: Postgres grants a row lock in the order it was asked
    // for, so the sweep goes first and the manual purge is inside it. That is the interleaving
    // that deadlocked, reached deterministically.
    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select id from items where id = $1 for update")
        .bind(id)
        .execute(&mut *gate)
        .await
        .unwrap();

    let sweep = {
        let pool = pool.clone();
        tokio::spawn(async move { taldro::items::trash::purge_older_than(&pool, 30).await })
    };
    wait_for_lock_waiters(&pool, 1).await;
    let manual = {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.delete(&format!("/inventories/{inv}/trash/{id}"), &token)
                .await
        })
    };
    wait_for_lock_waiters(&pool, 2).await;
    gate.commit().await.unwrap();

    // Neither side is cancelled. A broken cycle shows up here as `Err` from the sweep or as the
    // 503 the purge would answer -- the two faces of 40P01, and the only way past these lines.
    let swept = sweep
        .await
        .unwrap()
        .unwrap_or_else(|e| panic!("the sweep failed: {e}"));
    let manual = manual.await.unwrap();
    assert!(
        matches!(
            manual.status,
            StatusCode::NO_CONTENT | StatusCode::NOT_FOUND
        ),
        "the purge answered {} -- {}",
        manual.status,
        manual.text()
    );
    assert!(swept <= 1, "the sweep deleted {swept} rows");

    // Whichever of the two removed it, the item is gone and its number is held by one retired row.
    let left: i64 = sqlx::query_scalar("select count(*) from items where id = $1")
        .bind(id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(left, 0, "the item survived both purges");
    assert!(
        is_retired(&pool, inv, &number).await,
        "{number} should be retired"
    );
    let rows: i64 =
        sqlx::query_scalar("select count(*) from item_tags where inventory_id = $1 and tag = $2")
            .bind(inv)
            .bind(&number)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(rows, 1, "{number} is held by exactly one row");
}

/// A string cannot be an item's tag and its number at once, on `PATCH` as on `POST`, and a refused
/// update leaves the number the item had -- the whole transaction rolls back, `set_number`'s
/// removal of the old one included. Catches: `tags::blocker`'s own-holder branch, without which
/// the insert hits the one-number index and the update is a 500 instead of a 422; and
/// `validate_number`'s tag check, which until now was reached only by `create_item`.
#[sqlx::test]
async fn a_patch_cannot_make_one_string_a_tag_and_the_number(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let item = create(
        &app,
        &s,
        inv,
        json!({ "name": "Drill", "tags": ["shelf-a"] }),
    )
    .await;
    let id = id_of(&item);
    assert_eq!(item["number"], "000-000");

    // The item already holds `shelf-a` as a tag, and this asks for it as the number. `set_number`
    // drops the old number before it claims the new one, so the rollback is what keeps `000-000`.
    patch_item(&app, &s, inv, id, json!({ "number": "shelf-a" }))
        .await
        .expect_invalid("number");
    assert_eq!(stored_number(&pool, id).await.as_deref(), Some("000-000"));

    // One request naming the same string as a tag and as the number, which `POST` already refuses.
    patch_item(
        &app,
        &s,
        inv,
        id,
        json!({ "tags": ["both"], "number": "both" }),
    )
    .await
    .expect_invalid("number");
    assert_eq!(stored_number(&pool, id).await.as_deref(), Some("000-000"));

    // The mirror rule, for the same reason: a tag list carrying the item's own number is a 422 on
    // `tags`, and the tags it would have replaced are still there.
    patch_item(&app, &s, inv, id, json!({ "tags": ["000-000"] }))
        .await
        .expect_invalid("tags");
    let after = app
        .get(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(after["tags"], json!(["shelf-a"]), "{after}");
    assert_eq!(after["number"], "000-000", "{after}");
}

/// The lock a create takes is the inventory's, not a global one: a create in another inventory runs
/// while it is held, and every inventory counts from its own `000-000`. Catches: `lock_inventory`
/// keyed on anything the two inventories share -- the create below then queues behind the gate and
/// the timeout fires -- and a counter read across inventories rather than per inventory.
#[sqlx::test]
async fn creates_in_two_inventories_do_not_serialise(pool: PgPool) {
    let app = Arc::new(App::new(pool.clone()));
    let s = bootstrap(&app).await;
    let first = s.inventory_id;
    let second = create_inventory(&app, &s, "Garage").await;

    // Every writer of `first` is stuck behind this for as long as it is open.
    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(first.to_string())
        .execute(&mut *gate)
        .await
        .unwrap();

    let other = tokio::time::timeout(
        LOCK_WAIT,
        create(&app, &s, second, json!({ "name": "Ladder" })),
    )
    .await
    .expect("a create in another inventory must not queue behind this one");
    assert_eq!(other["number"], "000-000");

    // The one in `first` does wait, and gets `first`'s own `000-000` once the gate is gone.
    let blocked = {
        let (app, token) = (app.clone(), s.token.clone());
        tokio::spawn(async move {
            app.post(
                &format!("/inventories/{first}/items"),
                &token,
                json!({ "name": "Drill" }),
            )
            .await
        })
    };
    wait_for_lock_waiters(&pool, 1).await;
    gate.commit().await.unwrap();
    let mine = blocked.await.unwrap().expect(StatusCode::CREATED).json();
    assert_eq!(
        mine["number"], "000-000",
        "each inventory counts from its own 000-000"
    );
}
