//! The four routes a print agent calls (spec *API*, agent routes). Only `pair` is anonymous; the
//! others take the `Agent` extractor and nothing else.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use serde::Deserialize;
use std::time::Duration;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppQuery, AppResult, ErrorBody};
use crate::mail::limit::ClientIp;
use crate::printing::agent_auth::Agent;
use crate::printing::dto::{
    AgentJob, AgentOutcome, JobResult, MediaSource, PairRequest, PairResponse, QueuesReport,
};
use crate::printing::{agent_auth, jobs, pairing};
use crate::validate::Validator;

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

/// The long-poll's route, for `deadline_for`.
pub const NEXT_JOB_PATH: &str = "/api/v1/agent/jobs/next";

/// The longest a `next` request is held.
pub const MAX_WAIT: u32 = 25;

/// What the long-poll adds to the request deadline: the hold plus the usual budget (spec
/// *Security and limits*: "the route's deadline in `deadline_for` covers the hold").
pub const LONG_POLL_EXTRA: Duration = Duration::from_secs(30);

/// Pair an agent with the inventory a pairing code belongs to. Five wrong codes per address per
/// ten minutes, then 429.
#[utoipa::path(post, path = "/agent/pair", tag = "agent",
    request_body = PairRequest,
    responses((status = 201, description = "The agent's credential, shown once", body = PairResponse),
              (status = 400, description = "bad_request: details.reason pairing_invalid -- the code is wrong, used or expired; or the body is not valid JSON", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 429, description = "rate_limited: too many wrong codes from this address", body = ErrorBody)))]
pub async fn pair_agent(
    State(state): State<AppState>,
    ip: ClientIp,
    AppJson(req): AppJson<PairRequest>,
) -> AppResult<(StatusCode, Json<PairResponse>)> {
    let mut v = Validator::new();
    let agent_name = v.text("agent_name", &req.agent_name, 1, 100);
    let version = v.text("version", &req.version, 1, 40);
    // The document's `minLength: 1` as well as its `maxLength`: an empty code is a malformed
    // request, answered 422 before the limiter, so it neither spends one of the address's five
    // attempts nor reads as a wrong code (schemathesis' negative-data check met it as a 429 once
    // a run had spent the five).
    if !(1..=32).contains(&req.code.chars().count()) {
        v.fail("code", "must be 1 to 32 characters");
    }
    v.finish()?;
    // Every attempt counts, atomically; a right code gives its hit back below.
    state.pairing_limiter.hit(&ip.network_key())?;
    let mut tx = state.pool.begin().await?;
    let Some(inventory_id) = pairing::claim(&mut tx, &req.code).await? else {
        return Err(AppError::PairingInvalid);
    };
    let (credential, hash) = agent_auth::generate();
    let agent_id = Uuid::now_v7();
    sqlx::query!(
        "insert into print_agents (id, inventory_id, name, credential_hash, version)
         values ($1, $2, $3, $4, $5)",
        agent_id,
        inventory_id,
        agent_name,
        hash,
        version
    )
    .execute(&mut *tx)
    .await?;
    let inventory_name =
        sqlx::query_scalar!("select name from inventories where id = $1", inventory_id)
            .fetch_one(&mut *tx)
            .await?;
    tx.commit().await?;
    state.pairing_limiter.refund(&ip.network_key());
    tracing::info!(%agent_id, %inventory_id, "a print agent was paired");
    Ok((
        StatusCode::CREATED,
        Json(PairResponse {
            agent_id,
            credential,
            inventory_name,
        }),
    ))
}

