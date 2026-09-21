//! `GET /me/plan`, `POST /me/plan/redeem`, `DELETE /me/plan`.
//!
//! Published ahead of their behaviour (PR 1). `GET /me/plan` answers for real since PR 3; the
//! two redemption routes answer 501 behind their extractors until PR 4, so a client lane sees the
//! real 401 and the real 400 today and the real answers when PR 4 lands.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppJson, AppQuery, AppResult, ErrorBody};
use crate::mail::limit::ClientIp;
use crate::plan::dto::{PlanDto, RedeemRequest, ReleaseQuery};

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
    let view = crate::plan::view::plan_view(
        &mut conn,
        &state.plans,
        user.id,
        time::OffsetDateTime::now_utc(),
    )
    .await?;
    Ok(Json(view))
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
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn redeem_plan(
    State(_state): State<AppState>,
    _ip: ClientIp,
    _user: CurrentUser,
    AppJson(_req): AppJson<RedeemRequest>,
) -> AppResult<Json<PlanDto>> {
    Err(AppError::NotImplemented)
}

/// Release one of the caller's plan keys. Nothing is reset: redeeming the same key again resumes
/// exactly where it left off, because the allowance belongs to the customer, not to the claim.
#[utoipa::path(delete, path = "/me/plan", tag = "plan", security(("bearer" = [])), params(ReleaseQuery),
    responses((status = 204, description = "Released, or nothing was held"),
              (status = 400, description = "bad_request: the query string cannot be read", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: key_id names no key the caller holds", body = ErrorBody),
              (status = 409, description = "conflict with details.reason plan_instance_key: this server's plan is set by its operator", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn release_plan(
    State(_state): State<AppState>,
    _user: CurrentUser,
    AppQuery(_q): AppQuery<ReleaseQuery>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
