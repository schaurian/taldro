//! The hot reads, held to the work their answer needs (perf-api, 2026-12-25).
//!
//! A slow plan is not a wrong answer, so every other test passes on one. These count what a read
//! touched -- `pg_stat_xact_user_tables`, this transaction's own counters, so nothing another test
//! does can leak in -- on an inventory big enough that reading all of it is unmistakable.
//!
//! The list runs under `plan_cache_mode = force_generic_plan` because that is what production runs
//! it under: sqlx prepares every `query!` once per connection, and after five executions Postgres
//! may keep one plan for every argument. A single call in a test would get a custom plan, where
//! even the old statement was fast.

use sqlx::{PgConnection, PgPool};
use taldro::ai::retrieve;
use taldro::items::queries::{self, ListScope};
use uuid::Uuid;

const LOOSE: i64 = 3000;
const BOXES: i64 = 20;
const PER_BOX: i64 = 150;

/// One inventory: `LOOSE` items at the top level, then `BOXES` boxes of `PER_BOX` items each.
/// The boxes are created last, so none is on the first pages of the top level -- a box's child
/// count reads its children, which is the answer's work and not a scan. Twenty boxes and not one:
/// with a single parent among 6 000 rows the statistics say every lookup by parent is half the
/// table, and the view's child count rightly seq-scans -- a property of that seed, not of any
/// real inventory. Nothing is tagged but one item, whose tag is `tt-needle`.
async fn seed(pool: &PgPool) -> (Uuid, Uuid) {
    let inv = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Big')")
        .bind(inv)
        .execute(pool)
        .await
        .unwrap();
    sqlx::query(
        "insert into items (id, inventory_id, name) select uuidv7(), $1, 'Loose ' || g from generate_series(1, $2) g",
    )
    .bind(inv)
    .bind(LOOSE)
    .execute(pool)
    .await
    .unwrap();
    let boxes: Vec<Uuid> = sqlx::query_scalar(
        "insert into items (id, inventory_id, name) select uuidv7(), $1, 'Box ' || g from generate_series(1, $2) g returning id",
    )
    .bind(inv)
    .bind(BOXES)
    .fetch_all(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into items (id, inventory_id, parent_id, name) select uuidv7(), $1, b, 'Boxed ' || g from unnest($2::uuid[]) b, generate_series(1, $3) g",
    )
    .bind(inv)
    .bind(&boxes)
    .bind(PER_BOX)
    .execute(pool)
    .await
    .unwrap();
    let boxed = boxes[0];
    sqlx::query(
        "insert into item_tags (inventory_id, tag, item_id) select $1, 'tt-needle', id from items where inventory_id = $1 and name = 'Loose 7'",
    )
    .bind(inv)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query("analyze").execute(pool).await.unwrap();
    (inv, boxed)
}

/// Rows of `table` this transaction has read so far, by sequential scan and by index.
async fn rows_read(conn: &mut PgConnection, table: &str) -> i64 {
    sqlx::query_scalar(
        "select coalesce(seq_tup_read, 0) + coalesce(idx_tup_fetch, 0) from pg_stat_xact_user_tables where relname = $1",
    )
    .bind(table)
    .fetch_optional(conn)
    .await
    .unwrap()
    .unwrap_or(0)
}

/// Scans of `table` this transaction has started so far, sequential and by index.
async fn scans(conn: &mut PgConnection, table: &str) -> i64 {
    sqlx::query_scalar(
        "select coalesce(seq_scan, 0) + coalesce(idx_scan, 0) from pg_stat_xact_user_tables where relname = $1",
    )
    .bind(table)
    .fetch_optional(conn)
    .await
    .unwrap()
    .unwrap_or(0)
}

/// Every scope's first page, and a page past a cursor, read about one page of `items` under the
/// generic plan -- not the inventory. The bound is four pages: the page itself, the view's join
/// back to `items` for each row, and slack for the planner's choices; the old statement read all
/// 6 020 rows for every scope.
/// Mutation: put the single catch-all statement back in `list_page` (`(not $2 or parent_id is
/// null) and ($3::uuid is null or parent_id = $3) ... and ($5::uuid is null or id > $5)` straight
/// over `items_view`) -> every scope reads the whole inventory.
#[sqlx::test]
async fn a_list_page_reads_one_page_under_a_generic_plan(pool: PgPool) {
    let (inv, boxed) = seed(&pool).await;
    let first: Vec<Uuid> = sqlx::query_scalar(
        "select id from items where inventory_id = $1 and parent_id is null order by id limit 1 offset 1500",
    )
    .bind(inv)
    .fetch_all(&pool)
    .await
    .unwrap();
    let cursor = first[0];
    let mut tx = pool.begin().await.unwrap();
    sqlx::query("set local plan_cache_mode = force_generic_plan")
        .execute(&mut *tx)
        .await
        .unwrap();
    let page = 101i64;
    let cases = [
        ("every item", ListScope::All, None),
        ("every item, past a cursor", ListScope::All, Some(cursor)),
        ("the top level", ListScope::Root, None),
        (
            "the top level, past a cursor",
            ListScope::Root,
            Some(cursor),
        ),
        ("one box", ListScope::Children(boxed), None),
    ];
    for (what, scope, after) in cases {
        let before = rows_read(&mut tx, "items").await;
        let items = queries::list_page(&mut *tx, inv, scope, None, after, page)
            .await
            .unwrap();
        let read = rows_read(&mut tx, "items").await - before;
        assert_eq!(items.len() as i64, page, "{what}: a full page");
        assert!(
            items.windows(2).all(|w| w[0].id < w[1].id),
            "{what}: in id order"
        );
        if let Some(c) = after {
            assert!(items[0].id > c, "{what}: after the cursor");
        }
        assert!(
            read <= 4 * page,
            "{what}: read {read} rows of items for a page of {page}"
        );
    }
}

