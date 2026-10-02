//! The contract of `POST /inventories/{inv}/placement` (#374), as a client reads it: who may ask,
//! that the 501 window is closed, and what the document promises.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/placement")
}

fn body() -> serde_json::Value {
    json!({ "name": "HDMI cable" })
}

/// The window is closed: an editor gets an answer. P5 took the `501` out of the document too
/// (Decided question 13); `the_document_publishes_the_route_and_its_answer` says so.
#[sqlx::test]
async fn the_501_window_is_closed(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let got = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        got.as_object()
            .expect("an object")
            .contains_key("suggestion")
    );
}

/// Only an editor creates, so only an editor is told where a new item goes: the answer names the
/// inventory's boxes, and the only use of it is a create a viewer may not make.
/// Mutation (MP1, MUST-RUN): `Member<Viewer>` in `suggest_placement` -> the viewer reaches the
/// handler and gets a 200, and `expect(StatusCode::FORBIDDEN)` fails.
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
/// Mutation: take `CurrentUser` instead of `Member<Editor>` -> this gets a 200 and fails.
#[sqlx::test]
async fn a_stranger_is_told_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "editor").await;
    app.post(&path(owner.inventory_id), &stranger.token, body())
        .await
        .expect(StatusCode::NOT_FOUND);
}

/// An inventory at its item limit is still told where a new item would go: the route reads and
/// writes nothing, so the item-limit guard classes it an `Exit` and the refusal stays on the
/// create. Asserted on the 200 and its `suggestion`, which only the handler answers, so the guard
/// let it through.
/// Mutation: `Class::Exit` -> `Class::Create` for `/placement` in `plan::guard::ROUTES` -> this
/// gets a 403 `plan_items_exceeded` where the 200 is expected.
#[sqlx::test]
async fn a_full_inventory_is_still_answered(pool: PgPool) {
    let mut config = Config::for_tests();
    config.free_items = 1;
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(&app, &s, inv, json!({ "name": "Kerzen" })).await;

    // The limit is real: a second item is refused.
    let refused = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Bohrmaschine" }),
        )
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(
        refused["error"]["details"]["reason"],
        json!("plan_items_exceeded")
    );

    let got = app
        .post(&path(inv), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        got.as_object()
            .expect("an object")
            .contains_key("suggestion")
    );
}

/// What the clients generate from, read off the running document rather than the file, because
/// `mise run api:openapi` writes the file from these very annotations.
/// Mutation: drop `of` from `Placement` -> the field loop fails naming it.
#[sqlx::test]
async fn the_document_publishes_the_route_and_its_answer(pool: PgPool) {
    let app = App::new(pool);
    let doc: serde_json::Value = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let route = &doc["paths"]["/api/v1/inventories/{inv}/placement"]["post"];
    assert!(route.is_object(), "the route is not in the document");
    for status in ["200", "400", "401", "403", "404", "413"] {
        assert!(
            route["responses"][status].is_object(),
            "no {status} documented"
        );
    }
    // Both client lanes have merged (Decided question 13): the window is closed in the document too.
    // Mutation: put the 501 line back in the annotation -> this fails.
    assert!(
        route["responses"]["501"].is_null(),
        "the document still promises a 501"
    );
    let schemas = &doc["components"]["schemas"];
    for (schema, fields) in [
        (
            "PlacementRequest",
            &["name", "description", "properties"][..],
        ),
        ("PlacementAnswer", &["suggestion"][..]),
        ("Placement", &["rule", "place", "likes", "of"][..]),
        ("PlacementBox", &["id", "name", "number", "path"][..]),
    ] {
        for field in fields {
            assert!(
                schemas[schema]["properties"][*field].is_object(),
                "{schema} has no {field}"
            );
        }
    }
    assert_eq!(
        schemas["PlacementRule"]["enum"],
        json!(["likes", "top", "newest"])
    );
}
