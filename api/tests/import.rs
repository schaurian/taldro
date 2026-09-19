//! `POST /inventories/import`: the contract, then the importer.
//!
//! The archive under test is always one this API produced, built by calling
//! `export::archive::write` into a `Vec<u8>`, because an importer that only accepts archives a
//! test hand-rolled is an importer that does not accept exports.

mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;

/// The path the timeout layer keys its long deadline on has to be the path the router serves and
/// the document publishes. Three statements, one string: a rename that moves two of them and not
/// the third would give the import a 30 s deadline in silence.
#[sqlx::test]
async fn the_import_path_constant_is_the_route_the_document_publishes(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        doc["paths"]
            .as_object()
            .expect("paths is an object")
            .contains_key("/api/v1/inventories/import"),
        "the document has to publish the import path"
    );
    assert_eq!(
        taldro::inventories::import::IMPORT_PATH,
        "/api/v1/inventories/import"
    );
    // And the router really serves it: a 404 here would mean the constant names nothing.
    let s = bootstrap(&app).await;
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", vec![])
        .await;
    assert_ne!(
        res.status,
        StatusCode::NOT_FOUND,
        "the router must serve the import path"
    );
}

/// `import` is a literal segment beside `{inv}`, and matchit prefers the static one -- so the two
/// coexist, which is the thing worth proving: registering the literal must not cost
/// `GET /inventories/{inv}` a single id. A `GET` of the literal string reaches the import route
/// and not `get_inventory`, so it is the method-not-allowed fallback's 404 `not_found` rather
/// than the 400 a non-UUID `{inv}` gives; either way no inventory is shadowed.
#[sqlx::test]
async fn the_literal_import_segment_does_not_shadow_an_inventory_id(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app.get("/inventories/import", &s.token).await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a GET of the literal segment is the wrong-method fallback, not a route conflict"
    );
    let inv = s.inventory_id;
    let res = app.get(&format!("/inventories/{inv}"), &s.token).await;
    res.expect(StatusCode::OK);
}

/// Until the importer lands, the published route answers the same 501 `search` and `ai/ask`
/// answered while they were published and unbuilt -- one behaviour for the three, so a client's
/// "this server does not do that yet" branch needs no special case for import.
#[sqlx::test]
async fn the_published_route_answers_not_implemented_until_the_importer_lands(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            b"PK\x05\x06".to_vec(),
        )
        .await
        .expect(StatusCode::NOT_IMPLEMENTED);
    assert_eq!(res.json()["error"]["code"], "not_implemented");
}

/// The body is bytes, and the document has to say so. `format: binary` is what openapi-typescript
/// and openapi-generator read as "a file, not a document", and what makes the fuzzer send
/// arbitrary bytes at this operation rather than a JSON array of numbers -- which is exactly the
/// hostile input this module exists to survive. utoipa renders a `Vec<u8>` as an array of
/// integers, so this is a line that a refactor can lose in silence and only a regenerated client
/// would show.
#[sqlx::test]
async fn the_request_body_is_declared_as_binary_zip(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let content = &doc["paths"]["/api/v1/inventories/import"]["post"]["requestBody"]["content"];
    assert_eq!(
        content.as_object().map(|c| c.keys().collect::<Vec<_>>()),
        Some(vec![&"application/zip".to_string()]),
        "the archive is offered under one content type and it is the zip"
    );
    let schema = &content["application/zip"]["schema"];
    assert_eq!(schema["type"], "string");
    assert_eq!(
        schema["format"], "binary",
        "a client generated from this must send bytes, not a JSON array of numbers"
    );
}
