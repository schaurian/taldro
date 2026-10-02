//! An imported inventory is findable. The import writes its items in one transaction and enqueues
//! none of them, and with embeddings on a meaning search reads `item_embeddings` alone -- so
//! before the catch-up an imported copy of an inventory answered every photograph with nothing.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// The words of `fake::CANNED_DRAFT`, as `find::query_of` lays them out (see `tests/find.rs`).
const DRAFTED_WORDS: &str =
    "Bosch green plastic PSB 1800 18V An 18 V cordless drill with a keyless chuck.";

async fn export_archive(app: &App, s: &Session, inventory_id: uuid::Uuid) -> Vec<u8> {
    let pool = app.state.pool.clone();
    let head = taldro::inventories::export::model::head(&pool, inventory_id, s.user_id)
        .await
        .expect("the head reads");
    let mut buffer: Vec<u8> = Vec::new();
    taldro::inventories::export::archive::write(&mut buffer, pool, inventory_id, head)
        .await
        .expect("the archive writes");
    buffer
}

async fn import(app: &App, s: &Session, archive: Vec<u8>) -> uuid::Uuid {
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    made["inventory"]["id"]
        .as_str()
        .expect("an id")
        .parse()
        .expect("a uuid")
}

async fn embedding_rows(pool: &PgPool, inventory_id: uuid::Uuid) -> i64 {
    sqlx::query_scalar("select count(*) from item_embeddings where inventory_id = $1")
        .bind(inventory_id)
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn find(app: &App, s: &Session, inventory_id: uuid::Uuid) -> serde_json::Value {
    app.post(
        &format!("/inventories/{inventory_id}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK)
    .json()
}

/// The adversary's repro, as a test: an item is found in its own inventory; export it, import the
/// archive, and the imported copy is found too -- every imported item has a row, and a find on
/// the new inventory answers the new item.
/// **MUST-RUN mutation:** delete the `spawn_catch_up` call in `import_inventory` -> no row for
/// the new inventory and the first assertion fails (0 != 2).
#[sqlx::test]
async fn an_imported_item_is_found_by_its_photograph(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Cordless drill", "description": DRAFTED_WORDS }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Kerzen", "description": "Haushaltskerzen, weiss" }),
    )
    .await;
    app.settle_embeddings().await;
    assert_eq!(
        find(&app, &s, inv).await["candidates"]
            .as_array()
            .unwrap()
            .len(),
        1
    );

    let archive = export_archive(&app, &s, inv).await;
    let copy = import(&app, &s, archive).await;
    app.embeddings().settle_catch_ups().await;

    assert_eq!(
        embedding_rows(&pool, copy).await,
        2,
        "every imported item has an embedding row"
    );
    let body = find(&app, &s, copy).await;
    let candidates = body["candidates"].as_array().expect("a list");
    assert_eq!(candidates.len(), 1, "{body}");
    assert_eq!(candidates[0]["name"], json!("Cordless drill"));
    let in_copy: bool =
        sqlx::query_scalar("select inventory_id = $1 from items where id = $2::uuid")
            .bind(copy)
            .bind(candidates[0]["id"].as_str().unwrap())
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(
        in_copy,
        "the candidate is the imported copy, not the original"
    );
}

/// A catch-up WAITS for a backfill that is already running instead of giving up to it: that run
/// may have made its last, empty pass a moment before the import committed. The test holds the
/// backfill's advisory lock the way a running backfill does, imports, and only then lets go.
/// Mutation: make `catch_up` try the lock (`self.walk(false)`) -> it returns at once with nothing
/// written: nothing ever queues on the lock and `wait_until_lock_blocked` panics.
#[sqlx::test]
async fn a_catch_up_waits_for_a_running_backfill_and_then_runs(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(&app, &s, inv, json!({ "name": "Cordless drill" })).await;
    app.settle_embeddings().await;
    let archive = export_archive(&app, &s, inv).await;

    let mut holder = acquire(&pool).await;
    sqlx::query("select pg_advisory_lock($1, $2)")
        .bind(taldro::ai::ledger::ADVISORY_CLASS)
        .bind(taldro::ai::embed::store::BACKFILL_LOCK)
        .execute(&mut *holder)
        .await
        .unwrap();

    let copy = import(&app, &s, archive).await;
    // The catch-up is queued behind the held lock before it is let go -- otherwise it could simply
    // arrive after the unlock, and a catch-up that only tries the lock would pass too.
    wait_until_lock_blocked(&pool, std::time::Duration::from_secs(60)).await;
    assert_eq!(
        embedding_rows(&pool, copy).await,
        0,
        "nothing is written while it waits"
    );
    sqlx::query("select pg_advisory_unlock($1, $2)")
        .bind(taldro::ai::ledger::ADVISORY_CLASS)
        .bind(taldro::ai::embed::store::BACKFILL_LOCK)
        .execute(&mut *holder)
        .await
        .unwrap();
    app.embeddings().settle_catch_ups().await;

    assert_eq!(embedding_rows(&pool, copy).await, 1);
}
