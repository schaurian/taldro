//! The four agent routes. The credential goes into `Authorization` on requests to the paired API
//! and nowhere else: redirects are never followed (plan, question 33) and it is never logged.

use std::time::Duration;

use reqwest::redirect::Policy;
use reqwest::{Method, RequestBuilder, StatusCode};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::media::{Media, Source};

#[derive(Debug, Deserialize)]
pub struct PairResponse {
    pub agent_id: Uuid,
    pub credential: String,
    pub inventory_name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct QueueReport {
    pub queue: String,
    pub make_model: Option<String>,
    pub media: Option<Media>,
    pub media_source: Option<Source>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct AgentJob {
    pub job_id: Uuid,
    pub queue: String,
    pub media: Media,
    pub media_source: Source,
    pub page_length_mm: f32,
    pub pdf_base64: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ResultState {
    Printed,
    Failed,
    MediaChanged,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct JobResult {
    pub state: ResultState,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reason: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub media: Option<Media>,
}

#[derive(Debug, thiserror::Error)]
pub enum ApiError {
    #[error("the server refused this agent's credential")]
    Unauthorized,
    #[error("the server does not know that job")]
    NotFound,
    #[error("the server answered {0}")]
    Status(u16),
    #[error("the server could not be reached: {0}")]
    Net(#[from] reqwest::Error),
}

pub struct Api {
    http: reqwest::Client,
    base: String,
    credential: Option<String>,
}

impl Api {
    pub fn new(base: &str, credential: Option<String>) -> anyhow::Result<Api> {
        let http = reqwest::Client::builder()
            .redirect(Policy::none())
            .connect_timeout(Duration::from_secs(10))
            .user_agent(format!("taldro-print/{}", crate::VERSION))
            .build()?;
        Ok(Api {
            http,
            base: base.trim_end_matches('/').to_owned(),
            credential,
        })
    }

    fn req(&self, method: Method, path: &str) -> RequestBuilder {
        let r = self.http.request(method, format!("{}{path}", self.base));
        match &self.credential {
            Some(c) => r.bearer_auth(c),
            None => r,
        }
    }

    async fn send(r: RequestBuilder) -> Result<reqwest::Response, ApiError> {
        let res = r.send().await?;
        match res.status() {
            StatusCode::UNAUTHORIZED => Err(ApiError::Unauthorized),
            StatusCode::NOT_FOUND => Err(ApiError::NotFound),
            s if s.is_success() => Ok(res),
            s => Err(ApiError::Status(s.as_u16())),
        }
    }

    pub async fn pair(&self, code: &str, agent_name: &str) -> Result<PairResponse, ApiError> {
        let body = serde_json::json!({ "code": code, "agent_name": agent_name, "version": crate::VERSION });
        let res = Self::send(
            self.req(Method::POST, "/api/v1/agent/pair")
                .json(&body)
                .timeout(Duration::from_secs(30)),
        )
        .await?;
        Ok(res.json().await?)
    }

    pub async fn report(&self, queues: &[QueueReport]) -> Result<(), ApiError> {
        let body = serde_json::json!({ "queues": queues });
        Self::send(
            self.req(Method::PUT, "/api/v1/agent/printers")
                .json(&body)
                .timeout(Duration::from_secs(30)),
        )
        .await?;
        Ok(())
    }

    /// Held by the server up to `wait` seconds; `None` when no job came.
    pub async fn next(&self, wait: u32) -> Result<Option<AgentJob>, ApiError> {
        let res = Self::send(
            self.req(Method::GET, &format!("/api/v1/agent/jobs/next?wait={wait}"))
                .timeout(Duration::from_secs(u64::from(wait) + 20)),
        )
        .await?;
        if res.status() == StatusCode::NO_CONTENT {
            return Ok(None);
        }
        Ok(Some(res.json().await?))
    }

    pub async fn result(&self, job: Uuid, r: &JobResult) -> Result<(), ApiError> {
        Self::send(
            self.req(Method::POST, &format!("/api/v1/agent/jobs/{job}/result"))
                .json(r)
                .timeout(Duration::from_secs(30)),
        )
        .await?;
        Ok(())
    }
}
