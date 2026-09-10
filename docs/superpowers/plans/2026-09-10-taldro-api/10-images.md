# Task 10: Images

**Files:**
- Create: `api/src/images/mod.rs`, `api/src/images/decode.rs`, `api/src/images/handlers.rs`
- Modify: `api/src/items/model.rs` (`ImageWrite`, `image` fields), `api/src/items/handlers.rs` (create and update), `api/src/items/mod.rs` (route), `api/src/lib.rs` (`pub mod images;`), `api/tests/common/mod.rs` (fixtures)
- Test: `api/tests/images.rs`

**Interfaces:**
- Consumes: `AppError::{PayloadTooLarge, UnsupportedMediaType, BadRequest}`, `Config::max_image_bytes`, `Member<R>`, `ItemPath`, `Patch<T>`.
- Produces: `DecodedImage`, `decode::{decode_base64, process}`, `images::{prepare, store, remove}`, `ImageWrite`. Route `GET /inventories/{inv}/items/{id}/image?size=thumb`.

- [ ] **Step 1: Fixtures and failing tests**

Integration tests are a separate crate, so they reach the `image` crate through a re-export: add `pub use image;` to `api/src/lib.rs` and use `taldro::image` in tests. `base64` is already listed under `[dev-dependencies]` since Task 1.

Append to `api/tests/common/mod.rs`:

```rust
use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use taldro::image::{ImageBuffer, Rgb, RgbImage};

fn red_4x2() -> RgbImage {
    ImageBuffer::from_fn(4, 2, |_, _| Rgb([255u8, 0, 0]))
}

/// 4x2 red PNG.
pub fn png_base64() -> String {
    let mut buf = std::io::Cursor::new(Vec::new());
    red_4x2().write_to(&mut buf, taldro::image::ImageFormat::Png).unwrap();
    STANDARD.encode(buf.into_inner())
}

/// 4x2 red baseline JPEG with a minimal EXIF APP1 segment declaring orientation 6 (rotate 90° CW).
/// After orientation the image is 2x4.
pub fn jpeg_orientation6_base64() -> String {
    let mut buf = std::io::Cursor::new(Vec::new());
    red_4x2().write_to(&mut buf, taldro::image::ImageFormat::Jpeg).unwrap();
    let jpeg = buf.into_inner();
    assert_eq!(&jpeg[..2], &[0xFF, 0xD8]);
    // APP1: marker, length (34), "Exif\0\0", TIFF header (II, 42, IFD at 8), 1 entry:
    // tag 0x0112 Orientation, type SHORT, count 1, value 6, then next-IFD 0.
    let app1: [u8; 36] = [
        0xFF, 0xE1, 0x00, 0x22, b'E', b'x', b'i', b'f', 0x00, 0x00,
        b'I', b'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
        0x01, 0x00,
        0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00,
    ];
    let mut out = Vec::with_capacity(jpeg.len() + app1.len());
    out.extend_from_slice(&jpeg[..2]);
    out.extend_from_slice(&app1);
    out.extend_from_slice(&jpeg[2..]);
    STANDARD.encode(out)
}
```

