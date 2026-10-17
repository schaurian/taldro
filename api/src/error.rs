use axum::body::{Bytes, HttpBody};
use axum::extract::rejection::{
    BytesRejection, FailedToBufferBody, JsonRejection, MissingJsonContentType, PathRejection,
    QueryRejection,
};
use axum::extract::{FromRequest, FromRequestParts, Request};
use axum::http::{HeaderMap, StatusCode, header};
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use serde::Serialize;
use serde_json::{Value, json};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, utoipa::ToSchema)]
pub struct FieldError {
    pub field: String,
    pub message: String,
}

#[derive(Debug, thiserror::Error)]
pub enum AppError {
    #[error("{0}")]
    BadRequest(String),
    #[error("authentication required")]
    Unauthorized,
    #[error("invalid email or password")]
    InvalidCredentials,
    #[error("insufficient role")]
    Forbidden,
    #[error("{0} not found")]
    NotFound(&'static str),
    /// A lookup of a retired number: the string is held, by nobody. Still a 404 `not_found` on
    /// `tag` like any unknown string, with `reason: "retired"` beside it so a client can say why.
    #[error("tag not found: it is the number of an item that was deleted")]
    RetiredNumber,
    #[error("email already registered")]
    EmailTaken,
    #[error("tag already assigned to another item")]
    TagTaken { tag: String, item_id: Uuid },
    #[error(
        "{tag} belonged to an item that was deleted; numbers of deleted items stay taken in this inventory"
    )]
    NumberRetired { tag: String },
    #[error(
        "this inventory has used every number up to 999-999; switch numbering off or set a custom number"
    )]
    NumbersExhausted,
    #[error("move would create a cycle")]
    Cycle,
    #[error("would leave an inventory without an owner")]
    LastOwner { inventory_ids: Vec<Uuid> },
    #[error("item is not in the trash")]
    NotTrashed,
    #[error("invite expired or exhausted")]
    InviteExpired,
    /// `TALDRO_REGISTRATION=invite`, a non-empty instance, and no invite code. A 403 `forbidden`
    /// with a reason rather than a code of its own: the caller may not do this, which is what
    /// `forbidden` already means, and `details.reason` says why.
    #[error("registration on this server needs an invite code")]
    RegistrationClosed,
    /// An open server and an address at a disposable email domain (`auth::disposable`,
    /// `TALDRO_BLOCK_DISPOSABLE_EMAIL`). A 403 `forbidden` with reason `email_disposable`.
    #[error("this server does not accept addresses from disposable email services")]
    EmailDisposable,
    /// An open server has taken `TALDRO_SIGNUP_DAILY_CAP` self-service accounts this Europe/Berlin
    /// day. `unavailable` with reason `signups_paused_today`; `retry_after_seconds` (and
    /// `Retry-After`) run to the next Berlin midnight. An invite code still works.
    #[error("sign-ups are paused for today; try again tomorrow, or use an invite code")]
    SignupsPaused { retry_after_seconds: u64 },
    /// A bearer past its `expires_at`. The extractor deletes it on the way out.
    #[error("the token has expired")]
    TokenExpired,
    /// A read-only bearer on anything but GET or HEAD.
    #[error("a read-only token may only read")]
    TokenReadOnly,
    /// An API token asked to mint tokens; only a login session may.
    #[error("only a session may create tokens")]
    SessionRequired,
    /// A link that is past its expiry or was already used; the string is the reason,
    /// `token_expired` or `token_used`.
    #[error("the link is no longer valid")]
    LinkGone(&'static str),
    /// `TALDRO_SMTP_HOST` is unset, so nothing that sends a mail can be done here. A 503
    /// `unavailable` with a reason rather than a code of its own: it is exactly the shape of the
    /// existing 503 -- "not now, and not because of you" -- and `GET /server` is where a client is
    /// meant to learn this before it offers the action at all.
    #[error("email is not configured on this server")]
    EmailDisabled,
    /// `TALDRO_AI_PROVIDER` is unset, so nothing that calls a provider can be done here. A 503
    /// `unavailable` with a reason rather than a code of its own, exactly as `EmailDisabled` is:
    /// `GET /server` is where a client learns this before it offers the action at all.
    #[error("AI is not configured on this server")]
    AiDisabled,
    /// The provider answered with something that is not a draft, or did not answer in time. The
    /// message is logged with the request id; nothing of it reaches the caller, because it is a
    /// third party's prose about a request the caller never made.
    #[error("the AI provider did not answer with a draft")]
    AiUpstream,
    /// A `taste` instance, and this account has spent every AI action it will ever have.
    #[error("this account has used its AI actions")]
    AiAllowanceUsed,
    /// A `taste` instance at its daily ceiling: not this account's fault and not permanent, which
    /// is exactly what 503 already means.
    #[error("the server's AI budget for today is used up")]
    AiBusy,
    /// A `taste` instance and an address nobody has confirmed. Verification is what stops one
    /// person collecting allowances by the dozen.
    #[error("confirm your email address to use AI")]
    EmailUnverified,
    /// The account has not allowed its content to be sent to the AI provider (`PUT
    /// /me/ai-consent`), or took that back. Checked before anything is reserved or sent.
    #[error("allow AI features to send your content to the AI provider first")]
    AiConsentRequired,
    #[error("the account already has an API token with this name")]
    TokenNameTaken,
    #[error("payload too large")]
    PayloadTooLarge,
    #[error("unsupported image format")]
    UnsupportedMediaType,
    #[error("validation failed")]
    Validation(Vec<FieldError>),
    /// One export per inventory per minute (export design, "Cooldown"). `retry_after_seconds` is
    /// how long is left, never below 1 -- a `Retry-After: 0` reads as "now" and is what turns a
    /// cooldown into a hot loop.
    #[error("too many requests; try again in {retry_after_seconds}s")]
    RateLimited { retry_after_seconds: u64 },
    #[error("request timed out")]
    Timeout,
    /// The archive holds more items than this server admits in ONE import
    /// (`TALDRO_IMPORT_ITEM_LIMIT`): a bound on one request's work, not a price. A customer's plan
    /// limit is `PlanItemsExceeded`.
    #[error("this archive holds {items} items and at most {limit} are allowed")]
    PlanItemLimit { limit: u32, items: u32 },
    /// A plan key that is not a key at all: the shape, the base64 or the JSON is wrong, or a claim
    /// is missing or out of range.
    #[error("the plan key is malformed")]
    PlanKeyMalformed,
    /// A well-formed plan key this server will not honour: `plan_key_signature` (we do not trust
    /// what signed it), `plan_key_unknown_version` or `plan_key_not_yet_valid`.
    #[error("the plan key was refused")]
    PlanKeyRefused(&'static str),
    /// A good key that cannot be redeemed HERE: `plan_key_claimed` (another account holds it or
    /// its customer), `plan_key_superseded` (the caller holds a newer key of the same customer),
    /// `plan_instance_key` (this server's plan is set by its operator).
    #[error("the plan key cannot be redeemed on this account")]
    PlanConflict(&'static str),
    /// At or over the covering plan's item limit. `adding` is set by an import alone, which is
    /// refused for what it would add rather than for what is already there.
    #[error("the plan's item limit is reached")]
    PlanItemsExceeded {
        limit: u32,
        used: u64,
        adding: Option<u64>,
    },
    /// Every seat of the covering plan is taken: a Teams member who can write, or a Home person
    /// who uses AI this period.
    #[error("every seat of the plan is taken")]
    PlanSeatsUsed { seats: u32, used: u64 },
    /// The plan's AI actions are spent until `resets_at`; `None` when no later period of this
    /// term grants any.
    #[error("the plan's AI actions are used up")]
    PlanAllowanceUsed {
        resets_at: Option<time::OffsetDateTime>,
    },
    /// The plan that would pay lapsed on `expired_at` (its `exp`); what is left is Free.
    #[error("the plan has expired")]
    PlanExpired { expired_at: time::OffsetDateTime },
    /// The plan that would pay was sold without taldro AI.
    #[error("the plan includes no AI")]
    PlanNoAi,
    /// The plan that would pay has AI but not the AI extras (receipts; #377, D10). Reserved:
    /// `plan::extras_allowed` answers yes for every plan today.
    #[error("the plan does not include reading receipts")]
    PlanNoReceipts,
    /// A receipt PDF without a text layer -- a scan -- or one that could not be read within its
    /// bounds (#377). Refused before any AI action is reserved.
    #[error("the PDF has no text to read")]
    ReceiptNoText,

    /// `POST /agent/pair` with a code that is wrong, already used or expired. One answer for all
    /// three, so a guesser learns nothing about which codes exist.
    #[error("the pairing code is not valid")]
    PairingInvalid,
    /// A print with no printer to print on: the inventory has none.
    #[error("this inventory has no printer")]
    NoPrinter,
    /// The loaded labels cannot hold what was asked at a readable size -- a QR code under 12 mm or
    /// a number under 2.5 mm. Refused before anything is stored or printed.
    #[error("the loaded labels are too small for this label")]
    LabelTooSmall,
    /// The printer reported no media and nobody chose one for it, so there is nothing to draw for.
    #[error("the printer's loaded labels are unknown")]
    PrinterMediaUnknown,
    /// 500 labels are already waiting in this inventory.
    #[error("too many labels are waiting to be printed")]
    PrintQueueFull,
    /// A cancel of a job that is being printed or is finished.
    #[error("the job is no longer waiting")]
    PrintJobNotWaiting,

    /// Actions from Ask taldro (#460): a proposal that is confirmed, cancelled or expired, or a
    /// change already undone or past its 24 hours. A code of its own and not a `conflict` with a
    /// reason: the card draws a different line for it than for `proposal_stale`.
    #[error("this suggestion is closed")]
    ProposalClosed,
    /// Something a proposal names changed since the ask, so confirm wrote nothing. Carries the
    /// proposal as it is now, so the card can be drawn again without a second request.
    #[error("something changed since the suggestion was made")]
    ProposalStale(Box<crate::ai::actions::dto::ProposalView>),
    /// A confirm while `TALDRO_AI_ACTIONS` is off. `unavailable` with a reason, as `AiDisabled`
    /// is; reading, cancelling and undoing keep working.
    #[error("actions from ask are switched off on this server")]
    AiActionsOff,

    /// A route this server's document publishes and whose implementation has not landed yet.
    ///
    /// It exists so a client lane can be built and tested against the published contract while
    /// the server is still being written, and so that window answers something a client can tell
    /// apart from a server that is broken. It carries no `details`: there is nothing about it a
    /// caller can act on, and `isRetryable` on the web deliberately says no -- nothing about a
    /// 501 is a moment that passes.
    ///
    /// Answering it is a decision, not an accident: an unpublished path is a 404 and an
    /// unimplemented body is a compile error, so the only way to reach this is for a handler to
    /// return it on purpose while its contract is already in the document.
    #[error("this route is not implemented yet")]
    NotImplemented,

    /// Every export slot is taken (`export::SLOTS`): the server is streaming as many archives as
    /// the pod has memory for. A 503 with a reason, like `AiBusy`: not the caller's fault and not
    /// permanent, and the reason is what lets a client say which of the two it was.
    #[error("the server is busy with other exports; try again in a minute")]
    ExportBusy,
    /// An operation a demo instance does not offer (demo spec D7): `forbidden` with reason
    /// `demo_disabled`, answered by `demo::block` before any extractor runs.
    #[error("not available in the demo")]
    DemoDisabled,
    /// The demo's starts for this Europe/Berlin day are used (demo spec D8). `unavailable` with
    /// reason `demo_full`; `retry_after_seconds` (and `Retry-After`) run to the next Berlin
    /// midnight.
    #[error("all demo slots are taken for today")]
    DemoFull { retry_after_seconds: u64 },
    /// As many demo guests are alive as the instance allows (demo spec D8). `unavailable` with
    /// reason `demo_busy` and `Retry-After: 60`.
    #[error("the demo is busy; try again in a minute")]
    DemoBusy,
    #[error("service unavailable")]
    Unavailable,
    #[error("internal error")]
    Internal(#[from] anyhow::Error),
}

pub type AppResult<T> = Result<T, AppError>;

/// The error document shared by every failure response: the shape `error_finalizer` serialises
/// and the one the OpenAPI document references from every error response.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ErrorBody {
    pub error: ErrorDetail,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ErrorDetail {
    /// The machine-readable failure, the value a client branches on. One of `bad_request`,
    /// `unauthorized`, `invalid_credentials`, `forbidden`, `not_found`, `email_taken`,
    /// `tag_taken`, `number_retired`, `numbers_exhausted`, `cycle`, `last_owner`, `not_trashed`,
    /// `conflict`, `invite_expired`, `gone`, `payload_too_large`, `unsupported_media_type`,
    /// `validation_failed`, `receipt_no_text`, `rate_limited`, `token_name_taken`, `timeout`,
    /// `unavailable`, `not_implemented`, `bad_gateway`, `internal`, `proposal_closed`,
    /// `proposal_stale`. Each operation names the ones it can produce in its response descriptions; `internal`, `timeout` and `unavailable` are possible on any
    /// of them.
    #[schema(example = "not_found")]
    pub code: String,
    pub message: String,
    /// Whatever the code carries, `null` when it carries nothing: an object for `not_found`,
    /// `tag_taken`, `number_retired` and `last_owner`, an array of `FieldError` for
    /// `validation_failed`. It also carries `reason` for a `forbidden` (`registration_closed`, `email_disposable`,
    /// `token_read_only`, `session_required`, `ai_allowance_used`, `email_unverified`,
    /// `ai_consent_required`, `plan_item_limit`, `plan_items_exceeded`, `plan_seats_used`, `plan_allowance_used`,
    /// `plan_expired`, `plan_no_ai`, `plan_no_receipts`, `plan_key_signature`,
    /// `plan_key_unknown_version`, `plan_key_not_yet_valid`, `demo_disabled`), a `bad_request` (`plan_key_malformed`, `pairing_invalid`), a
    /// `conflict` (`plan_key_claimed`, `plan_key_superseded`, `plan_instance_key`, `no_printer`,
    /// `label_too_small`, `media_unknown`, `print_queue_full`, `job_not_waiting`), an `unauthorized`
    /// (`token_expired`), a `gone` (`token_expired`, `token_used`), an `unavailable`
    /// (`email_disabled`, `ai_disabled`, `ai_busy`, `export_busy`, `ai_actions_off`, `demo_full`,
    /// `demo_busy`, `signups_paused_today`), a `bad_gateway` (`ai_provider`) and a
    /// `token_name_taken`; `proposal` (a `ProposalView`, as it is now) for `proposal_stale`; the numbers a plan refusal needs (`limit`, `used`, `adding`,
    /// `seats`, `resets_at`, `expired_at`); and `retry_after_seconds` for `rate_limited`, `demo_full` and `signups_paused_today`.
    /// Free-form on purpose -- a schema that pinned it to an object would make the 422 body
    /// invalid.
    pub details: Value,
    /// Matches the `x-request-id` response header and the log line.
    pub request_id: String,
}

/// Placed into response extensions by `IntoResponse`; `error_finalizer` turns it into the body.
#[derive(Clone, Debug)]
pub struct ErrorPayload {
    pub code: &'static str,
    pub message: String,
    pub details: Value,
    /// [`AppError::retry_after`]: the `Retry-After` the finalizer sets, when the error names one.
    pub retry_after: Option<u64>,
}

/// `Retry-After` of a `demo_busy` 503 (demo spec D8): a guest frees its slot within the minute
/// the sweep runs in.
pub const DEMO_BUSY_RETRY_AFTER_SECS: u64 = 60;

impl AppError {
    pub fn status(&self) -> StatusCode {
        use AppError::*;
        match self {
            BadRequest(_) => StatusCode::BAD_REQUEST,
            Unauthorized | InvalidCredentials | TokenExpired => StatusCode::UNAUTHORIZED,
            Forbidden | RegistrationClosed | EmailDisposable | TokenReadOnly | SessionRequired
            | AiAllowanceUsed | EmailUnverified | DemoDisabled | AiConsentRequired => {
                StatusCode::FORBIDDEN
            }
            NotFound(_) | RetiredNumber => StatusCode::NOT_FOUND,
            EmailTaken
            | TagTaken { .. }
            | NumberRetired { .. }
            | NumbersExhausted
            | Cycle
            | LastOwner { .. }
            | NotTrashed
            | TokenNameTaken => StatusCode::CONFLICT,
            InviteExpired => StatusCode::GONE,
            LinkGone(_) => StatusCode::GONE,
            PayloadTooLarge => StatusCode::PAYLOAD_TOO_LARGE,
            UnsupportedMediaType => StatusCode::UNSUPPORTED_MEDIA_TYPE,
            Validation(_) => StatusCode::UNPROCESSABLE_ENTITY,
            RateLimited { .. } => StatusCode::TOO_MANY_REQUESTS,
            Timeout => StatusCode::REQUEST_TIMEOUT,
            PlanItemLimit { .. } => StatusCode::FORBIDDEN,
            PlanKeyMalformed => StatusCode::BAD_REQUEST,
            PlanKeyRefused(_)
            | PlanItemsExceeded { .. }
            | PlanSeatsUsed { .. }
            | PlanAllowanceUsed { .. }
            | PlanExpired { .. }
            | PlanNoAi
            | PlanNoReceipts => StatusCode::FORBIDDEN,
            ReceiptNoText => StatusCode::UNPROCESSABLE_ENTITY,
            PlanConflict(_) => StatusCode::CONFLICT,
            Unavailable
            | EmailDisabled
            | AiDisabled
            | AiBusy
            | ExportBusy
            | AiActionsOff
            | DemoFull { .. }
            | SignupsPaused { .. }
            | DemoBusy => StatusCode::SERVICE_UNAVAILABLE,
            ProposalClosed | ProposalStale(_) => StatusCode::CONFLICT,
            PairingInvalid => StatusCode::BAD_REQUEST,
            NoPrinter | LabelTooSmall | PrinterMediaUnknown | PrintQueueFull
            | PrintJobNotWaiting => StatusCode::CONFLICT,
            NotImplemented => StatusCode::NOT_IMPLEMENTED,
            AiUpstream => StatusCode::BAD_GATEWAY,
            Internal(_) => StatusCode::INTERNAL_SERVER_ERROR,
        }
    }

    pub fn code(&self) -> &'static str {
        use AppError::*;
        match self {
            BadRequest(_) => "bad_request",
            Unauthorized | TokenExpired => "unauthorized",
            InvalidCredentials => "invalid_credentials",
            Forbidden | RegistrationClosed | EmailDisposable | TokenReadOnly | SessionRequired
            | AiAllowanceUsed | EmailUnverified | DemoDisabled | AiConsentRequired => "forbidden",
            NotFound(_) | RetiredNumber => "not_found",
            EmailTaken => "email_taken",
            TagTaken { .. } => "tag_taken",
            NumberRetired { .. } => "number_retired",
            NumbersExhausted => "numbers_exhausted",
            Cycle => "cycle",
            LastOwner { .. } => "last_owner",
            NotTrashed => "not_trashed",
            InviteExpired => "invite_expired",
            LinkGone(_) => "gone",
            TokenNameTaken => "token_name_taken",
            PayloadTooLarge => "payload_too_large",
            UnsupportedMediaType => "unsupported_media_type",
            Validation(_) => "validation_failed",
            RateLimited { .. } => "rate_limited",
            Timeout => "timeout",
            PlanItemLimit { .. } => "forbidden",
            PlanKeyMalformed => "bad_request",
            PlanKeyRefused(_)
            | PlanItemsExceeded { .. }
            | PlanSeatsUsed { .. }
            | PlanAllowanceUsed { .. }
            | PlanExpired { .. }
            | PlanNoAi
            | PlanNoReceipts => "forbidden",
            ReceiptNoText => "receipt_no_text",
            PlanConflict(_) => "conflict",
            Unavailable
            | EmailDisabled
            | AiDisabled
            | AiBusy
            | ExportBusy
            | AiActionsOff
            | DemoFull { .. }
            | SignupsPaused { .. }
            | DemoBusy => "unavailable",
            ProposalClosed => "proposal_closed",
            ProposalStale(_) => "proposal_stale",
            PairingInvalid => "bad_request",
            NoPrinter | LabelTooSmall | PrinterMediaUnknown | PrintQueueFull
            | PrintJobNotWaiting => "conflict",
            NotImplemented => "not_implemented",
            AiUpstream => "bad_gateway",
            Internal(_) => "internal",
        }
    }

    pub(crate) fn details(&self) -> Value {
        match self {
            AppError::NotFound(resource) => json!({ "resource": resource }),
            AppError::RetiredNumber => json!({ "resource": "tag", "reason": "retired" }),
            AppError::RegistrationClosed => json!({ "reason": "registration_closed" }),
            AppError::EmailDisposable => json!({ "reason": "email_disposable" }),
            AppError::SignupsPaused {
                retry_after_seconds,
            } => {
                json!({ "reason": "signups_paused_today", "retry_after_seconds": retry_after_seconds })
            }
            AppError::TokenExpired => json!({ "reason": "token_expired" }),
            AppError::TokenReadOnly => json!({ "reason": "token_read_only" }),
            AppError::SessionRequired => json!({ "reason": "session_required" }),
            AppError::LinkGone(reason) => json!({ "reason": reason }),
            AppError::TokenNameTaken => json!({ "reason": "token_name_taken" }),
            AppError::TagTaken { tag, item_id } => json!({ "tag": tag, "item_id": item_id }),
            AppError::NumberRetired { tag } => json!({ "tag": tag }),
            AppError::LastOwner { inventory_ids } => json!({ "inventory_ids": inventory_ids }),
            AppError::RateLimited {
                retry_after_seconds,
            } => json!({ "retry_after_seconds": retry_after_seconds }),
            AppError::EmailDisabled => json!({ "reason": "email_disabled" }),
            AppError::AiDisabled => json!({ "reason": "ai_disabled" }),
            AppError::AiUpstream => json!({ "reason": "ai_provider" }),
            AppError::AiAllowanceUsed => json!({ "reason": "ai_allowance_used" }),
            AppError::AiBusy => json!({ "reason": "ai_busy" }),
            AppError::AiActionsOff => json!({ "reason": "ai_actions_off" }),
            AppError::ProposalStale(view) => json!({ "proposal": view }),
            AppError::ExportBusy => json!({ "reason": "export_busy" }),
            AppError::DemoDisabled => json!({ "reason": "demo_disabled" }),
            AppError::DemoFull {
                retry_after_seconds,
            } => json!({ "reason": "demo_full", "retry_after_seconds": retry_after_seconds }),
            AppError::DemoBusy => json!({ "reason": "demo_busy" }),
            AppError::EmailUnverified => json!({ "reason": "email_unverified" }),
            AppError::AiConsentRequired => json!({ "reason": "ai_consent_required" }),
            AppError::PlanItemLimit { limit, items } => {
                json!({ "reason": "plan_item_limit", "limit": limit, "items": items })
            }
            AppError::PlanKeyMalformed => json!({ "reason": "plan_key_malformed" }),
            AppError::PlanKeyRefused(reason) | AppError::PlanConflict(reason) => {
                json!({ "reason": reason })
            }
            AppError::PlanItemsExceeded {
                limit,
                used,
                adding,
            } => match adding {
                Some(adding) => json!({
                    "reason": "plan_items_exceeded", "limit": limit, "used": used, "adding": adding
                }),
                None => json!({ "reason": "plan_items_exceeded", "limit": limit, "used": used }),
            },
            AppError::PlanSeatsUsed { seats, used } => {
                json!({ "reason": "plan_seats_used", "seats": seats, "used": used })
            }
            AppError::PlanAllowanceUsed { resets_at } => {
                json!({ "reason": "plan_allowance_used", "resets_at": resets_at.map(rfc3339) })
            }
            AppError::PlanExpired { expired_at } => {
                json!({ "reason": "plan_expired", "expired_at": rfc3339(*expired_at) })
            }
            AppError::PlanNoAi => json!({ "reason": "plan_no_ai" }),
            AppError::PlanNoReceipts => json!({ "reason": "plan_no_receipts" }),
            AppError::PairingInvalid => json!({ "reason": "pairing_invalid" }),
            AppError::NoPrinter => json!({ "reason": "no_printer" }),
            AppError::LabelTooSmall => json!({ "reason": "label_too_small" }),
            AppError::PrinterMediaUnknown => json!({ "reason": "media_unknown" }),
            AppError::PrintQueueFull => json!({ "reason": "print_queue_full" }),
            AppError::PrintJobNotWaiting => json!({ "reason": "job_not_waiting" }),
            AppError::Validation(errors) => json!(errors),
            _ => Value::Null,
        }
    }

    /// The `Retry-After` this error asks for, when it names one of its own. Every other 503 gets
    /// `capacity::RETRY_AFTER_SECS` from `error_finalizer`.
    pub fn retry_after(&self) -> Option<u64> {
        match self {
            AppError::RateLimited {
                retry_after_seconds,
            }
            | AppError::DemoFull {
                retry_after_seconds,
            }
            | AppError::SignupsPaused {
                retry_after_seconds,
            } => Some(*retry_after_seconds),
            AppError::DemoBusy => Some(DEMO_BUSY_RETRY_AFTER_SECS),
            _ => None,
        }
    }

    pub fn field(field: &str, message: &str) -> AppError {
        AppError::Validation(vec![FieldError {
            field: field.to_owned(),
            message: message.to_owned(),
        }])
    }
}

/// An instant as every timestamp in this API is written: RFC 3339.
fn rfc3339(at: time::OffsetDateTime) -> String {
    at.format(&time::format_description::well_known::Rfc3339)
        .unwrap_or_default()
}

/// A key the plan module refused, as the answer a client gets. `KeyError::reason` is the one
/// mapping from a refusal to its wire word; this only chooses the status from it.
impl From<crate::plan::key::KeyError> for AppError {
    fn from(e: crate::plan::key::KeyError) -> Self {
        match e.reason() {
            "plan_key_malformed" => AppError::PlanKeyMalformed,
            reason => AppError::PlanKeyRefused(reason),
        }
    }
}

/// SQLSTATE `lock_not_available`: a lock wait ran past `lock_timeout`.
const LOCK_NOT_AVAILABLE: &str = "55P03";
/// SQLSTATE `query_canceled`: a statement ran past `statement_timeout`.
const QUERY_CANCELED: &str = "57014";
/// SQLSTATE `deadlock_detected`: two transactions took the same rows in opposite orders and
/// Postgres broke the cycle by cancelling one of them, rather than letting either wait out its
/// `lock_timeout`. That is the same "not now" a lock wait gives, reached sooner, and the caller's
/// own next attempt normally finds no cycle -- `DELETE /me` freezing `users` before it locks the
/// inventories that row leads to is the reverse of the order an `invites` or `memberships` insert
/// takes, and the two can meet. A retryable answer is the whole difference between a client that
/// tries again and an operator woken by a 500 for a race the database already resolved.
const DEADLOCK_DETECTED: &str = "40P01";

/// A database error is a bug unless it is the database saying it is out of capacity for now: no
/// pooled connection came free within the acquire timeout, a lock or a statement ran past its
/// timeout, or a deadlock was broken. Those are 503 `unavailable`, and logged as what they are, so
/// a pile-up is not mistaken for a defect in the logs or by a client that would otherwise never
/// retry.
impl From<sqlx::Error> for AppError {
    fn from(e: sqlx::Error) -> Self {
        let reason = match &e {
            sqlx::Error::PoolTimedOut => "no database connection came free in time",
            // Only while shutting down: the server is going away, which a retry elsewhere survives.
            sqlx::Error::PoolClosed => "the database pool is closed",
            sqlx::Error::Database(db) => match db.code().as_deref() {
                Some(LOCK_NOT_AVAILABLE) => "a database lock wait timed out",
                Some(QUERY_CANCELED) => "a database statement timed out",
                Some(DEADLOCK_DETECTED) => "a database deadlock was broken",
                _ => return AppError::Internal(e.into()),
            },
            _ => return AppError::Internal(e.into()),
        };
        tracing::warn!(error = %e, "{reason}; answering 503");
        AppError::Unavailable
    }
}

/// `BytesRejection` is every way buffering a body can fail, and exactly one of them is a size:
/// `http_body_util::Limited` giving up at the body limit, which is the 413 of spec section 11.
/// The other is `UnknownBodyError` -- the body ended before the `Content-Length` it announced, the
/// connection went away, a proxy gave up -- and none of that says anything about how large the
/// payload was. Mapping the whole rejection to 413 told a client that stopped sending that its
/// payload was too large, so a client branching on `payload_too_large` would shrink a payload that
/// was the right size all along and retry it, forever. axum's own status for the unknown case is
/// 400, and that is what it becomes here.
impl From<JsonRejection> for AppError {
    fn from(r: JsonRejection) -> Self {
        match &r {
            JsonRejection::BytesRejection(BytesRejection::FailedToBufferBody(
                FailedToBufferBody::LengthLimitError(_),
            )) => AppError::PayloadTooLarge,
            _ => AppError::BadRequest(r.body_text()),
        }
    }
}

impl From<PathRejection> for AppError {
    fn from(r: PathRejection) -> Self {
        AppError::BadRequest(r.body_text())
    }
}

impl From<QueryRejection> for AppError {
    fn from(r: QueryRejection) -> Self {
        AppError::BadRequest(r.body_text())
    }
}

impl IntoResponse for AppError {
    fn into_response(self) -> Response {
        if let AppError::Internal(e) = &self {
            tracing::error!(error = format!("{e:#}"), "internal error");
        }
        let message = match &self {
            AppError::Internal(_) => "internal error".to_owned(),
            other => other.to_string(),
        };
        let payload = ErrorPayload {
            code: self.code(),
            message,
            details: self.details(),
            retry_after: self.retry_after(),
        };
        (self.status(), Extension(payload)).into_response()
    }
}

/// Serialises an `ErrorPayload` left in the response extensions into the JSON error body,
/// adding the request id from the `x-request-id` request header. Must run inside
/// `SetRequestIdLayer`. Failures produced below this layer without a payload — a tower layer
/// answering with a bare status — are given the same body, derived from their status.
pub async fn error_finalizer(req: Request, next: Next) -> Response {
    let request_id = req
        .headers()
        .get("x-request-id")
        .and_then(|v| v.to_str().ok())
        .unwrap_or_default()
        .to_owned();
    let mut res = next.run(req).await;
    let payload = match res.extensions_mut().remove::<ErrorPayload>() {
        Some(payload) => payload,
        None if is_bare_failure(&res) => bare_failure_payload(res.status()),
        None => return res,
    };
    let status = res.status();
    // RFC 9110 section 15.5.21: a 429 ought to say when to come back, and the only number that can
    // say it is the one the handler computed. Read before the payload moves into the body below,
    // so the header and the envelope are the same value by construction rather than by agreement.
    //
    // The number comes from the error itself (`AppError::retry_after`), so a 503 that knows when
    // it ends -- `demo_full`, `demo_busy` -- says so instead of the capacity default below.
    let retry_after = payload.retry_after;
    let connection = res.headers().get(header::CONNECTION).cloned();
    // Serialised from the documented types, so the wire body and the OpenAPI schema cannot drift.
    let body = ErrorBody {
        error: ErrorDetail {
            code: payload.code.to_owned(),
            message: payload.message,
            details: payload.details,
            request_id,
        },
    };
    let mut out = (status, Json(body)).into_response();
    // Rebuilding the response above discards every header the inner layers set, and exactly one
    // of them has to survive: `Connection: close`, which `close_on_unread_body` sets on any
    // response to a request whose body went unread. In practice that is a 4xx, which is what this
    // function rebuilds, so losing it here would lose the signal. On a non-error response the
    // early return above preserves it untouched.
    //
    // An allowlist of one, not a denylist, because carrying the rest would be a bug rather than a
    // convenience. A `content-encoding` from a compression layer below this one would describe the
    // body that was just thrown away, not this uncompressed JSON -- which is exactly why the
    // compression layer sits *above* this one, where it compresses the document built here; and
    // `insert` collapses a multi-valued header such as a second `www-authenticate` to whichever
    // value came back first. Any header a future layer needs on an error response has to be added
    // here deliberately.
    if let Some(value) = connection {
        out.headers_mut().insert(header::CONNECTION, value);
    }
    if let Some(seconds) = retry_after {
        out.headers_mut()
            .insert(header::RETRY_AFTER, header::HeaderValue::from(seconds));
    } else if status == StatusCode::SERVICE_UNAVAILABLE {
        // Every other 503 is the server out of capacity for the moment -- the memory budget, the
        // database pool, a lock, or a readiness check -- so every one says when to come back. Set
        // here rather than by each producer so that a bare 503 from a layer carries it too.
        out.headers_mut().insert(
            header::RETRY_AFTER,
            header::HeaderValue::from(crate::capacity::RETRY_AFTER_SECS),
        );
    }
    out
}

/// A failure carrying neither an `ErrorPayload` nor a body of its own: tower layers such as the
/// body limit and the timeout answer that way, and so does axum's method-not-allowed fallback.
/// A failure that brought a body is left untouched.
fn is_bare_failure(res: &Response) -> bool {
    let status = res.status();
    (status.is_client_error() || status.is_server_error())
        && res.body().size_hint().exact() == Some(0)
}

/// The payload for a bare failure. The status is kept and mapped to the closest code of spec
/// section 11, so no response carries a code from outside that table.
fn bare_failure_payload(status: StatusCode) -> ErrorPayload {
    use AppError::*;
    let err = match status {
        StatusCode::UNAUTHORIZED => Unauthorized,
        StatusCode::FORBIDDEN => Forbidden,
        StatusCode::NOT_FOUND => NotFound("route"),
        StatusCode::REQUEST_TIMEOUT => Timeout,
        StatusCode::PAYLOAD_TOO_LARGE => PayloadTooLarge,
        StatusCode::UNSUPPORTED_MEDIA_TYPE => UnsupportedMediaType,
        StatusCode::SERVICE_UNAVAILABLE => Unavailable,
        s if s.is_server_error() => Internal(anyhow::anyhow!("bare {s} response")),
        s => BadRequest(s.canonical_reason().unwrap_or("bad request").to_lowercase()),
    };
    ErrorPayload {
        code: err.code(),
        message: err.to_string(),
        details: err.details(),
        retry_after: err.retry_after(),
    }
}

/// The message for a body whose top level is not a JSON object. Stated here because the extractor
/// sends it and the tests assert it -- it is the one thing that tells this 400 apart from the
/// syntax error beside it.
pub const MUST_BE_AN_OBJECT: &str = "must be a JSON object";

/// `axum::Json` whose rejection is an `AppError`, so malformed bodies use the shared error shape,
/// and whose body must be a JSON **object**.
///
/// That second half is not what `axum::Json` does. serde's derived `Deserialize` for a struct
/// accepts a JSON array as well as an object -- it implements `visit_seq` beside `visit_map` and
/// fills the fields positionally -- so every request DTO here was also reachable as an array:
///
///   * `[]` against a DTO whose fields all default (`UpdateItem`, every field a `Patch<T>` with
///     `#[serde(default)]`) deserialised to a struct of `Patch::Absent` and `PATCH` answered 200
///     to a body the schema calls illegal. The CI fuzz job found this one: "API accepted
///     schema-violating request -- violates `type` (was object, became array)".
///   * `["Foo"]` fed the *first* field positionally, so an array could rename an inventory
///     (`InventoryWrite::name`) or set a display name, and `["a", "b", "c"]` was a `LoginRequest`.
///
/// Refused here rather than per DTO because it is a property of every JSON body this API takes,
/// and because no serde attribute expresses it: `deny_unknown_fields` is about members of a map
/// and says nothing about a sequence. One guard at the extractor covers all eleven bodies and
/// covers the twelfth nobody has written yet.
///
/// The answer is 400 `bad_request`, the same code and shape as the syntax error beside it, because
/// that is what this repository already calls a body serde cannot build the DTO from -- a missing
/// `name` on `POST /items` is a 400 and not a validation failure (`tests/items.rs`), and an array
/// where an object belongs is further from the schema than that, not closer. 422
/// `validation_failed` is for a body that parsed and then broke a rule of spec section 10, and it
/// would also have put a 422 on the two operations whose own rules can never produce one.
pub struct AppJson<T>(pub T);

impl<T, S> FromRequest<S> for AppJson<T>
where
    T: serde::de::DeserializeOwned,
    S: Send + Sync,
{
    type Rejection = AppError;

    async fn from_request(req: Request, state: &S) -> Result<Self, Self::Rejection> {
        // The content type before the body, in `axum::Json`'s own order and for its reason: a
        // request refused on its header alone is refused without reading a byte, which is what
        // leaves the body unread for `close_on_unread_body` to announce. Buffering here to look at
        // the shape first would quietly drain every body this API had already decided not to parse.
        if !json_content_type(req.headers()) {
            // `default()`, not a literal: the rejection is `#[non_exhaustive]`, so only its own
            // crate may name it as a value. The point is to answer a wrong content type with
            // axum's own message rather than a second wording of it.
            return Err(JsonRejection::from(MissingJsonContentType::default()).into());
        }
        // The body limit lives in the request extensions and this is what applies it, so the 413
        // of spec section 11 still comes from here and not from a second read below.
        let bytes = Bytes::from_request(req, state)
            .await
            .map_err(JsonRejection::from)?;
        if is_json_but_not_an_object(&bytes) {
            return Err(AppError::BadRequest(MUST_BE_AN_OBJECT.to_owned()));
        }
        // `from_bytes` is the same parse `Json`'s own `FromRequest` performs on the same bytes,
        // `serde_path_to_error` included, so a body that is an object is answered exactly as
        // before this guard existed -- the path in a data error's message included.
        let Json(value) = Json::<T>::from_bytes(&bytes)?;
        Ok(AppJson(value))
    }
}

/// True when `bytes` is valid JSON whose top level is not an object.
///
/// Only *valid* JSON. A body serde_json cannot parse at all stays the 400 `bad_request` syntax
/// error it has always been, which names the line and column the parse failed at and is the more
/// useful answer; this guard is for the body that would otherwise have been *accepted*.
///
/// The byte peek comes first so the ordinary request pays nothing: a body starting with `{` is
/// never parsed twice, and `IgnoredAny` -- which walks the JSON without building a `Value` -- is
/// reached only by a body already known not to be an object.
fn is_json_but_not_an_object(bytes: &[u8]) -> bool {
    match bytes.iter().copied().find(|b| !b.is_ascii_whitespace()) {
        // Empty (axum's "EOF while parsing a value" says it better) or an object (nothing to say).
        None | Some(b'{') => false,
        // An array, a string, a number, a boolean or `null` -- if it parses to the end. Trailing
        // characters after a valid value are a syntax error, and `from_slice` reports them.
        Some(_) => serde_json::from_slice::<serde::de::IgnoredAny>(bytes).is_ok(),
    }
}

/// `axum::json::json_content_type`, which is private. Copied rather than approximated so that the
/// header this extractor accepts is exactly the header `axum::Json` accepts: `application/json`,
/// any `application/*+json`, with or without parameters, and nothing else.
fn json_content_type(headers: &HeaderMap) -> bool {
    let Some(content_type) = headers.get(header::CONTENT_TYPE) else {
        return false;
    };
    let Ok(content_type) = content_type.to_str() else {
        return false;
    };
    let Ok(mime) = content_type.parse::<mime::Mime>() else {
        return false;
    };
    mime.type_() == "application"
        && (mime.subtype() == "json" || mime.suffix().is_some_and(|name| name == "json"))
}

#[derive(FromRequestParts)]
#[from_request(via(axum::extract::Path), rejection(AppError))]
pub struct AppPath<T>(pub T);

#[derive(FromRequestParts)]
#[from_request(via(axum::extract::Query), rejection(AppError))]
pub struct AppQuery<T>(pub T);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn statuses_and_codes_follow_the_spec() {
        let cases: Vec<(AppError, StatusCode, &str)> = vec![
            (
                AppError::BadRequest("x".into()),
                StatusCode::BAD_REQUEST,
                "bad_request",
            ),
            (
                AppError::Unauthorized,
                StatusCode::UNAUTHORIZED,
                "unauthorized",
            ),
            (
                AppError::InvalidCredentials,
                StatusCode::UNAUTHORIZED,
                "invalid_credentials",
            ),
            (AppError::Forbidden, StatusCode::FORBIDDEN, "forbidden"),
            (
                AppError::NotFound("item"),
                StatusCode::NOT_FOUND,
                "not_found",
            ),
            (AppError::EmailTaken, StatusCode::CONFLICT, "email_taken"),
            (
                AppError::TagTaken {
                    tag: "t".into(),
                    item_id: Uuid::nil(),
                },
                StatusCode::CONFLICT,
                "tag_taken",
            ),
            (
                AppError::NumberRetired { tag: "t".into() },
                StatusCode::CONFLICT,
                "number_retired",
            ),
            (
                AppError::NumbersExhausted,
                StatusCode::CONFLICT,
                "numbers_exhausted",
            ),
            (AppError::RetiredNumber, StatusCode::NOT_FOUND, "not_found"),
            (AppError::Cycle, StatusCode::CONFLICT, "cycle"),
            (
                AppError::LastOwner {
                    inventory_ids: vec![],
                },
                StatusCode::CONFLICT,
                "last_owner",
            ),
            (AppError::NotTrashed, StatusCode::CONFLICT, "not_trashed"),
            (AppError::InviteExpired, StatusCode::GONE, "invite_expired"),
            (
                AppError::PayloadTooLarge,
                StatusCode::PAYLOAD_TOO_LARGE,
                "payload_too_large",
            ),
            (
                AppError::UnsupportedMediaType,
                StatusCode::UNSUPPORTED_MEDIA_TYPE,
                "unsupported_media_type",
            ),
            (
                AppError::Validation(vec![]),
                StatusCode::UNPROCESSABLE_ENTITY,
                "validation_failed",
            ),
            (
                AppError::RateLimited {
                    retry_after_seconds: 42,
                },
                StatusCode::TOO_MANY_REQUESTS,
                "rate_limited",
            ),
            (
                AppError::RegistrationClosed,
                StatusCode::FORBIDDEN,
                "forbidden",
            ),
            (
                AppError::TokenExpired,
                StatusCode::UNAUTHORIZED,
                "unauthorized",
            ),
            (AppError::TokenReadOnly, StatusCode::FORBIDDEN, "forbidden"),
            (
                AppError::SessionRequired,
                StatusCode::FORBIDDEN,
                "forbidden",
            ),
            (AppError::LinkGone("token_used"), StatusCode::GONE, "gone"),
            (
                AppError::EmailDisabled,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
            ),
            (
                AppError::TokenNameTaken,
                StatusCode::CONFLICT,
                "token_name_taken",
            ),
            (AppError::Timeout, StatusCode::REQUEST_TIMEOUT, "timeout"),
            (
                AppError::Unavailable,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
            ),
            (
                AppError::NotImplemented,
                StatusCode::NOT_IMPLEMENTED,
                "not_implemented",
            ),
            (AppError::DemoDisabled, StatusCode::FORBIDDEN, "forbidden"),
            (
                AppError::DemoFull {
                    retry_after_seconds: 7,
                },
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
            ),
            (
                AppError::DemoBusy,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
            ),
            (
                AppError::ReceiptNoText,
                StatusCode::UNPROCESSABLE_ENTITY,
                "receipt_no_text",
            ),
            (
                AppError::ProposalClosed,
                StatusCode::CONFLICT,
                "proposal_closed",
            ),
            (
                AppError::Internal(anyhow::anyhow!("boom")),
                StatusCode::INTERNAL_SERVER_ERROR,
                "internal",
            ),
        ];
        for (err, status, code) in cases {
            assert_eq!(err.status(), status, "{code}");
            assert_eq!(err.code(), code);
        }
    }

    /// The reason is what tells `token_read_only` apart from a role that is too low, or
    /// `email_disabled` from a database at capacity: a client branches on it, so each one is
    /// pinned here.
    ///
    /// Mutation: answer `json!({ "reason": "token_expired" })` for `TokenReadOnly` -> the third
    /// row reads `Some("token_expired")`.
    #[test]
    fn reasons_and_retry_hints_ride_in_details() {
        let reason = |e: AppError| e.details()["reason"].as_str().map(str::to_owned);
        assert_eq!(
            reason(AppError::RegistrationClosed).as_deref(),
            Some("registration_closed")
        );
        assert_eq!(
            reason(AppError::TokenExpired).as_deref(),
            Some("token_expired")
        );
        assert_eq!(
            reason(AppError::TokenReadOnly).as_deref(),
            Some("token_read_only")
        );
        assert_eq!(
            reason(AppError::SessionRequired).as_deref(),
            Some("session_required")
        );
        assert_eq!(
            reason(AppError::LinkGone("token_expired")).as_deref(),
            Some("token_expired")
        );
        assert_eq!(
            reason(AppError::LinkGone("token_used")).as_deref(),
            Some("token_used")
        );
        assert_eq!(
            reason(AppError::EmailDisabled).as_deref(),
            Some("email_disabled")
        );
        assert_eq!(
            reason(AppError::TokenNameTaken).as_deref(),
            Some("token_name_taken")
        );
        assert_eq!(
            AppError::RateLimited {
                retry_after_seconds: 42
            }
            .details(),
            json!({ "retry_after_seconds": 42 })
        );
        assert_eq!(
            reason(AppError::DemoDisabled).as_deref(),
            Some("demo_disabled")
        );
        assert_eq!(
            AppError::DemoFull {
                retry_after_seconds: 3600
            }
            .details(),
            json!({ "reason": "demo_full", "retry_after_seconds": 3600 })
        );
        assert_eq!(reason(AppError::DemoBusy).as_deref(), Some("demo_busy"));
        assert_eq!(
            AppError::DemoFull {
                retry_after_seconds: 3600
            }
            .retry_after(),
            Some(3600)
        );
        assert_eq!(AppError::DemoBusy.retry_after(), Some(60));
        assert_eq!(AppError::Unavailable.retry_after(), None);
        assert_eq!(
            reason(AppError::Forbidden),
            None,
            "a plain 403 carries no reason"
        );
    }

    /// The 429 says when to come back in the body, and `error_finalizer` copies that number onto
    /// the header. Both, and the same number: a client that reads only the header and one that
    /// reads only the envelope must wait the same time.
    #[test]
    fn rate_limited_carries_its_retry_after_in_the_details() {
        assert_eq!(
            AppError::RateLimited {
                retry_after_seconds: 17
            }
            .details(),
            json!({ "retry_after_seconds": 17 })
        );
    }

    #[test]
    fn bare_failures_map_onto_codes_from_the_spec_table() {
        let cases = [
            (StatusCode::UNAUTHORIZED, "unauthorized"),
            (StatusCode::FORBIDDEN, "forbidden"),
            (StatusCode::NOT_FOUND, "not_found"),
            (StatusCode::REQUEST_TIMEOUT, "timeout"),
            (StatusCode::PAYLOAD_TOO_LARGE, "payload_too_large"),
            (StatusCode::UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type"),
            (StatusCode::SERVICE_UNAVAILABLE, "unavailable"),
            (StatusCode::METHOD_NOT_ALLOWED, "bad_request"),
            (StatusCode::BAD_GATEWAY, "internal"),
        ];
        for (status, code) in cases {
            assert_eq!(bare_failure_payload(status).code, code, "{status}");
        }
        assert_eq!(
            bare_failure_payload(StatusCode::NOT_FOUND).details,
            json!({ "resource": "route" })
        );
        assert_eq!(
            bare_failure_payload(StatusCode::BAD_GATEWAY).message,
            "internal error"
        );
    }

    #[test]
    fn not_found_details_name_the_resource() {
        assert_eq!(
            AppError::NotFound("item").details(),
            json!({ "resource": "item" })
        );
        assert_eq!(
            AppError::RetiredNumber.details(),
            json!({ "resource": "tag", "reason": "retired" })
        );
    }

    /// The guard fires on every JSON value that is not an object, and on nothing else. The "not
    /// valid JSON" rows are the ones that matter: both answers are a 400, so nothing but this
    /// boundary keeps `must be a JSON object` off a body whose real fault is that nobody can parse
    /// it, and only the message would have shown it.
    #[test]
    fn only_a_valid_non_object_body_is_refused_for_its_shape() {
        for body in [
            "[]", "[1]", "  [ ]  ", "\"x\"", "123", "null", "true", "[{}]", "\n[]\n",
        ] {
            assert!(
                is_json_but_not_an_object(body.as_bytes()),
                "{body} is valid JSON and not an object"
            );
        }
        for body in [
            "{}",
            "  { }  ",
            r#"{"name":"x"}"#,
            // Not valid JSON: axum says where it broke, and that answer is better than this one.
            "{not json",
            "[1,",
            "[] []",
            "'x'",
            // Empty: "EOF while parsing a value", again axum's to answer.
            "",
            "   ",
        ] {
            assert!(
                !is_json_but_not_an_object(body.as_bytes()),
                "{body} is an object or is not valid JSON"
            );
        }
    }

    /// The copy of axum's private check, held to the cases axum's own test holds it to.
    #[test]
    fn json_content_types_match_axums() {
        let with = |value: &str| {
            let mut headers = HeaderMap::new();
            headers.insert(header::CONTENT_TYPE, value.parse().unwrap());
            json_content_type(&headers)
        };
        assert!(with("application/json"));
        assert!(with("application/json; charset=utf-8"));
        assert!(with("application/json;charset=utf-8"));
        assert!(with("application/cloudevents+json"));
        assert!(!with("text/json"));
        assert!(!with("text/plain"));
        assert!(!json_content_type(&HeaderMap::new()));
    }

    /// The five AI answers, each with the status and the reason the design names. A client
    /// branches on `code` and then on `details.reason`, so both halves are asserted.
    /// Mutation: map `AiBusy` to `AiAllowanceUsed`'s status -> the `ai_busy` row fails.
    #[test]
    fn the_ai_failures_carry_their_status_and_their_reason() {
        for (error, status, code, reason) in [
            (
                AppError::AiDisabled,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
                "ai_disabled",
            ),
            (
                AppError::AiUpstream,
                StatusCode::BAD_GATEWAY,
                "bad_gateway",
                "ai_provider",
            ),
            (
                AppError::AiAllowanceUsed,
                StatusCode::FORBIDDEN,
                "forbidden",
                "ai_allowance_used",
            ),
            (
                AppError::AiBusy,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
                "ai_busy",
            ),
            (
                AppError::EmailUnverified,
                StatusCode::FORBIDDEN,
                "forbidden",
                "email_unverified",
            ),
            (
                AppError::AiActionsOff,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
                "ai_actions_off",
            ),
        ] {
            assert_eq!(error.status(), status, "{code}");
            assert_eq!(error.code(), code, "{reason}");
            assert_eq!(error.details()["reason"], reason);
        }
    }

    /// A stale confirm answers the proposal as it is now in `details.proposal`, so the card is
    /// drawn again without a second request (#460, Decided question 7).
    /// Mutation: answer `Value::Null` for `ProposalStale` -> the `id` assertion fails.
    #[test]
    fn a_stale_proposal_rides_in_the_details() {
        use crate::ai::actions::dto::{ProposalState, ProposalView};
        let id = Uuid::from_u128(7);
        let stale = AppError::ProposalStale(Box::new(ProposalView {
            id,
            state: ProposalState::Proposed,
            expires_at: time::OffsetDateTime::UNIX_EPOCH,
            ops: Vec::new(),
            change: None,
        }));
        assert_eq!(stale.status(), StatusCode::CONFLICT);
        assert_eq!(stale.code(), "proposal_stale");
        let details = stale.details();
        assert_eq!(details["proposal"]["id"], json!(id));
        assert_eq!(details["proposal"]["state"], json!("proposed"));
        assert_eq!(details["proposal"]["change"], Value::Null);
    }

    /// Every plan refusal: a `forbidden` with a reason, except the two a client must tell apart by
    /// status -- a malformed key is the client's own 400, a key that cannot be redeemed HERE is a
    /// 409 -- and each carries the numbers its sentence needs.
    /// Mutation: answer `plan_items_exceeded` without `used` -> the fifth row's details differ.
    #[test]
    fn the_plan_refusals_carry_their_reason_and_their_numbers() {
        let at = time::macros::datetime!(2026-11-14 0:00 UTC);
        let cases: Vec<(AppError, StatusCode, &str, Value)> = vec![
            (
                AppError::PlanKeyMalformed,
                StatusCode::BAD_REQUEST,
                "bad_request",
                json!({ "reason": "plan_key_malformed" }),
            ),
            (
                AppError::PlanKeyRefused("plan_key_signature"),
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_key_signature" }),
            ),
            (
                AppError::PlanConflict("plan_key_claimed"),
                StatusCode::CONFLICT,
                "conflict",
                json!({ "reason": "plan_key_claimed" }),
            ),
            (
                AppError::PlanItemsExceeded {
                    limit: 2000,
                    used: 2000,
                    adding: None,
                },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_items_exceeded", "limit": 2000, "used": 2000 }),
            ),
            (
                AppError::PlanItemsExceeded {
                    limit: 2000,
                    used: 1500,
                    adding: Some(600),
                },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_items_exceeded", "limit": 2000, "used": 1500, "adding": 600 }),
            ),
            (
                AppError::PlanSeatsUsed { seats: 8, used: 8 },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_seats_used", "seats": 8, "used": 8 }),
            ),
            (
                AppError::PlanAllowanceUsed {
                    resets_at: Some(at),
                },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_allowance_used", "resets_at": "2026-11-14T00:00:00Z" }),
            ),
            (
                AppError::PlanAllowanceUsed { resets_at: None },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_allowance_used", "resets_at": null }),
            ),
            (
                AppError::PlanExpired { expired_at: at },
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_expired", "expired_at": "2026-11-14T00:00:00Z" }),
            ),
            (
                AppError::PlanNoAi,
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_no_ai" }),
            ),
            (
                AppError::PlanNoReceipts,
                StatusCode::FORBIDDEN,
                "forbidden",
                json!({ "reason": "plan_no_receipts" }),
            ),
        ];
        for (err, status, code, details) in cases {
            assert_eq!(err.status(), status, "{err:?}");
            assert_eq!(err.code(), code, "{err:?}");
            assert_eq!(err.details(), details, "{err:?}");
        }
    }

    /// A key the module refuses becomes the refusal its reason names: the malformed family is the
    /// client's 400, everything else is "we do not honour this key", a 403.
    /// Mutation: map every `KeyError` to `PlanKeyMalformed` -> the `Signature` assertion fails.
    #[test]
    fn a_key_error_becomes_the_refusal_its_reason_names() {
        use crate::plan::key::KeyError;
        assert!(matches!(
            AppError::from(KeyError::Malformed("shape")),
            AppError::PlanKeyMalformed
        ));
        assert!(matches!(
            AppError::from(KeyError::Claims("seats".to_owned())),
            AppError::PlanKeyMalformed
        ));
        assert!(matches!(
            AppError::from(KeyError::Signature),
            AppError::PlanKeyRefused("plan_key_signature")
        ));
        assert!(matches!(
            AppError::from(KeyError::UnknownKid("zz".to_owned())),
            AppError::PlanKeyRefused("plan_key_signature")
        ));
        assert!(matches!(
            AppError::from(KeyError::UnknownVersion),
            AppError::PlanKeyRefused("plan_key_unknown_version")
        ));
    }
}

#[cfg(test)]
mod printing_tests {
    use super::AppError;
    use axum::http::StatusCode;

    /// Label printers (docs/superpowers/plans/2026-09-28-label-printers.md, decided question 15).
    /// Mutation (MC4): `PrintQueueFull => StatusCode::BAD_REQUEST` -> the status assertion fails.
    #[test]
    fn printing_refusals_carry_their_reasons() {
        let cases = [
            (
                AppError::PairingInvalid,
                StatusCode::BAD_REQUEST,
                "bad_request",
                "pairing_invalid",
            ),
            (
                AppError::NoPrinter,
                StatusCode::CONFLICT,
                "conflict",
                "no_printer",
            ),
            (
                AppError::LabelTooSmall,
                StatusCode::CONFLICT,
                "conflict",
                "label_too_small",
            ),
            (
                AppError::PrinterMediaUnknown,
                StatusCode::CONFLICT,
                "conflict",
                "media_unknown",
            ),
            (
                AppError::PrintQueueFull,
                StatusCode::CONFLICT,
                "conflict",
                "print_queue_full",
            ),
            (
                AppError::PrintJobNotWaiting,
                StatusCode::CONFLICT,
                "conflict",
                "job_not_waiting",
            ),
        ];
        for (error, status, code, reason) in cases {
            assert_eq!(error.status(), status, "{reason}");
            assert_eq!(error.code(), code, "{reason}");
            assert_eq!(error.details()["reason"], reason);
        }
    }
}
