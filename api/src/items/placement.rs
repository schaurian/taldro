//! Where does this belong? (#374): the place a new item is offered, pre-filled, before it exists.
//!
//! Free. Nothing here calls a provider, reserves an AI action or writes a row: the neighbours come
//! from this server's own embeddings (or its word search), and the tree is the inventory's own.
//! The rules are the spec's (`docs/superpowers/specs/2026-09-25-where-does-this-belong-design.md`):
//! the box its likes already live in; else the newest box; else nothing.

use std::collections::{BTreeMap, HashMap};

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use uuid::Uuid;

use crate::AppState;
use crate::ai::find::FindMatch;
use crate::ai::retrieve;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::PathEntry;

/// The new item's words, as the form holds them right now. Nothing else: the place is what is
/// being asked for, and the photograph is not needed -- a draft has already turned it into words.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct PlacementRequest {
    /// May be empty: empty words skip the likes and answer the newest box.
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub properties: BTreeMap<String, String>,
}

/// Which rule chose the place, and therefore which sentence explains it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlacementRule {
    /// Most of the things most like this are in `place`.
    Likes,
    /// Most of the things most like this are not in a box; `place` is null.
    Top,
    /// Nothing alike decided; `place` is the box created most recently.
    Newest,
}

/// A box, as the new-item form shows it: its name, its number, and where it is.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlacementBox {
    pub id: Uuid,
    pub name: String,
    pub number: Option<String>,
    /// The box's ancestors, root first, parent last -- `GET /items/{id}`'s shape. Empty for a box
    /// at the top level.
    pub path: Vec<PathEntry>,
}

/// The place to pre-fill, and why.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct Placement {
    pub rule: PlacementRule,
    /// The box. Null only when `rule` is `top`.
    pub place: Option<PlacementBox>,
    /// How many of the neighbours that counted are in the chosen place. 0 for `newest`.
    pub likes: u32,
    /// How many neighbours counted at all. 0 for `newest`.
    pub of: u32,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct PlacementAnswer {
    /// Null when this inventory has no box: the form keeps the top level.
    pub suggestion: Option<Placement>,
}

