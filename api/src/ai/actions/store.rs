//! A proposal's life in the database: expanded at ask, inserted with the assistant turn, loaded by
//! its creator in its inventory, marked when decided, refreshed when stale, and summed up as one
//! line of the thread's history.

use std::collections::{HashMap, HashSet};

use sqlx::types::Json;
use sqlx::{PgConnection, PgPool, PgTransaction};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::ai::actions::dto::{ProposalState, ProposalView};
use crate::ai::actions::{Dest, Dropped, MAX_ITEMS, OpKind, Snapshot, StoredOp, view};
use crate::ai::ask::fenced;
use crate::ai::retrieve;
use crate::error::AppResult;
use crate::items::write;

pub enum Expanded {
    Ops(Vec<StoredOp>),
    OverItems,
}

/// Fills `contents` (the live direct children of each source, read under this inventory) and
/// `subtree` (live descendants of what a trash takes). A child that is the destination or holds
/// it is left out; a move of contents with nothing left is dropped as `empty`. More than
/// [`MAX_ITEMS`] items in all is [`Expanded::OverItems`]: a trash counts itself and its subtree.
pub async fn expand(pool: &PgPool, inv: Uuid, ops: Vec<StoredOp>) -> AppResult<Expanded> {
    let mut out: Vec<StoredOp> = Vec::with_capacity(ops.len());
    let mut total: usize = 0;
    for mut op in ops {
        match op.op {
            OpKind::MoveContents => {
                let sources: Vec<Uuid> = op.items.iter().map(|s| s.id).collect();
                let rows = sqlx::query!(
                    r#"select id as "id!", name as "name!", parent_id, quantity as "quantity!",
                              tags as "tags!", updated_at as "updated_at!"
                         from items_view
                        where inventory_id = $1 and deleted_at is null and parent_id = any($2)
                        order by name, id"#,
                    inv,
                    &sources
                )
                .fetch_all(pool)
                .await?;
                let dests: Vec<Uuid> = match &op.to {
                    Dest::Item(d) => vec![*d],
                    Dest::Choices(list) => list.clone(),
                    Dest::None | Dest::Top => Vec::new(),
                };
                // Every ancestor of every destination: a child on one of those paths holds it.
                let holders: HashSet<Uuid> = retrieve::paths_for(pool, inv, &dests)
                    .await?
                    .into_values()
                    .flatten()
                    .map(|p| p.id)
                    .collect();
                op.contents = rows
                    .into_iter()
                    .filter(|r| !dests.contains(&r.id) && !holders.contains(&r.id))
                    .map(|r| Snapshot {
                        id: r.id,
                        name: r.name,
                        parent_id: r.parent_id,
                        quantity: r.quantity,
                        tags: r.tags,
                        updated_at: r.updated_at,
                    })
                    .collect();
                if op.contents.is_empty() {
                    metrics::counter!("taldro_ai_ops_dropped_total", "reason" => Dropped::Empty.as_str())
                        .increment(1);
                    continue;
                }
                total += if op.pick_one {
                    sources
                        .iter()
                        .map(|s| {
                            op.contents
                                .iter()
                                .filter(|c| c.parent_id == Some(*s))
                                .count()
                        })
                        .max()
                        .unwrap_or(0)
                } else {
                    op.contents.len()
                };
            }
            OpKind::Trash => {
                let mut counts: Vec<u32> = Vec::with_capacity(op.items.len());
                for s in &op.items {
                    counts.push(live_descendants(&mut *pool.acquire().await?, inv, s.id).await?);
                }
                let (sub, items) = if op.pick_one {
                    let m = counts.iter().copied().max().unwrap_or(0);
                    (m, 1 + m as usize)
                } else {
                    let sum: u32 = counts.iter().sum();
                    (sum, op.items.len() + sum as usize)
                };
                op.subtree = sub;
                total += items;
            }
            _ => total += if op.pick_one { 1 } else { op.items.len() },
        }
        out.push(op);
    }
    if total > MAX_ITEMS {
        return Ok(Expanded::OverItems);
    }
    Ok(Expanded::Ops(out))
}

