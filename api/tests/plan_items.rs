//! The item limit: one guard in `Member`, a route table, the Free limit and each plan's own.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use taldro::plan::cover;
use taldro::plan::guard::{self, ROUTES};
use taldro::plan::key::Plan;
use taldro::plan::testing::TestSigner;
use time::OffsetDateTime;
use uuid::Uuid;

/// Every inventory-scoped operation the document publishes, other than a read, is in the guard's
/// table, and the table names nothing the document lacks: a new write route is a red test until
/// someone decides what it may do over the limit.
/// Mutation: delete the `update_item` row from `ROUTES` -> this fails naming PATCH …/items/{id}.
#[sqlx::test]
async fn every_inventory_write_in_the_document_is_in_the_route_table(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let mut published = Vec::new();
    for (path, item) in doc["paths"].as_object().unwrap() {
        if !path.starts_with("/api/v1/inventories/{inv}") {
            continue;
        }
        for method in item.as_object().unwrap().keys() {
            if ["post", "put", "patch", "delete"].contains(&method.as_str()) {
                published.push((method.to_uppercase(), path.clone()));
            }
        }
    }
    published.sort();
    let mut table: Vec<(String, String)> = ROUTES
        .iter()
        .map(|(m, p, _)| ((*m).to_owned(), (*p).to_owned()))
        .collect();
    table.sort();
    assert_eq!(published, table);
}

fn limited(n: u32) -> Config {
    let mut config = Config::for_tests();
    config.free_items = n;
    config
}

/// `n` live items straight into the table: what is measured is the guard, not the create route.
async fn fill(pool: &PgPool, inventory_id: Uuid, n: i64) {
    sqlx::query(
        "insert into items (id, inventory_id, name)
         select gen_random_uuid(), $1, 'filler ' || g from generate_series(1, $2) g",
    )
    .bind(inventory_id)
    .bind(n)
    .execute(pool)
    .await
    .unwrap();
}

async fn live(pool: &PgPool, inventory_id: Uuid) -> i64 {
    sqlx::query_scalar("select count(*) from items where inventory_id = $1 and deleted_at is null")
        .bind(inventory_id)
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn some_item(pool: &PgPool, inventory_id: Uuid) -> Uuid {
    sqlx::query_scalar(
        "select id from items where inventory_id = $1 and deleted_at is null order by name limit 1",
    )
    .bind(inventory_id)
    .fetch_one(pool)
    .await
    .unwrap()
}

fn exceeded(res: &Resp) {
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "plan_items_exceeded"
    );
}

/// Creating is refused AT the limit: the third of three lands exactly on it, the fourth is
/// refused with the numbers, and nothing was written.
/// MUST-RUN mutation: `used > u64::from(*limit)` in the `Create | Restore` arm of `check_limits`
/// -> the fourth create answers 201. The guard and the create's own re-count both go through that
/// arm, and nothing else stands between a create and the limit.
#[sqlx::test]
async fn creating_at_the_limit_is_refused_and_the_one_before_lands_on_it(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    for n in 0..3 {
        create_item(&app, &s, s.inventory_id, json!({ "name": format!("n{n}") })).await;
    }
    let res = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "one too many" }),
        )
        .await;
    exceeded(&res);
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_items_exceeded", "limit": 3, "used": 3 })
    );
    assert_eq!(live(&pool, s.inventory_id).await, 3);
}

