use axum::extract::State;
use axum::http::header::{CACHE_CONTROL, CONTENT_TYPE, ETAG, IF_NONE_MATCH};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use serde::Deserialize;

use crate::AppState;
use crate::error::{AppError, AppPath, AppQuery, AppResult, ErrorBody};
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

/// The item's image bytes; `?size=thumb` serves the thumbnail.
#[utoipa::path(get, path = "/inventories/{inv}/items/{id}/image", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ImageQuery),
    responses((status = 200, description = "The image bytes, with an ETag to revalidate with", content_type = "image/*"),
              (status = 304, description = "Not modified: the If-None-Match list holds the current ETag"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or image", body = ErrorBody)))]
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
    let mime = if thumb {
        "image/jpeg".to_owned()
    } else {
        row.mime
    };
    // Built before the branch: a 304 has to repeat the validators of the 200 it stands in for,
    // or the next revalidation has nothing to send and the cached copy expires early.
    let hit = if_none_match_hit(
        headers.get(IF_NONE_MATCH).and_then(|v| v.to_str().ok()),
        &etag,
    );
    let response_headers = [
        (CONTENT_TYPE, mime),
        (ETAG, etag),
        (
            CACHE_CONTROL,
            "private, max-age=31536000, immutable".to_owned(),
        ),
    ];
    if hit {
        return Ok((StatusCode::NOT_MODIFIED, response_headers).into_response());
    }
    Ok((response_headers, row.body).into_response())
}

/// `If-None-Match` is a comma-separated list of entity tags, or the single `*`. RFC 9110 asks
/// for the weak comparison function here, so an entry's `W/` prefix is dropped before comparing;
/// the tags this handler issues are always strong, so only the candidate needs stripping.
fn if_none_match_hit(header: Option<&str>, etag: &str) -> bool {
    let Some(header) = header else {
        return false;
    };
    header.split(',').map(str::trim).any(|candidate| {
        candidate == "*" || candidate.strip_prefix("W/").unwrap_or(candidate) == etag
    })
}

#[cfg(test)]
mod tests {
    use super::if_none_match_hit;

    #[test]
    fn conditional_headers_are_matched_entry_by_entry() {
        let etag = "\"17-f\"";
        assert!(!if_none_match_hit(None, etag));
        assert!(if_none_match_hit(Some(etag), etag));
        assert!(if_none_match_hit(Some("W/\"17-f\""), etag));
        assert!(if_none_match_hit(Some("*"), etag));
        assert!(if_none_match_hit(Some("\"a\", \"17-f\" ,\"b\""), etag));
        assert!(!if_none_match_hit(Some("\"a\", W/\"b\""), etag));
        // A tag that merely contains the one held is not a match: entries are compared whole.
        assert!(!if_none_match_hit(Some("\"17-f-2\""), etag));
        assert!(!if_none_match_hit(Some(""), etag));
    }
}
