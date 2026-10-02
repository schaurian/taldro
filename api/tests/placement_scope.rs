//! Each scope of placement's three statements, below the route. Through HTTP the route answers
//! from several of them at once, so deleting one predicate can change nothing anybody sees; here
//! each is alone and one assertion goes red per predicate.

use crate::common;

use common::*;
use sqlx::PgPool;
use taldro::items::placement::{describe, newest_box, places};
use uuid::Uuid;

async fn inventory(pool: &PgPool, name: &str) -> Uuid {
    let id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, $2)")
        .bind(id)
        .bind(name)
        .execute(pool)
        .await
        .unwrap();
    id
}

/// An item `age` seconds old, created and last updated then. The order of creation is the
/// test's, not the clock's: two statements a microsecond apart are not an order to rely on.
async fn item(pool: &PgPool, inv: Uuid, name: &str, parent: Option<Uuid>, age: f64) -> Uuid {
    let id = Uuid::now_v7();
    sqlx::query(
        "insert into items (id, inventory_id, parent_id, name, created_at, updated_at)
         values ($1, $2, $3, $4, now() - make_interval(secs => $5), now() - make_interval(secs => $5))",
    )
    .bind(id)
    .bind(inv)
    .bind(parent)
    .bind(name)
    .bind(age)
    .execute(pool)
    .await
    .unwrap();
    id
}

async fn set_created(pool: &PgPool, id: Uuid, at: &str) {
    sqlx::query("update items set created_at = $2::text::timestamptz where id = $1")
        .bind(id)
        .bind(at)
        .execute(pool)
        .await
        .unwrap();
}

/// Mutation (MP3, MUST-RUN): drop `i.inventory_id = $1` from `places` (keeping `$1` referenced
/// as `$1::uuid is not null`, or the statement no longer prepares) -> B's cable comes back
/// with its box and the first assertion fails. Nothing else in `places` looks at an inventory:
/// the join to the parent carries no inventory predicate, because the composite foreign key
/// already ties a parent to its child's inventory.
#[sqlx::test]
async fn a_neighbour_of_another_inventory_never_votes(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_b = item(&pool, b, "Cables", None, 100.0).await;
    let cable_b = item(&pool, b, "HDMI cable", Some(box_b), 90.0).await;

    assert!(
        places(&pool, a, &[cable_b]).await.unwrap().is_empty(),
        "B's cable voted in A"
    );
    assert_eq!(
        places(&pool, b, &[cable_b]).await.unwrap()[&cable_b],
        Some(box_b)
    );
}

/// A box in the trash is not a place, so what is in it does not vote for it.
/// Mutation (MP4, MUST-RUN): drop the `(i.parent_id is null or p.deleted_at is null)` line ->
/// the cable comes back pointing at the trashed box and the first assertion fails. Nothing else
/// looks at the PARENT's trash state: `i.deleted_at is null` is the neighbour's own.
/// (`trash_item` trashes the one row: the state a restore race or a purge half-way leaves.)
#[sqlx::test]
async fn a_neighbour_in_a_trashed_box_never_votes(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let cables = item(&pool, a, "Cables", None, 100.0).await;
    let cable = item(&pool, a, "HDMI cable", Some(cables), 90.0).await;
    let torch = item(&pool, a, "Torch", None, 80.0).await;
    trash_item(&pool, cables).await;

    let got = places(&pool, a, &[cable, torch]).await.unwrap();
    assert!(
        !got.contains_key(&cable),
        "a neighbour voted for a trashed box"
    );
    assert_eq!(
        got[&torch], None,
        "a loose neighbour votes for the top level"
    );
}

/// A box's words describe its contents; it would vote for the shelf it stands on.
/// Mutation (MP11): drop the `not exists (…)` clause -> the box comes back and the first
/// assertion fails.
#[sqlx::test]
async fn a_box_is_not_a_neighbour(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let shelf = item(&pool, a, "Shelf", None, 100.0).await;
    let cables = item(&pool, a, "Video cables", Some(shelf), 90.0).await;
    let cable = item(&pool, a, "HDMI cable", Some(cables), 80.0).await;

    let got = places(&pool, a, &[cables, cable]).await.unwrap();
    assert!(!got.contains_key(&cables), "a box voted");
    assert_eq!(got[&cable], Some(cables));
}

