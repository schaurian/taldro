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

/// The three blocks a prompt carries: every candidate once, and each block's own list of them.
///
/// One `Vec` of candidates, because `normalise_answer` needs EVERY candidate as one slice -- that
/// slice is what an id the model invented is checked against, and a candidate that fell out of it
/// would be an id a client could not open. Beside it, each block keeps its OWN members in its OWN
/// order, as positions in that `Vec` -- including the members an earlier block already wrote out.
///
/// That second half is the fix for #289 and #290. The blocks used to be cut out of the one list,
/// so an item belonged to the first block it appeared in and to no other. In an inventory of
/// twenty items or fewer the meaning search returns every item (a nearest-neighbour query returns
/// its k nearest whatever the distance), so every item landed in "Items that match the question"
/// and the prompt went on to say `Recently changed: - (none)` and `At the top level: - (none)`.
/// On staging that was a model told the top level is empty while three lines said `top level`
/// (one answer of three came back as `,` citing nothing), and a model with no recency order at all
/// honestly refusing to say what was added last.
#[derive(Debug, Clone)]
pub struct Blocks {
    items: Vec<Candidate>,
    /// Per block, in the block's order: the position of each member in `items`, and whether an
    /// earlier block already wrote it out.
    lines: [Vec<(usize, bool)>; 3],
}

/// One line of one block.
#[derive(Debug, Clone, Copy)]
pub struct Line<'a> {
    pub candidate: &'a Candidate,
    /// An earlier block wrote this item out in full; this block names it and says so, rather than
    /// writing it out a second time or leaving it out.
    pub above: bool,
}

impl Line<'_> {
    pub fn id(&self) -> Uuid {
        self.candidate.id()
    }
}

impl Blocks {
    /// The three blocks. Each item is written out ONCE, in the first block it belongs to, and the
    /// whole prompt holds at most [`PROMPT_ITEM_CAP`] items written out; a later block that also
    /// holds an item names it as `above`, in its own place in that block's order.
    ///
    /// First block wins the full line, because an item the question matched is in the prompt for
    /// a better reason than that it was changed yesterday, and a model told the same item twice
    /// is a model counting it twice. But no block LOSES a member to an earlier one: "Recently
    /// changed" is an order and "At the top level" is a set, and either one with holes in it is a
    /// false statement about this inventory.
    pub fn new(matches: Vec<Candidate>, recent: Vec<Candidate>, roots: Vec<Candidate>) -> Blocks {
        let mut at: HashMap<Uuid, usize> = HashMap::new();
        let mut items = Vec::with_capacity(PROMPT_ITEM_CAP);
        let mut lines: [Vec<(usize, bool)>; 3] = [Vec::new(), Vec::new(), Vec::new()];
        for (block, list) in [matches, recent, roots].into_iter().enumerate() {
            let mut in_block: std::collections::HashSet<Uuid> = std::collections::HashSet::new();
            for c in list {
                if !in_block.insert(c.id()) {
                    continue;
                }
                match at.get(&c.id()) {
                    Some(&i) => lines[block].push((i, true)),
                    None if items.len() < PROMPT_ITEM_CAP => {
                        at.insert(c.id(), items.len());
                        lines[block].push((items.len(), false));
                        items.push(c);
                    }
                    // Over the cap: not in the prompt at all, and so not in this block either.
                    None => {}
                }
            }
        }
        Blocks { items, lines }
    }

