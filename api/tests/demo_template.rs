//! The demo's template inventories and the copy a guest gets (spec D6; plan Task 4).
//!
//! Each test names, in its doc comment, the change to the implementation it exists to catch.

use crate::common;

use common::demo::demo_config;
use common::*;
use sqlx::PgPool;
use std::time::{Duration, Instant};
use taldro::demo::DemoLang;
use taldro::demo::template::{self, Ensured};
use uuid::Uuid;

async fn template_of(pool: &PgPool, lang: &str) -> Uuid {
    sqlx::query_scalar("select inventory_id from demo_templates where lang = $1")
        .bind(lang)
        .fetch_one(pool)
        .await
        .expect("a template row")
}

async fn count(pool: &PgPool, sql: &str, inv: Uuid) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(sql))
        .bind(inv)
        .fetch_one(pool)
        .await
        .unwrap()
}

/// Every item of `inv` as (name, description, quantity, properties, parent's name, sorted tags,
/// number), sorted: the multiset a copy must equal.
type ItemRow = (
    String,
    String,
    i32,
    serde_json::Value,
    Option<String>,
    Vec<String>,
    Option<String>,
);

async fn items_of(pool: &PgPool, inv: Uuid) -> Vec<String> {
    let rows: Vec<ItemRow> = sqlx::query_as(
        "select i.name, i.description, i.quantity, i.properties, p.name,
                    coalesce((select array_agg(t.tag order by t.tag) from item_tags t
                               where t.item_id = i.id and t.kind = 'tag'), '{}'::text[]),
                    (select t.tag from item_tags t where t.item_id = i.id and t.kind = 'number')
               from items i left join items p on p.id = i.parent_id
              where i.inventory_id = $1 and i.deleted_at is null",
    )
    .bind(inv)
    .fetch_all(pool)
    .await
    .unwrap();
    let mut out: Vec<String> = rows.into_iter().map(|r| format!("{r:?}")).collect();
    out.sort();
    out
}

/// Every image of `inv` as (its item's name, bytes, thumb), sorted.
async fn images_of(pool: &PgPool, inv: Uuid) -> Vec<(String, Vec<u8>, Vec<u8>)> {
    let mut rows: Vec<(String, Vec<u8>, Vec<u8>)> = sqlx::query_as(
        "select i.name, g.bytes, g.thumb from item_images g join items i on i.id = g.item_id
          where i.inventory_id = $1",
    )
    .bind(inv)
    .fetch_all(pool)
    .await
    .unwrap();
    rows.sort();
    rows
}

async fn ids_of(pool: &PgPool, inv: Uuid) -> Vec<Uuid> {
    sqlx::query_scalar("select id from items where inventory_id = $1")
        .bind(inv)
        .fetch_all(pool)
        .await
        .unwrap()
}

async fn copy(app: &App, template: Uuid, owner: Uuid) -> Uuid {
    let mut tx = app.state.pool.begin().await.unwrap();
    let id = template::copy_into(&mut tx, template, owner).await.unwrap();
    tx.commit().await.unwrap();
    id
}

