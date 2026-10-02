//! Archives nobody would write by accident.
//!
//! Every test here feeds the route something an attacker would send and asserts two things: a
//! 4xx that names what was wrong, and no inventory afterwards. A 500 on this route is a bug --
//! the fuzz job feeds it thousands of random bodies for exactly that reason -- and so is a 4xx
//! that leaves a row behind.

use crate::common;

use common::*;
use http::StatusCode;
use std::io::Write;

/// A zip built to order, with the `zip` crate rather than the `async_zip` the export writes with,
/// so a fixture cannot accidentally inherit a bug from the code under test.
fn zip_of(entries: &[(&str, &[u8])]) -> Vec<u8> {
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        for (name, bytes) in entries {
            w.start_file::<_, ()>(
                *name,
                zip::write::SimpleFileOptions::default()
                    .compression_method(zip::CompressionMethod::Deflated),
            )
            .expect("the fixture writes");
            w.write_all(bytes).expect("the fixture writes");
        }
        w.finish().expect("the fixture closes");
    }
    out.into_inner()
}

/// Every occurrence of `from` replaced by `to`, which must be the same length -- a zip is full
/// of byte offsets and a rename that moved them would produce a different kind of broken.
fn replace_all(bytes: &[u8], from: &[u8], to: &[u8]) -> Vec<u8> {
    assert_eq!(from.len(), to.len(), "a rename may not move an offset");
    let mut out = bytes.to_vec();
    for i in 0..out.len().saturating_sub(from.len() - 1) {
        if &out[i..i + from.len()] == from {
            out[i..i + to.len()].copy_from_slice(to);
        }
    }
    out
}

fn manifest(items: &str) -> String {
    format!(
        r#"{{"format":"taldro-export","version":1,
            "exported_at":"2026-09-18T10:00:00Z","exported_by":"Owner",
            "inventory":{{"id":"018f4b2c-0000-7000-8000-000000000001","name":"Home",
              "numbering":"auto","next_number":0,"reuse_numbers":false,
              "created_at":"2026-09-01T10:00:00Z"}},
            "members":[{{"display_name":"Owner","role":"owner"}}],
            "retired_numbers":[],"items":[{items}]}}"#
    )
}

/// **Finding 3.** A manifest larger than this server reads is a sentence, never a 500 and never a
/// parse. The census refuses it from the central directory's declared size, so the 33 MiB of
/// padding below is never extracted, never allocated and never handed to serde -- which is the
/// whole point, because on this pod it would not fit twice.
/// Mutation: raise `MAX_MANIFEST_BYTES` back to 64 MiB -> the archive is accepted, the padding is
/// extracted and parsed, and the status assertion reads 201.
#[sqlx::test]
async fn a_manifest_over_the_ceiling_is_a_sentence_and_never_a_500(pool: sqlx::PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    // Leading whitespace is legal JSON, so this document is *valid* and merely enormous: the
    // refusal has to come from its size and not from its shape.
    let ceiling = taldro::inventories::import::MAX_MANIFEST_BYTES as usize;
    let mut oversized = " ".repeat(ceiling + 1024);
    oversized.push_str(&manifest(""));
    let body = zip_of(&[("inventory.json", oversized.as_bytes())]);
    let before = app.get("/inventories", &s.token).await.json();
    assert!(
        body.len() < 1024 * 1024,
        "it deflates to nothing, which is exactly why the DECLARED size is what must be read"
    );
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", body)
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "a 500 here is the bug: {}",
        res.text()
    );
    assert_eq!(res.code(), "validation_failed");
    assert!(
        res.text().contains("inventory.json"),
        "the refusal names the entry: {}",
        res.text()
    );
    assert_eq!(
        app.get("/inventories", &s.token).await.json(),
        before,
        "a refused import leaves the caller's inventories exactly as they were"
    );
}

/// One item with a photograph, for the tests about the manifest and the archive disagreeing.
fn item_with_image(id: &str, image: &str) -> String {
    format!(
        r#"{{"id":"{id}","parent_id":null,"name":"Pic","description":"","quantity":1,
            "number":null,"tags":[],"properties":{{}},
            "created_at":"2026-09-01T10:00:00Z","updated_at":"2026-09-01T10:00:00Z",
            "deleted_at":null,"image":"{image}"}}"#
    )
}

/// Every hostile archive answers the same way: a 4xx, a code, and an inventory list that did not
/// move. Asserting both on every case is the point -- a 422 that left half an inventory behind
/// would pass a status assertion on its own.
async fn refused(app: &App, s: &Session, body: Vec<u8>, status: StatusCode, code: &str) -> Resp {
    let before = app.get("/inventories", &s.token).await.json();
    let res = app
        .post_bytes("/inventories/import", &s.token, "application/zip", body)
        .await
        .expect(status);
    assert_eq!(res.code(), code);
    assert_eq!(
        app.get("/inventories", &s.token).await.json(),
        before,
        "a refused import must leave nothing behind"
    );
    res
}

