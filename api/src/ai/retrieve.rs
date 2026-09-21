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
/// How many recently changed items a prompt carries. "What did I add recently" is a question no
/// search term answers, so it is answered from its own block.
pub const RECENT_K: i64 = 10;
/// How many root items a prompt carries. "What is at the top level" is a question about shape.
pub const ROOTS_K: i64 = 20;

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

/// The three blocks a prompt carries, as one list.
///
/// One `Vec` and two boundaries rather than three `Vec`s, because `normalise_answer` needs EVERY
/// candidate as one slice -- that slice is what an id the model invented is checked against, and a
/// candidate that fell out of it would be an id a client could not open.
#[derive(Debug, Clone)]
pub struct Blocks {
    items: Vec<Candidate>,
    matches_end: usize,
    recent_end: usize,
}

impl Blocks {
    /// The three blocks, deduplicated across each other keeping the FIRST block an id appeared in,
    /// and capped at [`PROMPT_ITEM_CAP`] in total.
    ///
    /// First block wins, because an item the question matched is in the prompt for a better reason
    /// than that it was changed yesterday, and a model told the same item twice is a model
    /// counting it twice.
    pub fn new(matches: Vec<Candidate>, recent: Vec<Candidate>, roots: Vec<Candidate>) -> Blocks {
        let mut seen: std::collections::HashSet<Uuid> = std::collections::HashSet::new();
        let mut items = Vec::with_capacity(PROMPT_ITEM_CAP);
        let mut matches_end = 0usize;
        let mut recent_end = 0usize;
        for (block, list) in [matches, recent, roots].into_iter().enumerate() {
            for c in list {
                if items.len() == PROMPT_ITEM_CAP {
                    break;
                }
                if seen.insert(c.id()) {
                    items.push(c);
                }
            }
            match block {
                0 => {
                    matches_end = items.len();
                    recent_end = items.len();
                }
                1 => recent_end = items.len(),
                _ => {}
            }
        }
        Blocks {
            items,
            matches_end,
            recent_end,
        }
    }

    pub fn matches(&self) -> &[Candidate] {
        &self.items[..self.matches_end]
    }

    pub fn recent(&self) -> &[Candidate] {
        &self.items[self.matches_end..self.recent_end]
    }

    pub fn roots(&self) -> &[Candidate] {
        &self.items[self.recent_end..]
    }

    /// Every candidate the model was shown. What an answer's ids are checked against.
    pub fn all(&self) -> &[Candidate] {
        &self.items
    }

    /// The cited items, in the order the answer cited them. An id that is not a candidate cannot
    /// reach this -- `normalise_answer` dropped it -- so this is a lookup and not a second filter.
    pub fn cited(&self, ids: &[Uuid]) -> Vec<crate::ai::ask::AskItem> {
        ids.iter()
            .filter_map(|id| self.items.iter().find(|c| c.id() == *id))
            .map(|c| crate::ai::ask::AskItem {
                id: c.id(),
                name: c.item.name.clone(),
                path: c.path.clone(),
            })
            .collect()
    }
}

/// The three blocks of a prompt, hydrated in one pass.
///
/// The ids are deduplicated BEFORE the database is asked, so an item that matched the question and
/// was also changed yesterday is fetched once and, more to the point, reaches the model once.
pub async fn blocks(
    pool: &PgPool,
    inventory_id: Uuid,
    matched: Vec<Hit>,
    recent: Vec<Hit>,
    roots: Vec<Hit>,
) -> AppResult<Blocks> {
    let mut seen: std::collections::HashSet<Uuid> = std::collections::HashSet::new();
    let mut flat: Vec<Hit> = Vec::with_capacity(PROMPT_ITEM_CAP);
    let mut block_of: HashMap<Uuid, usize> = HashMap::new();
    for (block, list) in [matched, recent, roots].into_iter().enumerate() {
        for h in list {
            if flat.len() == PROMPT_ITEM_CAP {
                break;
            }
            if seen.insert(h.id) {
                block_of.insert(h.id, block);
                flat.push(h);
            }
        }
    }
    let hydrated = hydrate(pool, inventory_id, &flat).await?;
    let mut parts: [Vec<Candidate>; 3] = [Vec::new(), Vec::new(), Vec::new()];
    for c in hydrated {
        let block = block_of.get(&c.id()).copied().unwrap_or(0);
        parts[block].push(c);
    }
    let [matches, recent, roots] = parts;
    Ok(Blocks::new(matches, recent, roots))
}

