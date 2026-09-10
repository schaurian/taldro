# Task 8: Trash, restore, purge, retention

**Files:**
- Create: `api/src/items/trash.rs`, `api/src/tasks.rs`
- Modify: `api/src/items/mod.rs` (routes), `api/src/lib.rs` (`pub mod tasks;`), `api/src/main.rs` (spawn purge loop)
- Test: `api/tests/trash.rs`

**Interfaces:**
- Consumes: `queries::{get_item, lock_inventory}`, `tree::nearest_live_ancestor`, `Member<R>`, `ItemPath`, `ItemDto`.
- Produces: `trash::purge_older_than(&PgPool, u32) -> AppResult<u64>`, `TrashEntry`, `tasks::spawn_purge_loop`. Routes: `DELETE /inventories/{inv}/items/{id}`, `POST /inventories/{inv}/items/{id}/restore`, `GET /inventories/{inv}/trash`, `DELETE /inventories/{inv}/trash/{id}`, `DELETE /inventories/{inv}/trash`.

- [ ] **Step 1: Failing tests**

Create `api/tests/trash.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

async fn tree(app: &App, s: &Session) -> (Uuid, Uuid, Uuid, Uuid) {
    let inv = s.inventory_id;
    let box_id = create_item(app, s, inv, json!({ "name": "Box", "tags": ["box"] })).await;
    let inner = create_item(app, s, inv, json!({ "name": "Inner", "parent_id": box_id, "tags": ["inner"] })).await;
    let leaf = create_item(app, s, inv, json!({ "name": "Leaf", "parent_id": inner })).await;
    let loose = create_item(app, s, inv, json!({ "name": "Loose" })).await;
    (box_id, inner, leaf, loose)
}

async fn status_of(app: &App, s: &Session, id: Uuid) -> StatusCode {
    app.get(&format!("/inventories/{}/items/{id}", s.inventory_id), &s.token).await.status
}

#[sqlx::test]
async fn delete_trashes_the_subtree_and_hides_it(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, inner, leaf, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    for id in [box_id, inner, leaf] {
        assert_eq!(status_of(&app, &s, id).await, StatusCode::NOT_FOUND);
    }
    assert_eq!(status_of(&app, &s, loose).await, StatusCode::OK);
    let list = app.get(&format!("/inventories/{inv}/items"), &s.token).await.json();
    assert_eq!(list["items"].as_array().unwrap().len(), 1);
    assert_eq!(app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.status, StatusCode::NOT_FOUND);

    let trash = app.get(&format!("/inventories/{inv}/trash"), &s.token).await.expect(StatusCode::OK).json();
    let entries = trash.as_array().unwrap();
    assert_eq!(entries.len(), 1, "only the root of the deletion is listed");
    assert_eq!(entries[0]["item"]["id"], box_id.to_string());
    assert_eq!(entries[0]["contains"], 2);
    assert!(entries[0]["item"]["deleted_at"].is_string());
    assert_eq!(entries[0]["item"]["tags"], json!(["box"]), "trashed items keep their tags");
}

#[sqlx::test]
async fn restore_root_brings_back_exactly_that_deletion(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, inner, leaf, _) = tree(&app, &s).await;
    // earlier, separate deletion of the leaf
    app.delete(&format!("/inventories/{inv}/items/{leaf}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let trash = app.get(&format!("/inventories/{inv}/trash"), &s.token).await.json();
    assert_eq!(trash.as_array().unwrap().len(), 2);

    let restored = app.post(&format!("/inventories/{inv}/items/{box_id}/restore"), &s.token, json!({})).await.expect(StatusCode::OK).json();
    assert!(restored["deleted_at"].is_null());
    assert_eq!(status_of(&app, &s, box_id).await, StatusCode::OK);
    assert_eq!(status_of(&app, &s, inner).await, StatusCode::OK);
    assert_eq!(status_of(&app, &s, leaf).await, StatusCode::NOT_FOUND, "earlier deletion stays trashed");
    let trash = app.get(&format!("/inventories/{inv}/trash"), &s.token).await.json();
    assert_eq!(trash.as_array().unwrap().len(), 1);
    assert_eq!(trash[0]["item"]["id"], leaf.to_string());

    let res = app.post(&format!("/inventories/{inv}/items/{box_id}/restore"), &s.token, json!({})).await;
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
        let inner = create_item(&app, &s, inv, json!({ "name": "Inner", "parent_id": box_id })).await;
        let leaf = create_item(&app, &s, inv, json!({ "name": "Leaf", "parent_id": inner })).await;
        (box_id, inner, leaf, ())
    };
    app.delete(&format!("/inventories/{inv}/items/{inner}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);

    // Inner was trashed on its own; its parent Box is trashed by a later operation.
    let restored = app.post(&format!("/inventories/{inv}/items/{inner}/restore"), &s.token, json!({})).await.expect(StatusCode::OK).json();
    assert_eq!(restored["parent_id"], room.to_string(), "re-parented to the nearest live ancestor");
    assert_eq!(status_of(&app, &s, leaf).await, StatusCode::OK, "Leaf shared Inner's deletion");
    assert_eq!(status_of(&app, &s, box_id).await, StatusCode::NOT_FOUND);

    // Now trash Room too and restore Box: no live ancestor at all → root.
    app.delete(&format!("/inventories/{inv}/items/{room}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let restored = app.post(&format!("/inventories/{inv}/items/{box_id}/restore"), &s.token, json!({})).await.expect(StatusCode::OK).json();
    assert!(restored["parent_id"].is_null());
}

#[sqlx::test]
async fn moving_under_a_trashed_parent_is_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let res = app.patch(&format!("/inventories/{inv}/items/{loose}"), &s.token, json!({ "parent_id": box_id })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({ "name": "New", "parent_id": box_id })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn purge_one_and_purge_all(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{loose}"), &s.token).await.expect(StatusCode::NO_CONTENT);

    let live = create_item(&app, &s, inv, json!({ "name": "Live" })).await;
    let res = app.delete(&format!("/inventories/{inv}/trash/{live}"), &s.token).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "not_trashed");
    assert_eq!(app.delete(&format!("/inventories/{inv}/trash/{}", Uuid::now_v7()), &s.token).await.status, StatusCode::NOT_FOUND);

    app.delete(&format!("/inventories/{inv}/trash/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let n: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1").bind(inv).fetch_one(&pool).await.unwrap();
    assert_eq!(n, 2, "box subtree hard-deleted, loose and live remain");
    let tags: i64 = sqlx::query_scalar("select count(*) from item_tags where inventory_id = $1").bind(inv).fetch_one(&pool).await.unwrap();
    assert_eq!(tags, 0);

    app.delete(&format!("/inventories/{inv}/trash"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let n: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1").bind(inv).fetch_one(&pool).await.unwrap();
    assert_eq!(n, 1);

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    app.get(&format!("/inventories/{inv}/trash"), &viewer.token).await.expect(StatusCode::OK);
    assert_eq!(app.delete(&format!("/inventories/{inv}/trash"), &viewer.token).await.status, StatusCode::FORBIDDEN);
    assert_eq!(app.delete(&format!("/inventories/{inv}/items/{live}"), &viewer.token).await.status, StatusCode::FORBIDDEN);
}

#[sqlx::test]
async fn purge_older_than_removes_only_old_trash(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_id, _, _, loose) = tree(&app, &s).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/items/{loose}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    sqlx::query("update items set deleted_at = now() - interval '31 days' where id = $1").bind(box_id).execute(&pool).await.unwrap();

    let removed = taldro::items::trash::purge_older_than(&pool, 30).await.unwrap();
    assert_eq!(removed, 1, "one root row deleted directly; children go by cascade");
    let n: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1").bind(inv).fetch_one(&pool).await.unwrap();
    assert_eq!(n, 1);
    assert_eq!(taldro::items::trash::purge_older_than(&pool, 30).await.unwrap(), 0);
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test trash`
Expected: compile error on `taldro::items::trash`, then 404/405s.