#[sqlx::test]
async fn a_body_that_is_not_a_zip_at_all_is_a_422_that_says_so(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    for body in [
        b"not a zip at all".to_vec(),
        vec![],
        b"PK\x03\x04truncated".to_vec(),
        vec![0xff; 4096],
    ] {
        // The cooldown is 60 s, so each case needs its own account rather than its own retry.
        let s = fresh_user(&app, &s).await;
        refused(
            &app,
            &s,
            body,
            StatusCode::UNPROCESSABLE_ENTITY,
            "validation_failed",
        )
        .await;
    }
}

#[sqlx::test]
async fn an_entry_that_names_a_path_is_refused_and_the_message_names_the_entry(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let body = zip_of(&[
        ("inventory.json", manifest("").as_bytes()),
        ("images/../../etc/passwd.jpg", b"whatever"),
    ]);
    let res = refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
    assert!(
        field_messages(&res)
            .iter()
            .any(|(field, _)| field == "images/../../etc/passwd.jpg"),
        "the failure has to name the entry, not just say the archive is bad: {:?}",
        field_messages(&res)
    );
}

#[sqlx::test]
async fn the_manifest_must_be_the_first_entry(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = "018f4b2c-0000-7000-8000-000000000002";
    let body = zip_of(&[
        (&format!("images/{id}.png"), &png_bytes()),
        ("inventory.json", manifest("").as_bytes()),
    ]);
    refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}

#[sqlx::test]
async fn an_archive_with_no_manifest_is_refused(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let body = zip_of(&[("readme.txt", b"hello")]);
    refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}

#[sqlx::test]
async fn a_duplicated_entry_name_is_refused(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    // The `zip` crate refuses to *write* two entries of one name, which is the writer being
    // sensible and no help at all here -- an attacker's zip is not written by this crate. So the
    // second entry is written under a name of exactly the same length and renamed in the bytes
    // afterwards: every local header and central-directory offset stays valid, and the archive
    // that arrives is the one a hostile client would send.
    let body = zip_of(&[
        ("inventory.json", manifest("").as_bytes()),
        ("inventory.jso1", manifest("").as_bytes()),
    ]);
    let body = replace_all(&body, b"inventory.jso1", b"inventory.json");
    refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}

/// MUST-RUN mutation target. One entry of zeros that deflates to almost nothing and declares
/// hundreds of megabytes. The assertion that matters is not only the status: it is that the answer
/// comes from the census -- the central directory's declared size -- and that not one byte of the
/// entry was inflated to reach it.
///
/// That is asserted by what was done, not by how long it took (#351): this test used to time the
/// request against 2 s, and went red once on a loaded build host whose single fsync has been
/// measured at 32 s. Instead the bomb's deflate stream is replaced by bytes no inflater accepts
/// (`0xFF`: a final block of the reserved type 3), keeping every header and the directory intact.
/// Any extraction, even of a single byte, now fails as "cannot be read", so the census's own
/// sentence is only reachable if nothing was extracted.
/// Mutation: delete the `declared > MAX_MANIFEST_BYTES` refusal in `archive::census` -> the entry
/// is read, the inflater meets the reserved block, and the field message reads "cannot be read: ..."
/// instead of "is larger than this server reads".
#[sqlx::test]
async fn a_ratio_bomb_is_refused_before_a_byte_is_extracted(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    // 500 MiB of zeros deflates to a few hundred kilobytes, and declares far more than
    // `MAX_MANIFEST_BYTES`.
    let zeros = vec![0u8; 500 * 1024 * 1024];
    let mut body = zip_of(&[("inventory.json", &zeros)]);
    assert!(
        body.len() < 1024 * 1024,
        "the fixture is the bomb, not the payload"
    );
    // The local header: signature, then the compressed size at 18 and the name and extra lengths at
    // 26 and 28; the entry's data follows the 30-byte header, its name and its extra field.
    assert_eq!(
        &body[..4],
        b"PK\x03\x04",
        "the archive starts with its one entry"
    );
    let le16 = |at: usize| u16::from_le_bytes([body[at], body[at + 1]]) as usize;
    let compressed = u32::from_le_bytes([body[18], body[19], body[20], body[21]]) as usize;
    let data = 30 + le16(26) + le16(28);
    assert!(compressed > 0 && data + compressed < body.len());
    body[data..data + compressed].fill(0xFF);

    let res = refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
    assert_eq!(
        field_messages(&res),
        vec![(
            "inventory.json".to_owned(),
            "is larger than this server reads".to_owned()
        )],
        "the census reads the central directory; it must not decompress the bomb to find out"
    );
}

