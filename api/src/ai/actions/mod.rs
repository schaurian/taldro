//! Actions from Ask taldro (issue #460): the ops an editor's answer may propose, the snapshot a
//! proposal is stored with, and `normalise_actions` -- the one gate between what a model wrote and
//! a proposal a person may tap **Do it** on.
//!
//! Nothing here writes. A proposal changes nothing until it is confirmed, and confirm re-validates
//! everything; this module only decides what a proposal may hold at all. Every id it keeps is a
//! candidate of this ask, which was scoped to this inventory and this caller, so a model -- or an
//! item name that talked one into it -- cannot reach an item the asker could not read.

use std::collections::HashSet;

use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::ai::retrieve;
use crate::validate::Validator;

pub mod confirm;
pub mod dto;
pub mod handlers;
pub mod score;
pub mod store;
pub mod undo;
pub mod view;

pub const MAX_OPS: usize = 20;
pub const MAX_ITEMS: usize = 100;
pub const MAX_CHOICES: usize = 5;
pub const PROPOSAL_TTL: time::Duration = time::Duration::minutes(30);
pub const UNDO_WINDOW: time::Duration = time::Duration::hours(24);
/// How long a confirmed change's rows are kept: undo needs 24 hours, the rest is the record.
pub const CHANGE_RETENTION_DAYS: i32 = 90;
/// Confirms, cancels and undos per user per minute (`AppState::ai_action_limiter`), unless
/// `TALDRO_AI_ACTIONS_PER_MIN` says otherwise.
pub const ACTIONS_PER_MIN: u32 = 30;
pub const OVER_ITEMS: &str = "That is more than 100 things at once — try one box at a time.";
pub const OVER_OPS: &str = "That is more than 20 changes at once — try fewer at a time.";

/// The largest quantity a proposal may set, and the largest change it may make.
pub const QUANTITY_MAX: i64 = 1_000_000;

#[derive(
    Debug,
    Clone,
    Copy,
    PartialEq,
    Eq,
    Hash,
    PartialOrd,
    Ord,
    Serialize,
    Deserialize,
    utoipa::ToSchema,
)]
#[serde(rename_all = "snake_case")]
pub enum OpKind {
    Move,
    MoveContents,
    SetQuantity,
    ChangeQuantity,
    AddTag,
    RemoveTag,
    Rename,
    Trash,
}

impl OpKind {
    /// The `ai_action_changes.op` word and the metric label.
    pub fn as_str(self) -> &'static str {
        match self {
            OpKind::Move => "move",
            OpKind::MoveContents => "move_contents",
            OpKind::SetQuantity => "set_quantity",
            OpKind::ChangeQuantity => "change_quantity",
            OpKind::AddTag => "add_tag",
            OpKind::RemoveTag => "remove_tag",
            OpKind::Rename => "rename",
            OpKind::Trash => "trash",
        }
    }

    fn parse(s: &str) -> Option<OpKind> {
        Some(match s {
            "move" => OpKind::Move,
            "move_contents" => OpKind::MoveContents,
            "set_quantity" => OpKind::SetQuantity,
            "change_quantity" => OpKind::ChangeQuantity,
            "add_tag" => OpKind::AddTag,
            "remove_tag" => OpKind::RemoveTag,
            "rename" => OpKind::Rename,
            "trash" => OpKind::Trash,
            _ => return None,
        })
    }

    fn has_destination(self) -> bool {
        matches!(self, OpKind::Move | OpKind::MoveContents)
    }
}

/// An item as the preview was drawn from it. Stored in `ai_proposals.ops`; compared at confirm.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Snapshot {
    pub id: Uuid,
    pub name: String,
    pub parent_id: Option<Uuid>,
    pub quantity: i32,
    pub tags: Vec<String>,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