/// Over the limit every exit stays open -- deleting, the trash, members, invites, export -- and
/// an ordinary write is refused.
/// MUST-RUN mutation: classify `PATCH …/items/{id}` as `Class::Exit` -> the edit answers 200 and
/// `exceeded` fails. The route table is the only source of a route's class.
#[sqlx::test]
async fn over_the_limit_the_exits_stay_open_and_an_edit_is_refused(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    fill(&pool, inv, 5).await;
    let item = some_item(&pool, inv).await;
    exceeded(
        &app.patch(
            &format!("/inventories/{inv}/items/{item}"),
            &s.token,
            json!({ "name": "renamed" }),
        )
        .await,
    );
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    app.patch(
        &format!("/inventories/{inv}/members/{}", editor.user_id),
        &s.token,
        json!({ "role": "viewer" }),
    )
    .await
    .expect(StatusCode::OK);
    app.post(
        &format!("/inventories/{inv}/invites"),
        &s.token,
        json!({ "role": "viewer" }),
    )
    .await
    .expect(StatusCode::CREATED);
    app.get(&format!("/inventories/{inv}/export"), &s.token)
        .await
        .expect(StatusCode::OK);
    app.delete(&format!("/inventories/{inv}/items/{item}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{item}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
}

/// Every route the table calls a creation, a restore or a write is refused over the limit, the
/// draft before any AI action is spent.
/// MUST-RUN mutation: delete the `guard::check` call from `Member::from_request_parts` -> the
/// draft answers 200, the second row. No handler but the create and the restore counts on its own
/// (the create's re-count under the pool lock still refuses the first row, and the restore's runs
/// only after a restore, which is not the second).
#[sqlx::test]
async fn every_create_and_write_route_is_refused_over_the_limit(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.free_items = 3;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    fill(&pool, inv, 5).await;
    let item = some_item(&pool, inv).await;
    let trashed = Uuid::now_v7();
    sqlx::query(
        "insert into items (id, inventory_id, name, deleted_at, deletion_id)
         values ($1, $2, 'trashed', now(), gen_random_uuid())",
    )
    .bind(trashed)
    .bind(inv)
    .execute(&pool)
    .await
    .unwrap();
    let draft = json!({ "image": { "base64": png_base64(), "mime": "image/png" } });
    let rows = [
        (
            "POST",
            format!("/inventories/{inv}/items"),
            json!({ "name": "x" }),
        ),
        ("POST", format!("/inventories/{inv}/ai/draft"), draft),
        (
            "PATCH",
            format!("/inventories/{inv}/items/{item}"),
            json!({ "name": "y" }),
        ),
        (
            "POST",
            format!("/inventories/{inv}/items/{item}/tags/generate"),
            json!({}),
        ),
        (
            "PATCH",
            format!("/inventories/{inv}"),
            json!({ "name": "z" }),
        ),
        (
            "POST",
            format!("/inventories/{inv}/items/{trashed}/restore"),
            json!({}),
        ),
    ];
    for (method, path, body) in rows {
        let res = app
            .req(
                method,
                &format!("/api/v1{path}"),
                Some(&s.token),
                Some(body),
            )
            .await;
        assert_eq!(
            res.status,
            StatusCode::FORBIDDEN,
            "{method} {path}: {}",
            res.text()
        );
        assert_eq!(
            res.json()["error"]["details"]["reason"],
            "plan_items_exceeded",
            "{method} {path}"
        );
    }
    assert_eq!(
        app.ai().calls(),
        0,
        "the draft was refused before the provider was dialled"
    );
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0, "and before an action was reserved");
}

/// Getting back under needs no operator and no restart: delete down to the limit and edits work,
/// one more and creates work. The trash is not counted, so deleting is enough.
/// MUST-RUN mutation: drop `and deleted_at is null` from the capped `Inventories` count in
/// `cover::count_items` -> the edit at the limit stays refused (the two trashed rows still count).
/// The capped count is the guard's only number; the exact one runs only for a refusal's details.
#[sqlx::test]
async fn deleting_gets_an_inventory_back_under_with_no_restart(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    fill(&pool, inv, 5).await;
    for _ in 0..2 {
        let item = some_item(&pool, inv).await;
        app.delete(&format!("/inventories/{inv}/items/{item}"), &s.token)
            .await
            .expect(StatusCode::NO_CONTENT);
    }
    let item = some_item(&pool, inv).await;
    app.patch(
        &format!("/inventories/{inv}/items/{item}"),
        &s.token,
        json!({ "name": "at the limit" }),
    )
    .await
    .expect(StatusCode::OK);
    exceeded(
        &app.post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "no room" }),
        )
        .await,
    );
    app.delete(&format!("/inventories/{inv}/items/{item}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    create_item(&app, &s, inv, json!({ "name": "room again" })).await;
}

/// A plan's limit is its own number over every inventory it covers; another account's Free
/// inventory is untouched by it.
/// Mutation: `item_limits` counts only the inventory written to -> the create in X answers 201.
#[sqlx::test]
async fn a_plan_counts_every_inventory_it_covers(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(limited(3), &signer));
    let a = bootstrap(&app).await;
    let x = a.inventory_id;
    let y = create_inventory(&app, &a, "Y").await;
    let mut claims = signer.claims(Plan::Teams);
    claims.items = 4;
    plan::hold(&pool, &signer, a.user_id, &claims).await;
    fill(&pool, x, 2).await;
    fill(&pool, y, 2).await;
    exceeded(
        &app.post(
            &format!("/inventories/{x}/items"),
            &a.token,
            json!({ "name": "fifth" }),
        )
        .await,
    );
    let other = direct_member(&pool, y, "b@example.com", "viewer").await;
    let z = create_inventory(&app, &other, "Z").await;
    create_item(&app, &other, z, json!({ "name": "unrelated" })).await;
}

