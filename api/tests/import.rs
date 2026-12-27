//! `POST /inventories/import`: the contract, then the importer.
//!
//! The archive under test is always one this API produced, built by calling
//! `export::archive::write` into a `Vec<u8>`, because an importer that only accepts archives a
//! test hand-rolled is an importer that does not accept exports.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::inventories::import;

/// The archive this API would hand a person, as bytes. Every import test starts here: an
/// importer that only accepts archives a test hand-rolled is an importer that does not accept
/// exports.
async fn export_archive(app: &App, s: &Session, inventory_id: uuid::Uuid) -> Vec<u8> {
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

/// Rewrites `inventory.json` inside an archive and repacks it, so a test can produce the archives
/// only a hand edit could: a duplicated tag, a dangling parent, a future version. The photographs
/// are copied across byte for byte.
fn rewrite_manifest(archive: &[u8], edit: impl FnOnce(&mut serde_json::Value)) -> Vec<u8> {
    // The repack visits every entry, so the edit has to survive an `FnMut` call site while being
    // spent exactly once -- on the one manifest.
    let mut edit = Some(edit);
    repack(archive, move |name, bytes| {
        if name == "inventory.json" {
            let mut doc: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
            (edit.take().expect("an archive has one manifest"))(&mut doc);
            serde_json::to_vec(&doc).unwrap()
        } else {
            bytes
        }
    })
}

/// Unpacks with the `zip` crate -- a different implementation from the `async_zip` that wrote the
/// archive -- runs every entry through `f`, and writes it back with the manifest first, which is
/// what the census requires.
fn repack(archive: &[u8], mut f: impl FnMut(&str, Vec<u8>) -> Vec<u8>) -> Vec<u8> {
    use std::io::{Read, Write};
    let mut src = zip::ZipArchive::new(std::io::Cursor::new(archive.to_vec())).expect("a zip");
    let mut names: Vec<String> = (0..src.len())
        .map(|i| {
            src.by_index(i)
                .unwrap()
                .name()
                .expect("a UTF-8 entry name")
                .into_owned()
        })
        .collect();
    names.sort_by_key(|n| (n != "inventory.json", n.clone()));
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        for name in names {
            let mut body = Vec::new();
            src.by_name(&name).unwrap().read_to_end(&mut body).unwrap();
            let body = f(&name, body);
            w.start_file::<_, ()>(&name, zip::write::SimpleFileOptions::default())
                .unwrap();
            w.write_all(&body).unwrap();
        }
        w.finish().unwrap();
    }
    out.into_inner()
}

/// Every entry of an archive, read back with an independent zip implementation.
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

/// What both clients send from issue #281 on: the export with every photograph taken out,
/// `inventory.json` alone, deflated, written by the `zip` crate -- a different implementation
/// from the `async_zip` that wrote the export and the one that reads it.
fn manifest_only(archive: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let manifest = entries(archive)
        .remove("inventory.json")
        .expect("an export has a manifest");
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        w.start_file::<_, ()>("inventory.json", zip::write::SimpleFileOptions::default())
            .expect("the manifest writes");
        w.write_all(&manifest).expect("the manifest writes");
        w.finish().expect("the archive closes");
    }
    out.into_inner()
}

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

/// One import per user per minute, and per *user* rather than per inventory, because the
/// inventory an import targets does not exist when the rule has to be applied. The shape is
/// `export::claim`'s, statement for statement; what differs is the row it locks.
#[sqlx::test]
async fn the_cooldown_admits_one_claim_per_user_and_then_says_how_long_is_left(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    import::claim(&app.state.pool, s.user_id, import::COOLDOWN_SECONDS)
        .await
        .expect("the first claim is always free");

    let err = import::claim(&app.state.pool, s.user_id, import::COOLDOWN_SECONDS)
        .await
        .expect_err("the second claim inside the cooldown is refused");
    match err {
        taldro::error::AppError::RateLimited {
            retry_after_seconds,
        } => assert!(
            (1..=60).contains(&retry_after_seconds),
            "retry_after_seconds was {retry_after_seconds}"
        ),
        other => panic!("expected RateLimited, got {other:?}"),
    }

    // Another user is another cooldown: one person importing does not stop anyone else.
    let other = fresh_user(&app, &s).await;
    import::claim(&app.state.pool, other.user_id, import::COOLDOWN_SECONDS)
        .await
        .expect("a different user has their own slot");

    import::claim(&app.state.pool, s.user_id, 0.0)
        .await
        .expect("a zero cooldown never refuses");
}

/// One import at a time per replica. The spool is up to 100 MiB of the pod's 256 MiB `/tmp`
/// volume, so two at once is a disk the operator cannot see filling; a third request waits
/// `BLOCKING_WAIT` and is then told to come back, with a header saying when.
#[tokio::test]
async fn only_one_import_runs_at_a_time_and_the_next_is_told_to_come_back() {
    let slots = import::Slots::new();
    let held = slots.take().await.expect("the first slot is free");
    let err = slots
        .take()
        .await
        .expect_err("the second waits and is then refused");
    assert!(
        matches!(err, taldro::error::AppError::Unavailable),
        "a busy slot is 503, not 429: it is the server that is busy, not the caller that is fast"
    );
    drop(held);
    let _back = slots.take().await.expect("the slot comes back");
}

