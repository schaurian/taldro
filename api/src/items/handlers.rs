use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use uuid::Uuid;

use crate::AppState;
use crate::db::begin_snapshot_read;
use crate::error::{AppError, AppJson, AppPath, AppQuery, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Viewer};
use crate::items::model::*;
use crate::items::numbers::{self, NUMBER_MAX, NUMBER_MIN};
use crate::items::{generate, queries, tags, tree};
use crate::validate::Validator;
use serde::Serialize;
use sqlx::types::Json as SqlJson;
use std::collections::BTreeMap;

/// A custom number, validated as the short text it is (spec section 10), and refused when the
/// same request also gives it as one of the item's tags: one string cannot be both.
fn validate_number(v: &mut Validator, raw: &str, tags: Option<&[String]>) -> String {
    let number = v.text("number", raw, NUMBER_MIN, NUMBER_MAX);
    if tags.is_some_and(|t| t.contains(&number)) {
        v.fail("number", "must not also be one of the item's tags");
    }
    number
}

/// Create an item.
#[utoipa::path(post, path = "/inventories/{inv}/items", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = CreateItem,
    responses((status = 201, description = "The created item", body = ItemDto),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the covering plan is at its item limit (details.limit, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member; with details.resource receipt, purchase.receipt_id names no receipt of this inventory", body = ErrorBody),
              (status = 409, description = "tag_taken: another LIVE item holds the tag or the number, and details names it; a trashed holder yields it to the created item instead. number_retired: the tag or number belonged to a purged item and the inventory does not reuse numbers. numbers_exhausted: the inventory numbers automatically and has no number left up to 999-999", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 422, description = "validation_failed; on purchase.<field> when the purchase breaks its rules", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for image decoding is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn create_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<CreateItem>,
) -> AppResult<(StatusCode, Json<ItemDto>)> {
    let mut v = Validator::new();
    let today = time::OffsetDateTime::now_utc().date();
    let purchase = match &req.purchase {
        Some(w) => Patch::Value(crate::items::purchase::validate(
            &mut v, "purchase", w, today,
        )),
        None => Patch::Absent,
    };
    let name = req
        .name
        .required(&mut v, "name")
        .map(|n| v.text("name", &n, queries::NAME_MIN, queries::NAME_MAX))
        .unwrap_or_default();
    let description = req
        .description
        .required(&mut v, "description")
        .unwrap_or_default();
    let description = v.long_text("description", &description, queries::DESCRIPTION_MAX);
    let quantity = req.quantity.required(&mut v, "quantity").unwrap_or(1);
    v.range_i32(
        "quantity",
        quantity,
        queries::QUANTITY_MIN,
        queries::QUANTITY_MAX,
    );
    let tags_in = req.tags.required(&mut v, "tags").unwrap_or_default();
    let tag_list = tags::validate_tags(&mut v, &tags_in);
    let properties = req
        .properties
        .required(&mut v, "properties")
        .unwrap_or_default();
    let properties = queries::validate_properties(&mut v, properties);
    let number = req
        .number
        .as_deref()
        .map(|n| validate_number(&mut v, n, Some(tag_list.as_slice())));
    v.finish()?;

    // Decoding and thumbnailing before `begin()`: it is the expensive part of the request and
    // holds neither a connection nor the inventory's advisory lock while it runs. A rejected
    // image therefore fails before anything is written.
    let image = match req.image {
        Some(w) => {
            Some(crate::images::prepare(w, state.config.max_image_bytes, &state.budget).await?)
        }
        None => None,
    };

    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    // `Member` counted the pool before this transaction existed, so two creates in one pool --
    // in one inventory or in two -- could both have read its last free slot. Counted again here
    // under the pool's lock, held to the commit: the second create waits for the first and then
    // counts what it wrote.
    let limits = crate::plan::guard::lock(
        &mut tx,
        &state.plans,
        m.inventory_id,
        time::OffsetDateTime::now_utc(),
    )
    .await?;
    crate::plan::guard::check_limits(&mut tx, &limits, crate::plan::guard::Class::Create).await?;
    if let Some(parent) = req.parent_id {
        queries::ensure_live_parent(&mut *tx, m.inventory_id, parent).await?;
    }
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into items (id, inventory_id, parent_id, name, description, quantity, properties) values ($1, $2, $3, $4, $5, $6, $7)",
        id,
        m.inventory_id,
        req.parent_id,
        name,
        description,
        quantity,
        SqlJson(properties) as SqlJson<BTreeMap<String, String>>
    )
    .execute(&mut *tx)
    .await?;
    tags::replace_tags(&mut tx, m.inventory_id, id, &tag_list).await?;
    // After the tags, so the counter sees them: a tag that reads like the next number is taken,
    // and the counter moves past it rather than colliding with the item's own tag.
    match &number {
        Some(n) => numbers::set_number(&mut tx, m.inventory_id, id, n).await?,
        None => numbers::assign_next(&mut tx, m.inventory_id, id).await?,
    }
    if let Some(img) = &image {
        crate::images::store(&mut tx, id, img).await?;
    }
    crate::items::purchase::write(&mut tx, m.inventory_id, id, &purchase).await?;
    let item = queries::get_item(&mut *tx, m.inventory_id, id, false).await?;
    tx.commit().await?;
    // After the commit, and not awaited: the forward pass belongs to a background worker, because
    // a person saving an item must not wait on one and a search that is a second stale is a
    // difference nobody can perceive. A server with `TALDRO_EMBEDDINGS=off` has no store and
    // writes items exactly as it always did.
    if let Some(embeddings) = &state.embeddings {
        embeddings.enqueue(item.id);
    }
    Ok((StatusCode::CREATED, Json(item)))
}

/// How many times a mint may lose a race with an existing string before the request gives up. Three is
/// theatre against an 80-bit space; it exists so a corrupted RNG is a 500 and not an endless loop.
const GENERATE_ATTEMPTS: usize = 3;

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct GeneratedTag {
    /// `tt-` and 16 lowercase base32 characters.
    pub tag: String,
    /// `<TALDRO_PUBLIC_UI_URL>/t/<tag>`, or null when the server has no public UI URL. A label printed
    /// without one carries the bare tag: the apps still read it, a phone's camera opens nothing.
    pub url: Option<String>,
}

/// Allocate a taldro tag for a label. Idempotent per item.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/tags/generate", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 201, description = "The item's generated tag, freshly allocated or the one it already had", body = GeneratedTag),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the inventory is over the covering plan's item limit and is read-only until the count is back under (details.limit, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item, or the caller is not a member", body = ErrorBody),
              (status = 422, description = "validation_failed: the item already holds the maximum number of tags", body = ErrorBody)))]
