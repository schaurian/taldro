//! The demo instance (`docs/superpowers/specs/2026-10-13-demo-instance-design.md`): with
//! `TALDRO_DEMO=on`, `POST /demo/session` hands an anonymous visitor a guest account and a copy
//! of a furnished inventory for [`GUEST_MINUTES`]. Off demo -- every real deployment -- the route
//! answers `404` exactly as an unknown path does, and nothing else here runs.

use axum::Json;
use axum::extract::{FromRequest, Request, State};
use axum::http::StatusCode;
use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;
use crate::auth::dto::UserDto;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::model::InventorySummary;
use crate::mail::limit::ClientIp;

pub mod block;
pub mod template;

/// A guest lives this long from creation (spec D4). The token's `expires_at` is the guest's.
pub const GUEST_MINUTES: i32 = 30;
/// The item limit of every inventory in demo mode (spec D9); replaces `plan::FREE_ITEMS` there.
pub const DEMO_ITEMS: u32 = 60;
/// Start records are kept this long for the per-network window; the nightly reset deletes older ones.
pub const START_RETENTION_DAYS: i32 = 2;
/// `pg_advisory_xact_lock(DEMO_LOCK_CLASS, key)`: 1 = starts, 2 = templates. A class of its own,
/// so it never meets `ledger::ADVISORY_CLASS` or `plan::PLAN_LOCK_CLASS`.
pub const DEMO_LOCK_CLASS: i32 = 0x0de0;
pub const GUEST_DISPLAY_NAME: &str = "Demo guest";
pub const GUEST_PASSWORD_HASH: &str = "!demo";

/// Which template inventory a demo starts from.
#[derive(Debug, Clone, Copy, Deserialize, Serialize, PartialEq, Eq, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum DemoLang {
    En,
    De,
}

impl DemoLang {
    pub fn as_str(self) -> &'static str {
        match self {
            DemoLang::En => "en",
            DemoLang::De => "de",
        }
    }
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DemoSessionRequest {
    /// Which template: `en` ("Home") or `de` ("Zuhause"). The web UI itself stays English.
    pub lang: DemoLang,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DemoSessionResponse {
    /// The session. The UI proxy lifts it out and seals it into its cookie, as on login.
    pub token: String,
    pub user: UserDto,
    pub inventory: InventorySummary,
    /// When the guest, its inventory and this session are deleted.
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
}

/// `GET /server`'s `demo`: null off demo.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DemoInfo {
    /// How long a demo lives, in minutes, counted from its start.
    pub guest_minutes: u32,
    /// How many AI actions a demo has (the taste's size); 0 on a demo without AI.
    pub ai_actions: u32,
}

impl DemoInfo {
    /// What `GET /server` says on this instance: `None` off demo.
    pub fn of(config: &crate::config::Config) -> Option<DemoInfo> {
        config.demo.map(|_| DemoInfo {
            guest_minutes: GUEST_MINUTES as u32,
            ai_actions: config.ai.as_ref().map_or(0, |ai| ai.taste_actions),
        })
    }
}

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(start_session))
}

/// Start a demo: a guest account, a copy of the template inventory in `lang`, and a session that
/// ends with the guest. Only on a demo instance; everywhere else this path does not exist.
///
/// The body is read after the demo check, not by an extractor before it: off demo every request
/// to this path -- a malformed one included -- gets the same `404` an unknown path gets, so a
/// production server does not reveal that the route exists.
#[utoipa::path(post, path = "/demo/session", tag = "demo", request_body = DemoSessionRequest,
    responses((status = 201, description = "The guest, its inventory and its session", body = DemoSessionResponse),
              (status = 400, description = "bad_request: the body is not valid JSON, or lang is not en or de", body = ErrorBody),
              (status = 404, description = "not_found: not a demo server", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 429, description = "rate_limited: too many demos from this network; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed yet", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason demo_full the day's demos (Europe/Berlin) are used, and Retry-After runs to the next Berlin midnight; with demo_busy as many demos are running as this server allows (Retry-After: 60); with no reason the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn start_session(
    State(state): State<AppState>,
    _ip: ClientIp,
    request: Request,
) -> AppResult<(StatusCode, Json<DemoSessionResponse>)> {
    if state.config.demo.is_none() {
        return Err(AppError::NotFound("route"));
    }
    let AppJson(_req) = AppJson::<DemoSessionRequest>::from_request(request, &state).await?;
    Err(AppError::NotImplemented)
}