impl Snapshot {
    fn of(c: &retrieve::Candidate) -> Snapshot {
        Snapshot {
            id: c.id(),
            name: c.item.name.clone(),
            parent_id: c.item.parent_id,
            quantity: c.item.quantity,
            tags: c.item.tags.clone(),
            updated_at: c.item.updated_at,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", content = "ids", rename_all = "snake_case")]
pub enum Dest {
    None,
    Top,
    Item(Uuid),
    Choices(Vec<Uuid>),
}

/// One normalised op, as `ai_proposals.ops` stores it (a JSON array of these).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct StoredOp {
    pub op: OpKind,
    /// Plain op: the items acted on. `pick_one`: the 2..=5 choices, exactly one meant.
    pub items: Vec<Snapshot>,
    pub pick_one: bool,
    pub to: Dest,
    /// The destination names as the ask read them, in `to`'s order: what the thread's history
    /// line says. Never what a card shows -- the view reads names now.
    #[serde(default)]
    pub to_names: Vec<String>,
    /// The tag or the new name; "" otherwise.
    pub value: String,
    /// set_quantity: the target; change_quantity: the signed delta; None otherwise.
    pub amount: Option<i32>,
    /// move_contents: the source's live direct children as read at ask (filled in A1); trash: empty.
    pub contents: Vec<Snapshot>,
    /// trash: live descendants at ask, for the cap and the card (filled in A1).
    pub subtree: u32,
}

/// Why a raw op did not make it into the proposal. One metric label each.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Dropped {
    Malformed,
    UnknownOp,
    UnknownId,
    NoTarget,
    BadValue,
    Cycle,
    Empty,
    TagAbsent,
    TagPresent,
    Duplicate,
}

impl Dropped {
    /// The metric label, snake_case.
    pub fn as_str(self) -> &'static str {
        match self {
            Dropped::Malformed => "malformed",
            Dropped::UnknownOp => "unknown_op",
            Dropped::UnknownId => "unknown_id",
            Dropped::NoTarget => "no_target",
            Dropped::BadValue => "bad_value",
            Dropped::Cycle => "cycle",
            Dropped::Empty => "empty",
            Dropped::TagAbsent => "tag_absent",
            Dropped::TagPresent => "tag_present",
            Dropped::Duplicate => "duplicate",
        }
    }
}

#[derive(Debug)]
pub struct Normalised {
    pub ops: Vec<StoredOp>,
    pub dropped: Vec<Dropped>,
    pub over_ops: bool,
}

/// Pure. `candidates` are this ask's, scoped to this inventory and caller; their order is score order.
///
/// Each raw element is read on its own and leniently: one bad op is dropped with its reason and
/// never costs the others or the answer. An op survives only if every id it names -- target AND
/// destination -- is a candidate (`"top"` is the only other word a destination may be).
pub fn normalise_actions(
    raw: Vec<serde_json::Value>,
    candidates: &[retrieve::Candidate],
) -> Normalised {
    let mut ops: Vec<StoredOp> = Vec::new();
    let mut dropped: Vec<Dropped> = Vec::new();
    let mut named: HashSet<Uuid> = HashSet::new();
    for value in raw {
        match one(&value, candidates) {
            Ok(op) => {
                if op.items.iter().any(|s| named.contains(&s.id)) {
                    dropped.push(Dropped::Duplicate);
                    continue;
                }
                named.extend(op.items.iter().map(|s| s.id));
                ops.push(op);
            }
            Err(why) => dropped.push(why),
        }
    }
    if ops.len() > MAX_OPS {
        return Normalised {
            ops: Vec::new(),
            dropped,
            over_ops: true,
        };
    }
    Normalised {
        ops,
        dropped,
        over_ops: false,
    }
}

fn candidate_of<'a>(
    s: &str,
    candidates: &'a [retrieve::Candidate],
) -> Option<&'a retrieve::Candidate> {
    let id = Uuid::parse_str(s.trim()).ok()?;
    candidates.iter().find(|c| c.id() == id)
}

/// The strings of an array field; a missing field is empty, anything else that is not a list of
/// strings is malformed.
fn strings(value: &serde_json::Value, key: &str) -> Result<Vec<String>, Dropped> {
    match value.get(key) {
        None | Some(serde_json::Value::Null) => Ok(Vec::new()),
        Some(serde_json::Value::Array(list)) => list
            .iter()
            .map(|v| v.as_str().map(str::to_owned).ok_or(Dropped::Malformed))
            .collect(),
        Some(_) => Err(Dropped::Malformed),
    }
}

