//! Stored receipts (#377, receipt plan Task 10): store, read, fetch the document, delete, and the
//! hourly sweep of the ones no purchase came to point at.

use crate::common;

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn pdf_bytes() -> Vec<u8> {
    std::fs::read(concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/tests/fixtures/receipts/invoice-de.pdf"
    ))
    .unwrap()
}

const TEXT: &str = "Baumarkt Kessler\nAkku-Bohrschrauber 129,00\nSumme 129,00 EUR";

async fn store(app: &App, s: &Session, inv: Uuid, source: Value) -> Value {
    app.post(
        &format!("/inventories/{inv}/receipts"),
        &s.token,
        json!({ "source": source, "shop": "Baumarkt Kessler", "purchased_on": "2026-09-30",
                "currency": "EUR", "total_minor": 12900 }),
    )
    .await
    .expect(StatusCode::CREATED)
    .json()
}

async fn receipts(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from receipts")
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn age(pool: &PgPool, id: &str, hours: i32) {
    sqlx::query(
        "update receipts set created_at = now() - make_interval(hours => $2) where id = $1",
    )
    .bind(Uuid::parse_str(id).unwrap())
    .bind(hours)
    .execute(pool)
    .await
    .unwrap();
}

fn uri(r: &Value) -> String {
    r["document_url"]
        .as_str()
        .unwrap()
        .strip_prefix("/api/v1")
        .unwrap()
        .to_owned()
}

#[sqlx::test]
async fn store_read_and_fetch_each_kind(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    let pdf = pdf_bytes();
    let r = store(
        &app,
        &s,
        inv,
        json!({ "kind": "pdf", "base64": STANDARD.encode(&pdf) }),
    )
    .await;
    assert_eq!(r["document_kind"], json!("pdf"));
    assert_eq!(r["mime"], json!("application/pdf"));
    assert_eq!(r["size"], json!(pdf.len()));
    assert_eq!(r["shop"], json!("Baumarkt Kessler"));
    assert_eq!(r["purchased_on"], json!("2026-09-30"));
    assert_eq!(r["total_minor"], json!(12900));
    let got = app
        .get(
            &format!("/inventories/{inv}/receipts/{}", r["id"].as_str().unwrap()),
            &s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got, r);
    let doc = app.get(&uri(&r), &s.token).await.expect(StatusCode::OK);
    assert_eq!(
        doc.body.as_ref(),
        pdf.as_slice(),
        "the PDF comes back byte for byte"
    );

    let r = store(&app, &s, inv, json!({ "kind": "text", "text": TEXT })).await;
    assert_eq!(r["mime"], json!("text/plain"));
    let doc = app.get(&uri(&r), &s.token).await.expect(StatusCode::OK);
    assert_eq!(doc.body.as_ref(), TEXT.as_bytes());
    assert_eq!(doc.headers["content-type"], "text/plain; charset=utf-8");

    let r = store(
        &app,
        &s,
        inv,
        json!({ "kind": "image", "base64": png_base64() }),
    )
    .await;
    assert_eq!(r["mime"], json!("image/png"), "PNG stays PNG");
    let doc = app.get(&uri(&r), &s.token).await.expect(StatusCode::OK);
    let img = taldro::image::load_from_memory(&doc.body).expect("the stored image decodes");
    assert_eq!((img.width(), img.height()), (4, 2));
}

#[sqlx::test]
async fn bad_documents_are_refused_and_nothing_is_kept(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let path = format!("/inventories/{}/receipts", s.inventory_id);
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "source": { "kind": "pdf", "base64": STANDARD.encode(b"not a pdf at all") } }),
        )
        .await
        .expect(StatusCode::UNSUPPORTED_MEDIA_TYPE);
    assert_eq!(res.code(), "unsupported_media_type");
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "source": { "kind": "text", "text": "   " } }),
        )
        .await;
    expect_field(&res, "source.text");
    let long = "x".repeat(20_001);
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "source": { "kind": "text", "text": long } }),
        )
        .await;
    expect_field(&res, "source.text");
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "source": { "kind": "text", "text": TEXT }, "currency": "Euro" }),
        )
        .await;
    expect_field(&res, "currency");
    assert_eq!(receipts(&pool).await, 0);
}

#[sqlx::test]
async fn the_document_is_sandboxed(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = store(
        &app,
        &s,
        s.inventory_id,
        json!({ "kind": "text", "text": TEXT }),
    )
    .await;
    let doc = app.get(&uri(&r), &s.token).await.expect(StatusCode::OK);
    assert_eq!(doc.headers["content-security-policy"], "sandbox");
    assert_eq!(doc.headers["x-content-type-options"], "nosniff");
    assert_eq!(doc.headers["cache-control"], "private, max-age=300");
    assert_eq!(doc.headers["content-disposition"], "inline");
}

#[sqlx::test]
async fn a_pdf_downloads(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = store(
        &app,
        &s,
        s.inventory_id,
        json!({ "kind": "pdf", "base64": STANDARD.encode(pdf_bytes()) }),
    )
    .await;
    let doc = app.get(&uri(&r), &s.token).await.expect(StatusCode::OK);
    assert_eq!(doc.headers["content-type"], "application/pdf");
    assert_eq!(
        doc.headers["content-disposition"],
        "attachment; filename=\"receipt-2026-09-30.pdf\""
    );
}