/// Free counts every inventory an account owns, and a fresh co-owner does not unlock one: the
/// inventory must fit each owner's Free pool.
/// Mutation: in `item_limits`, answer no limit at all when an inventory has more than one owner
/// (`if owners.len() > 1 { return Ok(Vec::new()) }`) -> the second create answers 201.
#[sqlx::test]
async fn a_fresh_co_owner_does_not_unlock_a_free_inventory(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let a = bootstrap(&app).await;
    let y = create_inventory(&app, &a, "Y").await;
    fill(&pool, a.inventory_id, 2).await;
    fill(&pool, y, 1).await;
    exceeded(
        &app.post(
            &format!("/inventories/{y}/items"),
            &a.token,
            json!({ "name": "fourth" }),
        )
        .await,
    );
    direct_member(&pool, y, "fresh@example.com", "owner").await;
    exceeded(
        &app.post(
            &format!("/inventories/{y}/items"),
            &a.token,
            json!({ "name": "fourth" }),
        )
        .await,
    );
}

/// Instance mode counts the whole server under the operator's key.
/// Mutation: in `item_limits`, pool instance mode as `Pool::Inventories(vec![inventory_id])` ->
/// B's create answers 201 (Z alone holds 1).
#[sqlx::test]
async fn instance_mode_counts_the_whole_server(pool: PgPool) {
    let signer = TestSigner::new();
    let mut claims = signer.claims(Plan::Teams);
    claims.items = 3;
    let key = signer.sign(&claims);
    let app = App::with_config(
        pool.clone(),
        plan::instance(Config::for_tests(), &signer, &key),
    );
    let a = bootstrap(&app).await;
    fill(&pool, a.inventory_id, 2).await;
    let z = create_inventory(&app, &a, "Z").await;
    let b = direct_member(&pool, z, "b@example.com", "owner").await;
    fill(&pool, z, 1).await;
    exceeded(
        &app.post(
            &format!("/inventories/{z}/items"),
            &b.token,
            json!({ "name": "fourth" }),
        )
        .await,
    );
}

/// A lapsed plan falls back to the Free limit; the same account with a plan in force has its
/// plan's limit.
/// Mutation: `item_limits` takes `Cover::Expired`'s own number -> the create answers 201.
#[sqlx::test]
async fn a_lapsed_plan_falls_back_to_the_free_limit(pool: PgPool) {
    let signer = TestSigner::new();
    let app = App::with_config(pool.clone(), plan::trusting(limited(3), &signer));
    let s = bootstrap(&app).await;
    fill(&pool, s.inventory_id, 3).await;
    plan::hold(
        &pool,
        &signer,
        s.user_id,
        &plan::lapsed(signer.claims(Plan::Teams)),
    )
    .await;
    exceeded(
        &app.post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "x" }),
        )
        .await,
    );
    plan::hold(&pool, &signer, s.user_id, &signer.claims(Plan::Enterprise)).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "unlimited now" })).await;
}

