//! The insurance report (`GET /inventories/{inv}/report`, spec 2026-12-25-insurance-report):
//! grouping, totals, scope and permissions over HTTP, and a PDF whose text reads back.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

/// Every record of a CSV body, quotes undone (RFC 4180: `""` is a quote inside a quoted cell).
fn records(body: &str) -> Vec<Vec<String>> {
    let body = body.trim_start_matches('\u{feff}');
    let mut out = Vec::new();
    let (mut rec, mut cell) = (Vec::new(), String::new());
    let (mut quoted, mut chars) = (false, body.chars().peekable());
    while let Some(c) = chars.next() {
        match (quoted, c) {
            (true, '"') if chars.peek() == Some(&'"') => {
                chars.next();
                cell.push('"');
            }
            (true, '"') => quoted = false,
            (true, c) => cell.push(c),
            (false, '"') => quoted = true,
            (false, ',') => rec.push(std::mem::take(&mut cell)),
            (false, '\r') => {}
            (false, '\n') => {
                rec.push(std::mem::take(&mut cell));
                out.push(std::mem::take(&mut rec));
            }
            (false, c) => cell.push(c),
        }
    }
    if !cell.is_empty() || !rec.is_empty() {
        rec.push(cell);
        out.push(rec);
    }
    out
}

/// The CSV's data rows: every record after the header row.
fn csv_rows(body: &str) -> Vec<Vec<String>> {
    let all = records(body);
    assert_eq!(all[0][0], "Insurance report", "{body}");
    let header = all
        .iter()
        .position(|r| r.len() > 2 && r[0] == "Room" && r[2] == "Name")
        .unwrap_or_else(|| panic!("no header in {body}"));
    all[header + 1..].to_vec()
}

fn named<'a>(rows: &'a [Vec<String>], name: &str) -> &'a Vec<String> {
    rows.iter()
        .find(|r| r[2] == name)
        .unwrap_or_else(|| panic!("no row {name} in {rows:?}"))
}

async fn item(app: &App, s: &Session, body: Value) -> Uuid {
    create_item(app, s, s.inventory_id, body).await
}