/// A word search that matches nothing still asks `item_tags` once, not once per item: the tags
/// are one hashed set of the inventory's matching tags. And it still finds an item by its tag.
/// Mutation: match tags through `items_view.tags` again (`exists (select 1 from unnest(tags) t
/// where t ilike any($2))`) -> one `item_tags` scan per item of the inventory.
#[sqlx::test]
async fn a_word_search_reads_the_tags_once(pool: PgPool) {
    let (inv, _) = seed(&pool).await;
    let mut tx = pool.begin().await.unwrap();
    let before = scans(&mut tx, "item_tags").await;
    let none = retrieve::word(&mut *tx, inv, "xyzzy", 20).await.unwrap();
    let asked = scans(&mut tx, "item_tags").await - before;
    assert!(none.is_empty());
    assert!(
        asked <= 2,
        "a miss scanned item_tags {asked} times over {} items",
        LOOSE + BOXES * (PER_BOX + 1)
    );

    let by_tag = retrieve::word(&mut *tx, inv, "needle", 20).await.unwrap();
    let loose7: Uuid =
        sqlx::query_scalar("select id from items where inventory_id = $1 and name = 'Loose 7'")
            .bind(inv)
            .fetch_one(&mut *tx)
            .await
            .unwrap();
    assert_eq!(by_tag, vec![loose7], "found by its tag");
}

/// An import replays each item in a handful of statements touching `item_tags`: one look-up per
/// string it claims, and nothing for the item's old tags or old number, which an item the import
/// has just minted cannot have. 300 items, each numbered and every other one tagged: 450 claims.
/// The bound is 2 scans per item; before, clearing the tags, reading and clearing the number and
/// deleting trashed holders that were never there made it 6.
/// Mutations, each red: `replace_tags` for the tag `claim` (+1 per item); `numbers::set_number`
/// for the number `claim` (+2 per item); in `tags::claim`, send the trashed-holder delete
/// unconditionally (+1.5 per item).
#[sqlx::test]
async fn an_import_spends_a_few_statements_per_item(pool: PgPool) {
    use taldro::inventories::import::{document, replay};
    const N: usize = 300;
    let owner = Uuid::now_v7();
    sqlx::query(
        "insert into users (id, email, password_hash, display_name) values ($1, 'o@example.com', 'x', 'Owner')",
    )
    .bind(owner)
    .execute(&pool)
    .await
    .unwrap();
    let id = |n: usize| format!("018f4b2c-0000-7000-8000-{n:012}");
    let items: Vec<String> = (1..=N)
        .map(|n| {
            // A tree five wide, so most items have a parent the replay has to resolve.
            let parent = match n {
                1..=5 => "null".to_owned(),
                _ => format!("\"{}\"", id((n - 1) / 5)),
            };
            let tags = match n % 2 {
                0 => format!("[\"tt-{n:016}\"]"),
                _ => "[]".to_owned(),
            };
            format!(
                r#"{{"id":"{}","parent_id":{parent},"name":"Item {n}","description":"",
                   "quantity":1,"number":"{:03}-{:03}","tags":{tags},"properties":{{}},
                   "created_at":"2026-09-01T10:00:00Z","updated_at":"2026-09-01T10:00:00Z",
                   "deleted_at":null,"image":null}}"#,
                id(n),
                n / 1000,
                n % 1000
            )
        })
        .collect();
    let json = format!(
        r#"{{"format":"taldro-export","version":1,
            "exported_at":"2026-09-18T10:00:00Z","exported_by":"Owner",
            "inventory":{{"id":"018f4b2c-0000-7000-8000-ffffffffffff","name":"Home",
              "numbering":"auto","next_number":{},"reuse_numbers":false,
              "created_at":"2026-09-01T10:00:00Z"}},
            "members":[],"retired_numbers":[],"items":[{}]}}"#,
        N + 1,
        items.join(",")
    );
    let doc = document::parse(json.as_bytes()).unwrap();
    let order = replay::order(&doc).unwrap();
    let mut tx = pool.begin().await.unwrap();
    let before = scans(&mut tx, "item_tags").await;
    let built = replay::inventory_and_items(&mut tx, owner, &doc, &order)
        .await
        .unwrap();
    let spent = scans(&mut tx, "item_tags").await - before;
    assert_eq!(built.items, N as i64);
    let held: i64 = sqlx::query_scalar("select count(*) from item_tags where inventory_id = $1")
        .bind(built.inventory_id)
        .fetch_one(&mut *tx)
        .await
        .unwrap();
    assert_eq!(
        held,
        (N + N / 2) as i64,
        "every number and every tag is held"
    );
    assert!(
        spent <= 2 * N as i64,
        "{spent} scans of item_tags to import {N} items"
    );
}
