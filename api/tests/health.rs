use axum::body::Body;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;

fn app() -> axum::Router {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url).unwrap();
    router(AppState::new(pool, config).expect("a state without mail"))
}

async fn json(res: axum::response::Response) -> serde_json::Value {
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    serde_json::from_slice(&bytes).unwrap()
}

#[tokio::test]
async fn healthz_returns_ok() {
    let res = app()
        .oneshot(Request::get("/healthz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ok");
}

#[tokio::test]
async fn unknown_route_is_json_not_found_carrying_the_request_id() {
    let res = app()
        .oneshot(
            Request::get("/nope")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(res.headers()["x-request-id"], "abc-123");
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "not_found");
    assert_eq!(body["error"]["request_id"], "abc-123");
    assert_eq!(body["error"]["details"]["resource"], "route");
}

#[tokio::test]
async fn request_id_is_generated_when_absent() {
    let res = app()
        .oneshot(Request::get("/nope").body(Body::empty()).unwrap())
        .await
        .unwrap();
    let id = res.headers()["x-request-id"].to_str().unwrap().to_owned();
    assert!(uuid::Uuid::parse_str(&id).is_ok(), "{id}");
    assert_eq!(json(res).await["error"]["request_id"], id);
}

#[tokio::test]
async fn wrong_method_is_json_not_found_carrying_the_request_id() {
    let res = app()
        .oneshot(
            Request::post("/healthz")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(res.headers()["x-request-id"], "abc-123");
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "not_found");
    assert_eq!(body["error"]["message"], "route not found");
    assert_eq!(body["error"]["details"]["resource"], "route");
    assert_eq!(body["error"]["request_id"], "abc-123");
}

/// A layer below `error_finalizer` answers with a bare status and an empty body: the body limit
/// and the timeout of Task 12 both do. Those failures get the shared error body too.
#[tokio::test]
async fn a_bare_failure_from_a_layer_gets_the_shared_error_body() {
    let app = axum::Router::new()
        .route(
            "/bare",
            axum::routing::get(|| async { StatusCode::PAYLOAD_TOO_LARGE }),
        )
        .layer(axum::middleware::from_fn(taldro::error::error_finalizer));
    let res = app
        .oneshot(
            Request::get("/bare")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::PAYLOAD_TOO_LARGE);
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "payload_too_large");
    assert_eq!(body["error"]["message"], "payload too large");
    assert!(body["error"]["details"].is_null());
    assert_eq!(body["error"]["request_id"], "abc-123");
}

