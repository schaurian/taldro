# Task 6: Items: model, tags, create, get, list

**Files:**
- Create: `api/src/items/mod.rs`, `api/src/items/model.rs`, `api/src/items/queries.rs`, `api/src/items/tree.rs`, `api/src/items/tags.rs`, `api/src/items/handlers.rs`
- Modify: `api/src/lib.rs` (`pub mod items;`, merge routes), `api/tests/common/mod.rs` (`create_item`)
- Test: `api/tests/items.rs`

**Interfaces:**
- Consumes: `Member<R>`, `AppJson`, `AppPath`, `AppQuery`, `Validator`.
- Produces: `ItemRow`, `ItemDto`, `ItemDetail`, `PathEntry`, `ItemPath`, `CreateItem`, `ItemsPage`, `queries::{get_item, ensure_live_parent, validate_properties, lock_inventory}`, `tree::{ancestors, is_descendant, nearest_live_ancestor}`, `tags::{validate_tags, replace_tags}`. Routes: `GET|POST /inventories/{inv}/items`, `GET /inventories/{inv}/items/{id}`.

- [ ] **Step 1: Failing tests**

Append to `api/tests/common/mod.rs`:

```rust
pub async fn create_item(app: &App, s: &Session, inventory_id: Uuid, body: Value) -> Uuid {
    app.post(&format!("/inventories/{inventory_id}/items"), &s.token, body)
        .await
        .expect(StatusCode::CREATED)
        .id()
}
```