Create `api/tests/images.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn create_with_image_stores_it_and_serves_full_and_thumb(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({
        "name": "Pic", "image": { "base64": png_base64(), "mime": "image/bogus" }
    })).await.expect(StatusCode::CREATED);
    let item = res.json();
    let id = res.id();
    assert_eq!(item["image"]["mime"], "image/png", "mime is sniffed, not trusted");
    assert_eq!(item["image"]["width"], 4);
    assert_eq!(item["image"]["height"], 2);
    assert!(item["image"]["size"].as_i64().unwrap() > 0);
    let url = item["image"]["url"].as_str().unwrap().to_owned();
    let thumb_url = item["image"]["thumb_url"].as_str().unwrap().to_owned();
    assert!(url.starts_with(&format!("/api/v1/inventories/{inv}/items/{id}/image?v=")));
    assert!(thumb_url.ends_with("&size=thumb"));

    let full = app.req("GET", &url, Some(&s.token), None).await.expect(StatusCode::OK);
    assert_eq!(full.headers["content-type"], "image/png");
    assert_eq!(full.headers["cache-control"], "private, max-age=31536000, immutable");
    let etag = full.headers["etag"].to_str().unwrap().to_owned();
    assert!(etag.starts_with('"'));
    assert_eq!(&full.body[..8], &[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]);

    let thumb = app.req("GET", &thumb_url, Some(&s.token), None).await.expect(StatusCode::OK);
    assert_eq!(thumb.headers["content-type"], "image/jpeg");
    assert_eq!(&thumb.body[..2], &[0xFF, 0xD8]);
    assert_ne!(thumb.headers["etag"], full.headers["etag"]);

    let req = http::Request::get(&url).header("authorization", format!("Bearer {}", s.token)).header("if-none-match", etag)
        .body(axum::body::Body::empty()).unwrap();
    let res = tower::ServiceExt::oneshot(app.router.clone(), req).await.unwrap();
    assert_eq!(res.status(), StatusCode::NOT_MODIFIED);
}

#[sqlx::test]
async fn exif_orientation_is_applied(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = app.post(&format!("/inventories/{inv}/items"), &s.token, json!({
        "name": "Rotated", "image": { "base64": jpeg_orientation6_base64(), "mime": "image/jpeg" }
    })).await.expect(StatusCode::CREATED).json();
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
    assert_eq!(app.get(&format!("{path}/image"), &s.token).await.status, StatusCode::NOT_FOUND);

    let item = app.patch(&path, &s.token, json!({ "image": { "base64": png_base64(), "mime": "image/png" } })).await.expect(StatusCode::OK).json();
    let v1 = item["image"]["url"].as_str().unwrap().to_owned();
    let item = app.patch(&path, &s.token, json!({ "name": "Renamed" })).await.expect(StatusCode::OK).json();
    assert_eq!(item["image"]["url"], v1, "patching other fields keeps the image");

    let item = app.patch(&path, &s.token, json!({ "image": null })).await.expect(StatusCode::OK).json();
    assert!(item["image"].is_null());
    assert_eq!(app.get(&format!("{path}/image"), &s.token).await.status, StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn bad_images_are_rejected_with_the_right_codes(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let path = format!("/inventories/{inv}/items");

    let res = app.post(&path, &s.token, json!({ "name": "X", "image": { "base64": "not base64!!", "mime": "image/png" } })).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);

    let text = base64::Engine::encode(&base64::engine::general_purpose::STANDARD, b"hello, not an image");
    let res = app.post(&path, &s.token, json!({ "name": "X", "image": { "base64": text, "mime": "image/png" } })).await;
    assert_eq!(res.status, StatusCode::UNSUPPORTED_MEDIA_TYPE);
    assert_eq!(res.code(), "unsupported_media_type");

    let gif = base64::Engine::encode(&base64::engine::general_purpose::STANDARD, b"GIF89a\x01\x00\x01\x00\x00\x00\x00;");
    let res = app.post(&path, &s.token, json!({ "name": "X", "image": { "base64": gif, "mime": "image/gif" } })).await;
    assert_eq!(res.status, StatusCode::UNSUPPORTED_MEDIA_TYPE);

    // Config::for_tests caps images at 1 MiB; 1.2 MiB of zeros decodes past the limit.
    let big = base64::Engine::encode(&base64::engine::general_purpose::STANDARD, vec![0u8; 1_200_000]);
    let res = app.post(&path, &s.token, json!({ "name": "X", "image": { "base64": big, "mime": "image/png" } })).await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE);
    assert_eq!(res.code(), "payload_too_large");

    let n = app.get(&path, &s.token).await.json()["items"].as_array().unwrap().len();
    assert_eq!(n, 0, "a rejected image must not leave an item behind");
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test images`
Expected: `image` field ignored by serde today, so the first test fails on `item["image"]["mime"]` being null.

