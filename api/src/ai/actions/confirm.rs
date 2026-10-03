//! Do it, and Cancel. Confirm re-validates every op under the inventory lock and writes all of
//! them or none; the body names which stored choice was picked and which ops are skipped, and
//! never a value, a target or a destination of its own.

use std::collections::HashSet;

use sqlx::types::Json;
use sqlx::{PgConnection, PgTransaction};
use uuid::Uuid;

use crate::AppState;
use crate::ai::actions::dto::{ConfirmRequest, ProposalState, ProposalView};
use crate::ai::actions::store::{self, Loaded};
use crate::ai::actions::{Dest, OpKind, Snapshot, StoredOp, view};
use crate::error::{AppError, AppResult};
use crate::inventories::extract::{Editor, Member};
use crate::items::{queries, write};

/// One op as it will be written: the items and the destination taken ONLY from the stored op.
pub struct Step<'a> {
    pub index: u32,
    pub op: &'a StoredOp,
    /// The items written: the op's items (one, for a choice), or a move's contents.
    pub items: Vec<Snapshot>,
    /// `Some(None)` is the top level; `None` an op with no destination.
    pub to: Option<Option<Uuid>>,
}

fn invalid(field: &str, message: &str) -> AppError {
    AppError::field(field, message)
}

/// The body against the stored ops. 422 for an index that is not an op, a pick outside the stored
/// choices, a choice op without a pick, every op skipped, or one item in two ops.
pub fn resolve<'a>(ops: &'a [StoredOp], req: &ConfirmRequest) -> AppResult<Vec<Step<'a>>> {
    let n = ops.len() as u32;
    if req.skip.iter().any(|i| *i >= n) {
        return Err(invalid("skip", "names an op this proposal does not have"));
    }
    let mut picked: HashSet<u32> = HashSet::new();
    for p in &req.picks {
        if p.index >= n {
            return Err(invalid("picks", "names an op this proposal does not have"));
        }
        if !picked.insert(p.index) {
            return Err(invalid("picks", "names one op twice"));
        }
    }
    let mut steps = Vec::new();
    let mut seen: HashSet<Uuid> = HashSet::new();
    for (i, op) in ops.iter().enumerate() {
        let index = i as u32;
        if req.skip.contains(&index) {
            continue;
        }
        let pick = req.picks.iter().find(|p| p.index == index);
        let chosen: Vec<Snapshot> = if op.pick_one {
            let id = pick
                .and_then(|p| p.item_id)
                .ok_or_else(|| invalid("picks", "a choice needs a pick"))?;
            let s = op
                .items
                .iter()
                .find(|s| s.id == id)
                .ok_or_else(|| invalid("picks", "must be one of the stored choices"))?;
            vec![s.clone()]
        } else {
            op.items.clone()
        };
        // A destination is the stored one; a `to_id` counts only where the stored op offers a
        // choice of places, and then only one of them.
        let to = match &op.to {
            Dest::None => None,
            Dest::Top => Some(None),
            Dest::Item(d) => Some(Some(*d)),
            Dest::Choices(list) => {
                let id = pick
                    .and_then(|p| p.to_id)
                    .ok_or_else(|| invalid("picks", "a choice of places needs a pick"))?;
                if !list.contains(&id) {
                    return Err(invalid("picks", "must be one of the stored places"));
                }
                Some(Some(id))
            }
        };
        let items = if op.op == OpKind::MoveContents {
            let sources: Vec<Uuid> = chosen.iter().map(|s| s.id).collect();
            op.contents
                .iter()
                .filter(|c| c.parent_id.is_some_and(|p| sources.contains(&p)))
                .cloned()
                .collect()
        } else {
            chosen
        };
        for s in &items {
            if !seen.insert(s.id) {
                return Err(invalid("picks", "names one item in two changes"));
            }
        }
        steps.push(Step {
            index,
            op,
            items,
            to,
        });
    }
    if steps.is_empty() {
        return Err(invalid("skip", "skips every op"));
    }
    Ok(steps)
}

/// Whether one step can no longer be done as the card showed it: an item changed since the ask,
/// or the op is blocked now.
async fn is_stale(conn: &mut PgConnection, inv: Uuid, step: &Step<'_>) -> AppResult<bool> {
    for snap in &step.items {
        match write::state_of(&mut *conn, inv, snap.id).await? {
            Some((now, true)) if now.updated_at == snap.updated_at => {}
            _ => return Ok(true),
        }
    }
    let ids: Vec<Uuid> = step.items.iter().map(|s| s.id).collect();
    Ok(view::check(&mut *conn, inv, step.op, &ids, step.to)
        .await?
        .blocked
        .is_some())
}