Create `api/tests/items.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

#[sqlx::test]
async fn create_returns_the_full_item(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({
        "name": " Drill ", "description": "cordless", "quantity": 2,
        "tags": ["04a1b2", " qr:abc "], "properties": { " brand ": "Makita", "volt": "18" }
    })).await.expect(StatusCode::CREATED);
    let item = res.json();
    assert_eq!(item["name"], "Drill");
    assert_eq!(item["description"], "cordless");
    assert_eq!(item["quantity"], 2);
    assert_eq!(item["inventory_id"], inv.to_string());
    assert!(item["parent_id"].is_null());
    assert_eq!(item["tags"], json!(["04a1b2", "qr:abc"]));
    assert_eq!(item["properties"], json!({ "brand": "Makita", "volt": "18" }));
    assert!(item["image"].is_null());
    assert_eq!(item["child_count"], 0);
    assert!(item["deleted_at"].is_null());
    assert!(item["created_at"].as_str().unwrap().ends_with('Z'));
    let id = res.id();
    let got = app.get(&format!("/inventories/{inv}/items/{id}"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(got["name"], "Drill");
    assert_eq!(got["path"], json!([]));
}

#[sqlx::test]
async fn defaults_and_validation(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({ "name": "Minimal" })).await.expect(StatusCode::CREATED).json();
    assert_eq!(item["description"], "");
    assert_eq!(item["quantity"], 1);
    assert_eq!(item["tags"], json!([]));
    assert_eq!(item["properties"], json!({}));

    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({
        "name": "", "quantity": -1, "tags": ["", "a\tb"], "properties": { "": "x" }
    })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let fields: Vec<String> = res.json()["error"]["details"].as_array().unwrap().iter().map(|d| d["field"].as_str().unwrap().to_owned()).collect();
    assert!(fields.contains(&"name".to_owned()));
    assert!(fields.contains(&"quantity".to_owned()));
    assert!(fields.iter().any(|f| f.starts_with("tags")));
    assert!(fields.iter().any(|f| f.starts_with("properties")));

    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({ "name": "X", "properties": { "k": 1 } })).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

#[sqlx::test]
async fn nesting_builds_path_and_child_count(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let room = create_item(&app, &s, inv, json!({ "name": "Garage" })).await;
    let shelf = create_item(&app, &s, inv, json!({ "name": "Shelf", "parent_id": room })).await;
    let bin = create_item(&app, &s, inv, json!({ "name": "Bin", "parent_id": shelf })).await;
    let got = app.get(&format!("/inventories/{inv}/items/{bin}"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(got["path"], json!([{ "id": room, "name": "Garage" }, { "id": shelf, "name": "Shelf" }]));
    let room_dto = app.get(&format!("/inventories/{inv}/items/{room}"), &s.token).await.json();
    assert_eq!(room_dto["child_count"], 1);

    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({ "name": "Orphan", "parent_id": Uuid::now_v7() })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");

    let other = create_inventory(&app, &s, "Other").await;
    let res = app.post(&format!("/inventories/{other}/items"), &s.token, json!({ "name": "Cross", "parent_id": room })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn tags_are_unique_per_inventory(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let first = create_item(&app, &s, inv, json!({ "name": "A", "tags": ["nfc1"] })).await;
    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({ "name": "B", "tags": ["nfc1"] })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "tag_taken");
    assert_eq!(res.json()["error"]["details"], json!({ "tag": "nfc1", "item_id": first }));
    let other = create_inventory(&app, &s, "Other").await;
    create_item(&app, &s, other, json!({ "name": "B", "tags": ["nfc1"] })).await;
}

#[sqlx::test]
async fn roles_on_items(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let res = app.post(&format!("/inventories/{inv}/items"), &viewer.token, json!({ "name": "X" })).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    let id = create_item(&app, &s, inv, json!({ "name": "X" })).await;
    app.get(&format!("/inventories/{inv}/items/{id}"), &viewer.token).await.expect(StatusCode::OK);
    let other = create_inventory(&app, &s, "Other").await;
    assert_eq!(app.get(&format!("/inventories/{other}/items/{id}"), &s.token).await.status, StatusCode::NOT_FOUND);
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

    let all = app.get(&format!("/inventories/{inv}/items"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(all["items"].as_array().unwrap().len(), 7);
    assert!(all["next_cursor"].is_null());

    let root = app.get(&format!("/inventories/{inv}/items?parent=root"), &s.token).await.json();
    let names: Vec<&str> = root["items"].as_array().unwrap().iter().map(|i| i["name"].as_str().unwrap()).collect();
    assert_eq!(names, ["Box", "Loose"]);

    let children = app.get(&format!("/inventories/{inv}/items?parent={box_id}"), &s.token).await.json();
    assert_eq!(children["items"].as_array().unwrap().len(), 5);

    let page1 = app.get(&format!("/inventories/{inv}/items?parent={box_id}&limit=2"), &s.token).await.json();
    assert_eq!(page1["items"].as_array().unwrap().len(), 2);
    let cursor = page1["next_cursor"].as_str().unwrap().to_owned();
    assert_eq!(cursor, ids[1].to_string());
    let page2 = app.get(&format!("/inventories/{inv}/items?parent={box_id}&limit=2&cursor={cursor}"), &s.token).await.json();
    assert_eq!(page2["items"][0]["id"], ids[2].to_string());
    let page3 = app.get(&format!("/inventories/{inv}/items?parent={box_id}&limit=2&cursor={}", page2["next_cursor"].as_str().unwrap()), &s.token).await.json();
    assert_eq!(page3["items"].as_array().unwrap().len(), 1);
    assert!(page3["next_cursor"].is_null());

    let q = app.get(&format!("/inventories/{inv}/items?q=CABLE"), &s.token).await.json();
    assert_eq!(q["items"].as_array().unwrap().len(), 5);
    let q = app.get(&format!("/inventories/{inv}/items?q=%25%20off_"), &s.token).await.json();
    assert_eq!(q["items"].as_array().unwrap().len(), 1, "escaped % and _ must match literally");
    let q = app.get(&format!("/inventories/{inv}/items?q=off%25"), &s.token).await.json();
    assert_eq!(q["items"].as_array().unwrap().len(), 0);

    assert_eq!(app.get(&format!("/inventories/{inv}/items?limit=0"), &s.token).await.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(app.get(&format!("/inventories/{inv}/items?limit=1001"), &s.token).await.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(app.get(&format!("/inventories/{inv}/items?parent=nope"), &s.token).await.status, StatusCode::BAD_REQUEST);
    let _ = loose;
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test items`
Expected: 404s.

- [ ] **Step 3: Model**

Create `api/src/items/model.rs`:

```rust
use serde::{Deserialize, Serialize};
use sqlx::types::Json;
use std::collections::BTreeMap;
use time::OffsetDateTime;
use uuid::Uuid;

/// One row of `items_view`.
pub struct ItemRow {
    pub id: Uuid,
    pub inventory_id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub properties: Json<BTreeMap<String, String>>,
    pub deleted_at: Option<OffsetDateTime>,
    pub deletion_id: Option<Uuid>,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub tags: Vec<String>,
    pub child_count: i64,
    pub image_mime: Option<String>,
    pub image_size: Option<i32>,
    pub image_width: Option<i32>,
    pub image_height: Option<i32>,
    pub image_updated_at: Option<OffsetDateTime>,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ImageInfo {
    pub url: String,
    pub thumb_url: String,
    pub mime: String,
    pub size: i32,
    pub width: i32,
    pub height: i32,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ItemDto {
    pub id: Uuid,
    pub inventory_id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub tags: Vec<String>,
    pub properties: BTreeMap<String, String>,
    pub image: Option<ImageInfo>,
    pub child_count: i64,
    #[serde(with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

impl From<ItemRow> for ItemDto {
    fn from(r: ItemRow) -> Self {
        let image = match (r.image_mime, r.image_size, r.image_width, r.image_height, r.image_updated_at) {
            (Some(mime), Some(size), Some(width), Some(height), Some(updated_at)) => {
                let base = format!("/api/v1/inventories/{}/items/{}/image?v={}", r.inventory_id, r.id, updated_at.unix_timestamp());
                Some(ImageInfo { thumb_url: format!("{base}&size=thumb"), url: base, mime, size, width, height, updated_at })
            }
            _ => None,
        };
        ItemDto {
            id: r.id,
            inventory_id: r.inventory_id,
            parent_id: r.parent_id,
            name: r.name,
            description: r.description,
            quantity: r.quantity,
            tags: r.tags,
            properties: r.properties.0,
            image,
            child_count: r.child_count,
            deleted_at: r.deleted_at,
            created_at: r.created_at,
            updated_at: r.updated_at,
        }
    }
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PathEntry {
    pub id: Uuid,
    pub name: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ItemDetail {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ItemsPage {
    pub items: Vec<ItemDto>,
    pub next_cursor: Option<Uuid>,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateItem {
    pub name: String,
    pub description: Option<String>,
    pub quantity: Option<i32>,
    pub parent_id: Option<Uuid>,
    pub tags: Option<Vec<String>>,
    pub properties: Option<BTreeMap<String, String>>,
}

#[derive(Deserialize)]
pub struct ItemPath {
    pub inv: Uuid,
    pub id: Uuid,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
pub struct ListQuery {
    /// `root`, an item id, or omitted for every live item.
    pub parent: Option<String>,
    /// Case-insensitive substring of name or description.
    pub q: Option<String>,
    /// 1 to 1000, default 100.
    pub limit: Option<i64>,
    /// Id of the last item of the previous page.
    pub cursor: Option<Uuid>,
}
```

- [ ] **Step 4: Queries, tree, tags**

Create `api/src/items/queries.rs`:

```rust
use sqlx::PgExecutor;
use sqlx::types::Json;
use std::collections::BTreeMap;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::items::model::{ItemDto, ItemRow};
use crate::validate::Validator;

pub async fn get_item(exec: impl PgExecutor<'_>, inventory_id: Uuid, item_id: Uuid, include_trashed: bool) -> AppResult<ItemDto> {
    sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", inventory_id as "inventory_id!", parent_id, name as "name!", description as "description!",
                  quantity as "quantity!", properties as "properties!: Json<BTreeMap<String, String>>",
                  deleted_at, deletion_id, created_at as "created_at!", updated_at as "updated_at!",
                  tags as "tags!", child_count as "child_count!",
                  image_mime, image_size, image_width, image_height, image_updated_at
           from items_view where inventory_id = $1 and id = $2 and ($3 or deleted_at is null)"#,
        inventory_id,
        item_id,
        include_trashed
    )
    .fetch_optional(exec)
    .await?
    .map(ItemDto::from)
    .ok_or(AppError::NotFound("item"))
}

/// 422 on `parent_id` unless it names a live item of this inventory.
pub async fn ensure_live_parent(exec: impl PgExecutor<'_>, inventory_id: Uuid, parent_id: Uuid) -> AppResult<()> {
    let ok = sqlx::query_scalar!(
        r#"select exists(select 1 from items where id = $2 and inventory_id = $1 and deleted_at is null) as "ok!""#,
        inventory_id,
        parent_id
    )
    .fetch_one(exec)
    .await?;
    if ok { Ok(()) } else { Err(AppError::field("parent_id", "must be a live item in this inventory")) }
}

/// Serialises writers of one inventory for the rest of the transaction: tag uniqueness checks
/// and tree moves race otherwise.
pub async fn lock_inventory(exec: impl PgExecutor<'_>, inventory_id: Uuid) -> AppResult<()> {
    sqlx::query!("select pg_advisory_xact_lock(hashtext($1::text))", inventory_id.to_string())
        .execute(exec)
        .await?;
    Ok(())
}

pub const MAX_PROPERTIES: usize = 100;

pub fn validate_properties(v: &mut Validator, props: BTreeMap<String, String>) -> BTreeMap<String, String> {
    if props.len() > MAX_PROPERTIES {
        v.fail("properties", &format!("must have at most {MAX_PROPERTIES} keys"));
    }
    let mut out = BTreeMap::new();
    for (key, value) in props {
        let k = key.trim().to_owned();
        let n = k.chars().count();
        if !(1..=64).contains(&n) {
            v.fail(&format!("properties.{key}"), "key must be 1 to 64 characters");
            continue;
        }
        if value.chars().count() > 4096 {
            v.fail(&format!("properties.{k}"), "value must be at most 4096 characters");
            continue;
        }
        if out.insert(k.clone(), value).is_some() {
            v.fail(&format!("properties.{k}"), "duplicate key after trimming");
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn properties_trim_keys_and_report_bad_ones() {
        let mut v = Validator::new();
        let input: BTreeMap<String, String> = [(" a ", "1"), ("", "x"), ("b", "ok")].into_iter().map(|(k, val)| (k.to_owned(), val.to_owned())).collect();
        let out = validate_properties(&mut v, input);
        assert_eq!(out.get("a").map(String::as_str), Some("1"));
        assert_eq!(out.get("b").map(String::as_str), Some("ok"));
        assert!(v.finish().is_err());
    }
}
```

Create `api/src/items/tree.rs`:

```rust
use sqlx::PgExecutor;
use uuid::Uuid;

use crate::error::AppResult;
use crate::items::model::PathEntry;

/// Ancestors of `item_id`, root first, parent last. Empty for a root item.
pub async fn ancestors(exec: impl PgExecutor<'_>, inventory_id: Uuid, item_id: Uuid) -> AppResult<Vec<PathEntry>> {
    let rows = sqlx::query_as!(
        PathEntry,
        r#"with recursive up as (
               select id, parent_id, name, 0 as depth from items where id = $2 and inventory_id = $1
               union all
               select p.id, p.parent_id, p.name, up.depth + 1 from items p join up on p.id = up.parent_id
           )
           select id as "id!", name as "name!" from up where depth > 0 order by depth desc"#,
        inventory_id,
        item_id
    )
    .fetch_all(exec)
    .await?;
    Ok(rows)
}

/// True when `candidate` is `ancestor` itself or somewhere below it.
pub async fn is_descendant(exec: impl PgExecutor<'_>, inventory_id: Uuid, ancestor: Uuid, candidate: Uuid) -> AppResult<bool> {
    let found = sqlx::query_scalar!(
        r#"with recursive down as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join down on c.parent_id = down.id
           )
           select exists(select 1 from down where id = $3) as "found!""#,
        inventory_id,
        ancestor,
        candidate
    )
    .fetch_one(exec)
    .await?;
    Ok(found)
}

/// The closest ancestor that is not trashed, or `None` if every ancestor is trashed or there are none.
pub async fn nearest_live_ancestor(exec: impl PgExecutor<'_>, inventory_id: Uuid, item_id: Uuid) -> AppResult<Option<Uuid>> {
    let id = sqlx::query_scalar!(
        r#"with recursive up as (
               select id, parent_id, deleted_at, 0 as depth from items where id = $2 and inventory_id = $1
               union all
               select p.id, p.parent_id, p.deleted_at, up.depth + 1 from items p join up on p.id = up.parent_id
           )
           select id as "id!" from up where depth > 0 and deleted_at is null order by depth limit 1"#,
        inventory_id,
        item_id
    )
    .fetch_optional(exec)
    .await?;
    Ok(id)
}
```

