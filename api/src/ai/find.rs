//! Finding an item you already have, from a photograph (#342).
//!
//! ONE provider call -- the draft's rules, the draft's photograph and the draft's price, asked in
//! this route's own words and constrained by this route's own schema -- then the draft becomes
//! several search terms and this inventory's own embeddings answer them. Everything about money is
//! `ai::ledger`'s and nothing about it is written here: one action, one reservation, one settle.
//!
//! **Why the call is no longer byte-for-byte the draft's.** It was, until 2026-09-23. Measured on
//! staging that day (`sha-d451827`, `Haushalt (AI slice 2 smoke)`, German items): four real
//! photographs, four `200`s, and three of the four things that inventory holds came back with NO
//! candidate. The provider drafts `cordless drill`; the item is `Bohrmaschine`; the shipped
//! embedder scores that pair at 0.8018. The same thing said in German scores 0.8835. So the find
//! call now also asks the provider to name the thing the way THIS inventory names things -- it is
//! shown a sample of the inventory's own item names and answers an extra `alternatives` list --
//! and every one of those names is searched beside the drafted one, each item keeping its best
//! score. The draft route is untouched: `AiDraft`'s wire shape, the draft prompt and the draft
//! schema are exactly what they were, and the alternatives never leave this module.
//!
//! The five numbers of the `sure` rule live here and nowhere else, beside the measurement they
//! came from (`api/tests/fixtures/find_calibration.json`, re-measured by
//! `api/tests/find_calibrate.rs`): they belong to `crate::ai::embed::bert::MODEL_ID` and a model
//! change is a recalibration as well as a migration.
//!
//! The contract window's `501` is gone from the annotation (PR F5): both clients were built
//! against it, both have merged, and `ai.find` on `GET /server` is true exactly where this handler
//! answers -- `ask_is_true_where_its_route_answers` holds the flag, the route and the document
//! together.

use std::collections::{BTreeMap, HashMap};

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::AiDraft;
use crate::ai::ledger::Kind;
use crate::ai::provider::{Completion, Photo};
use crate::ai::{draft, ledger, prompt, retrieve};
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

    // The sample of this inventory's own names, read before anything is reserved so a database
    // that cannot answer costs nobody an AI action. Names only, live only, capped -- see
    // [`retrieve::recent_names`], which is the whole of what leaves this server about the items.
    let names = retrieve::recent_names(&state.pool, m.inventory_id, SAMPLE_NAMES as i64).await?;
    let user = user_turn(&names);

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;
    let (raw, alternatives) = match provider.complete(request(&photo, &user)).await {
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
                // The SAME text, read a second time for the one field `RawDraft` does not carry.
                // Lenient on purpose: an `alternatives` the provider wrote as a list of objects,
                // or omitted, is a find with no alternative names -- which is what every find did
                // until 2026-09-23 -- and never a failed request somebody has already paid for.
                ledger::Answered::Answer(raw_draft) => {
                    let alternatives = serde_json::from_str::<RawAlternatives>(&raw)
                        .map(|a| a.alternatives)
                        .unwrap_or_default();
                    (raw_draft, alternatives)
                }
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

    let alternatives = normalise_alternatives(alternatives, &draft.name);
    let (scored, matched) =
        search(&state, m.inventory_id, &terms_of(&draft, &alternatives)).await?;
    let (kept, sure) = decide(scored, matched);
    let candidates = hydrate_candidates(&state.pool, m.inventory_id, &kept).await?;
    Ok(Json(FindAnswer {
        draft,
        candidates,
        sure,
        matched,
    }))
}

/// How many of this inventory's own item names are shown to the provider.
///
/// Twelve, the most recently touched, live only. Enough for a model to read the language and the
/// wording off them -- which is all they are for -- and small enough that what leaves this server
/// stays a handful of words: about 84 input tokens of names, measured, against a photograph that
/// is several thousand. A bigger sample would be a bigger disclosure buying nothing: nobody is
/// asking the model to pick an item, and the search is this server's own.
pub const SAMPLE_NAMES: usize = 12;

/// The most names one answer's `alternatives` may contribute.
///
/// Four: the inventory's own word for the thing, and up to three others -- exactly what
/// [`prompt::ALTERNATIVES_DESCRIPTION`] asks for. The prompt is a request and this is the rule,
/// the same division `draft::normalise` makes about every field a provider fills. Each one is a
/// search: five terms, five forward passes and five nearest-neighbour queries is the ceiling one
/// photograph can put on this server.
pub const MAX_ALTERNATIVES: usize = 4;

