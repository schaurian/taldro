use crate::common;

use common::*;
use sqlx::PgPool;
use sqlx::Row;
use taldro::config::Config;
use uuid::Uuid;

/// The extension, the three tables and the one new column, in a database `#[sqlx::test]` built
/// from the migrations alone. If pgvector is missing this test is the first thing that says so,
/// with the Postgres error rather than a mystery a hundred tests later.
/// Mutation: drop `create extension if not exists vector` from 0007 -> the whole file fails to
/// migrate and this test's first assertion never runs, which is the loud failure intended.
#[sqlx::test]
async fn the_search_schema_exists(pool: PgPool) {
    let ext: String =
        sqlx::query_scalar("select extversion from pg_extension where extname = 'vector'")
            .fetch_one(&pool)
            .await
            .expect("pgvector is installed");
    assert!(ext.starts_with("0."), "{ext}");

    for table in ["item_embeddings", "ai_threads", "ai_messages"] {
        let found: bool = sqlx::query_scalar(
            "select exists(select 1 from information_schema.tables where table_name = $1)",
        )
        .bind(table)
        .fetch_one(&pool)
        .await
        .unwrap();
        assert!(found, "{table} is missing");
    }

    let dim: i32 = sqlx::query_scalar(
        "select atttypmod from pg_attribute
          where attrelid = 'item_embeddings'::regclass and attname = 'text_vec'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(dim, 384, "the column's dimension is the model's");
}

/// Every existing ledger row becomes an action of its own, and the column is NOT NULL afterwards:
/// a row with no action would be a provider call nobody could attribute to a question or a photo.
/// Mutation: leave `action_id` nullable -> the `is_nullable` assertion fails.
#[sqlx::test]
async fn every_ledger_row_belongs_to_an_action(pool: PgPool) {
    let nullable: String = sqlx::query_scalar(
        "select is_nullable from information_schema.columns
          where table_name = 'ai_usage' and column_name = 'action_id'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(nullable, "NO");

    // A row inserted the way `ledger::reserve` inserts one is its own action.
    let id = Uuid::now_v7();
    sqlx::query(
        "insert into ai_usage (id, action_id, kind, provider, model, taste)
         values ($1, $1, 'ask', 'fake', 'm', true)",
    )
    .bind(id)
    .execute(&pool)
    .await
    .unwrap();
    let row = sqlx::query("select id = action_id as first from ai_usage where id = $1")
        .bind(id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert!(row.get::<bool, _>("first"));
}

/// Threads belong to a person and an inventory and are deleted with either. This is the opposite
/// rule to `ai_usage`, which keeps its rows with a null user: a ledger row is what was spent and a
/// thread is what somebody said.
/// Mutation: change either foreign key to `on delete set null` -> the migration refuses, because
/// the columns are NOT NULL; change them to NOT NULL with `no action` -> the delete below errors.
#[sqlx::test]
async fn deleting_an_inventory_takes_its_threads(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let tid = Uuid::now_v7();
    sqlx::query("insert into ai_threads (id, inventory_id, user_id, title) values ($1, $2, $3, 'where is the drill')")
        .bind(tid)
        .bind(s.inventory_id)
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query("insert into ai_messages (id, thread_id, role, body) values ($1, $2, 'user', 'where is the drill')")
        .bind(Uuid::now_v7())
        .bind(tid)
        .execute(&pool)
        .await
        .unwrap();

    sqlx::query("delete from inventories where id = $1")
        .bind(s.inventory_id)
        .execute(&pool)
        .await
        .unwrap();

    let threads: i64 = sqlx::query_scalar("select count(*) from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    let messages: i64 = sqlx::query_scalar("select count(*) from ai_messages")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        (threads, messages),
        (0, 0),
        "the thread and its turns go with the inventory"
    );
}

/// A minimal item, by name. Every other field is left at the default the API gives it, because
/// what these tests are about is the text that is embedded and not the shape of a create request.
async fn item(app: &App, s: &Session, name: &str) -> String {
    create_item(app, s, s.inventory_id, serde_json::json!({ "name": name }))
        .await
        .to_string()
}

/// An item that is created gets a row; an item whose text changes gets a new one; an item that is
/// moved or photographed does not pay for a forward pass, because its text did not change.
/// Mutation: hash the whole item row instead of `passage_text` -> the `calls` assertion after the
/// move fails, because moving an item changes `parent_id` and would recompute.
#[sqlx::test]
async fn an_item_write_keeps_its_embedding_current(pool: PgPool) {
    let (app, embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let box_id = item(&app, &s, "Toolbox").await;
    let id = item(&app, &s, "Cordless drill").await;
    app.settle_embeddings().await;

    let (model, hash): (String, Vec<u8>) =
        sqlx::query_as("select model, text_hash from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .expect("a row for a new item");
    assert_eq!(model, "fake-hash-384", "the row says which model wrote it");
    let after_create = embedder.calls();

    // A move is not a change of text.
    app.patch(
        &format!("/inventories/{inv}/items/{id}"),
        &s.token,
        serde_json::json!({ "parent_id": box_id }),
    )
    .await
    .expect(http::StatusCode::OK);
    app.settle_embeddings().await;
    let same: Vec<u8> =
        sqlx::query_scalar("select text_hash from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        same, hash,
        "the text did not change, so neither did the vector"
    );
    assert_eq!(
        embedder.calls(),
        after_create,
        "and nothing was embedded again"
    );

    // A rename is.
    app.patch(
        &format!("/inventories/{inv}/items/{id}"),
        &s.token,
        serde_json::json!({ "name": "Akkuschrauber" }),
    )
    .await
    .expect(http::StatusCode::OK);
    app.settle_embeddings().await;
    let changed: Vec<u8> =
        sqlx::query_scalar("select text_hash from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_ne!(changed, hash);
    assert!(embedder.calls() > after_create);
}

/// A trashed item keeps its row and a purged item does not. Trash is reversible and its text did
/// not change, so recomputing on the way in and again on the way out would be work for nothing;
/// what keeps a trashed item out of an answer is the `deleted_at is null` join, not a missing row.
/// Mutation: delete the embedding row on trash -> the first count assertion fails.
#[sqlx::test]
async fn a_trashed_item_keeps_its_row_and_a_purged_one_does_not(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = item(&app, &s, "Kochtopf").await;
    app.settle_embeddings().await;

    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(http::StatusCode::NO_CONTENT);
    app.settle_embeddings().await;
    let kept: i64 =
        sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(kept, 1, "trash is reversible and the text is unchanged");

    app.post(
        &format!("/inventories/{inv}/items/{id}/restore"),
        &s.token,
        serde_json::json!({}),
    )
    .await
    .expect(http::StatusCode::OK);
    app.settle_embeddings().await;

    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(http::StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{id}"), &s.token)
        .await
        .expect(http::StatusCode::NO_CONTENT);
    let gone: i64 =
        sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(gone, 0, "on delete cascade takes it with the row");
}

/// The backfill is resumable: it embeds what has no row, what has a row from another model, and
/// nothing else, and a second run over a finished inventory does no work.
/// Mutation: select every item instead of the ones that need a row -> the "second run" assertion
/// fails, because it would embed all five again.
/// Mutation: compare only `text_hash` and not `model` in `refresh` -> `assert_eq!(done, 5, ...)`
/// fails, because the two rows stamped `older-model` would be judged fresh.
#[sqlx::test]
async fn the_backfill_fills_what_is_missing_and_stops(pool: PgPool) {
    let (app, embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    for name in ["drill", "pot", "ladder", "screws", "lamp"] {
        item(&app, &s, name).await;
    }
    app.settle_embeddings().await;
    // Forget three of them, and stamp the rest with a model that is not ours.
    sqlx::query(
        "delete from item_embeddings where item_id in (select item_id from item_embeddings limit 3)",
    )
    .execute(&pool)
    .await
    .unwrap();
    sqlx::query("update item_embeddings set model = 'older-model' where true")
        .execute(&pool)
        .await
        .unwrap();

    let before = embedder.calls();
    let done = app.embeddings().clone().backfill().await.unwrap();
    assert_eq!(done, 5, "three missing and two from another model");
    let rows: i64 =
        sqlx::query_scalar("select count(*) from item_embeddings where model = 'fake-hash-384'")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(rows, 5);

    let after = embedder.calls();
    let again = app.embeddings().clone().backfill().await.unwrap();
    assert_eq!(
        again, 0,
        "a second run over a finished inventory does nothing"
    );
    assert_eq!(embedder.calls(), after, "and embeds nothing");
    assert!(after > before);
}

/// The backfill is BOUNDED: `BACKFILL_BATCH` items per forward pass and per statement, so an
/// instance catching up a twenty-thousand-item inventory never holds one transaction open over all
/// of it and never asks the embedder for a matmul the pod has no memory for.
///
/// The bound is asserted through the one thing a caller can see: how many forward passes the
/// embedder was asked for. `BACKFILL_BATCH + 6` items is two batches and cannot be one.
/// Mutation: drop `limit $2` from the backfill's select -> one pass over all seventy, the
/// assertion below reads 1 instead of 2 and fails. (The plan expected this mutation to survive
/// against `the_backfill_fills_what_is_missing_and_stops`, where five items are one batch either
/// way; this is the assertion it asked for instead.)
#[sqlx::test]
async fn the_backfill_embeds_in_bounded_batches(pool: PgPool) {
    let (app, embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let count = taldro::ai::embed::store::BACKFILL_BATCH + 6;
    // Straight into the table: what is being measured is the backfill's batching, and seventy
    // create requests would measure the item route instead.
    sqlx::query(
        "insert into items (id, inventory_id, name)
         select gen_random_uuid(), $1, 'item ' || g from generate_series(1, $2) g",
    )
    .bind(s.inventory_id)
    .bind(count)
    .execute(&pool)
    .await
    .unwrap();

    let before = embedder.calls();
    let done = app.embeddings().clone().backfill().await.unwrap();
    assert_eq!(done, count as u64, "every item without a row");
    assert_eq!(
        embedder.calls() - before,
        2,
        "{count} items is ceil({count} / {}) = 2 forward passes",
        taldro::ai::embed::store::BACKFILL_BATCH
    );
}

/// With embeddings off there is no queue, no worker and no row -- and every item route still
/// works. A server that failed to write an item because it could not embed it would be a server
/// that made search a dependency of storage.
/// Mutation: make `create_item` fail when `state.embeddings` is `None` -> the 201 the helper
/// expects never arrives and this test fails inside `create_item`.
#[sqlx::test]
async fn with_embeddings_off_nothing_is_written_and_nothing_breaks(pool: PgPool) {
    let mut config = Config::for_tests();
    config.embeddings = false;
    let app = App::with_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    assert!(app.state.embeddings.is_none(), "no store, so no worker");
    let id = item(&app, &s, "Cordless drill").await;
    app.settle_embeddings().await;
    let rows: i64 = sqlx::query_scalar("select count(*) from item_embeddings")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0);
    assert!(!id.is_empty());
}
