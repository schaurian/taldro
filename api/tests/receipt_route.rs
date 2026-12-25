//! `POST /inventories/{inv}/ai/receipt` (#377, receipt plan Task 11): one AI action per document,
//! every refusal before the reservation free, and nothing stored but the ledger row.

use crate::common;

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::receipt::{ReceiptInputs, ReceiptPhotoMode, ReceiptSource, check_source};
use taldro::config::Config;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/ai/receipt")
}

fn text() -> Value {
    json!({ "source": { "kind": "text",
                        "text": "Baumarkt Kessler\nAkku-Bohrschrauber 129,00\nSumme 129,00 EUR" } })
}

fn fixture(name: &str) -> String {
    STANDARD.encode(
        std::fs::read(format!(
            "{}/tests/fixtures/receipts/{name}",
            env!("CARGO_MANIFEST_DIR")
        ))
        .unwrap(),
    )
}

async fn usage_rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
        .fetch_one(pool)
        .await
        .unwrap()
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar::<_, i64>(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// Mutation (MA6): `Kind::Draft` in `read_receipt` -> the row's kind is `draft`.
#[sqlx::test]
async fn one_receipt_row_per_call(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let answer = app
        .post(&path(s.inventory_id), &s.token, text())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(answer["actions"], json!(1));
    let rows: Vec<(String, String)> = sqlx::query_as("select kind, outcome from ai_usage")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(rows, vec![("receipt".to_owned(), "ok".to_owned())]);
    assert_eq!(app.ai().calls(), 1);
    assert_eq!(app.ai().last_schema_name(), Some("receipt"));
}

/// A scan has no text: 422 `receipt_no_text`, and not an action spent.
/// Mutation (MA4, MUST-RUN): move `ledger::reserve` above `prepare_source` -> the reservation is
/// written first, and the zero-rows assertion fails.
#[sqlx::test]
async fn a_scanned_pdf_spends_nothing(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post(
            &path(s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "pdf", "base64": fixture("scan.pdf") } }),
        )
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.code(), "receipt_no_text");
    assert_eq!(
        usage_rows(&pool).await,
        0,
        "a refusal before reserve spends nothing"
    );
    assert_eq!(app.ai().calls(), 0);
}

/// An account that never allowed AI is refused before its PDF is opened: parsing a hostile
/// document is work it must not be able to make the server do.
/// Mutation (MUST-RUN, privacy/DoS): drop the `consent::require` before `prepare_source` -> the
/// scan is parsed and answered 422 `receipt_no_text`, not 403.
#[sqlx::test]
async fn consent_is_asked_before_the_pdf_is_opened(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap_without_ai_consent(&app).await;
    let res = app
        .post(
            &path(s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "pdf", "base64": fixture("scan.pdf") } }),
        )
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        json!("ai_consent_required")
    );
    assert_eq!(usage_rows(&pool).await, 0);
}

/// A PDF with a text layer is read from its text: no photo goes out.
#[sqlx::test]
async fn a_text_pdf_is_read_from_its_text(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.post(
        &path(s.inventory_id),
        &s.token,
        json!({ "source": { "kind": "pdf", "base64": fixture("invoice-de.pdf") } }),
    )
    .await
    .expect(StatusCode::OK);
    assert!(app.ai().last_photo().is_none());
    assert!(app.ai().last_prompt().unwrap().contains("<<<DOCUMENT"));
}

/// Mutation (MA5, MUST-RUN): insert the source into `receipts` after `settle` -> the receipts
/// count moves and the equality fails.
#[sqlx::test]
async fn reading_stores_nothing(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let item = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrer" })).await;
    let tables = ["receipts", "items", "item_purchases"];
    let mut before = Vec::new();
    for t in tables {
        before.push(count(&pool, t).await);
    }
    let mut body = text();
    body["item_id"] = json!(item);
    app.post(&path(s.inventory_id), &s.token, body)
        .await
        .expect(StatusCode::OK);
    let mut after = Vec::new();
    for t in tables {
        after.push(count(&pool, t).await);
    }
    assert_eq!(before, after, "{tables:?}");
    assert_eq!(
        usage_rows(&pool).await,
        1,
        "the ledger row and nothing else"
    );
}

#[sqlx::test]
async fn foreign_item_or_parent_is_404(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "Garage").await;
    let foreign = create_item(&app, &s, other, json!({ "name": "Fremd" })).await;
    for field in ["item_id", "parent_id"] {
        let mut body = text();
        body[field] = json!(foreign);
        let res = app
            .post(&path(s.inventory_id), &s.token, body)
            .await
            .expect(StatusCode::NOT_FOUND);
        assert_eq!(res.code(), "not_found", "{field}");
    }
    assert_eq!(usage_rows(&pool).await, 0);
}

#[sqlx::test]
async fn a_viewer_is_403_and_free(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let viewer = direct_member(&pool, s.inventory_id, "viewer@example.com", "viewer").await;
    let res = app
        .post(&path(s.inventory_id), &viewer.token, text())
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    assert_eq!(usage_rows(&pool).await, 0);
    assert_eq!(app.ai().calls(), 0);
}

#[sqlx::test]
async fn the_limiter_refuses_free(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").drafts_per_min = 1;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    app.post(&path(s.inventory_id), &s.token, text())
        .await
        .expect(StatusCode::OK);
    let res = app
        .post(&path(s.inventory_id), &s.token, text())
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS);
    assert_eq!(res.code(), "rate_limited");
    assert_eq!(usage_rows(&pool).await, 1);
}

