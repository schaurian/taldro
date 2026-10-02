//! The contract of `POST /inventories/{inv}/duplicates` (#378, P1), as a client reads it: who may
//! ask, that the 501 window is open, and what the document promises.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/duplicates")
}

fn body() -> serde_json::Value {
    json!({ "probes": [{ "name": "Bohrmaschine" }] })
}

/// The window is open: an editor with a valid body passes every extractor and is told the route
/// is not implemented yet -- the answer both clients read as "no hint".
#[sqlx::test]
async fn the_501_window_is_open(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let e = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::NOT_IMPLEMENTED)
        .json();
    assert_eq!(e["error"]["code"], json!("not_implemented"));
}

/// Only an editor creates, so only an editor is told what is already here.
/// Mutation (MC1, MUST-RUN): `Member<Viewer>` in `find_duplicates` -> the viewer reaches the
/// handler and gets the 501, and `expect(StatusCode::FORBIDDEN)` fails. Decisive because the 501
/// comes after the extractor: only the role turns it into a 403.
#[sqlx::test]
async fn a_viewer_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    let e = app
        .post(&path(owner.inventory_id), &viewer.token, body())
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["code"], json!("forbidden"));
}

/// A member of another inventory is told nothing: the 404 every inventory route gives.
#[sqlx::test]
async fn a_stranger_gets_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "editor").await;
    app.post(&path(owner.inventory_id), &stranger.token, body())
        .await
        .expect(StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn no_token_is_401(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    app.post_anon(&path(s.inventory_id), body())
        .await
        .expect(StatusCode::UNAUTHORIZED);
}

/// What the clients generate from, read off the running document.
/// Mutation: drop `add_offer` from `DuplicateMatch` -> the field loop fails naming it.
#[sqlx::test]
async fn the_document_publishes_the_route_and_its_answer(pool: PgPool) {
    let app = App::new(pool);
    let doc: serde_json::Value = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let route = &doc["paths"]["/api/v1/inventories/{inv}/duplicates"]["post"];
    assert!(route.is_object(), "the route is not in the document");
    for status in ["200", "400", "401", "403", "404", "413", "422", "501"] {
        assert!(
            route["responses"][status].is_object(),
            "no {status} documented"
        );
    }
    let request_ref = route["requestBody"]["content"]["application/json"]["schema"]["$ref"]
        .as_str()
        .unwrap_or_default();
    assert!(request_ref.ends_with("/DuplicateRequest"), "{request_ref}");
    let answer_ref = route["responses"]["200"]["content"]["application/json"]["schema"]["$ref"]
        .as_str()
        .unwrap_or_default();
    assert!(answer_ref.ends_with("/DuplicateAnswer"), "{answer_ref}");

    let schemas = &doc["components"]["schemas"];
    assert!(schemas["DuplicateRequest"]["properties"]["probes"].is_object());
    assert!(schemas["DuplicateAnswer"]["properties"]["results"].is_object());
    assert!(schemas["DuplicateResult"]["properties"]["matches"].is_object());
    // `item` is flattened, so the match is an `allOf` of `ItemDto` and its own fields.
    let m = serde_json::to_string(&schemas["DuplicateMatch"]).unwrap();
    let item = serde_json::to_string(&schemas["ItemDto"]).unwrap();
    for field in ["path", "signal", "add_offer"] {
        assert!(
            m.contains(&format!("\"{field}\"")),
            "DuplicateMatch has no {field}: {m}"
        );
    }
    for field in ["id", "name"] {
        assert!(
            m.contains(&format!("\"{field}\""))
                || (m.contains("ItemDto") && item.contains(&format!("\"{field}\""))),
            "DuplicateMatch has no {field}: {m}"
        );
    }
    // No score on the wire.
    assert!(
        !m.contains("score"),
        "DuplicateMatch publishes a score: {m}"
    );
}
