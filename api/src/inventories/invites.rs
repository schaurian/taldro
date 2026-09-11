use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use rand::Rng;
use serde::{Deserialize, Serialize};
use sqlx::PgTransaction;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppJson, AppPath, AppResult};
use crate::inventories::extract::{Member, Owner};
use crate::inventories::model::{InventorySummary, Role, summaries, summary};
use crate::validate::Validator;

/// No I, O, 0, 1: codes are read aloud and typed.
const ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 10;

pub fn generate_code() -> String {
    let mut rng = rand::thread_rng();
    (0..CODE_LEN)
        .map(|_| ALPHABET[rng.gen_range(0..ALPHABET.len())] as char)
        .collect()
}

/// An invite is gone once it has expired or run out of uses. `redeem` and `preview_invite` both
/// answer 410 `invite_expired` on it, and they have to agree: a preview that offers a join the
/// accept then refuses (or the other way round) is the drift this one predicate prevents.
fn is_gone(expires_at: Option<OffsetDateTime>, max_uses: Option<i32>, uses: i32) -> bool {
    expires_at.is_some_and(|e| e <= OffsetDateTime::now_utc())
        || max_uses.is_some_and(|m| uses >= m)
}

/// Joins `user_id` to the invite's inventory. Idempotent: an existing member keeps their role, the
/// use counter is not incremented, and an expired or exhausted invite still answers rather than
/// 410. Locks the invite row so a use cap cannot be overrun.
pub async fn redeem(
    tx: &mut PgTransaction<'_>,
    code: &str,
    user_id: Uuid,
) -> AppResult<InventorySummary> {
    let invite = sqlx::query!(
        r#"select id, inventory_id, role as "role: Role", expires_at, max_uses, uses
           from invites where code = $1 for update"#,
        code
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("invite"))?;

    // Already a member: the join this invite offered has happened, so a repeat is a no-op that
    // answers with the membership as it stands — expiry and the use cap only gate a real join.
    // A registration cannot take this path: the user row is created in the same transaction.
    if let Some(joined) = summaries(&mut **tx, user_id, Some(invite.inventory_id))
        .await?
        .pop()
    {
        return Ok(joined);
    }

    if is_gone(invite.expires_at, invite.max_uses, invite.uses) {
        return Err(AppError::InviteExpired);
    }

    let inserted = sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)
         on conflict (inventory_id, user_id) do nothing",
        invite.inventory_id,
        user_id,
        invite.role.as_str()
    )
    .execute(&mut **tx)
    .await?;
    if inserted.rows_affected() == 1 {
        sqlx::query!(
            "update invites set uses = uses + 1 where id = $1",
            invite.id
        )
        .execute(&mut **tx)
        .await?;
    }
    summary(&mut **tx, invite.inventory_id, user_id).await
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct InviteWrite {
    pub role: Role,
    /// 1 to 8760; omitted means the invite never expires.
    pub expires_in_hours: Option<i64>,
    /// 1 to 1000; omitted means unlimited.
    pub max_uses: Option<i32>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct InviteDto {
    pub id: Uuid,
    pub code: String,
    pub role: Role,
    #[serde(with = "time::serde::rfc3339::option")]
    pub expires_at: Option<OffsetDateTime>,
    pub max_uses: Option<i32>,
    pub uses: i32,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct InvitePreview {
    pub inventory_name: String,
    pub role: Role,
}

#[derive(Deserialize)]
pub struct InvitePath {
    pub inv: Uuid,
    pub id: Uuid,
}

#[derive(Deserialize)]
pub struct CodePath {
    pub code: String,
}

#[utoipa::path(get, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 200, body = Vec<InviteDto>)))]
pub async fn list_invites(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<Json<Vec<InviteDto>>> {
    let rows = sqlx::query_as!(
        InviteDto,
        r#"select id, code, role as "role: Role", expires_at, max_uses, uses, created_at
           from invites where inventory_id = $1 order by created_at"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows))
}

#[utoipa::path(post, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = InviteWrite,
    responses((status = 201, body = InviteDto), (status = 422, body = crate::error::ErrorBody)))]
pub async fn create_invite(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<InviteWrite>,
) -> AppResult<(StatusCode, Json<InviteDto>)> {
    let mut v = Validator::new();
    if let Some(h) = req.expires_in_hours
        && !(1..=8760).contains(&h)
    {
        v.fail("expires_in_hours", "must be between 1 and 8760");
    }
    if let Some(n) = req.max_uses {
        v.range_i32("max_uses", n, 1, 1000);
    }
    v.finish()?;
    let expires_at = req
        .expires_in_hours
        .map(|h| OffsetDateTime::now_utc() + time::Duration::hours(h));
    let id = Uuid::now_v7();
    let code = generate_code();
    let row = sqlx::query_as!(
        InviteDto,
        r#"insert into invites (id, inventory_id, code, role, created_by, expires_at, max_uses)
           values ($1, $2, $3, $4, $5, $6, $7)
           returning id, code, role as "role: Role", expires_at, max_uses, uses, created_at"#,
        id,
        m.inventory_id,
        code,
        req.role.as_str(),
        m.user.id,
        expires_at,
        req.max_uses
    )
    .fetch_one(&state.pool)
    .await?;
    Ok((StatusCode::CREATED, Json(row)))
}

#[utoipa::path(delete, path = "/inventories/{inv}/invites/{id}", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), responses((status = 204), (status = 404, body = crate::error::ErrorBody)))]
pub async fn revoke_invite(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<InvitePath>,
) -> AppResult<StatusCode> {
    let deleted = sqlx::query!(
        "delete from invites where id = $1 and inventory_id = $2",
        p.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    if deleted.rows_affected() == 0 {
        return Err(AppError::NotFound("invite"));
    }
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(get, path = "/invites/{code}", tag = "invites", params(("code" = String, Path)),
    responses((status = 200, body = InvitePreview), (status = 404, body = crate::error::ErrorBody), (status = 410, body = crate::error::ErrorBody)))]
pub async fn preview_invite(
    State(state): State<AppState>,
    AppPath(p): AppPath<CodePath>,
) -> AppResult<Json<InvitePreview>> {
    let code = p.code.trim().to_uppercase();
    let row = sqlx::query!(
        r#"select i.name as inventory_name, v.role as "role: Role", v.expires_at, v.max_uses, v.uses
           from invites v join inventories i on i.id = v.inventory_id where v.code = $1"#,
        code
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("invite"))?;
    if is_gone(row.expires_at, row.max_uses, row.uses) {
        return Err(AppError::InviteExpired);
    }
    Ok(Json(InvitePreview {
        inventory_name: row.inventory_name,
        role: row.role,
    }))
}

#[utoipa::path(post, path = "/invites/{code}/accept", tag = "invites", security(("bearer" = [])), params(("code" = String, Path)),
    responses((status = 200, body = InventorySummary), (status = 404, body = crate::error::ErrorBody), (status = 410, body = crate::error::ErrorBody)))]
pub async fn accept_invite(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<CodePath>,
) -> AppResult<Json<InventorySummary>> {
    let code = p.code.trim().to_uppercase();
    let mut tx = state.pool.begin().await?;
    let out = redeem(&mut tx, &code, current.id).await?;
    tx.commit().await?;
    Ok(Json(out))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_invite_is_gone_once_it_expires_or_runs_out_of_uses() {
        let hour = time::Duration::hours(1);
        let now = OffsetDateTime::now_utc();
        assert!(!is_gone(None, None, 7));
        assert!(!is_gone(Some(now + hour), None, 7));
        assert!(is_gone(Some(now - hour), None, 0));
        assert!(!is_gone(None, Some(2), 1));
        assert!(is_gone(None, Some(2), 2));
        assert!(is_gone(None, Some(2), 3));
    }

    #[test]
    fn codes_use_the_unambiguous_alphabet() {
        let code = generate_code();
        assert_eq!(code.len(), CODE_LEN);
        assert!(code.bytes().all(|b| ALPHABET.contains(&b)));
        assert_ne!(code, generate_code());
    }
}
