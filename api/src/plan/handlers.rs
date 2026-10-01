//! `GET /me/plan`, `POST /me/plan/redeem`, `DELETE /me/plan`.
//!
//! Published ahead of their behaviour (PR 1); `GET /me/plan` answers since PR 3, the two
//! redemption routes since PR 4. The rules of a claim are `claims`; what is here is the order
//! around them -- instance mode, the per-address limit, the account row and the session.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use sqlx::PgTransaction;
use time::OffsetDateTime;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::auth::guard;
use crate::error::{AppError, AppJson, AppQuery, AppResult, ErrorBody};
use crate::mail::limit::ClientIp;
use crate::plan::dto::{PlanDto, PlanMode, RedeemRequest, ReleaseQuery};
use crate::plan::{claims, view};

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(get_plan, release_plan))
        .routes(routes!(redeem_plan))
}

/// The plan this account is under, and every key it holds.
#[utoipa::path(get, path = "/me/plan", tag = "plan", security(("bearer" = [])),
    responses((status = 200, description = "The plan in force for the caller: the server's own in instance mode, else the strongest key the caller holds, else Free", body = PlanDto),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn get_plan(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<Json<PlanDto>> {
    let mut conn = state.pool.acquire().await?;
    let now = OffsetDateTime::now_utc();
    let view = view::plan_view(&mut conn, &state.plans, user.id, now, ai_counted(&state)).await?;
    Ok(Json(view))
}

/// Whether this server counts AI, and so whether `GET /me/plan` reports a plan's allowance: no
/// provider, or `TALDRO_AI_ACCESS=all`, means there is nothing to count (decided question 32).
fn ai_counted(state: &AppState) -> bool {
    state
        .config
        .ai
        .as_ref()
        .is_some_and(|ai| ai.access == crate::config::AiAccess::Taste)
}

/// The account row, share-locked, then the session re-checked under it: `auth::guard`'s order for
/// a per-account write (#312). A redemption or a release still in flight when a password change
/// ended its session does nothing; one that took the row first makes the change wait, and the
/// change then ends the session as usual. The customer's lock comes after this, in `claims`, and
/// never before it -- see the lock order in `claims`' module doc.
async fn account_then_session(tx: &mut PgTransaction<'_>, user: &CurrentUser) -> AppResult<()> {
    guard::account_held(tx, user.id).await?;
    guard::session_live(tx, user.id, user.token_id).await
}

/// Redeem a plan key on this account.
#[utoipa::path(post, path = "/me/plan/redeem", tag = "plan", security(("bearer" = [])),
    request_body = RedeemRequest,
    responses((status = 200, description = "Redeemed; the caller's plan, as GET /me/plan answers it. A lapsed key is accepted and reported as lapsed", body = PlanDto),
              (status = 400, description = "bad_request: the body is not JSON, or with details.reason plan_key_malformed the string is not a plan key", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. details.reason: plan_key_signature, this server does not trust what signed the key; plan_key_unknown_version, the key needs a newer taldro; plan_key_not_yet_valid, the key's term has not started", body = ErrorBody),
              (status = 409, description = "conflict. details.reason: plan_key_claimed, another account holds this key or its customer's plan; plan_key_superseded, the caller holds a newer key of the same customer; plan_instance_key, this server's plan is set by its operator and nothing is redeemed here", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 429, description = "rate_limited: too many redemptions from this address (TALDRO_PLAN_REDEEM_LIMIT); details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn redeem_plan(
    State(state): State<AppState>,
    ip: ClientIp,
    user: CurrentUser,
    AppJson(req): AppJson<RedeemRequest>,
) -> AppResult<Json<PlanDto>> {
    // First, before the limiter: this answer costs nothing, and in instance mode there is no
    // redemption to limit.
    if state.plans.mode() == PlanMode::Instance {
        return Err(AppError::PlanConflict("plan_instance_key"));
    }
    // Every attempt counts, good or bad: each is a signature check and, if it holds, a write.
    state.plan_redeem_limiter.hit(&ip.network_key())?;
    let now = OffsetDateTime::now_utc();
    let mut tx = state.pool.begin().await?;
    account_then_session(&mut tx, &user).await?;
    let v = claims::redeem(&mut tx, &state.plans, user.id, &req.key, now).await?;
    tx.commit().await?;
    // Never the key: its id and its customer are enough to find it in the issuing ledger.
    tracing::info!(key_id = %v.claims.jti, subject = %v.claims.sub,
        plan = v.claims.plan.as_str(), status = v.status(now).as_str(), "a plan key was redeemed");
    let mut conn = state.pool.acquire().await?;
    Ok(Json(
        view::plan_view(&mut conn, &state.plans, user.id, now, ai_counted(&state)).await?,
    ))
}

/// Release one of the caller's plan keys. Nothing is reset: redeeming the same key again resumes
/// exactly where it left off, because the allowance belongs to the customer, not to the claim.
#[utoipa::path(delete, path = "/me/plan", tag = "plan", security(("bearer" = [])), params(ReleaseQuery),
    responses((status = 204, description = "Released, or nothing was held"),
              (status = 400, description = "bad_request: the query string cannot be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: key_id names no key the caller holds", body = ErrorBody),
              (status = 409, description = "conflict with details.reason plan_instance_key: this server's plan is set by its operator", body = ErrorBody)))]
pub async fn release_plan(
    State(state): State<AppState>,
    user: CurrentUser,
    AppQuery(q): AppQuery<ReleaseQuery>,
) -> AppResult<StatusCode> {
    if state.plans.mode() == PlanMode::Instance {
        return Err(AppError::PlanConflict("plan_instance_key"));
    }
    let mut tx = state.pool.begin().await?;
    account_then_session(&mut tx, &user).await?;
    claims::release(
        &mut tx,
        &state.plans,
        user.id,
        q.key_id.as_deref(),
        OffsetDateTime::now_utc(),
    )
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