/// Highest candidate score first, stable, at most [`MAX_CHOICES`].
fn best(mut list: Vec<&retrieve::Candidate>) -> Vec<&retrieve::Candidate> {
    list.sort_by(|a, b| {
        b.score
            .partial_cmp(&a.score)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    list.truncate(MAX_CHOICES);
    list
}

/// A destination's score, for ordering choices: its candidate's, or nothing.
fn score_of(id: Uuid, candidates: &[retrieve::Candidate]) -> f32 {
    candidates
        .iter()
        .find(|c| c.id() == id)
        .map_or(f32::MIN, |c| c.score)
}

/// Whether moving `item` into `dest` would put it inside itself.
fn cycles(item: &retrieve::Candidate, dest: Uuid, candidates: &[retrieve::Candidate]) -> bool {
    dest == item.id()
        || candidates
            .iter()
            .find(|c| c.id() == dest)
            .is_some_and(|d| d.path.iter().any(|p| p.id == item.id()))
}

fn one(value: &serde_json::Value, candidates: &[retrieve::Candidate]) -> Result<StoredOp, Dropped> {
    if !value.is_object() {
        return Err(Dropped::Malformed);
    }
    let op = value
        .get("op")
        .and_then(serde_json::Value::as_str)
        .and_then(OpKind::parse)
        .ok_or(Dropped::UnknownOp)?;
    let item_ids = strings(value, "item_ids")?;
    let to_ids = strings(value, "to_ids")?;
    let pick_one = value
        .get("pick_one")
        .and_then(serde_json::Value::as_bool)
        .unwrap_or(false);
    let raw_value = match value.get("value") {
        None | Some(serde_json::Value::Null) => String::new(),
        Some(serde_json::Value::String(s)) => s.clone(),
        Some(serde_json::Value::Number(n)) => n.to_string(),
        Some(_) => return Err(Dropped::Malformed),
    };

    // Every id must be a candidate: the whole op goes otherwise.
    let mut items: Vec<&retrieve::Candidate> = Vec::new();
    for s in &item_ids {
        let c = candidate_of(s, candidates).ok_or(Dropped::UnknownId)?;
        if !items.iter().any(|i| i.id() == c.id()) {
            items.push(c);
        }
    }
    // A destination must be a candidate too: it needs no snapshot, so this lookup is the only
    // thing between a model and a move into an item the asker cannot read.
    let mut dests: Vec<Uuid> = Vec::new();
    let mut top = false;
    for s in &to_ids {
        if s.trim() == "top" {
            top = true;
            continue;
        }
        let d = candidate_of(s, candidates).ok_or(Dropped::UnknownId)?.id();
        if !dests.contains(&d) {
            dests.push(d);
        }
    }
    if items.is_empty() {
        return Err(Dropped::NoTarget);
    }

    // Choices: `pick_one` governs the items, and with one id it is a plain op.
    let pick_one = pick_one && items.len() > 1;
    if pick_one {
        items = best(items);
    }

    // The value.
    let (value_out, amount) = match op {
        OpKind::SetQuantity => {
            let n = quantity(&raw_value).ok_or(Dropped::BadValue)?;
            if !(0..=QUANTITY_MAX).contains(&n) {
                return Err(Dropped::BadValue);
            }
            (String::new(), Some(n as i32))
        }
        OpKind::ChangeQuantity => {
            let n = quantity(&raw_value).ok_or(Dropped::BadValue)?;
            if n == 0 || !(-QUANTITY_MAX..=QUANTITY_MAX).contains(&n) {
                return Err(Dropped::BadValue);
            }
            (String::new(), Some(n as i32))
        }
        OpKind::AddTag | OpKind::RemoveTag => {
            let mut v = Validator::new();
            let tags = crate::items::tags::validate_tags(&mut v, std::slice::from_ref(&raw_value));
            if v.finish().is_err() || tags.len() != 1 {
                return Err(Dropped::BadValue);
            }
            (tags.into_iter().next().unwrap_or_default(), None)
        }
        OpKind::Rename => {
            let mut v = Validator::new();
            let name = v.text(
                "name",
                &raw_value,
                crate::items::queries::NAME_MIN,
                crate::items::queries::NAME_MAX,
            );
            if v.finish().is_err() {
                return Err(Dropped::BadValue);
            }
            (name, None)
        }
        OpKind::Move | OpKind::MoveContents | OpKind::Trash => (String::new(), None),
    };

    // The destination.
    let to = if op.has_destination() {
        if dests.is_empty() && !top {
            return Err(Dropped::NoTarget);
        }
        if dests.is_empty() {
            Dest::Top
        } else {
            // A destination that would put an item inside itself is removed; none left is a cycle.
            let mut places: Vec<Uuid> = dests
                .into_iter()
                .filter(|d| !items.iter().any(|i| cycles(i, *d, candidates)))
                .collect();
            places.sort_by(|a, b| {
                score_of(*b, candidates)
                    .partial_cmp(&score_of(*a, candidates))
                    .unwrap_or(std::cmp::Ordering::Equal)
            });
            places.truncate(MAX_CHOICES);
            match places.len() {
                0 => return Err(Dropped::Cycle),
                1 => Dest::Item(places[0]),
                _ => Dest::Choices(places),
            }
        }
    } else {
        Dest::None
    };

    // Rules that remove items: an empty box has no contents to move; a tag absent cannot be
    // removed and a tag present cannot be added.
    match op {
        OpKind::MoveContents => {
            items.retain(|c| c.item.child_count > 0);
            if items.is_empty() {
                return Err(Dropped::Empty);
            }
        }
        OpKind::RemoveTag => {
            items.retain(|c| c.item.tags.iter().any(|t| t == &value_out));
            if items.is_empty() {
                return Err(Dropped::TagAbsent);
            }
        }
        OpKind::AddTag => {
            items.retain(|c| !c.item.tags.iter().any(|t| t == &value_out));
            if items.is_empty() {
                return Err(Dropped::TagPresent);
            }
        }
        _ => {}
    }
    let pick_one = pick_one && items.len() > 1;
    let name_of = |id: &Uuid| {
        candidates
            .iter()
            .find(|c| c.id() == *id)
            .map(|c| c.item.name.clone())
            .unwrap_or_default()
    };
    let to_names = match &to {
        Dest::Item(d) => vec![name_of(d)],
        Dest::Choices(list) => list.iter().map(name_of).collect(),
        Dest::None | Dest::Top => Vec::new(),
    };

    Ok(StoredOp {
        op,
        items: items.into_iter().map(Snapshot::of).collect(),
        pick_one,
        to,
        to_names,
        value: value_out,
        amount,
        contents: Vec::new(),
        subtree: 0,
    })
}

/// A quantity as a model writes it: an integer, possibly signed with `+`, nothing else.
fn quantity(s: &str) -> Option<i64> {
    let t = s.trim();
    let t = t.strip_prefix('+').unwrap_or(t);
    t.parse::<i64>().ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::items::model::{ItemDto, PathEntry};
    use serde_json::json;
    use std::collections::BTreeMap;

    fn cand(
        name: &str,
        parent: &[&retrieve::Candidate],
        children: i64,
        score: f32,
    ) -> retrieve::Candidate {
        let at = time::OffsetDateTime::from_unix_timestamp(1_760_000_000).expect("a date");
        let path: Vec<PathEntry> = parent
            .first()
            .map(|p| {
                let mut path = p.path.clone();
                path.push(PathEntry {
                    id: p.id(),
                    name: p.item.name.clone(),
                });
                path
            })
            .unwrap_or_default();
        retrieve::Candidate {
            item: ItemDto {
                id: Uuid::now_v7(),
                inventory_id: Uuid::from_u128(7),
                parent_id: parent.first().map(|p| p.id()),
                name: name.to_owned(),
                description: String::new(),
                quantity: 3,
                number: None,
                tags: Vec::new(),
                properties: BTreeMap::new(),
                image: None,
                child_count: children,
                deleted_at: None,
                created_at: at,
                updated_at: at,
                purchase: None,
            },
            path,
            score,
            matched: retrieve::Match::Word,
        }
    }

    struct House {
        garage: retrieve::Candidate,
        attic: retrieve::Candidate,
        drill: retrieve::Candidate,
        sleeping_bag: retrieve::Candidate,
        empty_box: retrieve::Candidate,
    }

    fn house() -> House {
        let garage = cand("Garage", &[], 2, 0.4);
        let attic = cand("Attic", &[], 0, 0.3);
        let drill = cand("Cordless drill", &[&garage], 0, 0.9);
        let mut sleeping_bag = cand("Sleeping bag", &[], 0, 0.2);
        sleeping_bag.item.tags = vec!["camping".to_owned()];
        let empty_box = cand("Empty box", &[&garage], 0, 0.1);
        House {
            garage,
            attic,
            drill,
            sleeping_bag,
            empty_box,
        }
    }

    impl House {
        fn all(&self) -> Vec<retrieve::Candidate> {
            vec![
                self.garage.clone(),
                self.attic.clone(),
                self.drill.clone(),
                self.sleeping_bag.clone(),
                self.empty_box.clone(),
            ]
        }
    }

    fn raw(
        op: &str,
        items: &[Uuid],
        pick_one: bool,
        to: &[String],
        value: &str,
    ) -> serde_json::Value {
        json!({ "op": op, "item_ids": items.iter().map(Uuid::to_string).collect::<Vec<_>>(),
                "pick_one": pick_one, "to_ids": to, "value": value })
    }

    fn to(ids: &[Uuid]) -> Vec<String> {
        ids.iter().map(Uuid::to_string).collect()
    }

    /// **MUST-RUN mutation ME2 (#460).** A destination must be a candidate. A destination needs no
    /// snapshot, so without the lookup a move to any UUID -- an item of another inventory, or one
    /// the asker cannot read -- would survive as `Dest::Item(foreign)`.
    /// Mutation: accept any UUID in `to_ids` -> `ops` is not empty.
    #[test]
    fn a_destination_that_is_not_a_candidate_drops_the_op() {
        let h = house();
        let foreign = Uuid::now_v7();
        let n = normalise_actions(
            vec![raw("move", &[h.drill.id()], false, &to(&[foreign]), "")],
            &h.all(),
        );
        assert!(n.ops.is_empty(), "{:?}", n.ops);
        assert_eq!(n.dropped, vec![Dropped::UnknownId]);
    }

    /// Mutation: skip the candidate lookup for `item_ids` -> the op survives.
    #[test]
    fn an_invented_item_id_drops_the_op() {
        let h = house();
        let n = normalise_actions(
            vec![raw(
                "trash",
                &[h.drill.id(), Uuid::now_v7()],
                false,
                &[],
                "",
            )],
            &h.all(),
        );
        assert!(n.ops.is_empty());
        assert_eq!(n.dropped, vec![Dropped::UnknownId]);
    }

    /// Mutation: accept any word in `to_ids` -> "attic" survives.
    #[test]
    fn a_destination_top_is_the_only_word() {
        let h = house();
        let n = normalise_actions(
            vec![
                raw("move", &[h.drill.id()], false, &["top".to_owned()], ""),
                raw("move", &[h.attic.id()], false, &["attic".to_owned()], ""),
            ],
            &h.all(),
        );
        assert_eq!(n.ops.len(), 1);
        assert_eq!(n.ops[0].to, Dest::Top);
        assert_eq!(n.dropped, vec![Dropped::UnknownId]);
    }

    /// ME4. At most five choices, the five best scored.
    /// Mutation: `MAX_CHOICES = 6` -> six are kept.
    #[test]
    fn seven_choices_keep_the_five_best_scored() {
        let drills: Vec<retrieve::Candidate> = (0..7)
            .map(|i| cand(&format!("Drill {i}"), &[], 0, i as f32 / 10.0))
            .collect();
        let attic = cand("Attic", &[], 0, 0.0);
        let mut all = drills.clone();
        all.push(attic.clone());
        let ids: Vec<Uuid> = drills.iter().map(retrieve::Candidate::id).collect();
        let n = normalise_actions(vec![raw("move", &ids, true, &to(&[attic.id()]), "")], &all);
        assert_eq!(n.ops.len(), 1);
        assert!(n.ops[0].pick_one);
        let kept: Vec<Uuid> = n.ops[0].items.iter().map(|s| s.id).collect();
        assert_eq!(kept, ids[2..].iter().rev().copied().collect::<Vec<_>>());
    }

    /// Mutation: keep `pick_one` as written -> the op is a one-item choice.
    #[test]
    fn pick_one_with_one_id_is_a_plain_op() {
        let h = house();
        let n = normalise_actions(vec![raw("trash", &[h.drill.id()], true, &[], "")], &h.all());
        assert_eq!(n.ops.len(), 1);
        assert!(!n.ops[0].pick_one);
    }

    /// Nothing goes to two places: two destinations are choices whatever `pick_one` says.
    /// Mutation: take the first destination -> `Dest::Item`.
    #[test]
    fn two_destinations_are_choices() {
        let h = house();
        let n = normalise_actions(
            vec![raw(
                "move",
                &[h.sleeping_bag.id()],
                false,
                &to(&[h.attic.id(), h.garage.id()]),
                "",
            )],
            &h.all(),
        );
        assert_eq!(
            n.ops[0].to,
            Dest::Choices(vec![h.garage.id(), h.attic.id()])
        );
        assert!(!n.ops[0].pick_one);
    }

    /// ME5. A move into its own subtree is dropped.
    /// Mutation: skip the path check -> the garage moves into the drill's... box.
    #[test]
    fn a_move_into_its_own_box_is_dropped_as_cycle() {
        let h = house();
        let n = normalise_actions(
            vec![
                raw(
                    "move",
                    &[h.garage.id()],
                    false,
                    &to(&[h.empty_box.id()]),
                    "",
                ),
                raw("move", &[h.attic.id()], false, &to(&[h.attic.id()]), ""),
            ],
            &h.all(),
        );
        assert!(n.ops.is_empty(), "{:?}", n.ops);
        assert_eq!(n.dropped, vec![Dropped::Cycle, Dropped::Cycle]);
    }

    /// ME6. Quantities in range; a change is non-zero; a word is not a number.
    /// Mutation: set range upper bound `i32::MAX` -> 1_000_001 survives.
    #[test]
    fn quantity_values_out_of_range_drop_the_op() {
        let h = house();
        let d = [h.drill.id()];
        let n = normalise_actions(
            vec![
                raw("set_quantity", &d, false, &[], "1000001"),
                raw("change_quantity", &d, false, &[], "0"),
                raw("change_quantity", &d, false, &[], "two"),
                raw("set_quantity", &d, false, &[], "-1"),
                raw("change_quantity", &d, false, &[], "-1000001"),
            ],
            &h.all(),
        );
        assert!(n.ops.is_empty(), "{:?}", n.ops);
        assert_eq!(n.dropped, vec![Dropped::BadValue; 5]);
        let ok = normalise_actions(
            vec![
                raw("change_quantity", &d, false, &[], "+3"),
                raw("set_quantity", &[h.attic.id()], false, &[], "1000000"),
            ],
            &h.all(),
        );
        assert_eq!(
            ok.ops.iter().map(|o| o.amount).collect::<Vec<_>>(),
            vec![Some(3), Some(1_000_000)]
        );
    }

    /// Mutation: skip the name validator -> the rename survives.
    #[test]
    fn a_name_over_200_characters_drops_the_rename() {
        let h = house();
        let n = normalise_actions(
            vec![raw("rename", &[h.drill.id()], false, &[], &"x".repeat(201))],
            &h.all(),
        );
        assert!(n.ops.is_empty());
        assert_eq!(n.dropped, vec![Dropped::BadValue]);
        let ok = normalise_actions(
            vec![raw("rename", &[h.drill.id()], false, &[], "  Drill  ")],
            &h.all(),
        );
        assert_eq!(ok.ops[0].value, "Drill");
    }

    /// Mutation: drop the child-count check -> the op survives.
    #[test]
    fn move_contents_of_an_empty_box_is_dropped() {
        let h = house();
        let n = normalise_actions(
            vec![raw(
                "move_contents",
                &[h.empty_box.id()],
                false,
                &to(&[h.attic.id()]),
                "",
            )],
            &h.all(),
        );
        assert!(n.ops.is_empty());
        assert_eq!(n.dropped, vec![Dropped::Empty]);
    }

    /// Mutation: drop the held-tag check -> the remove survives.
    #[test]
    fn remove_tag_the_item_does_not_hold_is_dropped() {
        let h = house();
        let n = normalise_actions(
            vec![
                raw("remove_tag", &[h.drill.id()], false, &[], "camping"),
                raw("add_tag", &[h.sleeping_bag.id()], false, &[], "camping"),
                raw("remove_tag", &[h.sleeping_bag.id()], false, &[], "camping"),
            ],
            &h.all(),
        );
        assert_eq!(n.dropped, vec![Dropped::TagAbsent, Dropped::TagPresent]);
        assert_eq!(n.ops.len(), 1);
        assert_eq!(n.ops[0].op, OpKind::RemoveTag);
    }

    /// One op per item: a later op naming an item an earlier op names is dropped.
    /// Mutation: skip the duplicate check -> two ops.
    #[test]
    fn a_second_op_on_the_same_item_is_dropped() {
        let h = house();
        let n = normalise_actions(
            vec![
                raw("move", &[h.drill.id()], false, &to(&[h.attic.id()]), ""),
                raw("rename", &[h.drill.id()], false, &[], "Drill"),
            ],
            &h.all(),
        );
        assert_eq!(n.ops.len(), 1);
        assert_eq!(n.dropped, vec![Dropped::Duplicate]);
    }

    /// More than twenty kept ops is no proposal at all.
    /// Mutation: truncate to twenty instead -> twenty ops.
    #[test]
    fn twenty_one_ops_are_no_proposal() {
        let things: Vec<retrieve::Candidate> = (0..21)
            .map(|i| cand(&format!("T{i}"), &[], 0, 0.5))
            .collect();
        let raws = things
            .iter()
            .map(|t| raw("trash", &[t.id()], false, &[], ""))
            .collect();
        let n = normalise_actions(raws, &things);
        assert!(n.ops.is_empty());
        assert!(n.over_ops);
        let twenty = normalise_actions(
            things[..20]
                .iter()
                .map(|t| raw("trash", &[t.id()], false, &[], ""))
                .collect(),
            &things,
        );
        assert_eq!(twenty.ops.len(), 20);
        assert!(!twenty.over_ops);
    }

    /// Mutation: fail the whole list on one bad element -> no ops.
    #[test]
    fn a_non_object_element_is_malformed_and_the_rest_stand() {
        let h = house();
        let n = normalise_actions(
            vec![
                json!("move it"),
                json!({"op": "fly", "item_ids": [h.drill.id().to_string()]}),
                raw("trash", &[], false, &[], ""),
                raw("move", &[h.drill.id()], false, &[], ""),
                raw("trash", &[h.drill.id()], false, &[], ""),
            ],
            &h.all(),
        );
        assert_eq!(
            n.dropped,
            vec![
                Dropped::Malformed,
                Dropped::UnknownOp,
                Dropped::NoTarget,
                Dropped::NoTarget
            ]
        );
        assert_eq!(n.ops.len(), 1);
        assert_eq!(n.ops[0].op, OpKind::Trash);
        assert_eq!(n.ops[0].items[0].name, "Cordless drill");
    }

    #[test]
    fn every_dropped_reason_has_a_snake_case_label() {
        assert_eq!(Dropped::UnknownId.as_str(), "unknown_id");
        assert_eq!(Dropped::TagPresent.as_str(), "tag_present");
    }
}
