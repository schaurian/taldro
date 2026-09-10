# Task 7: Partial update, moves, cycle detection

**Files:**
- Modify: `api/src/items/model.rs` (`Patch<T>`, `UpdateItem`), `api/src/items/handlers.rs` (`update_item`), `api/src/items/mod.rs` (route)
- Test: `api/tests/update.rs`

**Interfaces:**
- Consumes: `queries::{get_item, ensure_live_parent, lock_inventory, validate_properties}`, `tree::is_descendant`, `tags::{validate_tags, replace_tags}`, `Member<Editor>`, `ItemPath`.
- Produces: `Patch<T>`, `UpdateItem`. Route `PATCH /inventories/{inv}/items/{id}`. Task 10 adds the `image` field to `UpdateItem`.

- [ ] **Step 1: Failing tests**

Create `api/tests/update.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn patch_is_partial_and_replaces_sets_wholesale(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({
        "name": "Drill", "description": "old", "quantity": 1, "tags": ["a", "b"], "properties": { "k1": "v1", "k2": "v2" }
    })).await;
    let path = format!("/inventories/{inv}/items/{id}");

    let item = app.patch(&path, &s.token, json!({ "quantity": 3 })).await.expect(StatusCode::OK).json();
    assert_eq!(item["name"], "Drill");
    assert_eq!(item["description"], "old");
    assert_eq!(item["quantity"], 3);
    assert_eq!(item["tags"], json!(["a", "b"]));

    let item = app.patch(&path, &s.token, json!({ "tags": ["c"], "properties": { "k3": "v3" } })).await.expect(StatusCode::OK).json();
    assert_eq!(item["tags"], json!(["c"]));
    assert_eq!(item["properties"], json!({ "k3": "v3" }));

    let item = app.patch(&path, &s.token, json!({ "tags": [], "properties": {} })).await.expect(StatusCode::OK).json();
    assert_eq!(item["tags"], json!([]));
    assert_eq!(item["properties"], json!({}));
    assert!(item["updated_at"].as_str().unwrap() >= item["created_at"].as_str().unwrap());
}

#[sqlx::test]
async fn null_is_rejected_for_required_fields(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "X" })).await;
    let path = format!("/inventories/{inv}/items/{id}");
    for field in ["name", "description", "quantity", "tags", "properties"] {
        let res = app.patch(&path, &s.token, json!({ field: null })).await;
        assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY, "{field}");
        assert_eq!(res.json()["error"]["details"][0]["field"], field);
    }
    let res = app.patch(&path, &s.token, json!({ "name": "" })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    app.patch(&path, &s.token, json!({})).await.expect(StatusCode::OK);
}

#[sqlx::test]
async fn moves_reparent_and_null_moves_to_root(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let a = create_item(&app, &s, inv, json!({ "name": "A" })).await;
    let b = create_item(&app, &s, inv, json!({ "name": "B" })).await;
    let c = create_item(&app, &s, inv, json!({ "name": "C", "parent_id": a })).await;

    let item = app.patch(&format!("/inventories/{inv}/items/{c}"), &s.token, json!({ "parent_id": b })).await.expect(StatusCode::OK).json();
    assert_eq!(item["parent_id"], b.to_string());
    let detail = app.get(&format!("/inventories/{inv}/items/{c}"), &s.token).await.json();
    assert_eq!(detail["path"][0]["id"], b.to_string());

    let item = app.patch(&format!("/inventories/{inv}/items/{c}"), &s.token, json!({ "parent_id": null })).await.expect(StatusCode::OK).json();
    assert!(item["parent_id"].is_null());

    let res = app.patch(&format!("/inventories/{inv}/items/{c}"), &s.token, json!({ "parent_id": uuid::Uuid::now_v7() })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "parent_id");
}

#[sqlx::test]
async fn cycles_are_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let a = create_item(&app, &s, inv, json!({ "name": "A" })).await;
    let b = create_item(&app, &s, inv, json!({ "name": "B", "parent_id": a })).await;
    let c = create_item(&app, &s, inv, json!({ "name": "C", "parent_id": b })).await;

    for target in [a, c] {
        let res = app.patch(&format!("/inventories/{inv}/items/{a}"), &s.token, json!({ "parent_id": target })).await;
        assert_eq!(res.status, StatusCode::CONFLICT, "moving A under {target}");
        assert_eq!(res.code(), "cycle");
    }
    // moving B under C (its own child) is also a cycle
    let res = app.patch(&format!("/inventories/{inv}/items/{b}"), &s.token, json!({ "parent_id": c })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    // moving C under A (its grandparent) is fine
    app.patch(&format!("/inventories/{inv}/items/{c}"), &s.token, json!({ "parent_id": a })).await.expect(StatusCode::OK);
}

#[sqlx::test]
async fn tag_replacement_reports_the_holder(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let holder = create_item(&app, &s, inv, json!({ "name": "H", "tags": ["taken"] })).await;
    let other = create_item(&app, &s, inv, json!({ "name": "O" })).await;
    let res = app.patch(&format!("/inventories/{inv}/items/{other}"), &s.token, json!({ "tags": ["free", "taken"] })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.json()["error"]["details"]["item_id"], holder.to_string());
    assert_eq!(res.json()["error"]["details"]["tag"], "taken");
    // nothing was written
    let item = app.get(&format!("/inventories/{inv}/items/{other}"), &s.token).await.json();
    assert_eq!(item["tags"], json!([]));
    // re-sending an item's own tags is not a conflict
    app.patch(&format!("/inventories/{inv}/items/{holder}"), &s.token, json!({ "tags": ["taken", "new"] })).await.expect(StatusCode::OK);

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    assert_eq!(app.patch(&format!("/inventories/{inv}/items/{other}"), &viewer.token, json!({ "name": "x" })).await.status, StatusCode::FORBIDDEN);
    assert_eq!(app.patch(&format!("/inventories/{inv}/items/{}", uuid::Uuid::now_v7()), &s.token, json!({ "name": "x" })).await.status, StatusCode::NOT_FOUND);
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test update`
Expected: 405 or 404 for PATCH.