Create `api/src/items/tags.rs`:

```rust
use sqlx::PgTransaction;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::validate::Validator;

pub const TAG_MAX: usize = 128;

/// Trims, drops duplicates keeping first occurrence, and reports empty, oversized or
/// control-character tags on `tags[i]`.
pub fn validate_tags(v: &mut Validator, tags: &[String]) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for (i, raw) in tags.iter().enumerate() {
        let tag = raw.trim().to_owned();
        let n = tag.chars().count();
        if n == 0 || n > TAG_MAX {
            v.fail(&format!("tags[{i}]"), &format!("must be 1 to {TAG_MAX} characters"));
            continue;
        }
        if tag.chars().any(char::is_control) {
            v.fail(&format!("tags[{i}]"), "must not contain control characters");
            continue;
        }
        if !out.contains(&tag) {
            out.push(tag);
        }
    }
    out
}

/// Replaces the item's tag set. Errors with `TagTaken` naming the holder if any tag belongs to
/// another item of the inventory, trashed or not. Callers hold `lock_inventory` so this cannot race.
pub async fn replace_tags(tx: &mut PgTransaction<'_>, inventory_id: Uuid, item_id: Uuid, tags: &[String]) -> AppResult<()> {
    if let Some(conflict) = sqlx::query!(
        "select tag, item_id from item_tags where inventory_id = $1 and tag = any($2) and item_id <> $3 order by tag limit 1",
        inventory_id,
        tags,
        item_id
    )
    .fetch_optional(&mut **tx)
    .await?
    {
        return Err(AppError::TagTaken { tag: conflict.tag, item_id: conflict.item_id });
    }
    sqlx::query!("delete from item_tags where item_id = $1", item_id).execute(&mut **tx).await?;
    sqlx::query!(
        "insert into item_tags (inventory_id, tag, item_id) select $1, unnest($2::text[]), $3",
        inventory_id,
        tags,
        item_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn trims_dedupes_and_reports() {
        let mut v = Validator::new();
        let out = validate_tags(&mut v, &[" a ".into(), "a".into(), "".into(), "b\nc".into(), "x".repeat(129)]);
        assert_eq!(out, vec!["a".to_owned()]);
        let crate::error::AppError::Validation(errs) = v.finish().unwrap_err() else { panic!() };
        let fields: Vec<&str> = errs.iter().map(|e| e.field.as_str()).collect();
        assert_eq!(fields, ["tags[2]", "tags[3]", "tags[4]"]);
    }
}
```

- [ ] **Step 5: Handlers and routes**

