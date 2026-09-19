//! The archive, written -- through the same doors an ordinary write goes through.
//!
//! Nothing here inserts a tag, a number or a photograph by hand. `tags::replace_tags`,
//! `numbers::set_number` and `images::store` are what the item routes call, and calling anything
//! else would mean a second implementation of rules that already have one. The three things this
//! module does add are the three an ordinary write never has to do: order a whole tree so that
//! parents exist before their children, replay numbers that belong to nobody, and put items back
//! in the trash they were in.
//!
//! Every write is inside the caller's transaction, and the caller commits once at the end. That
//! transaction stays open while the photographs are decoded, which is the one long thing it
//! holds: bounded by the archive's size, not by the network, because the body is already spooled
//! before it opens.

use std::collections::{BTreeMap, BTreeSet};

use sqlx::types::Json as SqlJson;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::capacity::Budget;
use crate::error::{AppError, AppResult};
use crate::images;
use crate::inventories::import::archive::{Archive, Census};
use crate::inventories::import::document::ImportDocument;
use crate::inventories::model::create_owned;
use crate::items::model::ImageWrite;
use crate::items::{numbers, queries, tags};
use crate::validate::Validator;
use sqlx::PgTransaction;

pub struct Built {
    pub inventory_id: Uuid,
    /// The archive's item id to the row's item id. Nothing the archive calls an id is written as
    /// one: two servers importing each other's archives would collide on a primary key.
    pub ids: BTreeMap<Uuid, Uuid>,
    pub items: i64,
    pub trashed: i64,
}

/// Indices into `doc.items`, parents before children.
///
/// Iterative and by counting, never recursive: an archive can nest a thousand boxes and a
/// recursive walk would meet the stack before it met a limit. Whatever is left when no more items
/// can be placed is a cycle or a dangling parent, and naming the first of them is more use than
/// saying the tree is bad.
pub fn order(doc: &ImportDocument) -> AppResult<Vec<usize>> {
    let mut by_id: BTreeMap<Uuid, usize> = BTreeMap::new();
    for (index, item) in doc.items.iter().enumerate() {
        if by_id.insert(item.id, index).is_some() {
            return Err(AppError::field(
                &format!("items[{index}].id"),
                "appears twice in the archive",
            ));
        }
    }
    for (index, item) in doc.items.iter().enumerate() {
        if let Some(parent) = item.parent_id
            && !by_id.contains_key(&parent)
        {
            return Err(AppError::field(
                &format!("items[{index}].parent_id"),
                "names an item this archive does not carry",
            ));
        }
    }

    let mut placed: BTreeSet<Uuid> = BTreeSet::new();
    let mut out = Vec::with_capacity(doc.items.len());
    let mut pending: Vec<usize> = (0..doc.items.len()).collect();
    while !pending.is_empty() {
        let mut next = Vec::new();
        let before = out.len();
        for index in pending {
            let item = &doc.items[index];
            let ready = match item.parent_id {
                None => true,
                Some(parent) => placed.contains(&parent),
            };
            if ready {
                placed.insert(item.id);
                out.push(index);
            } else {
                next.push(index);
            }
        }
        if out.len() == before {
            // Nothing moved: every remaining item is waiting on another remaining item.
            let index = next[0];
            return Err(AppError::field(
                &format!("items[{index}].parent_id"),
                "is part of a loop: an item cannot be inside itself",
            ));
        }
        pending = next;
    }
    Ok(out)
}