/// Writes one step and its change rows. `Ok(false)` is a write the database refused because
/// something changed in between (a range, a tag): the caller rolls everything back as stale.
async fn apply(
    tx: &mut PgTransaction<'_>,
    m: &Member<Editor>,
    change_id: Uuid,
    proposal: Uuid,
    step: &Step<'_>,
) -> AppResult<Option<u32>> {
    let inv = m.inventory_id;
    let mut written = 0u32;
    for s in &step.items {
        let Some((before, true)) = write::state_of(tx, inv, s.id).await? else {
            return Ok(None);
        };
        let op = step.op;
        match op.op {
            OpKind::Move | OpKind::MoveContents => {
                let to = step.to.flatten();
                if write::move_problem(tx, inv, s.id, to).await?.is_some() {
                    return Ok(None);
                }
                write::set_parent(tx, inv, s.id, to).await?;
            }
            OpKind::SetQuantity => {
                write::set_quantity(tx, inv, s.id, op.amount.unwrap_or(before.quantity)).await?;
            }
            OpKind::ChangeQuantity => {
                if write::add_quantity(tx, inv, s.id, op.amount.unwrap_or(0))
                    .await?
                    .is_none()
                {
                    return Ok(None);
                }
            }
            OpKind::AddTag => match write::add_tag(tx, inv, s.id, &op.value).await {
                Ok(_) => {}
                Err(
                    AppError::TagTaken { .. }
                    | AppError::NumberRetired { .. }
                    | AppError::Validation(_),
                ) => return Ok(None),
                Err(e) => return Err(e),
            },
            OpKind::RemoveTag => {
                write::remove_tag(tx, inv, s.id, &op.value).await?;
            }
            OpKind::Rename => {
                write::rename(tx, inv, s.id, &op.value).await?;
            }
            OpKind::Trash => {
                write::trash_subtree(tx, inv, s.id).await?;
            }
        }
        let Some((after, _)) = write::state_of(tx, inv, s.id).await? else {
            return Ok(None);
        };
        sqlx::query!(
            "insert into ai_action_changes (id, change_id, proposal_id, inventory_id, item_id, user_id, op, before, after)
             values ($1, $2, $3, $4, $5, $6, $7, $8, $9)",
            Uuid::now_v7(),
            change_id,
            proposal,
            inv,
            s.id,
            m.user.id,
            op.op.as_str(),
            Json(&before) as Json<&write::ItemState>,
            Json(&after) as Json<&write::ItemState>
        )
        .execute(&mut **tx)
        .await?;
        written += 1;
    }
    Ok(Some(written))
}

pub async fn confirm(
    state: &AppState,
    m: &Member<Editor>,
    id: Uuid,
    req: ConfirmRequest,
) -> AppResult<ProposalView> {
    let ai = state.config.ai.as_ref().ok_or(AppError::AiDisabled)?;
    if !ai.actions {
        return Err(AppError::AiActionsOff);
    }
    state
        .ai_action_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    // 1. Its creator, its inventory, open. `for update` so a second confirm waits and then finds
    // it `confirmed`.
    let p = store::load_proposal(&mut tx, id, m.user.id, m.inventory_id, true)
        .await?
        .ok_or(AppError::NotFound("proposal"))?;
    if p.state != ProposalState::Proposed {
        return Err(AppError::ProposalClosed);
    }
    // 2. The body names choices and skips; it never carries a value, a target or a destination.
    let plan = resolve(&p.ops, &req)?;
    // 3. Re-validate EVERYTHING before writing anything.
    let mut stale = false;
    for step in &plan {
        if is_stale(&mut tx, m.inventory_id, step).await? {
            stale = true;
        }
    }
    if stale {
        drop(tx);
        return Err(stale_now(state, m, &p).await);
    }
    // 4. Write through the shared item functions; one change row per item; mark confirmed.
    let change_id = Uuid::now_v7();
    let mut written: Vec<Uuid> = Vec::new();
    for step in &plan {
        match apply(&mut tx, m, change_id, p.id, step).await? {
            Some(_) => written.extend(step.items.iter().map(|s| s.id)),
            None => {
                drop(tx);
                return Err(stale_now(state, m, &p).await);
            }
        }
    }
    store::mark(&mut tx, p.id, ProposalState::Confirmed).await?;
    tx.commit().await?;
    // 5. After commit: embeddings, metrics, the view.
    if let Some(embeddings) = &state.embeddings {
        for id in &written {
            embeddings.enqueue(*id);
        }
    }
    metrics::counter!("taldro_ai_proposals_total", "state" => "confirmed").increment(1);
    for step in &plan {
        metrics::counter!("taldro_ai_action_items_total", "op" => step.op.op.as_str())
            .increment(step.items.len() as u64);
    }
    let mut conn = state.pool.acquire().await?;
    let loaded = store::load_proposal(&mut conn, id, m.user.id, m.inventory_id, false)
        .await?
        .ok_or(AppError::NotFound("proposal"))?;
    view::build(&mut conn, m.inventory_id, &loaded).await
}

/// The 409 of a stale confirm, carrying the proposal as it is now (Decided question 7).
async fn stale_now(state: &AppState, m: &Member<Editor>, p: &Loaded) -> AppError {
    match store::refresh(&state.pool, m.inventory_id, p).await {
        Ok(view) => {
            metrics::counter!("taldro_ai_proposals_total", "state" => "stale").increment(1);
            AppError::ProposalStale(Box::new(view))
        }
        Err(e) => e,
    }
}

pub async fn cancel(state: &AppState, m: &Member<Editor>, id: Uuid) -> AppResult<()> {
    state
        .ai_action_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;
    let mut tx = state.pool.begin().await?;
    let p = store::load_proposal(&mut tx, id, m.user.id, m.inventory_id, true)
        .await?
        .ok_or(AppError::NotFound("proposal"))?;
    if p.state != ProposalState::Proposed {
        return Err(AppError::ProposalClosed);
    }
    store::mark(&mut tx, p.id, ProposalState::Cancelled).await?;
    tx.commit().await?;
    metrics::counter!("taldro_ai_proposals_total", "state" => "cancelled").increment(1);
    Ok(())
}