- [ ] **Step 3: Decoding**

Create `api/src/images/decode.rs`:

```rust
use base64::Engine;
use base64::engine::general_purpose::{STANDARD, STANDARD_NO_PAD};
use image::codecs::jpeg::JpegEncoder;
use image::{DynamicImage, ImageFormat, ImageReader, Limits};
use std::io::Cursor;

use crate::error::{AppError, AppResult};

pub const THUMB_SIDE: u32 = 256;
pub const THUMB_QUALITY: u8 = 80;
const MAX_DIMENSION: u32 = 12_000;

pub struct DecodedImage {
    pub mime: &'static str,
    pub bytes: Vec<u8>,
    pub thumb: Vec<u8>,
    pub width: u32,
    pub height: u32,
}

/// Decodes standard base64 (padded or not). Rejects before decoding when the encoded length
/// already implies more than `max_bytes`, and after decoding when the result is over it.
pub fn decode_base64(s: &str, max_bytes: usize) -> AppResult<Vec<u8>> {
    let s = s.trim();
    if s.len() / 4 * 3 > max_bytes + 3 {
        return Err(AppError::PayloadTooLarge);
    }
    let bytes = STANDARD
        .decode(s)
        .or_else(|_| STANDARD_NO_PAD.decode(s))
        .map_err(|_| AppError::BadRequest("image.base64 is not valid base64".into()))?;
    if bytes.len() > max_bytes {
        return Err(AppError::PayloadTooLarge);
    }
    Ok(bytes)
}

/// Sniffs the format, decodes, applies EXIF orientation, builds the thumbnail. CPU-bound: run in
/// `spawn_blocking`.
pub fn process(bytes: Vec<u8>) -> AppResult<DecodedImage> {
    let format = image::guess_format(&bytes).map_err(|_| AppError::UnsupportedMediaType)?;
    let mime = match format {
        ImageFormat::Jpeg => "image/jpeg",
        ImageFormat::Png => "image/png",
        ImageFormat::WebP => "image/webp",
        _ => return Err(AppError::UnsupportedMediaType),
    };
    let mut reader = ImageReader::with_format(Cursor::new(&bytes), format);
    let mut limits = Limits::default();
    limits.max_image_width = Some(MAX_DIMENSION);
    limits.max_image_height = Some(MAX_DIMENSION);
    limits.max_alloc = Some(512 * 1024 * 1024);
    reader.limits(limits);
    let decoded = reader
        .decode()
        .map_err(|e| AppError::BadRequest(format!("image cannot be decoded: {e}")))?;
    let orientation = if format == ImageFormat::Jpeg { exif_orientation(&bytes) } else { 1 };
    let oriented = apply_orientation(decoded, orientation);
    let (width, height) = (oriented.width(), oriented.height());
    let thumb_img = oriented.thumbnail(THUMB_SIDE, THUMB_SIDE);
    let mut thumb = Vec::new();
    let encoder = JpegEncoder::new_with_quality(&mut thumb, THUMB_QUALITY);
    thumb_img
        .to_rgb8()
        .write_with_encoder(encoder)
        .map_err(|e| AppError::Internal(anyhow::anyhow!("encoding thumbnail: {e}")))?;
    Ok(DecodedImage { mime, bytes, thumb, width, height })
}

fn exif_orientation(bytes: &[u8]) -> u32 {
    exif::Reader::new()
        .read_from_container(&mut Cursor::new(bytes))
        .ok()
        .and_then(|e| e.get_field(exif::Tag::Orientation, exif::In::PRIMARY).and_then(|f| f.value.get_uint(0)))
        .unwrap_or(1)
}

fn apply_orientation(img: DynamicImage, orientation: u32) -> DynamicImage {
    match orientation {
        2 => img.fliph(),
        3 => img.rotate180(),
        4 => img.flipv(),
        5 => img.rotate90().fliph(),
        6 => img.rotate90(),
        7 => img.rotate270().fliph(),
        8 => img.rotate270(),
        _ => img,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::{ImageBuffer, Rgb};

    fn png(w: u32, h: u32) -> Vec<u8> {
        let img: image::RgbImage = ImageBuffer::from_fn(w, h, |_, _| Rgb([0u8, 255, 0]));
        let mut buf = Cursor::new(Vec::new());
        img.write_to(&mut buf, ImageFormat::Png).unwrap();
        buf.into_inner()
    }

    #[test]
    fn base64_limits_and_errors() {
        assert!(matches!(decode_base64("!!", 10), Err(AppError::BadRequest(_))));
        let ok = decode_base64(&STANDARD.encode(b"abc"), 10).unwrap();
        assert_eq!(ok, b"abc");
        assert!(matches!(decode_base64(&STANDARD.encode(vec![0u8; 100]), 10), Err(AppError::PayloadTooLarge)));
        assert_eq!(decode_base64(&STANDARD_NO_PAD.encode(b"ab"), 10).unwrap(), b"ab");
    }

    #[test]
    fn sniffs_and_thumbnails() {
        let out = process(png(1000, 500)).unwrap();
        assert_eq!(out.mime, "image/png");
        assert_eq!((out.width, out.height), (1000, 500));
        let t = image::load_from_memory(&out.thumb).unwrap();
        assert_eq!((t.width(), t.height()), (256, 128));
        assert!(matches!(process(b"nope".to_vec()), Err(AppError::UnsupportedMediaType)));
    }

    #[test]
    fn orientation_rotations() {
        let img = DynamicImage::ImageRgb8(ImageBuffer::from_fn(4, 2, |_, _| Rgb([1u8, 2, 3])));
        assert_eq!(apply_orientation(img.clone(), 6).dimensions(), (2, 4));
        assert_eq!(apply_orientation(img.clone(), 8).dimensions(), (2, 4));
        assert_eq!(apply_orientation(img.clone(), 3).dimensions(), (4, 2));
        assert_eq!(apply_orientation(img, 1).dimensions(), (4, 2));
    }
}
```