    fn block(&self, block: usize) -> Vec<Line<'_>> {
        self.lines[block]
            .iter()
            .map(|&(i, above)| Line {
                candidate: &self.items[i],
                above,
            })
            .collect()
    }

    /// The items that match the question, best first. Always written out: nothing comes before it.
    pub fn matches(&self) -> Vec<Line<'_>> {
        self.block(0)
    }

    /// The most recently changed items, MOST RECENT FIRST, whichever block wrote them out.
    pub fn recent(&self) -> Vec<Line<'_>> {
        self.block(1)
    }

    /// The items with no container, whichever block wrote them out.
    pub fn roots(&self) -> Vec<Line<'_>> {
        self.block(2)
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
/// was also changed yesterday is fetched once. Each block then gets back every member it asked
/// for, in its own order -- [`Blocks::new`] decides which block writes an item out.
pub async fn blocks(
    pool: &PgPool,
    inventory_id: Uuid,
    matched: Vec<Hit>,
    recent: Vec<Hit>,
    roots: Vec<Hit>,
) -> AppResult<Blocks> {
    let lists = [matched, recent, roots];
    let mut seen: std::collections::HashSet<Uuid> = std::collections::HashSet::new();
    let mut flat: Vec<Hit> = Vec::with_capacity(PROMPT_ITEM_CAP);
    'fill: for list in &lists {
        for h in list {
            if flat.len() == PROMPT_ITEM_CAP {
                break 'fill;
            }
            if seen.insert(h.id) {
                flat.push(*h);
            }
        }
    }
    let hydrated: HashMap<Uuid, Candidate> = hydrate(pool, inventory_id, &flat)
        .await?
        .into_iter()
        .map(|c| (c.id(), c))
        .collect();
    let [matches, recent, roots] = lists.map(|list| {
        list.iter()
            .filter_map(|h| hydrated.get(&h.id).cloned())
            .collect::<Vec<_>>()
    });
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
///
/// The tags are matched in `item_tags` as ONE set -- the inventory's tags that match, hashed once
/// -- and not through `items_view.tags`, which is a per-row subquery: a term that matched no name
/// ran it for every item of the inventory, 18 871 index scans and about 60 of the 80 ms a search
/// took at 20 000 items (perf-api PR). `kind = 'tag'` is the view's own filter, so a number is no
/// more a word here than it was. `pub` for `tests/search_plan.rs`, which counts those scans.
pub async fn word(
    exec: impl sqlx::PgExecutor<'_>,
    inventory_id: Uuid,
    term: &str,
    limit: i64,
) -> AppResult<Vec<Uuid>> {
    let patterns = patterns_for(term);
    let whole = escape_like(term);
    let rows = sqlx::query_scalar!(
        r#"select id as "id!" from items
            where inventory_id = $1 and deleted_at is null
              and (name ilike any($2::text[]) or description ilike any($2::text[])
                   or id in (select t.item_id from item_tags t
                              where t.inventory_id = $1 and t.kind = 'tag'
                                and t.tag ilike any($2::text[])))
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
    .fetch_all(exec)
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
/// `model` is the embedder's own id, and only its rows are read (`e.model = $4`). A row another
/// model wrote is a vector in a different space: its distance to this query is a number that
/// means nothing, and until the boot backfill rewrites it such a row would be ranked as though it
/// did.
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
    model: &str,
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
              and e.model = $4
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit,
        model
    )
    .fetch_all(pool)
    .await?;
    Ok(rows)
}

/// The nearest items AND how near, for a route that has to decide whether to make a claim.
///
/// [`meaning`] returns an ORDER, which is all reciprocal-rank fusion needs. Find-by-photo needs
/// the number itself: its whole answer is "is the best one far enough ahead of the second", and
/// a rank cannot say that. `1 - (a <=> b)` is the cosine similarity, because both vectors are
/// L2-normalised by [`crate::ai::embed::bert::BertEmbedder`].
///
/// **Scoped twice, and both halves are load-bearing** -- the same two predicates [`meaning`]
/// carries, for the same reason and with the same warning: `e.inventory_id = $1` is the
/// denormalised column on the embedding row and `i.inventory_id = $1` is the item's own through
/// the join; losing either carries an item into an inventory it does not belong to, which is a
/// disclosure and not a bug. `api/tests/find_scope.rs` calls this function DIRECTLY, because
/// through the route all three scopes hold at once and a route-level mutation goes green.
///
/// Only `model`'s rows, for [`meaning`]'s reason -- and more so here, where the score itself is
/// the answer and a stale model's cosine would be compared against `find::FLOOR`.
pub async fn meaning_scored(
    pool: &PgPool,
    inventory_id: Uuid,
    query_vector: &[f32],
    model: &str,
    limit: i64,
) -> AppResult<Vec<(Uuid, f32)>> {
    let rows = sqlx::query!(
        r#"select e.item_id as "id!",
                  (1 - (e.text_vec <=> $2::text::vector))::float4 as "score!"
             from item_embeddings e
             join items i on i.id = e.item_id
            where e.inventory_id = $1
              and i.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
              and e.model = $4
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit,
        model
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.score)).collect())
}