- [ ] **Step 3: Patch type and update DTO**

Append to `api/src/items/model.rs`:

```rust
/// Distinguishes an absent JSON field from an explicit `null`. Use with `#[serde(default)]`.
#[derive(Debug, Clone, Default)]
pub enum Patch<T> {
    #[default]
    Absent,
    Null,
    Value(T),
}

impl<'de, T: Deserialize<'de>> Deserialize<'de> for Patch<T> {
    fn deserialize<D: serde::Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        Option::<T>::deserialize(d).map(|o| match o {
            Some(v) => Patch::Value(v),
            None => Patch::Null,
        })
    }
}

impl<T> Patch<T> {
    /// `Absent` → `Ok(None)`, `Null` → validation error on `field`, `Value(v)` → `Ok(Some(v))`.
    pub fn required(self, v: &mut crate::validate::Validator, field: &str) -> Option<T> {
        match self {
            Patch::Absent => None,
            Patch::Null => {
                v.fail(field, "must not be null");
                None
            }
            Patch::Value(x) => Some(x),
        }
    }
}

#[derive(Debug, Default, Deserialize, utoipa::ToSchema)]
pub struct UpdateItem {
    #[serde(default)]
    #[schema(value_type = Option<String>)]
    pub name: Patch<String>,
    #[serde(default)]
    #[schema(value_type = Option<String>)]
    pub description: Patch<String>,
    #[serde(default)]
    #[schema(value_type = Option<i32>)]
    pub quantity: Patch<i32>,
    /// `null` moves the item to the root.
    #[serde(default)]
    #[schema(value_type = Option<Uuid>, nullable)]
    pub parent_id: Patch<Uuid>,
    #[serde(default)]
    #[schema(value_type = Option<Vec<String>>)]
    pub tags: Patch<Vec<String>>,
    #[serde(default)]
    #[schema(value_type = Option<BTreeMap<String, String>>)]
    pub properties: Patch<BTreeMap<String, String>>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn patch_distinguishes_absent_null_and_value() {
        let u: UpdateItem = serde_json::from_str(r#"{"name": null, "quantity": 2}"#).unwrap();
        assert!(matches!(u.name, Patch::Null));
        assert!(matches!(u.quantity, Patch::Value(2)));
        assert!(matches!(u.description, Patch::Absent));
    }
}
```

- [ ] **Step 4: Update handler**

Append to `api/src/items/handlers.rs`:

```rust
#[utoipa::path(patch, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), request_body = UpdateItem,
    responses((status = 200, body = ItemDto), (status = 404, body = crate::error::ErrorBody),
              (status = 409, body = crate::error::ErrorBody), (status = 422, body = crate::error::ErrorBody)))]
pub async fn update_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
    AppJson(req): AppJson<UpdateItem>,
) -> AppResult<Json<ItemDto>> {
    let mut v = Validator::new();
    let name = req.name.required(&mut v, "name").map(|s| v.text("name", &s, 1, 200));
    let description = req.description.required(&mut v, "description").map(|s| v.long_text("description", &s, 10_000));
    let quantity = req.quantity.required(&mut v, "quantity");
    if let Some(q) = quantity {
        v.range_i32("quantity", q, 0, 1_000_000);
    }
    let tag_list = req.tags.required(&mut v, "tags").map(|t| tags::validate_tags(&mut v, &t));
    let properties = req.properties.required(&mut v, "properties").map(|p| queries::validate_properties(&mut v, p));
    let parent: Option<Option<Uuid>> = match req.parent_id {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(id) => Some(Some(id)),
    };
    v.finish()?;

    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut *tx, m.inventory_id).await?;
    queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    if let Some(Some(new_parent)) = parent {
        queries::ensure_live_parent(&mut *tx, m.inventory_id, new_parent).await?;
        if tree::is_descendant(&mut *tx, m.inventory_id, p.id, new_parent).await? {
            return Err(AppError::Cycle);
        }
    }
    let properties_json = properties.map(SqlJson);
    sqlx::query!(
        r#"update items
           set name = coalesce($3, name),
               description = coalesce($4, description),
               quantity = coalesce($5, quantity),
               properties = coalesce($6, properties),
               parent_id = case when $7 then $8 else parent_id end,
               updated_at = now()
           where inventory_id = $1 and id = $2"#,
        m.inventory_id,
        p.id,
        name,
        description,
        quantity,
        properties_json as Option<SqlJson<BTreeMap<String, String>>>,
        parent.is_some(),
        parent.flatten()
    )
    .execute(&mut *tx)
    .await?;
    if let Some(t) = tag_list {
        tags::replace_tags(&mut tx, m.inventory_id, p.id, &t).await?;
    }
    let item = queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    tx.commit().await?;
    Ok(Json(item))
}
```

Update the route line in `api/src/items/mod.rs`:

```rust
        .routes(routes!(handlers::get_item, handlers::update_item))
```

- [ ] **Step 5: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all pass. If sqlx rejects the `case when $7 then $8` typing, cast: `case when $7::bool then $8::uuid else parent_id end`.

- [ ] **Step 6: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): partial item updates with moves and cycle detection"
```