/// The one route with a deadline of its own. Keyed on the method and the exact path, because the
/// layer runs above the router and has no matched route to read.
#[test]
fn only_a_post_to_the_import_path_gets_the_long_deadline() {
    use http::Method;
    use std::time::Duration;
    let configured = Duration::from_secs(30);

    assert_eq!(
        taldro::deadline_for(
            &Method::POST,
            import::IMPORT_PATH,
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        import::IMPORT_TIMEOUT
    );
    // Mutation: drop the `CSV_IMPORT_PATH` clause in `deadline_for` -> 30 s, and this fails.
    assert_eq!(
        taldro::deadline_for(
            &Method::POST,
            import::sheet::CSV_IMPORT_PATH,
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        import::IMPORT_TIMEOUT
    );
    // Every other request keeps the configured one.
    assert_eq!(
        taldro::deadline_for(
            &Method::GET,
            import::IMPORT_PATH,
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        configured,
        "a GET of that path is not an import"
    );
    assert_eq!(
        taldro::deadline_for(
            &Method::POST,
            "/api/v1/inventories",
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        configured
    );
    assert_eq!(
        taldro::deadline_for(
            &Method::POST,
            "/api/v1/inventories/import/x",
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        configured,
        "a prefix is not the path"
    );
    // The nesting the plan depends on: the API's deadline is the innermost one, so a slow import
    // is the API's own 408 document and not a bare gateway timeout from the proxy.
    assert!(import::IMPORT_TIMEOUT > configured);
    assert_eq!(import::IMPORT_TIMEOUT, Duration::from_secs(600));
}

/// Every size rule the import has left, pinned as a literal, each with the reason it is that
/// number: the body from the measurement in the import plan of 2026-09-21, the manifest from the
/// per-item budget, the item floor from the default limit.
#[test]
// Constants are what this test is about: clippy's "assertion has a constant value" is right in
// general and exactly wrong here, where the value being constant is the property under test.
#[allow(clippy::assertions_on_constants)]
fn the_size_limits_are_the_numbers_the_pod_was_sized_for() {
    assert_eq!(
        import::MAX_IMPORT_BYTES,
        12_582_912,
        "12 MiB: three times the measured 20 000-item manifest, rounded down"
    );
    assert_eq!(
        import::MAX_MANIFEST_BYTES,
        33_554_432,
        "32 MiB: 1 342 bytes for each of the 25 000 items the default limit admits"
    );
    assert_eq!(
        taldro::config::DEFAULT_IMPORT_ITEM_LIMIT,
        25_000,
        "the floor that keeps one import from holding the server"
    );
    // Under the 13.4 MiB every image route takes: no proxy and no edge needs an exception for it.
    // Against the DEFAULT `TALDRO_MAX_IMAGE_BYTES` of 10 MiB, which is what every taldro
    // environment runs and what the proxy and the edge were sized for -- `Config::for_tests`
    // deliberately runs a 1 MiB image limit so the image suites stay fast, and comparing against
    // that would pin the test harness rather than the deployment.
    let image_routes = taldro::config::Config {
        max_image_bytes: 10 * 1024 * 1024,
        ..taldro::config::Config::for_tests()
    }
    .body_limit();
    assert_eq!(image_routes, 14_046_549, "13.4 MiB: Config::body_limit()");
    assert!(import::MAX_IMPORT_BYTES < image_routes);
}

/// An archive of exactly the limit is admitted: the limit is inclusive, and the boundary is where
/// an off-by-one would live.
/// Mutation: compare `items >= limit` in `plan::check_items` -> this import is a 403 and the
/// `expect(StatusCode::CREATED)` fails.
#[sqlx::test]
async fn an_archive_of_exactly_the_item_limit_is_admitted(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        taldro::config::Config::for_tests_with_import_limit(3),
    );
    let s = bootstrap(&app).await;
    for n in 0..3 {
        create_item(
            &app,
            &s,
            s.inventory_id,
            json!({ "name": format!("Thing {n}") }),
        )
        .await;
    }
    let archive = export_archive(&app, &s, s.inventory_id).await;
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["items"], 3);
}

/// **Finding 7.** The `next_number` clamp in `replay` is load-bearing and was untested: the
/// column carries a check constraint over 0..=NUMBER_SPACE, and a manifest is a file somebody can
/// edit. Without the clamp `"next_number": 2147483647` is a constraint violation, which is a 500
/// on the one route whose whole contract is that hostile input earns a sentence.
/// Mutation: drop the `.clamp(...)` in `replay::inventory_and_items` -> this import answers 500
/// and `expect(StatusCode::CREATED)` fails.
#[sqlx::test]
async fn a_next_number_past_the_end_of_the_space_is_clamped_and_never_a_500(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Thing" })).await;
    let archive = export_archive(&app, &s, s.inventory_id).await;
    let doctored = rewrite_manifest(&archive, |doc| {
        doc["inventory"]["next_number"] = json!(i32::MAX);
    });
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", doctored)
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(
        res.json()["inventory"]["next_number"],
        1_000_000,
        "clamped to the end of the number space, not rejected and not a 500"
    );
}

/// The hook the pricing model needs, driven through the whole handler rather than as a pure
/// function, so the check is proved to run *before* anything is written.
#[sqlx::test]
async fn an_archive_over_the_item_limit_is_refused_and_writes_nothing(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        taldro::config::Config::for_tests_with_import_limit(2),
    );
    let s = bootstrap(&app).await;
    for n in 0..3 {
        create_item(
            &app,
            &s,
            s.inventory_id,
            json!({ "name": format!("Thing {n}") }),
        )
        .await;
    }
    let archive = export_archive(&app, &s, s.inventory_id).await;
    let before = app.get("/inventories", &s.token).await.json();

    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "plan_item_limit");
    assert_eq!(res.json()["error"]["details"]["limit"], 2);
    assert_eq!(res.json()["error"]["details"]["items"], 3);

    assert_eq!(
        app.get("/inventories", &s.token).await.json(),
        before,
        "a refused import leaves the caller's inventories exactly as they were"
    );
}

/// MUST-RUN mutation target. Whoever imports owns what the import made -- not an editor seat in
/// an inventory nobody owns, which is an inventory nobody can delete or share.
#[sqlx::test]
async fn the_importer_owns_what_the_import_made(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Box A" })).await;
    let archive = export_archive(&app, &s, s.inventory_id).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_id = made["inventory"]["id"].as_str().expect("an id").to_owned();

    let body = app
        .get(&format!("/inventories/{new_id}"), &s.token)
        .await
        .json();
    assert_eq!(body["role"], "owner");
    assert_ne!(new_id, s.inventory_id.to_string(), "an import never merges");

    // And the two other ways an owned inventory is made still make one.
    let by_hand = create_inventory(&app, &s, "By hand").await;
    assert_eq!(
        app.get(&format!("/inventories/{by_hand}"), &s.token)
            .await
            .json()["role"],
        "owner"
    );
}

/// Everything about an item that is not its id or its inventory survives: the tree, the
/// properties, the tags, the number, the quantity, the description and both timestamps.
#[sqlx::test]
async fn an_item_arrives_with_everything_the_archive_said_about_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let box_a = create_item(&app, &s, inv, json!({ "name": "Box A" })).await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inside A", "parent_id": box_a, "tags": ["blue", "loud"],
                "description": "a long one", "quantity": 7,
                "properties": { "colour": "blue", "size": "M" } }),
    )
    .await;
    let archive = export_archive(&app, &s, inv).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    assert_eq!(made["items"], 2);
    assert_eq!(made["trashed"], 0);

    let items = app
        .get(&format!("/inventories/{new_inv}/items?limit=100"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let items = items["items"].as_array().expect("an items array");
    let inside = items
        .iter()
        .find(|i| i["name"] == "Inside A")
        .expect("the child arrived");
    let outer = items
        .iter()
        .find(|i| i["name"] == "Box A")
        .expect("the box arrived");
    assert_eq!(inside["parent_id"], outer["id"], "the tree survives");
    assert_eq!(inside["quantity"], 7);
    assert_eq!(inside["description"], "a long one");
    assert_eq!(inside["properties"]["colour"], "blue");
    assert_eq!(inside["properties"]["size"], "M");
    let mut tags: Vec<&str> = inside["tags"]
        .as_array()
        .unwrap()
        .iter()
        .map(|t| t.as_str().unwrap())
        .collect();
    tags.sort_unstable();
    assert_eq!(tags, vec!["blue", "loud"]);
    assert!(inside["number"].is_string(), "the number came across");
}

/// The reviewer's probe 2: an export is not a snapshot, so a box purged while its contents were
/// being written leaves an archive whose child names a parent the archive does not carry. That
/// archive is a person's only copy; it arrives, the orphan at the top level with what is inside
/// it still inside it, and the summary says how many were placed there.
/// Mutation: refuse a missing parent again (`order`) -> this is a 422, not a 201.
#[sqlx::test]
async fn an_item_whose_parent_the_archive_lacks_arrives_at_the_top_level(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let gone = create_item(&app, &s, inv, json!({ "name": "Purged box" })).await;
    let middle = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Middle", "parent_id": gone }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inner", "parent_id": middle }),
    )
    .await;
    let archive = rewrite_manifest(&export_archive(&app, &s, inv).await, |doc| {
        let items = doc["items"].as_array_mut().unwrap();
        items.retain(|i| i["id"] != json!(gone));
    });

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 2);
    assert_eq!(
        made["detached"], 1,
        "the summary says one item lost its box"
    );
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let items = app
        .get(&format!("/inventories/{new_inv}/items?limit=100"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let items = items["items"].as_array().expect("an items array");
    let by_name = |name: &str| items.iter().find(|i| i["name"] == name).unwrap().clone();
    assert!(
        by_name("Middle")["parent_id"].is_null(),
        "the orphan is top-level"
    );
    assert_eq!(
        by_name("Inner")["parent_id"],
        by_name("Middle")["id"],
        "what was inside the orphan stays inside it"
    );
}

/// Two servers importing each other's archives must never collide on a primary key, so nothing
/// the archive calls an id is ever written as one.
#[sqlx::test]
async fn an_import_never_reuses_the_archives_ids(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let old_item = create_item(&app, &s, s.inventory_id, json!({ "name": "Box A" })).await;
    let archive = export_archive(&app, &s, s.inventory_id).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    assert_ne!(new_inv, s.inventory_id.to_string());
    let items = app
        .get(&format!("/inventories/{new_inv}/items?limit=100"), &s.token)
        .await
        .json();
    let new_item = items["items"][0]["id"].as_str().unwrap();
    assert_ne!(
        new_item,
        old_item.to_string(),
        "an item gets a fresh id too"
    );
}

/// The trash travels, with its own timestamps, and it arrives *in the trash* rather than as live
/// items nobody asked for. The consequence -- an old `deleted_at` may be purged by the next
/// sweep -- is the retention policy working, not a bug.
#[sqlx::test]
async fn trashed_items_arrive_trashed(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    create_item(&app, &s, inv, json!({ "name": "Live" })).await;
    let gone = create_item(&app, &s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{gone}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let archive = export_archive(&app, &s, inv).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 1, "one live item");
    assert_eq!(made["trashed"], 1);
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();

    let live = app
        .get(&format!("/inventories/{new_inv}/items?limit=100"), &s.token)
        .await
        .json();
    assert_eq!(live["items"].as_array().unwrap().len(), 1);
    assert_eq!(live["items"][0]["name"], "Live");

    let trash = app
        .get(&format!("/inventories/{new_inv}/trash"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let entries = trash.as_array().expect("a trash listing");
    assert_eq!(entries.len(), 1, "one deletion, one root");
    assert_eq!(entries[0]["item"]["name"], "Trashed");
    // Restoring it works, which is what a `deletion_id` is for.
    let id = entries[0]["item"]["id"].as_str().unwrap();
    app.post(
        &format!("/inventories/{new_inv}/items/{id}/restore"),
        &s.token,
        json!({}),
    )
    .await
    .expect(StatusCode::OK);
}

/// The whole numbering state, not just the numbers in use: the mode, the counter and the numbers
/// that belong to nobody because their item was purged.
#[sqlx::test]
async fn the_numbering_state_survives_whole(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let doomed = create_item(&app, &s, inv, json!({ "name": "Doomed" })).await;
    let retired = app
        .get(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .json()["number"]
        .as_str()
        .expect("a number")
        .to_owned();
    app.delete(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    create_item(&app, &s, inv, json!({ "name": "Keeper" })).await;
    let before = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .json();
    let archive = export_archive(&app, &s, inv).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let after = app
        .get(&format!("/inventories/{new_inv}"), &s.token)
        .await
        .json();
    assert_eq!(after["numbering"], before["numbering"]);
    assert_eq!(after["next_number"], before["next_number"]);
    assert_eq!(after["reuse_numbers"], before["reuse_numbers"]);

    // The retired number is still taken: a new item may not be given it.
    let res = app
        .post(
            &format!("/inventories/{new_inv}/items"),
            &s.token,
            json!({ "name": "Cheeky", "number": retired }),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::CONFLICT,
        "a retired number came across as retired, not as free"
    );
    assert_eq!(res.code(), "number_retired");
}

/// An archive that collides with *itself* is a malformed archive, not a conflict with the world:
/// the target inventory is new, so nothing of anyone else's can be in its way. A 409 here would
/// send a client to look at an item that does not exist.
#[sqlx::test]
async fn an_archive_that_claims_one_string_twice_is_a_422_that_names_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    create_item(&app, &s, inv, json!({ "name": "A", "tags": ["shelf-3"] })).await;
    create_item(&app, &s, inv, json!({ "name": "B" })).await;
    let archive = export_archive(&app, &s, inv).await;
    // Give B the same tag by rewriting the manifest: only a hand-edited archive can do this.
    let archive = rewrite_manifest(&archive, |doc| {
        let items = doc["items"].as_array_mut().unwrap();
        items[1]["tags"] = json!(["shelf-3"]);
    });

    let before = app.get("/inventories", &s.token).await.json();
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.code(), "validation_failed");
    assert!(
        field_messages(&res)
            .iter()
            .any(|(_, m)| m.contains("shelf-3")),
        "the failure names the string, got {:?}",
        field_messages(&res)
    );
    assert_eq!(app.get("/inventories", &s.token).await.json(), before);
}

/// MUST-RUN mutation target, and the promise the clients repeat to a person in one sentence:
/// "nothing was created -- an import is all or nothing".
///
/// Fifty good items, and one retired number equal to the last item's number: the collision is the
/// last write the replay makes (decided question 20), after every item row, tag and number exists.
/// If the transaction were committed anywhere before it, this is the test that finds it.
#[sqlx::test]
async fn an_archive_that_fails_after_its_last_item_leaves_nothing_behind(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for n in 0..50 {
        create_item(
            &app,
            &s,
            inv,
            json!({ "name": format!("Thing {n}"), "tags": [format!("t{n}")],
                    "number": format!("n-{n:03}") }),
        )
        .await;
    }
    let archive = export_archive(&app, &s, inv).await;
    let broken = manifest_only(&rewrite_manifest(&archive, |doc| {
        doc["retired_numbers"] = json!(["n-049"]);
    }));

    let before = app.get("/inventories", &s.token).await.json();
    let before_items: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&app.state.pool)
        .await
        .unwrap();

    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", broken)
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "a number claimed twice is a 422: {}",
        res.text()
    );
    assert!(
        field_messages(&res)
            .iter()
            .any(|(field, _)| field == "retired_numbers[0]"),
        "the failure names the retired number: {:?}",
        field_messages(&res)
    );

    let after = app.get("/inventories", &s.token).await.json();
    assert_eq!(
        after, before,
        "a failed import must leave the caller's inventories untouched"
    );
    let after_items: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&app.state.pool)
        .await
        .unwrap();
    assert_eq!(
        after_items, before_items,
        "not one item row survives a failed import"
    );
    let orphan_tags: i64 = sqlx::query_scalar(
        "select count(*) from item_tags where inventory_id not in (select id from inventories)",
    )
    .fetch_one(&app.state.pool)
    .await
    .unwrap();
    assert_eq!(orphan_tags, 0);
}