/// A failure that brought its own body keeps it; only bare statuses are filled in.
#[tokio::test]
async fn a_failure_that_carries_a_body_is_left_alone() {
    let app = axum::Router::new()
        .route(
            "/custom",
            axum::routing::get(|| async { (StatusCode::NOT_FOUND, "custom") }),
        )
        .layer(axum::middleware::from_fn(taldro::error::error_finalizer));
    let res = app
        .oneshot(Request::get("/custom").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    assert_eq!(&bytes[..], b"custom");
}

#[sqlx::test]
async fn readyz_is_ready_with_a_live_database(pool: sqlx::PgPool) {
    let app = router(AppState::new(pool, Config::for_tests()).expect("a state without mail"));
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ready");
}

#[sqlx::test]
async fn readyz_is_unavailable_when_the_pool_is_closed(pool: sqlx::PgPool) {
    let app =
        router(AppState::new(pool.clone(), Config::for_tests()).expect("a state without mail"));
    pool.close().await;
    let res = app
        .oneshot(Request::get("/readyz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::SERVICE_UNAVAILABLE);
    // Every 503 carries Retry-After, the readiness one included: `error_finalizer` adds it to the
    // status, not to the producers, so no 503 can forget it.
    assert_eq!(res.headers()["retry-after"], "1");
    assert_eq!(json(res).await["error"]["code"], "unavailable");
}

#[sqlx::test]
async fn migrations_create_every_table_and_the_view(pool: sqlx::PgPool) {
    for table in [
        "users",
        "api_tokens",
        "inventories",
        "memberships",
        "invites",
        "items",
        "item_tags",
        "item_images",
        "items_view",
    ] {
        let sql = format!("select count(*) from {table}");
        sqlx::query(sqlx::AssertSqlSafe(sql))
            .execute(&pool)
            .await
            .unwrap_or_else(|e| panic!("{table}: {e}"));
    }
}

const CHECK_VIOLATION: &str = "23514";
const FOREIGN_KEY_VIOLATION: &str = "23503";
const UNIQUE_VIOLATION: &str = "23505";

/// The SQLSTATE of a failed statement, so a constraint is asserted by kind rather than by the
/// wording of a Postgres message.
fn sqlstate(err: &sqlx::Error) -> String {
    err.as_database_error()
        .unwrap_or_else(|| panic!("not a database error: {err}"))
        .code()
        .expect("a database error carries a sqlstate")
        .into_owned()
}

/// The rules the handlers rely on live in the schema, not only in Rust: a bad role, a half-set
/// deletion, a parent from another inventory and a reused tag are all rejected by Postgres.
#[sqlx::test]
async fn the_schema_enforces_its_own_invariants(pool: sqlx::PgPool) {
    let user = uuid::Uuid::now_v7();
    sqlx::query("insert into users (id, email, password_hash, display_name) values ($1, 'a@example.com', 'x', 'A')")
        .bind(user)
        .execute(&pool)
        .await
        .unwrap();
    let (one, two) = (uuid::Uuid::now_v7(), uuid::Uuid::now_v7());
    for (id, name) in [(one, "One"), (two, "Two")] {
        sqlx::query("insert into inventories (id, name) values ($1, $2)")
            .bind(id)
            .bind(name)
            .execute(&pool)
            .await
            .unwrap();
    }

    let err = sqlx::query(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, 'admin')",
    )
    .bind(one)
    .bind(user)
    .execute(&pool)
    .await
    .unwrap_err();
    assert_eq!(sqlstate(&err), CHECK_VIOLATION, "role 'admin': {err}");

    let err = sqlx::query("insert into items (id, inventory_id, name, deleted_at) values ($1, $2, 'Half deleted', now())")
        .bind(uuid::Uuid::now_v7())
        .bind(one)
        .execute(&pool)
        .await
        .unwrap_err();
    assert_eq!(
        sqlstate(&err),
        CHECK_VIOLATION,
        "deleted_at without deletion_id: {err}"
    );

    // And the other direction. `list_trash` counts a deletion's rows with `deleted_at is not
    // null` -- the only spelling the partial index matches -- while reporting `deletion_id`, so a
    // row carrying a deletion id without a deletion timestamp would be silently uncounted. This
    // constraint is what says there can be no such row.
    let err = sqlx::query(
        "insert into items (id, inventory_id, name, deletion_id) values ($1, $2, 'Half restored', $3)",
    )
    .bind(uuid::Uuid::now_v7())
    .bind(one)
    .bind(uuid::Uuid::now_v7())
    .execute(&pool)
    .await
    .unwrap_err();
    assert_eq!(
        sqlstate(&err),
        CHECK_VIOLATION,
        "deletion_id without deleted_at: {err}"
    );

    let elsewhere = uuid::Uuid::now_v7();
    sqlx::query("insert into items (id, inventory_id, name) values ($1, $2, 'Elsewhere')")
        .bind(elsewhere)
        .bind(two)
        .execute(&pool)
        .await
        .unwrap();
    let err = sqlx::query(
        "insert into items (id, inventory_id, parent_id, name) values ($1, $2, $3, 'Child')",
    )
    .bind(uuid::Uuid::now_v7())
    .bind(one)
    .bind(elsewhere)
    .execute(&pool)
    .await
    .unwrap_err();
    assert_eq!(
        sqlstate(&err),
        FOREIGN_KEY_VIOLATION,
        "parent in another inventory: {err}"
    );

    let tagged = uuid::Uuid::now_v7();
    let other = uuid::Uuid::now_v7();
    for id in [tagged, other] {
        sqlx::query("insert into items (id, inventory_id, name) values ($1, $2, 'Tagged')")
            .bind(id)
            .bind(one)
            .execute(&pool)
            .await
            .unwrap();
    }
    sqlx::query("insert into item_tags (inventory_id, tag, item_id) values ($1, 'nfc-1', $2)")
        .bind(one)
        .bind(tagged)
        .execute(&pool)
        .await
        .unwrap();
    let err =
        sqlx::query("insert into item_tags (inventory_id, tag, item_id) values ($1, 'nfc-1', $2)")
            .bind(one)
            .bind(other)
            .execute(&pool)
            .await
            .unwrap_err();
    assert_eq!(
        sqlstate(&err),
        UNIQUE_VIOLATION,
        "the same tag twice in one inventory: {err}"
    );
}

/// `items_view` is what every listing reads: tags come back sorted and the child count counts
/// live children only, so a trashed child does not make a leaf look like a container.
#[sqlx::test]
async fn items_view_sorts_tags_and_counts_only_live_children(pool: sqlx::PgPool) {
    let inventory = uuid::Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'One')")
        .bind(inventory)
        .execute(&pool)
        .await
        .unwrap();
    let parent = uuid::Uuid::now_v7();
    sqlx::query("insert into items (id, inventory_id, name) values ($1, $2, 'Parent')")
        .bind(parent)
        .bind(inventory)
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query(
        "insert into items (id, inventory_id, parent_id, name) values ($1, $2, $3, 'Live')",
    )
    .bind(uuid::Uuid::now_v7())
    .bind(inventory)
    .bind(parent)
    .execute(&pool)
    .await
    .unwrap();
    sqlx::query("insert into items (id, inventory_id, parent_id, name, deleted_at, deletion_id) values ($1, $2, $3, 'Trashed', now(), $4)")
        .bind(uuid::Uuid::now_v7())
        .bind(inventory)
        .bind(parent)
        .bind(uuid::Uuid::now_v7())
        .execute(&pool)
        .await
        .unwrap();
    for tag in ["zulu", "alpha", "mike"] {
        sqlx::query("insert into item_tags (inventory_id, tag, item_id) values ($1, $2, $3)")
            .bind(inventory)
            .bind(tag)
            .bind(parent)
            .execute(&pool)
            .await
            .unwrap();
    }

    let (tags, child_count): (Vec<String>, i64) =
        sqlx::query_as("select tags, child_count from items_view where id = $1")
            .bind(parent)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(tags, ["alpha", "mike", "zulu"]);
    assert_eq!(child_count, 1, "a trashed child must not be counted");
}

/// `items.(parent_id, inventory_id)` is the referencing side of the self-referencing FK that
/// cascades on delete. Postgres indexes only the referenced side, and the RI trigger's lookup
/// sees trashed rows too, so the partial `items_inventory_parent_idx` cannot serve it: without a
/// non-partial index every cascade — purge one, purge all trash, delete an inventory — falls back
/// to a sequential scan of `items`, once per deleted row.
#[sqlx::test]
async fn the_item_parent_cascade_is_backed_by_a_non_partial_index(pool: sqlx::PgPool) {
    let indexed: bool = sqlx::query_scalar(
        "select exists (
           select 1 from pg_index i
           join pg_class t on t.oid = i.indrelid
           where t.relname = 'items'
             and i.indpred is null
             and (select a.attname from pg_attribute a
                    where a.attrelid = t.oid and a.attnum = i.indkey[0]) = 'parent_id'
             and (select a.attname from pg_attribute a
                    where a.attrelid = t.oid and a.attnum = i.indkey[1]) = 'inventory_id'
         )",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert!(
        indexed,
        "items needs a non-partial index leading with (parent_id, inventory_id) so the \
         on delete cascade does not sequentially scan the table"
    );
}
