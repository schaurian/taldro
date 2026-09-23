//! Finding an item you already have, from a photograph (#342).
//!
//! One provider call -- the DRAFT's call, with the draft's prompt and the draft's schema, reused
//! and not forked -- then the draft becomes a search term and this inventory's own embeddings
//! answer it. Everything about money is `ai::ledger`'s and nothing about it is written here.
//!
//! The five numbers of the `sure` rule live here and nowhere else, beside the measurement they
//! came from (`api/tests/fixtures/find_calibration.json`, re-measured by
//! `api/tests/find_calibrate.rs`): they belong to `crate::ai::embed::bert::MODEL_ID` and a model
//! change is a recalibration as well as a migration.
//!
//! The document still publishes a `501` for this route. It is unreachable -- the handler below
//! answers -- and it stays in the annotation until the two client lanes that were built against
//! the contract window have merged, because taking it out regenerates `api/openapi.json` and both
//! generated clients underneath them.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::AiDraft;
use crate::ai::ledger::Kind;
use crate::ai::provider::Photo;
use crate::ai::{draft, ledger, retrieve};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ImageWrite, ItemDto, PathEntry};

/// One photograph. The same `image` object item create and update take, and the same one
/// `DraftRequest` takes: a client that already compresses a JPEG for an item sends exactly that,
/// and the byte limit, the `415` and the pixel `413` are the item rules and not new ones.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct FindRequest {
    pub image: ImageWrite,
}

/// Which half found these candidates.
///
/// A client needs it to know what `score` means and what it may say about the answer: only the
/// meaning half can ever be `sure`, so a server without embeddings shows "could be one of these"
/// and never a false "looks like".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum FindMatch {
    /// This server's embeddings; the scores are cosine similarities and `sure` may be true.
    Meaning,
    /// `TALDRO_EMBEDDINGS=off`: the word search, reciprocal-rank scores, `sure` never true.
    Words,
}

/// One item this could be.
///
/// It flattens a whole [`ItemDto`], exactly as `search::SearchHit` does and for the same reason:
/// the result list is the item row both clients already draw, so what a person sees here is byte
/// for byte what they see in the item list and the two cannot drift. `id`, `name`, `number` and
/// `image.thumb_url` are all fields of that object, which is why this struct adds only three
/// things to it.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindCandidate {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. A cosine similarity when `matched` is `meaning` and a reciprocal-rank score
    /// when it is `words`; comparable inside one answer and meaningless between two.
    pub score: f32,
}

/// What a photograph came back as: what it is, what of yours it could be, and whether one of
/// them is worth naming.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindAnswer {
    /// What the provider made of the photograph -- the same object `POST …/ai/draft` returns,
    /// from the same call. "Create it from this photo" fills the form from this and spends
    /// nothing, because the draft is already here.
    pub draft: AiDraft,
    /// Best first, at most five. Empty means nothing in this inventory is close.
    pub candidates: Vec<FindCandidate>,
    /// One candidate stands clear of the rest and is worth naming. Never true on the word path,
    /// and never true when `candidates` is empty.
    pub sure: bool,
    pub matched: FindMatch,
}