/// The inventory and every item, live, with its tags and its number.
pub async fn inventory_and_items(
    tx: &mut PgTransaction<'_>,
    owner: Uuid,
    doc: &ImportDocument,
) -> AppResult<Built> {
    let order = order(doc)?;

    let mut v = Validator::new();
    let name = v.text("inventory.name", &doc.inventory.name, 1, 100);
    v.finish()?;
    let next_number = doc
        .inventory
        .next_number
        .clamp(0, numbers::NUMBER_SPACE as i32);

    let inventory_id = create_owned(
        tx,
        owner,
        &name,
        doc.inventory.numbering,
        next_number,
        doc.inventory.reuse_numbers,
    )
    .await?;
    // The inventory's own age, replayed. `create_owned` is the one rule for "whoever made it owns
    // it" and takes no timestamp -- an inventory made by hand is made today -- so the one caller
    // for which the date is *data* sets it here, in the same transaction, right after the insert.
    // Without this the round trip is inexact in the one field a person would notice: a restored
    // inventory would claim to have been started the day it was restored.
    sqlx::query!(
        "update inventories set created_at = $2 where id = $1",
        inventory_id,
        doc.inventory.created_at
    )
    .execute(&mut **tx)
    .await?;
    // The advisory lock every writer of this inventory takes. Nobody else can see this inventory
    // yet, so it can never be contended -- it is taken because `numbers::assign_next` documents
    // that its callers hold it, and an import that quietly does not is an import that will be
    // wrong the day someone adds a second writer.
    queries::lock_inventory(tx, inventory_id, crate::config::LOCK_TIMEOUT).await?;

    let mut ids = BTreeMap::new();
    let mut items = 0i64;
    let mut trashed = 0i64;
    let mut highest_number: i32 = 0;

    for index in order {
        let item = &doc.items[index];
        let field = |suffix: &str| format!("items[{index}].{suffix}");

        let mut v = Validator::new();
        let name = v.text(
            &field("name"),
            &item.name,
            queries::NAME_MIN,
            queries::NAME_MAX,
        );
        let description = v.long_text(
            &field("description"),
            &item.description,
            queries::DESCRIPTION_MAX,
        );
        if !(queries::QUANTITY_MIN..=queries::QUANTITY_MAX).contains(&item.quantity) {
            v.fail(
                &field("quantity"),
                "is outside the range this server stores",
            );
        }
        let tag_list = tags::validate_tags(&mut v, &item.tags);
        let properties = queries::validate_properties(&mut v, item.properties.clone());
        v.finish()?;

        let new_id = Uuid::now_v7();
        let parent = item
            .parent_id
            .map(|old| *ids.get(&old).expect("order() placed the parent first"));
        if let Some(parent) = parent {
            // The same check `POST /items` makes. It cannot fail here -- `order` put the parent
            // in first -- and it is made anyway, because "the import goes through the same rules"
            // is only true if it actually goes through them.
            queries::ensure_live_parent(&mut **tx, inventory_id, parent).await?;
        }
        sqlx::query!(
            "insert into items (id, inventory_id, parent_id, name, description, quantity,
                                properties, created_at, updated_at)
             values ($1, $2, $3, $4, $5, $6, $7, $8, $9)",
            new_id,
            inventory_id,
            parent,
            name,
            description,
            item.quantity,
            SqlJson(properties) as SqlJson<BTreeMap<String, String>>,
            item.created_at,
            item.updated_at,
        )
        .execute(&mut **tx)
        .await?;

        // Tags before the number, exactly as `create_item` does: the counter has to walk past a
        // tag that looks like a number.
        tags::replace_tags(tx, inventory_id, new_id, &tag_list)
            .await
            .map_err(|e| self_conflict(e, &field("tags")))?;
        if let Some(number) = item.number.as_deref() {
            let mut v = Validator::new();
            let number = v.text(
                &field("number"),
                number,
                numbers::NUMBER_MIN,
                numbers::NUMBER_MAX,
            );
            v.finish()?;
            numbers::set_number(tx, inventory_id, new_id, &number)
                .await
                .map_err(|e| self_conflict(e, &field("number")))?;
            if let Some(n) = numbers::parse_number(&number) {
                highest_number =
                    highest_number.max(i32::try_from(n).unwrap_or(0).saturating_add(1));
            }
        }

        ids.insert(item.id, new_id);
        if item.deleted_at.is_some() {
            trashed += 1;
        } else {
            items += 1;
        }
    }

    // The numbers nobody holds, because their item was purged. An ordinary purge leaves exactly
    // this row behind (`kind = 'number'`, `item_id` null), which is how the export produced the
    // list in the first place.
    for (n, tag) in doc.retired_numbers.iter().enumerate() {
        let mut v = Validator::new();
        let tag = v.text(
            &format!("retired_numbers[{n}]"),
            tag,
            numbers::NUMBER_MIN,
            numbers::NUMBER_MAX,
        );
        v.finish()?;
        sqlx::query!(
            "insert into item_tags (inventory_id, tag, item_id, kind)
             values ($1, $2, null, 'number')",
            inventory_id,
            tag
        )
        .execute(&mut **tx)
        .await
        .map_err(|e| {
            if is_unique_violation(&e) {
                AppError::field(
                    &format!("retired_numbers[{n}]"),
                    &format!("{tag:?} is claimed twice in this archive"),
                )
            } else {
                AppError::from(e)
            }
        })?;
        if let Some(parsed) = numbers::parse_number(&tag) {
            highest_number =
                highest_number.max(i32::try_from(parsed).unwrap_or(0).saturating_add(1));
        }
    }

    // The counter never goes backwards past what the archive actually used. A real export is
    // already consistent, so this is a no-op and the round trip is exact; a hand-edited archive
    // is repaired rather than refused, because the invariant the fuzz job checks after every run
    // -- one number per item, every number inside the space, nothing reissued -- matters more
    // than honouring a counter somebody typed.
    sqlx::query!(
        "update inventories set next_number = greatest(next_number, $2) where id = $1",
        inventory_id,
        highest_number.min(numbers::NUMBER_SPACE as i32)
    )
    .execute(&mut **tx)
    .await?;

    Ok(Built {
        inventory_id,
        ids,
        items,
        trashed,
    })
}