pub async fn generate_tag(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<(StatusCode, Json<GeneratedTag>)> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    let tag = ensure_generated_tag(&mut tx, m.inventory_id, p.id).await?;
    let url = state.config.tag_link(&tag);
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(GeneratedTag { tag, url })))
}

/// The item's generated `tt-` tag, minted when it has none (spec "Fresh tags for printing"). In the
/// caller's transaction, under `lock_inventory`: `generate_tag` and the label printers' print route
/// share it, so a label printed on a printer and a sheet printed on paper carry the same code.
pub(crate) async fn ensure_generated_tag(
    tx: &mut sqlx::Transaction<'_, sqlx::Postgres>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<String> {
    let held: Vec<String> = sqlx::query_scalar!(
        "select tag from item_tags where item_id = $1 and kind = 'tag' order by tag",
        item_id
    )
    .fetch_all(&mut **tx)
    .await?;
    if let Some(existing) = held.iter().find(|t| generate::is_generated(t)) {
        return Ok(existing.clone());
    }
    if held.len() >= tags::MAX_TAGS {
        return Err(AppError::field(
            "tags",
            &format!("must have at most {} tags", tags::MAX_TAGS),
        ));
    }
    for attempt in 1..=GENERATE_ATTEMPTS {
        let candidate = generate::mint(&mut rand::thread_rng());
        match tags::claim(
            &mut *tx,
            inventory_id,
            item_id,
            std::slice::from_ref(&candidate),
            tags::Kind::Tag,
        )
        .await
        {
            Ok(()) => return Ok(candidate),
            // Somebody already holds the string; `claim` left the transaction usable.
            Err(AppError::TagTaken { .. }) | Err(AppError::NumberRetired { .. })
                if attempt < GENERATE_ATTEMPTS => {}
            Err(e) => return Err(e),
        }
    }
    Err(AppError::Internal(anyhow::anyhow!(
        "{GENERATE_ATTEMPTS} minted tags were all taken"
    )))
}