/// The live things inside `id`, at any depth.
pub async fn live_descendants(conn: &mut PgConnection, inv: Uuid, id: Uuid) -> AppResult<u32> {
    let n = sqlx::query_scalar!(
        r#"with recursive down as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join down on c.parent_id = down.id where c.deleted_at is null
           )
           select count(*) - 1 as "n!" from down"#,
        inv,
        id
    )
    .fetch_one(&mut *conn)
    .await?;
    Ok(u32::try_from(n.max(0)).unwrap_or(u32::MAX))
}

pub struct NewProposal {
    pub id: Uuid,
    pub action_id: Uuid,
    pub ops: Vec<StoredOp>,
    pub expires_at: OffsetDateTime,
}

pub struct Loaded {
    pub id: Uuid,
    pub ops: Vec<StoredOp>,
    /// `expired` is computed: a `proposed` row past `expires_at`.
    pub state: ProposalState,
    pub expires_at: OffsetDateTime,
}

pub fn parse_state(s: &str) -> ProposalState {
    match s {
        "confirmed" => ProposalState::Confirmed,
        "cancelled" => ProposalState::Cancelled,
        "expired" => ProposalState::Expired,
        _ => ProposalState::Proposed,
    }
}

fn state_word(s: ProposalState) -> &'static str {
    match s {
        ProposalState::Proposed => "proposed",
        ProposalState::Confirmed => "confirmed",
        ProposalState::Cancelled => "cancelled",
        ProposalState::Expired => "expired",
    }
}

