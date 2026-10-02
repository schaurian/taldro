//! The one rule here whose failure is a disclosure and not a bug: a candidate can only ever be
//! an item of the inventory that was asked about.

use crate::common;

use common::*;
use sqlx::PgPool;
use taldro::ai::retrieve::meaning_scored;

/// Both predicates, each on its own, exactly as `each_scope_of_the_meaning_query_holds_on_its_own`
/// does for `meaning` -- and for the reason that test records: through the HTTP route all three
/// scopes (these two and `hydrate`'s) hold at once, so deleting any single one changes nothing
/// anybody can observe and a route-level test's named mutation does not go red. This calls the
/// function directly, where the two predicates are alone and one assertion each goes red.
///
/// `e.inventory_id = $1` is the denormalised column on the embedding row. `i.inventory_id = $1`
/// is the item's own, through the join. They can only disagree about a row a bad migration, a
/// restored backup or a future bug left behind -- and when they do, each excludes it from a
/// different direction.
/// Mutation (MF4, MUST-RUN): drop `i.inventory_id = $1` -> the second assertion fails.
#[sqlx::test]
async fn each_scope_of_the_scored_meaning_query_holds_on_its_own(pool: PgPool) {
    let a = seed_inventory_with_embeddings(&pool, "A", &[("Bohrmaschine", [1.0f32; 384])]).await;
    let b = seed_inventory_with_embeddings(&pool, "B", &[("Drill", [1.0f32; 384])]).await;

    // Asked about A: only A's item, and its score is a similarity and not a distance.
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], "test", 10)
        .await
        .unwrap();
    assert_eq!(hits.len(), 1, "B's item must not be here");
    assert_eq!(hits[0].0, a.item_ids[0]);
    assert!(
        hits[0].1 > 0.99,
        "identical vectors are a similarity of 1, got {}",
        hits[0].1
    );

    // The row whose two columns disagree: the embedding says A, the item says B. Each predicate
    // excludes it on its own, so with both in place it can reach neither inventory's answer.
    misfile_embedding(&pool, b.item_ids[0], a.inventory_id).await;
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], "test", 10)
        .await
        .unwrap();
    assert!(
        hits.iter().all(|(id, _)| *id != b.item_ids[0]),
        "an item of another inventory reached A's candidates"
    );
    let hits = meaning_scored(&pool, b.inventory_id, &[1.0f32; 384], "test", 10)
        .await
        .unwrap();
    assert!(
        hits.iter().all(|(id, _)| *id != b.item_ids[0]),
        "the misfiled embedding row reached B through the item's own column"
    );
}

/// A trashed item is not a candidate: it is not a thing you have.
/// Mutation: drop `i.deleted_at is null` -> the length assertion fails.
#[sqlx::test]
async fn a_trashed_item_is_not_something_you_have(pool: PgPool) {
    let a = seed_inventory_with_embeddings(
        &pool,
        "A",
        &[
            ("Bohrmaschine", [1.0f32; 384]),
            ("Handsaege", [1.0f32; 384]),
        ],
    )
    .await;
    trash_item(&pool, a.item_ids[0]).await;
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], "test", 10)
        .await
        .unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].0, a.item_ids[1]);
}

/// Best first, and the caller depends on it: `decide` reads position 0 as the best and stops
/// cutting at the first candidate that falls behind.
/// Mutation: `order by e.text_vec <=> $2::text::vector desc` -> the ordering assertion fails.
#[sqlx::test]
async fn the_nearest_comes_first(pool: PgPool) {
    let mut near = [0.0f32; 384];
    near[0] = 1.0;
    let mut far = [0.0f32; 384];
    far[1] = 1.0;
    let a = seed_inventory_with_embeddings(&pool, "A", &[("near", near), ("far", far)]).await;
    let hits = meaning_scored(&pool, a.inventory_id, &near, "test", 10)
        .await
        .unwrap();
    assert_eq!(hits[0].0, a.item_ids[0]);
    assert!(hits[0].1 > hits[1].1, "{hits:?}");
}

/// A row another model wrote is not a candidate. Its vector lives in another space, so its cosine
/// to this query is a number that means nothing -- and here it would be the best one.
/// Mutation (drop `and e.model = $4` from `meaning_scored`) -> the stale row comes back first and
/// the length assertion fails.
#[sqlx::test]
async fn a_row_from_another_model_is_not_a_candidate(pool: PgPool) {
    let mut near = [0.0f32; 384];
    near[0] = 1.0;
    let mut far = [0.0f32; 384];
    far[1] = 1.0;
    let a = seed_inventory_with_embeddings(&pool, "A", &[("stale", near), ("current", far)]).await;
    sqlx::query("update item_embeddings set model = 'a-retired-model' where item_id = $1")
        .bind(a.item_ids[0])
        .execute(&pool)
        .await
        .unwrap();
    let hits = meaning_scored(&pool, a.inventory_id, &near, "test", 10)
        .await
        .unwrap();
    assert_eq!(hits.len(), 1, "{hits:?}");
    assert_eq!(hits[0].0, a.item_ids[1]);

    // The unscored list, for the same reason: smart search ranks by the same vectors.
    // Mutation (drop `and e.model = $4` from `meaning`) -> this assertion fails.
    let ids = taldro::ai::retrieve::meaning(&pool, a.inventory_id, &near, "test", 10)
        .await
        .unwrap();
    assert_eq!(ids, vec![a.item_ids[1]]);
}
