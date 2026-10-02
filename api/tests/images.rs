use crate::common;

use common::*;
use http::{HeaderMap, StatusCode};
use serde_json::json;
use sqlx::PgPool;

/// A conditional GET. The shared harness sends no `if-none-match`, so this one builds the
/// request itself and answers with the status and the headers, never the bytes.
async fn conditional_get(
    app: &App,
    url: &str,
    token: &str,
    if_none_match: &str,
) -> (StatusCode, HeaderMap) {
    let req = http::Request::get(url)
        .header("authorization", format!("Bearer {token}"))
        .header("if-none-match", if_none_match)
        .body(axum::body::Body::empty())
        .unwrap();
    let res = tower::ServiceExt::oneshot(app.router.clone(), req)
        .await
        .unwrap();
    (res.status(), res.headers().clone())
}

#[sqlx::test]
async fn create_with_image_stores_it_and_serves_full_and_thumb(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({
                "name": "Pic", "image": { "base64": png_base64(), "mime": "image/bogus" }
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    let item = res.json();
    let id = res.id();
    assert_eq!(
        item["image"]["mime"], "image/png",
        "mime is sniffed, not trusted"
    );
    assert_eq!(item["image"]["width"], 4);
    assert_eq!(item["image"]["height"], 2);
    assert!(item["image"]["size"].as_i64().unwrap() > 0);
    let url = item["image"]["url"].as_str().unwrap().to_owned();
    let thumb_url = item["image"]["thumb_url"].as_str().unwrap().to_owned();
    assert!(url.starts_with(&format!("/api/v1/inventories/{inv}/items/{id}/image?v=")));
    assert!(thumb_url.ends_with("&size=thumb"));

    let full = app
        .req("GET", &url, Some(&s.token), None)
        .await
        .expect(StatusCode::OK);
    assert_eq!(full.headers["content-type"], "image/png");
    assert_eq!(
        full.headers["cache-control"],
        "private, max-age=31536000, immutable"
    );
    let etag = full.headers["etag"].to_str().unwrap().to_owned();
    assert!(etag.starts_with('"'));
    assert_eq!(
        &full.body[..8],
        &[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]
    );

    let thumb = app
        .req("GET", &thumb_url, Some(&s.token), None)
        .await
        .expect(StatusCode::OK);
    assert_eq!(thumb.headers["content-type"], "image/jpeg");
    assert_eq!(&thumb.body[..2], &[0xFF, 0xD8]);
    assert_ne!(thumb.headers["etag"], full.headers["etag"]);

    let (status, _) = conditional_get(&app, &url, &s.token, &etag).await;
    assert_eq!(status, StatusCode::NOT_MODIFIED);
}

/// The image route answers an undeclared query parameter exactly as it answers without one: the
/// same status, the same bytes, the same validators. The CI fuzz job sent it one (issue #315) and
/// took the 200 for a breach, because Schemathesis reads a parameter list as closed; the document
/// says the opposite, for every operation, and `scripts/schemathesis.toml` tells the fuzzer so.
/// The two parameters the route declares still do what they say: `size=thumb` is the thumbnail
/// with extras beside it too, so an ignored parameter can never shadow a declared one.
/// Mutation (M2): add `#[serde(deny_unknown_fields)]` to `ImageQuery` -> the first request with an
/// extra parameter answers 400 `bad_request` and `expect(StatusCode::OK)` fails.
#[sqlx::test]
async fn an_undeclared_query_parameter_is_ignored_and_never_refused(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    // The fuzz job's own parameter, repeated and carrying a C0 control character, and a cache key
    // of the kind a client would really add.
    let extra = "cache=1&O=%F2%BF%8D%96%F1%BF%84%8F&O=%15";
    for (key, mime) in [("url", "image/png"), ("thumb_url", "image/jpeg")] {
        let url = item["image"][key].as_str().unwrap().to_owned();
        let plain = app
            .req("GET", &url, Some(&s.token), None)
            .await
            .expect(StatusCode::OK);
        // After the declared parameters and before them.
        let (path, declared) = url.split_once('?').expect("the URL carries `v`");
        for padded in [
            format!("{path}?{declared}&{extra}"),
            format!("{path}?{extra}&{declared}"),
        ] {
            let res = app
                .req("GET", &padded, Some(&s.token), None)
                .await
                .expect(StatusCode::OK);
            assert_eq!(res.headers["content-type"], mime, "{padded}");
            assert_eq!(res.headers["etag"], plain.headers["etag"], "{padded}");
            assert_eq!(res.body, plain.body, "{padded}");
        }
    }
}

/// `If-None-Match` is a list, not one opaque string: every entry is compared, `W/` is stripped
/// before comparing, and a bare `*` matches whatever the server holds. A 304 repeats the
/// validators the 200 sent, so the next revalidation can use the same ones.
#[sqlx::test]
async fn not_modified_repeats_the_validators_and_matches_any_list_entry(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let url = item["image"]["url"].as_str().unwrap().to_owned();
    let thumb_url = item["image"]["thumb_url"].as_str().unwrap().to_owned();
    let full = app
        .req("GET", &url, Some(&s.token), None)
        .await
        .expect(StatusCode::OK);
    let etag = full.headers["etag"].to_str().unwrap().to_owned();

    for header in [
        etag.clone(),
        format!("W/{etag}"),
        format!("\"other\", {etag}"),
        format!("W/\"other\",{etag} , \"third\""),
        "*".to_owned(),
    ] {
        let (status, headers) = conditional_get(&app, &url, &s.token, &header).await;
        assert_eq!(status, StatusCode::NOT_MODIFIED, "{header}");
        assert_eq!(headers["etag"], full.headers["etag"], "{header}");
        assert_eq!(
            headers["cache-control"], full.headers["cache-control"],
            "{header}"
        );
    }

    let (status, _) = conditional_get(&app, &url, &s.token, "\"other\", W/\"third\"").await;
    assert_eq!(
        status,
        StatusCode::OK,
        "no entry matches, so the bytes come"
    );

    let (status, _) = conditional_get(&app, &thumb_url, &s.token, &etag).await;
    assert_eq!(
        status,
        StatusCode::OK,
        "the thumbnail has its own ETag, so the full-size one must not match it"
    );
}

#[sqlx::test]
async fn exif_orientation_is_applied(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({
                "name": "Rotated", "image": { "base64": jpeg_orientation6_base64(), "mime": "image/jpeg" }
            }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(item["image"]["mime"], "image/jpeg");
    assert_eq!(item["image"]["width"], 2, "4x2 rotated 90 degrees is 2x4");
    assert_eq!(item["image"]["height"], 4);
}

#[sqlx::test]
async fn patch_replaces_and_null_removes(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = create_item(&app, &s, inv, json!({ "name": "X" })).await;
    let path = format!("/inventories/{inv}/items/{id}");
    let res = app.get(&format!("{path}/image"), &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], "image");

    let item = app
        .patch(
            &path,
            &s.token,
            json!({ "image": { "base64": png_base64(), "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let v1 = item["image"]["url"].as_str().unwrap().to_owned();
    let item = app
        .patch(&path, &s.token, json!({ "name": "Renamed" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        item["image"]["url"], v1,
        "patching other fields keeps the image"
    );

    // A second image on the same item takes the upsert's conflict branch: the row is replaced,
    // metadata and stored bytes alike.
    let item = app
        .patch(
            &path,
            &s.token,
            json!({ "image": { "base64": jpeg_orientation6_base64(), "mime": "image/jpeg" } }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(item["image"]["mime"], "image/jpeg");
    assert_eq!(item["image"]["width"], 2);
    assert_eq!(item["image"]["height"], 4);
    assert_ne!(
        item["image"]["url"].as_str().unwrap(),
        v1,
        "two writes inside one second must not share a cache-busted URL"
    );
    let served = app
        .get(&format!("{path}/image"), &s.token)
        .await
        .expect(StatusCode::OK);
    assert_eq!(served.headers["content-type"], "image/jpeg");
    assert_eq!(
        &served.body[..2],
        &[0xFF, 0xD8],
        "the bytes were replaced too"
    );

    let item = app
        .patch(&path, &s.token, json!({ "image": null }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(item["image"].is_null());
    let res = app.get(&format!("{path}/image"), &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.code(), "not_found");
    assert_eq!(res.json()["error"]["details"]["resource"], "image");
}

#[sqlx::test]
async fn bad_images_are_rejected_with_the_right_codes(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let path = format!("/inventories/{inv}/items");

    let res = app
        .post(
            &path,
            &s.token,
            json!({ "name": "X", "image": { "base64": "not base64!!", "mime": "image/png" } }),
        )
        .await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
    assert_eq!(res.code(), "bad_request");

    let text = base64::Engine::encode(
        &base64::engine::general_purpose::STANDARD,
        b"hello, not an image",
    );
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "name": "X", "image": { "base64": text, "mime": "image/png" } }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNSUPPORTED_MEDIA_TYPE);
    assert_eq!(res.code(), "unsupported_media_type");

    let gif = base64::Engine::encode(
        &base64::engine::general_purpose::STANDARD,
        b"GIF89a\x01\x00\x01\x00\x00\x00\x00;",
    );
    let res = app
        .post(
            &path,
            &s.token,
            json!({ "name": "X", "image": { "base64": gif, "mime": "image/gif" } }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNSUPPORTED_MEDIA_TYPE);
    assert_eq!(res.code(), "unsupported_media_type");

    // The 413 under test is the image decoder's, so the payload has to fit between two limits:
    // over `max_image_bytes` (1 MiB) once decoded, and under `body_limit()` as base64 inside the
    // JSON document, or `DefaultBodyLimit` rejects it in the extractor and the decoder never runs.
    // 1_080_000 zero bytes are 1_440_000 base64 characters, ~23 KiB below the 1_463_637 byte
    // limit; the assertion below fails loudly if either limit moves.
    let big = base64::Engine::encode(
        &base64::engine::general_purpose::STANDARD,
        vec![0u8; 1_080_000],
    );
    let payload = json!({ "name": "X", "image": { "base64": big, "mime": "image/png" } });
    let limits = taldro::config::Config::for_tests();
    let sent = serde_json::to_vec(&payload).unwrap().len();
    assert!(
        sent < limits.body_limit(),
        "the payload must reach the decoder, but {sent} bytes is over the {} byte body limit",
        limits.body_limit()
    );
    assert!(1_080_000 > limits.max_image_bytes, "and still be oversized");
    let res = app.post(&path, &s.token, payload).await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE);
    assert_eq!(res.code(), "payload_too_large");

    let n = app.get(&path, &s.token).await.json()["items"]
        .as_array()
        .unwrap()
        .len();
    assert_eq!(n, 0, "a rejected image must not leave an item behind");
}

/// The image route is scoped to the inventory in its path, like every other item route. A member
/// of one inventory who puts its own inventory id in front of another inventory's item gets the
/// 404 an item without an image gets, never the bytes, for the thumbnail as for the original.
#[sqlx::test]
async fn an_image_is_not_served_through_another_inventory(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let home = s.inventory_id;
    let item = app
        .post(
            &format!("/inventories/{home}/items"),
            &s.token,
            json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .id();
    let elsewhere = create_inventory(&app, &s, "Elsewhere").await;
    let outsider = direct_member(&pool, elsewhere, "outsider@example.com", "viewer").await;

    for query in ["", "?size=thumb"] {
        let res = app
            .get(
                &format!("/inventories/{elsewhere}/items/{item}/image{query}"),
                &outsider.token,
            )
            .await;
        assert_eq!(
            res.status,
            StatusCode::NOT_FOUND,
            "image{query}: {} bytes of {:?} came back",
            res.body.len(),
            res.headers.get("content-type")
        );
        assert_eq!(res.code(), "not_found", "image{query}");
        assert_eq!(
            res.json()["error"]["details"]["resource"],
            "image",
            "image{query}"
        );
    }

    // The image is there to be had through the inventory that holds it.
    app.get(&format!("/inventories/{home}/items/{item}/image"), &s.token)
        .await
        .expect(StatusCode::OK);
}
