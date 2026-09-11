use axum::extract::State;
use axum::http::header::{CACHE_CONTROL, CONTENT_TYPE, ETAG, IF_NONE_MATCH};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use serde::Deserialize;

use crate::AppState;
use crate::error::{AppError, AppPath, AppQuery, AppResult};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::ItemPath;

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct ImageQuery {
    /// `thumb` for the 256 px JPEG thumbnail; anything else or absent for the original.
    pub size: Option<String>,
    /// Cache-busting version from the item's `image.url`; ignored by the server.
    pub v: Option<String>,
}

#[utoipa::path(get, path = "/inventories/{inv}/items/{id}/image", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ImageQuery),
    responses((status = 200, content_type = "image/*"), (status = 304),
              (status = 404, body = crate::error::ErrorBody)))]
pub async fn get_image(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<ItemPath>,
    AppQuery(q): AppQuery<ImageQuery>,
    headers: HeaderMap,
) -> AppResult<Response> {
    let thumb = q.size.as_deref() == Some("thumb");
    // Only the column that is actually served is read: a thumbnail request must not pull the
    // full-size original (up to the configured limit) off the server to throw it away.
    let row = sqlx::query!(
        r#"select i.mime, case when $3 then i.thumb else i.bytes end as "body!", i.updated_at
           from item_images i
           join items it on it.id = i.item_id
           where it.inventory_id = $1 and it.id = $2"#,
        m.inventory_id,
        p.id,
        thumb
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("image"))?;
    // Nanoseconds, not seconds: two writes inside one second must not share an ETag, or a
    // client holding the older bytes gets a 304 for bytes that changed.
    let etag = format!(
        "\"{}-{}\"",
        row.updated_at.unix_timestamp_nanos(),
        if thumb { "t" } else { "f" }
    );
    if headers.get(IF_NONE_MATCH).and_then(|v| v.to_str().ok()) == Some(etag.as_str()) {
        return Ok(StatusCode::NOT_MODIFIED.into_response());
    }
    let mime = if thumb {
        "image/jpeg".to_owned()
    } else {
        row.mime
    };
    Ok((
        [
            (CONTENT_TYPE, mime),
            (ETAG, etag),
            (
                CACHE_CONTROL,
                "private, max-age=31536000, immutable".to_owned(),
            ),
        ],
        row.body,
    )
        .into_response())
}