/// Every CUPS queue the agent can print to and what is loaded, replacing the last report.
///
/// A queue's media outside what a label printer takes (an office printer's A4) is recorded as
/// unknown; the queue is still listed.
#[utoipa::path(put, path = "/agent/printers", tag = "agent", security(("agent" = [])),
    request_body = QueuesReport,
    responses((status = 204, description = "Recorded"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn report_queues(
    State(state): State<AppState>,
    agent: Agent,
    AppJson(mut req): AppJson<QueuesReport>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    if req.queues.len() > 50 {
        v.fail("queues", "must be at most 50");
    }
    for (i, q) in req.queues.iter_mut().enumerate() {
        v.text(&format!("queues[{i}].queue"), &q.queue, 1, 127);
        if let Some(mm) = &q.make_model {
            v.text(&format!("queues[{i}].make_model"), mm, 0, 200);
        }
        match (&q.media, q.media_source) {
            // Paper no label printer takes (an A4 office printer's queue): the queue is still
            // listed, as one whose labels are unknown, and the rest of the report stands.
            (Some(m), Some(MediaSource::Printer | MediaSource::Cups)) => {
                if !m.in_range() {
                    q.media = None;
                    q.media_source = None;
                }
            }
            (None, None) => {}
            _ => v.fail(
                &format!("queues[{i}].media_source"),
                "must be printer or cups, together with media",
            ),
        }
    }
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let queues = serde_json::to_value(&req.queues).map_err(anyhow::Error::from)?;
    sqlx::query!(
        "update print_agents set queues = $2 where id = $1",
        agent.id,
        queues
    )
    .execute(&mut *tx)
    .await?;
    for q in &req.queues {
        let (w, l, kind, source) = match (&q.media, q.media_source) {
            (Some(m), Some(s)) => (
                Some(m.width_mm),
                m.length_mm,
                Some(m.kind.as_str()),
                Some(s.as_str()),
            ),
            _ => (None, None, None, None),
        };
        let margins = super::printers::margins_json(q.media.as_ref())?;
        sqlx::query!(
            "update printers set media_width_mm = $3, media_length_mm = $4, media_kind = $5, media_source = $6,
                                 media_margins = $7
             where agent_id = $1 and queue = $2",
            agent.id,
            q.queue,
            w,
            l,
            kind,
            source,
            margins
        )
        .execute(&mut *tx)
        .await?;
    }
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// The next job for this agent's printers, held open up to `wait` seconds and answered the
/// moment one arrives.
#[utoipa::path(get, path = "/agent/jobs/next", tag = "agent", security(("agent" = [])),
    params(NextQuery),
    responses((status = 200, description = "A job", body = AgentJob),
              (status = 204, description = "No job within `wait` seconds"),
              (status = 400, description = "bad_request: `wait` is not a whole number of seconds", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody)))]
pub async fn next_job(
    State(state): State<AppState>,
    agent: Agent,
    AppQuery(q): AppQuery<NextQuery>,
) -> AppResult<Response> {
    let wait = Duration::from_secs(u64::from(q.wait.unwrap_or(MAX_WAIT).min(MAX_WAIT)));
    let deadline = tokio::time::Instant::now() + wait;
    let notify = state.print_wake.handle(agent.id);
    loop {
        // Interest first, then the look: a job committed between the two still wakes this wait.
        let notified = notify.notified();
        tokio::pin!(notified);
        notified.as_mut().enable();
        if let Some(job) = jobs::take(&state.pool, agent.id).await? {
            metrics::counter!("taldro_print_jobs_total", "state" => "sent").increment(1);
            return Ok(Json(job).into_response());
        }
        let now = tokio::time::Instant::now();
        if now >= deadline {
            return Ok(StatusCode::NO_CONTENT.into_response());
        }
        // No connection is held while waiting: each look is one short query.
        let slice = (deadline - now).min(state.config.print_recheck);
        tokio::select! {
            _ = &mut notified => {}
            _ = tokio::time::sleep(slice) => {}
        }
    }
}

/// What became of a job this agent took.
///
/// Never refused for its content: a `failed` reason that is not 1 to 100 characters of a-z, 0-9, `-` and `_` is recorded as `unknown`, and `media_changed`
/// with labels no label printer takes (or none) fails the job with reason `media_unknown`.
#[utoipa::path(post, path = "/agent/jobs/{id}/result", tag = "agent", security(("agent" = [])),
    params(("id" = Uuid, Path)),
    request_body = JobResult,
    responses((status = 204, description = "Recorded"),
              (status = 400, description = "bad_request: the path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 404, description = "not_found: no such job being printed by this agent", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody)))]
pub async fn report_result(
    State(state): State<AppState>,
    agent: Agent,
    AppPath(p): AppPath<AgentJobPath>,
    AppJson(req): AppJson<JobResult>,
) -> AppResult<StatusCode> {
    // Nothing here is refused: a refusal would leave the job `sent` for good, and the agent would
    // send the same result again. A reason that is not a CUPS keyword is stored as `unknown`
    // (never the prose itself), and a roll no label printer takes fails the job `media_unknown`.
    match req.state {
        AgentOutcome::Printed => jobs::finish(&state.pool, p.id, agent.id, "printed", None).await?,
        AgentOutcome::Failed => {
            let reason = req
                .reason
                .as_deref()
                .filter(|r| jobs::valid_reason(r))
                .unwrap_or("unknown");
            jobs::finish(&state.pool, p.id, agent.id, "failed", Some(reason)).await?
        }
        AgentOutcome::MediaChanged => match req.media {
            Some(m) if m.in_range() => jobs::redraw(&state, p.id, agent.id, m).await?,
            _ => jobs::finish(&state.pool, p.id, agent.id, "failed", Some("media_unknown")).await?,
        },
    }
    Ok(StatusCode::NO_CONTENT)
}
