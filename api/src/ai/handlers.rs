use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::{self, AiDraft};
use crate::ai::ledger::{self, Kind};
use crate::ai::provider::Photo;
use crate::auth::extract::CurrentUser;
use crate::config::AiAccess;
use crate::error::{AppError, AppJson, AppQuery, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::ImageWrite;
use crate::plan::charge::{self, Charge};
use crate::plan::dto::{AiSeatDto, AllowanceDto, MyAiQuery, PlanName, PlanStatus};
use time::OffsetDateTime;

/// One photograph. The same `image` object item create and update take, so a client that already
/// compresses a JPEG for an item sends exactly that.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DraftRequest {
    pub image: ImageWrite,
}

/// Draft an item from a photograph.
///
/// The order of this handler is the whole rule set, and every step of it is before the expensive
/// one: no provider means nothing to offer, the limiter is a brake on one person's phone, the
/// image is checked by the item rules so nothing is reserved for a file this API would not store,
/// and only then is an action reserved and the provider dialled.
#[utoipa::path(post, path = "/inventories/{inv}/ai/draft", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = DraftRequest,
    responses((status = 200, description = "The drafted item; nothing is saved until the client writes it", body = AiDraft),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or image.base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required. details.reason: ai_consent_required, the account has not allowed AI (PUT /me/ai-consent); ai_allowance_used, the account has spent its free AI actions; email_unverified, the address is not confirmed and this server grants the taste to confirmed accounts only; plan_items_exceeded, the covering plan is at its item limit so the draft could not be saved; plan_allowance_used (details.resets_at), plan_seats_used (details.seats, details.used), plan_expired (details.expired_at) or plan_no_ai, from the plan that pays for AI in this inventory", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 429, description = "rate_limited: more drafts per minute than TALDRO_AI_DRAFTS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn draft(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<DraftRequest>,
) -> AppResult<Json<AiDraft>> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    state
        .ai_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;

    // The item rules, applied off the runtime: base64 of megabytes is CPU-bound, and the header
    // read is what answers 415 and the pixel 413 without decoding one pixel. Deliberately NOT a
    // full decode -- a draft stores nothing, so there is no thumbnail to make and no reason to
    // take permits from the memory budget for pixels nobody will keep.
    let max_bytes = state.config.max_image_bytes;
    let image = req.image;
    let photo = tokio::task::spawn_blocking(move || {
        let bytes = crate::images::decode::decode_base64(&image.base64, max_bytes)?;
        drop(image);
        let probe = crate::images::decode::probe(&bytes)?;
        Ok::<_, AppError>(Photo {
            mime: probe.mime,
            bytes,
        })
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Draft).await?;
    match provider.complete(draft::request(&photo)).await {
        Ok((raw, usage)) => {
            // Settled as it is read, in the one function the ask handler settles through too:
            // the tokens were spent whatever this API makes of what came back, so prose where
            // the schema asked for a draft is `unparsed` and counted, never `ok` and never free.
            let answered = ledger::settle_answer(
                &state.pool,
                reservation.id,
                &raw,
                usage,
                ai,
                Ok::<draft::RawDraft, std::convert::Infallible>,
            )
            .await?;
            let raw = match answered {
                ledger::Answered::Answer(raw_draft) => raw_draft,
                ledger::Answered::Nothing(never) => match never {},
                ledger::Answered::Unparsed(e) => {
                    tracing::warn!(
                        error = %e,
                        answer = %crate::ai::provider::for_the_log(&raw),
                        provider = provider.name(),
                        "the provider drafted nothing usable"
                    );
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    return Err(AppError::AiUpstream);
                }
            };
            draft::normalise(raw, provider.model(), ai.generic)
                .map(Json)
                .map_err(|reason| {
                    tracing::warn!(
                        reason,
                        provider = provider.name(),
                        "the provider drafted nothing usable"
                    );
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    AppError::AiUpstream
                })
        }
        Err(e) => {
            // The message is a third party's prose about a request the caller never made: it goes
            // to the log, where the request id is already a field of the surrounding span, and
            // nowhere near the response.
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            // The one place the release rule lives: released only when the provider never
            // accepted the request, kept and counted whenever it may have been billed.
            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            Err(AppError::AiUpstream)
        }
    }
}

/// What the caller's AI looks like: who pays, and what is left.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct MyAi {
    /// `all`: this server pays its own provider and counts nothing. `taste`: an account no plan
    /// covers gets a fixed number of AI actions for its lifetime; a plan's allowance is in
    /// `allowance`.
    pub access: AiAccess,
    /// The taste actions left, or `null` when no taste applies: an `all` server, or AI a plan
    /// pays for. `null` is "no counter", never "none left".
    pub taste_remaining: Option<i64>,
    /// The plan that pays for this caller's AI -- with `?inventory=`, in that inventory -- or
    /// `free`.
    #[schema(required = false)]
    pub plan: PlanName,
    /// `lapsed`: the plan that paid for AI here expired, and AI answers `plan_expired`.
    #[schema(required = false)]
    pub plan_status: PlanStatus,
    /// The plan's allowance for the caller's bucket; `null` when no plan pays, the plan sells no
    /// AI, or this server counts nothing.
    #[schema(required = false)]
    pub allowance: Option<AllowanceDto>,
    /// On a plan whose seats are the people who use AI: whether the caller holds one this period.
    #[schema(required = false)]
    pub seat: Option<AiSeatDto>,
    /// When this account allowed its photos, questions and receipts to be sent to the AI
    /// provider (`PUT /me/ai-consent`); `null` when it has not, and then every AI route answers
    /// `403 ai_consent_required`. A client asks before the first AI action, not after the 403.
    ///
    /// Always sent; optional in the document only so the generated clients' hand-built fixtures
    /// (and an app talking to an older server) need not name it.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub ai_consent_at: Option<OffsetDateTime>,
}