/// Both templates are built from the compiled-in trees: the name, 38 items, 19 photos, the three
/// box tags, a number for every item, and no member. Catches a tree walk that drops a level, a
/// photo or a tag, and a template that someone could reach through a membership.
#[sqlx::test]
async fn ensure_builds_both(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    for (lang, l, name, tags) in [
        (
            DemoLang::En,
            "en",
            "Home",
            [
                "tt-cablesandcharger",
                "tt-campinggearbox22",
                "tt-xmasdecorations2",
            ],
        ),
        (
            DemoLang::De,
            "de",
            "Zuhause",
            [
                "tt-campingsachen222",
                "tt-kabelundladegrt2",
                "tt-weihnachtsdeko22",
            ],
        ),
    ] {
        assert_eq!(
            template::ensure(&app.state, lang).await.unwrap(),
            Ensured::Rebuilt
        );
        let inv = template_of(&pool, l).await;
        let got: String = sqlx::query_scalar("select name from inventories where id = $1")
            .bind(inv)
            .fetch_one(&pool)
            .await
            .unwrap();
        assert_eq!(got, name);
        assert_eq!(
            count(
                &pool,
                "select count(*) from items where inventory_id = $1",
                inv
            )
            .await,
            38
        );
        assert_eq!(
            count(&pool, "select count(*) from item_images g join items i on i.id = g.item_id where i.inventory_id = $1", inv).await,
            19
        );
        let got_tags: Vec<String> = sqlx::query_scalar(
            "select tag from item_tags where inventory_id = $1 and kind = 'tag' order by tag",
        )
        .bind(inv)
        .fetch_all(&pool)
        .await
        .unwrap();
        assert_eq!(got_tags, tags);
        assert_eq!(
            count(
                &pool,
                "select count(*) from item_tags where inventory_id = $1 and kind = 'number'",
                inv
            )
            .await,
            38
        );
        assert_eq!(
            count(
                &pool,
                "select count(*) from memberships where inventory_id = $1",
                inv
            )
            .await,
            0
        );
        let recorded: i32 =
            sqlx::query_scalar("select item_count from demo_templates where lang = $1")
                .bind(l)
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(recorded, 38);
    }
}

/// A template that matches is left alone. Catches an `ensure` that rebuilds every boot.
#[sqlx::test]
async fn a_second_ensure_changes_nothing(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    template::ensure(&app.state, DemoLang::En).await.unwrap();
    let before = template_of(&pool, "en").await;
    assert_eq!(
        template::ensure(&app.state, DemoLang::En).await.unwrap(),
        Ensured::Unchanged
    );
    assert_eq!(template_of(&pool, "en").await, before);
}

/// MT2: a template whose checksum differs is rebuilt, and the old one is gone. Decisive:
/// comparing only the item count answers `Unchanged` here.
#[sqlx::test]
async fn a_changed_checksum_rebuilds(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    template::ensure(&app.state, DemoLang::En).await.unwrap();
    let old = template_of(&pool, "en").await;
    sqlx::query("update demo_templates set checksum = 'x' where lang = 'en'")
        .execute(&pool)
        .await
        .unwrap();
    assert_eq!(
        template::ensure(&app.state, DemoLang::En).await.unwrap(),
        Ensured::Rebuilt
    );
    let new = template_of(&pool, "en").await;
    assert_ne!(new, old);
    assert_eq!(
        count(&pool, "select count(*) from inventories where id = $1", old).await,
        0
    );
    assert_eq!(
        count(
            &pool,
            "select count(*) from items where inventory_id = $1",
            new
        )
        .await,
        38
    );
}

/// A template that lost an item is rebuilt. Catches an `ensure` that compares only the checksum.
#[sqlx::test]
async fn a_missing_item_rebuilds(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    template::ensure(&app.state, DemoLang::De).await.unwrap();
    let old = template_of(&pool, "de").await;
    sqlx::query(
        "delete from items where id = (select i.id from items i where i.inventory_id = $1
            and not exists (select 1 from items c where c.parent_id = i.id) limit 1)",
    )
    .bind(old)
    .execute(&pool)
    .await
    .unwrap();
    assert_eq!(
        template::ensure(&app.state, DemoLang::De).await.unwrap(),
        Ensured::Rebuilt
    );
    let new = template_of(&pool, "de").await;
    assert_ne!(new, old);
    assert_eq!(
        count(
            &pool,
            "select count(*) from items where inventory_id = $1",
            new
        )
        .await,
        38
    );
}