Create `api/src/items/handlers.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppQuery, AppResult};
use crate::inventories::extract::{Editor, Member, Viewer};
use crate::items::model::*;
use crate::items::{queries, tags, tree};
use crate::validate::Validator;
use sqlx::types::Json as SqlJson;
use std::collections::BTreeMap;

#[utoipa::path(post, path = "/inventories/{inv}/items", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = CreateItem,
    responses((status = 201, body = ItemDto), (status = 409, body = crate::error::ErrorBody), (status = 422, body = crate::error::ErrorBody)))]
pub async fn create_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<CreateItem>,
) -> AppResult<(StatusCode, Json<ItemDto>)> {
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 200);
    let description = v.long_text("description", req.description.as_deref().unwrap_or(""), 10_000);
    let quantity = req.quantity.unwrap_or(1);
    v.range_i32("quantity", quantity, 0, 1_000_000);
    let tag_list = tags::validate_tags(&mut v, req.tags.as_deref().unwrap_or(&[]));
    let properties = queries::validate_properties(&mut v, req.properties.unwrap_or_default());
    v.finish()?;

    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut *tx, m.inventory_id).await?;
    if let Some(parent) = req.parent_id {
        queries::ensure_live_parent(&mut *tx, m.inventory_id, parent).await?;
    }
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into items (id, inventory_id, parent_id, name, description, quantity, properties) values ($1, $2, $3, $4, $5, $6, $7)",
        id,
        m.inventory_id,
        req.parent_id,
        name,
        description,
        quantity,
        SqlJson(properties) as SqlJson<BTreeMap<String, String>>
    )
    .execute(&mut *tx)
    .await?;
    tags::replace_tags(&mut tx, m.inventory_id, id, &tag_list).await?;
    let item = queries::get_item(&mut *tx, m.inventory_id, id, false).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(item)))
}

#[utoipa::path(get, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, body = ItemDetail), (status = 404, body = crate::error::ErrorBody)))]
pub async fn get_item(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<Json<ItemDetail>> {
    let item = queries::get_item(&state.pool, m.inventory_id, p.id, false).await?;
    let path = tree::ancestors(&state.pool, m.inventory_id, p.id).await?;
    Ok(Json(ItemDetail { item, path }))
}

fn escape_like(q: &str) -> String {
    let escaped = q.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_");
    format!("%{escaped}%")
}

#[utoipa::path(get, path = "/inventories/{inv}/items", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ListQuery),
    responses((status = 200, body = ItemsPage), (status = 422, body = crate::error::ErrorBody)))]
pub async fn list_items(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<ListQuery>,
) -> AppResult<Json<ItemsPage>> {
    let limit = q.limit.unwrap_or(100);
    if !(1..=1000).contains(&limit) {
        return Err(AppError::field("limit", "must be between 1 and 1000"));
    }
    let (root_only, parent) = match q.parent.as_deref() {
        None => (false, None),
        Some("root") => (true, None),
        Some(raw) => match Uuid::parse_str(raw) {
            Ok(id) => (false, Some(id)),
            Err(_) => return Err(AppError::BadRequest("parent must be 'root' or an item id".into())),
        },
    };
    let pattern = q.q.as_deref().map(str::trim).filter(|s| !s.is_empty()).map(escape_like);

    let rows = sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", inventory_id as "inventory_id!", parent_id, name as "name!", description as "description!",
                  quantity as "quantity!", properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  deleted_at, deletion_id, created_at as "created_at!", updated_at as "updated_at!",
                  tags as "tags!", child_count as "child_count!",
                  image_mime, image_size, image_width, image_height, image_updated_at
           from items_view
           where inventory_id = $1 and deleted_at is null
             and (not $2 or parent_id is null)
             and ($3::uuid is null or parent_id = $3)
             and ($4::text is null or name ilike $4 escape '\' or description ilike $4 escape '\')
             and ($5::uuid is null or id > $5)
           order by id
           limit $6"#,
        m.inventory_id,
        root_only,
        parent,
        pattern,
        q.cursor,
        limit + 1
    )
    .fetch_all(&state.pool)
    .await?;

    let mut items: Vec<ItemDto> = rows.into_iter().map(ItemDto::from).collect();
    let next_cursor = if items.len() as i64 > limit {
        items.truncate(limit as usize);
        items.last().map(|i| i.id)
    } else {
        None
    };
    Ok(Json(ItemsPage { items, next_cursor }))
}

#[cfg(test)]
mod tests {
    use super::escape_like;

    #[test]
    fn like_escaping() {
        assert_eq!(escape_like("50% off_sale\\"), "%50\\% off\\_sale\\\\%");
    }
}
```

Create `api/src/items/mod.rs`:

```rust
pub mod handlers;
pub mod model;
pub mod queries;
pub mod tags;
pub mod tree;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::list_items, handlers::create_item))
        .routes(routes!(handlers::get_item))
}
```

In `api/src/lib.rs` add `pub mod items;` and `.merge(items::routes())` in `api_routes`.

- [ ] **Step 6: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all pass. If sqlx complains about the `not $2` parameter type, write it as `($2::bool is false or parent_id is null)`.

- [ ] **Step 7: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): items with tags, properties, nesting, listing and search"
```
