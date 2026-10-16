//! What a panic leaves behind: a 500 in the shared error shape, one log line, one counter tick.
//!
//! Before this, a handler that panicked took its connection down with it -- hyper closed the
//! socket without a response, so the client saw "connection reset" rather than an error document,
//! `metrics::track` never ran (its future was unwound), and the only record anywhere was std's
//! default hook writing the whole panic message, unstructured, to stderr.
//!
//! Now `CatchPanicLayer` (see `lib.rs::build`) turns the unwind into a bare 500 that
//! `error_finalizer` renders like any other failure, `metrics::track` above it counts that 500,
//! and [`respond`] ticks [`PANICS_TOTAL`] -- the series the cluster alerts on.
//!
//! The log line is the hook's ([`install_hook`]), not the layer's: the hook runs on the panicking
//! thread *before* the unwind, so it is still inside the request's span and the JSON formatter
//! puts that span's `request_id` and route template on the line; it also sees panics outside any
//! request (a background task), which the layer never does. The line carries `event="panic"`,
//! the source location, and the message only when it is a compile-time literal. A formatted
//! message -- `Result::unwrap` on an error, `panic!("{x}")` -- can carry whatever the value held,
//! and a database error's detail names the very row that collided (an email address, an item
//! name). The location already says which line of ours it was; the request log withholds paths
//! and bodies for the same reason.

use std::any::Any;

use axum::Extension;
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};

use crate::error::{AppError, ErrorPayload};

/// Panics a request handler turned into a 500, since the process started.
pub const PANICS_TOTAL: &str = "taldro_panics_total";

/// What the log line says in place of a message that was built at run time.
pub const WITHHELD: &str = "(formatted panic message withheld: it may carry request data)";

/// Puts [`PANICS_TOTAL`] on `/metrics` at 0 before anything has panicked. A counter the recorder
/// first sees at 1 is a new series whose first sample is 1, and `increase()` over it reads 0 -- the
/// alert on this counter would miss exactly the first panic of a pod's life, which is the one that
/// matters. Registered from `build`, after the recorder is installed.
pub fn register_counter() {
    metrics::counter!(PANICS_TOTAL).increment(0);
}

/// The panic's message when it is a string literal in our source, and [`WITHHELD`] otherwise.
///
/// `panic!("literal")` and `Option::unwrap` hand over a `&'static str`; anything formatted hands
/// over a `String`, and that is exactly the case that can contain a value from the request.
pub fn loggable_message(payload: &(dyn Any + Send)) -> &'static str {
    payload
        .downcast_ref::<&'static str>()
        .copied()
        .unwrap_or(WITHHELD)
}

/// Replaces std's default hook, which prints the full message -- formatted or not -- to stderr.
/// Called once from `main`, after the tracing subscriber is installed.
pub fn install_hook() {
    std::panic::set_hook(Box::new(|info| {
        let location = info
            .location()
            .map(|l| format!("{}:{}:{}", l.file(), l.line(), l.column()))
            .unwrap_or_default();
        tracing::error!(
            event = "panic",
            location = %location,
            panic_message = loggable_message(info.payload()),
            "panic"
        );
    }));
}

/// `CatchPanicLayer`'s answer: the 500 every other internal failure gets, with no detail.
pub fn respond(_payload: Box<dyn Any + Send + 'static>) -> Response {
    metrics::counter!(PANICS_TOTAL).increment(1);
    let err = AppError::Internal(anyhow::anyhow!("a request handler panicked"));
    let payload = ErrorPayload {
        code: err.code(),
        message: "internal error".to_owned(),
        details: err.details(),
        retry_after: None,
    };
    (StatusCode::INTERNAL_SERVER_ERROR, Extension(payload)).into_response()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: return the `String` payload as well -> the formatted message reaches the log.
    #[test]
    fn only_a_literal_message_is_logged() {
        let literal: Box<dyn Any + Send> = Box::new("index out of range");
        assert_eq!(loggable_message(literal.as_ref()), "index out of range");
        let formatted: Box<dyn Any + Send> =
            Box::new(String::from("duplicate key: anna@example.com"));
        assert_eq!(loggable_message(formatted.as_ref()), WITHHELD);
    }
}
