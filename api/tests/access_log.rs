//! One log line per response, at the level the deployed filter actually passes.
//!
//! The pod runs `TALDRO_LOG_FORMAT=json` with the default `info` filter, so this test captures the
//! real JSON formatter rather than an event collector: what it asserts is the line an operator
//! greps, fields, span and all. Before the response hook existed the only thing written for a
//! request that was not a 5xx was nothing at all -- `TraceLayer`'s default hook emits at DEBUG,
//! which `info` drops -- so an operator investigating a capacity event had the metrics and no way
//! to tell which caller or which route produced them.
//!
//! The subscriber is global and can be installed once per process. nextest runs every test in its
//! own process, so the file may hold more than one; `try_init` keeps a plain `cargo test` from
//! panicking on the second.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::Value;
use sqlx::PgPool;
use std::io::Write;
use std::sync::{Arc, Mutex};
use tracing_subscriber::EnvFilter;
use tracing_subscriber::fmt::MakeWriter;
use uuid::Uuid;

/// A writer the test can read back, and its own `MakeWriter`: the formatter clones it per event.
#[derive(Clone, Default)]
struct Capture(Arc<Mutex<Vec<u8>>>);

impl Capture {
    /// The captured lines, each parsed as the JSON document the pod emits.
    fn lines(&self) -> Vec<Value> {
        let buf = self.0.lock().expect("the capture buffer");
        String::from_utf8_lossy(&buf)
            .lines()
            .filter(|l| !l.trim().is_empty())
            .map(|l| serde_json::from_str(l).unwrap_or_else(|e| panic!("not json ({e}): {l}")))
            .collect()
    }
}

impl Write for Capture {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.0
            .lock()
            .expect("the capture buffer")
            .extend_from_slice(buf);
        Ok(buf.len())
    }
    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

impl<'a> MakeWriter<'a> for Capture {
    type Writer = Capture;
    fn make_writer(&'a self) -> Capture {
        self.clone()
    }
}

/// Installs the deployed logging configuration -- JSON, `info` -- against a buffer.
fn capture_logs() -> Capture {
    let capture = Capture::default();
    let _ = tracing_subscriber::fmt()
        .json()
        .with_env_filter(EnvFilter::new("info"))
        .with_writer(capture.clone())
        .try_init();
    capture
}

/// The `response` lines, in order.
fn responses(capture: &Capture) -> Vec<Value> {
    capture
        .lines()
        .into_iter()
        .filter(|l| l["fields"]["message"] == "response")
        .collect()
}

#[sqlx::test]
async fn every_response_is_logged_at_info_with_its_route_status_and_latency(pool: PgPool) {
    let capture = capture_logs();
    let app = App::new(pool);

    app.req("GET", "/healthz", None, None)
        .await
        .expect(StatusCode::OK);

    let lines = responses(&capture);
    assert_eq!(
        lines.len(),
        1,
        "one line per response, got {lines:#?} from {:#?}",
        capture.lines()
    );
    let line = &lines[0];
    assert_eq!(line["level"], "INFO");
    assert_eq!(line["fields"]["status"], 200);
    assert!(
        line["fields"]["latency_ms"].is_number(),
        "the latency is what an operator needs from this line: {line}"
    );
    // Method, route and request id are the surrounding span's fields, so the line carries them
    // without the hook repeating them -- and every other event of the same request carries them too.
    assert_eq!(line["span"]["method"], "GET");
    assert_eq!(line["span"]["route"], "/healthz");
    assert!(
        Uuid::parse_str(line["span"]["request_id"].as_str().unwrap_or_default()).is_ok(),
        "the line has to join to the `x-request-id` the client was given: {line}"
    );
}

/// A failure is logged like anything else, and by its route *template*: one series in an
/// aggregator rather than one per item id.
#[sqlx::test]
async fn a_rejected_request_is_logged_under_the_route_template(pool: PgPool) {
    let capture = capture_logs();
    let app = App::new(pool);

    let (inv, item) = (Uuid::now_v7(), Uuid::now_v7());
    app.req(
        "GET",
        &format!("/api/v1/inventories/{inv}/items/{item}"),
        None,
        None,
    )
    .await
    .expect(StatusCode::UNAUTHORIZED);

    let lines = responses(&capture);
    assert_eq!(lines.len(), 1, "got {lines:#?}");
    assert_eq!(lines[0]["fields"]["status"], 401);
    assert_eq!(
        lines[0]["span"]["route"], "/api/v1/inventories/{inv}/items/{id}",
        "the template, not the path: the path makes one series per item"
    );
}
