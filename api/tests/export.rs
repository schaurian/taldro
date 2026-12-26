use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::inventories::export;

#[sqlx::test]
async fn the_cooldown_admits_one_claim_and_then_says_how_long_is_left(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    export::claim(
        &app.state.pool,
        s.inventory_id,
        s.user_id,
        export::COOLDOWN_SECONDS,
    )
    .await
    .expect("the first claim is always free");

    let err = export::claim(
        &app.state.pool,
        s.inventory_id,
        s.user_id,
        export::COOLDOWN_SECONDS,
    )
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

    // Another inventory is another cooldown.
    let other = create_inventory(&app, &s, "Garage").await;
    export::claim(&app.state.pool, other, s.user_id, export::COOLDOWN_SECONDS)
        .await
        .expect("a different inventory has its own slot");

    // A cooldown that has run out lets the next export through.
    export::claim(&app.state.pool, s.inventory_id, s.user_id, 0.0)
        .await
        .expect("a zero cooldown never refuses");
}

/// Sweep 2026-12-23 #5: the minute used to belong to the inventory, so a viewer -- or a viewer's
/// read-only token -- exporting once a minute kept the owner out with 429 for as long as it kept
/// going. Each member has a minute of their own now; the viewer's own second export is refused.
/// Mutation: key `claim` on the inventory alone again (drop `user_id` from the conflict target and
/// the lookup) -> the owner's export is a 429.
#[sqlx::test]
async fn a_viewer_exporting_does_not_spend_the_owners_cooldown(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let viewer_ro = read_only_token(&app, &viewer).await;
    let path = format!("/inventories/{inv}/export");

    app.get(&path, &viewer_ro).await.expect(StatusCode::OK);
    let again = app.get(&path, &viewer.token).await;
    assert_eq!(
        again.code(),
        "rate_limited",
        "the viewer's own minute is spent, by any of its tokens"
    );
    app.get(&path, &s.token).await.expect(StatusCode::OK);
    assert_eq!(
        app.get(&path, &s.token).await.code(),
        "rate_limited",
        "and the owner has one of their own"
    );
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
        out.insert(file.name().expect("a UTF-8 entry name").into_owned(), bytes);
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
    assert_eq!(doc["version"], 2);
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

/// A photograph of `bytes` noise, written straight into `item_images`. Noise, because the entry is
/// `Stored` and the point is a photo larger than the pipe: the writer blocks on it until somebody
/// reads, which is what lets a test put the export exactly where it wants it.
async fn big_photo(pool: &PgPool, item_id: uuid::Uuid, bytes: usize) {
    let noise: Vec<u8> = (0..bytes)
        .map(|i| (i.wrapping_mul(2_654_435_761) >> 13) as u8)
        .collect();
    sqlx::query(
        "insert into item_images (item_id, mime, bytes, thumb, size, width, height)
         values ($1, 'image/jpeg', $2, $3, $4, 1, 1)",
    )
    .bind(item_id)
    .bind(&noise)
    .bind(&noise[..16])
    .bind(i32::try_from(bytes).unwrap())
    .execute(pool)
    .await
    .unwrap();
}

/// Four times the pipe: a writer holding one of these cannot finish it without a reader.
const BIG: usize = 4 * export::PIPE_BYTES;

/// Reads a body to its end. `Ok(bytes)` when it ended cleanly, `Err(bytes so far)` when it ended
/// with an error -- the one distinction a browser or `ContentResolver` makes about a download.
async fn drain(body: axum::body::Body) -> Result<usize, usize> {
    use futures_lite::StreamExt;
    let mut frames = body.into_data_stream();
    let mut total = 0;
    while let Some(frame) = frames.next().await {
        match frame {
            Ok(bytes) => total += bytes.len(),
            Err(_) => return Err(total),
        }
    }
    Ok(total)
}

/// The reviewer's probe: the database goes away after the first chunk. The body must END WITH AN
/// ERROR, because a body that simply stops is a complete download to every client, and the person
/// is left holding a truncated zip saved as a success.
/// **MUST-RUN.** Mutation: make the verdict stream yield nothing on failure -> the body ends Ok.
#[sqlx::test]
async fn an_export_that_fails_mid_stream_ends_with_an_error_not_a_clean_end(pool: PgPool) {
    use futures_lite::StreamExt;
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for name in ["A", "B"] {
        let id = create_item(&app, &s, inv, json!({ "name": name })).await;
        big_photo(&pool, id, BIG).await;
    }
    // A pool of the export's own, so closing it fails this export and nothing else.
    let own = sqlx::postgres::PgPoolOptions::new()
        .max_connections(1)
        .connect_with((*pool.connect_options()).clone())
        .await
        .unwrap();
    let head = export::model::head(&own, inv, s.user_id).await.unwrap();
    let slot = app.state.export_slots.take().unwrap();
    let body = export::stream(own.clone(), inv, head, slot, export::STALL_LIMIT);

    let mut frames = body.into_data_stream();
    let first = frames
        .next()
        .await
        .expect("a first chunk")
        .expect("the first chunk is data");
    // The writer is now blocked on photo A, holding no connection; its next statement -- the
    // query for photo B -- meets a closed pool.
    own.close().await;
    let mut total = first.len();
    let mut failed = false;
    while let Some(frame) = frames.next().await {
        match frame {
            Ok(bytes) => total += bytes.len(),
            Err(_) => {
                failed = true;
                break;
            }
        }
    }
    assert!(
        failed,
        "the writer failed and the body still ended cleanly after {total} bytes"
    );
}

/// A reader that stops reading. The writer is blocked on a photograph with the photo in memory and
/// an export slot held; after the stall limit it gives up, the slot comes back, and the body -- if
/// anybody ever reads it -- ends with an error rather than as a complete archive.
/// **MUST-RUN.** Mutation: hand `archive::write` the bare pipe instead of `Stalled` -> the slot
/// never comes back.
#[sqlx::test]
async fn a_reader_that_stops_reading_ends_the_export_and_frees_its_slot(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "Heavy" })).await;
    big_photo(&pool, id, BIG).await;
    let head = export::model::head(&app.state.pool, inv, s.user_id)
        .await
        .unwrap();
    let slots = export::Slots::new();
    let slot = slots.take().unwrap();
    let body = export::stream(
        app.state.pool.clone(),
        inv,
        head,
        slot,
        std::time::Duration::from_millis(300),
    );

    // Nobody polls `body`. The bound is generous on purpose: a loaded CI host is slow, and the
    // mutation this guards against never frees the slot at all.
    let started = std::time::Instant::now();
    while slots.available() < export::SLOTS {
        assert!(
            started.elapsed() < std::time::Duration::from_secs(30),
            "a reader that stopped reading still holds the export's slot after {:?}",
            started.elapsed()
        );
        tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    }
    assert!(
        drain(body).await.is_err(),
        "an export cut short by a stalled reader must not read as a complete one"
    );
}