/// One photograph at a time, each through the same door an upload goes through.
///
/// `images::prepare` takes a `capacity::Budget` permit sized to the decode it is about to do and
/// releases it when the pixels are gone, so a hundred photographs is a hundred sequential decodes
/// and never a hundred concurrent ones. It is also the only thing in this import that can say
/// whether an entry called `.png` is a PNG, is under the pixel budget, and is a format this
/// server stores -- which is why an archive's bytes are decoded rather than believed.
///
/// `prepare` takes base64 because that is how an item write carries an image, and re-encoding the
/// entry's bytes to hand them over costs a third of one photograph in memory, once, for one
/// photograph at a time. That is the price of having exactly one image pipeline, and it is worth
/// it.
pub async fn photos(
    tx: &mut PgTransaction<'_>,
    archive: &mut Archive,
    census: &Census,
    doc: &ImportDocument,
    ids: &BTreeMap<Uuid, Uuid>,
    budget: &Budget,
    max_image_bytes: usize,
) -> AppResult<i64> {
    use base64::Engine as _;

    let mut claimed: BTreeSet<Uuid> = BTreeSet::new();
    let mut stored = 0i64;

    for (index, item) in doc.items.iter().enumerate() {
        let Some(name) = item.image.as_deref() else {
            continue;
        };
        let field = format!("items[{index}].image");
        // The manifest names an entry; the census knows which entries exist. The two meeting here
        // is what catches a manifest promising a photograph the archive does not carry, and a
        // manifest naming `x.png` for an entry called `x.jpg`.
        let (entry_index, entry_name) = census.images.get(&item.id).ok_or_else(|| {
            AppError::field(
                &field,
                &format!("names {name:?}, which the archive does not carry"),
            )
        })?;
        if entry_name != name {
            return Err(AppError::field(
                &field,
                &format!("names {name:?} but the archive carries {entry_name:?}"),
            ));
        }
        let bytes = archive
            .read(*entry_index, max_image_bytes as u64, name)
            .await?;
        claimed.insert(item.id);

        let write = ImageWrite {
            base64: base64::engine::general_purpose::STANDARD.encode(&bytes),
            mime: None,
        };
        let decoded = images::prepare(write, max_image_bytes, budget).await?;
        let new_id = ids.get(&item.id).expect("every item was inserted");
        images::store(tx, *new_id, &decoded).await?;
        stored += 1;
    }

    // Strict the other way too: an entry no item claims means the archive and its manifest
    // disagree, and importing three quarters of a corrupted archive silently is worse than
    // saying so.
    for (item, (_, name)) in &census.images {
        if !claimed.contains(item) {
            return Err(AppError::field(
                name,
                "is a photograph no item in this archive claims",
            ));
        }
    }
    Ok(stored)
}

/// Back into the trash, last, so nothing before it has to reason about a half-trashed tree.
///
/// One `deletion_id` per distinct `deleted_at`, which is what preserves *what was thrown away
/// together* -- and therefore what a restore restores. The timestamps are the archive's, because
/// they are data: the consequence, that an old enough trashed item is purged by the next sweep,
/// is the retention policy working.
pub async fn trash(
    tx: &mut PgTransaction<'_>,
    doc: &ImportDocument,
    ids: &BTreeMap<Uuid, Uuid>,
) -> AppResult<()> {
    let mut groups: BTreeMap<OffsetDateTime, Uuid> = BTreeMap::new();
    for item in &doc.items {
        let Some(at) = item.deleted_at else { continue };
        let deletion_id = *groups.entry(at).or_insert_with(Uuid::now_v7);
        let id = ids.get(&item.id).expect("every item was inserted");
        sqlx::query!(
            "update items set deleted_at = $2, deletion_id = $3 where id = $1",
            id,
            at,
            deletion_id
        )
        .execute(&mut **tx)
        .await?;
    }
    Ok(())
}

