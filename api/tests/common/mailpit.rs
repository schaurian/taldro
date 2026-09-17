//! Reads mails back out of Mailpit, the SMTP sink `compose.yml` and `ci.yml` run beside Postgres.
//!
//! `MAILPIT_URL` is read through dotenvy so `.env` serves it the way it serves `DATABASE_URL`, and
//! a missing value is a panic, not a skip: a mail test that quietly passed without a sink would be
//! the required check that cannot go red.

use bytes::Bytes;
use http_body_util::{BodyExt, Empty};
use hyper_util::client::legacy::Client;
use hyper_util::client::legacy::connect::HttpConnector;
use hyper_util::rt::TokioExecutor;
use serde_json::Value;
use std::time::{Duration, Instant};

/// `MAILPIT_URL`, e.g. `http://127.0.0.1:8025`, without a trailing slash.
pub fn url() -> String {
    dotenvy::var("MAILPIT_URL")
        .expect("MAILPIT_URL must point at Mailpit's HTTP API (see .env.example)")
        .trim_end_matches('/')
        .to_owned()
}

/// `MAILPIT_SMTP` as `(host, port)`, e.g. `127.0.0.1:1025`.
pub fn smtp() -> (String, u16) {
    let raw = dotenvy::var("MAILPIT_SMTP")
        .expect("MAILPIT_SMTP must be host:port of Mailpit's SMTP listener (see .env.example)");
    let (host, port) = raw.rsplit_once(':').expect("MAILPIT_SMTP is host:port");
    (host.to_owned(), port.parse().expect("MAILPIT_SMTP port"))
}

pub async fn get_json(path_and_query: &str) -> Value {
    let client: Client<HttpConnector, Empty<Bytes>> =
        Client::builder(TokioExecutor::new()).build_http();
    let uri: http::Uri = format!("{}{path_and_query}", url()).parse().expect("uri");
    let res = client.get(uri).await.expect("mailpit answered");
    assert!(
        res.status().is_success(),
        "mailpit answered {}",
        res.status()
    );
    let body = res.into_body().collect().await.expect("body").to_bytes();
    serde_json::from_slice(&body).unwrap_or_else(|e| panic!("mailpit sent no json ({e})"))
}

/// The newest message addressed to `to`, waiting up to ten seconds for it to arrive.
///
/// The search is by the whole address, so every test that reads a mail addresses it to an address
/// of its own (a UUID local part does it); Mailpit is shared by every test in the run.
pub async fn wait_for_mail_to(to: &str) -> Value {
    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        let found = get_json(&format!("/api/v1/search?query=to:%22{to}%22")).await;
        if let Some(first) = found["messages"].as_array().and_then(|m| m.first()) {
            let id = first["ID"].as_str().expect("a message ID");
            return get_json(&format!("/api/v1/message/{id}")).await;
        }
        assert!(
            Instant::now() < deadline,
            "no mail to {to} reached Mailpit within 10 s"
        );
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
}
