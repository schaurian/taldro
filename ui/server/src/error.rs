//! Every error this container emits uses the API's own `ErrorBody` envelope (API spec section
//! 8 and 11), so the SPA needs exactly one error normaliser and a proxy refusal is handled
//! like an API refusal. The `request_id` is prefixed `ui-` so a grep can tell the two apart.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use axum::Json;
use axum::http::{HeaderValue, StatusCode, header};
use axum::response::{IntoResponse, Response};
use serde_json::json;

static COUNTER: AtomicU64 = AtomicU64::new(0);

/// A request id in the shape the API uses, prefixed so its origin is obvious in a log.
/// Nanoseconds plus a process-local counter: unique enough to correlate one failure, and it
/// costs no dependency.
pub fn request_id() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let n = COUNTER.fetch_add(1, Ordering::Relaxed);
    format!("ui-{nanos:032x}-{n:08x}")
}

#[derive(Debug, Clone)]
pub struct UiError {
    pub status: StatusCode,
    /// One of the API's 17 codes. Never a code of our own: the SPA branches on this set.
    pub code: &'static str,
    pub message: String,
}

impl UiError {
    pub fn new(status: StatusCode, code: &'static str, message: impl Into<String>) -> Self {
        Self {
            status,
            code,
            message: message.into(),
        }
    }

    pub fn forbidden(message: impl Into<String>) -> Self {
        Self::new(StatusCode::FORBIDDEN, "forbidden", message)
    }

    pub fn bad_request(message: impl Into<String>) -> Self {
        Self::new(StatusCode::BAD_REQUEST, "bad_request", message)
    }

    pub fn not_found() -> Self {
        Self::new(StatusCode::NOT_FOUND, "not_found", "no such resource")
    }

    pub fn payload_too_large() -> Self {
        Self::new(
            StatusCode::PAYLOAD_TOO_LARGE,
            "payload_too_large",
            "the request body is larger than this server accepts",
        )
    }

    /// The upstream API could not be reached or answered nothing usable. 503 with
    /// `Retry-After: 1`, exactly as the API answers its own capacity failures, so the SPA's
    /// existing 503 handling covers it with no extra branch.
    pub fn bad_gateway() -> Self {
        Self::new(
            StatusCode::SERVICE_UNAVAILABLE,
            "unavailable",
            "the API is not reachable",
        )
    }

    /// The upstream API took the connection and then answered nothing inside
    /// `proxy::UPSTREAM_TIMEOUT`.
    ///
    /// 504 and not 500: nothing here failed, and a 5xx that is not a gateway status would send an
    /// operator hunting a bug in this container. 504 and not the 503 of `bad_gateway` either: 503
    /// with `Retry-After: 1` is the exact answer the API gives when it is at capacity, and a
    /// wedged upstream is not a capacity blip that clears in a second. The `ui-` request id in the
    /// envelope already says whose refusal this is; the distinct status says it in the access log
    /// too. The SPA needs no change -- its `fallbackCode` already maps 408 and 504 to `timeout`,
    /// which is the code used here.
    pub fn gateway_timeout() -> Self {
        Self::new(
            StatusCode::GATEWAY_TIMEOUT,
            "timeout",
            "the API did not answer in time",
        )
    }
}

impl IntoResponse for UiError {
    fn into_response(self) -> Response {
        let id = request_id();
        let body = json!({
            "error": {
                "code": self.code,
                "message": self.message,
                "details": serde_json::Value::Null,
                "request_id": id,
            }
        });
        let mut res = (self.status, Json(body)).into_response();
        if let Ok(v) = HeaderValue::from_str(&id) {
            res.headers_mut().insert("x-request-id", v);
        }
        if self.status == StatusCode::SERVICE_UNAVAILABLE {
            res.headers_mut()
                .insert(header::RETRY_AFTER, HeaderValue::from_static("1"));
        }
        res
    }
}