/// Where a new item with these words most likely belongs, in this inventory.
///
/// `Editor`, because only an editor creates and the answer has no other use. A read: nothing is
/// written, nothing is billed, nothing moves -- the client pre-fills a field and the person saves.
#[utoipa::path(post, path = "/inventories/{inv}/placement", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = PlacementRequest,
    responses((status = 200, description = "The place to pre-fill and why, or null when this inventory has no box", body = PlacementAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the default body limit", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody)))]
pub async fn suggest_placement(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<PlacementRequest>,
) -> AppResult<Json<PlacementAnswer>> {
    let suggestion = suggest(&state, m.inventory_id, &req).await?;
    let rule = match &suggestion {
        Some(p) => match p.rule {
            PlacementRule::Likes => "likes",
            PlacementRule::Top => "top",
            PlacementRule::Newest => "newest",
        },
        None => "none",
    };
    // The live mix of rules; no content. How often rule 1 decides is the number that says
    // whether tier two would ever pay for itself (spec, *Tier two is deferred*).
    metrics::counter!("taldro_placements_total", "rule" => rule).increment(1);
    Ok(Json(PlacementAnswer { suggestion }))
}

/// The three rules, in order: the likes, the newest box, nothing.
pub async fn suggest(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<Option<Placement>> {
    let words = crate::ai::find::term(&req.name, &req.description, &req.properties);
    if !words.is_empty() {
        let (neighbours, matched) = neighbours(state, inventory_id, req, &words).await?;
        match vote(&neighbours, matched) {
            Vote::Box { id, likes, of } => {
                if let Some(place) = describe(&state.pool, inventory_id, id).await? {
                    return Ok(Some(Placement {
                        rule: PlacementRule::Likes,
                        place: Some(place),
                        likes,
                        of,
                    }));
                }
            }
            Vote::Top { likes, of } => {
                return Ok(Some(Placement {
                    rule: PlacementRule::Top,
                    place: None,
                    likes,
                    of,
                }));
            }
            Vote::Nothing => {}
        }
    }
    if let Some(id) = newest_box(&state.pool, inventory_id).await?
        && let Some(place) = describe(&state.pool, inventory_id, id).await?
    {
        return Ok(Some(Placement {
            rule: PlacementRule::Newest,
            place: Some(place),
            likes: 0,
            of: 0,
        }));
    }
    Ok(None)
}

/// The nearest items and where they are. Meaning when this server has embeddings and the words
/// embed; otherwise the word search over the NAME alone.
///
/// Only the current model's rows are asked (`retrieve::meaning_scored`'s `model`), as find asks:
/// [`NEIGHBOUR_FLOOR`] is a cosine of THIS model, and a stale row's score is on another scale.
async fn neighbours(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
    words: &str,
) -> AppResult<(Vec<Neighbour>, FindMatch)> {
    let (scored, matched) = match state.embeddings.as_deref() {
        Some(embeddings) => {
            let text = crate::ai::embed::query_text(words);
            let embedder = embeddings.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => (
                    retrieve::meaning_scored(
                        &state.pool,
                        inventory_id,
                        &v,
                        embeddings.embedder().model(),
                        NEIGHBOURS,
                    )
                    .await?,
                    FindMatch::Meaning,
                ),
                // A model that failed on one query is a narrower answer, not a failed request.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a placement failed; word neighbours only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    by_words(state, inventory_id, req).await?
                }
            }
        }
        None => by_words(state, inventory_id, req).await?,
    };
    let ids: Vec<Uuid> = scored.iter().map(|(id, _)| *id).collect();
    let places = places(&state.pool, inventory_id, &ids).await?;
    let neighbours = scored
        .into_iter()
        .filter_map(|(id, score)| {
            places.get(&id).map(|parent| Neighbour {
                score,
                parent: *parent,
            })
        })
        .collect();
    Ok((neighbours, matched))
}

/// The word search's best for the name alone. A description's words would match everything
/// that shares an adjective with it.
async fn by_words(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<(Vec<(Uuid, f32)>, FindMatch)> {
    let name = crate::ai::find::term(&req.name, "", &BTreeMap::new());
    if name.is_empty() {
        return Ok((Vec::new(), FindMatch::Words));
    }
    let hits = retrieve::hits(&state.pool, None, inventory_id, &name, NEIGHBOURS as usize).await?;
    Ok((
        hits.into_iter().map(|h| (h.id, h.score)).collect(),
        FindMatch::Words,
    ))
}

/// How many nearest items are asked. The issue's "7 of the 8": enough that the nearest thing
/// somewhere else is usually in view to measure the lead against, few enough that the eighth is
/// still about the same kind of thing.
pub const NEIGHBOURS: i64 = 8;

/// The nearest thing must be at least this alike, as a cosine similarity of THIS model, or
/// nothing is alike enough to say where the new one goes.
///
/// Measured 2026-09-28 by `api/tests/placement_calibrate.rs`, real model, the handler's own
/// embedding path (`query: ` probe against `passage: ` rows, boxes taking a neighbour slot and not
/// voting): 98 German probes -- 52 items left out of three households, 46 short names typed as a
/// person types them, 11 of those for things that belong in none of the boxes -- and 6 English
/// names. The households: six boxes of cables, batteries, tools, kitchen things, first aid and
/// Christmas; the kitchen cupboard and toolbox staging answered `newest` for; a shelf of near
/// duplicates ("Bohrmaschine 2"). Right / wrong / abstained, German:
///
/// ```text
/// floor  margin  right wrong none   English
/// 0.850  0.010     33     5   60    3/0/3
/// 0.855  0.010     30     1   67    3/0/3
/// 0.860  0.000     29     1   68    2/0/4
/// 0.860  0.005     29     0   69    2/0/4
/// 0.860  0.010     29     0   69    2/0/4   <- chosen
/// 0.860  0.015     27     0   71    2/0/4
/// 0.865  0.010     25     0   73    2/0/4
/// 0.870  0.010     24     0   74    2/0/4
/// the rule #412 shipped (two likes at or above 0.85, most weight, more than half):
///                  19     0   79    2/0/4   -- 0 of the 9 kitchen/toolbox names
/// ```
///
/// Chosen as the cell with the most right answers and no wrong one whose neighbours hold at most
/// one wrong answer: it sits on a plateau (0.86 at margin 0.005 is the same, 0.855 is one wrong).
/// Wrong is the error that costs trust; abstaining costs a tap and hands over to the newest box.
///
/// Why the rule changed and not just the number: this model's cosines are compressed. A short
/// German name scores 0.76-0.82 against things it has nothing to do with and 0.85-0.90 against
/// its nearest like, and its SECOND like is usually back in the 0.80s ("Suppentopf": Kochtopf
/// 0.866, Bratpfanne 0.811, Schraubendreher 0.798). Two likes at or above 0.85 happens only for
/// near duplicates, which is what the first calibration measured (items left out of a household
/// of "HDMI-Kabel 2 m" and "HDMI-Kabel 5 m"); for a name as a person types it the old rule never
/// answered. What does separate is the gap between the nearest thing and the nearest thing
/// somewhere else: [`NEIGHBOUR_MARGIN`].
///
/// Like `find`'s numbers they belong to `crate::ai::embed::bert::MODEL_ID` and to nothing else.
pub const NEIGHBOUR_FLOOR: f32 = 0.86;

/// ...and at least this much more alike than the nearest thing in any OTHER place. A tie between
/// two places is not a place; "Wasserpumpenzange" is 0.8218 from the pliers and 0.8200 from the
/// whisk, and the model is saying it cannot tell.
pub const NEIGHBOUR_MARGIN: f32 = 0.01;

/// At least this many neighbours must have been looked at. One item in the whole inventory is an
/// anecdote with nothing to compare it against.
pub const MIN_OF: u32 = 2;

/// The word path's rule: a place needs at least this many likes. One is an anecdote.
pub const MIN_LIKES: u32 = 2;

/// ...and strictly more than this share of the votes. Half is a tie.
pub const MAJORITY: f32 = 0.5;

/// One nearest item, reduced to what the vote needs: how near, and where it is.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Neighbour {
    pub score: f32,
    /// Its direct parent -- the innermost box. `None` is the top level.
    pub parent: Option<Uuid>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Vote {
    Box { id: Uuid, likes: u32, of: u32 },
    Top { likes: u32, of: u32 },
    Nothing,
}

/// [`vote_with`] at [`NEIGHBOUR_FLOOR`] and [`NEIGHBOUR_MARGIN`].
pub fn vote(neighbours: &[Neighbour], matched: FindMatch) -> Vote {
    vote_with(neighbours, matched, NEIGHBOUR_FLOOR, NEIGHBOUR_MARGIN)
}

/// Where the likes live, if anywhere clearly. `neighbours` arrive nearest first, as
/// `retrieve::meaning_scored` returns them, and hold only the ones that may vote (`places`).
///
/// Meaning: the nearest neighbour decides, if it is at least `floor` alike and at least `margin`
/// more alike than the nearest neighbour in any other place. `likes` is how many neighbours in a
/// row, nearest first, are in that place; `of` is those plus the first one elsewhere -- "3 of the
/// 4 things most like this are in it". Words: no floor and one vote each (reciprocal-rank scores
/// are not similarities); the place with the most votes wins with at least [`MIN_LIKES`] of them
/// and strictly more than [`MAJORITY`]. `floor` and `margin` are parameters only so the
/// calibration can sweep them.
pub fn vote_with(neighbours: &[Neighbour], matched: FindMatch, floor: f32, margin: f32) -> Vote {
    let near = &neighbours[..neighbours.len().min(NEIGHBOURS as usize)];
    if matched == FindMatch::Words {
        return by_count(near);
    }
    let Some(nearest) = near.first() else {
        return Vote::Nothing;
    };
    if nearest.score < floor {
        return Vote::Nothing;
    }
    let rival = near.iter().find(|n| n.parent != nearest.parent);
    if let Some(r) = rival
        && nearest.score - r.score < margin
    {
        return Vote::Nothing;
    }
    let likes = near
        .iter()
        .take_while(|n| n.parent == nearest.parent)
        .count() as u32;
    let of = likes + u32::from(rival.is_some());
    if of < MIN_OF {
        return Vote::Nothing;
    }
    winner(nearest.parent, likes, of)
}

/// The word path's vote: one each, the most votes wins with a clear majority.
fn by_count(near: &[Neighbour]) -> Vote {
    if near.is_empty() {
        return Vote::Nothing;
    }
    let of = near.len() as u32;
    // First seen first: the neighbours arrive nearest first, so on equal votes the place the
    // nearest one named stays in front.
    let mut tally: Vec<(Option<Uuid>, u32)> = Vec::new();
    for n in near {
        match tally.iter_mut().find(|(p, _)| *p == n.parent) {
            Some(t) => t.1 += 1,
            None => tally.push((n.parent, 1)),
        }
    }
    let mut best = tally[0];
    for t in &tally[1..] {
        if t.1 > best.1 {
            best = *t;
        }
    }
    let (place, likes) = best;
    if likes < MIN_LIKES || likes as f32 <= of as f32 * MAJORITY {
        return Vote::Nothing;
    }
    winner(place, likes, of)
}

fn winner(place: Option<Uuid>, likes: u32, of: u32) -> Vote {
    match place {
        Some(id) => Vote::Box { id, likes, of },
        None => Vote::Top { likes, of },
    }
}

/// Where each of these neighbours is, for the ones that may vote: live, of THIS inventory, not
/// a box themselves, and not in a trashed box. A neighbour missing from the map does not vote.
/// `None` in the map is the top level.
pub async fn places(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, Option<Uuid>>> {
    if ids.is_empty() {
        return Ok(HashMap::new());
    }
    let rows = sqlx::query!(
        r#"select i.id as "id!", i.parent_id
             from items i
             left join items p on p.id = i.parent_id
            where i.inventory_id = $1
              and i.id = any($2)
              and i.deleted_at is null
              and (i.parent_id is null or p.deleted_at is null)
              and not exists (select 1 from items c
                               where c.parent_id = i.id and c.deleted_at is null)"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.parent_id)).collect())
}

/// The box created most recently, tie-broken by the one touched most recently (its newest live
/// child's `updated_at`), then by id. A box is an item holding at least one live item, which is
/// why the statement starts from the children: an empty item is never a box here.
///
/// Scoped twice: `c.inventory_id` and `b.inventory_id`. The composite foreign key makes either
/// one sufficient; both are written so the statement reads as scoped without knowing that.
pub async fn newest_box(pool: &PgPool, inventory_id: Uuid) -> AppResult<Option<Uuid>> {
    let id = sqlx::query_scalar!(
        r#"select b.id as "id!"
             from items c
             join items b on b.id = c.parent_id
            where c.inventory_id = $1
              and b.inventory_id = $1
              and c.deleted_at is null
              and b.deleted_at is null
            group by b.id, b.created_at
            order by b.created_at desc, max(c.updated_at) desc, b.id desc
            limit 1"#,
        inventory_id
    )
    .fetch_optional(pool)
    .await?;
    Ok(id)
}

/// A live box of this inventory as the form shows it. `None` for anything else -- the third lock
/// behind the two statements above.
pub async fn describe(
    pool: &PgPool,
    inventory_id: Uuid,
    id: Uuid,
) -> AppResult<Option<PlacementBox>> {
    let row = sqlx::query!(
        r#"select id as "id!", name as "name!", number
             from items_view
            where inventory_id = $1 and id = $2 and deleted_at is null"#,
        inventory_id,
        id
    )
    .fetch_optional(pool)
    .await?;
    let Some(row) = row else {
        return Ok(None);
    };
    let mut paths = retrieve::paths_for(pool, inventory_id, &[row.id]).await?;
    Ok(Some(PlacementBox {
        id: row.id,
        name: row.name,
        number: row.number,
        path: paths.remove(&row.id).unwrap_or_default(),
    }))
}
