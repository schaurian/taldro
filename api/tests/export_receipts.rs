//! Export and import of purchases and their receipts (#377, receipt plan Task 12, Decided
//! question 15): export version 2 carries each item's purchase and each referenced receipt once;
//! import takes versions 1 and 2, restores purchases without their receipt, and refuses a receipt
//! sent inside the archive.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

async fn export_archive(app: &App, s: &Session, inventory_id: Uuid) -> Vec<u8> {
    let pool = app.state.pool.clone();
    let head = taldro::inventories::export::model::head(&pool, inventory_id, s.user_id)
        .await
        .expect("the head reads");
    let mut buffer: Vec<u8> = Vec::new();
    taldro::inventories::export::archive::write(&mut buffer, pool, inventory_id, head)
        .await
        .expect("the archive writes");
    buffer
}

fn entries(archive: &[u8]) -> std::collections::BTreeMap<String, Vec<u8>> {
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(archive.to_vec())).expect("a zip");
    let mut out = std::collections::BTreeMap::new();
    for i in 0..zip.len() {
        let mut file = zip.by_index(i).unwrap();
        let mut bytes = Vec::new();
        std::io::Read::read_to_end(&mut file, &mut bytes).unwrap();
        out.insert(file.name().expect("a UTF-8 entry name").into_owned(), bytes);
    }
    out
}

/// A zip of these entries, in this order, written by the `zip` crate as the clients do.
fn zip_of(files: &[(&str, &[u8])]) -> Vec<u8> {
    use std::io::Write;
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        for (name, bytes) in files {
            w.start_file::<_, ()>(*name, zip::write::SimpleFileOptions::default())
                .unwrap();
            w.write_all(bytes).unwrap();
        }
        w.finish().unwrap();
    }
    out.into_inner()
}

fn manifest(archive: &[u8]) -> Value {
    serde_json::from_slice(&entries(archive)["inventory.json"]).unwrap()
}

async fn import(app: &App, s: &Session, manifest: &Value) -> Resp {
    let bytes = serde_json::to_vec(manifest).unwrap();
    app.post_bytes(
        "/inventories/import",
        &s.token,
        "application/zip",
        zip_of(&[("inventory.json", &bytes)]),
    )
    .await
}

async fn store_text(app: &App, s: &Session, text: &str) -> String {
    app.post(
        &format!("/inventories/{}/receipts", s.inventory_id),
        &s.token,
        json!({ "source": { "kind": "text", "text": text } }),
    )
    .await
    .expect(StatusCode::CREATED)
    .json()["id"]
        .as_str()
        .unwrap()
        .to_owned()
}

fn purchase(receipt: Option<&str>) -> Value {
    json!({ "price_minor": 12900, "currency": "EUR", "purchased_on": "2026-09-30",
            "shop": "Baumarkt Kessler", "warranty_until": "2028-09-30",
            "warranty_source": "document", "receipt_id": receipt })
}

/// Export, then import: every purchase comes back equal, without its receipt.
/// Mutation (MA8): skip `purchase` in `ExportItem::from` (always `None`) -> the imported item has
/// no purchase and the equality fails.
#[sqlx::test]
async fn purchases_round_trip(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let receipt = store_text(&app, &s, "Baumarkt Kessler\nBohrer 129,00").await;
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase(Some(&receipt)) }),
    )
    .await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Ohne" })).await;
    let doc = manifest(&export_archive(&app, &s, s.inventory_id).await);
    assert_eq!(doc["version"], json!(2));
    let made = import(&app, &s, &doc)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let inv = made["inventory"]["id"].as_str().unwrap();
    let items = app
        .get(&format!("/inventories/{inv}/items"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let by = |name: &str| {
        items["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|i| i["name"] == json!(name))
            .unwrap()["purchase"]
            .clone()
    };
    let mut expected = purchase(None);
    expected["receipt_url"] = Value::Null;
    assert_eq!(by("Bohrer"), expected);
    assert_eq!(by("Ohne"), Value::Null);
}

/// Two items pointing at one receipt: one `receipts/` entry, its bytes the stored ones, and both
/// purchases name it.
#[sqlx::test]
async fn the_archive_holds_each_receipt_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let text = "Baumarkt Kessler\nBohrer 129,00\nZollstock 9,99";
    let receipt = store_text(&app, &s, text).await;
    // An unreferenced receipt is not exported.
    store_text(&app, &s, "Nobody kept this").await;
    for name in ["Bohrer", "Zollstock"] {
        create_item(
            &app,
            &s,
            s.inventory_id,
            json!({ "name": name, "purchase": { "receipt_id": receipt } }),
        )
        .await;
    }
    let files = entries(&export_archive(&app, &s, s.inventory_id).await);
    let entry = format!("receipts/{receipt}.txt");
    let receipts: Vec<&String> = files
        .keys()
        .filter(|k| k.starts_with("receipts/"))
        .collect();
    assert_eq!(receipts, vec![&entry]);
    assert_eq!(files[&entry], text.as_bytes());
    let doc: Value = serde_json::from_slice(&files["inventory.json"]).unwrap();
    for item in doc["items"].as_array().unwrap() {
        assert_eq!(item["purchase"]["receipt"], json!(entry));
    }
}

#[sqlx::test]
async fn a_version_1_export_still_imports(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Alt" })).await;
    let mut doc = manifest(&export_archive(&app, &s, s.inventory_id).await);
    doc["version"] = json!(1);
    for item in doc["items"].as_array_mut().unwrap() {
        item.as_object_mut().unwrap().remove("purchase");
    }
    let made = import(&app, &s, &doc)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], json!(1));
}

