//! Duplicate detection (#378): does this inventory already hold the thing being created?
//! Free and local. Spec: docs/superpowers/specs/2026-10-01-duplicate-detection-design.md.

use std::collections::{BTreeMap, BTreeSet, HashMap};

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use sqlx::types::Json as SqlJson;
use uuid::Uuid;

use crate::AppState;
use crate::ai::retrieve::{self, Hit, Match};
use crate::error::{AppError, AppJson, AppResult, ErrorBody, FieldError};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::{ItemDto, PathEntry};
use crate::items::{queries, tags};
use crate::validate::Validator;

pub const SERIAL_KEY: &str = "serial";
pub const BARCODE_KEY: &str = "barcode";
pub const DUPLICATE_BATCH: usize = 50;
pub const MAX_MATCHES: usize = 3;
pub const MEANING_NEIGHBOURS: i64 = 8;
/// The nearest item must be at least this alike, as a cosine of THIS model, to be a `meaning`
/// match. `None`: the meaning signal does not ship and `check` embeds nothing.
///
/// Measured 2026-10-01 by `api/tests/duplicates_calibrate.rs`, real model, the handler's own path
/// (`query: ` + `find::term` against `passage_text` rows, the 8 nearest, then `decide_with` with
/// the vetoes): 216 probes over five households (find's Haushalt and e2e inventories, placement's
/// three), 119 German and 97 English -- A 36 re-entries in the same words, B 52 in other words,
/// C 52 siblings (26 pairs: the distinguishing property as a property, and only in the name),
/// D 40 different things of the same kind, E 36 absent things. Every probe in three shapes: `N`
/// the typed name, `NP` with its properties, `F` with its description too. A and B right/wrong/
/// missed, C hinted, D and E wrong (any match):
///
/// ```text
/// floor  shape  A r/w/m     B r/w/m     C hinted  D wrong  E wrong
/// 0.895  N       36/ 0/ 0   11/ 0/41        12        1        0
/// 0.895  NP      36/ 0/ 0   12/ 0/40         7        1        0
/// 0.895  F       36/ 0/ 0   13/ 0/39         7        1        0
/// 0.900  N+NP+F  A+B 144, C 26/156, D/E 0, headroom +0.0026    fails the headroom
/// 0.905  N+NP+F  A+B 141, C 21/156, D/E 0, headroom +0.0076    passes, 0.900 does not
/// 0.910  N       36/ 0/ 0    9/ 0/43         9        0        0
/// 0.910  NP      36/ 0/ 0    9/ 0/43         3        0        0
/// 0.910  F       36/ 0/ 0   10/ 0/42         3        0        0
/// 0.910  N+NP+F  A+B 136, C 15/156, D/E 0, headroom +0.0126    <- chosen
/// 0.915  N+NP+F  A+B 130, C  9/156, D/E 0, headroom +0.0176
/// 0.920  N+NP+F  A+B 126, C  5/156, D/E 0, headroom +0.0226
/// 0.940  N+NP+F  A+B 108, C  5/156, D/E 0                      no other-words re-entry left
/// the probe embedded as a passage (A and B only), for the record:
/// 0.910  P       36/ 0/ 0   22/ 2/28
/// ```
///
/// The highest D/E score no veto removes is 0.8974 (`Christbaumständer` against
/// `Christbaumkugeln`), in every shape. The spec's bar: no D/E hint with at least 0.005 of
/// headroom, at most one sibling in five hinted, the most re-entries caught, on a plateau. 0.905
/// catches more but its lower neighbour fails the headroom, so 0.910 -- 0.905 and 0.915 both
/// pass. The 5 siblings left from 0.920 up are `N`-shape name matches (`Leiter` typed without
/// the `stufen: 6` that would veto it), which no floor touches. Re-entries in other words are the
/// cost: 28 of 156 caught; a passage-shaped probe catches more but answers wrong.
///
/// Like every number here it belongs to `crate::ai::embed::bert::MODEL_ID` and to nothing else.
pub const DUP_FLOOR: Option<f32> = Some(0.91);