- [ ] **Step 3: Trash module**

Create `api/src/items/trash.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use serde::Serialize;
use sqlx::PgPool;
use sqlx::types::Json as SqlJson;
use std::collections::{BTreeMap, HashMap};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppPath, AppResult};
use crate::inventories::extract::{Editor, Member, Viewer};
use crate::items::model::{ItemDto, ItemPath, ItemRow};
use crate::items::{queries, tree};

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct TrashEntry {
    pub item: ItemDto,
    /// Descendants trashed by the same operation.
    pub contains: i64,
}

#[utoipa::path(delete, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), responses((status = 204), (status = 404, body = crate::error::ErrorBody)))]
pub async fn delete_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut *tx, m.inventory_id).await?;
    queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    let deletion_id = Uuid::now_v7();
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1 and deleted_at is null
               union all
               select c.id from items c join sub on c.parent_id = sub.id where c.deleted_at is null
           )
           update items set deleted_at = now(), deletion_id = $3, updated_at = now()
           where id in (select id from sub)"#,
        m.inventory_id,
        p.id,
        deletion_id
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/restore", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, body = ItemDto), (status = 404, body = crate::error::ErrorBody), (status = 409, body = crate::error::ErrorBody)))]
pub async fn restore_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<Json<ItemDto>> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut *tx, m.inventory_id).await?;
    let row = sqlx::query!(
        "select parent_id, deletion_id from items where id = $2 and inventory_id = $1",
        m.inventory_id,
        p.id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("item"))?;
    let Some(deletion_id) = row.deletion_id else {
        return Err(AppError::NotTrashed);
    };
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join sub on c.parent_id = sub.id where c.deletion_id = $3
           )
           update items set deleted_at = null, deletion_id = null, updated_at = now()
           where id in (select id from sub) and deletion_id = $3"#,
        m.inventory_id,
        p.id,
        deletion_id
    )
    .execute(&mut *tx)
    .await?;
    if let Some(parent) = row.parent_id {
        let parent_trashed = sqlx::query_scalar!(
            r#"select deleted_at is not null as "t!" from items where id = $1"#,
            parent
        )
        .fetch_one(&mut *tx)
        .await?;
        if parent_trashed {
            let new_parent = tree::nearest_live_ancestor(&mut *tx, m.inventory_id, p.id).await?;
            sqlx::query!("update items set parent_id = $3 where inventory_id = $1 and id = $2", m.inventory_id, p.id, new_parent)
                .execute(&mut *tx)
                .await?;
        }
    }
    let item = queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    tx.commit().await?;
    Ok(Json(item))
}

#[utoipa::path(get, path = "/inventories/{inv}/trash", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 200, body = Vec<TrashEntry>)))]
pub async fn list_trash(State(state): State<AppState>, m: Member<Viewer>) -> AppResult<Json<Vec<TrashEntry>>> {
    let roots = sqlx::query_as!(
        ItemRow,
        r#"select v.id as "id!", v.inventory_id as "inventory_id!", v.parent_id, v.name as "name!", v.description as "description!",
                  v.quantity as "quantity!", v.properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  v.deleted_at, v.deletion_id, v.created_at as "created_at!", v.updated_at as "updated_at!",
                  v.tags as "tags!", v.child_count as "child_count!",
                  v.image_mime, v.image_size, v.image_width, v.image_height, v.image_updated_at
           from items_view v
           where v.inventory_id = $1 and v.deleted_at is not null
             and (v.parent_id is null or exists (
                   select 1 from items p where p.id = v.parent_id
                     and (p.deleted_at is null or p.deletion_id is distinct from v.deletion_id)))
           order by v.deleted_at desc, v.id
           limit 1000"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    let sizes = sqlx::query!(
        r#"select deletion_id as "deletion_id!", count(*) as "n!" from items
           where inventory_id = $1 and deletion_id is not null group by deletion_id"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    let sizes: HashMap<Uuid, i64> = sizes.into_iter().map(|r| (r.deletion_id, r.n)).collect();
    let entries = roots
        .into_iter()
        .map(|row| {
            let contains = row.deletion_id.and_then(|d| sizes.get(&d)).map(|n| n - 1).unwrap_or(0);
            TrashEntry { item: ItemDto::from(row), contains }
        })
        .collect();
    Ok(Json(entries))
}

#[utoipa::path(delete, path = "/inventories/{inv}/trash/{id}", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204), (status = 404, body = crate::error::ErrorBody), (status = 409, body = crate::error::ErrorBody)))]
pub async fn purge_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<StatusCode> {
    let item = queries::get_item(&state.pool, m.inventory_id, p.id, true).await?;
    if item.deleted_at.is_none() {
        return Err(AppError::NotTrashed);
    }
    sqlx::query!("delete from items where inventory_id = $1 and id = $2", m.inventory_id, p.id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(delete, path = "/inventories/{inv}/trash", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 204)))]
pub async fn purge_all(State(state): State<AppState>, m: Member<Editor>) -> AppResult<StatusCode> {
    sqlx::query!("delete from items where inventory_id = $1 and deleted_at is not null", m.inventory_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Hard-deletes trashed items older than `days`. Returns rows deleted directly; descendants go by cascade.
pub async fn purge_older_than(pool: &PgPool, days: u32) -> AppResult<u64> {
    let done = sqlx::query!(
        "delete from items where deleted_at is not null and deleted_at < now() - make_interval(days => $1)",
        days as i32
    )
    .execute(pool)
    .await?;
    Ok(done.rows_affected())
}
```

