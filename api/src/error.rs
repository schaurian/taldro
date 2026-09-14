use axum::body::HttpBody;
use axum::extract::rejection::{
    BytesRejection, FailedToBufferBody, JsonRejection, PathRejection, QueryRejection,
};
use axum::extract::{FromRequest, FromRequestParts, Request};
use axum::http::{StatusCode, header};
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
    #[error("payload too large")]
    PayloadTooLarge,
    #[error("unsupported image format")]
    UnsupportedMediaType,
    #[error("validation failed")]
    Validation(Vec<FieldError>),
    #[error("request timed out")]
    Timeout,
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
    /// `invite_expired`, `payload_too_large`, `unsupported_media_type`, `validation_failed`,
    /// `timeout`, `unavailable`, `internal`. Each
    /// operation names the ones it can produce in its response descriptions; `internal`,
    /// `timeout` and `unavailable` are possible on any of them.
    #[schema(example = "not_found")]
    pub code: String,
    pub message: String,
    /// Whatever the code carries, `null` when it carries nothing: an object for `not_found`,
    /// `tag_taken`, `number_retired` and `last_owner`, an array of `FieldError` for
    /// `validation_failed`. Free-form
    /// on purpose -- a schema that pinned it to an object would make the 422 body invalid.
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
}

impl AppError {
    pub fn status(&self) -> StatusCode {
        use AppError::*;
        match self {
            BadRequest(_) => StatusCode::BAD_REQUEST,
            Unauthorized | InvalidCredentials => StatusCode::UNAUTHORIZED,
            Forbidden => StatusCode::FORBIDDEN,
            NotFound(_) | RetiredNumber => StatusCode::NOT_FOUND,
            EmailTaken
            | TagTaken { .. }
            | NumberRetired { .. }
            | NumbersExhausted
            | Cycle
            | LastOwner { .. }
            | NotTrashed => StatusCode::CONFLICT,
            InviteExpired => StatusCode::GONE,
            PayloadTooLarge => StatusCode::PAYLOAD_TOO_LARGE,
            UnsupportedMediaType => StatusCode::UNSUPPORTED_MEDIA_TYPE,
            Validation(_) => StatusCode::UNPROCESSABLE_ENTITY,
            Timeout => StatusCode::REQUEST_TIMEOUT,
            Unavailable => StatusCode::SERVICE_UNAVAILABLE,
            Internal(_) => StatusCode::INTERNAL_SERVER_ERROR,
        }
    }

    pub fn code(&self) -> &'static str {
        use AppError::*;
        match self {
            BadRequest(_) => "bad_request",
            Unauthorized => "unauthorized",
            InvalidCredentials => "invalid_credentials",
            Forbidden => "forbidden",
            NotFound(_) | RetiredNumber => "not_found",
            EmailTaken => "email_taken",
            TagTaken { .. } => "tag_taken",
            NumberRetired { .. } => "number_retired",
            NumbersExhausted => "numbers_exhausted",
            Cycle => "cycle",
            LastOwner { .. } => "last_owner",
            NotTrashed => "not_trashed",
            InviteExpired => "invite_expired",
            PayloadTooLarge => "payload_too_large",
            UnsupportedMediaType => "unsupported_media_type",
            Validation(_) => "validation_failed",
            Timeout => "timeout",
            Unavailable => "unavailable",
            Internal(_) => "internal",
        }
    }

    fn details(&self) -> Value {
        match self {
            AppError::NotFound(resource) => json!({ "resource": resource }),
            AppError::RetiredNumber => json!({ "resource": "tag", "reason": "retired" }),
            AppError::TagTaken { tag, item_id } => json!({ "tag": tag, "item_id": item_id }),
            AppError::NumberRetired { tag } => json!({ "tag": tag }),
            AppError::LastOwner { inventory_ids } => json!({ "inventory_ids": inventory_ids }),
            AppError::Validation(errors) => json!(errors),
            _ => Value::Null,
        }
    }

    pub fn field(field: &str, message: &str) -> AppError {
        AppError::Validation(vec![FieldError {
            field: field.to_owned(),
            message: message.to_owned(),
        }])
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
    // Every 503 is the server out of capacity for the moment -- the memory budget, the database
    // pool, a lock, or a readiness check -- so every one says when to come back. Set here rather
    // than by each producer so that a bare 503 from a layer carries it too.
    if status == StatusCode::SERVICE_UNAVAILABLE {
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
    }
}

/// `axum::Json` whose rejection is an `AppError`, so malformed bodies use the shared error shape.
#[derive(FromRequest)]
#[from_request(via(Json), rejection(AppError))]
pub struct AppJson<T>(pub T);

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
            (AppError::Timeout, StatusCode::REQUEST_TIMEOUT, "timeout"),
            (
                AppError::Unavailable,
                StatusCode::SERVICE_UNAVAILABLE,
                "unavailable",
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
}
