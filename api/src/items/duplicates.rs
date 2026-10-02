//! Duplicate detection (#378): does this inventory already hold the thing being created?
//! Free and local. Spec: docs/superpowers/specs/2026-10-01-duplicate-detection-design.md.

use std::collections::{BTreeMap, BTreeSet, HashMap};

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::{ItemDto, PathEntry};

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
              (status = 422, description = "validation_failed: probes is empty or holds more than 50, or a probe's field (probes.<i>.<field>) breaks the create rules", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn find_duplicates(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppJson(_req): AppJson<DuplicateRequest>,
) -> AppResult<Json<DuplicateAnswer>> {
    // P1 of docs/superpowers/plans/2026-10-01-duplicate-detection.md: the contract only. The 501
    // comes after the extractors, so the role and the body are checked as they will be for real.
    Err(AppError::NotImplemented)
}
