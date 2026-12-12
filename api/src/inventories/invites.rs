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
use crate::config::Config;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner};
use crate::inventories::model::{InventorySummary, Role, summaries, summary};
use crate::plan::state::Plans;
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

/// The one normalisation of a client-supplied invite code, and so the one place U+0000 is refused
/// in it. Codes arrive from three places — the `register` body, and the path parameter of the two
/// public invite routes — and `trim().to_uppercase()` neither removes a NUL nor stops one reaching
/// `where code = $1`, where the bind fails before the comparison. Written out three times it is
/// three chances for a fourth caller to forget the rule; the same argument `is_gone` already makes.
/// `field` names the caller's own field so the 422 points at it.
pub fn normalize_code(v: &mut Validator, field: &str, raw: &str) -> String {
    let code = raw.trim().to_uppercase();
    v.no_nul(field, &code);
    code
}

/// An invite is gone once it has expired or run out of uses. `redeem` and `preview_invite` both
/// answer 410 `invite_expired` on it, and they have to agree: a preview that offers a join the
/// accept then refuses (or the other way round) is the drift this one predicate prevents.
fn is_gone(expires_at: Option<OffsetDateTime>, max_uses: Option<i32>, uses: i32) -> bool {
    expires_at.is_some_and(|e| e <= OffsetDateTime::now_utc())
        || max_uses.is_some_and(|m| uses >= m)
}

/// Whether `code` names an invite that can still be used, read without a lock: `register` asks
/// before it hashes a password or inserts an account, so a code that is unknown or gone is
/// answered (404 / 410) without the answer depending on the email. [`redeem`] decides again under
/// the row lock; this only keeps the cheap refusals ahead of the revealing one.
pub async fn check_open(exec: impl sqlx::PgExecutor<'_>, code: &str) -> AppResult<()> {
    let invite = sqlx::query!(
        "select expires_at, max_uses, uses from invites where code = $1",
        code
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("invite"))?;
    if is_gone(invite.expires_at, invite.max_uses, invite.uses) {
        return Err(AppError::InviteExpired);
    }
    Ok(())
}

/// Whether an owner removed `user_id` from `inventory_id` at or after `since` -- by the account,
/// or by its mailbox, which a removal also records so that deleting the account and registering
/// again on the same address does not wipe it. `redeem` and `preview_invite` both ask, and answer
/// the same 410 on a yes.
async fn removed_since(
    conn: &mut sqlx::PgConnection,
    config: &Config,
    inventory_id: Uuid,
    user_id: Uuid,
    since: OffsetDateTime,
) -> AppResult<bool> {
    let mailbox = super::mailbox::of_user(&mut *conn, config, user_id).await?;
    Ok(sqlx::query_scalar!(
        r#"select exists(select 1 from member_removals
                         where inventory_id = $1 and user_id = $2 and removed_at >= $3)
               or exists(select 1 from member_removal_mailboxes
                         where inventory_id = $1 and mailbox_hmac = $4 and removed_at >= $3) as "e!""#,
        inventory_id,
        user_id,
        since,
        mailbox
    )
    .fetch_one(&mut *conn)
    .await?)
}