/// A viewer sees the `receipt_url` on an item an editor gave a receipt -- and the URL answers 403.
/// Mutation (MA2, MUST-RUN): `Member<Viewer>` in `receipt_document` -> the viewer gets the bytes,
/// and `expect(StatusCode::FORBIDDEN)` fails. Decisive: the extractor is the only check.
#[sqlx::test]
async fn a_viewer_gets_403_even_with_the_url(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let r = store(&app, &owner, inv, json!({ "kind": "text", "text": TEXT })).await;
    let id = create_item(
        &app,
        &owner,
        inv,
        json!({ "name": "Bohrer", "purchase": { "receipt_id": r["id"] } }),
    )
    .await;
    let seen = app
        .get(&format!("/inventories/{inv}/items/{id}"), &viewer.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let url = seen["purchase"]["receipt_url"].as_str().unwrap();
    let res = app
        .get(url.strip_prefix("/api/v1").unwrap(), &viewer.token)
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    app.get(
        &format!("/inventories/{inv}/receipts/{}", r["id"].as_str().unwrap()),
        &viewer.token,
    )
    .await
    .expect(StatusCode::FORBIDDEN);
}

#[sqlx::test]
async fn delete_keeps_the_purchase_fields(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let r = store(&app, &s, inv, json!({ "kind": "text", "text": TEXT })).await;
    let rid = r["id"].as_str().unwrap();
    let id = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrer", "purchase": { "price_minor": 12900, "currency": "EUR",
                                                "receipt_id": rid } }),
    )
    .await;
    app.delete(&format!("/inventories/{inv}/receipts/{rid}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let got = app
        .get(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["purchase"]["price_minor"], json!(12900));
    assert_eq!(got["purchase"]["receipt_id"], Value::Null);
    assert_eq!(got["purchase"]["receipt_url"], Value::Null);
    app.get(&uri(&r), &s.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    app.delete(&format!("/inventories/{inv}/receipts/{rid}"), &s.token)
        .await
        .expect(StatusCode::NOT_FOUND);
}

/// An editor of another inventory, holding this receipt's id, learns nothing: every route is 404.
#[sqlx::test]
async fn another_inventory_cannot_read_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = store(
        &app,
        &s,
        s.inventory_id,
        json!({ "kind": "text", "text": TEXT }),
    )
    .await;
    let rid = r["id"].as_str().unwrap();
    let other = create_inventory(&app, &s, "Garage").await;
    // The caller's own inventory, the other one's receipt id.
    app.get(&format!("/inventories/{other}/receipts/{rid}"), &s.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    app.get(
        &format!("/inventories/{other}/receipts/{rid}/document"),
        &s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    app.delete(&format!("/inventories/{other}/receipts/{rid}"), &s.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    assert_eq!(receipts(&pool).await, 1);
}

#[sqlx::test]
async fn the_sweep_deletes_an_unreferenced_receipt_after_a_day(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = store(
        &app,
        &s,
        s.inventory_id,
        json!({ "kind": "text", "text": TEXT }),
    )
    .await;
    age(&pool, r["id"].as_str().unwrap(), 25).await;
    assert_eq!(
        taldro::receipts::sweep::delete_unreferenced(&pool)
            .await
            .unwrap(),
        1
    );
    assert_eq!(receipts(&pool).await, 0);
}

/// Mutation (MA3, MUST-RUN): drop the `not exists (…item_purchases…)` clause -> both 25-hour-old
/// receipts go, and the "kept" assertion fails. Decisive: the clause is the only thing telling the
/// two rows of the same age apart.
#[sqlx::test]
async fn the_sweep_keeps_a_referenced_receipt(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let kept = store(&app, &s, inv, json!({ "kind": "text", "text": TEXT })).await;
    let gone = store(&app, &s, inv, json!({ "kind": "text", "text": TEXT })).await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrer", "purchase": { "receipt_id": kept["id"] } }),
    )
    .await;
    age(&pool, kept["id"].as_str().unwrap(), 25).await;
    age(&pool, gone["id"].as_str().unwrap(), 25).await;
    assert_eq!(
        taldro::receipts::sweep::delete_unreferenced(&pool)
            .await
            .unwrap(),
        1
    );
    let left: Vec<Uuid> = sqlx::query_scalar("select id from receipts")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(
        left,
        vec![Uuid::parse_str(kept["id"].as_str().unwrap()).unwrap()],
        "the referenced receipt is kept"
    );
}

#[sqlx::test]
async fn the_sweep_keeps_a_fresh_unreferenced_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = store(
        &app,
        &s,
        s.inventory_id,
        json!({ "kind": "text", "text": TEXT }),
    )
    .await;
    age(&pool, r["id"].as_str().unwrap(), 23).await;
    assert_eq!(
        taldro::receipts::sweep::delete_unreferenced(&pool)
            .await
            .unwrap(),
        0
    );
    assert_eq!(receipts(&pool).await, 1);
}