/// Find the item(s) this photograph is of, among the ones this inventory already holds.
///
/// `Viewer` and not `Editor`, unlike `ai/draft` and like `ai/ask`: finding what you already own
/// is reading, and a viewer may already spend the covering plan's allowance by asking a
/// question. The WRITE this screen offers afterwards -- "Create it from this photo" -- is the
/// item routes' business and the clients gate it on `caps.write`.
#[utoipa::path(post, path = "/inventories/{inv}/ai/find", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = FindRequest,
    responses((status = 200, description = "The draft, the items it could be, and whether one of them stands clear", body = FindAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or image.base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. details.reason: ai_allowance_used, the account has spent its free AI actions; email_unverified, the address is not confirmed and this server grants the taste to confirmed accounts only; plan_allowance_used (details.resets_at), plan_seats_used (details.seats, details.used), plan_expired (details.expired_at) or plan_no_ai, from the plan that pays for AI in this inventory. NEVER plan_items_exceeded: finding what you already have works at the item limit, and that refusal belongs where the create is", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 429, description = "rate_limited: more AI photographs per minute than TALDRO_AI_DRAFTS_PER_MIN, which is the same brake a draft takes; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn find(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppJson(req): AppJson<FindRequest>,
) -> AppResult<Json<FindAnswer>> {
    // The draft handler's order, step for step, and every cheap refusal is before the expensive
    // call: no provider means nothing to offer; the limiter is a brake on one person's phone;
    // the image is checked by the item rules so nothing is reserved for a file this API would
    // not store; and only then is an action reserved and the provider dialled.
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    // The DRAFT's limiter, deliberately: a find is the draft's call at the draft's price, and a
    // person alternating the two is one person photographing at one rate.
    state
        .ai_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;

    let max_bytes = state.config.max_image_bytes;
    let image = req.image;
    let photo = tokio::task::spawn_blocking(move || {
        let bytes = crate::images::decode::decode_base64(&image.base64, max_bytes)?;
        drop(image);
        let probe = crate::images::decode::probe(&bytes)?;
        Ok::<_, AppError>(Photo {
            mime: probe.mime,
            bytes,
        })
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;
    let raw = match provider.complete(draft::request(&photo)).await {
        Ok((raw, usage)) => {
            // Settled as it is read, in the one function draft and ask settle through: the tokens
            // were spent whatever this API makes of what came back, so prose where the schema
            // asked for a draft is `unparsed` and counted, never `ok` and never free.
            let answered = ledger::settle_answer(
                &state.pool,
                reservation.id,
                &raw,
                usage,
                ai,
                Ok::<draft::RawDraft, std::convert::Infallible>,
            )
            .await?;
            match answered {
                ledger::Answered::Answer(raw_draft) => raw_draft,
                ledger::Answered::Nothing(never) => match never {},
                ledger::Answered::Unparsed(e) => {
                    tracing::warn!(
                        error = %e,
                        answer = %crate::ai::provider::for_the_log(&raw),
                        provider = provider.name(),
                        "the provider drafted nothing usable for a find"
                    );
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    return Err(AppError::AiUpstream);
                }
            }
        }
        Err(e) => {
            // The message is a third party's prose about a request the caller never made: it goes
            // to the log and nowhere near the response.
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            // Released only when the provider never accepted the request; kept and counted
            // whenever it may have been billed. One function, shared with draft and ask, so the
            // three cannot drift apart about somebody's money.
            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            return Err(AppError::AiUpstream);
        }
    };
    // The photograph's last use. Nothing below this line can write it, because nothing below
    // this line can see it: a find makes no item, no thumbnail and no file, and the `ai_usage`
    // row it did write holds tokens and a cost and no content.
    drop(photo);

    let draft = draft::normalise(raw, provider.model(), ai.generic).map_err(|reason| {
        tracing::warn!(
            reason,
            provider = provider.name(),
            "the provider drafted nothing usable for a find"
        );
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;

    let (scored, matched) = search(&state, m.inventory_id, &query_of(&draft)).await?;
    let (kept, sure) = decide(scored, matched);
    let candidates = hydrate_candidates(&state.pool, m.inventory_id, &kept).await?;
    Ok(Json(FindAnswer {
        draft,
        candidates,
        sure,
        matched,
    }))
}

/// The candidates and which half found them.
///
/// With embeddings: the MEANING list alone, scored by cosine similarity. Not the fused list
/// `GET /search` uses -- reciprocal-rank fusion produces `1/(60+rank)`, which is 0.0164 for a
/// first place and 0.0161 for a second, and a margin rule on those numbers is a rule about
/// nothing. `retrieve`'s own module doc makes that argument about weighting the two lists; it
/// applies with more force here, where the answer is a claim and not a list.
///
/// Without: the word list, through the retrieval both doors already share, with no embedder.
///
/// `CANDIDATES * 2` asked of the database: [`decide`]'s floor and spread throw some away, so
/// asking for ten and keeping at most five is what stops a single low-scoring neighbour becoming
/// the whole answer. It is not a second cap -- `decide` is the only thing that decides what is
/// shown.
async fn search(
    state: &AppState,
    inventory_id: uuid::Uuid,
    term: &str,
) -> AppResult<(Vec<Scored>, FindMatch)> {
    match state.embeddings.as_deref() {
        Some(embeddings) => {
            let text = crate::ai::embed::query_text(term);
            let embedder = embeddings.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => {
                    let rows = retrieve::meaning_scored(
                        &state.pool,
                        inventory_id,
                        &v,
                        CANDIDATES as i64 * 2,
                    )
                    .await?;
                    Ok((
                        rows.into_iter()
                            .map(|(id, score)| Scored { id, score })
                            .collect(),
                        FindMatch::Meaning,
                    ))
                }
                // A model that failed on one query is a narrower answer, not a failed request --
                // `retrieve::hits`' own rule. The person has already paid for the draft.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a find failed; word matches only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    words(state, inventory_id, term).await
                }
            }
        }
        None => words(state, inventory_id, term).await,
    }
}

async fn words(
    state: &AppState,
    inventory_id: uuid::Uuid,
    term: &str,
) -> AppResult<(Vec<Scored>, FindMatch)> {
    let hits = retrieve::hits(&state.pool, None, inventory_id, term, CANDIDATES).await?;
    Ok((
        hits.into_iter()
            .map(|h| Scored {
                id: h.id,
                score: h.score,
            })
            .collect(),
        FindMatch::Words,
    ))
}

/// The kept ids, as item rows. `retrieve::hydrate` is scoped a third time -- `inventory_id` and
/// `deleted_at is null` -- so an id that reached it from anywhere still cannot name an item the
/// caller may not read, and the caller's order survives.
async fn hydrate_candidates(
    pool: &sqlx::PgPool,
    inventory_id: uuid::Uuid,
    kept: &[Scored],
) -> AppResult<Vec<FindCandidate>> {
    let hits: Vec<retrieve::Hit> = kept
        .iter()
        .map(|s| retrieve::Hit {
            id: s.id,
            score: s.score,
            matched: retrieve::Match::Meaning,
        })
        .collect();
    let candidates = retrieve::hydrate(pool, inventory_id, &hits).await?;
    Ok(candidates
        .into_iter()
        .map(|c| FindCandidate {
            score: c.score,
            item: c.item,
            path: c.path,
        })
        .collect())
}

/// The longest search term this route builds. `search::QUERY_MAX`, so the word half's `ilike`
/// pattern is the size a typed search would build and both halves read one text.
pub const QUERY_MAX: usize = crate::search::QUERY_MAX;

/// The draft as a search term: what a person would say about the thing, in that order.
///
/// Name, brand, the other property VALUES, then the description. That is the order the `sure`
/// rule was calibrated in (spec, *The `sure` rule, and the numbers behind it*), and the
/// thresholds belong to it -- changing this is recalibrating and not refactoring.
///
/// NOT the tags: a model's category guess, and not measured. NOT the serial and NOT the
/// barcode: an exact string in a nearest-neighbour term pulls the nearest number-shaped noise
/// and answers nothing. Routing a drafted barcode into the tag lookup, which IS exact, is a
/// follow-up (spec, *Follow-ups*).
///
/// The keys are left out on purpose. "colour" is not what the thing is; "blue" is.
pub fn query_of(draft: &AiDraft) -> String {
    let mut parts: Vec<&str> = Vec::with_capacity(2 + draft.properties.len());
    parts.push(draft.name.trim());
    if let Some(brand) = draft.properties.get(crate::ai::draft::BRAND_KEY) {
        parts.push(brand.trim());
    }
    for (key, value) in &draft.properties {
        if key != crate::ai::draft::BRAND_KEY {
            parts.push(value.trim());
        }
    }
    let description = draft.description.trim();
    if !description.is_empty() {
        parts.push(description);
    }
    // `normalise` has already stripped NUL from every one of these; the filter is the second
    // lock on a SQLSTATE 22021 at Bind time, which would be a 500 out of ordinary input.
    let joined: String = parts
        .into_iter()
        .filter(|p| !p.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
        .chars()
        .filter(|c| *c != '\u{0}')
        .collect();
    joined.chars().take(QUERY_MAX).collect()
}

/// At most this many candidates in one answer. Five is a list a person reads standing in a
/// garage; the sixth-best guess at what they are holding was never worth the line.
pub const CANDIDATES: usize = 5;

/// Below this cosine similarity nothing is offered at all.
///
/// A WEAK filter, and the measurement says so: an item this inventory does not hold still scores
/// 0.80-0.87 against the nearest thing it does, and a correct English draft of a German item
/// scores as low as 0.810. Measured over the 35 terms of
/// `api/tests/fixtures/find_calibration.json`, 0.82 empties the list for four of the eight
/// photographs of absent things -- and for three of the twenty-four correct ones, every one of
/// them an English draft of a German item. That is the trade it makes, and it is the whole of
/// what it does: it is what makes "Nothing you have matches" possible at all, and it is NOT what
/// makes an answer trustworthy.
pub const FLOOR: f32 = 0.82;

/// `sure` needs the best candidate at least this near. The second, independent guard: two poor
/// matches far apart clear the margin and must not clear the claim.
///
/// In the measurement it costs three true "Looks like" out of twenty-four -- correct English
/// drafts at 0.850 to 0.869 whose margins are well clear of [`SURE_MARGIN`] -- and it is what
/// refuses `ambiguous-tool-en` and three of the absent photographs on the other side. Cheap
/// insurance in a small inventory, where two poor matches can be far apart by accident.
pub const SURE_FLOOR: f32 = 0.87;

/// ...and this far clear of the second. THE number the honesty of this feature rests on.
///
/// Measured 2026-09-23 over the 35 search terms of `api/tests/fixtures/find_calibration.json`:
/// the highest margin produced by a photograph of a thing the inventory does NOT hold, among
/// those that also clear [`SURE_FLOOR`], is 0.0138, and the highest a deliberately ambiguous one
/// produced is 0.0179. At 0.040 the rule is `sure` for eleven of the twenty-four photographs of
/// things it DOES hold, every one of them correct, and for none of the eleven others -- with
/// 0.0221 of headroom on exactly the error that costs trust.
///
/// The other side of the threshold is tight and deliberately so: the narrowest correct claim
/// clears it by 0.0009. A wording or model change that moves it loses a "Looks like" and gains a
/// "Could be one of these", which is the direction this rule is allowed to be wrong in.
pub const SURE_MARGIN: f32 = 0.040;

/// A candidate this far behind the best is not part of the same question. Without it, an
/// inventory of seventeen things answers every photograph with five rows of noise -- a
/// nearest-neighbour query returns its k nearest whatever the distance.
pub const SPREAD: f32 = 0.03;

/// THESE FIVE NUMBERS BELONG TO `crate::ai::embed::bert::MODEL_ID` AND TO NOTHING ELSE.
/// A model change is a recalibration as well as a migration; `api/tests/fixtures/
/// find_calibration.json` is the measurement they came from and `api/tests/find_calibrate.rs`
/// is how it is measured again.
const _: () = {
    assert!(FLOOR < SURE_FLOOR);
    assert!(SURE_MARGIN > 0.0 && SPREAD > 0.0);
};

/// One scored id, before it is hydrated into an item.
#[derive(Debug, Clone, Copy)]
pub struct Scored {
    pub id: uuid::Uuid,
    pub score: f32,
}

/// What the answer claims. `scored` arrives best first; the ids that survive come back in that
/// order, with whether one of them stands clear enough to be named.
///
/// The order is the rule: floor, cap, spread, claim.
///
/// 1. below [`FLOOR`] is not offered;
/// 2. at most [`CANDIDATES`];
/// 3. more than [`SPREAD`] behind the best is not part of the same question -- **but never
///    fewer than two**, because "could be one of these" is a comparison and a comparison of one
///    is a claim this function has decided not to make;
/// 4. `sure` needs [`SURE_FLOOR`] AND [`SURE_MARGIN`] (or no second candidate at all).
///
/// On [`FindMatch::Words`] none of it applies: those scores are reciprocal-rank scores, about
/// 0.016 for a first place, and the four numbers above are cosine similarities. The list is
/// kept as it came, up to the cap, and `sure` is false -- a server without embeddings answers,
/// and never claims.
pub fn decide(scored: Vec<Scored>, matched: FindMatch) -> (Vec<Scored>, bool) {
    if matched == FindMatch::Words {
        let mut kept = scored;
        kept.truncate(CANDIDATES);
        return (kept, false);
    }
    let mut kept: Vec<Scored> = scored.into_iter().filter(|s| s.score >= FLOOR).collect();
    kept.truncate(CANDIDATES);
    if kept.is_empty() {
        return (kept, false);
    }
    let best = kept[0].score;
    // `take_while` and not `filter`: the list is ordered, so the first candidate that falls
    // behind ends the run and a later one that happens to be near cannot jump back in.
    let within = kept.iter().take_while(|s| best - s.score <= SPREAD).count();
    let keep = within.max(2).min(kept.len());
    kept.truncate(keep);
    let sure = best >= SURE_FLOOR && (kept.len() == 1 || best - kept[1].score >= SURE_MARGIN);
    (kept, sure)
}