/// Mutation (MP5, MUST-RUN): drop `and b.deleted_at is null` from `newest_box` -> the trashed,
/// newer box is answered and the assertion fails. `c.deleted_at is null` is the CHILD's state,
/// and the trashed box's child is live, so nothing else excludes it.
#[sqlx::test]
async fn a_trashed_box_is_never_the_newest(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let old = item(&pool, a, "Old box", None, 100.0).await;
    item(&pool, a, "Thing", Some(old), 90.0).await;
    let new = item(&pool, a, "New box", None, 10.0).await;
    item(&pool, a, "Other thing", Some(new), 5.0).await;
    trash_item(&pool, new).await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(old));
}

/// Mutation (MP2, MUST-RUN): drop BOTH `c.inventory_id = $1` and `b.inventory_id = $1` (keeping
/// `$1` referenced) -> B's newer box is answered for A and the assertion fails.
/// **Both, and why:** the composite foreign key `(parent_id, inventory_id) references items (id,
/// inventory_id)` makes a parent always share its child's inventory, so either predicate alone
/// scopes the statement completely. Dropping one is not decisive -- this test stays green -- and
/// that is the property the statement is built on, not a gap: the rule is "at least one".
#[sqlx::test]
async fn the_newest_box_is_this_inventorys(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_a = item(&pool, a, "Box A", None, 100.0).await;
    item(&pool, a, "Thing", Some(box_a), 90.0).await;
    let box_b = item(&pool, b, "Box B", None, 1.0).await;
    item(&pool, b, "Thing", Some(box_b), 0.5).await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(box_a));
}

/// Owner, 2026-09-23: the box last CREATED, tie-broken by the one last TOUCHED. An empty item is
/// not a box however new it is.
/// Mutation (MP12): `order by max(c.updated_at) desc, b.created_at desc` -> the older box whose
/// child was touched a second ago wins and the assertion fails.
#[sqlx::test]
async fn the_newest_box_is_by_creation_then_by_last_touched(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let older = item(&pool, a, "Older box", None, 500.0).await;
    item(&pool, a, "Touched a second ago", Some(older), 1.0).await;
    let x = item(&pool, a, "X", None, 50.0).await;
    item(&pool, a, "In X, touched 5 s ago", Some(x), 5.0).await;
    let y = item(&pool, a, "Y", None, 50.0).await;
    item(&pool, a, "In Y, touched 60 s ago", Some(y), 60.0).await;
    item(&pool, a, "An empty torch", None, 0.1).await;
    set_created(&pool, x, "2026-01-01T00:00:00Z").await;
    set_created(&pool, y, "2026-01-01T00:00:00Z").await;
    set_created(&pool, older, "2025-12-01T00:00:00Z").await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(x));
}

/// `describe` names a live box of this inventory, with its ancestors, and nothing else.
/// Mutation (MP14): drop `inventory_id = $1` from `describe` (keeping `$1` referenced) -> the
/// first assertion gets B's box.
#[sqlx::test]
async fn describe_names_a_live_box_of_this_inventory(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_b = item(&pool, b, "Box B", None, 10.0).await;
    let shelf = item(&pool, a, "Shelf", None, 10.0).await;
    let cables = item(&pool, a, "Video cables", Some(shelf), 9.0).await;
    let gone = item(&pool, a, "Gone", None, 8.0).await;
    trash_item(&pool, gone).await;

    assert!(
        describe(&pool, a, box_b).await.unwrap().is_none(),
        "B's box named for A"
    );
    assert!(
        describe(&pool, a, gone).await.unwrap().is_none(),
        "a trashed box named"
    );
    let named = describe(&pool, a, cables).await.unwrap().expect("the box");
    assert_eq!(named.name, "Video cables");
    assert_eq!(
        named
            .path
            .iter()
            .map(|p| p.name.as_str())
            .collect::<Vec<_>>(),
        ["Shelf"]
    );
}