#[derive(Debug, Clone, Default, Deserialize, utoipa::ToSchema)]
pub struct DuplicateProbe {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub properties: BTreeMap<String, String>,
    #[serde(default)]
    pub tags: Vec<String>,
}

impl DuplicateProbe {
    /// A drafted item as a probe (bulk intake's seam, #376): its name, description and
    /// properties, plus its own `serial` and `barcode` fields when it read any. NOT its tags:
    /// a draft's tags are category guesses, and a tag match is a claim of identity.
    pub fn from_draft(draft: &crate::ai::draft::AiDraft) -> DuplicateProbe {
        let mut properties = draft.properties.clone();
        for (key, value) in [(SERIAL_KEY, &draft.serial), (BARCODE_KEY, &draft.barcode)] {
            if let Some(v) = value.as_deref().map(str::trim).filter(|v| !v.is_empty()) {
                properties.insert(key.to_owned(), v.to_owned());
            }
        }
        DuplicateProbe {
            name: draft.name.clone(),
            description: draft.description.clone(),
            properties,
            tags: Vec::new(),
        }
    }
}

/// Strongest first: the derived `Ord` IS the strength order.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum DuplicateSignal {
    Tag,
    Serial,
    Barcode,
    Name,
    Meaning,
}

/// A live item of the inventory, reduced to what the rule reads.
#[derive(Debug, Clone)]
pub struct Candidate {
    pub id: Uuid,
    pub name: String,
    pub properties: BTreeMap<String, String>,
    /// Tags AND the number (one namespace).
    pub tags: Vec<String>,
    /// Holds at least one live item.
    pub is_box: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Decided {
    pub id: Uuid,
    pub signal: DuplicateSignal,
    pub add_offer: bool,
    pub score: f32,
}

pub fn normalise_name(s: &str) -> String {
    s.split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase()
}

pub fn normalise_serial(s: &str) -> Option<String> {
    let n: String = normalise_name(s)
        .chars()
        .filter(|c| !matches!(c, ' ' | '-' | '/' | '.'))
        .collect();
    (!n.is_empty()).then_some(n)
}

pub fn normalise_barcode(s: &str) -> Option<String> {
    let d: String = s.chars().filter(|c| !matches!(c, ' ' | '-')).collect();
    if !(8..=14).contains(&d.len()) || !d.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    Some(format!("{d:0>14}"))
}

fn value_of(key: &str, value: &str) -> Option<String> {
    match key {
        SERIAL_KEY => normalise_serial(value),
        BARCODE_KEY => normalise_barcode(value)
            .or_else(|| Some(normalise_name(value)).filter(|v| !v.is_empty())),
        _ => Some(normalise_name(value)).filter(|v| !v.is_empty()),
    }
}

/// Both carry the same key and the values differ: `length: 2 m` is not `length: 5 m`.
pub fn disagrees(a: &BTreeMap<String, String>, b: &BTreeMap<String, String>) -> bool {
    let theirs: HashMap<String, Option<String>> = b
        .iter()
        .map(|(k, v)| {
            let k = normalise_name(k);
            let v = value_of(&k, v);
            (k, v)
        })
        .collect();
    a.iter().any(|(k, v)| {
        let k = normalise_name(k);
        matches!((value_of(&k, v), theirs.get(&k)), (Some(x), Some(Some(y))) if &x != y)
    })
}

/// Applies to `name` and `meaning` only, never to the certain signals.
pub fn vetoed(probe: &DuplicateProbe, c: &Candidate) -> bool {
    c.is_box || disagrees(&probe.properties, &c.properties)
}

fn has_serial(p: &BTreeMap<String, String>) -> bool {
    p.get(SERIAL_KEY)
        .and_then(|s| normalise_serial(s))
        .is_some()
}

fn barcodes(properties: &BTreeMap<String, String>, tags: &[String]) -> BTreeSet<String> {
    properties
        .get(BARCODE_KEY)
        .into_iter()
        .chain(tags.iter())
        .filter_map(|s| normalise_barcode(s))
        .collect()
}

/// The strongest exact signal, if any. `name` already respects the vetoes.
pub fn signal_of(probe: &DuplicateProbe, c: &Candidate) -> Option<DuplicateSignal> {
    if probe
        .tags
        .iter()
        .map(|t| t.trim())
        .any(|t| !t.is_empty() && c.tags.iter().any(|h| h == t))
    {
        return Some(DuplicateSignal::Tag);
    }
    let serial = |p: &BTreeMap<String, String>| p.get(SERIAL_KEY).and_then(|s| normalise_serial(s));
    if let (Some(a), Some(b)) = (serial(&probe.properties), serial(&c.properties))
        && a == b
    {
        return Some(DuplicateSignal::Serial);
    }
    if !barcodes(&probe.properties, &probe.tags).is_disjoint(&barcodes(&c.properties, &c.tags)) {
        return Some(DuplicateSignal::Barcode);
    }
    let name = normalise_name(&probe.name);
    if !name.is_empty() && name == normalise_name(&c.name) && !vetoed(probe, c) {
        return Some(DuplicateSignal::Name);
    }
    None
}

pub fn add_offer(probe: &DuplicateProbe, c: &Candidate, signal: DuplicateSignal) -> bool {
    matches!(
        signal,
        DuplicateSignal::Barcode | DuplicateSignal::Name | DuplicateSignal::Meaning
    ) && !has_serial(&probe.properties)
        && !has_serial(&c.properties)
}

/// `exact`: the exact statement's candidates (any probe of the batch may have found them).
/// `meaning`: nearest first, cosine of the current model. `floor: None` ignores `meaning` scores.
pub fn decide_with(
    probe: &DuplicateProbe,
    exact: &[Candidate],
    meaning: &[(Candidate, f32)],
    floor: Option<f32>,
) -> Vec<Decided> {
    let mut best: HashMap<Uuid, Decided> = HashMap::new();
    let mut consider = |c: &Candidate, score: Option<f32>| {
        let found = match signal_of(probe, c) {
            Some(s) => Some((s, 1.0)),
            None => match (score, floor) {
                (Some(x), Some(f)) if x >= f && !vetoed(probe, c) => {
                    Some((DuplicateSignal::Meaning, x))
                }
                _ => None,
            },
        };
        if let Some((signal, score)) = found {
            let d = Decided {
                id: c.id,
                signal,
                add_offer: add_offer(probe, c, signal),
                score,
            };
            best.entry(c.id)
                .and_modify(|o| {
                    if (d.signal, -d.score) < (o.signal, -o.score) {
                        *o = d.clone()
                    }
                })
                .or_insert(d);
        }
    };
    exact.iter().for_each(|c| consider(c, None));
    meaning.iter().for_each(|(c, s)| consider(c, Some(*s)));
    let mut out: Vec<Decided> = best.into_values().collect();
    out.sort_by(|a, b| {
        a.signal
            .cmp(&b.signal)
            .then(b.score.total_cmp(&a.score))
            .then(a.id.cmp(&b.id))
    });
    out.truncate(MAX_MATCHES);
    out
}

pub fn decide(
    probe: &DuplicateProbe,
    exact: &[Candidate],
    meaning: &[(Candidate, f32)],
) -> Vec<Decided> {
    decide_with(probe, exact, meaning, DUP_FLOOR)
}

/// Every live item of THIS inventory that an exact signal could find for any probe of the batch:
/// a probe's tag or number, its name (normalised the way `normalise_name` does, then confirmed
/// in Rust), and every item that carries a serial, a barcode or a number-shaped tag (a barcode
/// held as a tag). One statement for the whole batch; the rule picks per probe.
///
/// The scope is the decision: `i.inventory_id = $1` (MA1) and `i.deleted_at is null` (MA2). A
/// trashed box trashes its live descendants, so the item's own `deleted_at` is the whole rule.
pub async fn exact_candidates(
    pool: &PgPool,
    inventory_id: Uuid,
    tags: &[String],
    names: &[String],
) -> AppResult<Vec<Candidate>> {
    let rows = sqlx::query!(
        r#"select i.id as "id!", i.name as "name!",
                  i.properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  coalesce((select array_agg(t.tag order by t.tag) from item_tags t
                             where t.item_id = i.id and t.inventory_id = $1), '{}') as "tags!",
                  exists (select 1 from items c where c.parent_id = i.id and c.deleted_at is null) as "is_box!"
             from items i
            where i.inventory_id = $1
              and i.deleted_at is null
              and (   exists (select 1 from item_tags t where t.item_id = i.id and t.inventory_id = $1
                                and t.tag = any($2))
                   or lower(regexp_replace(btrim(i.name), '\s+', ' ', 'g'))
                        = any(select lower(regexp_replace(btrim(n), '\s+', ' ', 'g')) from unnest($3::text[]) n)
                   or i.properties ? 'serial'
                   or i.properties ? 'barcode'
                   or exists (select 1 from item_tags t where t.item_id = i.id and t.inventory_id = $1
                                and t.tag ~ '^[0-9 -]{8,}$'))"#,
        inventory_id,
        tags,
        names
    )
    .fetch_all(pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| Candidate {
            id: r.id,
            name: r.name,
            properties: r.properties.0,
            tags: r.tags,
            is_box: r.is_box,
        })
        .collect())
}