/// `meaning_scored` for many query vectors in ONE statement: each vector's own nearest `limit`,
/// through a lateral join over the unnested vectors, so a batch is one round trip and not one per
/// vector (#456). The answer is one list per vector, in the vectors' order, each closest first --
/// exactly what `meaning_scored` answers for that vector alone, with the same two scopes.
pub async fn meaning_scored_many(
    pool: &PgPool,
    inventory_id: Uuid,
    query_vectors: &[Vec<f32>],
    model: &str,
    limit: i64,
) -> AppResult<Vec<Vec<(Uuid, f32)>>> {
    let mut out = vec![Vec::new(); query_vectors.len()];
    if query_vectors.is_empty() {
        return Ok(out);
    }
    let literals: Vec<String> = query_vectors
        .iter()
        .map(|v| crate::ai::embed::vector_literal(v))
        .collect();
    let rows = sqlx::query!(
        r#"select q.ord as "ord!",
                  n.id as "id!",
                  n.score as "score!"
             from unnest($2::text[]) with ordinality as q(vec, ord)
             cross join lateral (
                   select e.item_id as id,
                          (1 - (e.text_vec <=> q.vec::vector))::float4 as score,
                          e.text_vec <=> q.vec::vector as distance
                     from item_embeddings e
                     join items i on i.id = e.item_id
                    where e.inventory_id = $1
                      and i.inventory_id = $1
                      and i.deleted_at is null
                      and e.text_vec is not null
                      and e.model = $4
                    order by e.text_vec <=> q.vec::vector
                    limit $3
             ) n
            order by q.ord, n.distance"#,
        inventory_id,
        &literals,
        limit,
        model
    )
    .fetch_all(pool)
    .await?;
    for r in rows {
        // `with ordinality` counts from 1.
        let slot = usize::try_from(r.ord - 1).map_err(|e| AppError::Internal(e.into()))?;
        out[slot].push((r.id, r.score));
    }
    Ok(out)
}

/// Both lists, merged. `embeddings` is `None` when `TALDRO_EMBEDDINGS=off`, and then this is the
/// word list and nothing else -- a narrower answer, never an error and never an empty one.
///
/// No floor: every nearest neighbour is fused. The prompt behind `ask` wants its candidates whatever
/// their distance; the search a PERSON reads cuts them with [`hits_above`].
pub async fn hits(
    pool: &PgPool,
    embeddings: Option<&crate::ai::embed::store::Embeddings>,
    inventory_id: Uuid,
    query: &str,
    limit: usize,
) -> AppResult<Vec<Hit>> {
    hits_above(pool, embeddings, inventory_id, query, limit, None).await
}

