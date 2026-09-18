//! The two real HTTP clients against servers this test starts itself.
//!
//! Everything else about AI is driven by `ai::fake::FakeProvider`, which never opens a socket --
//! so without this file the reqwest clients, the headers, the wire shapes and the base64 of the
//! photo would be covered by unit tests of their serde types alone. This is the counterpart of
//! `tests/mailpit.rs`: the one place the transport itself is proved.
//!
//! No external service: an axum server on 127.0.0.1:0 per test, torn down with the test. The
//! compose service `fake-ai` exists for the fuzz and e2e stacks, which drive the API rather than
//! the client.

use axum::Json;
use axum::extract::State;
use axum::http::HeaderMap;
use axum::routing::post;
use serde_json::{Value, json};
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use taldro::ai::provider::{AiError, AiProvider, Photo};
use taldro::config::{AiConfig, AiProviderKind};

/// The request the server was sent, so a test can assert what actually went over the wire.
type Seen = Arc<Mutex<Option<(HeaderMap, Value)>>>;

/// Starts a one-route server answering `answer` and returns its base URL and what it saw.
async fn serve(path: &'static str, answer: Value) -> (String, Seen) {
    let seen: Seen = Arc::new(Mutex::new(None));
    let state = (seen.clone(), answer);
    let app = axum::Router::new()
        .route(
            path,
            post(
                |State((seen, answer)): State<(Seen, Value)>,
                 headers: HeaderMap,
                 Json(body): Json<Value>| async move {
                    *seen.lock().unwrap() = Some((headers, body));
                    Json(answer)
                },
            ),
        )
        .with_state(state);
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr: SocketAddr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}"), seen)
}

fn config(kind: AiProviderKind, endpoint: String, key: Option<&str>) -> AiConfig {
    AiConfig {
        provider: kind,
        endpoint,
        api_key: key.map(str::to_owned),
        model: "test-model".to_owned(),
        timeout: Duration::from_secs(5),
        ..AiConfig::for_tests()
    }
}

fn photo() -> Photo {
    Photo {
        mime: "image/jpeg",
        bytes: vec![1, 2, 3],
    }
}

/// The Anthropic client end to end: the two required headers, the body, and the answer read back
/// as a draft with its tokens.
/// Mutation: drop the `anthropic-version` header -> `assert_eq!(headers["anthropic-version"], ...)`
/// fails.
#[tokio::test]
async fn the_anthropic_client_sends_the_documented_request_and_reads_the_answer() {
    let (base, seen) = serve(
        "/v1/messages",
        json!({"id":"msg_1","model":"test-model","stop_reason":"end_turn",
               "content":[{"type":"text","text":"{\"name\":\"Cordless drill\"}"}],
               "usage":{"input_tokens":1200,"output_tokens":80}}),
    )
    .await;
    let cfg = config(
        AiProviderKind::Anthropic,
        format!("{base}/v1/messages"),
        Some("sk-ant-test"),
    );
    let provider = taldro::ai::anthropic::AnthropicProvider::new(&cfg).expect("a provider");
    let (raw, usage) = provider
        .draft(
            taldro::ai::prompt::SYSTEM,
            taldro::ai::prompt::USER,
            &photo(),
        )
        .await
        .expect("a draft");
    assert_eq!(raw.name, "Cordless drill");
    assert_eq!(usage.input_tokens, 1200);
    assert_eq!(usage.output_tokens, 80);
    let (headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert_eq!(headers["x-api-key"], "sk-ant-test");
    assert_eq!(
        headers["anthropic-version"],
        taldro::ai::anthropic::API_VERSION
    );
    assert_eq!(body["model"], "test-model");
    assert_eq!(body["messages"][0]["content"][0]["source"]["data"], "AQID");
    assert_eq!(body["output_config"]["format"]["type"], "json_schema");
}

/// The OpenAI-compatible client end to end, with no key: a local model takes none, and sending an
/// empty bearer is how a proxy in front of one answers 401.
/// Mutation: always call `.bearer_auth` -> `assert!(!headers.contains_key("authorization"))` fails.
#[tokio::test]
async fn the_openai_client_sends_a_data_url_and_no_bearer_without_a_key() {
    let (base, seen) = serve(
        "/v1/chat/completions",
        json!({"choices":[{"message":{"content":"{\"name\":\"Hammer\"}"}}],
               "usage":{"prompt_tokens":10,"completion_tokens":4}}),
    )
    .await;
    let cfg = config(
        AiProviderKind::OpenAiCompatible,
        format!("{base}/v1/chat/completions"),
        None,
    );
    let provider = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let (raw, usage) = provider
        .draft(
            taldro::ai::prompt::SYSTEM,
            taldro::ai::prompt::USER,
            &photo(),
        )
        .await
        .expect("a draft");
    assert_eq!(raw.name, "Hammer");
    assert_eq!(usage.input_tokens, 10);
    let (headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert!(
        !headers.contains_key("authorization"),
        "no key means no bearer"
    );
    assert_eq!(
        body["messages"][1]["content"][1]["image_url"]["url"],
        "data:image/jpeg;base64,AQID"
    );
}

/// A provider that answers 500 is an upstream failure with nothing billed, so nothing of its body
/// reaches the caller and the allowance is not spent.
/// Mutation: set `usage: Some(Usage::default())` on the non-2xx arm -> `assert!(e.usage().is_none())`
/// fails.
#[tokio::test]
async fn a_provider_error_status_is_an_unbilled_upstream_failure() {
    let (base, _seen) = serve("/v1/chat/completions", json!({"error": "out of capacity"})).await;
    // The route answers 200 with that body, so make the failure real by pointing at a path the
    // server does not serve: axum answers 404, which is the non-2xx branch under test.
    let cfg = config(
        AiProviderKind::OpenAiCompatible,
        format!("{base}/v1/nope"),
        None,
    );
    let provider = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let e = provider
        .draft(
            taldro::ai::prompt::SYSTEM,
            taldro::ai::prompt::USER,
            &photo(),
        )
        .await
        .expect_err("not a draft");
    assert!(e.usage().is_none(), "a non-2xx was never billed");
    assert!(matches!(e, AiError::Upstream { .. }));
}
