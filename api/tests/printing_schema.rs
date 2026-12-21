//! The four printing tables (label printers plan, task 5): an inventory takes all of its printing
//! with it, and an inventory has at most one default printer.

use crate::common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use uuid::Uuid;

async fn one_of_each(pool: &PgPool, inv: Uuid, user: Uuid) -> (Uuid, Uuid) {
    let agent = Uuid::now_v7();
    let printer = Uuid::now_v7();
    sqlx::query(
        "insert into print_pairings (id, inventory_id, code_hash, created_by, expires_at)
         values ($1, $2, $3, $4, now() + interval '10 minutes')",
    )
    .bind(Uuid::now_v7())
    .bind(inv)
    .bind(Uuid::now_v7().as_bytes().to_vec())
    .bind(user)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into print_agents (id, inventory_id, name, credential_hash, version)
         values ($1, $2, 'pi', $3, '0.18.0')",
    )
    .bind(agent)
    .bind(inv)
    .bind(Uuid::now_v7().as_bytes().to_vec())
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default)
         values ($1, $2, $3, 'QL700', 'QL700', true)",
    )
    .bind(printer)
    .bind(inv)
    .bind(agent)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into print_jobs (id, inventory_id, printer_id, created_by, options, media, pdf)
         values ($1, $2, $3, $4, '{}', '{}', '\\x25504446')",
    )
    .bind(Uuid::now_v7())
    .bind(inv)
    .bind(printer)
    .bind(user)
    .execute(pool)
    .await
    .unwrap();
    (agent, printer)
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
        .fetch_one(pool)
        .await
        .unwrap()
}

#[sqlx::test]
async fn deleting_an_inventory_deletes_its_printing(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Workshop").await;
    one_of_each(&pool, other, owner.user_id).await;
    one_of_each(&pool, owner.inventory_id, owner.user_id).await;
    app.delete(&format!("/inventories/{other}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    for table in ["print_pairings", "print_agents", "printers", "print_jobs"] {
        assert_eq!(
            count(&pool, table).await,
            1,
            "{table}: the other inventory's row is gone, this one's stays"
        );
    }
}

#[sqlx::test]
async fn an_inventory_has_one_default_printer_at_most(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let (agent, _) = one_of_each(&pool, owner.inventory_id, owner.user_id).await;
    let second = sqlx::query(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default)
         values ($1, $2, $3, 'Dymo', 'Dymo', true)",
    )
    .bind(Uuid::now_v7())
    .bind(owner.inventory_id)
    .bind(agent)
    .execute(&pool)
    .await;
    assert!(second.is_err(), "two defaults in one inventory");
}