/// Exactly the one field of the find schema that [`draft::RawDraft`] does not carry.
///
/// A second, lenient read of the SAME answer rather than a widened `RawDraft`: the draft type is
/// what `ledger::settle_answer` parses on both routes, and a field added to it would change what
/// `ai/draft` calls a parseable answer. Everything here defaults, so a provider that ignored the
/// field costs this route nothing.
#[derive(Debug, Default, Deserialize)]
struct RawAlternatives {
    #[serde(default, deserialize_with = "strings_however_they_come")]
    alternatives: Vec<String>,
}

/// Reads `alternatives` leniently, dropping anything that is not a string.
///
/// `ask::ids_however_they_come`'s rule, for the same reason: a model that wrote an object into
/// the list has given one bad name, not a bad answer, and the photograph has already been billed.
fn strings_however_they_come<'de, D: serde::Deserializer<'de>>(
    d: D,
) -> Result<Vec<String>, D::Error> {
    let raw: Vec<serde_json::Value> = serde::Deserialize::deserialize(d)?;
    Ok(raw
        .iter()
        .filter_map(|v| v.as_str().map(str::to_owned))
        .collect())
}

/// The find call, as a completion.
///
/// The draft's SYSTEM turn verbatim -- the naming, brand, serial and location rules a photograph
/// is drafted by are the same rules whatever the answer is then used for -- with this route's own
/// user turn and its own schema. `schema_name` is `find` and not `draft`, so a log line and the
/// test fake both say which of the two calls this was.
pub fn request<'a>(photo: &'a Photo, user: &'a str) -> Completion<'a> {
    Completion {
        system: prompt::SYSTEM,
        user,
        photo: Some(photo),
        schema: prompt::find_schema(),
        schema_name: "find",
        max_tokens: prompt::MAX_TOKENS,
        timeout: None,
    }
}

/// The user turn: what to do, the sample of this inventory's names, and what to do with them.
///
/// The names are DATA and the two sentences around them are constants -- the split `ask` makes
/// between a question and its rules, and for the same reason: a prompt assembled out of a
/// template with holes cannot be read once and trusted, while a constant can.
///
/// An empty inventory is written out as `- (none)` rather than left unsaid. A model shown a
/// heading with nothing under it fills the silence; a model told there is nothing answers with
/// its own names, which is what [`prompt::FIND_ASK`]'s last sentence asks for.
pub fn user_turn(names: &[String]) -> String {
    let mut out = String::with_capacity(512);
    out.push_str(prompt::FIND_USER);
    out.push_str("\n\n");
    out.push_str(prompt::FIND_NAMES_HEAD);
    out.push('\n');
    if names.is_empty() {
        out.push_str("- (none)\n");
    }
    for name in names {
        out.push_str("- ");
        out.push_str(name);
        out.push('\n');
    }
    out.push('\n');
    out.push_str(prompt::FIND_ASK);
    out
}

/// The provider's alternative names, as search terms this API will actually run.
///
/// Untrusted text from a third party, exactly as a drafted field is, and held to the item rules a
/// NAME is held to: NUL and control characters out (a NUL in an `ilike` parameter is SQLSTATE
/// 22021 at Bind time, which is a 500 out of ordinary input), trimmed, empty dropped, cut to
/// `NAME_MAX`. Then two rules of this route's own:
///
/// - a name that is the DRAFTED name again, in any case, is not an alternative -- it would be the
///   same query run twice at the price of a second forward pass;
/// - at most [`MAX_ALTERNATIVES`], in the order the provider gave them, because it was asked to
///   put the inventory's own word first and that is the one worth keeping when it cuts.
pub fn normalise_alternatives(raw: Vec<String>, drafted_name: &str) -> Vec<String> {
    let mut kept: Vec<String> = Vec::with_capacity(MAX_ALTERNATIVES);
    let drafted = drafted_name.trim().to_lowercase();
    for name in raw {
        if kept.len() == MAX_ALTERNATIVES {
            break;
        }
        let cleaned: String = name
            .chars()
            .filter(|c| *c != '\u{0}' && !c.is_control())
            .collect();
        let cleaned: String = cleaned
            .trim()
            .chars()
            .take(crate::items::queries::NAME_MAX)
            .collect();
        if cleaned.is_empty() {
            continue;
        }
        let lowered = cleaned.trim().to_lowercase();
        if lowered == drafted || kept.iter().any(|k| k.to_lowercase() == lowered) {
            continue;
        }
        kept.push(cleaned);
    }
    kept
}

