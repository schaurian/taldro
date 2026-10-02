//! The label printers contract (docs/superpowers/plans/2026-09-28-label-printers.md): every
//! printing route answers its role or credential check before anything else. PR P1 proved it
//! against 501 stubs; since PR P2 the same checks stand in front of the real handlers.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

/// Mutation (MC1): `m: Member<Viewer>` in `print_item` -> the viewer reaches the handler and gets
/// 409 `no_printer`, so the first assertion fails. Nothing else refuses a viewer on this route.
#[sqlx::test]
async fn a_viewer_cannot_print_and_an_editor_passes_the_role_check(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let path = format!("/inventories/{inv}/items/{item}/print");

    let res = app.post(&path, &viewer.token, json!({})).await;
    assert_eq!(
        res.status,
        StatusCode::FORBIDDEN,
        "a viewer never prints: {}",
        res.text()
    );
    let res = app.post(&path, &editor.token, json!({})).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "no_printer");
    let job = Uuid::now_v7();
    let res = app
        .delete(
            &format!("/inventories/{inv}/print-jobs/{job}"),
            &viewer.token,
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::FORBIDDEN,
        "cancelling is an editor's: {}",
        res.text()
    );
    let res = app
        .get(
            &format!("/inventories/{inv}/print-jobs/{job}"),
            &viewer.token,
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a member reads a job, and this one does not exist: {}",
        res.text()
    );
}

/// Mutation (MC3): `m: Member<Editor>` in `create_pairing` -> the editor gets a code (201).
#[sqlx::test]
async fn only_an_owner_sets_up_printers(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let id = Uuid::now_v7();
    // The owner's answer past the role check: a code, or 404 for the ids that name nothing.
    let owner_only: [(&str, String, Option<serde_json::Value>); 7] = [
        (
            "POST",
            format!("/inventories/{inv}/printers/pairings"),
            Some(json!({})),
        ),
        (
            "POST",
            format!("/inventories/{inv}/printers"),
            Some(json!({ "agent_id": id, "queue": "QL700" })),
        ),
        (
            "PATCH",
            format!("/inventories/{inv}/printers/{id}"),
            Some(json!({ "show_name": false })),
        ),
        ("DELETE", format!("/inventories/{inv}/printers/{id}"), None),
        (
            "DELETE",
            format!("/inventories/{inv}/printer-agents/{id}"),
            None,
        ),
        (
            "POST",
            format!("/inventories/{inv}/printers/{id}/test"),
            Some(json!({})),
        ),
        (
            "DELETE",
            format!("/inventories/{inv}/printers/{id}/jobs"),
            None,
        ),
    ];
    for (method, path, body) in owner_only {
        let full = format!("/api/v1{path}");
        let res = app
            .req(method, &full, Some(&editor.token), body.clone())
            .await;
        assert_eq!(
            res.status,
            StatusCode::FORBIDDEN,
            "{method} {path}: {}",
            res.text()
        );
        let res = app.req(method, &full, Some(&owner.token), body).await;
        let expected = if path.ends_with("/pairings") {
            StatusCode::CREATED
        } else {
            StatusCode::NOT_FOUND
        };
        assert_eq!(res.status, expected, "{method} {path}: {}", res.text());
    }
    let res = app
        .get(&format!("/inventories/{inv}/printers"), &editor.token)
        .await;
    assert_eq!(
        res.status,
        StatusCode::OK,
        "a member lists printers: {}",
        res.text()
    );
    let res = app
        .get(
            &format!("/inventories/{inv}/printers/{id}/jobs"),
            &editor.token,
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a member lists jobs, of a printer that does not exist: {}",
        res.text()
    );
}

/// Mutation (MC2): `return Ok(Agent { id: Uuid::nil(), inventory_id: Uuid::nil() });` first in
/// `Agent::from_request_parts` -> every agent route reaches its handler and answers something
/// other than 401.
/// No other layer guards these routes: they take no `CurrentUser`.
#[sqlx::test]
async fn agent_routes_refuse_every_credential_but_a_paired_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let forged = format!("tpa_{}", "A".repeat(43));
    let job = Uuid::now_v7();
    let routes: [(&str, String, Option<serde_json::Value>); 3] = [
        (
            "PUT",
            "/api/v1/agent/printers".to_owned(),
            Some(json!({ "queues": [] })),
        ),
        ("GET", "/api/v1/agent/jobs/next?wait=0".to_owned(), None),
        (
            "POST",
            format!("/api/v1/agent/jobs/{job}/result"),
            Some(json!({ "state": "printed" })),
        ),
    ];
    for (method, path, body) in routes {
        for token in [
            None,
            Some(owner.token.as_str()),
            Some(forged.as_str()),
            Some("tpa_"),
        ] {
            let res = app.req(method, &path, token, body.clone()).await;
            assert_eq!(
                res.status,
                StatusCode::UNAUTHORIZED,
                "{method} {path} with {token:?}: {}",
                res.text()
            );
        }
    }
}

/// A print agent's credential is never a user's: `CurrentUser` takes `tal_` tokens only.
#[sqlx::test]
async fn an_agent_credential_opens_no_user_route(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let forged = format!("tpa_{}", "A".repeat(43));
    let res = app
        .get(
            &format!("/inventories/{}/printers", owner.inventory_id),
            &forged,
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
}
