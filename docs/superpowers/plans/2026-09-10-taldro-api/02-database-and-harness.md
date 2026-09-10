# Task 2: Migration, database module, readiness, test harness

**Files:**
- Create: `api/migrations/0001_init.sql`, `api/src/db.rs`, `api/tests/common/mod.rs`
- Modify: `api/src/lib.rs` (readyz, `pub mod db`), `api/src/main.rs` (connect, migrate, migrate subcommand)
- Test: `api/tests/health.rs` (add readiness tests)

**Interfaces:**
- Consumes: `AppState`, `router`, `Config::for_tests`, `AppError::Unavailable` from Task 1.
- Produces: the full schema and `items_view`; `db::connect(&Config) -> anyhow::Result<PgPool>`, `db::migrate(&PgPool) -> anyhow::Result<()>`, `db::MIGRATOR`; the test harness `App`, `Resp` exactly as in the README.

- [ ] **Step 1: Write the failing readiness test**

Append to `api/tests/health.rs`:

```rust
#[sqlx::test]
async fn readyz_is_ready_with_a_live_database(pool: sqlx::PgPool) {
    let app = router(AppState { pool, config: Arc::new(Config::for_tests()) });
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ready");
}

#[sqlx::test]
async fn readyz_is_unavailable_when_the_pool_is_closed(pool: sqlx::PgPool) {
    let app = router(AppState { pool: pool.clone(), config: Arc::new(Config::for_tests()) });
    pool.close().await;
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(json(res).await["error"]["code"], "unavailable");
}

#[sqlx::test]
async fn migrations_create_every_table_and_the_view(pool: sqlx::PgPool) {
    for table in ["users", "api_tokens", "inventories", "memberships", "invites", "items", "item_tags", "item_images", "items_view"] {
        let sql = format!("select count(*) from {table}");
        sqlx::query(&sql).execute(&pool).await.unwrap_or_else(|e| panic!("{table}: {e}"));
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run from `api/` with `DATABASE_URL` exported: `cargo test --test health`
Expected: `readyz_*` fail with 404 (route missing), `migrations_*` fails with `relation "users" does not exist`.

- [ ] **Step 3: Migration**

Create `api/migrations/0001_init.sql`. This is the spec schema plus the view that every item query reads.

```sql
create table users (
  id            uuid primary key,
  email         text not null,
  password_hash text not null,
  display_name  text not null,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create unique index users_email_key on users (email);

create table api_tokens (
  id           uuid primary key,
  user_id      uuid not null references users (id) on delete cascade,
  token_hash   bytea not null unique,
  name         text not null,
  created_at   timestamptz not null default now(),
  last_used_at timestamptz
);
create index api_tokens_user_idx on api_tokens (user_id);

create table inventories (
  id         uuid primary key,
  name       text not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table memberships (
  inventory_id uuid not null references inventories (id) on delete cascade,
  user_id      uuid not null references users (id) on delete cascade,
  role         text not null check (role in ('owner', 'editor', 'viewer')),
  created_at   timestamptz not null default now(),
  primary key (inventory_id, user_id)
);
create index memberships_user_idx on memberships (user_id);

create table invites (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  code         text not null unique,
  role         text not null check (role in ('owner', 'editor', 'viewer')),
  created_by   uuid not null references users (id) on delete cascade,
  expires_at   timestamptz,
  max_uses     integer check (max_uses > 0),
  uses         integer not null default 0,
  created_at   timestamptz not null default now()
);

create table items (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  parent_id    uuid,
  name         text not null,
  description  text not null default '',
  quantity     integer not null default 1 check (quantity >= 0),
  properties   jsonb not null default '{}'::jsonb,
  deleted_at   timestamptz,
  deletion_id  uuid,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now(),
  unique (id, inventory_id),
  foreign key (parent_id, inventory_id) references items (id, inventory_id) on delete cascade,
  check ((deleted_at is null) = (deletion_id is null))
);
create index items_inventory_parent_idx on items (inventory_id, parent_id) where deleted_at is null;
create index items_parent_idx on items (parent_id, inventory_id);
create index items_inventory_deleted_idx on items (inventory_id, deleted_at) where deleted_at is not null;
create index items_properties_idx on items using gin (properties);

create table item_tags (
  inventory_id uuid not null,
  tag          text not null,
  item_id      uuid not null,
  created_at   timestamptz not null default now(),
  primary key (inventory_id, tag),
  foreign key (item_id, inventory_id) references items (id, inventory_id) on delete cascade
);
create index item_tags_item_idx on item_tags (item_id);

create table item_images (
  item_id    uuid primary key references items (id) on delete cascade,
  mime       text not null,
  bytes      bytea not null,
  thumb      bytea not null,
  size       integer not null,
  width      integer not null,
  height     integer not null,
  updated_at timestamptz not null default now()
);

-- One row per item with everything a listing needs and nothing heavy: tags aggregated,
-- live child count, image metadata but never image bytes.
create view items_view as
select
  i.id, i.inventory_id, i.parent_id, i.name, i.description, i.quantity, i.properties,
  i.deleted_at, i.deletion_id, i.created_at, i.updated_at,
  coalesce((select array_agg(t.tag order by t.tag) from item_tags t where t.item_id = i.id), '{}'::text[]) as tags,
  (select count(*) from items c where c.parent_id = i.id and c.deleted_at is null) as child_count,
  img.mime       as image_mime,
  img.size       as image_size,
  img.width      as image_width,
  img.height     as image_height,
  img.updated_at as image_updated_at
from items i
left join item_images img on img.item_id = i.id;
```

- [ ] **Step 4: Database module**

Create `api/src/db.rs`:

```rust
use anyhow::Context;
use sqlx::postgres::PgPoolOptions;
use sqlx::PgPool;
use std::time::Duration;

use crate::config::Config;

pub static MIGRATOR: sqlx::migrate::Migrator = sqlx::migrate!("./migrations");

pub async fn connect(config: &Config) -> anyhow::Result<PgPool> {
    PgPoolOptions::new()
        .max_connections(config.db_max_connections)
        .acquire_timeout(Duration::from_secs(5))
        .connect(&config.database_url)
        .await
        .context("connecting to the database")
}

pub async fn migrate(pool: &PgPool) -> anyhow::Result<()> {
    MIGRATOR.run(pool).await.context("running migrations")?;
    Ok(())
}
```

- [ ] **Step 5: Readiness route and startup**

In `api/src/lib.rs` add `pub mod db;`, change the router to add `/readyz`, and add the handler:

```rust
// in build(): after .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
```

```rust
use axum::extract::State;
use std::time::Duration;

async fn readyz(State(state): State<AppState>) -> Result<Json<Value>, AppError> {
    let probe = sqlx::query("select 1").execute(&state.pool);
    match tokio::time::timeout(Duration::from_secs(2), probe).await {
        Ok(Ok(_)) => Ok(Json(json!({ "status": "ready" }))),
        Ok(Err(e)) => {
            tracing::warn!(error = %e, "readiness probe failed");
            Err(AppError::Unavailable)
        }
        Err(_) => Err(AppError::Unavailable),
    }
}
```

In `api/src/main.rs` replace the `connect_lazy` line and the `Migrate` arm:

```rust
async fn serve() -> anyhow::Result<()> {
    let config = Config::from_env()?;
    init_tracing(config.log_format);
    let pool = taldro::db::connect(&config).await?;
    taldro::db::migrate(&pool).await?;
    tracing::info!("migrations applied");
    let bind = config.bind;
    let state = AppState { pool, config: Arc::new(config) };
    let listener = tokio::net::TcpListener::bind(bind).await?;
    tracing::info!(%bind, "listening");
    axum::serve(listener, taldro::router(state)).await?;
    Ok(())
}

async fn migrate() -> anyhow::Result<()> {
    let config = Config::from_env()?;
    init_tracing(config.log_format);
    let pool = taldro::db::connect(&config).await?;
    taldro::db::migrate(&pool).await?;
    tracing::info!("migrations applied");
    Ok(())
}
```

and in `main`: `Command::Migrate => migrate().await,`.

- [ ] **Step 6: Test harness**

Create `api/tests/common/mod.rs`. Later tasks append helpers to this file; the `#![allow(dead_code)]` keeps unused helpers from warning in test crates that do not use them.

```rust
#![allow(dead_code)]

use axum::Router;
use axum::body::Body;
use bytes::Bytes;
use http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::Value;
use sqlx::PgPool;
use std::sync::Arc;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;
use uuid::Uuid;

pub struct App {
    pub router: Router,
}

impl App {
    pub fn new(pool: PgPool) -> App {
        App { router: router(AppState { pool, config: Arc::new(Config::for_tests()) }) }
    }

    pub async fn req(&self, method: &str, full_path: &str, token: Option<&str>, body: Option<Value>) -> Resp {
        let mut builder = Request::builder()
            .method(Method::from_bytes(method.as_bytes()).unwrap())
            .uri(full_path);
        if let Some(t) = token {
            builder = builder.header("authorization", format!("Bearer {t}"));
        }
        let request = match body {
            Some(v) => builder
                .header("content-type", "application/json")
                .body(Body::from(serde_json::to_vec(&v).unwrap()))
                .unwrap(),
            None => builder.body(Body::empty()).unwrap(),
        };
        let res = self.router.clone().oneshot(request).await.unwrap();
        let status = res.status();
        let headers = res.headers().clone();
        let body = res.into_body().collect().await.unwrap().to_bytes();
        Resp { status, headers, body }
    }

    pub async fn get(&self, path: &str, token: &str) -> Resp {
        self.req("GET", &format!("/api/v1{path}"), Some(token), None).await
    }
    pub async fn post(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), Some(token), Some(body)).await
    }
    pub async fn post_anon(&self, path: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), None, Some(body)).await
    }
    pub async fn patch(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("PATCH", &format!("/api/v1{path}"), Some(token), Some(body)).await
    }
    pub async fn delete(&self, path: &str, token: &str) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), None).await
    }
    pub async fn delete_with(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), Some(body)).await
    }
}

pub struct Resp {
    pub status: StatusCode,
    pub headers: HeaderMap,
    pub body: Bytes,
}

impl Resp {
    pub fn json(&self) -> Value {
        serde_json::from_slice(&self.body).unwrap_or_else(|e| panic!("not json ({e}): {}", self.text()))
    }
    pub fn code(&self) -> String {
        self.json()["error"]["code"].as_str().unwrap_or("").to_owned()
    }
    pub fn text(&self) -> String {
        String::from_utf8_lossy(&self.body).into_owned()
    }
    pub fn id(&self) -> Uuid {
        Uuid::parse_str(self.json()["id"].as_str().expect("id")).expect("uuid")
    }
    /// Panics with the body if the status differs, so failures show the error document.
    pub fn expect(self, status: StatusCode) -> Resp {
        assert_eq!(self.status, status, "body: {}", self.text());
        self
    }
}

pub struct Session {
    pub token: String,
    pub user_id: Uuid,
    pub inventory_id: Uuid,
}
```

- [ ] **Step 7: Run tests**

Run: `cargo test --test health`
Expected: 6 tests pass, including the three new ones.

- [ ] **Step 8: Migrate subcommand against the compose database**

Run: `cargo run -- migrate`
Expected: log line `migrations applied`, exit code 0. Run it again: same result, nothing re-applied.

- [ ] **Step 9: Prepare offline data, lint, commit**

Run: `cargo sqlx prepare && cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): initial migration, database module, readiness, test harness"
```
