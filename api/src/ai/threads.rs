//! Ask threads: what one person asked about one inventory, kept on this server so a follow-up
//! works on whichever client is to hand.
//!
//! A thread holds the person's own words and the answer as it was returned, and nothing else.
//! The assembled prompt, the candidate list and the item descriptions that went into it are not
//! stored: they are how the answer was produced, not what anybody said.

use axum::Json;
use axum::extract::{Path, State};
use axum::http::StatusCode;
use serde::Serialize;
use sqlx::PgPool;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::ai::actions::dto::ProposalView;
use crate::ai::actions::{Dest, store, view};
use crate::ai::ask::{self, AskItem};
use crate::ai::retrieve;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};

/// One conversation about one inventory, belonging to one person. Another member of the same
/// inventory cannot see it: a thread is what somebody asked, not what the inventory knows.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ThreadSummary {
    pub id: Uuid,
    /// The first question, cut to 60 characters. Taken from the person's own words rather than
    /// asked of a model: a title is not worth a provider call.
    pub title: String,
    pub message_count: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

/// One turn. `role` is `user` or `assistant`; `body` is what was typed or what came back, never
/// the prompt built around it.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ThreadMessage {
    pub id: Uuid,
    /// `user` or `assistant`.
    pub role: String,
    pub body: String,
    /// For an assistant turn, the items that answer rested on; empty for a question.
    ///
    /// The same shape a fresh answer carries, and hydrated the same way: `ai_messages` stores
    /// ids, because a thread holds references and not copies, and the name and path are read
    /// back at the moment the thread is read. So a conversation reopened a month later draws
    /// links to where things are NOW, and an item that has since been deleted, trashed, or put
    /// somewhere this caller cannot read is simply absent -- the hydration runs under the
    /// caller's membership and cannot reach across an inventory.
    pub items: Vec<AskItem>,
    /// For an assistant turn that proposed a change: the proposal as it is now. Only for an
    /// editor, when `ai.actions` is on; null for a question. Nothing changes until it is
    /// confirmed.
    pub proposal: Option<crate::ai::actions::dto::ProposalView>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

/// One thread with its turns, oldest first.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct Thread {
    pub id: Uuid,
    pub title: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    pub messages: Vec<ThreadMessage>,
}

/// The caller's threads in this inventory, most recently touched first.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct Threads {
    pub threads: Vec<ThreadSummary>,
}

/// One turn on its way into the database: what was asked, what was answered, and what the answer
/// rested on. A struct rather than seven arguments, and every field of it is written.
pub struct Turn<'a> {
    pub thread_id: Uuid,
    pub user_id: Uuid,
    pub inventory_id: Uuid,
    /// Whether the thread row itself still has to be written. A thread that never got an answer
    /// leaves nothing behind, so the row is written here and not when the id was minted.
    pub is_new: bool,
    pub question: &'a str,
    pub answer: &'a str,
    pub item_ids: &'a [Uuid],
    /// What the answer proposed (#460), stored with the assistant message in the same
    /// transaction.
    pub proposal: Option<&'a crate::ai::actions::store::NewProposal>,
}

/// A thread opened for one more question.
pub struct Opened {
    pub id: Uuid,
    /// The last turns, oldest first, each answer followed by its proposal's outcome line.
    pub history: Vec<(String, String)>,
    pub is_new: bool,
    /// The turn before this one, for retrieval: a follow-up like "no, the other one" names
    /// nothing, so the items of the last turn are looked up again (#460, ruling 5a).
    pub previous: Option<Previous>,
}

pub struct Previous {
    pub question: String,
    /// The items the last answer cited, and every item and place its proposal named.
    pub ids: Vec<Uuid>,
}