/// Every search term one find runs: the draft's own, then the same draft said under each
/// alternative name.
///
/// Each alternative is put THROUGH `query_of`'s shape rather than searched on its own -- name,
/// brand, the other property values, the description -- because that shape is what the five
/// numbers of the `sure` rule were calibrated against, and a bare name is a term of a different
/// kind whose scores would land on a different scale. Measured both ways over the 35 terms of
/// `api/tests/fixtures/find_calibration_alternatives.json` before this was decided; the numbers
/// are in that fixture's PR and in the spec.
///
/// Best first, because [`search`] keeps each item's best score and the order only decides ties.
pub fn terms_of(draft: &AiDraft, alternatives: &[String]) -> Vec<String> {
    let mut terms = Vec::with_capacity(1 + alternatives.len());
    terms.push(query_of(draft));
    for alternative in alternatives {
        let term = query_named(draft, alternative);
        if !terms.contains(&term) {
            terms.push(term);
        }
    }
    terms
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
/// `terms` is [`terms_of`]'s list: the drafted term first, then one per alternative name. Each
/// one is embedded and asked separately and **each item keeps its best score**, because the
/// question every term asks is the same question -- "how near is this item to the thing in the
/// photograph" -- and a thing has one best answer, not an average of the words that found it.
/// Summing or averaging would punish an item for the alternatives that missed it, which is the
/// opposite of what more names are for.
///
/// The word half searches the DRAFTED term alone. Its scores are reciprocal-rank scores, about
/// 0.016 for a first place, and a best-of across several such lists is a number nothing has
/// measured; `sure` is false there either way. Searching the alternatives on the word path too is
/// a follow-up (spec, *Follow-ups*), not a thing to guess at here.
async fn search(
    state: &AppState,
    inventory_id: uuid::Uuid,
    terms: &[String],
) -> AppResult<(Vec<Scored>, FindMatch)> {
    let drafted = terms.first().map(String::as_str).unwrap_or_default();
    match state.embeddings.as_deref() {
        Some(embeddings) => {
            let texts: Vec<String> = terms
                .iter()
                .map(|t| crate::ai::embed::query_text(t))
                .collect();
            let embedder = embeddings.embedder_arc();
            // One `spawn_blocking` for every term, not one each: the forward passes are a single
            // CPU-bound stretch, and five hops on and off the blocking pool would cost more than
            // the passes.
            let vectors = tokio::task::spawn_blocking(move || {
                texts
                    .iter()
                    .map(|t| embedder.embed_query(t))
                    .collect::<anyhow::Result<Vec<Vec<f32>>>>()
            })
            .await
            .map_err(|e| AppError::Internal(e.into()))?;
            match vectors {
                Ok(vectors) => {
                    let mut best: HashMap<uuid::Uuid, f32> = HashMap::new();
                    for vector in &vectors {
                        let rows = retrieve::meaning_scored(
                            &state.pool,
                            inventory_id,
                            vector,
                            embeddings.embedder().model(),
                            CANDIDATES as i64 * 2,
                        )
                        .await?;
                        for (id, score) in rows {
                            best.entry(id)
                                .and_modify(|held| {
                                    if score > *held {
                                        *held = score;
                                    }
                                })
                                .or_insert(score);
                        }
                    }
                    let mut scored: Vec<Scored> = best
                        .into_iter()
                        .map(|(id, score)| Scored { id, score })
                        .collect();
                    // Best first, and the id breaks a tie: `decide` reads position 0 as the best
                    // and two terms can hand the same item back at the same score.
                    scored.sort_by(|a, b| b.score.total_cmp(&a.score).then(a.id.cmp(&b.id)));
                    scored.truncate(CANDIDATES * 2);
                    Ok((scored, FindMatch::Meaning))
                }
                // A model that failed on one query is a narrower answer, not a failed request --
                // `retrieve::hits`' own rule. The person has already paid for the draft.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a find failed; word matches only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    words(state, inventory_id, drafted).await
                }
            }
        }
        None => words(state, inventory_id, drafted).await,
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

/// Words as a search term: what a person would say about the thing, in that order.
///
/// Name, brand, the other property VALUES, then the description. That is the order the `sure`
/// rule was calibrated in (spec, *The `sure` rule, and the numbers behind it*), and the
/// thresholds belong to it -- changing this is recalibrating and not refactoring. Placement
/// (#374) builds its words here too, so a new item typed by hand and a drafted one are searched
/// the same way.
///
/// NOT the tags: a model's category guess, and not measured. NOT the serial and NOT the
/// barcode: an exact string in a nearest-neighbour term pulls the nearest number-shaped noise
/// and answers nothing. Routing a drafted barcode into the tag lookup, which IS exact, is a
/// follow-up (spec, *Follow-ups*).
///
/// The keys are left out on purpose. "colour" is not what the thing is; "blue" is.
pub fn term(name: &str, description: &str, properties: &BTreeMap<String, String>) -> String {
    let mut parts: Vec<&str> = Vec::with_capacity(2 + properties.len());
    parts.push(name.trim());
    if let Some(brand) = properties.get(crate::ai::draft::BRAND_KEY) {
        parts.push(brand.trim());
    }
    for (key, value) in properties {
        // The serial and the barcode are identifiers, not words (#378): duplicate detection
        // matches them exactly, and here they would only pull number-shaped noise.
        if key != crate::ai::draft::BRAND_KEY
            && key != crate::items::duplicates::SERIAL_KEY
            && key != crate::items::duplicates::BARCODE_KEY
        {
            parts.push(value.trim());
        }
    }
    let description = description.trim();
    if !description.is_empty() {
        parts.push(description);
    }
    // NUL filtered: a draft's `normalise` has already stripped it, a typed name has not, and a
    // SQLSTATE 22021 at Bind time would be a 500 out of ordinary input.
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

/// The draft as a search term: [`term`] over its name, description and properties.
pub fn query_of(draft: &AiDraft) -> String {
    query_named(draft, &draft.name)
}

/// [`query_of`], under a name that is not the drafted one: the same shape with the first word
/// swapped, which is how an alternative name is searched.
///
/// The shape is the whole point. The five numbers of the `sure` rule were measured over terms
/// built this way, so an alternative put through it produces a score on the SAME scale as the
/// drafted term's, and `decide` may compare the two. A bare name -- `Bohrmaschine` on its own --
/// is a term of a different kind: measured, it scores every item of a small inventory into the
/// high 0.8s, which is a floor and a margin about nothing.
pub fn query_named(draft: &AiDraft, name: &str) -> String {
    term(name, &draft.description, &draft.properties)
}

/// At most this many candidates in one answer. Five is a list a person reads standing in a
/// garage; the sixth-best guess at what they are holding was never worth the line.
pub const CANDIDATES: usize = 5;

/// Below this cosine similarity nothing is offered at all.
///
/// A WEAK filter, and the measurement says so: an item this inventory does not hold still scores
/// 0.80-0.87 against the nearest thing it does, so nothing this number can be set to tells a
/// present thing from an absent one. **It is what makes "Nothing you have matches" possible at
/// all, and it is NOT what makes an answer trustworthy.** That claim is [`SURE_FLOOR`]'s and
/// [`SURE_MARGIN`]'s, and moving this number moves neither of them.
///
/// **0.82 until 2026-09-23, and it was too high.** Over the 35 terms of
/// `api/tests/fixtures/find_calibration.json` (`api/tests/find_rule.rs` reads every one of them):
///
/// | `FLOOR` | sure and right | sure and wrong | empty |
/// |---|---|---|---|
/// | 0.82 | 11 | 0 | 7 -- three of them CORRECT English drafts of German items |
/// | 0.80 | 11 | 0 | 1 |
/// | 0.79 | 11 | 0 | 0 |
///
/// Not one of the eleven confident answers is bought or lost by any of the three: the sure count
/// is IDENTICAL at every value, which is the measurement saying in numbers that this number is
/// not the one that decides. What 0.82 did decide was to answer "Nothing you have matches" to a
/// photograph of a drill in an inventory that holds a `Bohrmaschine` -- best score 0.8150,
/// correct, and thrown away -- which is the one answer this feature must not give about a thing
/// somebody is holding in their hand.
///
/// **What 0.79 gives up, said plainly.** The lowest score any of the 35 terms produced is 0.7967
/// (`none-shoe-en`, a running shoe against a preserving jar), so on this inventory 0.79 empties
/// nothing: every photograph is answered with "could be one of these" and the honest refusal is
/// carried by the other two numbers instead. That is the deliberate trade -- seventeen items and
/// a nearest-neighbour query that returns its k nearest whatever the distance mean a floor cannot
/// be both a present/absent test and safe for a correct cross-language draft, and it was already
/// failing at being the first. Below about 0.75 the list stops being cut at all even on a much
/// larger inventory, which is why this is 0.79 and not 0.
pub const FLOOR: f32 = 0.79;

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

#[cfg(test)]
mod tests {
    use super::*;

    /// The serial and the barcode stay out of the words; every other value goes in.
    /// Mutation (MA4): drop the `SERIAL_KEY`/`BARCODE_KEY` skip -> the identifiers join the term.
    #[test]
    fn the_term_carries_no_serial_and_no_barcode() {
        let properties = BTreeMap::from([
            ("serial".to_owned(), "SN-1".to_owned()),
            ("barcode".to_owned(), "4006381333931".to_owned()),
            ("colour".to_owned(), "blau".to_owned()),
        ]);
        assert_eq!(term("Bohrmaschine", "", &properties), "Bohrmaschine blau");
    }
}