/// One item with its ancestor path.
#[utoipa::path(get, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The item and its path from the root", body = ItemDetail),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item", body = ErrorBody)))]
pub async fn get_item(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<Json<ItemDetail>> {
    // The item and its ancestor path are two statements, and the response asserts they belong
    // together. Off the bare pool they were two snapshots — two pooled connections, even — so a
    // move committing between them answered with a `parent_id` under one parent and a `path`
    // ending at the other. Every other multi-statement read handler takes one snapshot for this
    // reason; the cost is the `begin`, the `set` and the `commit` around reads that ran bare.
    let mut tx = begin_snapshot_read(&state.pool).await?;
    let item = queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    let path = tree::ancestors(&mut *tx, m.inventory_id, p.id).await?;
    tx.commit().await?;
    Ok(Json(ItemDetail { item, path }))
}

fn escape_like(q: &str) -> String {
    let escaped = q
        .replace('\\', "\\\\")
        .replace('%', "\\%")
        .replace('_', "\\_");
    format!("%{escaped}%")
}

/// List live items, filtered by parent or search term.
#[utoipa::path(get, path = "/inventories/{inv}/items", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ListQuery),
    responses((status = 200, description = "One page of live items", body = ItemsPage),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the query is malformed", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn list_items(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppQuery(q): AppQuery<ListQuery>,
) -> AppResult<Json<ItemsPage>> {
    let limit = q.limit.unwrap_or(100);
    if !(1..=1000).contains(&limit) {
        return Err(AppError::field("limit", "must be between 1 and 1000"));
    }
    let (root_only, parent) = match q.parent.as_deref() {
        None => (false, None),
        Some("root") => (true, None),
        Some(raw) => match Uuid::parse_str(raw) {
            Ok(id) => (false, Some(id)),
            Err(_) => {
                return Err(AppError::BadRequest(
                    "parent must be 'root' or an item id".into(),
                ));
            }
        },
    };
    // The search term is bound as `$4::text` against `name ilike $4`; `escape_like` escapes
    // `\ % _` and nothing else, which is a LIKE-pattern concern rather than a validity one, so
    // U+0000 is refused here instead. The bind fails during Bind, so a read is hit exactly as
    // hard as a write.
    let pattern = match q.q.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(term) => Some(escape_like(crate::validate::no_nul_field("q", term)?)),
        None => None,
    };

    let rows = sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", inventory_id as "inventory_id!", parent_id, name as "name!", description as "description!",
                  quantity as "quantity!", properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  deleted_at, deletion_id, created_at as "created_at!", updated_at as "updated_at!",
                  tags as "tags!", child_count as "child_count!",
                  image_mime, image_size, image_width, image_height, image_updated_at, number, has_purchase as "has_purchase!", purchase_price_minor, purchase_currency, purchase_purchased_on, purchase_shop, purchase_warranty_until, purchase_warranty_source, purchase_receipt_id
           from items_view
           where inventory_id = $1 and deleted_at is null
             and (not $2 or parent_id is null)
             and ($3::uuid is null or parent_id = $3)
             and ($4::text is null or name ilike $4 escape '\' or description ilike $4 escape '\')
             and ($5::uuid is null or id > $5)
           order by id
           limit $6"#,
        m.inventory_id,
        root_only,
        parent,
        pattern,
        q.cursor,
        limit + 1
    )
    .fetch_all(&state.pool)
    .await?;

    let mut items: Vec<ItemDto> = rows.into_iter().map(ItemDto::from).collect();
    let next_cursor = if items.len() as i64 > limit {
        items.truncate(limit as usize);
        items.last().map(|i| i.id)
    } else {
        None
    };
    Ok(Json(ItemsPage { items, next_cursor }))
}

