use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::{Deserialize, Serialize};
use sqlx::PgTransaction;
use std::time::Duration;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::inventories::model::Role;

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct MemberDto {
    pub user_id: Uuid,
    /// The member's address, for an editor or an owner asking; `null` for a viewer, who sees
    /// names and roles only (security audit L7).
    pub email: Option<String>,
    pub display_name: String,
    pub role: Role,
    #[serde(with = "time::serde::rfc3339")]
    pub joined_at: OffsetDateTime,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct RoleWrite {
    pub role: Role,
}

#[derive(Deserialize)]
pub struct MemberPath {
    pub inv: Uuid,
    pub user: Uuid,
}

/// Errors with `LastOwner` if `user_id` is the only owner of `inventory_id`.
///
/// Locks the inventory row first, and answers the whole question in one statement afterwards. A
/// plain read cannot see a departure that has not committed yet, so two owners leaving (or demoting
/// themselves) at the same instant would each see the other, both pass, and leave an inventory that
/// nobody can rename, delete, invite to or ever give an owner again. The lock has to be its own
/// statement: Postgres refuses `for update` on a query with aggregates.
///
/// The row lock's wait is bounded by `lock_timeout`, as every inventory lock is: see
/// `items::queries::lock_inventory`.
pub async fn last_owner_guard(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    user_id: Uuid,
    lock_timeout: Duration,
) -> AppResult<()> {
    crate::db::set_lock_timeout(tx, lock_timeout).await?;
    sqlx::query_scalar!(
        r#"select 1 as "locked!" from inventories where id = $1 for update"#,
        inventory_id
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("inventory"))?;
    let owners = sqlx::query!(
        r#"select coalesce(bool_or(user_id = $2), false) as "is_owner!",
                  count(*) filter (where user_id <> $2) as "others!"
           from memberships where inventory_id = $1 and role = 'owner'"#,
        inventory_id,
        user_id
    )
    .fetch_one(&mut **tx)
    .await?;
    if owners.is_owner && owners.others == 0 {
        return Err(AppError::LastOwner {
            inventory_ids: vec![inventory_id],
        });
    }
    Ok(())
}

async fn fetch_member(
    exec: impl sqlx::PgExecutor<'_>,
    inventory_id: Uuid,
    user_id: Uuid,
) -> AppResult<MemberDto> {
    sqlx::query_as!(
        MemberDto,
        r#"select u.id as user_id, u.email as "email?", u.display_name, m.role as "role: Role", m.created_at as joined_at
           from memberships m join users u on u.id = m.user_id
           where m.inventory_id = $1 and m.user_id = $2"#,
        inventory_id,
        user_id
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("member"))
}

/// The inventory's members with their roles.
#[utoipa::path(get, path = "/inventories/{inv}/members", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The inventory's members; `email` is null when the caller is a viewer", body = Vec<MemberDto>),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn list_members(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<Vec<MemberDto>>> {
    let rows = sqlx::query_as!(
        MemberDto,
        r#"select u.id as user_id,
                  case when $2 then u.email end as email,
                  u.display_name, m.role as "role: Role", m.created_at as joined_at
           from memberships m join users u on u.id = m.user_id
           where m.inventory_id = $1 order by m.created_at, u.email"#,
        m.inventory_id,
        m.role >= Role::Editor
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows))
}

/// Change a member's role.
#[utoipa::path(patch, path = "/inventories/{inv}/members/{user}", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("user" = Uuid, Path)), request_body = RoleWrite,
    responses((status = 200, description = "The updated membership", body = MemberDto),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required; with details.reason plan_seats_used the promotion would take a seat the covering plan does not have (details.seats, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or member", body = ErrorBody),
              (status = 409, description = "last_owner: details lists the inventory that would be left without an owner", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody)))]
pub async fn update_member(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<MemberPath>,
    AppJson(req): AppJson<RoleWrite>,
) -> AppResult<Json<MemberDto>> {
    let mut tx = state.pool.begin().await?;
    let current = fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    if req.role < Role::Owner {
        last_owner_guard(&mut tx, m.inventory_id, p.user, state.config.lock_timeout).await?;
    }
    // A promotion is growth, and may bring the inventory under the member's own plan; a demotion
    // only ever frees a seat (plans design, *Seats*).
    let now = OffsetDateTime::now_utc();
    let seats = if req.role > current.role {
        Some(crate::plan::seats::before(&mut tx, &state.plans, m.inventory_id, p.user, now).await?)
    } else {
        None
    };
    sqlx::query!(
        "update memberships set role = $3 where inventory_id = $1 and user_id = $2",
        m.inventory_id,
        p.user,
        req.role.as_str()
    )
    .execute(&mut *tx)
    .await?;
    if let Some(seats) = &seats {
        crate::plan::seats::after(&mut tx, &state.plans, m.inventory_id, seats, now).await?;
    }
    let out = fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    tx.commit().await?;
    Ok(Json(out))
}

/// Remove a member, or leave the inventory.
#[utoipa::path(delete, path = "/inventories/{inv}/members/{user}", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("user" = Uuid, Path)),
    responses((status = 204, description = "Membership removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: only an owner can remove another member", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or member", body = ErrorBody),
              (status = 409, description = "last_owner: details lists the inventory that would be left without an owner", body = ErrorBody)))]
pub async fn remove_member(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<MemberPath>,
) -> AppResult<StatusCode> {
    let leaving = p.user == m.user.id;
    if !leaving && m.role < Role::Owner {
        return Err(AppError::Forbidden);
    }
    let mut tx = state.pool.begin().await?;
    fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    last_owner_guard(&mut tx, m.inventory_id, p.user, state.config.lock_timeout).await?;
    sqlx::query!(
        "delete from memberships where inventory_id = $1 and user_id = $2",
        m.inventory_id,
        p.user
    )
    .execute(&mut *tx)
    .await?;
    // A removal, not a departure: what `invites::redeem` reads to refuse the invites that predate
    // it. Leaving of one's own accord records nothing -- nobody revoked that access.
    if !leaving {
        sqlx::query!(
            "insert into member_removals (inventory_id, user_id) values ($1, $2)
             on conflict (inventory_id, user_id) do update set removed_at = now()",
            m.inventory_id,
            p.user
        )
        .execute(&mut *tx)
        .await?;
        // And the mailbox, which outlives the account: deleting it and registering again on the
        // same address must not wipe the removal. A keyed hash, never the address.
        let mailbox = super::mailbox::of_user(&mut tx, &state.config, p.user).await?;
        sqlx::query!(
            "insert into member_removal_mailboxes (inventory_id, mailbox_hmac) values ($1, $2)
             on conflict (inventory_id, mailbox_hmac) do update set removed_at = now()",
            m.inventory_id,
            mailbox
        )
        .execute(&mut *tx)
        .await?;
    }
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