/// Kitchen › Shelf › Mixer (2 × 129.00 EUR, receipt), Kitchen › Lamp (50.00 USD),
/// Kitchen › Old (trashed), Bike (loose). Returns (kitchen, shelf, receipt-holding mixer).
async fn seed(app: &App, s: &Session) -> (Uuid, Uuid, Uuid) {
    let receipt = app
        .post(
            &format!("/inventories/{}/receipts", s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "text", "text": "Laden\nMixer 2x 129,00" } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json()["id"]
        .as_str()
        .unwrap()
        .to_owned();
    let kitchen = item(app, s, json!({ "name": "Kitchen" })).await;
    let shelf = item(app, s, json!({ "name": "Shelf", "parent_id": kitchen })).await;
    let mixer = item(
        app,
        s,
        json!({ "name": "Mixer", "parent_id": shelf, "quantity": 2,
                "properties": { "make": "Other", "Brand": "Bosch", "serial number": "SN-1",
                                "Modell": "  ", "Typ": "MUM5", "colour": "white" },
                "purchase": { "price_minor": 12900, "currency": "EUR", "purchased_on": "2024-03-15",
                              "receipt_id": receipt } }),
    )
    .await;
    item(
        app,
        s,
        json!({ "name": "Lamp", "parent_id": kitchen,
                "purchase": { "price_minor": 5000, "currency": "USD" } }),
    )
    .await;
    let old = item(
        app,
        s,
        json!({ "name": "Old", "parent_id": kitchen,
                "purchase": { "price_minor": 99999, "currency": "EUR" } }),
    )
    .await;
    app.delete(
        &format!("/inventories/{}/items/{old}", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    item(app, s, json!({ "name": "Bike" })).await;
    let gone = item(app, s, json!({ "name": "Gone" })).await;
    app.delete(
        &format!("/inventories/{}/items/{gone}", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    (kitchen, shelf, mixer)
}

async fn csv(app: &App, token: &str, inv: Uuid, query: &str) -> Resp {
    app.get(
        &format!("/inventories/{inv}/report?format=csv{query}"),
        token,
    )
    .await
}

/// Mutation (MR7, must-run): drop `and deleted_at is null` from the recursive member of
/// `report::rows` -> "Old" is a row and the Kitchen EUR total reads 1257.99.
/// Mutation (MR11): drop `and deleted_at is null` from the anchor -> the trashed top-level "Gone"
/// is a row. Brand, model and serial are picked in SQL: the first alias with a value wins
/// (`Brand` before `make`), an empty one is skipped (`Modell` -> `Typ`).
/// Mutation (MR3, must-run): value without `* quantity` -> 129.00 instead of 258.00.
#[sqlx::test]
async fn the_csv_groups_by_room_and_totals_per_currency(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    seed(&app, &s).await;
    let res = csv(&app, &s.token, s.inventory_id, "")
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.headers["content-type"], "text/csv; charset=utf-8");
    assert!(
        res.headers["content-disposition"]
            .to_str()
            .unwrap()
            .contains("-insurance-")
    );
    let rows = csv_rows(&res.text());
    assert!(
        rows.iter().all(|r| r[2] != "Old"),
        "a trashed item is not in the report"
    );
    assert!(
        rows.iter().all(|r| r[2] != "Gone"),
        "a trashed top-level item is not in the report"
    );
    assert!(
        rows.iter().all(|r| r[2] != "Shelf"),
        "a box without a purchase is a place"
    );
    let mixer = named(&rows, "Mixer");
    assert_eq!(mixer[0], "Kitchen");
    assert_eq!(mixer[1], "Shelf");
    assert_eq!(mixer[4], "Bosch");
    assert_eq!(mixer[5], "MUM5");
    assert_eq!(mixer[6], "SN-1");
    assert_eq!(mixer[7], "2");
    assert_eq!(mixer[8], "2024-03-15");
    assert_eq!(mixer[10], "129.00");
    assert_eq!(mixer[12], "258.00");
    assert_eq!(mixer[14], "yes");
    assert_eq!(named(&rows, "Lamp")[14], "no");
    assert_eq!(named(&rows, "Bike")[0], "Not in a room");
    let totals: Vec<[&str; 4]> = rows
        .iter()
        .filter(|r| r[2].contains("otal ("))
        .map(|r| [r[0].as_str(), r[2].as_str(), r[11].as_str(), r[12].as_str()])
        .collect();
    assert_eq!(
        totals,
        [
            ["Kitchen", "Total (2 items; 0 not valued)", "EUR", "258.00"],
            ["Kitchen", "Total (2 items; 0 not valued)", "USD", "50.00"],
            ["Not in a room", "Total (1 items; 1 not valued)", "", ""],
            ["", "Report total (3 items; 1 not valued)", "EUR", "258.00"],
            ["", "Report total (3 items; 1 not valued)", "USD", "50.00"],
        ]
    );
}

/// Mutation (MR8, must-run): `receipts_visible = true` for every role -> the viewer's Mixer
/// reads `yes`. A viewer still gets every other column.
#[sqlx::test]
async fn a_viewer_gets_the_report_without_receipts(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    seed(&app, &s).await;
    let viewer = direct_member(&pool, s.inventory_id, "viewer@example.com", "viewer").await;
    let rows = csv_rows(
        &csv(&app, &viewer.token, s.inventory_id, "")
            .await
            .expect(StatusCode::OK)
            .text(),
    );
    let mixer = named(&rows, "Mixer");
    assert_eq!(mixer[14], "not shown");
    assert_eq!(mixer[12], "258.00");
    let editor = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    let rows = csv_rows(
        &csv(&app, &editor.token, s.inventory_id, "")
            .await
            .expect(StatusCode::OK)
            .text(),
    );
    assert_eq!(named(&rows, "Mixer")[14], "yes");
}

/// Mutation (MR9, must-run): the anchor `id = $2` widened to `parent_id is null` whatever `$2`
/// is -> the box report holds Lamp and Bike. Another inventory's box, a trashed box and a
/// non-member are 404s.
#[sqlx::test]
async fn a_box_scope_is_its_subtree_and_nothing_else(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let (kitchen, shelf, _) = seed(&app, &s).await;
    let res = csv(&app, &s.token, s.inventory_id, &format!("&box={shelf}"))
        .await
        .expect(StatusCode::OK);
    let text = res.text();
    assert_eq!(
        records(&text)[1][..2],
        ["Scope", "Kitchen › Shelf"],
        "{text}"
    );
    let rows = csv_rows(&text);
    let names: Vec<&str> = rows
        .iter()
        .filter(|r| !r[2].contains("otal"))
        .map(|r| r[2].as_str())
        .collect();
    assert_eq!(names, ["Mixer"]);

    let other = create_inventory(&app, &s, "Elsewhere").await;
    let foreign = create_item(&app, &s, other, json!({ "name": "Their box" })).await;
    let res = csv(&app, &s.token, s.inventory_id, &format!("&box={foreign}")).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);

    let stranger = direct_member(&pool, other, "stranger@example.com", "owner").await;
    let res = csv(&app, &stranger.token, s.inventory_id, "").await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    let res = app
        .get(
            &format!("/inventories/{}/report?format=pdf", s.inventory_id),
            &stranger.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);

    app.delete(
        &format!("/inventories/{}/items/{kitchen}", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let res = csv(&app, &s.token, s.inventory_id, &format!("&box={shelf}")).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "a trashed box");
    let res = app
        .get(
            &format!("/inventories/{}/report?format=xls", s.inventory_id),
            &s.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

/// The PDF is a PDF, carries the photo, and its text layer reads back with the totals.
#[sqlx::test]
async fn the_pdf_reads_back(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    seed(&app, &s).await;
    let kitchen_id = app
        .get(&format!("/inventories/{}/items", s.inventory_id), &s.token)
        .await
        .json()["items"]
        .as_array()
        .unwrap()
        .iter()
        .find(|i| i["name"] == "Kitchen")
        .unwrap()["id"]
        .as_str()
        .unwrap()
        .to_owned();
    app.post(
        &format!("/inventories/{}/items", s.inventory_id),
        &s.token,
        json!({ "name": "Größe Kamera", "parent_id": kitchen_id,
                "image": { "base64": jpeg_orientation6_base64(), "mime": "image/jpeg" } }),
    )
    .await
    .expect(StatusCode::CREATED);
    let res = app
        .get(&format!("/inventories/{}/report", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.headers["content-type"], "application/pdf");
    assert!(res.body.starts_with(b"%PDF-"));
    assert!(
        String::from_utf8_lossy(&res.body).contains("/DCTDecode"),
        "the thumbnail"
    );
    let text = pdf_extract::extract_text_from_mem(&res.body).expect("the PDF parses");
    for want in [
        "Home",
        "Kitchen",
        "Größe Kamera",
        "Mixer",
        "258.00 EUR",
        "50.00 USD",
        "Not in a room",
    ] {
        assert!(text.contains(want), "{want:?} not in {text:?}");
    }
    assert!(!text.contains("Old"), "a trashed item is not in the PDF");
}

/// H3: one report per member, inventory and format per ten seconds -- the other format is its
/// own turn, so "PDF, then CSV" works.
/// Mutation (MR19): drop the refusal in `Cooldowns::claim` -> the second CSV is a 200.
#[sqlx::test]
async fn a_second_report_of_the_same_format_waits(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    item(&app, &s, json!({ "name": "Bike" })).await;
    csv(&app, &s.token, s.inventory_id, "")
        .await
        .expect(StatusCode::OK);
    let again = csv(&app, &s.token, s.inventory_id, "").await;
    assert_eq!(
        again.status,
        StatusCode::TOO_MANY_REQUESTS,
        "{}",
        again.text()
    );
    assert_eq!(again.code(), "rate_limited");
    app.get(
        &format!("/inventories/{}/report?format=pdf", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::OK);
}

/// H3 / "PDF takes no slot": both formats hold an export slot, so a server whose slots are all
/// taken refuses both, and spends nobody's cooldown doing it.
/// Mutation (MR20): `Some(state.export_slots.take()?)` -> `state.export_slots.take().ok()` ->
/// both reports are built and the 503 assertions fail.
#[sqlx::test]
async fn a_busy_server_refuses_both_formats(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let held: Vec<_> = (0..taldro::inventories::export::SLOTS)
        .map(|_| app.state.export_slots.take().unwrap())
        .collect();
    for format in ["pdf", "csv"] {
        let res = app
            .get(
                &format!("/inventories/{}/report?format={format}", s.inventory_id),
                &s.token,
            )
            .await
            .expect(StatusCode::SERVICE_UNAVAILABLE);
        assert_eq!(res.json()["error"]["details"]["reason"], "export_busy");
    }
    drop(held);
    csv(&app, &s.token, s.inventory_id, "")
        .await
        .expect(StatusCode::OK);
}

/// M6: the slot is held until the body has been read, not only until the document is built: the
/// document stays in memory for as long as the client takes to read it.
/// Mutation (MR21): `_slot: slot` -> `_slot: None` (the permit dropped with the handler) -> the
/// slot is back before the body is read and the first assertion fails.
#[sqlx::test]
async fn the_slot_is_held_until_the_body_is_read(pool: PgPool) {
    use http_body_util::BodyExt as _;
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    item(&app, &s, json!({ "name": "Bike" })).await;
    let slots = taldro::inventories::export::SLOTS;
    let req = http::Request::get(format!(
        "/api/v1/inventories/{}/report?format=csv",
        s.inventory_id
    ))
    .header("authorization", format!("Bearer {}", s.token))
    .body(axum::body::Body::empty())
    .unwrap();
    let res = tower::ServiceExt::oneshot(app.router.clone(), req)
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(
        app.state.export_slots.available(),
        slots - 1,
        "held while unread"
    );
    let body = res.into_body().collect().await.unwrap().to_bytes();
    assert!(body.len() > 10);
    assert_eq!(app.state.export_slots.available(), slots, "back once read");
}

/// H3: a scope of more than `MAX_ROWS` items is cut there, and the report says so.
/// Mutation (MR22): `rows.truncate(MAX_ROWS)` removed -> 20 001 data rows and the count fails.
#[sqlx::test]
async fn a_huge_scope_is_cut_and_says_so(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let n = taldro::inventories::report::MAX_ROWS;
    sqlx::query(
        "insert into items (id, inventory_id, name)
         select gen_random_uuid(), $1, 'Ding ' || g from generate_series(1, $2) g",
    )
    .bind(s.inventory_id)
    .bind(i32::try_from(n + 1).unwrap())
    .execute(&pool)
    .await
    .unwrap();
    let text = csv(&app, &s.token, s.inventory_id, "")
        .await
        .expect(StatusCode::OK)
        .text();
    let all = records(&text);
    assert_eq!(all[2][0], "Note", "{:?}", &all[..3]);
    assert!(all[2][1].contains(&format!("more than {n} items")));
    let rows = csv_rows(&text);
    let items = rows.iter().filter(|r| !r[2].contains("otal (")).count();
    assert_eq!(items, n);
}

/// A coloured photo, so the sample's thumbnails are visible.
fn photo(seed: u8) -> String {
    use base64::Engine as _;
    let img = taldro::image::RgbImage::from_fn(120, 90, |x, y| {
        taldro::image::Rgb([
            seed.wrapping_mul(53).wrapping_add(x as u8),
            seed.wrapping_mul(97).wrapping_add(y as u8 * 2),
            160u8.wrapping_sub(seed.wrapping_mul(31)),
        ])
    });
    let mut buf = std::io::Cursor::new(Vec::new());
    img.write_to(&mut buf, taldro::image::ImageFormat::Jpeg)
        .unwrap();
    base64::engine::general_purpose::STANDARD.encode(buf.into_inner())
}

/// Not a check: renders a realistic report to `$TALDRO_REPORT_PDF_OUT` (and the CSV beside it)
/// so a person can look at it. `cargo nextest run --run-ignored only -E 'test(render_sample)'`.
#[sqlx::test]
#[ignore = "writes a sample report for a person to look at"]
async fn render_sample(pool: PgPool) {
    let Ok(out) = std::env::var("TALDRO_REPORT_PDF_OUT") else {
        return;
    };
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let mut n = 0u8;
    let rooms = [
        (
            "Küche",
            vec!["Kaffeevollautomat", "Standmixer", "Messerblock"],
        ),
        (
            "Wohnzimmer",
            vec!["Fernseher OLED 65\"", "Soundbar", "Plattenspieler", "Sofa"],
        ),
        (
            "Arbeitszimmer",
            vec!["Laptop", "Monitor 27\"", "Bürostuhl", "Drucker"],
        ),
        (
            "Keller",
            vec![
                "Akku-Bohrschrauber",
                "Schlagbohrmaschine",
                "Werkzeugkoffer",
                "Fahrrad-Montageständer",
            ],
        ),
    ];
    for (room, things) in rooms {
        let r = item(&app, &s, json!({ "name": room })).await;
        let shelf = item(
            &app,
            &s,
            json!({ "name": format!("Regal {room}"), "parent_id": r }),
        )
        .await;
        for (i, t) in things.iter().enumerate() {
            n += 1;
            let parent = if i % 2 == 0 { r } else { shelf };
            let currency = if n.is_multiple_of(5) { "USD" } else { "EUR" };
            let brand = ["Bosch", "Sony", "Makita", "Miele", "LG"][n as usize % 5];
            let quantity = 1 + i32::from(n % 3);
            let price = 1999 + i64::from(n) * 7319;
            let bought = format!("20{:02}-0{}-1{}", 18 + n % 7, 1 + n % 9, n % 9);
            let warranty = format!("20{:02}-0{}-1{}", 27 + n % 3, 1 + n % 9, n % 9);
            create_item(
                &app,
                &s,
                s.inventory_id,
                json!({ "name": t, "parent_id": parent, "quantity": quantity,
                        "properties": { "Brand": brand,
                                        "model": format!("M-{n}{n}0"), "Serial number": format!("SN-2024-{n:04}") },
                        "image": { "base64": photo(n), "mime": "image/jpeg" },
                        "purchase": { "price_minor": price, "currency": currency,
                                      "purchased_on": bought,
                                      "warranty_until": warranty,
                                      "warranty_source": "document" } }),
            )
            .await;
        }
        for k in 0..4 {
            item(&app, &s, json!({ "name": format!("Kleinkram {room} {k} mit einem sehr langen Namen, der nicht in die Spalte passt"), "parent_id": shelf })).await;
        }
    }
    item(&app, &s, json!({ "name": "E-Bike Größe L", "properties": { "Hersteller": "Riese & Müller", "Rahmennummer": "WRM123" },
                          "purchase": { "price_minor": 499900, "currency": "EUR", "purchased_on": "2023-05-02" } })).await;
    let pdf = app
        .get(&format!("/inventories/{}/report", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK);
    std::fs::write(&out, &pdf.body).unwrap();
    let csv = csv(&app, &s.token, s.inventory_id, "")
        .await
        .expect(StatusCode::OK);
    std::fs::write(format!("{out}.csv"), &csv.body).unwrap();
}
