mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::inventories::export;

#[sqlx::test]
async fn the_cooldown_admits_one_claim_and_then_says_how_long_is_left(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    export::claim(&app.state.pool, s.inventory_id, export::COOLDOWN_SECONDS)
        .await
        .expect("the first claim is always free");

    let err = export::claim(&app.state.pool, s.inventory_id, export::COOLDOWN_SECONDS)
        .await
        .expect_err("the second claim inside the cooldown is refused");
    match err {
        taldro::error::AppError::RateLimited {
            retry_after_seconds,
        } => {
            // Never 0: a `Retry-After: 0` reads as "now" and turns the cooldown into a hot loop.
            assert!(
                (1..=60).contains(&retry_after_seconds),
                "retry_after_seconds was {retry_after_seconds}"
            );
        }
        other => panic!("expected RateLimited, got {other:?}"),
    }

    // Another inventory is another cooldown: the rule is per inventory, not per user.
    let other = create_inventory(&app, &s, "Garage").await;
    export::claim(&app.state.pool, other, export::COOLDOWN_SECONDS)
        .await
        .expect("a different inventory has its own slot");

    // A cooldown that has run out lets the next export through.
    export::claim(&app.state.pool, s.inventory_id, 0.0)
        .await
        .expect("a zero cooldown never refuses");
}

/// The seeded shelf every export test reads: a box, a child inside it, a trashed item, an item
/// with a photo, and one retired number (an item purged out of the trash while the inventory
/// keeps its number, which is the default `reuse_numbers = false`).
async fn seed_shelf(app: &App, s: &Session) -> (uuid::Uuid, uuid::Uuid, String) {
    let inv = s.inventory_id;
    let box_a = create_item(app, s, inv, json!({ "name": "Box A" })).await;
    create_item(
        app,
        s,
        inv,
        json!({ "name": "Inside A", "parent_id": box_a, "tags": ["blue"] }),
    )
    .await;
    let trashed = create_item(app, s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let with_photo = create_item(
        app,
        s,
        inv,
        json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    let doomed = create_item(app, s, inv, json!({ "name": "Doomed" })).await;
    let retired = app
        .get(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()["number"]
        .as_str()
        .expect("the inventory numbers automatically")
        .to_owned();
    app.delete(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    (box_a, with_photo, retired)
}

#[sqlx::test]
async fn the_readers_page_over_items_numbers_and_images(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let (_box_a, with_photo, retired) = seed_shelf(&app, &s).await;
    let p = &app.state.pool;

    let head = export::model::head(p, s.inventory_id, s.user_id)
        .await
        .unwrap();
    assert_eq!(head.exported_by, "Owner");
    assert_eq!(head.inventory.name, "Home");
    assert_eq!(head.members.len(), 1);

    let items = export::model::item_page(p, s.inventory_id, uuid::Uuid::nil())
        .await
        .unwrap();
    assert_eq!(items.len(), 4, "three live items and the trashed one");
    assert!(
        items.iter().any(|i| i.deleted_at.is_some()),
        "the trash travels with the export"
    );
    assert!(items.windows(2).all(|w| w[0].id < w[1].id), "id order");
    assert_eq!(
        items
            .iter()
            .find(|i| i.id == with_photo)
            .and_then(|i| i.image.clone()),
        Some(format!("images/{with_photo}.png"))
    );
    // The page is a keyset page: reading past the last id yields nothing.
    let last = items.last().unwrap().id;
    assert!(
        export::model::item_page(p, s.inventory_id, last)
            .await
            .unwrap()
            .is_empty()
    );

    assert_eq!(
        export::model::retired_number_page(p, s.inventory_id, "")
            .await
            .unwrap(),
        vec![retired]
    );

    let image = export::model::next_image(p, s.inventory_id, uuid::Uuid::nil())
        .await
        .unwrap()
        .expect("the photographed item");
    assert_eq!(image.item_id, with_photo);
    assert_eq!(image.mime, "image/png");
    assert!(!image.bytes.is_empty());
    assert!(
        export::model::next_image(p, s.inventory_id, image.item_id)
            .await
            .unwrap()
            .is_none(),
        "only one item has a photo"
    );
}

/// Reads an archive the way a person would: with a different zip implementation.
fn entries(archive: &[u8]) -> std::collections::BTreeMap<String, Vec<u8>> {
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(archive.to_vec()))
        .expect("the export must be a zip archive");
    let mut out = std::collections::BTreeMap::new();
    for i in 0..zip.len() {
        let mut file = zip.by_index(i).unwrap();
        let mut bytes = Vec::new();
        std::io::Read::read_to_end(&mut file, &mut bytes).unwrap();
        out.insert(file.name().to_owned(), bytes);
    }
    out
}

#[sqlx::test]
async fn the_archive_holds_the_document_and_one_entry_per_photo(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let (_box_a, with_photo, retired) = seed_shelf(&app, &s).await;
    let p = app.state.pool.clone();
    let head = export::model::head(&p, s.inventory_id, s.user_id)
        .await
        .unwrap();

    let mut buffer: Vec<u8> = Vec::new();
    export::archive::write(&mut buffer, p, s.inventory_id, head)
        .await
        .expect("the archive writes");

    let files = entries(&buffer);
    assert_eq!(
        files.keys().cloned().collect::<Vec<_>>(),
        vec![
            "images/".to_owned() + &with_photo.to_string() + ".png",
            "inventory.json".to_owned()
        ]
    );
    let doc: serde_json::Value = serde_json::from_slice(&files["inventory.json"]).unwrap();
    assert_eq!(doc["format"], "taldro-export");
    assert_eq!(doc["version"], 1);
    assert_eq!(doc["exported_by"], "Owner");
    assert_eq!(doc["retired_numbers"], serde_json::json!([retired]));
    assert_eq!(doc["items"].as_array().unwrap().len(), 4);
    assert!(
        doc["items"]
            .as_array()
            .unwrap()
            .iter()
            .any(|i| !i["deleted_at"].is_null()),
        "the trashed item is in the document with its deleted_at"
    );
}

/// Today in UTC, formatted as the file name is.
fn today() -> String {
    time::OffsetDateTime::now_utc()
        .format(&time::macros::format_description!("[year]-[month]-[day]"))
        .unwrap()
}

#[sqlx::test]
async fn any_member_exports_and_an_outsider_gets_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    seed_shelf(&app, &s).await;
    let viewer = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let outsider = {
        let other = create_inventory(&app, &s, "Garage").await;
        direct_member(&pool, other, "out@example.com", "owner").await
    };

    let res = app
        .get(&format!("/inventories/{inv}/export"), &viewer.token)
        .await
        .expect(StatusCode::OK);
    assert_eq!(
        res.headers.get("content-type").unwrap().to_str().unwrap(),
        "application/zip",
        "the body is an archive, not a document about one"
    );
    assert_eq!(
        res.headers
            .get("content-disposition")
            .unwrap()
            .to_str()
            .unwrap(),
        format!("attachment; filename=\"home-{}.zip\"", today())
    );
    assert!(entries(&res.body).contains_key("inventory.json"));

    let res = app
        .get(&format!("/inventories/{inv}/export"), &outsider.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], "inventory");
}

#[sqlx::test]
async fn the_cooldown_answers_429_with_a_retry_after(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    app.get(&format!("/inventories/{inv}/export"), &s.token)
        .await
        .expect(StatusCode::OK);

    let res = app
        .get(&format!("/inventories/{inv}/export"), &s.token)
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS);
    assert_eq!(res.code(), "rate_limited");
    let seconds = res.json()["error"]["details"]["retry_after_seconds"]
        .as_i64()
        .expect("details carry the wait");
    assert!((1..=60).contains(&seconds), "{seconds}");
    assert_eq!(
        res.headers.get("retry-after").unwrap().to_str().unwrap(),
        seconds.to_string(),
        "the header and the envelope must say the same thing"
    );
}

