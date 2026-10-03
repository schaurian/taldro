//! The contract of receipt intake (#377, P1), as a client reads it: every new route answering 501
//! after its role check, purchases and the default warranty refused before anything is written,
//! and what `GET /server` and the document promise.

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

fn purchase() -> Value {
    json!({ "price_minor": 12900, "currency": "EUR", "purchased_on": "2026-09-30",
            "shop": "Baumarkt Kessler", "warranty_until": "2028-09-30",
            "warranty_source": "default", "receipt_id": null })
}

fn expect_501(res: Resp, what: &str) {
    assert_eq!(
        res.status,
        StatusCode::NOT_IMPLEMENTED,
        "{what}: {}",
        res.text()
    );
    assert_eq!(res.code(), "not_implemented", "{what}");
}

/// The core writes refuse the new fields with a 422 on the field rather than a 501, so the fuzz
/// job, which reads any 5xx on them as a crash, stays meaningful for the rest of their bodies.
fn expect_not_yet(res: Resp, field: &str, what: &str) {
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "{what}: {}",
        res.text()
    );
    expect_field_message(&res, field, "is not stored by this server yet");
}

/// Every receipt route answers an editor with 501, and every write carrying the new fields is
/// refused -- with nothing written: the item create made no item.
#[sqlx::test]
async fn the_501_window_is_open(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let id = Uuid::now_v7();
    let t = &editor.token;

    // Each `kind` with its field, as the flat schema publishes it, reaches the handler.
    for source in [
        text_source(),
        json!({ "kind": "pdf", "base64": "JVBERi0xLjQ=" }),
        json!({ "kind": "image", "base64": png_base64(), "mime": "image/png" }),
    ] {
        expect_501(
            app.post(
                &read_path(inv),
                t,
                json!({ "source": source, "item_id": null }),
            )
            .await,
            "ai/receipt",
        );
    }
    expect_501(
        app.post(&receipts_path(inv), t, json!({ "source": text_source() }))
            .await,
        "POST receipts",
    );
    expect_501(
        app.get(&format!("{}/{id}", receipts_path(inv)), t).await,
        "GET receipt",
    );
    expect_501(app.get(&document_path(inv, id), t).await, "GET document");
    expect_501(
        app.delete(&format!("{}/{id}", receipts_path(inv)), t).await,
        "DELETE receipt",
    );

    let items = format!("/inventories/{inv}/items");
    expect_not_yet(
        app.post(
            &items,
            t,
            json!({ "name": "Bohrer", "purchase": purchase() }),
        )
        .await,
        "purchase",
        "item create with a purchase",
    );
    let page = app.get(&items, t).await.expect(StatusCode::OK).json();
    assert_eq!(page["items"], json!([]), "the create wrote an item");

    expect_not_yet(
        app.patch(
            &format!("/inventories/{inv}"),
            &owner.token,
            json!({ "name": "Renamed", "default_warranty_months": 36 }),
        )
        .await,
        "default_warranty_months",
        "inventory PATCH with a default warranty",
    );
    let after = app
        .get(&format!("/inventories/{inv}"), &owner.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        after["name"],
        json!("Home"),
        "the PATCH renamed the inventory"
    );
    expect_not_yet(
        app.post(
            "/inventories",
            &owner.token,
            json!({ "name": "Garage", "default_warranty_months": 12 }),
        )
        .await,
        "default_warranty_months",
        "inventory create with a default warranty",
    );
}

/// Only an editor reads a receipt.
/// Mutation (MC1, MUST-RUN): `Member<Viewer>` in `read_receipt` -> the viewer reaches the handler
/// and gets the 501, and `expect(StatusCode::FORBIDDEN)` fails. Decisive because the 501 comes
/// after the extractor: only the role makes it a 403.
#[sqlx::test]
async fn a_viewer_cannot_read_a_receipt(pool: PgPool) {
    let app = App::new(pool.clone());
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
/// Mutation (MC2, MUST-RUN): `Member<Viewer>` in `receipt_document` -> the viewer gets the 501,
/// and `expect(StatusCode::FORBIDDEN)` fails.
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

/// In the contract window a purchase writes nothing, and nothing else in the same body is written.
/// Mutation (MC3, MUST-RUN): delete the `purchase` guard in `update_item` -> the handler ignores
/// `purchase`, answers 200 and writes the name, and the 422 assertion fails. (Moving the guard
/// after the update would not be decisive: the refusal rolls the transaction back.)
#[sqlx::test]
async fn a_patch_with_a_purchase_changes_nothing_yet(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let id = create_item(&app, &s, s.inventory_id, json!({ "name": "Alt" })).await;
    let item = format!("/inventories/{}/items/{id}", s.inventory_id);
    let res = app
        .patch(
            &item,
            &s.token,
            json!({ "name": "Neu", "purchase": purchase() }),
        )
        .await;
    expect_not_yet(res, "purchase", "PATCH with a purchase");
    let res = app
        .patch(&item, &s.token, json!({ "name": "Neu", "purchase": null }))
        .await;
    expect_not_yet(res, "purchase", "PATCH with a null purchase");
    let got = app.get(&item, &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(got["name"], json!("Alt"));
    assert_eq!(got["purchase"], Value::Null);
    // A PATCH without the field is untouched by the window.
    let ok = app
        .patch(&item, &s.token, json!({ "name": "Neu" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(ok["name"], json!("Neu"));
}

/// No client may offer receipts until the route answers; the inputs are R0's verdict. Items carry
/// `purchase: null`, inventories the default 24 months.
#[sqlx::test]
async fn server_says_no_receipts_yet(pool: PgPool) {
    let app = App::with_ai(pool);
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["drafts"], json!(true), "the provider is on");
    assert_eq!(info["ai"]["receipts"], json!(false));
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
            op["responses"]["501"].is_object(),
            "{method} {path} documents no 501"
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
