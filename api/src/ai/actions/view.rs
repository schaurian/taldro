//! A stored proposal as the card draws it: every name and path read from the database now, every
//! op of a `proposed` one re-validated against the inventory as it is now, and the change of a
//! confirmed one.

use std::collections::{HashMap, HashSet};

use sqlx::PgConnection;
use uuid::Uuid;

use crate::ai::actions::dto::{
    Blocked, ChangeView, LeftItem, OpView, ProposalState, ProposalView, UndoLeft,
};
use crate::ai::actions::store::{self, Loaded};
use crate::ai::actions::{Dest, OpKind, QUANTITY_MAX, StoredOp, UNDO_WINDOW};
use crate::ai::ask::AskItem;
use crate::ai::retrieve;
use crate::error::AppResult;
use crate::items::{queries, tags, write};

/// Names and paths of `ids` in this inventory, trashed or not. An id that is not there at all is
/// absent.
pub async fn ask_items(
    conn: &mut PgConnection,
    inv: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, AskItem>> {
    let mut out = HashMap::new();
    if ids.is_empty() {
        return Ok(out);
    }
    let rows = sqlx::query!(
        r#"select id as "id!", name as "name!" from items where inventory_id = $1 and id = any($2)"#,
        inv,
        ids
    )
    .fetch_all(&mut *conn)
    .await?;
    let mut paths = retrieve::paths_for(&mut *conn, inv, ids).await?;
    for r in rows {
        out.insert(
            r.id,
            AskItem {
                id: r.id,
                name: r.name,
                path: paths.remove(&r.id).unwrap_or_default(),
            },
        );
    }
    Ok(out)
}

/// What stops one op on these items, as it stands now: the first reason found, the live holder of
/// a tag that is taken, and a trashed holder that would yield it. `to` is `None` for an op with
/// no destination, `Some(None)` for the top level. `moved` are the items a move writes (a move of
/// contents moves its contents, not its source).
pub struct Check {
    pub blocked: Option<Blocked>,
    pub blocked_by: Option<Uuid>,
    pub yields_from: Option<Uuid>,
}

pub async fn check(
    conn: &mut PgConnection,
    inv: Uuid,
    op: &StoredOp,
    moved: &[Uuid],
    to: Option<Option<Uuid>>,
) -> AppResult<Check> {
    let mut c = Check {
        blocked: None,
        blocked_by: None,
        yields_from: None,
    };
    for id in moved {
        if !queries::item_is_live(&mut *conn, inv, *id).await? {
            c.blocked = Some(Blocked::NotFound);
            return Ok(c);
        }
    }
    if let Some(dest) = to {
        for id in moved {
            match write::move_problem(&mut *conn, inv, *id, dest).await? {
                Some(write::MoveProblem::PlaceGone) => {
                    c.blocked = Some(Blocked::PlaceGone);
                    return Ok(c);
                }
                Some(write::MoveProblem::Cycle) => {
                    c.blocked = Some(Blocked::Cycle);
                    return Ok(c);
                }
                None => {}
            }
        }
    }
    match op.op {
        OpKind::AddTag => {
            let holders = tags::holders(&mut *conn, inv, std::slice::from_ref(&op.value)).await?;
            for h in holders {
                let Some(holder) = h.item_id.filter(|id| !moved.contains(id)) else {
                    continue;
                };
                if h.trashed {
                    c.yields_from = Some(holder);
                } else {
                    c.blocked = Some(Blocked::TagTaken);
                    c.blocked_by = Some(holder);
                    return Ok(c);
                }
            }
        }
        OpKind::SetQuantity => {
            if !op
                .amount
                .is_some_and(|n| (0..=QUANTITY_MAX).contains(&i64::from(n)))
            {
                c.blocked = Some(Blocked::OutOfRange);
            }
        }
        OpKind::ChangeQuantity => {
            let delta = i64::from(op.amount.unwrap_or(0));
            for id in moved {
                let now = quantity(&mut *conn, inv, *id).await?;
                let after = i64::from(now) + delta;
                if after < 0 {
                    c.blocked = Some(Blocked::WouldGoBelowZero);
                    return Ok(c);
                }
                if after > QUANTITY_MAX {
                    c.blocked = Some(Blocked::OutOfRange);
                    return Ok(c);
                }
            }
        }
        _ => {}
    }
    Ok(c)
}

async fn quantity(conn: &mut PgConnection, inv: Uuid, id: Uuid) -> AppResult<i32> {
    Ok(sqlx::query_scalar!(
        "select quantity from items where inventory_id = $1 and id = $2",
        inv,
        id
    )
    .fetch_optional(&mut *conn)
    .await?
    .unwrap_or(0))
}

/// Re-validated now for `proposed`; hydrated (names, paths) for every state; `change` read for
/// `confirmed`.
pub async fn build(conn: &mut PgConnection, inv: Uuid, loaded: &Loaded) -> AppResult<ProposalView> {
    let mut ids: Vec<Uuid> = Vec::new();
    for op in &loaded.ops {
        ids.extend(op.items.iter().map(|s| s.id));
        ids.extend(op.contents.iter().map(|s| s.id));
        match &op.to {
            Dest::Item(d) => ids.push(*d),
            Dest::Choices(list) => ids.extend(list.iter().copied()),
            Dest::None | Dest::Top => {}
        }
    }
    let mut named = ask_items(&mut *conn, inv, &ids).await?;
    let live: HashSet<Uuid> = sqlx::query_scalar!(
        r#"select id as "id!" from items where inventory_id = $1 and id = any($2) and deleted_at is null"#,
        inv,
        &ids
    )
    .fetch_all(&mut *conn)
    .await?
    .into_iter()
    .collect();
    let open = loaded.state == ProposalState::Proposed;

    let mut ops = Vec::with_capacity(loaded.ops.len());
    for (index, op) in loaded.ops.iter().enumerate() {
        let item_of = |s: &crate::ai::actions::Snapshot, named: &HashMap<Uuid, AskItem>| {
            named.get(&s.id).map_or_else(
                || AskItem {
                    id: s.id,
                    name: s.name.clone(),
                    path: Vec::new(),
                },
                |a| AskItem {
                    id: a.id,
                    name: a.name.clone(),
                    path: a.path.clone(),
                },
            )
        };
        let place_of = |id: Uuid, i: usize, named: &HashMap<Uuid, AskItem>| {
            named.get(&id).map_or_else(
                || AskItem {
                    id,
                    name: op.to_names.get(i).cloned().unwrap_or_default(),
                    path: Vec::new(),
                },
                |a| AskItem {
                    id: a.id,
                    name: a.name.clone(),
                    path: a.path.clone(),
                },
            )
        };
        let (items, choices) = if op.pick_one {
            let choices = op
                .items
                .iter()
                .filter(|s| !open || live.contains(&s.id))
                .map(|s| item_of(s, &named))
                .collect();
            (Vec::new(), choices)
        } else {
            (
                op.items.iter().map(|s| item_of(s, &named)).collect(),
                Vec::new(),
            )
        };
        let (to, to_top, to_choices) = match &op.to {
            Dest::Item(d) => (Some(place_of(*d, 0, &named)), false, Vec::new()),
            Dest::Top => (None, true, Vec::new()),
            Dest::Choices(list) => (
                None,
                false,
                list.iter()
                    .enumerate()
                    .filter(|(_, d)| !open || live.contains(d))
                    .map(|(i, d)| place_of(*d, i, &named))
                    .collect(),
            ),
            Dest::None => (None, false, Vec::new()),
        };
        let contents: Vec<AskItem> = op.contents.iter().map(|s| item_of(s, &named)).collect();

        let mut view = OpView {
            index: index as u32,
            op: op.op,
            items,
            choices,
            to,
            to_top,
            to_choices,
            value: op.value.clone(),
            amount: op.amount,
            now_quantity: None,
            contents_count: contents.len() as u32,
            contents,
            blocked: None,
            blocked_by: None,
            yields_from: None,
        };
        if matches!(op.op, OpKind::SetQuantity | OpKind::ChangeQuantity)
            && !op.pick_one
            && op.items.len() == 1
        {
            view.now_quantity = Some(quantity(&mut *conn, inv, op.items[0].id).await?);
        }
        if op.op == OpKind::Trash {
            let mut n = 0u32;
            for s in &op.items {
                if live.contains(&s.id) {
                    n = n.saturating_add(store::live_descendants(&mut *conn, inv, s.id).await?);
                }
            }
            view.contents_count = if op.pick_one { 0 } else { n };
        }
        if open {
            let fixed_to = match &op.to {
                Dest::Item(d) => Some(Some(*d)),
                Dest::Top => Some(None),
                Dest::None | Dest::Choices(_) => None,
            };
            let c = if op.pick_one {
                // Only what can be known without the pick: the destination, and that some
                // choice is still there.
                if view.choices.is_empty() {
                    Check {
                        blocked: Some(Blocked::NotFound),
                        blocked_by: None,
                        yields_from: None,
                    }
                } else if let Some(Some(d)) = fixed_to
                    && !live.contains(&d)
                {
                    Check {
                        blocked: Some(Blocked::PlaceGone),
                        blocked_by: None,
                        yields_from: None,
                    }
                } else {
                    Check {
                        blocked: None,
                        blocked_by: None,
                        yields_from: None,
                    }
                }
            } else {
                let moved: Vec<Uuid> = if op.op == OpKind::MoveContents {
                    op.contents.iter().map(|s| s.id).collect()
                } else {
                    op.items.iter().map(|s| s.id).collect()
                };
                if matches!(op.to, Dest::Choices(_)) && view.to_choices.is_empty() {
                    Check {
                        blocked: Some(Blocked::PlaceGone),
                        blocked_by: None,
                        yields_from: None,
                    }
                } else {
                    check(&mut *conn, inv, op, &moved, fixed_to).await?
                }
            };
            view.blocked = c.blocked;
            for (slot, id) in [
                (&mut view.blocked_by, c.blocked_by),
                (&mut view.yields_from, c.yields_from),
            ] {
                if let Some(id) = id {
                    if !named.contains_key(&id) {
                        named.extend(ask_items(&mut *conn, inv, &[id]).await?);
                    }
                    *slot = named.get(&id).map(|a| AskItem {
                        id: a.id,
                        name: a.name.clone(),
                        path: a.path.clone(),
                    });
                }
            }
        }
        ops.push(view);
    }

    let change = if loaded.state == ProposalState::Confirmed {
        change_of(&mut *conn, inv, loaded.id).await?
    } else {
        None
    };
    Ok(ProposalView {
        id: loaded.id,
        state: loaded.state,
        expires_at: loaded.expires_at,
        ops,
        change,
    })
}

/// The change a confirmed proposal made: its rows, and what undo left.
async fn change_of(
    conn: &mut PgConnection,
    inv: Uuid,
    proposal: Uuid,
) -> AppResult<Option<ChangeView>> {
    let rows = sqlx::query!(
        r#"select change_id, item_id, done_at, undone_at, undo_left
             from ai_action_changes where proposal_id = $1 order by id"#,
        proposal
    )
    .fetch_all(&mut *conn)
    .await?;
    let Some(first) = rows.first() else {
        return Ok(None);
    };
    let left_ids: Vec<Uuid> = rows
        .iter()
        .filter(|r| r.undo_left.is_some())
        .map(|r| r.item_id)
        .collect();
    let named = ask_items(&mut *conn, inv, &left_ids).await?;
    let left = rows
        .iter()
        .filter_map(|r| {
            let reason = left_reason(r.undo_left.as_deref()?)?;
            let item = named.get(&r.item_id)?;
            Some(LeftItem {
                item: AskItem {
                    id: item.id,
                    name: item.name.clone(),
                    path: item.path.clone(),
                },
                reason,
            })
        })
        .collect();
    Ok(Some(ChangeView {
        change_id: first.change_id,
        count: rows.len() as u32,
        undo_until: first.done_at + UNDO_WINDOW,
        undone_at: rows.iter().find_map(|r| r.undone_at),
        left,
    }))
}

pub fn left_reason(s: &str) -> Option<UndoLeft> {
    Some(match s {
        "changed_since" => UndoLeft::ChangedSince,
        "tag_taken" => UndoLeft::TagTaken,
        "place_gone" => UndoLeft::PlaceGone,
        _ => return None,
    })
}
