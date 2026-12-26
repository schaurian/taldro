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
        // Generous on purpose. Nothing here is about the deadline: every server answers at once,
        // and on an idle machine a test takes milliseconds. But the timer is wall time, and a
        // loaded CI runner once took 38-66 s to schedule these few milliseconds of work; a 5 s
        // deadline then failed the Anthropic ask with `Timeout(5s)` and turned the 404 test's
        // `Refused` into a `Timeout`. None of this changes production: `TALDRO_AI_TIMEOUT` still
        // defaults to 25 s.
        timeout: Duration::from_secs(120),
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
    let photo = photo();
    let (text, usage) = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("a draft");
    let raw = taldro::ai::draft::parse(&text, usage).expect("a draft");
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
    // The image block is FIRST, before the text: the Messages reference puts the photograph ahead
    // of the question about it, and the whole request builder is shared with `ask` now, so a
    // refactor that reordered the parts would be silent without this line.
    assert_eq!(body["messages"][0]["content"][0]["type"], "image");
    assert_eq!(body["messages"][0]["content"][0]["source"]["data"], "AQID");
    assert_eq!(body["messages"][0]["content"][1]["type"], "text");
    assert_eq!(body["output_config"]["format"]["type"], "json_schema");
}

/// A question over the real Anthropic client: no image block, the ask schema, and the answer read
/// back as text. The one place the ask request itself goes over a socket.
/// Mutation: send `photo: Some(...)` for an ask -> the content-length assertion fails.
#[tokio::test]
async fn the_anthropic_client_asks_without_an_image() {
    let (base, seen) = serve(
        "/v1/messages",
        json!({"id":"msg_2","model":"test-model","stop_reason":"end_turn",
               "content":[{"type":"text","text":"{\"answer\":\"In the garage.\",\"item_ids\":[]}"}],
               "usage":{"input_tokens":2000,"output_tokens":30}}),
    )
    .await;
    let cfg = config(
        AiProviderKind::Anthropic,
        format!("{base}/v1/messages"),
        Some("sk-ant-test"),
    );
    let provider = taldro::ai::anthropic::AnthropicProvider::new(&cfg).expect("a provider");
    let (text, usage) = provider
        .complete(taldro::ai::provider::Completion {
            system: taldro::ai::ask::SYSTEM,
            user: "Question:\nwhere is the drill?",
            photo: None,
            schema: taldro::ai::ask::schema(),
            schema_name: "answer",
            max_tokens: taldro::ai::ask::MAX_TOKENS,
            timeout: None,
        })
        .await
        .expect("an answer");
    assert_eq!(text, r#"{"answer":"In the garage.","item_ids":[]}"#);
    assert_eq!(usage.input_tokens, 2000);
    let (_headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    let content = body["messages"][0]["content"].as_array().unwrap();
    assert_eq!(content.len(), 1, "a question carries no image: {content:?}");
    assert_eq!(content[0]["type"], "text");
    assert_eq!(body["max_tokens"], taldro::ai::ask::MAX_TOKENS);
    assert_eq!(
        body["output_config"]["format"]["schema"]["properties"]
            .as_object()
            .unwrap()
            .len(),
        2,
        "the ask schema, not the draft's"
    );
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
    let photo = photo();
    let (text, usage) = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("a draft");
    let raw = taldro::ai::draft::parse(&text, usage).expect("a draft");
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

/// `TALDRO_AI_EXTRA_BODY` reaches the wire: its members sit beside taldro's own at the top of the
/// body, and nothing taldro writes is lost. Without it the body carries no such member (#379).
/// Mutation: drop `extra` from `request_body`'s `Request` -> the `chat_template_kwargs`
/// assertion fails on `Null`.
#[tokio::test]
async fn the_openai_client_merges_the_extra_body_into_every_request() {
    let (base, seen) = serve(
        "/v1/chat/completions",
        json!({"choices":[{"message":{"content":"{\"name\":\"Hammer\"}"}}],
               "usage":{"prompt_tokens":10,"completion_tokens":4}}),
    )
    .await;
    let mut cfg = config(
        AiProviderKind::OpenAiCompatible,
        format!("{base}/v1/chat/completions"),
        None,
    );
    cfg.extra_body = match json!({"chat_template_kwargs":{"enable_thinking":false},"top_k":20}) {
        Value::Object(map) => Some(map),
        _ => unreachable!(),
    };
    let provider = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let photo = photo();
    provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("a draft");
    let (_headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert_eq!(
        body["chat_template_kwargs"],
        json!({"enable_thinking": false}),
        "{body}"
    );
    assert_eq!(body["top_k"], 20);
    assert_eq!(body["model"], "test-model");
    assert_eq!(body["response_format"]["type"], "json_object");
    assert_eq!(body["messages"][1]["content"][1]["type"], "image_url");

    let plain = config(
        AiProviderKind::OpenAiCompatible,
        format!("{base}/v1/chat/completions"),
        None,
    );
    taldro::ai::openai::OpenAiProvider::new(&plain)
        .expect("a provider")
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("a draft");
    let (_headers, body) = seen.lock().unwrap().clone().expect("the server was called");
    assert!(body.get("chat_template_kwargs").is_none(), "{body}");
}

/// A provider that answers a non-2xx never accepted the request: nothing of its body reaches the
/// caller, nothing was billed, and the allowance goes back. `AiError::Refused` is what says so --
/// the variant `ledger::settle_failure` releases on, and the only one it does.
/// Mutation: build an `AiError::Upstream { usage: None }` on the non-2xx arm instead ->
/// `assert!(matches!(e, AiError::Refused { .. }))` fails, and with it the money rule that a 429
/// or a 503 costs the person nothing.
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
    let photo = photo();
    let e = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect_err("not a draft");
    assert!(e.usage().is_none(), "a non-2xx was never billed");
    assert!(
        matches!(e, AiError::Refused { .. }),
        "a refused status is the one failure that hands the action back"
    );
}

/// Starts a server that answers only after `delay` -- longer than any per-call timeout below.
async fn serve_slowly(path: &'static str, delay: Duration) -> String {
    let app = axum::Router::new().route(
        path,
        post(move || async move {
            tokio::time::sleep(delay).await;
            Json(json!({}))
        }),
    );
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr: SocketAddr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    format!("http://{addr}")
}

/// `Completion::timeout` overrides the client's own deadline for one call: the bulk call (#376)
/// gets its own 60 s whatever `TALDRO_AI_TIMEOUT` says. The client here waits 120 s and the
/// server answers after 30 s; a call that asked for 1 s gives up at 1 s and says so. One test per
/// client, each on its own runtime.
/// Mutation: drop `builder.timeout(t)` -> the call waits the 30 s out and the server's answer
/// comes back instead of `Timeout(1s)`.
#[tokio::test]
async fn a_per_call_timeout_overrides_the_anthropic_clients_deadline() {
    let short = Duration::from_secs(1);
    let photo = photo();
    let user = taldro::ai::prompt::bulk_user(12, &[]);
    let base = serve_slowly("/v1/messages", Duration::from_secs(30)).await;
    let cfg = config(
        AiProviderKind::Anthropic,
        format!("{base}/v1/messages"),
        Some("sk-ant-test"),
    );
    let anthropic = taldro::ai::anthropic::AnthropicProvider::new(&cfg).expect("a provider");
    let err = anthropic
        .complete(taldro::ai::bulk::request(&photo, &user, short))
        .await
        .expect_err("the call must give up");
    assert!(matches!(err, AiError::Timeout(t) if t == short), "{err:?}");
}

/// The same for the OpenAI-compatible client.
/// Mutation: drop `request.timeout(t)` -> the server's answer comes back after 30 s.
#[tokio::test]
async fn a_per_call_timeout_overrides_the_openai_clients_deadline() {
    let short = Duration::from_secs(1);
    let photo = photo();
    let user = taldro::ai::prompt::bulk_user(12, &[]);
    let base = serve_slowly("/v1/chat/completions", Duration::from_secs(30)).await;
    let cfg = config(
        AiProviderKind::OpenAiCompatible,
        format!("{base}/v1/chat/completions"),
        None,
    );
    let openai = taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider");
    let started = std::time::Instant::now();
    let err = openai
        .complete(taldro::ai::bulk::request(&photo, &user, short))
        .await
        .expect_err("the call must give up");
    assert!(
        matches!(err, AiError::Timeout(t) if t == short),
        "{err:?} after {:?}",
        started.elapsed()
    );
}

/// What a scripted host does with its n-th request.
#[derive(Clone, Copy)]
enum Turn {
    /// Answers nothing for a minute -- a model still loading, as far as any client deadline here
    /// can tell.
    Hang,
    Answer,
}

/// A chat-completions host that plays `script` in order, one turn per request (the last turn
/// repeats), and counts the requests it was sent.
async fn serve_script(script: Vec<Turn>) -> (String, Arc<std::sync::atomic::AtomicUsize>) {
    use std::sync::atomic::{AtomicUsize, Ordering};
    let count = Arc::new(AtomicUsize::new(0));
    let state = (count.clone(), Arc::new(script));
    let app = axum::Router::new()
        .route(
            "/v1/chat/completions",
            post(
                |State((count, script)): State<(Arc<AtomicUsize>, Arc<Vec<Turn>>)>| async move {
                    let n = count.fetch_add(1, Ordering::SeqCst);
                    let turn = script[n.min(script.len() - 1)];
                    if let Turn::Hang = turn {
                        tokio::time::sleep(Duration::from_secs(60)).await;
                    }
                    Json(
                        json!({"choices":[{"message":{"content":"{\"name\":\"Drill\"}"}}],
                                "usage":{"prompt_tokens":10,"completion_tokens":5}}),
                    )
                },
            ),
        )
        .with_state(state);
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr: SocketAddr = listener.local_addr().unwrap();
    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    (format!("http://{addr}/v1/chat/completions"), count)
}

/// An OpenAI-compatible provider with a short client deadline: what the scripted hang outlasts.
/// 5 s and not less, because a loaded build host has taken seconds to schedule a millisecond of
/// work (see `config`).
fn local(endpoint: String) -> taldro::ai::openai::OpenAiProvider {
    let cfg = AiConfig {
        timeout: Duration::from_secs(5),
        ..config(AiProviderKind::OpenAiCompatible, endpoint, None)
    };
    taldro::ai::openai::OpenAiProvider::new(&cfg).expect("a provider")
}

/// The first call after idle meets a host that is loading the model: it times out once, is sent
/// again with the same deadline, and the second answer is the draft.
/// Mutation: drop the retry arm in `OpenAiProvider::complete` -> `expect("the retry answers")`
/// panics on `Timeout(5s)`.
#[tokio::test]
async fn a_cold_hosts_first_timeout_is_retried_once() {
    let (endpoint, count) = serve_script(vec![Turn::Hang, Turn::Answer]).await;
    let provider = local(endpoint);
    let photo = photo();
    let (text, _usage) = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("the retry answers");
    assert_eq!(text, r#"{"name":"Drill"}"#);
    assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 2);
}

/// Once the host has answered it is warm, and a timeout then is a slow model, not a loading one:
/// no retry. And when both cold attempts time out, the call gives up after the second -- twice the
/// deadline, never the host's minute.
/// Mutation: retry whether or not the host is cold (`may_retry` without `is_cold`) -> the warm
/// call answers on its retry and `expect_err` panics. Mutation: retry in a loop -> the count is
/// over 2 and the elapsed bound fails.
#[tokio::test]
async fn a_warm_host_is_not_retried_and_a_cold_one_only_once() {
    use std::sync::atomic::Ordering;
    let (endpoint, count) = serve_script(vec![Turn::Answer, Turn::Hang, Turn::Answer]).await;
    let provider = local(endpoint);
    let photo = photo();
    provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect("the first answer");
    let err = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect_err("a warm host's timeout is not retried");
    assert!(matches!(err, AiError::Timeout(_)), "{err:?}");
    assert_eq!(count.load(Ordering::SeqCst), 2);

    let (endpoint, count) = serve_script(vec![Turn::Hang]).await;
    let provider = local(endpoint);
    let started = std::time::Instant::now();
    let err = provider
        .complete(taldro::ai::draft::request(&photo))
        .await
        .expect_err("two timeouts are a timeout");
    assert!(matches!(err, AiError::Timeout(_)), "{err:?}");
    assert_eq!(count.load(Ordering::SeqCst), 2, "one retry, not more");
    assert!(
        started.elapsed() < Duration::from_secs(50),
        "within twice the deadline, not the host's minute: {:?}",
        started.elapsed()
    );
}

/// A call with its own deadline (bulk, receipt, find's verification) is never retried: its route's
/// deadline is measured from that deadline alone.
/// Mutation: retry per-call deadlines too (`may_retry` without `req.timeout.is_none()`) -> the
/// count is 2.
#[tokio::test]
async fn a_call_with_its_own_deadline_is_not_retried() {
    let (endpoint, count) = serve_script(vec![Turn::Hang, Turn::Answer]).await;
    let provider = local(endpoint);
    let photo = photo();
    let user = taldro::ai::prompt::bulk_user(12, &[]);
    let err = provider
        .complete(taldro::ai::bulk::request(
            &photo,
            &user,
            Duration::from_secs(5),
        ))
        .await
        .expect_err("no retry");
    assert!(matches!(err, AiError::Timeout(_)), "{err:?}");
    assert_eq!(count.load(std::sync::atomic::Ordering::SeqCst), 1);
}