/// The meaning neighbours, read back as candidates: the same select, only these ids, and only
/// THIS inventory's live items (MA3) -- an id that reached here from anywhere names nothing else.
pub async fn candidates_by_id(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<Vec<Candidate>> {
    if ids.is_empty() {
        return Ok(Vec::new());
    }
    let rows = sqlx::query!(
        r#"select i.id as "id!", i.name as "name!",
                  i.properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  coalesce((select array_agg(t.tag order by t.tag) from item_tags t
                             where t.item_id = i.id and t.inventory_id = $1), '{}') as "tags!",
                  exists (select 1 from items c where c.parent_id = i.id and c.deleted_at is null) as "is_box!"
             from items i
            where i.inventory_id = $1
              and i.deleted_at is null
              and i.id = any($2)"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| Candidate {
            id: r.id,
            name: r.name,
            properties: r.properties.0,
            tags: r.tags,
            is_box: r.is_box,
        })
        .collect())
}

/// One answer per probe, in order, read from the stored inventory only. The in-process seam bulk
/// intake calls; the route validates first and then calls this. Writes nothing.
///
/// One exact statement for the whole batch. Meaning only when this server has embeddings AND
/// `DUP_FLOOR` ships: every probe with words is embedded in one batch, and every embedded probe's
/// nearest neighbours are read in one statement (#456); a probe whose embedding fails is answered
/// from the exact signals alone.
pub async fn check(
    state: &AppState,
    inventory_id: Uuid,
    probes: &[DuplicateProbe],
) -> AppResult<Vec<DuplicateResult>> {
    let n = probes.len();
    if n == 0 {
        return Ok(Vec::new());
    }
    let wanted_tags: Vec<String> = probes
        .iter()
        .flat_map(|p| p.tags.iter())
        .map(|t| t.trim().to_owned())
        .filter(|t| !t.is_empty())
        .collect();
    let names: Vec<String> = probes
        .iter()
        .map(|p| p.name.clone())
        .filter(|n| !n.trim().is_empty())
        .collect();
    let exact = exact_candidates(&state.pool, inventory_id, &wanted_tags, &names).await?;

    let neighbours: Vec<Vec<(Uuid, f32)>> = match (state.embeddings.as_deref(), DUP_FLOOR) {
        (Some(embeddings), Some(_)) => {
            let texts: Vec<Option<String>> = probes
                .iter()
                .map(|p| {
                    let words = crate::ai::find::term(&p.name, &p.description, &p.properties);
                    (!words.is_empty()).then(|| crate::ai::embed::query_text(&words))
                })
                .collect();
            let embedder = embeddings.embedder_arc();
            let vectors: Vec<Option<Vec<f32>>> = tokio::task::spawn_blocking(move || {
                let wanted: Vec<String> = texts.iter().flatten().cloned().collect();
                if wanted.is_empty() {
                    return vec![None; texts.len()];
                }
                match embedder.embed_queries(&wanted) {
                    Ok(batch) if batch.len() == wanted.len() => {
                        let mut batch = batch.into_iter();
                        texts
                            .iter()
                            .map(|t| t.as_ref().and_then(|_| batch.next()))
                            .collect()
                    }
                    // The batch failed as a whole: one probe at a time, so a probe that cannot be
                    // embedded is a narrower answer for that probe and not for the batch.
                    batch => {
                        if let Err(err) = batch {
                            tracing::warn!(error = %err, "embedding the duplicate batch failed; one probe at a time");
                        }
                        texts
                            .iter()
                            .map(|t| {
                                t.as_ref().and_then(|t| match embedder.embed_query(t) {
                                    Ok(v) => Some(v),
                                    Err(err) => {
                                        tracing::warn!(error = %err, "embedding a duplicate probe failed; exact signals only");
                                        metrics::counter!("taldro_embedding_failures_total").increment(1);
                                        None
                                    }
                                })
                            })
                            .collect()
                    }
                }
            })
            .await
            .map_err(|e| AppError::Internal(e.into()))?;
            // Every embedded probe's neighbours in one statement, then back to its own slot.
            let embedded: Vec<Vec<f32>> = vectors.iter().flatten().cloned().collect();
            let mut found = retrieve::meaning_scored_many(
                &state.pool,
                inventory_id,
                &embedded,
                embeddings.embedder().model(),
                MEANING_NEIGHBOURS,
            )
            .await?
            .into_iter();
            vectors
                .iter()
                .map(|v| match v {
                    Some(_) => found.next().unwrap_or_default(),
                    None => Vec::new(),
                })
                .collect()
        }
        _ => vec![Vec::new(); n],
    };

    let mut near_ids: Vec<Uuid> = neighbours.iter().flatten().map(|(id, _)| *id).collect();
    near_ids.sort_unstable();
    near_ids.dedup();
    let near: HashMap<Uuid, Candidate> = candidates_by_id(&state.pool, inventory_id, &near_ids)
        .await?
        .into_iter()
        .map(|c| (c.id, c))
        .collect();

    let decided: Vec<Vec<Decided>> = probes
        .iter()
        .zip(&neighbours)
        .map(|(probe, scored)| {
            let meaning: Vec<(Candidate, f32)> = scored
                .iter()
                .filter_map(|(id, score)| near.get(id).map(|c| (c.clone(), *score)))
                .collect();
            decide(probe, &exact, &meaning)
        })
        .collect();

    // The decided ids, read the way every item read answers: scoped to this inventory and live
    // again (the third scope), with their paths.
    let mut seen = BTreeSet::new();
    let hits: Vec<Hit> = decided
        .iter()
        .flatten()
        .filter(|d| seen.insert(d.id))
        .map(|d| Hit {
            id: d.id,
            score: d.score,
            matched: Match::Word,
        })
        .collect();
    let items: HashMap<Uuid, retrieve::Candidate> =
        retrieve::hydrate(&state.pool, inventory_id, &hits)
            .await?
            .into_iter()
            .map(|c| (c.item.id, c))
            .collect();

    let mut results = Vec::with_capacity(n);
    for list in decided {
        let matches: Vec<DuplicateMatch> = list
            .into_iter()
            .filter_map(|d| {
                let c = items.get(&d.id)?;
                Some(DuplicateMatch {
                    item: c.item.clone(),
                    path: c.path.clone(),
                    signal: d.signal,
                    add_offer: d.add_offer,
                })
            })
            .collect();
        for m in &matches {
            let signal = match m.signal {
                DuplicateSignal::Tag => "tag",
                DuplicateSignal::Serial => "serial",
                DuplicateSignal::Barcode => "barcode",
                DuplicateSignal::Name => "name",
                DuplicateSignal::Meaning => "meaning",
            };
            metrics::counter!("taldro_duplicate_hints_total", "signal" => signal).increment(1);
        }
        let answered = if matches.is_empty() { "no" } else { "yes" };
        metrics::counter!("taldro_duplicate_probes_total", "answered" => answered).increment(1);
        results.push(DuplicateResult { matches });
    }
    Ok(results)
}