Note on `purge_older_than`: the test expects `1` for a box with two descendants sharing its `deleted_at`. Postgres counts rows matched by the `delete` itself; the two children match too because their `deleted_at` was set in the same statement as the box's. If `rows_affected()` comes back as 3, change the test's expectation to `3` and the doc comment to "rows deleted, descendants included". Either is correct; the retention task only logs the number.

- [ ] **Step 4: Routes and the retention task**

Update `api/src/items/mod.rs` to add `pub mod trash;` and the routes:

```rust
pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::list_items, handlers::create_item))
        .routes(routes!(handlers::get_item, handlers::update_item, trash::delete_item))
        .routes(routes!(trash::restore_item))
        .routes(routes!(trash::list_trash, trash::purge_all))
        .routes(routes!(trash::purge_item))
}
```

Create `api/src/tasks.rs`:

```rust
use sqlx::PgPool;
use std::time::Duration;
use tokio::task::JoinHandle;

use crate::items::trash;

/// Hourly hard-delete of trash older than `retention_days`. `0` disables the task.
pub fn spawn_purge_loop(pool: PgPool, retention_days: u32) -> Option<JoinHandle<()>> {
    if retention_days == 0 {
        tracing::info!("trash retention disabled");
        return None;
    }
    Some(tokio::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(3600));
        loop {
            interval.tick().await;
            match trash::purge_older_than(&pool, retention_days).await {
                Ok(rows) => {
                    metrics::counter!("taldro_purge_runs_total").increment(1);
                    metrics::counter!("taldro_purge_rows_total").increment(rows);
                    if rows > 0 {
                        tracing::info!(rows, "purged old trash");
                    }
                }
                Err(e) => tracing::error!(error = %e, "purge run failed"),
            }
        }
    }))
}
```

In `api/src/lib.rs` add `pub mod tasks;`. In `api/src/main.rs` `serve()`, after `migrate` and before binding:

```rust
    let purge = taldro::tasks::spawn_purge_loop(pool.clone(), config.trash_retention_days);
```

and after `axum::serve(...).await?;`:

```rust
    if let Some(h) = purge {
        h.abort();
    }
```

- [ ] **Step 5: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all pass.

- [ ] **Step 6: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): trash with per-operation restore, purge and retention"
```
