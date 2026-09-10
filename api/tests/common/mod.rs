#![allow(dead_code)]

use axum::Router;
use axum::body::Body;
use bytes::Bytes;
use http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::Value;
use sqlx::PgPool;
use std::sync::Arc;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;
use uuid::Uuid;

pub struct App {
    pub router: Router,
}

impl App {
    pub fn new(pool: PgPool) -> App {
        App {
            router: router(AppState {
                pool,
                config: Arc::new(Config::for_tests()),
            }),
        }
    }

    pub async fn req(
        &self,
        method: &str,
        full_path: &str,
        token: Option<&str>,
        body: Option<Value>,
    ) -> Resp {
        let mut builder = Request::builder()
            .method(Method::from_bytes(method.as_bytes()).unwrap())
            .uri(full_path);
        if let Some(t) = token {
            builder = builder.header("authorization", format!("Bearer {t}"));
        }
        let request = match body {
            Some(v) => builder
                .header("content-type", "application/json")
                .body(Body::from(serde_json::to_vec(&v).unwrap()))
                .unwrap(),
            None => builder.body(Body::empty()).unwrap(),
        };
        let res = self.router.clone().oneshot(request).await.unwrap();
        let status = res.status();
        let headers = res.headers().clone();
        let body = res.into_body().collect().await.unwrap().to_bytes();
        Resp {
            status,
            headers,
            body,
        }
    }

    pub async fn get(&self, path: &str, token: &str) -> Resp {
        self.req("GET", &format!("/api/v1{path}"), Some(token), None)
            .await
    }
    pub async fn post(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
    pub async fn post_anon(&self, path: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), None, Some(body))
            .await
    }
    pub async fn patch(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("PATCH", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
    pub async fn delete(&self, path: &str, token: &str) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), None)
            .await
    }
    pub async fn delete_with(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
}

pub struct Resp {
    pub status: StatusCode,
    pub headers: HeaderMap,
    pub body: Bytes,
}

impl Resp {
    pub fn json(&self) -> Value {
        serde_json::from_slice(&self.body)
            .unwrap_or_else(|e| panic!("not json ({e}): {}", self.text()))
    }
    /// The error code. Panics with the whole body when the response is not an error document,
    /// so an unexpected success shows what actually came back.
    pub fn code(&self) -> String {
        match self.json()["error"]["code"].as_str() {
            Some(code) => code.to_owned(),
            None => panic!("not an error document: {}", self.text()),
        }
    }
    pub fn text(&self) -> String {
        String::from_utf8_lossy(&self.body).into_owned()
    }
    pub fn id(&self) -> Uuid {
        Uuid::parse_str(self.json()["id"].as_str().expect("id")).expect("uuid")
    }
    /// Panics with the body if the status differs, so failures show the error document.
    pub fn expect(self, status: StatusCode) -> Resp {
        assert_eq!(self.status, status, "body: {}", self.text());
        self
    }
}

pub struct Session {
    pub token: String,
    pub user_id: Uuid,
    pub inventory_id: Uuid,
}

/// Registers the first user. The instance must be empty; the user becomes owner of `Home`.
pub async fn bootstrap(app: &App) -> Session {
    let res = app
        .post_anon(
            "/auth/register",
            serde_json::json!({
                "email": "owner@example.com",
                "password": "correct horse",
                "display_name": "Owner",
                "token_name": "test"
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    let body = res.json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
    }
}
