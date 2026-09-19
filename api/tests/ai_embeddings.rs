mod common;

use common::*;
use sqlx::PgPool;
use sqlx::Row;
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