`dimensions()` comes from `image::GenericImageView`; add `use image::GenericImageView;` in the test module.

- [ ] **Step 4: Storage helpers, write DTO, handler wiring**

Create `api/src/images/mod.rs`:

```rust
pub mod decode;
pub mod handlers;

use sqlx::PgTransaction;
use uuid::Uuid;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;
use crate::error::{AppError, AppResult};
use crate::items::model::ImageWrite;
pub use decode::DecodedImage;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(handlers::get_image))
}

/// Decodes and processes an uploaded image off the async runtime. Call before opening a transaction.
pub async fn prepare(write: &ImageWrite, max_bytes: usize) -> AppResult<DecodedImage> {
    let bytes = decode::decode_base64(&write.base64, max_bytes)?;
    tokio::task::spawn_blocking(move || decode::process(bytes))
        .await
        .map_err(|e| AppError::Internal(e.into()))?
}

pub async fn store(tx: &mut PgTransaction<'_>, item_id: Uuid, img: &DecodedImage) -> AppResult<()> {
    sqlx::query!(
        r#"insert into item_images (item_id, mime, bytes, thumb, size, width, height, updated_at)
           values ($1, $2, $3, $4, $5, $6, $7, now())
           on conflict (item_id) do update
             set mime = excluded.mime, bytes = excluded.bytes, thumb = excluded.thumb,
                 size = excluded.size, width = excluded.width, height = excluded.height, updated_at = now()"#,
        item_id,
        img.mime,
        img.bytes,
        img.thumb,
        img.bytes.len() as i32,
        img.width as i32,
        img.height as i32
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

pub async fn remove(tx: &mut PgTransaction<'_>, item_id: Uuid) -> AppResult<()> {
    sqlx::query!("delete from item_images where item_id = $1", item_id)
        .execute(&mut **tx)
        .await?;
    Ok(())
}
```