#[sqlx::test]
async fn too_many_entries_is_refused_from_the_central_directory(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let mut entries: Vec<(String, Vec<u8>)> = vec![("inventory.json".into(), manifest("").into())];
    for n in 0..50_001u32 {
        entries.push((
            format!("images/018f4b2c-0000-7000-8000-{n:012}.png"),
            vec![],
        ));
    }
    let refs: Vec<(&str, &[u8])> = entries.iter().map(|(n, b)| (n.as_str(), &b[..])).collect();
    refused(
        &app,
        &s,
        zip_of(&refs),
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}

#[sqlx::test]
async fn a_content_type_that_is_not_a_zip_is_a_415(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let before = app.get("/inventories", &s.token).await.json();
    let res = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/json",
            vec![1, 2, 3],
        )
        .await
        .expect(StatusCode::UNSUPPORTED_MEDIA_TYPE);
    assert_eq!(res.code(), "unsupported_media_type");
    assert_eq!(app.get("/inventories", &s.token).await.json(), before);

    // Liberal on purpose: a client that sends the generic byte-stream type is not a client bug
    // worth a support round trip.
    let s2 = fresh_user(&app, &s).await;
    let res = app
        .post_bytes(
            "/inventories/import",
            &s2.token,
            "application/octet-stream",
            b"not a zip".to_vec(),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "octet-stream gets as far as the archive reader"
    );
}

#[sqlx::test]
async fn a_read_only_token_cannot_import(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let token = read_only_token(&app, &s).await;
    let res = app
        .post_bytes("/inventories/import", &token, "application/zip", vec![])
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    assert_eq!(res.json()["error"]["details"]["reason"], "token_read_only");
}

/// MUST-RUN mutation target. The ceiling, as a literal: a test that read the constant would
/// follow it anywhere, and the rule is "12 MiB" (decided question 2), not "whatever the constant
/// says". Twelve MiB and one byte of zeros is refused as too large before a byte of it is read as
/// a zip; at any larger ceiling the same body reaches the archive reader and is a 422 instead.
#[sqlx::test]
async fn a_body_one_byte_over_twelve_mebibytes_is_a_413_and_nothing_is_made(pool: sqlx::PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let before = app.get("/inventories", &s.token).await.json();
    let res = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            vec![0u8; 12 * 1024 * 1024 + 1],
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::PAYLOAD_TOO_LARGE,
        "got {}: {}",
        res.status,
        res.text()
    );
    assert_eq!(res.code(), "payload_too_large");
    assert_eq!(app.get("/inventories", &s.token).await.json(), before);

    // Exactly twelve MiB is not refused for its size: it reaches the reader, which says what is
    // wrong with it. The boundary is where an off-by-one would live.
    let s2 = fresh_user(&app, &s).await;
    let res = app
        .post_bytes(
            "/inventories/import",
            &s2.token,
            "application/zip",
            vec![0u8; 12 * 1024 * 1024],
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "got {}: {}",
        res.status,
        res.text()
    );
}

/// MUST-RUN mutation target. An archive that still carries photographs is what a client from
/// before issue #281 sends. It is refused, naming the first photograph and saying what to do
/// instead, rather than imported without them: "12 items, 0 photos" would lose every picture
/// without a word (decided question 1).
#[sqlx::test]
async fn an_archive_that_still_carries_photographs_is_refused_and_names_the_first_one(
    pool: sqlx::PgPool,
) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let id = "018f4b2c-0000-7000-8000-000000000002";
    let entry = format!("images/{id}.png");
    let body = zip_of(&[
        (
            "inventory.json",
            manifest(&item_with_image(id, &entry)).as_bytes(),
        ),
        (&entry, &png_bytes()),
    ]);
    let res = refused(
        &app,
        &s,
        body,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
    let fields = field_messages(&res);
    assert_eq!(
        fields.first().map(|(f, _)| f.as_str()),
        Some(entry.as_str()),
        "the refusal names the photograph: {fields:?}"
    );
    assert!(
        fields[0].1.contains("one at a time"),
        "and says what to do instead: {fields:?}"
    );
    // An old client shows this message and nothing else (issue #281, 2026-09-22): a 0.14.0 app
    // sends the whole archive and words a 422 from the API's own sentence, so the sentence is
    // what has to tell that person the way out.
    assert!(
        fields[0].1.contains("update the app"),
        "and tells a client from before #281 how to get past it: {fields:?}"
    );

    // A photograph no item claims is the same refusal, not a different one.
    let s2 = fresh_user(&app, &s).await;
    let stray = zip_of(&[
        ("inventory.json", manifest("").as_bytes()),
        (&entry, &png_bytes()),
    ]);
    refused(
        &app,
        &s2,
        stray,
        StatusCode::UNPROCESSABLE_ENTITY,
        "validation_failed",
    )
    .await;
}