/// MT1: a copy is the template: every item with its parent, tags and number, every photo byte for
/// byte, owned by the guest, and no id shared. Decisive: without the `tags` CTE the copy has no
/// tags or numbers, and nothing else in this test writes `item_tags`.
#[sqlx::test]
async fn a_copy_equals_the_template(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    // Registered off demo: a demo instance refuses registration (demo_block).
    let s = bootstrap(&App::new(pool.clone())).await;
    template::ensure(&app.state, DemoLang::En).await.unwrap();
    let tpl = template_of(&pool, "en").await;
    let inv = copy(&app, tpl, s.user_id).await;

    assert_ne!(inv, tpl);
    let want = items_of(&pool, tpl).await;
    assert_eq!(want.len(), 38);
    assert_eq!(items_of(&pool, inv).await, want);
    let images = images_of(&pool, inv).await;
    assert_eq!(images.len(), 19);
    assert!(
        images == images_of(&pool, tpl).await,
        "the copy's photos differ from the template's"
    );
    let tpl_ids = ids_of(&pool, tpl).await;
    assert!(
        ids_of(&pool, inv)
            .await
            .iter()
            .all(|id| !tpl_ids.contains(id))
    );
    let role: String =
        sqlx::query_scalar("select role from memberships where inventory_id = $1 and user_id = $2")
            .bind(inv)
            .bind(s.user_id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(role, "owner");
    // The guest sees it through the API, with its 38 items.
    let res = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .expect(http::StatusCode::OK);
    assert_eq!(res.json()["item_count"], 38);
}

/// MT3: what a guest does to its copy never reaches the template. Decisive: returning the
/// template's id makes these edits land on the template.
#[sqlx::test]
async fn editing_a_copy_leaves_the_template_alone(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    // Registered off demo: a demo instance refuses registration (demo_block).
    let s = bootstrap(&App::new(pool.clone())).await;
    template::ensure(&app.state, DemoLang::En).await.unwrap();
    let tpl = template_of(&pool, "en").await;
    let items_before = items_of(&pool, tpl).await;
    let images_before = images_of(&pool, tpl).await;

    let inv = copy(&app, tpl, s.user_id).await;
    sqlx::query(
        "update items set name = 'renamed' where id = (select id from items where inventory_id = $1 order by name limit 1)",
    )
    .bind(inv)
    .execute(&pool)
    .await
    .unwrap();
    sqlx::query(
        "update items set deleted_at = now(), deletion_id = uuidv7()
          where id = (select i.id from items i where i.inventory_id = $1 and i.deleted_at is null
                        and not exists (select 1 from items c where c.parent_id = i.id) order by i.name limit 1)",
    )
    .bind(inv)
    .execute(&pool)
    .await
    .unwrap();
    sqlx::query(
        "delete from item_images where item_id = (select g.item_id from item_images g join items i on i.id = g.item_id
           where i.inventory_id = $1 order by i.name limit 1)",
    )
    .bind(inv)
    .execute(&pool)
    .await
    .unwrap();

    assert_eq!(items_of(&pool, tpl).await, items_before);
    assert!(
        images_of(&pool, tpl).await == images_before,
        "the template's photos changed"
    );
    assert_eq!(
        count(
            &pool,
            "select count(*) from items where inventory_id = $1 and deleted_at is not null",
            tpl
        )
        .await,
        0
    );
    assert_eq!(images_of(&pool, inv).await.len(), 18);
}

/// The copy runs inside the session transaction, so it must be quick: under 3 s here in the debug
/// test build; the spec's bound is under 1 s in release, which the deployed smoke run observes.
#[sqlx::test]
async fn the_copy_is_fast(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    // Registered off demo: a demo instance refuses registration (demo_block).
    let s = bootstrap(&App::new(pool.clone())).await;
    template::ensure(&app.state, DemoLang::De).await.unwrap();
    let tpl = template_of(&pool, "de").await;
    let started = Instant::now();
    copy(&app, tpl, s.user_id).await;
    let took = started.elapsed();
    assert!(
        took < Duration::from_secs(3),
        "copying 38 items took {took:?}; the spec wants under 1 s in release (D6)"
    );
}