/// The thread this question belongs to, and the turns already in it.
///
/// `Some(id)` is a follow-up: the thread must be this caller's AND in this inventory, or it is a
/// `404` -- not a `403`, because a thread another member owns is not a thing this caller is
/// allowed to know exists. `None` mints an id and returns an empty history; nothing is written
/// until there is an answer to write.
pub async fn open_or_load(
    pool: &PgPool,
    user_id: Uuid,
    inventory_id: Uuid,
    thread_id: Option<Uuid>,
) -> AppResult<Opened> {
    let Some(id) = thread_id else {
        return Ok(Opened {
            id: Uuid::now_v7(),
            history: Vec::new(),
            is_new: true,
            previous: None,
        });
    };
    let found = sqlx::query_scalar!(
        "select id from ai_threads where id = $1 and user_id = $2 and inventory_id = $3",
        id,
        user_id,
        inventory_id
    )
    .fetch_optional(pool)
    .await?;
    if found.is_none() {
        return Err(AppError::NotFound("thread"));
    }
    // The last `2 * TURNS` rows, oldest first: a question and its answer are two rows, and the
    // window the prompt carries is counted in turns.
    let rows = sqlx::query!(
        r#"select id as "id!", role as "role!", body as "body!", item_ids as "item_ids!" from (
               select id, role, body, item_ids, created_at from ai_messages
                where thread_id = $1 order by created_at desc, id desc limit $2
           ) recent order by created_at, id"#,
        id,
        (2 * ask::TURNS) as i64
    )
    .fetch_all(pool)
    .await?;
    let assistant: Vec<Uuid> = rows
        .iter()
        .filter(|r| r.role != "user")
        .map(|r| r.id)
        .collect();
    let proposals = store::for_messages(pool, &assistant).await?;
    let mut history: Vec<(String, String)> = Vec::with_capacity(rows.len() / 2);
    let mut previous: Option<Previous> = None;
    let mut pending: Option<String> = None;
    for r in rows {
        match r.role.as_str() {
            "user" => pending = Some(r.body),
            _ => {
                // An assistant turn with no question before it cannot happen -- they are written
                // in one transaction -- but a half pair must not shift every later turn by one.
                if let Some(q) = pending.take() {
                    let mut answer = r.body;
                    let mut ids = r.item_ids;
                    if let Some((p, undone)) = proposals.get(&r.id) {
                        answer.push('\n');
                        answer.push_str(&store::history_line(&p.ops, p.state, *undone));
                        for op in &p.ops {
                            ids.extend(op.items.iter().map(|s| s.id));
                            match &op.to {
                                Dest::Item(d) => ids.push(*d),
                                Dest::Choices(list) => ids.extend(list.iter().copied()),
                                Dest::None | Dest::Top => {}
                            }
                        }
                    }
                    previous = Some(Previous {
                        question: q.clone(),
                        ids,
                    });
                    history.push((q, answer));
                }
            }
        }
    }
    Ok(Opened {
        id,
        history,
        is_new: false,
        previous,
    })
}

pub async fn record(pool: &PgPool, turn: Turn<'_>) -> AppResult<()> {
    let mut tx = pool.begin().await?;
    if turn.is_new {
        sqlx::query!(
            "insert into ai_threads (id, inventory_id, user_id, title) values ($1, $2, $3, $4)",
            turn.thread_id,
            turn.inventory_id,
            turn.user_id,
            ask::title_of(turn.question)
        )
        .execute(&mut *tx)
        .await?;
    }
    sqlx::query!(
        "insert into ai_messages (id, thread_id, role, body) values ($1, $2, 'user', $3)",
        Uuid::now_v7(),
        turn.thread_id,
        turn.question
    )
    .execute(&mut *tx)
    .await?;
    let message_id = Uuid::now_v7();
    sqlx::query!(
        "insert into ai_messages (id, thread_id, role, body, item_ids)
         values ($1, $2, 'assistant', $3, $4)",
        message_id,
        turn.thread_id,
        turn.answer,
        turn.item_ids
    )
    .execute(&mut *tx)
    .await?;
    if let Some(p) = turn.proposal {
        store::insert(
            &mut tx,
            p,
            turn.inventory_id,
            turn.thread_id,
            message_id,
            turn.user_id,
        )
        .await?;
    }
    sqlx::query!(
        "update ai_threads set updated_at = now() where id = $1",
        turn.thread_id
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(())
}

/// The caller's ask threads in this inventory, most recently touched first.
#[utoipa::path(get, path = "/inventories/{inv}/ai/threads", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The caller's threads in this inventory", body = Threads),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn list_threads(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<Threads>> {
    let rows = sqlx::query!(
        r#"select t.id as "id!", t.title as "title!",
                  (select count(*) from ai_messages where thread_id = t.id) as "message_count!",
                  t.created_at as "created_at!", t.updated_at as "updated_at!"
             from ai_threads t
            where t.user_id = $1 and t.inventory_id = $2
            order by t.updated_at desc, t.id desc"#,
        m.user.id,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(Threads {
        threads: rows
            .into_iter()
            .map(|r| ThreadSummary {
                id: r.id,
                title: r.title,
                message_count: r.message_count,
                created_at: r.created_at,
                updated_at: r.updated_at,
            })
            .collect(),
    }))
}