/// Decided question 15: 1 to `DUPLICATE_BATCH` probes, and per probe the create rules except
/// that the name may be empty. Each probe's errors are reported as `probes.<i>.<field>`.
fn validate(req: DuplicateRequest) -> AppResult<Vec<DuplicateProbe>> {
    if req.probes.is_empty() || req.probes.len() > DUPLICATE_BATCH {
        return Err(AppError::field(
            "probes",
            &format!("must hold 1 to {DUPLICATE_BATCH} probes"),
        ));
    }
    let mut errors: Vec<FieldError> = Vec::new();
    let mut out = Vec::with_capacity(req.probes.len());
    for (i, p) in req.probes.into_iter().enumerate() {
        let mut v = Validator::new();
        let name = v.text("name", &p.name, 0, queries::NAME_MAX);
        let description = v.long_text("description", &p.description, queries::DESCRIPTION_MAX);
        let properties = queries::validate_properties(&mut v, p.properties);
        let tags = tags::validate_tags(&mut v, &p.tags);
        if let Err(AppError::Validation(found)) = v.finish() {
            errors.extend(found.into_iter().map(|e| FieldError {
                field: format!("probes.{i}.{}", e.field),
                message: e.message,
            }));
        }
        out.push(DuplicateProbe {
            name,
            description,
            properties,
            tags,
        });
    }
    if errors.is_empty() {
        Ok(out)
    } else {
        Err(AppError::Validation(errors))
    }
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DuplicateRequest {
    /// 1 to 50 (`DUPLICATE_BATCH`). Each is answered against the stored inventory only.
    pub probes: Vec<DuplicateProbe>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DuplicateAnswer {
    /// One per probe, in the request's order.
    pub results: Vec<DuplicateResult>,
}

#[derive(Debug, Clone, Default, Serialize, utoipa::ToSchema)]
pub struct DuplicateResult {
    /// At most three, strongest signal first. Empty: nothing here is the same.
    pub matches: Vec<DuplicateMatch>,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct DuplicateMatch {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
    pub signal: DuplicateSignal,
    /// Whether "Add n to it" is offered. Decided here so the two clients cannot drift.
    pub add_offer: bool,
}

/// Does this inventory already hold what is being created? One answer per probe, read from the
/// stored inventory only; nothing is written and nothing leaves the server.
#[utoipa::path(post, path = "/inventories/{inv}/duplicates", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = DuplicateRequest,
    responses((status = 200, description = "One result per probe, in the request's order", body = DuplicateAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the default body limit", body = ErrorBody),
              (status = 422, description = "validation_failed: probes is empty or holds more than 50, or a probe's field (probes.<i>.<field>) breaks the create rules", body = ErrorBody)))]
pub async fn find_duplicates(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<DuplicateRequest>,
) -> AppResult<Json<DuplicateAnswer>> {
    let probes = validate(req)?;
    let results = check(&state, m.inventory_id, &probes).await?;
    Ok(Json(DuplicateAnswer { results }))
}