/// A receipt inside the archive is refused with its own sentence, naming the entry.
#[sqlx::test]
async fn a_receipt_entry_in_the_body_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let doc = manifest(&export_archive(&app, &s, s.inventory_id).await);
    let name = format!("receipts/{}.pdf", Uuid::now_v7());
    let res = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            zip_of(&[
                ("inventory.json", &serde_json::to_vec(&doc).unwrap()),
                (&name, b"%PDF-1.4"),
            ]),
        )
        .await;
    expect_field_message(
        &res,
        &name,
        taldro::inventories::import::RECEIPTS_GO_SEPARATELY,
    );
}

/// A purchase the rules refuse names its item, and nothing is imported.
#[sqlx::test]
async fn a_bad_purchase_names_its_item(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase(None) }),
    )
    .await;
    let mut doc = manifest(&export_archive(&app, &s, s.inventory_id).await);
    doc["items"][0]["purchase"]["currency"] = Value::Null;
    let before: i64 = sqlx::query_scalar("select count(*) from inventories")
        .fetch_one(&pool)
        .await
        .unwrap();
    let res = import(&app, &s, &doc).await;
    expect_field_message(
        &res,
        "items[0].purchase.currency",
        "is required with a price",
    );
    let after: i64 = sqlx::query_scalar("select count(*) from inventories")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(before, after);
}

/// The route's export as `who`, with the inventory's cooldown cleared first so one test can export
/// once per role.
async fn export_as(app: &App, pool: &PgPool, inventory_id: Uuid, token: &str) -> Vec<u8> {
    sqlx::query("update inventories set last_export_at = null where id = $1")
        .bind(inventory_id)
        .execute(pool)
        .await
        .unwrap();
    app.get(&format!("/inventories/{inventory_id}/export"), token)
        .await
        .expect(StatusCode::OK)
        .body
        .to_vec()
}

/// An inventory with one item whose purchase points at a stored text receipt.
async fn seed_receipt(app: &App, s: &Session, text: &str) -> String {
    let receipt = store_text(app, s, text).await;
    create_item(
        app,
        s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": purchase(Some(&receipt)) }),
    )
    .await;
    receipt
}

/// **MUST-RUN (privacy, #575).** A viewer never reads a receipt document (receipt design D6), so a
/// viewer's export carries no `receipts/` entry, no receipt bytes anywhere, and a null
/// `purchase.receipt`, while every purchase field a viewer sees on the item stays.
/// Mutations: `receipts: true` in `model::head` -> a `receipts/` entry is present; drop
/// `head.receipts &&` from the receipt loop in `archive::write` -> the same; drop the nulling of
/// `purchase.receipt` in `archive::write` -> `purchase.receipt` names an entry.
#[sqlx::test]
async fn a_viewers_export_leaves_the_receipts_out(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let text = "Baumarkt Kessler\nTreuekarte QZXW-77\nBohrer 129,00";
    seed_receipt(&app, &s, text).await;
    let viewer = direct_member(&pool, s.inventory_id, "v@example.com", "viewer").await;

    let files = entries(&export_as(&app, &pool, s.inventory_id, &viewer.token).await);
    let receipts: Vec<&String> = files
        .keys()
        .filter(|k| k.starts_with("receipts/"))
        .collect();
    assert!(receipts.is_empty(), "a viewer's export holds {receipts:?}");
    for (name, bytes) in &files {
        assert!(
            !bytes.windows(4).any(|w| w == b"QZXW"),
            "{name} carries the receipt's text"
        );
    }
    let doc: Value = serde_json::from_slice(&files["inventory.json"]).unwrap();
    let mut expected = purchase(None);
    expected.as_object_mut().unwrap().remove("receipt_id");
    expected["receipt"] = Value::Null;
    assert_eq!(doc["items"][0]["purchase"], expected);
}

/// Editors and owners export the receipts as before.
/// Mutations: `receipts: false` in `model::head` -> no `receipts/` entry; `r > Role::Editor`
/// instead of `>=` -> the editor's export has none.
#[sqlx::test]
async fn editors_and_owners_export_the_receipts(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let text = "Baumarkt Kessler\nBohrer 129,00";
    let receipt = seed_receipt(&app, &s, text).await;
    let editor = direct_member(&pool, s.inventory_id, "e@example.com", "editor").await;
    let entry = format!("receipts/{receipt}.txt");

    for (who, token) in [("owner", &s.token), ("editor", &editor.token)] {
        let files = entries(&export_as(&app, &pool, s.inventory_id, token).await);
        assert_eq!(
            files.get(&entry).map(Vec::as_slice),
            Some(text.as_bytes()),
            "the {who}'s export"
        );
        let doc: Value = serde_json::from_slice(&files["inventory.json"]).unwrap();
        assert_eq!(
            doc["items"][0]["purchase"]["receipt"],
            json!(entry),
            "the {who}'s export"
        );
    }
}