Create `api/src/images/handlers.rs`:

```rust
use axum::extract::State;
use axum::http::header::{CACHE_CONTROL, CONTENT_TYPE, ETAG, IF_NONE_MATCH};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use serde::Deserialize;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppPath, AppQuery, AppResult};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::ItemPath;

#[derive(Debug, Deserialize, utoipa::IntoParams)]
pub struct ImageQuery {
    /// `thumb` for the 256 px JPEG thumbnail; anything else or absent for the original.
    pub size: Option<String>,
    /// Cache-busting version from the item's `image.url`; ignored by the server.
    pub v: Option<String>,
}

#[utoipa::path(get, path = "/inventories/{inv}/items/{id}/image", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ImageQuery),
    responses((status = 200, content_type = "image/*"), (status = 304), (status = 404, body = crate::error::ErrorBody)))]
pub async fn get_image(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<ItemPath>,
    AppQuery(q): AppQuery<ImageQuery>,
    headers: HeaderMap,
) -> AppResult<Response> {
    let row = sqlx::query!(
        r#"select i.mime, i.bytes, i.thumb, i.updated_at from item_images i
           join items it on it.id = i.item_id
           where it.inventory_id = $1 and it.id = $2"#,
        m.inventory_id,
        p.id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("image"))?;
    let thumb = q.size.as_deref() == Some("thumb");
    let etag = format!("\"{}-{}\"", row.updated_at.unix_timestamp(), if thumb { "t" } else { "f" });
    if headers.get(IF_NONE_MATCH).and_then(|v| v.to_str().ok()) == Some(etag.as_str()) {
        return Ok(StatusCode::NOT_MODIFIED.into_response());
    }
    let (mime, body) = if thumb { ("image/jpeg".to_owned(), row.thumb) } else { (row.mime, row.bytes) };
    Ok((
        [
            (CONTENT_TYPE, mime),
            (ETAG, etag),
            (CACHE_CONTROL, "private, max-age=31536000, immutable".to_owned()),
        ],
        body,
    )
        .into_response())
}
```

In `api/src/items/model.rs` add:

```rust
#[derive(Debug, Clone, Deserialize, utoipa::ToSchema)]
pub struct ImageWrite {
    /// Standard base64 of the image file. JPEG, PNG or WebP; the format is sniffed from the bytes.
    pub base64: String,
    /// Advisory only; the server stores the sniffed type.
    pub mime: Option<String>,
}
```

add `pub image: Option<ImageWrite>,` to `CreateItem`, and to `UpdateItem`:

```rust
    /// `null` removes the image.
    #[serde(default)]
    #[schema(value_type = Option<ImageWrite>, nullable)]
    pub image: Patch<ImageWrite>,
```

In `api/src/items/handlers.rs` `create_item`, after `v.finish()?;` and before `begin()`:

```rust
    let image = match &req.image {
        Some(w) => Some(crate::images::prepare(w, state.config.max_image_bytes).await?),
        None => None,
    };
```

and after `tags::replace_tags(...)`:

```rust
    if let Some(img) = &image {
        crate::images::store(&mut tx, id, img).await?;
    }
```

In `update_item`, after `v.finish()?;`:

```rust
    let image: Option<Option<crate::images::DecodedImage>> = match &req.image {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(w) => Some(Some(crate::images::prepare(w, state.config.max_image_bytes).await?)),
    };
```

and after the tags block:

```rust
    match &image {
        None => {}
        Some(None) => crate::images::remove(&mut tx, p.id).await?,
        Some(Some(img)) => crate::images::store(&mut tx, p.id, img).await?,
    }
```

In `api/src/lib.rs` add `pub mod images;`, `pub use image;`, and `.merge(images::routes())` in `api_routes()`.

- [ ] **Step 5: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all pass. If `utoipa` rejects `content_type = "image/*"`, use `responses((status = 200, description = "image bytes"))`.

- [ ] **Step 6: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): item images with sniffing, orientation, thumbnails and ETags"
```