/// Partially update an item, including moving it.
#[utoipa::path(patch, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), request_body = UpdateItem,
    responses((status = 200, description = "The updated item", body = ItemDto),
              (status = 400, description = "bad_request: a path segment is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the inventory is over the covering plan's item limit and is read-only until the count is back under (details.limit, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item; with details.resource receipt, purchase.receipt_id names no receipt of this inventory", body = ErrorBody),
              (status = 409, description = "tag_taken: another LIVE item holds the tag or the number, and details names it (a trashed holder yields it to this item instead); number_retired when the tag or number belonged to a purged item and the inventory does not reuse numbers; or cycle when the new parent is the item's own descendant", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels (width times height)", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 422, description = "validation_failed; on quantity_delta when it is sent with quantity, or when it would take the quantity outside 0 to 1000000; on purchase.<field> when the purchase breaks its rules", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for image decoding is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn update_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
    AppJson(req): AppJson<UpdateItem>,
) -> AppResult<Json<ItemDto>> {
    let mut v = Validator::new();
    let today = time::OffsetDateTime::now_utc().date();
    let purchase = match &req.purchase {
        Patch::Absent => Patch::Absent,
        Patch::Null => Patch::Null,
        Patch::Value(w) => Patch::Value(crate::items::purchase::validate(
            &mut v, "purchase", w, today,
        )),
    };
    let name = req
        .name
        .required(&mut v, "name")
        .map(|s| v.text("name", &s, queries::NAME_MIN, queries::NAME_MAX));
    let description = req
        .description
        .required(&mut v, "description")
        .map(|s| v.long_text("description", &s, queries::DESCRIPTION_MAX));
    let quantity = req.quantity.required(&mut v, "quantity");
    if let Some(q) = quantity {
        v.range_i32("quantity", q, queries::QUANTITY_MIN, queries::QUANTITY_MAX);
    }
    let quantity_delta = req.quantity_delta.required(&mut v, "quantity_delta");
    if let Some(d) = quantity_delta {
        v.range_i32(
            "quantity_delta",
            d,
            -queries::QUANTITY_MAX,
            queries::QUANTITY_MAX,
        );
        if quantity.is_some() {
            v.fail("quantity_delta", "must not be sent with quantity");
        }
    }
    let tag_list = req
        .tags
        .required(&mut v, "tags")
        .map(|t| tags::validate_tags(&mut v, &t));
    let properties = req
        .properties
        .required(&mut v, "properties")
        .map(|p| queries::validate_properties(&mut v, p));
    let parent: Option<Option<Uuid>> = match req.parent_id {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(id) => Some(Some(id)),
    };
    // Absent leaves the number alone, `null` removes it, a value replaces it.
    let number: Option<Option<String>> = match req.number {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(n) => Some(Some(validate_number(&mut v, &n, tag_list.as_deref()))),
    };
    v.finish()?;

    // Absent leaves the image alone, `null` removes it, a value replaces it. Prepared before
    // `begin()` for the same reason as in `create_item`.
    let image: Option<Option<crate::images::DecodedImage>> = match req.image {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(w) => Some(Some(
            crate::images::prepare(w, state.config.max_image_bytes, &state.budget).await?,
        )),
    };

    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    if let Some(Some(new_parent)) = parent {
        queries::ensure_live_parent(&mut *tx, m.inventory_id, new_parent).await?;
        if tree::is_descendant(&mut *tx, m.inventory_id, p.id, new_parent).await? {
            return Err(AppError::Cycle);
        }
    }
    let properties_json = properties.map(SqlJson);
    // `quantity_delta` is applied here, against the row as it is under the row lock, so two
    // concurrent adds both count; the range guard in the same statement refuses a result outside
    // 0 to 1 000 000 by updating nothing.
    let updated = sqlx::query!(
        r#"update items
           set name = coalesce($3, name),
               description = coalesce($4, description),
               quantity = coalesce($5, quantity + $9, quantity),
               properties = coalesce($6, properties),
               parent_id = case when $7 then $8 else parent_id end,
               updated_at = now()
           where inventory_id = $1 and id = $2
             and ($9::int is null or quantity + $9 between 0 and 1000000)"#,
        m.inventory_id,
        p.id,
        name,
        description,
        quantity,
        properties_json as Option<SqlJson<BTreeMap<String, String>>>,
        parent.is_some(),
        parent.flatten(),
        quantity_delta
    )
    .execute(&mut *tx)
    .await?;
    // `ensure_live_item` passed under the inventory lock, so the row is there: nothing updated
    // means the delta's range guard refused. Returned before any tag, number or image write; the
    // transaction rolls back on drop.
    if updated.rows_affected() == 0 {
        return Err(AppError::field(
            "quantity_delta",
            "would take the quantity outside 0 to 1000000",
        ));
    }
    // The number and the tags share one namespace, so the order of the writes must not decide
    // whether a request is accepted: the item's old tags go first when the tags are replaced, the
    // number is written against what is left, and the new tags are claimed last. Moving a string
    // from the item's tags to its number, or back, in one request therefore works either way.
    if tag_list.is_some() {
        tags::clear_tags(&mut tx, p.id).await?;
    }
    match &number {
        None => {}
        Some(None) => numbers::clear_number(&mut tx, p.id).await?,
        Some(Some(n)) => numbers::set_number(&mut tx, m.inventory_id, p.id, n).await?,
    }
    if let Some(t) = tag_list {
        tags::replace_tags(&mut tx, m.inventory_id, p.id, &t).await?;
    }
    match &image {
        None => {}
        Some(None) => crate::images::remove(&mut tx, p.id).await?,
        Some(Some(img)) => crate::images::store(&mut tx, p.id, img).await?,
    }
    crate::items::purchase::write(&mut tx, m.inventory_id, p.id, &purchase).await?;
    let item = queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    tx.commit().await?;
    // Enqueued on every update, not only on the ones that touched the text: what an item IS spans
    // its name, description, tags and properties, and deciding here which of them a PATCH changed
    // would be the same comparison `refresh` already makes against the hash it stored -- in a
    // second place, where it could disagree. A move or a photograph therefore reaches the worker
    // and costs no forward pass, which is what `an_item_write_keeps_its_embedding_current` proves.
    if let Some(embeddings) = &state.embeddings {
        embeddings.enqueue(item.id);
    }
    Ok(Json(item))
}

#[cfg(test)]
mod tests {
    use super::escape_like;

    #[test]
    fn like_escaping() {
        assert_eq!(escape_like("50% off_sale\\"), "%50\\% off\\_sale\\\\%");
    }
}