/// A tag or number collision inside one archive is the archive contradicting itself, not a
/// conflict with anything on this server -- the inventory is brand new and holds only what this
/// archive put in it. So it is a 422 naming the string, never the 409 `tag_taken` an ordinary
/// write raises, which would send a client to look at an item that does not exist here.
fn self_conflict(e: AppError, field: &str) -> AppError {
    match e {
        AppError::TagTaken { tag, .. } => {
            AppError::field(field, &format!("{tag:?} is claimed twice in this archive"))
        }
        AppError::NumberRetired { tag } => AppError::field(
            field,
            &format!("{tag:?} is both a live number and a retired one in this archive"),
        ),
        other => other,
    }
}

fn is_unique_violation(e: &sqlx::Error) -> bool {
    matches!(e, sqlx::Error::Database(db) if db.code().as_deref() == Some("23505"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::inventories::import::document;

    fn doc(items: &str) -> ImportDocument {
        let json = format!(
            r#"{{"format":"taldro-export","version":1,
                "exported_at":"2026-09-18T10:00:00Z","exported_by":"Owner",
                "inventory":{{"id":"018f4b2c-0000-7000-8000-000000000001","name":"Home",
                  "numbering":"auto","next_number":0,"reuse_numbers":false,
                  "created_at":"2026-09-01T10:00:00Z"}},
                "members":[],"retired_numbers":[],"items":[{items}]}}"#
        );
        document::parse(json.as_bytes()).expect("the fixture parses")
    }

    fn item(id: u8, parent: Option<u8>) -> String {
        let id = format!("018f4b2c-0000-7000-8000-0000000000{id:02}");
        let parent = match parent {
            Some(p) => format!("\"018f4b2c-0000-7000-8000-0000000000{p:02}\""),
            None => "null".to_owned(),
        };
        format!(
            r#"{{"id":"{id}","parent_id":{parent},"name":"Item {id}","description":"",
               "quantity":1,"number":null,"tags":[],"properties":{{}},
               "created_at":"2026-09-01T10:00:00Z","updated_at":"2026-09-01T10:00:00Z",
               "deleted_at":null,"image":null}}"#
        )
    }

    /// A box inside a box inside a box, listed child-first, still comes out parent-first --
    /// because `ensure_live_parent` is the rule an ordinary create obeys and an import obeys the
    /// same one, rather than turning the foreign key off for itself.
    #[test]
    fn a_tree_is_replayed_parents_before_children() {
        let d = doc(&format!(
            "{},{},{}",
            item(3, Some(2)),
            item(2, Some(1)),
            item(1, None)
        ));
        let order = order(&d).expect("a tree orders");
        let position = |id: u8| {
            let want = format!("018f4b2c-0000-7000-8000-0000000000{id:02}");
            order
                .iter()
                .position(|i| d.items[*i].id.to_string() == want)
                .unwrap()
        };
        assert!(position(1) < position(2), "the outer box comes first");
        assert!(position(2) < position(3));
        assert_eq!(order.len(), 3, "every item is ordered exactly once");
    }

    #[test]
    fn a_parent_that_is_not_in_the_archive_is_named_and_refused() {
        let d = doc(&item(2, Some(9)));
        let err = order(&d).expect_err("a dangling parent is refused");
        assert!(
            matches!(&err, AppError::Validation(e)
                if e.iter().any(|f| f.field.contains("parent_id"))),
            "the failure has to name the field: {err:?}"
        );
    }

    /// A cycle cannot be produced by this API and can be typed by hand. Nothing recurses here, so
    /// it cannot blow the stack either: the order is a count-down, and leftovers are the cycle.
    #[test]
    fn a_cycle_in_the_archive_is_refused_rather_than_looping() {
        let a = item(1, Some(2));
        let b = item(2, Some(1));
        let err = order(&doc(&format!("{a},{b}"))).expect_err("a cycle is refused");
        assert!(matches!(err, AppError::Validation(_)));
    }

    #[test]
    fn an_item_that_is_its_own_parent_is_refused() {
        let err = order(&doc(&item(1, Some(1)))).expect_err("self-parenthood is refused");
        assert!(matches!(err, AppError::Validation(_)));
    }

    #[test]
    fn a_duplicated_item_id_is_refused() {
        let d = doc(&format!("{},{}", item(1, None), item(1, None)));
        assert!(order(&d).is_err(), "two items cannot be one item");
    }
}
