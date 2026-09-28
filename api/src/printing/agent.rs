//! The four routes a print agent calls (spec *API*, agent routes). Only `pair` is anonymous; the
//! others take the `Agent` extractor and nothing else.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use axum::response::Response;
use serde::Deserialize;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppQuery, AppResult, ErrorBody};
use crate::mail::limit::ClientIp;
use crate::printing::agent_auth::Agent;
use crate::printing::dto::{AgentJob, JobResult, PairRequest, PairResponse, QueuesReport};

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct NextQuery {
    /// Seconds to hold the request open when no job is waiting, 0 to 25; default 25.
    pub wait: Option<u32>,
}

#[derive(Debug, Deserialize)]
pub struct AgentJobPath {
    pub id: Uuid,
}

/// Pair an agent with the inventory a pairing code belongs to. Five wrong codes per address per
/// ten minutes, then 429.
#[utoipa::path(post, path = "/agent/pair", tag = "agent",
    request_body = PairRequest,
    responses((status = 201, description = "The agent's credential, shown once", body = PairResponse),
              (status = 400, description = "bad_request: details.reason pairing_invalid -- the code is wrong, used or expired; or the body is not valid JSON", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 429, description = "rate_limited: too many wrong codes from this address", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn pair_agent(
    State(_state): State<AppState>,
    _ip: ClientIp,
    AppJson(_req): AppJson<PairRequest>,
) -> AppResult<(StatusCode, Json<PairResponse>)> {
    Err(AppError::NotImplemented)
}

/// Every CUPS queue the agent can print to and what is loaded, replacing the last report.
#[utoipa::path(put, path = "/agent/printers", tag = "agent", security(("agent" = [])),
    request_body = QueuesReport,
    responses((status = 204, description = "Recorded"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn report_queues(
    State(_state): State<AppState>,
    _agent: Agent,
    AppJson(_req): AppJson<QueuesReport>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// The next job for this agent's printers, held open up to `wait` seconds and answered the
/// moment one arrives.
#[utoipa::path(get, path = "/agent/jobs/next", tag = "agent", security(("agent" = [])),
    params(NextQuery),
    responses((status = 200, description = "A job", body = AgentJob),
              (status = 204, description = "No job within `wait` seconds"),
              (status = 400, description = "bad_request: `wait` is not a whole number of seconds", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn next_job(
    State(_state): State<AppState>,
    _agent: Agent,
    AppQuery(_q): AppQuery<NextQuery>,
) -> AppResult<Response> {
    Err(AppError::NotImplemented)
}

/// What became of a job this agent took.
#[utoipa::path(post, path = "/agent/jobs/{id}/result", tag = "agent", security(("agent" = [])),
    params(("id" = Uuid, Path)),
    request_body = JobResult,
    responses((status = 204, description = "Recorded"),
              (status = 400, description = "bad_request: the path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 404, description = "not_found: no such job being printed by this agent", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn report_result(
    State(_state): State<AppState>,
    _agent: Agent,
    AppPath(_p): AppPath<AgentJobPath>,
    AppJson(_req): AppJson<JobResult>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
