//! A handler that panics answers a 500 in the shared error shape, is counted, and is logged once
//! at error level with `event="panic"` and its request id -- and without its formatted message.
//!
//! No database: the panicking route touches none, so the app runs on a lazy pool that never
//! connects, and the counters are read from the process's recorder directly rather than through
//! `/metrics` (whose pool gauges would wait on that pool). The hook is process-global; nextest runs
//! this test in a process of its own, and the guard restores std's hook before any assertion, so a
//! failing assertion below still prints its message.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::Value;
use sqlx::postgres::PgPoolOptions;
use std::io::Write;
use std::sync::{Arc, Mutex};
use taldro::config::Config;
use tracing_subscriber::EnvFilter;
use tracing_subscriber::fmt::MakeWriter;

#[derive(Clone, Default)]
struct Capture(Arc<Mutex<Vec<u8>>>);

impl Capture {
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

/// The value of one unlabelled counter, or of the series whose label set contains `labels`.
fn counter(rendered: &str, name: &str, labels: &[&str]) -> f64 {
    rendered
        .lines()
        .filter(|l| !l.starts_with('#'))
        .filter(|l| l.starts_with(name) && labels.iter().all(|want| l.contains(want)))
        .filter(|l| labels.is_empty() == l[name.len()..].starts_with(' '))
        .filter_map(|l| l.rsplit(' ').next()?.parse::<f64>().ok())
        .sum()
}

/// MUST-RUN mutations, each red here:
///   * drop `.layer(CatchPanicLayer::custom(panic::respond))` from `lib.rs::build` -> the unwind
///     reaches `oneshot` and the request never answers;
///   * drop the `PANICS_TOTAL` increment from `panic::respond` -> the counter stays put;
///   * move the layer above `metrics::track` -> the 500 is not in `http_requests_total`;
///   * log `info.payload()`'s `String` in `panic::install_hook` -> the marker reaches the log;
///   * drop `panic::register_counter()` from `build` -> no `taldro_panics_total 0` before a panic.
#[tokio::test]
async fn a_panicking_handler_answers_500_in_the_error_shape_and_is_counted_and_logged() {
    let capture = Capture::default();
    let _ = tracing_subscriber::fmt()
        .json()
        .with_env_filter(EnvFilter::new("info"))
        .with_writer(capture.clone())
        .try_init();
    let pool = PgPoolOptions::new()
        .connect_lazy("postgres://nobody@127.0.0.1:1/none")
        .expect("a lazy pool");
    let app = App::on_pool(pool, Config::for_tests());
    let before = taldro::metrics::install().render();
    // On `/metrics` at 0 from the start, so the alert's `increase()` sees the first panic too.
    assert!(
        before.lines().any(|l| l == "taldro_panics_total 0"),
        "{before}"
    );

    taldro::panic::install_hook();
    let res = app.req("GET", "/__panic", None, None).await;
    // Before any assertion: std's hook back, so a failure below prints its own message.
    let _ = std::panic::take_hook();

    assert_eq!(
        res.status,
        StatusCode::INTERNAL_SERVER_ERROR,
        "{}",
        res.text()
    );
    let body = res.json();
    assert_eq!(body["error"]["code"], "internal");
    assert_eq!(body["error"]["message"], "internal error");
    let request_id = res
        .headers
        .get("x-request-id")
        .and_then(|v| v.to_str().ok())
        .expect("the response names its request")
        .to_owned();
    assert_eq!(body["error"]["request_id"], request_id.as_str());

    let after = taldro::metrics::install().render();
    assert_eq!(
        counter(&after, "taldro_panics_total", &[]) - counter(&before, "taldro_panics_total", &[]),
        1.0,
        "{after}"
    );
    let served = |r: &str| {
        counter(
            r,
            "http_requests_total",
            &["route=\"/__panic\"", "status=\"500\""],
        )
    };
    assert_eq!(served(&after) - served(&before), 1.0, "{after}");

    let lines = capture.lines();
    let panics: Vec<&Value> = lines
        .iter()
        .filter(|l| l["fields"]["event"] == "panic")
        .collect();
    assert_eq!(panics.len(), 1, "one panic line, got {lines:#?}");
    let line = panics[0];
    assert_eq!(line["level"], "ERROR");
    assert_eq!(line["span"]["request_id"], request_id.as_str());
    assert_eq!(line["span"]["route"], "/__panic");
    assert!(
        line["fields"]["location"]
            .as_str()
            .is_some_and(|l| l.contains("src/lib.rs")),
        "the location is what identifies the bug: {line}"
    );
    let all = format!("{lines:?}");
    assert!(
        !all.contains("secret-from-the-request"),
        "a formatted panic message must not reach the log: {all}"
    );
}
