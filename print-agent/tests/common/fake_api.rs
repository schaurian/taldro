//! A taldro API that speaks the four agent routes from memory, for the agent's tests. It speaks
//! the shapes of `api/src/printing/dto.rs` (`AgentJob`, `JobResult`, `QueuesReport`).

use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post, put};
use axum::{Json, Router};
use serde_json::{Value, json};

#[derive(Default)]
pub struct Inner {
    pub jobs: VecDeque<Value>,
    pub results: Vec<(String, Value)>,
    pub reports: Vec<Value>,
    pub unauthorized: bool,
    pub redirect_to: Option<String>,
    pub hits: usize,
    pub bearers: Vec<String>,
    /// `GET /agent/jobs/next` answers 404 (a proxy, an API without the route).
    pub next_not_found: bool,
    /// How often `GET /agent/jobs/next` was asked.
    pub nexts: usize,
}

pub type Shared = Arc<Mutex<Inner>>;

pub struct FakeApi {
    pub url: String,
    pub state: Shared,
}

fn seen(s: &Shared, headers: &HeaderMap) {
    let mut s = s.lock().unwrap();
    s.hits += 1;
    if let Some(v) = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
    {
        s.bearers.push(v.to_owned());
    }
}

async fn report(
    State(s): State<Shared>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> StatusCode {
    seen(&s, &headers);
    let mut s = s.lock().unwrap();
    if s.unauthorized {
        return StatusCode::UNAUTHORIZED;
    }
    s.reports.push(body);
    StatusCode::NO_CONTENT
}

async fn next(State(s): State<Shared>, headers: HeaderMap) -> Response {
    seen(&s, &headers);
    let job = {
        let mut st = s.lock().unwrap();
        if st.unauthorized {
            return StatusCode::UNAUTHORIZED.into_response();
        }
        st.nexts += 1;
        if st.next_not_found {
            return StatusCode::NOT_FOUND.into_response();
        }
        if let Some(to) = st.redirect_to.clone() {
            return (StatusCode::TEMPORARY_REDIRECT, [(header::LOCATION, to)]).into_response();
        }
        st.jobs.pop_front()
    };
    match job {
        Some(j) => Json(j).into_response(),
        None => {
            tokio::time::sleep(Duration::from_millis(50)).await;
            StatusCode::NO_CONTENT.into_response()
        }
    }
}

async fn result(
    State(s): State<Shared>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<Value>,
) -> StatusCode {
    seen(&s, &headers);
    s.lock().unwrap().results.push((id, body));
    StatusCode::NO_CONTENT
}

async fn anything(State(s): State<Shared>, headers: HeaderMap) -> StatusCode {
    seen(&s, &headers);
    StatusCode::NOT_FOUND
}

impl FakeApi {
    pub async fn start() -> FakeApi {
        let state: Shared = Arc::default();
        let app = Router::new()
            .route("/api/v1/agent/printers", put(report))
            .route("/api/v1/agent/jobs/next", get(next))
            .route("/api/v1/agent/jobs/{id}/result", post(result))
            .fallback(any(anything))
            .with_state(state.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        FakeApi { url, state }
    }

    pub fn push(&self, job: Value) {
        self.state.lock().unwrap().jobs.push_back(job);
    }

    /// The first `n` results, waiting up to twenty seconds for them.
    pub async fn results(&self, n: usize) -> Vec<(String, Value)> {
        for _ in 0..400 {
            let r = self.state.lock().unwrap().results.clone();
            if r.len() >= n {
                return r;
            }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
        panic!(
            "{n} results did not arrive: {:?}",
            self.state.lock().unwrap().results
        );
    }
}

/// A job as `GET /agent/jobs/next` answers it.
pub fn job(
    id: uuid::Uuid,
    queue: &str,
    media: Value,
    source: &str,
    page_length_mm: f32,
    pdf: &[u8],
) -> Value {
    use base64::Engine;
    json!({
        "job_id": id,
        "queue": queue,
        "media": media,
        "media_source": source,
        "page_length_mm": page_length_mm,
        "pdf_base64": base64::engine::general_purpose::STANDARD.encode(pdf),
    })
}

pub fn roll62() -> Value {
    json!({ "width_mm": 62.0, "length_mm": null, "kind": "continuous" })
}