/// The caller's AI allowance, so a client can show "12 free drafts left" before the person takes
/// the photograph rather than after.
#[utoipa::path(get, path = "/me/ai", tag = "ai", security(("bearer" = [])), params(MyAiQuery),
    responses((status = 200, description = "The caller's AI access and what is left of it", body = MyAi),
              (status = 400, description = "bad_request: inventory is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn my_ai(
    State(state): State<AppState>,
    user: CurrentUser,
    AppQuery(q): AppQuery<MyAiQuery>,
) -> AppResult<Json<MyAi>> {
    // Answered from the configuration even when no provider is configured: a client asking this
    // is deciding what to draw, and `GET /server` is where it learns whether AI exists at all.
    let access = state
        .config
        .ai
        .as_ref()
        .map_or(AiAccess::All, |ai| ai.access);
    let mut conn = state.pool.acquire().await?;
    if let Some(inventory_id) = q.inventory {
        // An inventory the caller is not a member of does not exist, as on every inventory route:
        // this route must not become the way to learn which inventories exist or who pays there.
        sqlx::query_scalar!(
            r#"select 1 as "member!" from memberships where inventory_id = $1 and user_id = $2"#,
            inventory_id,
            user.id
        )
        .fetch_optional(&mut *conn)
        .await?
        .ok_or(AppError::NotFound("inventory"))?;
    }
    let ai_consent_at =
        sqlx::query_scalar!("select ai_consent_at from users where id = $1", user.id)
            .fetch_optional(&mut *conn)
            .await?
            .ok_or(AppError::Unauthorized)?;
    let now = OffsetDateTime::now_utc();
    // What this server counts: nothing without a provider, and nothing under `all` -- the
    // instance pays its own bill (decided question 32).
    let counted = state
        .config
        .ai
        .as_ref()
        .filter(|ai| ai.access == AiAccess::Taste);
    let mine = match charge::target(&mut conn, &state.plans, user.id, q.inventory, now).await? {
        Charge::Free => MyAi {
            access,
            taste_remaining: match counted {
                Some(ai) => ledger::taste_remaining(&state.pool, ai, user.id).await?,
                None => None,
            },
            plan: PlanName::Free,
            plan_status: PlanStatus::None,
            allowance: None,
            seat: None,
            ai_consent_at,
        },
        // A lapsed plan answers `plan_expired`, not the taste: say so rather than draw a counter
        // the next action would refuse. Under `all` AI still works, so there is nothing to say.
        Charge::Expired { .. } => MyAi {
            access,
            taste_remaining: None,
            plan: PlanName::Free,
            plan_status: if counted.is_some() {
                PlanStatus::Lapsed
            } else {
                PlanStatus::None
            },
            allowance: None,
            seat: None,
            ai_consent_at,
        },
        Charge::Plan(plan) => {
            let (allowance, seat) = if counted.is_some() {
                charge::allowance_view(&mut conn, &state.plans, &plan, user.id, now).await?
            } else {
                (None, None)
            };
            MyAi {
                access,
                taste_remaining: None,
                plan: plan.claims.plan.into(),
                plan_status: plan.status(now).into(),
                allowance,
                seat,
                ai_consent_at,
            }
        }
    };
    Ok(Json(mine))
}