/// [`hits`], with the meaning list cut at a cosine `floor` BEFORE it is fused: a neighbour below it
/// is not a meaning hit at all, so it neither appears on its own nor adds to a word hit's rank.
/// `None` is no cut. `search::MEANING_FLOOR` is the one caller with a number.
pub async fn hits_above(
    pool: &PgPool,
    embeddings: Option<&crate::ai::embed::store::Embeddings>,
    inventory_id: Uuid,
    query: &str,
    limit: usize,
    floor: Option<f32>,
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
                Ok(v) => match floor {
                    None => {
                        meaning(pool, inventory_id, &v, e.embedder().model(), limit as i64).await?
                    }
                    // The scored twin of the same query, same scopes, same order; the floor is the
                    // only difference, so a cut list is always a prefix of the uncut one.
                    Some(floor) => {
                        meaning_scored(pool, inventory_id, &v, e.embedder().model(), limit as i64)
                            .await?
                            .into_iter()
                            .filter(|(_, score)| *score >= floor)
                            .map(|(id, _)| id)
                            .collect()
                    }
                },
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

/// How many of the previous question's hits a follow-up adds to its own.
pub const FOLLOW_UP_K: usize = 10;

/// An ask's "items that match the question": [`hits`] of the question, and on a follow-up the
/// previous turn's items after them -- the ids it cited or proposed (`referenced`), then the hits
/// of the previous question. "No, the other one" names nothing; the drill it means was a
/// candidate of the turn before, and is one again (#460, ruling 5a).
///
/// The added ones rank below every hit of the question itself: they are context, not a match.
/// `referenced` ids are only ever scoped later, by [`hydrate`]: one that is gone or belongs to
/// another inventory is simply not a candidate.
pub async fn hits_for_turn(
    pool: &PgPool,
    embeddings: Option<&crate::ai::embed::store::Embeddings>,
    inventory_id: Uuid,
    question: &str,
    previous_question: Option<&str>,
    referenced: &[Uuid],
) -> AppResult<Vec<Hit>> {
    let mut out = hits(pool, embeddings, inventory_id, question, TOP_K).await?;
    if previous_question.is_none() && referenced.is_empty() {
        return Ok(out);
    }
    let floor = out
        .iter()
        .map(|h| h.score)
        .fold(1.0 / (RRF_K + 1.0), f32::min)
        * 0.5;
    let mut seen: std::collections::HashSet<Uuid> = out.iter().map(|h| h.id).collect();
    for id in referenced {
        if seen.insert(*id) {
            out.push(Hit {
                id: *id,
                score: floor,
                matched: Match::Word,
            });
        }
    }
    if let Some(q) = previous_question {
        for h in hits(pool, embeddings, inventory_id, q, FOLLOW_UP_K).await? {
            if seen.insert(h.id) {
                out.push(Hit {
                    id: h.id,
                    score: h.score * floor,
                    matched: h.matched,
                });
            }
        }
    }
    Ok(out)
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
///
/// MOST RECENT FIRST, and the order is part of the prompt's contract: the block's heading says so,
/// and for items changed within the same minute it is the only order the model has.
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

/// The item NAMES a find shows the provider, most recently touched first (#342).
///
/// The whole of what this feature tells a third party about an inventory, and it is deliberately
/// the thinnest read in this module: **names only** -- no id, no description, no property, no
/// quantity, no path, no photograph -- **live only**, and **capped by the caller**
/// (`find::SAMPLE_NAMES`). It is what lets the provider answer "this inventory would call that a
/// Bohrmaschine"; it is not enough for it to answer anything else about the inventory, and that
/// is the point.
///
/// `deleted_at is null` is load-bearing and not hygiene: a trashed item is not a thing you have,
/// so its name must not steer a search for what you do have, and a name in the trash is the one
/// thing about an inventory somebody has already asked to stop seeing. `inventory_id = $1` is the
/// same rule as everywhere else in this module -- a name that reached a prompt has left its
/// inventory whatever the model then did with it.
///
/// `updated_at desc, id desc` and not `updated_at desc` alone: two items saved in the same
/// millisecond would otherwise make the prompt -- and so the provider's answer, and so the
/// search -- depend on which row Postgres felt like returning first.
pub async fn recent_names(pool: &PgPool, inventory_id: Uuid, limit: i64) -> AppResult<Vec<String>> {
    let names = sqlx::query_scalar!(
        r#"select name as "name!" from items_view
            where inventory_id = $1 and deleted_at is null
            order by updated_at desc, id desc limit $2"#,
        inventory_id,
        limit
    )
    .fetch_all(pool)
    .await?;
    // Trimmed, empties dropped, each distinct name once: a prompt line per duplicate spends
    // tokens to tell the model the same thing twice. The order of first appearance is kept.
    let mut seen: std::collections::HashSet<String> = std::collections::HashSet::new();
    Ok(names
        .into_iter()
        .map(|n| n.trim().to_owned())
        .filter(|n| !n.is_empty() && seen.insert(n.clone()))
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
    exec: impl sqlx::PgExecutor<'_>,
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
    .fetch_all(exec)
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
                  image_mime, image_size, image_width, image_height, image_updated_at, number, has_purchase as "has_purchase!", purchase_price_minor, purchase_currency, purchase_purchased_on, purchase_shop, purchase_warranty_until, purchase_warranty_source, purchase_receipt_id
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

    fn candidate(n: u128, name: &str) -> Candidate {
        let at = time::OffsetDateTime::from_unix_timestamp(1_760_000_000).expect("a date");
        Candidate {
            item: ItemDto {
                id: Uuid::from_u128(n),
                inventory_id: Uuid::from_u128(7),
                parent_id: None,
                name: name.to_owned(),
                description: String::new(),
                quantity: 1,
                number: None,
                tags: Vec::new(),
                properties: BTreeMap::new(),
                image: None,
                child_count: 0,
                deleted_at: None,
                created_at: at,
                updated_at: at,
                purchase: None,
            },
            path: Vec::new(),
            score: 0.0,
            matched: Match::Word,
        }
    }

    fn names(lines: &[Line<'_>]) -> Vec<(String, bool)> {
        lines
            .iter()
            .map(|l| (l.candidate.item.name.clone(), l.above))
            .collect()
    }

    /// **MUST-RUN mutation (#289, #290).** An item the question matched is written out once, and
    /// every LATER block it belongs to still lists it, in that block's own order, marked `above`.
    /// This is the small-inventory case from staging: every item matched, and "Recently changed"
    /// and "At the top level" came out as `- (none)`.
    /// Mutation: skip an id that is already in `items` instead of pushing `(i, true)` -- the old
    /// "first block wins, later blocks lose it" -- and the recency and root assertions read `[]`.
    #[test]
    fn a_later_block_keeps_every_member_an_earlier_block_wrote_out() {
        let (garage, drill, pot, cellar) = (
            candidate(1, "Garage"),
            candidate(2, "Drill"),
            candidate(3, "Pot"),
            candidate(4, "Cellar"),
        );
        let blocks = Blocks::new(
            vec![garage.clone(), drill.clone(), pot.clone(), cellar.clone()],
            // Most recent first: the pot, then the drill.
            vec![pot.clone(), drill.clone()],
            vec![cellar.clone(), garage.clone()],
        );
        assert_eq!(blocks.all().len(), 4, "each item is written out once");
        assert!(blocks.matches().iter().all(|l| !l.above));
        assert_eq!(
            names(&blocks.recent()),
            [("Pot".to_owned(), true), ("Drill".to_owned(), true)],
            "the recency block keeps its members and their order"
        );
        assert_eq!(
            names(&blocks.roots()),
            [("Cellar".to_owned(), true), ("Garage".to_owned(), true)],
            "the top level is never emptied by a match"
        );
    }

    /// A later block mixes the two kinds of line in ITS order: an item only it holds is written
    /// out where it stands, between the ones written out above. And an id twice in one block is
    /// one line.
    /// Mutation: append the `above` lines after the new ones -> the order assertion fails.
    #[test]
    fn a_block_keeps_its_own_order_across_both_kinds_of_line() {
        let (a, b, c) = (candidate(1, "A"), candidate(2, "B"), candidate(3, "C"));
        let blocks = Blocks::new(
            vec![b.clone()],
            vec![a.clone(), b.clone(), b.clone(), c.clone()],
            vec![],
        );
        assert_eq!(
            names(&blocks.recent()),
            [
                ("A".to_owned(), false),
                ("B".to_owned(), true),
                ("C".to_owned(), false)
            ]
        );
        assert!(blocks.roots().is_empty());
    }

    /// The cap counts items written out, not lines: forty items in the prompt at most, and a later
    /// block still names the ones that are in it -- but never one the cap left out.
    /// Mutation: count `above` lines against the cap -> the recency length assertion fails.
    #[test]
    fn the_cap_counts_items_and_never_admits_one_it_left_out() {
        let many: Vec<Candidate> = (0..45u128)
            .map(|n| candidate(n + 100, &format!("thing {n}")))
            .collect();
        let recent: Vec<Candidate> = many[..10].to_vec();
        let late = candidate(999, "late");
        let blocks = Blocks::new(many.clone(), recent, vec![late, many[44].clone()]);
        assert_eq!(blocks.all().len(), PROMPT_ITEM_CAP);
        assert_eq!(
            blocks.recent().len(),
            10,
            "every recent item is in the prompt"
        );
        assert!(
            blocks.roots().is_empty(),
            "over the cap is out of the prompt, in every block: {:?}",
            names(&blocks.roots())
        );
    }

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