/// A photo does not ship on this server (R0's verdict), so it is refused before anything is spent.
#[sqlx::test]
async fn a_source_that_does_not_ship_is_refused_free(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let res = app
        .post(
            &path(s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "image", "base64": png_base64() } }),
        )
        .await;
    expect_field_message(&res, "source", "is not read on this server");
    let res = app
        .post(
            &path(s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "text", "text": " \n " } }),
        )
        .await;
    expect_field(&res, "source.text");
    assert_eq!(usage_rows(&pool).await, 0);
}

#[sqlx::test]
async fn a_provider_failure_is_502_and_settled(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().fail_upstream("the model said no", None);
    let res = app
        .post(&path(s.inventory_id), &s.token, text())
        .await
        .expect(StatusCode::BAD_GATEWAY);
    assert_eq!(res.code(), "bad_gateway");
    // Mutation: the old "did not answer with a draft" message -> this fails.
    assert!(!res.text().contains("draft"), "{}", res.text());
    let (kind, outcome): (String, String) = sqlx::query_as("select kind, outcome from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(kind, "receipt");
    assert_ne!(outcome, "reserved", "the row is settled, not left reserved");
}

/// The fake's German receipt: the masked card number is gone from the name, the two item lines
/// are ticked with their warranties, the food and the deposit are not offered, the totals agree.
#[sqlx::test]
async fn the_fake_receipt_is_scrubbed_and_ticked(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let a = app
        .post(&path(s.inventory_id), &s.token, text())
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(!a.to_string().contains("4711"), "{a}");
    assert_eq!(a["document"], json!("receipt"));
    assert_eq!(a["shop"], json!("Baumarkt Kessler"));
    assert_eq!(a["purchased_on"], json!("2026-09-30"));
    assert_eq!(a["currency"], json!("EUR"));
    assert_eq!(a["total_minor"], json!(16448));
    assert_eq!(a["totals_agree"], json!(true));
    assert_eq!(a["more"], json!(false));
    let lines = a["lines"].as_array().unwrap();
    let by = |name: &str| {
        lines
            .iter()
            .find(|l| l["name"] == json!(name))
            .unwrap_or_else(|| panic!("no line {name}: {a}"))
            .clone()
    };
    let drill = by("Akku-Bohrschrauber");
    assert_eq!(drill["ticked"], json!(true));
    assert_eq!(drill["line_total_minor"], json!(12900));
    assert_eq!(
        drill["warranty"],
        json!({ "until": "2029-09-30", "source": "document" })
    );
    let rule = by("Zollstock");
    assert_eq!(rule["ticked"], json!(true));
    assert_eq!(rule["unit_price_minor"], json!(999));
    assert_eq!(
        rule["warranty"],
        json!({ "until": "2028-09-30", "source": "default" })
    );
    for food in ["Brezel", "Pfand"] {
        let l = by(food);
        assert_eq!(l["offered"], json!(false), "{food}");
        assert_eq!(l["ticked"], json!(false), "{food}");
    }
    assert!(lines.iter().all(|l| l["target"] == json!(false)));
}

/// Opened from an item: the one offered line is that item -- ticked and attached by default.
#[sqlx::test]
async fn opened_from_an_item_targets_it(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let item = create_item(&app, &s, s.inventory_id, json!({ "name": "Kaffeemühle" })).await;
    app.ai().set_body(
        r#"{"document":"invoice","shop":"Kessler","purchased_on":"2026-09-01","currency":"EUR",
            "total":"89,00","lines":[
              {"name":"Kaffeemühle","brand":null,"model":null,"quantity":1,"line_total":"79,00",
               "kind":"item","warranty_months":null},
              {"name":"Versand","brand":null,"model":null,"quantity":1,"line_total":"10,00",
               "kind":"fee","warranty_months":null}],"more":false}"#,
    );
    let mut body = text();
    body["item_id"] = json!(item);
    let a = app
        .post(&path(s.inventory_id), &s.token, body)
        .await
        .expect(StatusCode::OK)
        .json();
    let lines = a["lines"].as_array().unwrap();
    assert_eq!(lines[0]["target"], json!(true));
    assert_eq!(lines[0]["ticked"], json!(true));
    assert_eq!(lines[0]["attach_default"], json!(true));
    assert_eq!(lines[1]["target"], json!(false));
    assert_eq!(lines[1]["attach_default"], json!(false));
}

/// Header mode (the spec's fallback): a photo is read only from an item.
#[test]
fn header_mode_needs_an_item() {
    let header = ReceiptInputs {
        photo: ReceiptPhotoMode::Header,
        pdf: false,
        text: true,
        max_lines: 40,
    };
    let photo: ReceiptSource =
        serde_json::from_value(json!({ "kind": "image", "base64": "AA==" })).unwrap();
    let pdf: ReceiptSource =
        serde_json::from_value(json!({ "kind": "pdf", "base64": "AA==" })).unwrap();
    let names = |r: Result<(), taldro::error::AppError>| match r {
        Err(taldro::error::AppError::Validation(f)) => f
            .into_iter()
            .map(|e| (e.field, e.message))
            .collect::<Vec<_>>(),
        other => panic!("expected a 422, got {other:?}"),
    };
    assert_eq!(
        names(check_source(header, &photo, None)),
        vec![(
            "item_id".to_owned(),
            "is required for a photo on this server".to_owned()
        )]
    );
    assert!(check_source(header, &photo, Some(Uuid::now_v7())).is_ok());
    assert_eq!(
        names(check_source(header, &pdf, None)),
        vec![("source".to_owned(), "is not read on this server".to_owned())]
    );
}