/// One thread of the caller's, with its turns.
#[utoipa::path(get, path = "/inventories/{inv}/ai/threads/{id}", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The thread and its messages, oldest first", body = Thread),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or the thread is not theirs", body = ErrorBody)))]
pub async fn get_thread(
    State(state): State<AppState>,
    m: Member<Viewer>,
    Path((_inv, id)): Path<(Uuid, Uuid)>,
) -> AppResult<Json<Thread>> {
    let thread = sqlx::query!(
        r#"select id as "id!", title as "title!", created_at as "created_at!",
                  updated_at as "updated_at!"
             from ai_threads where id = $1 and user_id = $2 and inventory_id = $3"#,
        id,
        m.user.id,
        m.inventory_id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("thread"))?;
    let rows = sqlx::query!(
        r#"select id as "id!", role as "role!", body as "body!", item_ids as "item_ids!",
                  created_at as "created_at!"
             from ai_messages where thread_id = $1 order by created_at, id"#,
        id
    )
    .fetch_all(&state.pool)
    .await?;

    // Hydrated at READ time, under this caller's membership, in one query for the whole thread.
    // A thread holds references and not copies: a conversation reopened a month later draws links
    // to where things are NOW, and an item that has since been trashed, purged or moved out of
    // this inventory is simply absent -- it cannot come back as a chip that opens nothing.
    let ids: Vec<Uuid> = rows.iter().flat_map(|r| r.item_ids.clone()).collect();
    let by_id = retrieve::cited_items(&state.pool, m.inventory_id, &ids).await?;
    // A proposal is drawn as it is now: re-validated while open, with its change once confirmed.
    let assistant: Vec<Uuid> = rows
        .iter()
        .filter(|r| r.role != "user")
        .map(|r| r.id)
        .collect();
    let mut proposals: std::collections::HashMap<Uuid, ProposalView> =
        std::collections::HashMap::new();
    let stored = store::for_messages(&state.pool, &assistant).await?;
    if !stored.is_empty() {
        let mut conn = state.pool.acquire().await?;
        for (message, (loaded, _)) in &stored {
            proposals.insert(
                *message,
                view::build(&mut conn, m.inventory_id, loaded).await?,
            );
        }
    }
    let messages = rows
        .into_iter()
        .map(|r| ThreadMessage {
            id: r.id,
            role: r.role,
            items: r
                .item_ids
                .iter()
                .filter_map(|i| by_id.get(i))
                .map(|a| AskItem {
                    id: a.id,
                    name: a.name.clone(),
                    path: a.path.clone(),
                })
                .collect(),
            body: r.body,
            proposal: proposals.remove(&r.id),
            created_at: r.created_at,
        })
        .collect();
    Ok(Json(Thread {
        id: thread.id,
        title: thread.title,
        created_at: thread.created_at,
        updated_at: thread.updated_at,
        messages,
    }))
}

/// Delete one of the caller's threads.
#[utoipa::path(delete, path = "/inventories/{inv}/ai/threads/{id}", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Deleted"),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or the thread is not theirs", body = ErrorBody)))]
pub async fn delete_thread(
    State(state): State<AppState>,
    m: Member<Viewer>,
    Path((_inv, id)): Path<(Uuid, Uuid)>,
) -> AppResult<StatusCode> {
    // The messages go by cascade. Scoped by owner and inventory in the statement itself, so
    // another member's thread is zero rows deleted and a 404, not a silent success.
    let done = sqlx::query!(
        "delete from ai_threads where id = $1 and user_id = $2 and inventory_id = $3",
        id,
        m.user.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    if done.rows_affected() == 0 {
        return Err(AppError::NotFound("thread"));
    }
    Ok(StatusCode::NO_CONTENT)
}

/// Delete every thread the caller has in this inventory.
#[utoipa::path(delete, path = "/inventories/{inv}/ai/threads", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 204, description = "Deleted"),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn delete_threads(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<StatusCode> {
    // This inventory only. A person clearing their conversations about the garage has not asked
    // to lose the ones about the office, and the button that calls this says so.
    sqlx::query!(
        "delete from ai_threads where user_id = $1 and inventory_id = $2",
        m.user.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    Ok(StatusCode::NO_CONTENT)
}
