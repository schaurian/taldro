//! The contract of receipt intake (#377), as a client reads it: the role and scope checks every
//! route makes, and what `GET /server` and the document promise.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn text_source() -> Value {
    json!({ "kind": "text", "text": "Baumarkt Kessler\nAkku-Bohrschrauber 129,00\nSumme 129,00 EUR" })
}

fn read_path(inv: Uuid) -> String {
    format!("/inventories/{inv}/ai/receipt")
}

fn receipts_path(inv: Uuid) -> String {
    format!("/inventories/{inv}/receipts")
}

fn document_path(inv: Uuid, id: Uuid) -> String {
    format!("/inventories/{inv}/receipts/{id}/document")
}

/// Only an editor reads a receipt.
/// Mutation (MC1): `Member<Viewer>` in `read_receipt` -> the viewer reaches the handler and gets
/// the provider's answer, and `expect(StatusCode::FORBIDDEN)` fails.
#[sqlx::test]
async fn a_viewer_cannot_read_a_receipt(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    let e = app
        .post(
            &read_path(owner.inventory_id),
            &viewer.token,
            json!({ "source": text_source() }),
        )
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(e.code(), "forbidden");
}

/// Only an editor opens a stored document: it is kept unredacted (D6).
/// Mutation (MC2): `Member<Viewer>` in `receipt_document` -> the viewer gets a 404 for the
/// unknown id, and `expect(StatusCode::FORBIDDEN)` fails. (`receipts::a_viewer_gets_403_even_
/// with_the_url` is the same rule with a real document.)
#[sqlx::test]
async fn a_viewer_cannot_open_a_document(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    let e = app
        .get(
            &document_path(owner.inventory_id, Uuid::now_v7()),
            &viewer.token,
        )
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(e.code(), "forbidden");
}

/// A member of another inventory is told nothing, on every receipt route.
#[sqlx::test]
async fn a_stranger_gets_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "editor").await;
    let inv = owner.inventory_id;
    let id = Uuid::now_v7();
    let t = &stranger.token;
    for res in [
        app.post(&read_path(inv), t, json!({ "source": text_source() }))
            .await,
        app.post(&receipts_path(inv), t, json!({ "source": text_source() }))
            .await,
        app.get(&format!("{}/{id}", receipts_path(inv)), t).await,
        app.get(&document_path(inv, id), t).await,
        app.delete(&format!("{}/{id}", receipts_path(inv)), t).await,
    ] {
        res.expect(StatusCode::NOT_FOUND);
    }
}

/// A server with a provider reads receipts; the inputs are R0's verdict. Items without a purchase
/// carry `purchase: null`, inventories the default 24 months.
#[sqlx::test]
async fn server_says_receipts(pool: PgPool) {
    let app = App::with_ai(pool);
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["drafts"], json!(true), "the provider is on");
    assert_eq!(info["ai"]["receipts"], json!(true));
    assert_eq!(
        info["ai"]["receipt_inputs"],
        json!({ "photo": "off", "pdf": true, "text": true, "max_lines": 40 })
    );

    let s = bootstrap(&app).await;
    let id = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrer" })).await;
    let got = app
        .get(
            &format!("/inventories/{}/items/{id}", s.inventory_id),
            &s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(got.as_object().unwrap().contains_key("purchase"));
    assert_eq!(got["purchase"], Value::Null);
    let inv = app
        .get(&format!("/inventories/{}", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(inv["default_warranty_months"], json!(24));
}

/// Without a provider there is nothing to read with.
#[sqlx::test]
async fn no_provider_no_receipts(pool: PgPool) {
    let app = App::new(pool);
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["receipts"], json!(false));
}

/// What the clients generate from, read off the running document.
#[sqlx::test]
async fn the_document_publishes_the_contract(pool: PgPool) {
    let app = App::new(pool);
    let doc: Value = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let paths = &doc["paths"];
    for (path, method) in [
        ("/api/v1/inventories/{inv}/ai/receipt", "post"),
        ("/api/v1/inventories/{inv}/receipts", "post"),
        ("/api/v1/inventories/{inv}/receipts/{id}", "get"),
        ("/api/v1/inventories/{inv}/receipts/{id}", "delete"),
        ("/api/v1/inventories/{inv}/receipts/{id}/document", "get"),
    ] {
        let op = &paths[path][method];
        assert!(op.is_object(), "{method} {path} is not in the document");
        assert!(
            op["responses"]["501"].is_null(),
            "{method} {path} still documents a 501"
        );
        assert!(
            op["responses"]["403"].is_object(),
            "{method} {path} documents no 403"
        );
    }
    let read = &paths["/api/v1/inventories/{inv}/ai/receipt"]["post"];
    let answer = read["responses"]["200"]["content"]["application/json"]["schema"]["$ref"]
        .as_str()
        .unwrap_or_default();
    assert!(answer.ends_with("/ReceiptAnswer"), "{answer}");

    let schemas = &doc["components"]["schemas"];
    for (schema, field) in [
        ("ReceiptAnswer", "lines"),
        ("ReceiptAnswer", "totals_agree"),
        ("ReceiptLine", "target"),
        ("ReceiptLine", "attach_default"),
        ("ReceiptLine", "duplicate"),
        ("Purchase", "receipt_url"),
        ("PurchaseWrite", "receipt_id"),
        ("Receipt", "document_url"),
        ("ReceiptInputs", "max_lines"),
        ("ItemDto", "purchase"),
        ("CreateItem", "purchase"),
        ("UpdateItem", "purchase"),
        ("InventorySummary", "default_warranty_months"),
        ("InventoryWrite", "default_warranty_months"),
        ("AiInfo", "receipts"),
        ("AiInfo", "receipt_inputs"),
    ] {
        assert!(
            schemas[schema]["properties"][field].is_object(),
            "{schema} has no {field}"
        );
    }
    // One object tagged by `kind`, not a `oneOf`: the Kotlin generator cannot send a `oneOf`.
    let source = &schemas["ReceiptSource"];
    assert_eq!(
        source["properties"]["kind"]["enum"],
        json!(["image", "pdf", "text"])
    );
    for field in ["base64", "mime", "text"] {
        assert!(
            source["properties"][field].is_object(),
            "ReceiptSource has no {field}"
        );
    }
    assert_eq!(source["required"], json!(["kind"]));
}