/// A restore brings a whole subtree back and must not carry the pool past the limit: the guard
/// lets it through below the limit, and the handler counts again after restoring, inside its
/// transaction, so a subtree that lands past it rolls back whole.
/// Mutation: delete the re-count from `restore_item` -> the restore answers 200 and 5 are live.
#[sqlx::test]
async fn a_restore_that_would_pass_the_limit_restores_nothing(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let boxed = create_item(&app, &s, inv, json!({ "name": "box" })).await;
    for n in 0..2 {
        create_item(
            &app,
            &s,
            inv,
            json!({ "name": format!("in the box {n}"), "parent_id": boxed }),
        )
        .await;
    }
    app.delete(&format!("/inventories/{inv}/items/{boxed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    for n in 0..2 {
        create_item(&app, &s, inv, json!({ "name": format!("new {n}") })).await;
    }
    let res = app
        .post(
            &format!("/inventories/{inv}/items/{boxed}/restore"),
            &s.token,
            json!({}),
        )
        .await;
    exceeded(&res);
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_items_exceeded", "limit": 3, "used": 5 })
    );
    assert_eq!(live(&pool, inv).await, 2, "nothing came back");
}

/// Blocks until at least `n` backends of this test's database wait on a lock, and panics naming
/// what did not queue if they do not within [`LOCK_WAIT`]. `wait_until_lock_blocked` for more than
/// one waiter.
async fn wait_until_queued(pool: &PgPool, n: i64, what: &str) {
    let deadline = std::time::Instant::now() + LOCK_WAIT;
    let mut conn = acquire(pool).await;
    loop {
        let waiting: i64 = sqlx::query_scalar(
            "select count(*) from pg_stat_activity
              where datname = current_database()
                and wait_event_type = 'Lock'
                and pid <> pg_backend_pid()",
        )
        .fetch_one(&mut *conn)
        .await
        .unwrap();
        if waiting >= n {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "{what} never queued on the pool's lock ({waiting} of {n} waiting): nothing serialises them"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

/// The pool's lock for `inventory_id`, taken by the test in a transaction it holds open: the
/// writes under test pass `Member` and then queue on it inside their own transactions.
async fn hold_the_pool(
    app: &App,
    pool: &PgPool,
    inventory_id: Uuid,
) -> sqlx::Transaction<'static, sqlx::Postgres> {
    let mut held = pool.begin().await.unwrap();
    let limits = cover::item_limits(
        &mut held,
        &app.state.plans,
        inventory_id,
        OffsetDateTime::now_utc(),
    )
    .await
    .unwrap();
    assert_eq!(limits.len(), 1, "one Free pool");
    guard::lock_pools(&mut held, &limits).await.unwrap();
    held
}

/// The item count of the whole server, which in these tests is one account's pool.
async fn live_everywhere(pool: &PgPool) -> i64 {
    sqlx::query_scalar("select count(*) from items where deleted_at is null")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// Two creates at a pool's last free slot, at once and in two of its inventories, do not both
/// land: `Member` counts before either transaction exists and lets both through, and the create
/// counts again under the pool's lock, where the second one sees the first. Two inventories, so
/// the inventory's own lock (`lock_inventory`) cannot be what orders them.
/// MUST-RUN mutation: in `create_item`, count first and lock after (`cover::item_limits`, then
/// `check_limits`, then `lock_pools`) -> both creates count 2 of 3 before queueing, both land, and
/// the status assertion reads two 201s. The count is only true under the lock.
/// Mutation: the create takes no pool lock (`guard::lock(` -> `cover::item_limits(`) -> the
/// creates never queue, and `wait_until_queued` fails.
#[sqlx::test]
async fn two_creates_at_the_last_slot_do_not_both_land(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    let x = s.inventory_id;
    let y = create_inventory(&app, &s, "Y").await;
    fill(&pool, x, 2).await;

    let held = hold_the_pool(&app, &pool, x).await;
    let release = {
        let pool = pool.clone();
        async move {
            wait_until_queued(&pool, 2, "the two creates").await;
            held.commit().await.unwrap();
        }
    };
    let (to_x, to_y) = (
        format!("/inventories/{x}/items"),
        format!("/inventories/{y}/items"),
    );
    let (in_x, in_y, ()) = tokio::join!(
        app.post(&to_x, &s.token, json!({ "name": "in x" })),
        app.post(&to_y, &s.token, json!({ "name": "in y" })),
        release,
    );
    let mut statuses = [in_x.status, in_y.status];
    statuses.sort();
    assert_eq!(
        statuses,
        [StatusCode::CREATED, StatusCode::FORBIDDEN],
        "x: {} / y: {}",
        in_x.text(),
        in_y.text()
    );
    let refused = if in_x.status == StatusCode::FORBIDDEN {
        &in_x
    } else {
        &in_y
    };
    assert_eq!(
        refused.json()["error"]["details"],
        json!({ "reason": "plan_items_exceeded", "limit": 3, "used": 3 })
    );
    assert_eq!(
        live_everywhere(&pool).await,
        3,
        "the pool landed on its limit"
    );
}

/// A restore and a create at a pool's last free slot, at once: the restore queues on the same
/// lock as the create, so whichever comes second counts the other's row and is refused.
/// Mutation: the restore takes no pool lock (`guard::lock(` -> `cover::item_limits(` in
/// `restore_item`) -> the restore never queues, and `wait_until_queued` fails.
#[sqlx::test]
async fn a_restore_and_a_create_at_the_last_slot_do_not_both_land(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(3));
    let s = bootstrap(&app).await;
    let x = s.inventory_id;
    let y = create_inventory(&app, &s, "Y").await;
    fill(&pool, x, 2).await;
    let trashed = Uuid::now_v7();
    sqlx::query(
        "insert into items (id, inventory_id, name, deleted_at, deletion_id)
         values ($1, $2, 'trashed', now(), gen_random_uuid())",
    )
    .bind(trashed)
    .bind(y)
    .execute(&pool)
    .await
    .unwrap();

    let held = hold_the_pool(&app, &pool, x).await;
    let release = {
        let pool = pool.clone();
        async move {
            wait_until_queued(&pool, 2, "the create and the restore").await;
            held.commit().await.unwrap();
        }
    };
    let (create, restore) = (
        format!("/inventories/{x}/items"),
        format!("/inventories/{y}/items/{trashed}/restore"),
    );
    let (created, restored, ()) = tokio::join!(
        app.post(&create, &s.token, json!({ "name": "in x" })),
        app.post(&restore, &s.token, json!({})),
        release,
    );
    let landed = [created.status, restored.status]
        .iter()
        .filter(|s| s.is_success())
        .count();
    assert_eq!(
        landed,
        1,
        "create: {} / restore: {}",
        created.text(),
        restored.text()
    );
    let refused = if created.status.is_success() {
        &restored
    } else {
        &created
    };
    exceeded(refused);
    assert_eq!(
        live_everywhere(&pool).await,
        3,
        "the pool landed on its limit"
    );
}

/// The archive the export route would hand the person, as bytes.
async fn export_archive(app: &App, s: &Session, inventory_id: Uuid) -> Vec<u8> {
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

/// An import adds a whole inventory at once: its LIVE items count against the pool the new
/// inventory joins -- the importer's -- and its trashed ones do not, because they arrive trashed.
/// The refusal says what it would have added.
/// MUST-RUN mutation: delete BOTH the `check_import` call and the `check_import_again` call from
/// `import_inventory` -> the second import answers 201 and the pool ends at 6 of 4.
/// `TALDRO_IMPORT_ITEM_LIMIT` is unset here and knows no pool; those two counts are all there is.
/// It takes both because the limit is enforced twice on purpose since #186 finding 2 -- the cheap
/// count before any work is done, and the true count under the pool's lock before the commit --
/// and they answer with the same three numbers, so with either one alone this test still reads a
/// refusal. The second is pinned on its own by `an_import_re_counts_under_the_pools_lock`, which
/// is the one a concurrent writer can defeat.
#[sqlx::test]
async fn an_import_counts_its_live_items_against_the_plan(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(4));
    let s = bootstrap(&app).await;
    let source = create_inventory(&app, &s, "Source").await;
    let ids: Vec<Uuid> = {
        let mut ids = Vec::new();
        for n in 0..3 {
            ids.push(create_item(&app, &s, source, json!({ "name": format!("s{n}") })).await);
        }
        ids
    };
    app.delete(&format!("/inventories/{source}/items/{}", ids[0]), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let archive = export_archive(&app, &s, source).await;

    // 2 in use + 2 live in the archive = 4: admitted. Had the trashed one counted, 5 would not be.
    app.post_bytes(
        "/inventories/import",
        &s.token,
        "application/zip",
        archive.clone(),
    )
    .await
    .expect(StatusCode::CREATED);
    sqlx::query("update users set last_import_at = null where id = $1")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await;
    exceeded(&res);
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_items_exceeded", "limit": 4, "used": 4, "adding": 2 })
    );
    let inventories: i64 = sqlx::query_scalar("select count(*) from inventories")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        inventories, 3,
        "Home, Source and the first import; the refused one wrote nothing"
    );
}

/// A pool cannot commit past its limit because an import was in flight. `check_import` runs on a
/// connection of its own before the transaction exists, so a create in the same pool can commit
/// while the archive is read in; the import therefore takes the pool's lock and counts again under
/// it, inside its transaction, where the rows it just wrote already count.
///
/// Deterministic, and it proves both halves. The test holds the pool's lock itself and fires an
/// import the first check admits (2 in use + 2 the archive adds = exactly the limit), then waits
/// for the import to QUEUE on that lock -- which is the proof that it takes it at all. Inside the
/// held transaction it then writes the item that fills the pool, and commits. The import wakes,
/// counts 5 of 4 under the lock, and rolls the whole archive back: nothing was created, which is
/// the contract the clients repeat. The refusal names the numbers that stand AFTER the rollback --
/// 3 used of 4, adding 2 -- so it is the same document the check before the transaction writes,
/// and no client has to learn a second shape.
/// MUST-RUN mutation: delete the `check_import_again` re-count from `import_inventory` -> the import
/// answers 201 and five items live in four slots. (The adversary's
/// `adv_an_import_is_not_serialised_against_the_pool`, #186 finding 2.)
/// Mutation: the import takes no pool lock (`guard::lock(` -> `cover::item_limits(`) -> it never
/// queues and `wait_until_queued` panics.
#[sqlx::test]
async fn an_import_re_counts_under_the_pools_lock(pool: PgPool) {
    let app = App::with_config(pool.clone(), limited(4));
    let s = bootstrap(&app).await;
    let source = create_inventory(&app, &s, "Source").await;
    for n in 0..2 {
        create_item(&app, &s, source, json!({ "name": format!("s{n}") })).await;
    }
    let archive = export_archive(&app, &s, source).await;

    let mut held = hold_the_pool(&app, &pool, s.inventory_id).await;
    let fill_and_release = {
        let pool = pool.clone();
        let home = s.inventory_id;
        async move {
            wait_until_queued(&pool, 1, "the import").await;
            // The writer who got there first, committed while the import waits for the lock.
            sqlx::query(
                "insert into items (id, inventory_id, name)
                 values (gen_random_uuid(), $1, 'first')",
            )
            .bind(home)
            .execute(&mut *held)
            .await
            .unwrap();
            held.commit().await.unwrap();
        }
    };
    let (res, ()) = tokio::join!(
        app.post_bytes("/inventories/import", &s.token, "application/zip", archive),
        fill_and_release,
    );
    exceeded(&res);
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "plan_items_exceeded", "limit": 4, "used": 3, "adding": 2 }),
        "the numbers that stand once the import has rolled back, as the first check words them"
    );
    assert_eq!(
        live_everywhere(&pool).await,
        3,
        "the two the archive carried went back out"
    );
    let inventories: i64 = sqlx::query_scalar("select count(*) from inventories")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(inventories, 2, "Home and Source; the import made nothing");
}
