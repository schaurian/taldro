# Task 9: Tag lookup

**Files:**
- Create: `api/src/items/lookup.rs`
- Modify: `api/src/items/mod.rs` (routes), `api/src/lib.rs` (cross-inventory route lives under `/lookup`, merged from `items::user_routes()`)
- Test: `api/tests/lookup.rs`

**Interfaces:**
- Consumes: `queries::get_item`, `model::summary`, `CurrentUser`, `Member<Viewer>`.
- Produces: `LookupMatch`, `LookupResponse`. Routes: `GET /inventories/{inv}/lookup/{tag}`, `GET /lookup/{tag}`.

- [ ] **Step 1: Failing tests**

Create `api/tests/lookup.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn per_inventory_lookup_finds_live_and_trashed_items(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Drill", "tags": ["04a1b2c3", "qr:https://x/y?z=1"] })).await;

    let found = app.get(&format!("/inventories/{inv}/lookup/04a1b2c3"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(found["id"], id.to_string());
    assert!(found["deleted_at"].is_null());

    let encoded = "qr%3Ahttps%3A%2F%2Fx%2Fy%3Fz%3D1";
    let found = app.get(&format!("/inventories/{inv}/lookup/{encoded}"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(found["id"], id.to_string());

    let res = app.get(&format!("/inventories/{inv}/lookup/unknown"), &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "tag");

    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    let found = app.get(&format!("/inventories/{inv}/lookup/04a1b2c3"), &s.token).await.expect(StatusCode::OK).json();
    assert!(found["deleted_at"].is_string(), "trashed items are returned so the app can offer restore");

    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    app.get(&format!("/inventories/{inv}/lookup/04a1b2c3"), &viewer.token).await.expect(StatusCode::OK);
}

#[sqlx::test]
async fn cross_inventory_lookup_searches_all_memberships(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let home = s.inventory_id;
    let garage = create_inventory(&app, &s, "Garage").await;
    let foreign = {
        let other_owner_inv = create_inventory(&app, &s, "Foreign").await;
        let stranger = direct_member(&pool, other_owner_inv, "x@example.com", "owner").await;
        app.delete(&format!("/inventories/{other_owner_inv}/members/{}", s.user_id), &stranger.token).await.expect(StatusCode::NO_CONTENT);
        (other_owner_inv, stranger)
    };
    let a = create_item(&app, &s, home, json!({ "name": "A", "tags": ["shared"] })).await;
    let b = create_item(&app, &s, garage, json!({ "name": "B", "tags": ["shared"] })).await;
    create_item(&app, &foreign.1, foreign.0, json!({ "name": "C", "tags": ["shared"] })).await;

    let res = app.get("/lookup/shared", &s.token).await.expect(StatusCode::OK).json();
    let matches = res["matches"].as_array().unwrap();
    assert_eq!(matches.len(), 2, "the foreign inventory must not appear");
    let ids: Vec<&str> = matches.iter().map(|m| m["item"]["id"].as_str().unwrap()).collect();
    assert!(ids.contains(&a.to_string().as_str()));
    assert!(ids.contains(&b.to_string().as_str()));
    let inv_names: Vec<&str> = matches.iter().map(|m| m["inventory"]["name"].as_str().unwrap()).collect();
    assert!(inv_names.contains(&"Home") && inv_names.contains(&"Garage"));

    let res = app.get("/lookup/nothing", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(res["matches"].as_array().unwrap().len(), 0);
    assert_eq!(app.req("GET", "/api/v1/lookup/shared", None, None).await.status, StatusCode::UNAUTHORIZED);
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test lookup`
Expected: 404s.

- [ ] **Step 3: Lookup module**

Create `api/src/items/lookup.rs`:

```rust
use axum::extract::State;
use axum::Json;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppPath, AppResult};
use crate::inventories::extract::{Member, Viewer};
use crate::inventories::model::{InventorySummary, summary};
use crate::items::model::ItemDto;
use crate::items::queries;

#[derive(Deserialize)]
pub struct TagPath {
    pub tag: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LookupMatch {
    pub inventory: InventorySummary,
    pub item: ItemDto,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LookupResponse {
    pub matches: Vec<LookupMatch>,
}

/// Item holding `tag` in this inventory, trashed or not. Clients percent-encode the tag.
#[utoipa::path(get, path = "/inventories/{inv}/lookup/{tag}", tag = "lookup", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("tag" = String, Path)),
    responses((status = 200, body = ItemDto), (status = 404, body = crate::error::ErrorBody)))]
pub async fn lookup_in_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<TagPath>,
) -> AppResult<Json<ItemDto>> {
    let item_id = sqlx::query_scalar!(
        "select item_id from item_tags where inventory_id = $1 and tag = $2",
        m.inventory_id,
        p.tag.trim()
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("tag"))?;
    Ok(Json(queries::get_item(&state.pool, m.inventory_id, item_id, true).await?))
}

/// Every item holding `tag` across the caller's inventories. An empty list is a 200.
#[utoipa::path(get, path = "/lookup/{tag}", tag = "lookup", security(("bearer" = [])),
    params(("tag" = String, Path)), responses((status = 200, body = LookupResponse)))]
pub async fn lookup_everywhere(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<TagPath>,
) -> AppResult<Json<LookupResponse>> {
    let hits = sqlx::query!(
        r#"select t.inventory_id, t.item_id from item_tags t
           join memberships m on m.inventory_id = t.inventory_id and m.user_id = $1
           where t.tag = $2 order by t.inventory_id"#,
        current.id,
        p.tag.trim()
    )
    .fetch_all(&state.pool)
    .await?;
    let mut matches = Vec::with_capacity(hits.len());
    for hit in hits {
        let inventory = summary(&state.pool, hit.inventory_id, current.id).await?;
        let item = queries::get_item(&state.pool, hit.inventory_id, hit.item_id, true).await?;
        matches.push(LookupMatch { inventory, item });
    }
    Ok(Json(LookupResponse { matches }))
}
```

Update `api/src/items/mod.rs`: add `pub mod lookup;`, add `.routes(routes!(lookup::lookup_in_inventory))` to `routes()`, and add:

```rust
/// Routes that are not scoped to one inventory.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(lookup::lookup_everywhere))
}
```

In `api/src/lib.rs` `api_routes()` add `.merge(items::user_routes())`.

- [ ] **Step 4: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all pass. If the percent-encoded tag test fails with 404, check that axum decoded `%2F` into `/` and matched a single segment; if it did not, register the route as `/inventories/{inv}/lookup/{*tag}` and strip a leading slash in the handler.

- [ ] **Step 5: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): tag lookup per inventory and across memberships"
```