/// Joins `user_id` to the invite's inventory. Idempotent: an existing member keeps their role, the
/// use counter is not incremented, and an expired or exhausted invite still answers rather than
/// 410. Locks the invite row so a use cap cannot be overrun.
///
/// A join as an editor or an owner is growth of whatever plan ends up covering the inventory, so
/// it passes the Teams seat gate (`plan::seats`) inside the caller's transaction: refused, the
/// membership rolls back with it -- and in `auth::handlers::register`, so does the account.
///
/// **The lock order** (`plan::claims` keeps the whole list): account row -> inventory row -> invite
/// row -> class 3. The `memberships` insert takes FOR KEY SHARE on the account and the inventory
/// through its foreign keys, and `seats::before` takes the customer's lock (class 3) before it; a
/// `DELETE /me` holds the account row and then the inventory rows FOR UPDATE, and a members PATCH
/// holds the inventory row and then waits for class 3. Waiting for either row under class 3 closed
/// a cycle (#352), and waiting for the inventory row while holding the invite row closed another
/// with an inventory or account deletion that cascades into `invites`. So both rows come first, at
/// the strength the insert takes, then the invite row, then the seat gate.
pub async fn redeem(
    tx: &mut PgTransaction<'_>,
    plans: &Plans,
    config: &Config,
    code: &str,
    user_id: Uuid,
) -> AppResult<InventorySummary> {
    // Unlocked: only to learn which inventory row to take first. An invite never moves between
    // inventories, and the locked read below re-reads it by code AND inventory.
    let inventory_id =
        sqlx::query_scalar!("select inventory_id from invites where code = $1", code)
            .fetch_optional(&mut **tx)
            .await?
            .ok_or(AppError::NotFound("invite"))?;
    sqlx::query!(
        "select 1 as one from users where id = $1 for key share",
        user_id
    )
    .fetch_optional(&mut **tx)
    .await?;
    sqlx::query!(
        "select 1 as one from inventories where id = $1 for key share",
        inventory_id
    )
    .fetch_optional(&mut **tx)
    .await?;
    let invite = sqlx::query!(
        r#"select id, inventory_id, role as "role: Role", expires_at, max_uses, uses, created_at
           from invites where code = $1 and inventory_id = $2 for update"#,
        code,
        inventory_id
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
    // An owner removed this person after the invite was made: the invite is gone for them, as if
    // used up, so the link that let them in cannot let them back (security audit M3). Only a
    // newer invite -- an owner's fresh decision -- admits them again.
    let removed_since =
        removed_since(tx, config, invite.inventory_id, user_id, invite.created_at).await?;
    if removed_since {
        return Err(AppError::InviteExpired);
    }

    // A member who can write takes a Teams seat; a viewer never does (plans design, *Seats*).
    let now = OffsetDateTime::now_utc();
    let seats = if invite.role >= Role::Editor {
        Some(crate::plan::seats::before(tx, plans, invite.inventory_id, user_id, now).await?)
    } else {
        None
    };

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
    if let Some(seats) = &seats {
        crate::plan::seats::after(tx, plans, invite.inventory_id, seats, now).await?;
    }
    summary(&mut **tx, invite.inventory_id, user_id).await
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct InviteWrite {
    pub role: Role,
    /// 1 to 8760; omitted means the invite never expires.
    #[schema(minimum = 1, maximum = 8760)]
    pub expires_in_hours: Option<i64>,
    /// 1 to 1000; omitted means unlimited.
    #[schema(minimum = 1, maximum = 1000)]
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
    /// `<TALDRO_PUBLIC_UI_URL>/invite/<code>`, the link to hand a person, or null when the server
    /// has no public UI URL. The web builds the same link from its own origin; the app knows only
    /// the API's origin, so it shows this one (and its QR) and falls back to the bare code.
    pub url: Option<String>,
}

/// The columns of an invite row; [`InviteDto`] is this plus the link, which is configuration and
/// not a column.
struct InviteRow {
    id: Uuid,
    code: String,
    role: Role,
    expires_at: Option<OffsetDateTime>,
    max_uses: Option<i32>,
    uses: i32,
    created_at: OffsetDateTime,
}

impl InviteRow {
    fn into_dto(self, config: &Config) -> InviteDto {
        let url = config.invite_link(&self.code);
        InviteDto {
            id: self.id,
            code: self.code,
            role: self.role,
            expires_at: self.expires_at,
            max_uses: self.max_uses,
            uses: self.uses,
            created_at: self.created_at,
            url,
        }
    }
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

/// The inventory's invites.
#[utoipa::path(get, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The inventory's invites", body = Vec<InviteDto>),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn list_invites(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<Json<Vec<InviteDto>>> {
    let rows = sqlx::query_as!(
        InviteRow,
        r#"select id, code, role as "role: Role", expires_at, max_uses, uses, created_at
           from invites where inventory_id = $1 order by created_at"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| r.into_dto(&state.config))
            .collect(),
    ))
}

/// Create an invite.
#[utoipa::path(post, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = InviteWrite,
    responses((status = 201, description = "The created invite, with the code to share", body = InviteDto),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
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
        InviteRow,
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
    Ok((StatusCode::CREATED, Json(row.into_dto(&state.config))))
}

/// Revoke an invite.
#[utoipa::path(delete, path = "/inventories/{inv}/invites/{id}", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Invite revoked"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or invite", body = ErrorBody)))]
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

/// Preview an invite: the inventory name and the role it grants.
#[utoipa::path(get, path = "/invites/{code}", tag = "invites", params(("code" = String, Path)),
    responses((status = 200, description = "What the code invites the caller to", body = InvitePreview),
              (status = 400, description = "bad_request: the code does not percent-decode to UTF-8", body = ErrorBody),
              (status = 404, description = "not_found: no invite with that code", body = ErrorBody),
              (status = 410, description = "invite_expired: expired, used up, or -- with a bearer -- the caller was removed from the inventory after the invite was made (the same answer the accept gives)", body = ErrorBody),
              (status = 422, description = "validation_failed: the code carries a character no code can hold", body = ErrorBody)))]