/// The items a stored thread cited, read back now and under the caller's membership.
///
/// A thread holds ids and not copies, so this is where a conversation reopened a month later gets
/// the names and paths things have NOW. Scoped exactly as every other retrieval is: an item of
/// another inventory, a trashed one or a purged one is simply absent from the answer.
pub async fn cited_items(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, crate::ai::ask::AskItem>> {
    let mut out: HashMap<Uuid, crate::ai::ask::AskItem> = HashMap::new();
    if ids.is_empty() {
        return Ok(out);
    }
    let rows = sqlx::query!(
        r#"select id as "id!", name as "name!" from items
            where inventory_id = $1 and deleted_at is null and id = any($2)"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    let mut paths = paths_for(pool, inventory_id, ids).await?;
    for r in rows {
        out.insert(
            r.id,
            crate::ai::ask::AskItem {
                id: r.id,
                name: r.name,
                path: paths.remove(&r.id).unwrap_or_default(),
            },
        );
    }
    Ok(out)
}

/// The shortest word a question is looked up by. Below this a token is a preposition or an article
/// in some language, and matching it as a substring is noise in every language.
const MIN_WORD: usize = 4;
/// How many of a question's words are looked up beside the whole of it. The longest ones, because
/// across the thirteen languages this ships in the content word is the long one and the function
/// words are short -- which is a cheaper and more honest rule than a stop-word list per language.
const WORD_PATTERNS: usize = 4;

/// The word list: the same `ilike` over name, description and tags the item list uses, ordered by
/// how early and how exactly the term occurs.
///
/// The patterns are the whole term AND the longest words in it, because this one function serves two
/// very different callers. A search box sends "drill", where the whole term is the right pattern. An
/// ask sends a SENTENCE -- "where is the Cordless drill?" -- and `%where is the Cordless drill?%`
/// matches nothing at all, so with embeddings off the word half of an ask found nothing and the only
/// items in the prompt were the recently changed ones. A question therefore finds its items by its
/// words, and the ranking keeps whole-term matches above them.
///
/// No `escape` clause: `ilike any(array)` is the operator form and takes none, and backslash is
/// LIKE's default escape character anyway -- which is what [`escape_like`] already escapes with.
async fn word(pool: &PgPool, inventory_id: Uuid, term: &str, limit: i64) -> AppResult<Vec<Uuid>> {
    let patterns = patterns_for(term);
    let whole = escape_like(term);
    let rows = sqlx::query_scalar!(
        r#"select id as "id!" from items_view
            where inventory_id = $1 and deleted_at is null
              and (name ilike any($2::text[]) or description ilike any($2::text[])
                   or exists (select 1 from unnest(tags) t where t ilike any($2::text[])))
            order by (lower(name) = lower($3)) desc,
                     (lower(name) like lower($3) || '%') desc,
                     (name ilike $4) desc,
                     (description ilike $4) desc,
                     updated_at desc
            limit $5"#,
        inventory_id,
        &patterns,
        term,
        whole,
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// The `%...%` patterns a term is looked for under: the whole term, then the longest words in it
/// when there is more than one. A dictated paragraph must not become a forty-clause scan, so the
/// list is capped; ties keep the order the words were typed in, so two runs agree.
fn patterns_for(term: &str) -> Vec<String> {
    let mut out = vec![escape_like(term)];
    let mut words: Vec<&str> = term
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| w.chars().count() >= MIN_WORD)
        .collect();
    if words.len() < 2 && term.split_whitespace().count() < 2 {
        return out;
    }
    // Longest first, and a stable sort, so the order a person typed breaks every tie.
    words.sort_by_key(|w| std::cmp::Reverse(w.chars().count()));
    for w in words.into_iter().take(WORD_PATTERNS) {
        let p = escape_like(w);
        if !out.contains(&p) {
            out.push(p);
        }
    }
    out
}

/// The meaning list: pgvector's nearest neighbours, scoped and live.
///
/// `$2::text::vector` rather than a bound vector type, which is what keeps the `pgvector` crate
/// out of this crate; nothing here ever SELECTs a vector column, so `cargo sqlx prepare` never
/// meets its OID.
///
/// **Scoped twice, and both halves are load-bearing.** `e.inventory_id = $1` is the denormalised
/// column on the embedding row; `i.inventory_id = $1` is the item's own, through the join. They
/// can only disagree about a row that a bad migration, a restored backup or a future bug left
/// behind -- and when they do, each one excludes it from a different direction. Neither is
/// redundant and neither is decoration: losing the JOIN predicate would carry an item into an
/// inventory it does not belong to, which is a disclosure and not a bug.
///
/// `pub` for exactly one reason: through the HTTP route all THREE scopes of the meaning path (these
/// two and `hydrate`'s) hold at once, so deleting any single one of them changes nothing anybody
/// can observe -- the review found that `a_search_never_reaches_another_inventory`'s named mutation
/// does not go red. `each_scope_of_the_meaning_query_holds_on_its_own` calls this function
/// directly, where the two predicates are alone and one assertion each goes red.
pub async fn meaning(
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

    /// A one-word search is looked up by that word and nothing else; a QUESTION is looked up by its
    /// longest words as well, because `%where is the Cordless drill?%` matches nothing.
    /// Mutation: return only the whole-term pattern -> the question assertion fails, and with it the
    /// word half of every ask on a server with embeddings off.
    #[test]
    fn a_question_is_looked_up_by_its_words_and_a_search_term_is_not() {
        assert_eq!(patterns_for("drill"), ["%drill%"]);
        // A wildcard somebody typed is still a character, in the whole term and in each word.
        assert_eq!(patterns_for("50%"), ["%50\\%%"]);
        let q = patterns_for("where is the Cordless drill?");
        assert_eq!(
            q[0], "%where is the Cordless drill?%",
            "the whole term leads"
        );
        assert_eq!(
            &q[1..],
            ["%Cordless%", "%where%", "%drill%"],
            "longest first, ties in the order they were typed: {q:?}"
        );
        // German, where the content word is the long one and every function word is under four
        // characters -- the reason the rule is length and not a stop-word list per language.
        assert_eq!(
            patterns_for("wo ist die Bohrmaschine?"),
            ["%wo ist die Bohrmaschine?%", "%Bohrmaschine%"]
        );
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
