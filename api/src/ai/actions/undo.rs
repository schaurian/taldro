//! Undo a confirmed change: by the person who confirmed it, in its inventory, within 24 hours.
//! Every item still as the change left it is put back; one changed since, one whose tag another
//! item took, or one whose old place is gone is left as it is and named. Works with the actions
//! switch off: a change already made must stay undoable.

use sqlx::types::Json;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::ai::actions::dto::{LeftItem, UndoLeft, UndoResult};
use crate::ai::actions::{OpKind, UNDO_WINDOW, view};
use crate::error::{AppError, AppResult};
use crate::inventories::extract::{Editor, Member};
use crate::items::{queries, write};
use crate::plan::guard;

fn left_word(r: UndoLeft) -> &'static str {
    match r {
        UndoLeft::ChangedSince => "changed_since",
        UndoLeft::TagTaken => "tag_taken",
        UndoLeft::PlaceGone => "place_gone",
    }
}

pub async fn undo(state: &AppState, m: &Member<Editor>, change: Uuid) -> AppResult<UndoResult> {
    state
        .ai_action_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;
    let inv = m.inventory_id;
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, inv, state.config.lock_timeout).await?;
    // The confirmer's own change, in this inventory: the only place the confirmer is checked.
    let rows = sqlx::query!(
        r#"select id, item_id, op, before as "before!: Json<write::ItemState>",
                  after as "after!: Json<write::ItemState>", done_at, undone_at
             from ai_action_changes
            where change_id = $1 and user_id = $2 and inventory_id = $3
            order by id
            for update"#,
        change,
        m.user.id,
        inv
    )
    .fetch_all(&mut *tx)
    .await?;
    if rows.is_empty() {
        return Err(AppError::NotFound("change"));
    }
    let now = OffsetDateTime::now_utc();
    if rows
        .iter()
        .any(|r| r.undone_at.is_some() || r.done_at + UNDO_WINDOW <= now)
    {
        return Err(AppError::ProposalClosed);
    }
    let mut limits = None;
    let mut undone: Vec<Uuid> = Vec::new();
    let mut left: Vec<(Uuid, UndoLeft)> = Vec::new();
    for r in &rows {
        let before = &r.before.0;
        let after = &r.after.0;
        let reason: Option<UndoLeft> = match write::state_of(&mut tx, inv, r.item_id).await? {
            Some((current, _)) if current.updated_at == after.updated_at => {
                put_back(
                    &mut tx,
                    state,
                    inv,
                    &r.op,
                    r.item_id,
                    before,
                    after,
                    &mut limits,
                )
                .await?
            }
            _ => Some(UndoLeft::ChangedSince),
        };
        sqlx::query!(
            "update ai_action_changes set undone_at = now(), undo_left = $2 where id = $1",
            r.id,
            reason.map(left_word)
        )
        .execute(&mut *tx)
        .await?;
        match reason {
            None => undone.push(r.item_id),
            Some(why) => left.push((r.item_id, why)),
        }
    }
    // A restore adds items: counted again here, where a refusal rolls back the whole undo.
    if let Some(limits) = &limits {
        guard::check_limits(&mut tx, limits, guard::Class::Write).await?;
    }
    tx.commit().await?;
    if let Some(embeddings) = &state.embeddings {
        for id in &undone {
            embeddings.enqueue(*id);
        }
    }
    metrics::counter!("taldro_ai_changes_undone_total").increment(1);
    let ids: Vec<Uuid> = left.iter().map(|(id, _)| *id).collect();
    let mut conn = state.pool.acquire().await?;
    let named = view::ask_items(&mut conn, inv, &ids).await?;
    Ok(UndoResult {
        undone,
        left: left
            .into_iter()
            .filter_map(|(id, reason)| {
                named.get(&id).map(|a| LeftItem {
                    item: crate::ai::ask::AskItem {
                        id: a.id,
                        name: a.name.clone(),
                        path: a.path.clone(),
                    },
                    reason,
                })
            })
            .collect(),
    })
}

/// Puts one item back as `before` says. `Some` is why it stays as it is.
#[allow(clippy::too_many_arguments)]
async fn put_back(
    tx: &mut sqlx::PgTransaction<'_>,
    state: &AppState,
    inv: Uuid,
    op: &str,
    id: Uuid,
    before: &write::ItemState,
    after: &write::ItemState,
    limits: &mut Option<Vec<crate::plan::cover::Limit>>,
) -> AppResult<Option<UndoLeft>> {
    let op = match op {
        "move" => OpKind::Move,
        "move_contents" => OpKind::MoveContents,
        "set_quantity" => OpKind::SetQuantity,
        "change_quantity" => OpKind::ChangeQuantity,
        "add_tag" => OpKind::AddTag,
        "remove_tag" => OpKind::RemoveTag,
        "rename" => OpKind::Rename,
        _ => OpKind::Trash,
    };
    match op {
        OpKind::Move | OpKind::MoveContents => {
            if write::move_problem(tx, inv, id, before.parent_id)
                .await?
                .is_some()
            {
                return Ok(Some(UndoLeft::PlaceGone));
            }
            write::set_parent(tx, inv, id, before.parent_id).await?;
        }
        OpKind::SetQuantity | OpKind::ChangeQuantity => {
            write::set_quantity(tx, inv, id, before.quantity).await?;
        }
        OpKind::AddTag => {
            for t in after.tags.iter().filter(|t| !before.tags.contains(t)) {
                write::remove_tag(tx, inv, id, t).await?;
            }
        }
        OpKind::RemoveTag => {
            for t in before.tags.iter().filter(|t| !after.tags.contains(t)) {
                match write::add_tag(tx, inv, id, t).await {
                    Ok(_) => {}
                    Err(
                        AppError::TagTaken { .. }
                        | AppError::NumberRetired { .. }
                        | AppError::Validation(_),
                    ) => return Ok(Some(UndoLeft::TagTaken)),
                    Err(e) => return Err(e),
                }
            }
        }
        OpKind::Rename => {
            write::rename(tx, inv, id, &before.name).await?;
        }
        OpKind::Trash => {
            let Some(deletion) = after.deletion_id else {
                return Ok(Some(UndoLeft::ChangedSince));
            };
            if limits.is_none() {
                *limits =
                    Some(guard::lock(tx, &state.plans, inv, OffsetDateTime::now_utc()).await?);
            }
            write::restore_deletion(tx, inv, id, deletion).await?;
        }
    }
    Ok(None)
}
