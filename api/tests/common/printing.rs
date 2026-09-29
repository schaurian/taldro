//! Label printers: pairing an agent, reporting its queues and making a printer, the way an owner
//! and a real `taldro-print` do it (label printers plan, task 9).

use http::StatusCode;
use serde_json::{Value, json};
use uuid::Uuid;

use super::{App, Resp, Session};

pub const QUEUE: &str = "QL700";

pub fn roll62() -> Value {
    json!({ "width_mm": 62.0, "length_mm": null, "kind": "continuous" })
}

pub fn die(w: f32, l: f32) -> Value {
    json!({ "width_mm": w, "length_mm": l, "kind": "die_cut" })
}

pub struct Rig {
    pub agent_id: Uuid,
    pub credential: String,
    pub printer_id: Uuid,
}

pub async fn pairing_code(app: &App, owner: &Session, inv: Uuid) -> String {
    app.post(
        &format!("/inventories/{inv}/printers/pairings"),
        &owner.token,
        json!({}),
    )
    .await
    .expect(StatusCode::CREATED)
    .json()["code"]
        .as_str()
        .unwrap()
        .to_owned()
}

pub async fn pair(app: &App, owner: &Session, inv: Uuid, agent_name: &str) -> (Uuid, String) {
    let code = pairing_code(app, owner, inv).await;
    let body = app
        .post_anon(
            "/agent/pair",
            json!({ "code": code, "agent_name": agent_name, "version": "0.18.0" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    (
        body["agent_id"].as_str().unwrap().parse().unwrap(),
        body["credential"].as_str().unwrap().to_owned(),
    )
}

pub async fn report(app: &App, credential: &str, queues: Value) -> Resp {
    app.req(
        "PUT",
        "/api/v1/agent/printers",
        Some(credential),
        Some(json!({ "queues": queues })),
    )
    .await
}

pub async fn use_queue(app: &App, owner: &Session, inv: Uuid, agent_id: Uuid, queue: &str) -> Uuid {
    app.post(
        &format!("/inventories/{inv}/printers"),
        &owner.token,
        json!({ "agent_id": agent_id, "queue": queue }),
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

/// An agent paired to `inv` with one queue, `QL700`, 62 mm continuous read from the printer, and
/// a printer made from it -- the inventory's default if it is its first.
pub async fn rig(app: &App, owner: &Session, inv: Uuid) -> Rig {
    let (agent_id, credential) = pair(app, owner, inv, "pi").await;
    report(
        app,
        &credential,
        json!([{ "queue": QUEUE, "make_model": "Brother QL-700", "media": roll62(), "media_source": "printer" }]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let printer_id = use_queue(app, owner, inv, agent_id, QUEUE).await;
    Rig {
        agent_id,
        credential,
        printer_id,
    }
}

pub async fn next(app: &App, credential: &str, wait: u32) -> Resp {
    app.req(
        "GET",
        &format!("/api/v1/agent/jobs/next?wait={wait}"),
        Some(credential),
        None,
    )
    .await
}

pub async fn result(app: &App, credential: &str, job: &str, body: Value) -> Resp {
    app.req(
        "POST",
        &format!("/api/v1/agent/jobs/{job}/result"),
        Some(credential),
        Some(body),
    )
    .await
}
