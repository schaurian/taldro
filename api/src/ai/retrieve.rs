//! Finding the items a question or a search term is about.
//!
//! Two lists and one merge. The WORD list is the `ilike` the item list has always used, which
//! finds what somebody typed. The MEANING list is pgvector's nearest neighbours, which finds
//! "Bohrmaschine" when somebody typed "drill". They are merged by reciprocal rank fusion, because
//! `ilike` produces no score at all and cosine similarity produces one on a scale that has nothing
//! to do with it -- any weighted sum of the two would be a calibration nobody could defend, and
//! RRF needs only the two orderings.
//!
//! Scoped twice over, deliberately: `inventory_id` on `item_embeddings` AND the join to `items`.
//! The rule that nothing of another inventory reaches a prompt is the one rule here whose failure
//! is not a bug but a disclosure, and one predicate is one edit away from not being there.

use std::collections::{BTreeMap, HashMap};

use sqlx::PgPool;
use sqlx::types::Json;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::items::model::{ItemDto, ItemRow, PathEntry};

/// The constant in `1 / (k + rank)`. 60 is the value the original RRF paper used and everybody
/// since has kept; at this k the first rank of one list outranks the second of the other only
/// slightly, which is the behaviour a merged list wants.
pub const RRF_K: f32 = 60.0;
/// How many hits one retrieval returns. The spec's number.
pub const TOP_K: usize = 20;
/// The most items that may reach a prompt after the three blocks are merged and deduplicated.
/// About 40 lines of item at about 40 tokens each is the ~2 000 input tokens the price list's
/// estimate was built on.
pub const PROMPT_ITEM_CAP: usize = 40;

/// How an item was found. The domain enum; [`crate::search::SearchMatch`] is its wire form.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Match {
    Word,
    Meaning,
}

#[derive(Debug, Clone, Copy)]
pub struct Hit {
    pub id: Uuid,
    pub score: f32,
    pub matched: Match,
}

/// One retrieved item: the item exactly as every other read returns it, plus where it is and why
/// it was found.
///
/// It carries a whole [`ItemDto`] rather than a chosen handful of fields so that the search
/// result and the item list cannot drift: `SearchHit` flattens this, so what a person sees in a
/// search is byte for byte what they see in the list, and the prompt builder reads the same
/// object rather than a second, thinner copy of it.
#[derive(Debug, Clone)]
pub struct Candidate {
    pub item: ItemDto,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
    pub score: f32,
    pub matched: Match,
}

impl Candidate {
    pub fn id(&self) -> Uuid {
        self.item.id
    }
}

