use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::{self, AiDraft};
use crate::ai::ledger::{self, Kind};
use crate::ai::provider::Photo;
use crate::auth::extract::CurrentUser;
use crate::config::AiAccess;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::ImageWrite;

/// One photograph. The same `image` object item create and update take, so a client that already
/// compresses a JPEG for an item sends exactly that.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DraftRequest {
    pub image: ImageWrite,
}

/// The photograph a draft or a find sends, by the item rules (the byte limit, the `415`, the pixel
/// `413`), off the runtime -- base64 of megabytes is CPU-bound.
///
/// At or under `max_edge` (`TALDRO_AI_IMAGE_MAX_EDGE`), or with it off, the upload goes exactly as
/// it arrived: the header read is all the checking it needs, and nothing takes the memory budget
/// for pixels nobody keeps. Over it -- a phone's 4000-pixel original against a local model whose
/// time grows with every image token -- it is decoded under the budget's permits, oriented, shrunk
/// and sent as a JPEG, the bulk route's [`crate::ai::bulk::shrink`].
pub(crate) async fn photo_for_provider(
    state: &AppState,
    max_edge: Option<u32>,
    image: ImageWrite,
) -> AppResult<Photo> {
    let max_bytes = state.config.max_image_bytes;
    let (bytes, probe) = tokio::task::spawn_blocking(move || {
        let bytes = crate::images::decode::decode_base64(&image.base64, max_bytes)?;
        drop(image);
        let probe = crate::images::decode::probe(&bytes)?;
        Ok::<_, AppError>((bytes, probe))
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;
    let Some(edge) = max_edge.filter(|&edge| probe.width.max(probe.height) > edge) else {
        return Ok(Photo {
            mime: probe.mime,
            bytes,
        });
    };
    let permit = state
        .budget
        .acquire(probe.cost_mib(bytes.len()), "AI photo")
        .await?;
    let prepared = tokio::task::spawn_blocking(move || {
        let _permit = permit;
        crate::ai::bulk::shrink(&bytes, &probe, edge)
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;
    Ok(Photo {
        mime: "image/jpeg",
        bytes: prepared.jpeg,
    })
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
              (status = 403, description = "forbidden: editor or owner required. details.reason: ai_consent_required, the account has not allowed AI (PUT /me/ai-consent); ai_allowance_used, the account has spent its free AI actions; email_unverified, the address is not confirmed and this server grants the taste to confirmed accounts only", body = ErrorBody),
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

    // The item rules, and a photograph over TALDRO_AI_IMAGE_MAX_EDGE shrunk; one at or under it
    // is not decoded at all -- a draft stores nothing, so there is no thumbnail to make.
    let photo = photo_for_provider(&state, ai.image_max_edge, req.image).await?;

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

/// What the caller's AI looks like: the operator's cap, and what is left of it.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct MyAi {
    /// `all`: this server pays its own provider and counts nothing. `taste`: the operator caps AI
    /// at a fixed number of actions per account for its lifetime.
    pub access: AiAccess,
    /// The taste actions left, or `null` when no taste applies: an `all` server. `null` is "no
    /// counter", never "none left".
    pub taste_remaining: Option<i64>,
    /// When this account allowed its photos, questions and receipts to be sent to the AI
    /// provider (`PUT /me/ai-consent`); `null` when it has not, and then every AI route answers
    /// `403 ai_consent_required`. A client asks before the first AI action, not after the 403.
    ///
    /// Always sent; optional in the document only so the generated clients' hand-built fixtures
    /// (and an app talking to an older server) need not name it.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub ai_consent_at: Option<time::OffsetDateTime>,
}

/// The caller's AI access and what is left of it, so a client can show "12 AI actions left"
/// before the person takes the photograph rather than after.
#[utoipa::path(get, path = "/me/ai", tag = "ai", security(("bearer" = [])),
    responses((status = 200, description = "The caller's AI access and what is left of it", body = MyAi),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn my_ai(State(state): State<AppState>, user: CurrentUser) -> AppResult<Json<MyAi>> {
    // Answered from the configuration even when no provider is configured: a client asking this
    // is deciding what to draw, and `GET /server` is where it learns whether AI exists at all.
    let access = state
        .config
        .ai
        .as_ref()
        .map_or(AiAccess::All, |ai| ai.access);
    let ai_consent_at =
        sqlx::query_scalar!("select ai_consent_at from users where id = $1", user.id)
            .fetch_optional(&state.pool)
            .await?
            .ok_or(AppError::Unauthorized)?;
    let taste_remaining = match state.config.ai.as_ref() {
        Some(ai) => ledger::taste_remaining(&state.pool, ai, user.id).await?,
        None => None,
    };
    Ok(Json(MyAi {
        access,
        taste_remaining,
        ai_consent_at,
    }))
}