/// MUST-RUN mutation target, and issue #207's acceptance test as issue #281 reshaped it: export,
/// import `inventory.json` alone, send each photograph of a live item to the item the id map
/// names -- exactly what the clients do -- and export again. The two documents are equal apart
/// from the ids, the envelope, and the two stated rules: a trashed item's photograph is not
/// brought across (decided question 8), and an item whose photograph arrived says it was changed
/// when it did (decided question 9).
#[sqlx::test]
async fn a_seeded_inventory_survives_export_import_photos_export(pool: PgPool) {
    use base64::Engine as _;
    use time::format_description::well_known::Rfc3339;

    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let png = || json!({ "base64": png_base64(), "mime": "image/png" });

    // A box, a child in it, a trashed item, a live and a trashed photograph, a retired number, a
    // custom number, properties and tags. Everything the format can carry.
    let box_a = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Box A", "tags": ["shelf-3"] }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inside A", "parent_id": box_a, "description": "long",
                "quantity": 4, "properties": { "colour": "blue" } }),
    )
    .await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Numbered", "number": "shelf-9" }),
    )
    .await;
    let trashed = create_item(&app, &s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    create_item(&app, &s, inv, json!({ "name": "Pic", "image": png() })).await;
    let trashed_pic = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Trashed pic", "image": png() }),
    )
    .await;
    app.delete(&format!("/inventories/{inv}/items/{trashed_pic}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let doomed = create_item(&app, &s, inv, json!({ "name": "Doomed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("/inventories/{inv}/trash/{doomed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let first = export_archive(&app, &s, inv).await;
    let a = entries(&first);
    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            manifest_only(&first),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv: uuid::Uuid = made["inventory"]["id"].as_str().unwrap().parse().unwrap();

    // The client's half: every photograph of a live item, one PATCH each, to the mapped item.
    let manifest: serde_json::Value = serde_json::from_slice(&a["inventory.json"]).unwrap();
    let mut sent = 0;
    for item in manifest["items"].as_array().unwrap() {
        let Some(entry) = item["image"].as_str() else {
            continue;
        };
        if !item["deleted_at"].is_null() {
            continue;
        }
        let target = made["ids"][item["id"].as_str().unwrap()]
            .as_str()
            .expect("every item is mapped")
            .to_owned();
        let image = base64::engine::general_purpose::STANDARD.encode(&a[entry]);
        app.patch(
            &format!("/inventories/{new_inv}/items/{target}"),
            &s.token,
            json!({ "image": { "base64": image, "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::OK);
        sent += 1;
    }
    assert_eq!(sent, 1, "one live photograph in the seed");

    let second = export_archive(&app, &s, new_inv).await;
    let b = entries(&second);
    let photos = |e: &std::collections::BTreeMap<String, Vec<u8>>| -> Vec<Vec<u8>> {
        e.iter()
            .filter(|(k, _)| *k != "inventory.json")
            .map(|(_, v)| v.clone())
            .collect()
    };
    assert_eq!(
        photos(&a).len(),
        2,
        "the source has a live and a trashed photograph"
    );
    assert_eq!(
        photos(&b),
        vec![png_bytes()],
        "the live photograph arrived byte for byte, and only it"
    );

    let mut first: serde_json::Value = serde_json::from_slice(&a["inventory.json"]).unwrap();
    let mut second: serde_json::Value = serde_json::from_slice(&b["inventory.json"]).unwrap();
    assert_eq!(
        first["retired_numbers"], second["retired_numbers"],
        "the numbers nobody holds came across"
    );
    // Decided question 9, made visible before `normalise` erases it: the photographed item moved.
    let pic_updated = |doc: &serde_json::Value| {
        let at = doc["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|i| i["name"] == "Pic")
            .expect("Pic is in the document")["updated_at"]
            .as_str()
            .unwrap()
            .to_owned();
        time::OffsetDateTime::parse(&at, &Rfc3339).expect("an RFC 3339 time")
    };
    assert!(
        pic_updated(&second) > pic_updated(&first),
        "a photograph arrives as an edit"
    );
    // Decided question 8: a trashed item's photograph is not brought across.
    for item in first["items"].as_array_mut().unwrap() {
        if !item["deleted_at"].is_null() {
            item["image"] = json!(null);
        }
    }
    normalise(&mut first);
    normalise(&mut second);
    assert_eq!(
        first, second,
        "the two documents differ by more than ids, the envelope and the two stated rules"
    );
}

/// MUST-RUN mutation target. The id map is how every photograph finds its item after the import,
/// so it names every item the archive carried -- the trashed one too -- by the archive's own id,
/// and points only into the inventory this import made. On this server the archive's ids are
/// live items of the inventory the export came from, which is exactly the inventory a map that
/// echoed them back would send the photographs into.
#[sqlx::test]
async fn the_id_map_names_every_archive_item_and_only_items_of_the_new_inventory(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let box_a = create_item(&app, &s, inv, json!({ "name": "Box A" })).await;
    let inside = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inside", "parent_id": box_a }),
    )
    .await;
    let trashed = create_item(&app, &s, inv, json!({ "name": "Trashed" })).await;
    app.delete(&format!("/inventories/{inv}/items/{trashed}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let archive = export_archive(&app, &s, inv).await;

    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    let new_inv = made["inventory"]["id"].as_str().expect("an id").to_owned();
    let ids = made["ids"].as_object().expect("ids is an object");

    let keys: std::collections::BTreeSet<String> = ids.keys().cloned().collect();
    let want: std::collections::BTreeSet<String> = [box_a, inside, trashed]
        .iter()
        .map(|u| u.to_string())
        .collect();
    assert_eq!(
        keys, want,
        "every archive item is mapped, the trashed one included, and nothing else"
    );
    for (archive_id, item_id) in ids {
        let item_id = item_id.as_str().expect("a mapped id is a string");
        assert_ne!(
            item_id, archive_id,
            "an import never reuses the archive's ids"
        );
        let owner: uuid::Uuid = sqlx::query_scalar("select inventory_id from items where id = $1")
            .bind(item_id.parse::<uuid::Uuid>().expect("a uuid"))
            .fetch_one(&app.state.pool)
            .await
            .expect("the mapped item exists");
        assert_eq!(
            owner.to_string(),
            new_inv,
            "every mapped id is an item of the inventory the import made"
        );
    }
}

/// What the clients send from now on: `inventory.json` alone. Every item arrives, with its
/// place in the tree, and no photograph -- the id map in the answer is how each photograph
/// finds its item afterwards, one `PATCH` at a time.
#[sqlx::test]
async fn an_archive_of_the_manifest_alone_imports_every_item_without_photos(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let pic = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    create_item(&app, &s, inv, json!({ "name": "Plain" })).await;
    let archive = export_archive(&app, &s, inv).await;
    assert!(
        entries(&archive).contains_key(&format!("images/{pic}.png")),
        "the fixture export carries the photograph the import will not"
    );

    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            manifest_only(&archive),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 2);
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let new_pic = made["ids"][pic.to_string()]
        .as_str()
        .expect("the photographed item is mapped")
        .to_owned();
    app.get(
        &format!("/inventories/{new_inv}/items/{new_pic}/image"),
        &s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}

/// The web writes the import's one-entry archive itself (`ui/web/src/lib/zip.ts`, no dependency).
/// These are that writer's exact bytes for the web fixture's manifest, produced on 2026-09-21 and
/// pinned here, so the layout it chose -- the UTF-8 flag, a 1980 date, sizes in the local header
/// and no data descriptor, `deflate-raw` from `CompressionStream` -- is proved against this
/// server's reader and not only against its own. Android's is `java.util.zip`'s, which flow 23
/// sends through the real server on every run.
#[sqlx::test]
async fn the_web_clients_one_entry_archive_is_one_this_server_reads(pool: PgPool) {
    use base64::Engine as _;
    const WEB_ZIP: &[&str] = &[
        "UEsDBBQAAAgIAAAAIQAF0y5eeAEAADMGAAAOAAAAaW52ZW50b3J5Lmpzb27Vk01LxDAQhv+KvOdU0674kaMnQcGL",
        "J2VZss3sGkiTmKa6y9L/Lmm7fiBoi6AYQsoM72Rmnkx3WLlQyQiBKI0KLqONdyGC4YlCrZ2FyBl6J6lFpyx4cZLx",
        "86zIb3MueNp3eCdabiFw82wpgEHbJ7LRhS3EDlpBgOdnq+NlUWacc56dpuMsHfxt5WCwsiIIXLqKktVUSwrariEg",
        "m+iSizZx0fshZgyBmpoGRw2xkqYmhjKQ/FQ5f195y1DREHS/g9K1N3K7GPLv+wjOJNN1ZjtP6aIOpN4S3s8ZdKSq",
        "v2ZsqxIMXgaycZFCbGPMa+8XbgMGRXUZtI/dYwAMj420Ucdt9zR7AOjvTeSiXA/l+OA8haiphti1Y2AwNF59q1Fk",
        "aK/pK9aVXKeSu299NKbxQ2/XaNl4VMuPqMbSHWBey8pPpVn8Lc1kTAFUfjFLN0YdlA9Sh9EM+vDfbf9Vk/MPmunj",
        "VU4eL/Wj8bqiGA1NHbDZv/ldVc9z3r4AUEsBAhQAFAAACAgAAAAhAAXTLl54AQAAMwYAAA4AAAAAAAAAAAAAAAAA",
        "AAAAAGludmVudG9yeS5qc29uUEsFBgAAAAABAAEAPAAAAKQBAAAAAA==",
    ];
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let body = base64::engine::general_purpose::STANDARD
        .decode(WEB_ZIP.concat())
        .expect("the pinned archive is base64");
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", body)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 3, "A, B and D arrive live");
    assert_eq!(made["trashed"], 1, "C arrives in the trash");
    assert_eq!(made["ids"].as_object().expect("ids").len(), 4);
}

/// The contract says what the route does now: 12 MiB, `inventory.json` alone, no photograph and so
/// no pixel budget, and no `photos` count in the answer.
#[sqlx::test]
async fn the_document_describes_an_import_of_the_manifest_alone(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let op = &doc["paths"]["/api/v1/inventories/import"]["post"];
    let too_large = op["responses"]["413"]["description"]
        .as_str()
        .unwrap_or_default();
    assert!(too_large.contains("12 MiB"), "{too_large}");
    assert!(!too_large.contains("pixels"), "{too_large}");
    assert!(
        op["requestBody"]["description"]
            .as_str()
            .unwrap_or_default()
            .contains("inventory.json alone")
    );
    let summary = &doc["components"]["schemas"]["ImportSummary"];
    assert!(
        summary["properties"]["photos"].is_null(),
        "the photos count is gone"
    );
    assert!(summary["properties"]["ids"].is_object());
}

/// What "equal apart from ids" means, made explicit, in two passes. First every `parent_id` is
/// replaced by the parent's *name*, because which item is the parent is data even though the id
/// is not; only then are the ids erased. Erasing them first would let a flattened tree pass,
/// which is exactly what this comparison exists to catch. The envelope's `exported_at` and the
/// `image` entry name (which carries an id) go too; everything else -- names, descriptions,
/// quantities, properties, tags, numbers, retired numbers, `created_at`, `updated_at`,
/// `deleted_at`, the numbering settings -- is compared exactly. The `updated_at` of an item with a
/// photograph goes too: the photograph arrives by `PATCH` after the import, and a `PATCH` is an
/// edit (decided question 9), which the round trip asserts moved forward before this erases it.
fn normalise(doc: &mut serde_json::Value) {
    doc["exported_at"] = json!(null);
    doc["inventory"]["id"] = json!(null);
    let items = doc["items"].as_array_mut().expect("items");
    let names: std::collections::BTreeMap<String, String> = items
        .iter()
        .map(|i| {
            (
                i["id"].as_str().unwrap_or_default().to_owned(),
                i["name"].as_str().unwrap_or_default().to_owned(),
            )
        })
        .collect();
    for item in items.iter_mut() {
        let parent = item["parent_id"].as_str().unwrap_or_default().to_owned();
        item["parent_id"] = json!(names.get(&parent));
        item["id"] = json!(null);
        // Decided question 9: a photograph arrives by PATCH after the import, and a PATCH is an
        // edit. Asserted to have moved forward before this erases it.
        if !item["image"].is_null() {
            item["updated_at"] = json!(null);
        }
        item["image"] = json!(!item["image"].is_null());
    }
    items.sort_by(|x, y| x["name"].as_str().cmp(&y["name"].as_str()));
}

/// The import cooldown, cleared, so one test can import more than once.
async fn clear_import_cooldown(pool: &PgPool, user_id: uuid::Uuid) {
    sqlx::query("update users set last_import_at = null where id = $1")
        .bind(user_id)
        .execute(pool)
        .await
        .unwrap();
}

/// **MUST-RUN (data), sweep 2026-12-23 #1.** An archive that says "a live item inside a trashed
/// box" -- an export taken while the box was trashed and restored, or a hand edit -- used to be
/// replayed as exactly that, and purging the box (whose trash entry said `contains: 0`) or the
/// hourly sweep then cascaded into the live item. The item goes into the trash with its box now,
/// in the box's deletion group, as trashing the box would have taken it.
/// Mutation: use `item.deleted_at` alone in `replay::inventory_and_items` (drop
/// `.or(parent_deleted)`) -> Inner arrives live and the deletion ids differ.
#[sqlx::test]
async fn a_live_item_inside_a_trashed_box_arrives_in_the_trash_with_the_box(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let box_id = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
    let inner = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Inner", "parent_id": box_id }),
    )
    .await;
    let leaf = create_item(&app, &s, inv, json!({ "name": "Leaf", "parent_id": inner })).await;
    app.delete(&format!("/inventories/{inv}/items/{box_id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let archive = export_archive(&app, &s, inv).await;
    // What the racing export wrote: the box trashed, everything inside it live.
    let doctored = rewrite_manifest(&archive, |doc| {
        for item in doc["items"].as_array_mut().unwrap() {
            if item["id"] != json!(box_id) {
                item["deleted_at"] = serde_json::Value::Null;
            }
        }
    });
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", doctored)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 0, "nothing live: all three are in the trash");
    assert_eq!(made["trashed"], 3);
    let new = |old: uuid::Uuid| {
        made["ids"][old.to_string()]
            .as_str()
            .unwrap()
            .parse::<uuid::Uuid>()
            .unwrap()
    };
    let rows: Vec<(Option<uuid::Uuid>,)> =
        sqlx::query_as("select deletion_id from items where id = any($1)")
            .bind(vec![new(box_id), new(inner), new(leaf)])
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(rows.len(), 3);
    assert!(rows[0].0.is_some(), "trashed");
    assert!(
        rows.iter().all(|r| r.0 == rows[0].0),
        "one deletion group, so restoring the box restores all three: {rows:?}"
    );
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let trash = app
        .get(&format!("/inventories/{new_inv}/trash"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(trash.as_array().unwrap().len(), 1, "one root: the box");
    assert_eq!(
        trash[0]["contains"], 2,
        "and the trash says what purging it takes"
    );
}

/// **MUST-RUN (data), sweep 2026-12-23 #2.** A custom number that looks like the counter's last
/// one -- `999-999`, typed by a person -- used to carry the restored inventory's counter to
/// 1 000 000, and every create without a number then answered 409 `numbers_exhausted`. The
/// counter is the archive's now, and the walk skips whatever the archive holds.
/// Mutation: put back `update inventories set next_number = greatest(next_number, <highest>)` in
/// `replay::retired_numbers` (as before the fix) -> the create is a 409.
#[sqlx::test]
async fn a_custom_number_at_the_end_of_the_space_does_not_exhaust_the_restored_counter(
    pool: PgPool,
) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    create_item(&app, &s, inv, json!({ "name": "Counted" })).await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Typed", "number": "999-999" }),
    )
    .await;
    let before = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .json();
    assert_eq!(
        before["next_number"], 1,
        "the source keeps numbering normally"
    );

    let archive = export_archive(&app, &s, inv).await;
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["inventory"]["next_number"], 1, "the archive's counter");
    let new_inv = made["inventory"]["id"].as_str().unwrap().to_owned();
    let created = app
        .post(
            &format!("/inventories/{new_inv}/items"),
            &s.token,
            json!({ "name": "After the restore" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["number"], "000-001");
    // And a number the archive holds is still never reissued: one more item past a hand-set
    // counter of 0 skips both `000-000` and `000-001`.
    app.patch(
        &format!("/inventories/{new_inv}"),
        &s.token,
        json!({ "name": made["inventory"]["name"], "next_number": 0 }),
    )
    .await
    .expect(StatusCode::OK);
    let next = app
        .post(
            &format!("/inventories/{new_inv}/items"),
            &s.token,
            json!({ "name": "Wound back" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(next["number"], "000-002");
}

/// Sweep 2026-12-23 #4: `default_warranty_months` was lost on the round trip -- every restored
/// inventory said 24. It travels now, inside version 2 as an optional field: an archive without
/// it (every export written before) still imports, with the default, and an out-of-range value is
/// a 422 naming it rather than the column check's 500.
/// Mutation: drop `default_warranty_months = $3` from the `update inventories` in
/// `replay::inventory_and_items` -> the restored inventory says 24, not 36.
#[sqlx::test]
async fn the_warranty_default_survives_the_round_trip_and_old_archives_still_import(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let inventory = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .json();
    let name = inventory["name"].clone();
    app.patch(
        &format!("/inventories/{inv}"),
        &s.token,
        json!({ "name": name, "default_warranty_months": 36 }),
    )
    .await
    .expect(StatusCode::OK);
    let archive = export_archive(&app, &s, inv).await;
    let doc: serde_json::Value =
        serde_json::from_slice(&entries(&archive)["inventory.json"]).unwrap();
    assert_eq!(doc["version"], 2, "an additive field, not a new version");
    assert_eq!(doc["inventory"]["default_warranty_months"], 36);

    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            archive.clone(),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["inventory"]["default_warranty_months"], 36);

    clear_import_cooldown(&pool, s.user_id).await;
    let old = rewrite_manifest(&archive, |doc| {
        doc["inventory"]
            .as_object_mut()
            .unwrap()
            .remove("default_warranty_months");
    });
    let made = app
        .post_bytes("/inventories/import", &s.token, "application/zip", old)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["inventory"]["default_warranty_months"], 24);

    clear_import_cooldown(&pool, s.user_id).await;
    let wrong = rewrite_manifest(&archive, |doc| {
        doc["inventory"]["default_warranty_months"] = json!(121);
    });
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", wrong)
        .await;
    res.expect_invalid("inventory.default_warranty_months");
}

/// The body is read before the single import slot is taken, under a deadline of its own (security
/// review 2026-12-25): a client trickling its upload used to hold the slot, and every other
/// import on the server at 503, for the route's whole ten minutes.
/// **MUST-RUN.** Mutations: take `import_slots` before the spool again -> the second account's
/// import is a 503; drop the upload deadline -> the slow request is not a 408 inside 30 s.
#[sqlx::test]
async fn a_slow_upload_holds_no_slot_and_ends_at_its_deadline(pool: PgPool) {
    use axum::body::{Body, Bytes};
    use futures_lite::StreamExt;
    use std::time::Duration;
    use tower::ServiceExt;

    let config = taldro::config::Config {
        import_upload_deadline: Duration::from_secs(3),
        ..taldro::config::Config::for_tests()
    };
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let other = fresh_user(&app, &s).await;
    let archive = manifest_only(&export_archive(&app, &s, s.inventory_id).await);

    // Two bytes, then nothing, for ever.
    let trickle = futures_lite::stream::once(Ok::<_, std::io::Error>(Bytes::from_static(b"PK")))
        .chain(futures_lite::stream::pending());
    let req = http::Request::post(import::IMPORT_PATH)
        .header("authorization", format!("Bearer {}", s.token))
        .header("content-type", "application/zip")
        .body(Body::from_stream(trickle))
        .unwrap();
    let slow = tokio::spawn(app.router.clone().oneshot(req));
    tokio::time::sleep(Duration::from_millis(300)).await;

    let res = app
        .post_bytes(
            "/inventories/import",
            &other.token,
            "application/zip",
            archive,
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::CREATED,
        "a trickling upload kept another account out: {}",
        res.text()
    );

    let slow = tokio::time::timeout(Duration::from_secs(30), slow)
        .await
        .expect("the trickling upload was not cut off")
        .unwrap()
        .unwrap();
    assert_eq!(slow.status(), StatusCode::REQUEST_TIMEOUT);
}

/// Retired numbers are written in one statement now, and a duplicate is still named by its index
/// -- judged on the tag key, so `R-1` after `r-1` is the same number.
/// Mutation: drop `r.rn > 1 or` from the collision query -> the archive imports (201).
#[sqlx::test]
async fn a_retired_number_listed_twice_in_another_case_is_named(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "A" })).await;
    let archive = manifest_only(&rewrite_manifest(
        &export_archive(&app, &s, s.inventory_id).await,
        |doc| doc["retired_numbers"] = json!(["r-1", "q-2", "R-1"]),
    ));
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    assert!(
        field_messages(&res)
            .iter()
            .any(|(field, _)| field == "retired_numbers[2]"),
        "{:?}",
        field_messages(&res)
    );
}

/// An account owns at most `TALDRO_INVENTORY_LIMIT` inventories, whether it makes them by hand or
/// by importing (security review 2026-12-25).
/// **MUST-RUN.** Mutation: drop `lock_inventory_limit` from `create_inventory` -> the third
/// create is a 201.
#[sqlx::test]
async fn the_inventory_limit_refuses_a_create_and_an_import_past_it(pool: PgPool) {
    let app = App::with_config(
        pool,
        taldro::config::Config::for_tests_with_inventory_limit(2),
    );
    let s = bootstrap(&app).await;
    let archive = manifest_only(&export_archive(&app, &s, s.inventory_id).await);
    app.post("/inventories", &s.token, json!({ "name": "Garage" }))
        .await
        .expect(StatusCode::CREATED);
    let before = app.get("/inventories", &s.token).await.json();

    let res = app
        .post("/inventories", &s.token, json!({ "name": "Cellar" }))
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(
        res.json()["error"]["details"],
        json!({ "reason": "inventory_limit", "limit": 2 })
    );
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", archive)
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "inventory_limit");
    assert_eq!(app.get("/inventories", &s.token).await.json(), before);
}