/// Written in `threads::record`'s transaction, beside the assistant message it belongs to.
pub async fn insert(
    tx: &mut PgTransaction<'_>,
    p: &NewProposal,
    inv: Uuid,
    thread_id: Uuid,
    message_id: Uuid,
    user: Uuid,
) -> AppResult<()> {
    sqlx::query!(
        "insert into ai_proposals (id, inventory_id, thread_id, message_id, user_id, action_id, ops, expires_at)
         values ($1, $2, $3, $4, $5, $6, $7, $8)",
        p.id,
        inv,
        thread_id,
        message_id,
        user,
        p.action_id,
        Json(&p.ops) as Json<&Vec<StoredOp>>,
        p.expires_at
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

/// By id AND user AND inventory; `None` is a 404 at the caller. With `for_update` the row is
/// locked until the transaction ends, so a second confirm waits and then finds it decided.
pub async fn load_proposal(
    conn: &mut PgConnection,
    id: Uuid,
    user: Uuid,
    inv: Uuid,
    for_update: bool,
) -> AppResult<Option<Loaded>> {
    let row = if for_update {
        sqlx::query!(
            r#"select id, ops as "ops!: Json<Vec<StoredOp>>", expires_at,
                      case when state = 'proposed' and expires_at <= now() then 'expired' else state end as "state!"
                 from ai_proposals
                where id = $1 and user_id = $2 and inventory_id = $3
                for update"#,
            id,
            user,
            inv
        )
        .fetch_optional(&mut *conn)
        .await?
        .map(|r| (r.id, r.ops, r.expires_at, r.state))
    } else {
        sqlx::query!(
            r#"select id, ops as "ops!: Json<Vec<StoredOp>>", expires_at,
                      case when state = 'proposed' and expires_at <= now() then 'expired' else state end as "state!"
                 from ai_proposals
                where id = $1 and user_id = $2 and inventory_id = $3"#,
            id,
            user,
            inv
        )
        .fetch_optional(&mut *conn)
        .await?
        .map(|r| (r.id, r.ops, r.expires_at, r.state))
    };
    Ok(row.map(|(id, ops, expires_at, state)| Loaded {
        id,
        ops: ops.0,
        state: parse_state(&state),
        expires_at,
    }))
}

/// Decided: `confirmed` or `cancelled`, now.
pub async fn mark(conn: &mut PgConnection, id: Uuid, state: ProposalState) -> AppResult<()> {
    sqlx::query!(
        "update ai_proposals set state = $2, decided_at = now() where id = $1",
        id,
        state_word(state)
    )
    .execute(&mut *conn)
    .await?;
    Ok(())
}

/// Decided question 7: after a stale confirm rolled back, the stored snapshots become what is
/// there now -- names, parents, quantities, tags, stamps -- and a move of contents forgets the
/// things no longer in its source. The expiry is not extended. Answers the fresh view.
pub async fn refresh(pool: &PgPool, inv: Uuid, p: &Loaded) -> AppResult<ProposalView> {
    let mut tx = pool.begin().await?;
    let mut ops = p.ops.clone();
    for op in &mut ops {
        for s in &mut op.items {
            if let Some((now, _)) = write::state_of(&mut tx, inv, s.id).await? {
                renew(s, now);
            }
        }
        let sources: Vec<Uuid> = op.items.iter().map(|s| s.id).collect();
        let mut kept = Vec::with_capacity(op.contents.len());
        for mut c in std::mem::take(&mut op.contents) {
            match write::state_of(&mut tx, inv, c.id).await? {
                Some((now, true)) if now.parent_id.is_some_and(|p| sources.contains(&p)) => {
                    renew(&mut c, now);
                    kept.push(c);
                }
                _ => {}
            }
        }
        op.contents = kept;
    }
    sqlx::query!(
        "update ai_proposals set ops = $2 where id = $1 and state = 'proposed'",
        p.id,
        Json(&ops) as Json<&Vec<StoredOp>>
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    let fresh = Loaded {
        id: p.id,
        ops,
        state: p.state,
        expires_at: p.expires_at,
    };
    let mut conn = pool.acquire().await?;
    view::build(&mut conn, inv, &fresh).await
}

fn renew(s: &mut Snapshot, now: write::ItemState) {
    s.name = now.name;
    s.parent_id = now.parent_id;
    s.quantity = now.quantity;
    s.tags = now.tags;
    s.updated_at = now.updated_at;
}

/// Every proposal of these assistant messages, with whether its change was undone.
pub async fn for_messages(
    pool: &PgPool,
    messages: &[Uuid],
) -> AppResult<HashMap<Uuid, (Loaded, bool)>> {
    if messages.is_empty() {
        return Ok(HashMap::new());
    }
    let rows = sqlx::query!(
        r#"select p.id, p.message_id, p.ops as "ops!: Json<Vec<StoredOp>>", p.expires_at,
                  case when p.state = 'proposed' and p.expires_at <= now() then 'expired' else p.state end as "state!",
                  exists(select 1 from ai_action_changes c where c.proposal_id = p.id and c.undone_at is not null) as "undone!"
             from ai_proposals p where p.message_id = any($1)"#,
        messages
    )
    .fetch_all(pool)
    .await?;
    Ok(rows
        .into_iter()
        .map(|r| {
            (
                r.message_id,
                (
                    Loaded {
                        id: r.id,
                        ops: r.ops.0,
                        state: parse_state(&r.state),
                        expires_at: r.expires_at,
                    },
                    r.undone,
                ),
            )
        })
        .collect())
}

/// The history's outcome line: what was proposed and what became of it, so a follow-up knows. Every
/// name goes through [`fenced`]: it is written inside `<earlier>`.
pub fn history_line(ops: &[StoredOp], state: ProposalState, undone: bool) -> String {
    let lines: Vec<String> = ops.iter().map(op_line).collect();
    let outcome = match state {
        ProposalState::Confirmed if undone => "done, then undone",
        ProposalState::Confirmed => "done",
        ProposalState::Cancelled => "cancelled",
        ProposalState::Expired => "expired",
        ProposalState::Proposed => "not decided yet",
    };
    format!("taldro proposed: {} ({outcome})", lines.join("; "))
}

fn one_of(names: &[String]) -> String {
    format!(
        "one of {}",
        names
            .iter()
            .map(|n| fenced(n).into_owned())
            .collect::<Vec<_>>()
            .join(", ")
    )
}

fn op_line(op: &StoredOp) -> String {
    let names: Vec<String> = op.items.iter().map(|s| s.name.clone()).collect();
    let item = if op.pick_one || names.len() > 1 {
        if op.pick_one {
            one_of(&names)
        } else {
            names
                .iter()
                .map(|n| fenced(n).into_owned())
                .collect::<Vec<_>>()
                .join(", ")
        }
    } else {
        names
            .first()
            .map(|n| fenced(n).into_owned())
            .unwrap_or_default()
    };
    let to = match &op.to {
        Dest::Top => "the top level".to_owned(),
        Dest::Choices(_) => one_of(&op.to_names),
        Dest::Item(_) | Dest::None => op
            .to_names
            .first()
            .map(|n| fenced(n).into_owned())
            .unwrap_or_default(),
    };
    let value = fenced(&op.value).into_owned();
    let amount = op.amount.unwrap_or(0);
    match op.op {
        OpKind::Move => format!("move {item} → {to}"),
        OpKind::MoveContents => format!("move the {} things in {item} → {to}", op.contents.len()),
        OpKind::SetQuantity => format!("set {item} to {amount}"),
        OpKind::ChangeQuantity => format!("change {item} by {amount:+}"),
        OpKind::AddTag => format!("add tag {value} to {item}"),
        OpKind::RemoveTag => format!("remove tag {value} from {item}"),
        OpKind::Rename => format!("rename {item} → {value}"),
        OpKind::Trash => format!("trash {item}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn snap(name: &str) -> Snapshot {
        Snapshot {
            id: Uuid::now_v7(),
            name: name.to_owned(),
            parent_id: None,
            quantity: 1,
            tags: Vec::new(),
            updated_at: OffsetDateTime::UNIX_EPOCH,
        }
    }

    fn op(kind: OpKind, items: &[&str], pick_one: bool, to: Dest, to_names: &[&str]) -> StoredOp {
        StoredOp {
            op: kind,
            items: items.iter().map(|n| snap(n)).collect(),
            pick_one,
            to,
            to_names: to_names.iter().map(|n| (*n).to_owned()).collect(),
            value: String::new(),
            amount: None,
            contents: Vec::new(),
            subtree: 0,
        }
    }

    /// MA15. The history says what happened, never more: each state its own words.
    /// Mutation: `history_line` writes `(done)` for every state -> the cancelled line fails.
    #[test]
    fn history_line_per_state() {
        let ops = vec![op(
            OpKind::Move,
            &["Cordless drill", "Bosch drill"],
            true,
            Dest::Item(Uuid::now_v7()),
            &["Attic"],
        )];
        assert_eq!(
            history_line(&ops, ProposalState::Cancelled, false),
            "taldro proposed: move one of Cordless drill, Bosch drill → Attic (cancelled)"
        );
        assert!(history_line(&ops, ProposalState::Confirmed, false).ends_with(" (done)"));
        assert!(
            history_line(&ops, ProposalState::Confirmed, true).ends_with(" (done, then undone)")
        );
        assert!(history_line(&ops, ProposalState::Expired, false).ends_with(" (expired)"));
        assert!(history_line(&ops, ProposalState::Proposed, false).ends_with(" (not decided yet)"));
    }

    #[test]
    fn history_line_names_every_op_and_fences_names() {
        let mut set = op(OpKind::SetQuantity, &["AA <b>"], false, Dest::None, &[]);
        set.amount = Some(12);
        let mut change = op(OpKind::ChangeQuantity, &["Rolls"], false, Dest::None, &[]);
        change.amount = Some(-4);
        let mut tag = op(OpKind::AddTag, &["Tent"], false, Dest::None, &[]);
        tag.value = "summer".to_owned();
        let top = op(OpKind::Move, &["Box"], false, Dest::Top, &[]);
        let choices = op(
            OpKind::Move,
            &["Bag"],
            false,
            Dest::Choices(vec![Uuid::now_v7(), Uuid::now_v7()]),
            &["Attic", "Garage"],
        );
        assert_eq!(
            history_line(
                &[set, change, tag, top, choices],
                ProposalState::Proposed,
                false
            ),
            "taldro proposed: set AA &lt;b&gt; to 12; change Rolls by -4; add tag summer to Tent; \
             move Box → the top level; move Bag → one of Attic, Garage (not decided yet)"
        );
    }
}