pub async fn preview_invite(
    State(state): State<AppState>,
    current: Option<CurrentUser>,
    AppPath(p): AppPath<CodePath>,
) -> AppResult<Json<InvitePreview>> {
    let mut v = Validator::new();
    let code = normalize_code(&mut v, "code", &p.code);
    v.finish()?;
    let row = sqlx::query!(
        r#"select i.id as inventory_id, i.name as inventory_name, v.role as "role: Role",
                  v.expires_at, v.max_uses, v.uses, v.created_at
           from invites v join inventories i on i.id = v.inventory_id where v.code = $1"#,
        code
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("invite"))?;
    if is_gone(row.expires_at, row.max_uses, row.uses) {
        return Err(AppError::InviteExpired);
    }
    // A signed-in caller the accept would refuse as removed is refused here already, with the same
    // answer: a preview that offers the join the accept then 410s is the drift `is_gone` exists to
    // prevent. A current member is not asked -- the accept answers them with their membership.
    if let Some(user) = current {
        let mut conn = state.pool.acquire().await?;
        let member = sqlx::query_scalar!(
            r#"select exists(select 1 from memberships where inventory_id = $1 and user_id = $2) as "e!""#,
            row.inventory_id,
            user.id
        )
        .fetch_one(&mut *conn)
        .await?;
        if !member
            && removed_since(
                &mut conn,
                &state.config,
                row.inventory_id,
                user.id,
                row.created_at,
            )
            .await?
        {
            return Err(AppError::InviteExpired);
        }
    }
    Ok(Json(InvitePreview {
        inventory_name: row.inventory_name,
        role: row.role,
    }))
}

/// Join the invite's inventory; idempotent once a member.
#[utoipa::path(post, path = "/invites/{code}/accept", tag = "invites", security(("bearer" = [])), params(("code" = String, Path)),
    responses((status = 200, description = "The inventory the caller just joined", body = InventorySummary),
              (status = 400, description = "bad_request: the code does not percent-decode to UTF-8", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden with details.reason plan_seats_used: joining as an editor or owner would take a seat the covering plan does not have (details.seats, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no invite with that code", body = ErrorBody),
              (status = 410, description = "invite_expired", body = ErrorBody),
              (status = 422, description = "validation_failed: the code carries a character no code can hold", body = ErrorBody)))]
pub async fn accept_invite(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<CodePath>,
) -> AppResult<Json<InventorySummary>> {
    let mut v = Validator::new();
    let code = normalize_code(&mut v, "code", &p.code);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let out = redeem(&mut tx, &state.plans, &state.config, &code, current.id).await?;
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
    fn normalising_a_code_upper_cases_it_and_refuses_a_nul() {
        let mut v = Validator::new();
        assert_eq!(normalize_code(&mut v, "code", "  abc23  "), "ABC23");
        assert!(v.finish().is_ok());

        let mut v = Validator::new();
        // `to_uppercase` leaves U+0000 where it is, so the code would reach `where code = $1`.
        assert_eq!(normalize_code(&mut v, "code", "ab\u{0}c"), "AB\u{0}C");
        let AppError::Validation(errs) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(errs.len(), 1);
        assert_eq!(errs[0].field, "code");
        assert_eq!(errs[0].message, crate::validate::NO_NUL);
    }

    #[test]
    fn codes_use_the_unambiguous_alphabet() {
        let code = generate_code();
        assert_eq!(code.len(), CODE_LEN);
        assert!(code.bytes().all(|b| ALPHABET.contains(&b)));
        assert_ne!(code, generate_code());
    }
}