/// The export after the last free slot is refused, with the reason and a `Retry-After`, and the
/// refusal spends no cooldown. The slots are held by real exports whose readers are not reading,
/// so this is the N+1th concurrent export and not a semaphore test.
/// **MUST-RUN.** Mutation: do not take a slot in `export_inventory` -> the fourth export is a 200.
#[sqlx::test]
async fn the_export_past_the_concurrency_cap_is_a_503_that_spends_no_cooldown(pool: PgPool) {
    use axum::body::Body;
    use http::Request;
    use tower::ServiceExt;

    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let start = |token: String, inv: uuid::Uuid| {
        let req = Request::get(format!("/api/v1/inventories/{inv}/export"))
            .header("authorization", format!("Bearer {token}"))
            .body(Body::empty())
            .unwrap();
        app.router.clone().oneshot(req)
    };
    let mut running = Vec::new();
    // One account each: an account runs one export at a time (security review 2026-12-25), so
    // filling the server takes as many accounts as it has slots.
    for n in 0..export::SLOTS {
        let u = fresh_user(&app, &s).await;
        let inv = create_inventory(&app, &u, &format!("Shelf {n}")).await;
        let id = create_item(&app, &u, inv, json!({ "name": "Heavy" })).await;
        big_photo(&pool, id, BIG).await;
        let res = start(u.token.clone(), inv).await.unwrap();
        assert_eq!(res.status(), StatusCode::OK);
        running.push(res);
    }

    let refused = app
        .get(&format!("/inventories/{}/export", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::SERVICE_UNAVAILABLE);
    assert_eq!(refused.code(), "unavailable");
    assert_eq!(refused.json()["error"]["details"]["reason"], "export_busy");
    assert!(refused.headers.contains_key("retry-after"));

    // One of them finishes; the refused inventory's minute was not spent on the refusal.
    let first = running.pop().unwrap();
    assert!(drain(first.into_body()).await.is_ok());
    app.get(&format!("/inventories/{}/export", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK);
}

/// Four queries read an inventory -- members, items, retired numbers, photos -- and each of them
/// must read ONLY that inventory. A second inventory of the same owner, with a member, items, a
/// photo and retired numbers of its own, sits next to the exported one; the archive must carry
/// exactly the first inventory's sets, not a superset.
/// **MUST-RUN.** Mutations: drop the inventory filter from each of `head`'s members,
/// `item_page`, `retired_number_page` and `next_image` -> the matching assertion fails.
#[sqlx::test]
async fn an_export_carries_exactly_its_own_inventory_and_nothing_of_another(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let home = s.inventory_id;
    let (box_a, with_photo, retired) = seed_shelf(&app, &s).await;
    direct_member(&pool, home, "viewer@example.com", "viewer").await;

    let garage = create_inventory(&app, &s, "Garage").await;
    direct_member(&pool, garage, "stranger@example.com", "editor").await;
    let other_photo = create_item(
        &app,
        &s,
        garage,
        json!({ "name": "Other pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    create_item(&app, &s, garage, json!({ "name": "Other box" })).await;
    for n in 0..2 {
        let doomed = create_item(&app, &s, garage, json!({ "name": format!("Gone {n}") })).await;
        app.delete(&format!("/inventories/{garage}/items/{doomed}"), &s.token)
            .await
            .expect(StatusCode::NO_CONTENT);
        app.delete(&format!("/inventories/{garage}/trash/{doomed}"), &s.token)
            .await
            .expect(StatusCode::NO_CONTENT);
    }

    // What the home inventory holds, trash included, read straight from the table.
    let mut expected_items: Vec<String> =
        sqlx::query_scalar::<_, uuid::Uuid>("select id from items where inventory_id = $1")
            .bind(home)
            .fetch_all(&pool)
            .await
            .unwrap()
            .into_iter()
            .map(|id| id.to_string())
            .collect();
    expected_items.sort();
    assert_eq!(expected_items.len(), 4, "seed_shelf's four surviving items");
    assert!(expected_items.contains(&box_a.to_string()));
    assert_ne!(other_photo, with_photo);

    let res = app
        .get(&format!("/inventories/{home}/export"), &s.token)
        .await
        .expect(StatusCode::OK);
    let files = entries(&res.body);
    assert_eq!(
        files.keys().cloned().collect::<Vec<_>>(),
        vec![
            format!("images/{with_photo}.png"),
            "inventory.json".to_owned()
        ],
        "the photo entries are the home inventory's and no other's"
    );
    let doc: serde_json::Value = serde_json::from_slice(&files["inventory.json"]).unwrap();

    let mut members: Vec<String> = doc["members"]
        .as_array()
        .unwrap()
        .iter()
        .map(|m| m["display_name"].as_str().unwrap().to_owned())
        .collect();
    members.sort();
    assert_eq!(
        members,
        vec!["Owner".to_owned(), "viewer@example.com".to_owned()],
        "the members are the home inventory's and no other's"
    );

    let mut items: Vec<String> = doc["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["id"].as_str().unwrap().to_owned())
        .collect();
    items.sort();
    assert_eq!(
        items, expected_items,
        "the items are the home inventory's and no other's"
    );

    assert_eq!(
        doc["retired_numbers"],
        json!([retired]),
        "the retired numbers are the home inventory's and no other's"
    );
}

/// **MUST-RUN (data), sweep 2026-12-23 #3.** The document is paged, 500 items a statement, and
/// each page used to be its own READ COMMITTED snapshot: a box trashed and restored between two
/// pages came out trashed with its contents live -- the archive that left a live item inside a
/// trashed box after import. One REPEATABLE READ snapshot covers every page now, so a row written
/// while the export is between pages is not in it.
///
/// The export is held mid-way through page 1 by a 1 KiB pipe nobody reads: the head and the empty
/// `retired_numbers` are far less than the 16 KiB read below, so 16 KiB out means the first page
/// has been read and is being written, and the descriptions are hex digests so deflate cannot
/// swallow the whole page before anything reaches the pipe. The late row sorts last, onto page 2.
/// Mutation: `pool.begin()` for `begin_snapshot_read` in `archive::write` -> "Late" is exported.
#[sqlx::test]
async fn the_document_is_one_snapshot_however_many_pages_it_takes(pool: PgPool) {
    use tokio::io::AsyncReadExt;
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let n = export::model::ITEM_PAGE + 1;
    sqlx::query(
        "insert into items (id, inventory_id, name, description)
         select ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, $1, 'Item ' || n,
                (select string_agg(md5(n::text || '-' || k::text), '')
                 from generate_series(1, 30) k)
         from generate_series(1, $2) n",
    )
    .bind(inv)
    .bind(n)
    .execute(&pool)
    .await
    .unwrap();

    let head = export::model::head(&pool, inv, s.user_id).await.unwrap();
    let (writer, mut reader) = tokio::io::duplex(1024);
    let p = pool.clone();
    let task = tokio::spawn(async move { export::archive::write(writer, p, inv, head).await });
    let mut bytes = vec![0u8; 16 * 1024];
    reader.read_exact(&mut bytes).await.unwrap();
    assert!(
        !task.is_finished(),
        "the export is waiting on the pipe, inside page 1"
    );

    sqlx::query(
        "insert into items (id, inventory_id, name)
         values ('ffffffff-ffff-7fff-bfff-ffffffffffff', $1, 'Late')",
    )
    .bind(inv)
    .execute(&pool)
    .await
    .unwrap();

    reader.read_to_end(&mut bytes).await.unwrap();
    task.await.unwrap().expect("the archive writes");
    let doc: serde_json::Value =
        serde_json::from_slice(&entries(&bytes)["inventory.json"]).unwrap();
    let names: Vec<&str> = doc["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|i| i["name"].as_str().unwrap())
        .collect();
    assert_eq!(
        names.len() as i64,
        n,
        "every item that existed when it began"
    );
    assert!(
        !names.contains(&"Late"),
        "an item written while the export was between pages is not in it"
    );
}