/// The word list: the same `ilike` over name, description and tags the item list uses, ordered by
/// how early and how exactly the term occurs. Nothing clever -- this half exists to find exactly
/// what somebody typed, and cleverness is the other half's job.
async fn word(pool: &PgPool, inventory_id: Uuid, term: &str, limit: i64) -> AppResult<Vec<Uuid>> {
    let pattern = escape_like(term);
    let rows = sqlx::query_scalar!(
        r#"select id as "id!" from items_view
            where inventory_id = $1 and deleted_at is null
              and (name ilike $2 escape '\' or description ilike $2 escape '\'
                   or exists (select 1 from unnest(tags) t where t ilike $2 escape '\'))
            order by (lower(name) = lower($3)) desc,
                     (lower(name) like lower($3) || '%') desc,
                     (name ilike $2 escape '\') desc,
                     updated_at desc
            limit $4"#,
        inventory_id,
        pattern,
        term,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// The meaning list: pgvector's nearest neighbours, scoped and live.
///
/// `$2::text::vector` rather than a bound vector type, which is what keeps the `pgvector` crate
/// out of this crate; nothing here ever SELECTs a vector column, so `cargo sqlx prepare` never
/// meets its OID.
async fn meaning(
    pool: &PgPool,
    inventory_id: Uuid,
    query_vector: &[f32],
    limit: i64,
) -> AppResult<Vec<Uuid>> {
    let rows = sqlx::query_scalar!(
        r#"select e.item_id as "id!"
             from item_embeddings e
             join items i on i.id = e.item_id
            where e.inventory_id = $1
              and i.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// Both lists, merged. `embeddings` is `None` when `TALDRO_EMBEDDINGS=off`, and then this is the
/// word list and nothing else -- a narrower answer, never an error and never an empty one.
pub async fn hits(
    pool: &PgPool,
    embeddings: Option<&crate::ai::embed::store::Embeddings>,
    inventory_id: Uuid,
    query: &str,
    limit: usize,
) -> AppResult<Vec<Hit>> {
    let words = word(pool, inventory_id, query, limit as i64).await?;
    let meanings = match embeddings {
        Some(e) => {
            let text = crate::ai::embed::query_text(query);
            let embedder = e.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => meaning(pool, inventory_id, &v, limit as i64).await?,
                // A model that failed on one query is a narrower search, not a failed request:
                // the word half already has an answer and the person is waiting for it.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding the query failed; word matches only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    Vec::new()
                }
            }
        }
        None => Vec::new(),
    };
    Ok(fuse(&words, &meanings, limit))
}

/// Reciprocal rank fusion. An id on both lists scores the sum and is labelled `Word`, because
/// "the word you typed is in it" is the stronger statement to the person reading the list.
///
/// A plain `HashMap` and not an insertion-ordered one: the sort below is what makes the order
/// total, so the map's iteration order cannot reach the caller.
fn fuse(words: &[Uuid], meanings: &[Uuid], limit: usize) -> Vec<Hit> {
    let mut scored: HashMap<Uuid, (f32, Match)> = HashMap::new();
    for (rank, id) in words.iter().enumerate() {
        let e = scored.entry(*id).or_insert((0.0, Match::Word));
        e.0 += 1.0 / (RRF_K + rank as f32 + 1.0);
        e.1 = Match::Word;
    }
    for (rank, id) in meanings.iter().enumerate() {
        let e = scored.entry(*id).or_insert((0.0, Match::Meaning));
        e.0 += 1.0 / (RRF_K + rank as f32 + 1.0);
    }
    let mut hits: Vec<Hit> = scored
        .into_iter()
        .map(|(id, (score, matched))| Hit { id, score, matched })
        .collect();
    // Word before meaning at equal score, then score, then id: a total order, so two runs over
    // the same data return the same list and a client's list does not shuffle under it.
    hits.sort_by(|a, b| {
        (a.matched == Match::Meaning)
            .cmp(&(b.matched == Match::Meaning))
            .then(b.score.total_cmp(&a.score))
            .then(a.id.cmp(&b.id))
    });
    hits.truncate(limit);
    hits
}

/// The most recently touched items, whatever the question was. One of the three blocks a prompt
/// carries, because "what did I add recently" is a question no search term answers.
pub async fn recent(pool: &PgPool, inventory_id: Uuid, limit: i64) -> AppResult<Vec<Hit>> {
    let ids = sqlx::query_scalar!(
        r#"select id as "id!" from items_view
            where inventory_id = $1 and deleted_at is null
            order by updated_at desc limit $2"#,
        inventory_id,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(ids
        .into_iter()
        .map(|id| Hit {
            id,
            score: 0.0,
            matched: Match::Word,
        })
        .collect())
}

/// The top level of the inventory: what a person would see opening it. The block that answers
/// "what is at the top level", which is a question about shape and not about words.
pub async fn roots(pool: &PgPool, inventory_id: Uuid, limit: i64) -> AppResult<Vec<Hit>> {
    let ids = sqlx::query_scalar!(
        r#"select id as "id!" from items_view
            where inventory_id = $1 and deleted_at is null and parent_id is null
            order by name limit $2"#,
        inventory_id,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(ids
        .into_iter()
        .map(|id| Hit {
            id,
            score: 0.0,
            matched: Match::Word,
        })
        .collect())
}

/// Every ancestor of every id, in ONE recursive query rather than one walk per item. Forty items
/// forty levels deep would otherwise be forty round trips to build a prompt nobody is waiting
/// forty round trips for.
pub async fn paths_for(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, Vec<PathEntry>>> {
    let mut out: HashMap<Uuid, Vec<PathEntry>> = HashMap::new();
    if ids.is_empty() {
        return Ok(out);
    }
    let rows = sqlx::query!(
        r#"with recursive up as (
               select i.id as leaf, i.id, i.parent_id, i.name, 0 as depth
                 from items i where i.inventory_id = $1 and i.id = any($2)
               union all
               select up.leaf, p.id, p.parent_id, p.name, up.depth + 1
                 from items p join up on p.id = up.parent_id
           )
           select leaf as "leaf!", id as "id!", name as "name!", depth as "depth!"
             from up where depth > 0 order by leaf, depth desc"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    for r in rows {
        out.entry(r.leaf).or_default().push(PathEntry {
            id: r.id,
            name: r.name,
        });
    }
    Ok(out)
}

/// The hits, filled in. Scoped again here -- `inventory_id` and `deleted_at is null` -- so an id
/// that reached this function from anywhere still cannot name an item the caller may not read.
/// The caller's order survives: the rows are looked up by id and walked in `hits` order.
pub async fn hydrate(pool: &PgPool, inventory_id: Uuid, hits: &[Hit]) -> AppResult<Vec<Candidate>> {
    if hits.is_empty() {
        return Ok(Vec::new());
    }
    let ids: Vec<Uuid> = hits.iter().map(|h| h.id).collect();
    let rows = sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", inventory_id as "inventory_id!", parent_id, name as "name!",
                  description as "description!", quantity as "quantity!",
                  properties as "properties!: Json<BTreeMap<String, String>>",
                  deleted_at, deletion_id, created_at as "created_at!", updated_at as "updated_at!",
                  tags as "tags!", child_count as "child_count!",
                  image_mime, image_size, image_width, image_height, image_updated_at, number
             from items_view
            where inventory_id = $1 and deleted_at is null and id = any($2)"#,
        inventory_id,
        &ids
    )
    .fetch_all(pool)
    .await?;
    let mut by_id: HashMap<Uuid, ItemDto> = rows
        .into_iter()
        .map(ItemDto::from)
        .map(|d| (d.id, d))
        .collect();
    let mut paths = paths_for(pool, inventory_id, &ids).await?;

    let mut out = Vec::with_capacity(hits.len());
    for h in hits {
        // A hit whose row is gone -- trashed or purged between the two statements -- is simply
        // dropped. It is not an error: the person asked a moment ago and the answer moved.
        let Some(item) = by_id.remove(&h.id) else {
            continue;
        };
        out.push(Candidate {
            item,
            path: paths.remove(&h.id).unwrap_or_default(),
            score: h.score,
            matched: h.matched,
        });
    }
    Ok(out)
}

/// The `%term%` pattern, with the wildcards a person typed escaped so they are read as characters.
/// Duplicated from `items::handlers` deliberately: that one is private to the item list, and a
/// shared helper would tie two queries together that are free to diverge.
fn escape_like(q: &str) -> String {
    let escaped = q
        .replace('\\', "\\\\")
        .replace('%', "\\%")
        .replace('_', "\\_");
    format!("%{escaped}%")
}

#[cfg(test)]
mod tests {
    use super::*;

    /// An item both lists found outranks an item only one found, and is labelled `word`.
    /// Mutation: label a shared id `Meaning` -> the `matched` assertion fails.
    #[test]
    fn an_item_found_both_ways_is_a_word_match_and_ranks_first() {
        let a = Uuid::from_u128(1);
        let b = Uuid::from_u128(2);
        let c = Uuid::from_u128(3);
        let hits = fuse(&[b, a], &[a, c], 10);
        assert_eq!(hits[0].id, a, "on both lists");
        assert_eq!(hits[0].matched, Match::Word);
        assert_eq!(hits[1].id, b, "word before meaning");
        assert_eq!(hits[1].matched, Match::Word);
        assert_eq!(hits[2].id, c);
        assert_eq!(hits[2].matched, Match::Meaning);
    }

    /// No meaning list at all is the `TALDRO_EMBEDDINGS=off` case, and it is the word list
    /// unchanged -- not an empty answer, and not an error.
    /// Mutation: return `vec![]` when `meanings.is_empty()` -> the length assertion fails.
    #[test]
    fn with_no_meaning_list_the_word_list_stands() {
        let a = Uuid::from_u128(1);
        let hits = fuse(&[a], &[], 10);
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].id, a);
        assert_eq!(hits[0].matched, Match::Word);
    }

    /// Two runs over the same data return the same list, in the same order, including where the
    /// scores tie: a client's search results must not shuffle when nothing changed.
    /// Mutation: drop the `.then(a.id.cmp(&b.id))` tiebreak -> this fails intermittently, which is
    /// why it runs a hundred times over a `HashMap` whose iteration order is randomised per
    /// process.
    #[test]
    fn the_order_is_total() {
        let ids: Vec<Uuid> = (1..=8).map(Uuid::from_u128).collect();
        let first = fuse(&ids[..4], &ids[4..], 10);
        for _ in 0..100 {
            let again = fuse(&ids[..4], &ids[4..], 10);
            assert_eq!(
                first.iter().map(|h| h.id).collect::<Vec<_>>(),
                again.iter().map(|h| h.id).collect::<Vec<_>>()
            );
        }
    }
}