#[sqlx::test]
async fn an_archive_is_never_gzipped_on_the_wire(pool: PgPool) {
    use axum::body::Body;
    use http::Request;
    use http_body_util::BodyExt;
    use tower::ServiceExt;

    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for i in 0..30 {
        create_item(
            &app,
            &s,
            inv,
            json!({ "name": format!("Item {i} with a long name") }),
        )
        .await;
    }
    let req = Request::get(format!("/api/v1/inventories/{inv}/export"))
        .header("authorization", format!("Bearer {}", s.token))
        .header("accept-encoding", "gzip")
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert!(
        res.headers().get("content-encoding").is_none(),
        "a zip is already compressed; gzipping it spends CPU to grow it"
    );
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    assert!(
        bytes.len() > 32,
        "the archive has to clear tower-http's SizeAbove(32) for the content-type exemption to be \
         what keeps it uncompressed; this one is {} bytes",
        bytes.len()
    );
    assert!(entries(&bytes).contains_key("inventory.json"));
}

/// The round trip of the export design's "Testing" section: a seeded inventory -- nested boxes, a
/// trashed item, an item with a photo, a retired number -- comes back complete. Every item id is
/// in the document, the photo is byte for byte the one the API serves, and the trash and the
/// numbering state travelled with it.
#[sqlx::test]
async fn a_seeded_inventory_round_trips_through_the_archive(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let (box_a, with_photo, retired) = seed_shelf(&app, &s).await;

    let served = app
        .get(
            &format!("/inventories/{inv}/items/{with_photo}/image"),
            &s.token,
        )
        .await
        .expect(StatusCode::OK)
        .body
        .to_vec();

    let res = app
        .get(&format!("/inventories/{inv}/export"), &s.token)
        .await
        .expect(StatusCode::OK);
    let files = entries(&res.body);
    let doc: serde_json::Value = serde_json::from_slice(&files["inventory.json"]).unwrap();

    // Every item the API lists -- trash included -- is in the document, by id. There is no
    // `include=all` on the list route at `main`: live items come from `GET .../items` and trashed
    // ones from `GET .../trash`, which between them are every item a client can reach.
    let mut listed: std::collections::BTreeSet<String> = app
        .get(&format!("/inventories/{inv}/items?limit=1000"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json()["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["id"].as_str().unwrap().to_owned())
        .collect();
    listed.extend(
        app.get(&format!("/inventories/{inv}/trash"), &s.token)
            .await
            .expect(StatusCode::OK)
            .json()
            .as_array()
            .unwrap()
            .iter()
            .map(|e| e["item"]["id"].as_str().unwrap().to_owned()),
    );
    let exported: std::collections::BTreeSet<String> = doc["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["id"].as_str().unwrap().to_owned())
        .collect();
    assert!(listed.is_subset(&exported), "{listed:?} vs {exported:?}");

    // The hierarchy.
    let inside = doc["items"]
        .as_array()
        .unwrap()
        .iter()
        .find(|i| i["name"] == "Inside A")
        .unwrap();
    assert_eq!(inside["parent_id"], box_a.to_string());
    assert_eq!(inside["tags"], serde_json::json!(["blue"]));

    // The trash.
    let trashed: Vec<&serde_json::Value> = doc["items"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|i| !i["deleted_at"].is_null())
        .collect();
    assert_eq!(trashed.len(), 1, "the trashed item is in the export");
    assert_eq!(trashed[0]["name"], "Trashed");

    // The numbering state, complete: the counter, the setting, and the number of the purged item.
    assert_eq!(doc["inventory"]["numbering"], "auto");
    assert_eq!(doc["inventory"]["reuse_numbers"], false);
    assert_eq!(doc["retired_numbers"], serde_json::json!([retired]));

    // The photo, byte for byte.
    let entry = format!("images/{with_photo}.png");
    assert_eq!(files[&entry], served);
    assert_eq!(
        doc["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|i| i["id"] == with_photo.to_string())
            .unwrap()["image"],
        entry
    );

    // No address leaves in an export.
    assert!(
        !String::from_utf8_lossy(&files["inventory.json"]).contains("owner@example.com"),
        "member emails are not exported"
    );
    assert_eq!(doc["members"][0]["display_name"], "Owner");
    assert_eq!(doc["members"][0]["role"], "owner");
}

/// A client that walks away must not hold a pooled connection. Dropping the response body drops
/// the read half of the pipe, the writer's next write fails, and the task ends -- which is the
/// only thing between one abandoned download and an exhausted pool.
#[sqlx::test]
async fn abandoning_the_download_returns_the_connection(pool: PgPool) {
    use axum::body::Body;
    use http::Request;
    use tower::ServiceExt;

    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for i in 0..400 {
        create_item(&app, &s, inv, json!({ "name": format!("Item {i}") })).await;
    }
    let req = Request::get(format!("/api/v1/inventories/{inv}/export"))
        .header("authorization", format!("Bearer {}", s.token))
        .body(Body::empty())
        .unwrap();
    let res = app.router.clone().oneshot(req).await.unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    drop(res.into_body());

    wait_until_idle(&app.state.pool, 1, LOCK_WAIT).await;
}

/// The published schema is the contract: anything a consumer may rely on is `required` and
/// `additionalProperties` is false everywhere, so a field added without a schema change fails here
/// rather than in somebody's importer.
#[sqlx::test]
async fn the_document_validates_against_the_published_schema(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    seed_shelf(&app, &s).await;
    let res = app
        .get(&format!("/inventories/{}/export", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK);
    let doc: serde_json::Value =
        serde_json::from_slice(&entries(&res.body)["inventory.json"]).unwrap();

    let schema: serde_json::Value =
        serde_json::from_str(include_str!("fixtures/export.schema.json")).unwrap();
    let validator = jsonschema::validator_for(&schema).expect("the schema itself is valid");
    let errors: Vec<String> = validator.iter_errors(&doc).map(|e| e.to_string()).collect();
    assert!(errors.is_empty(), "{errors:#?}");
}
