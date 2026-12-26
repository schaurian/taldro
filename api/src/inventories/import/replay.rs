//! The archive, written -- through the same doors an ordinary write goes through.
//!
//! Nothing here inserts a tag or a number by hand. `tags::claim` is where every rule about who
//! may hold a string lives -- `tags::replace_tags` and `numbers::set_number`, what the item routes
//! call, are a claim after clearing what the item held before, which an item minted here never
//! has -- and calling anything else would mean a second implementation of rules that already
//! have one. A photograph is not replayed at all any more: it arrives after the
//! import, over `PATCH /inventories/{inv}/items/{id}`, through the same door every other upload
//! goes through (issue #281). The three things this
//! module does add are the three an ordinary write never has to do: order a whole tree so that
//! parents exist before their children, replay numbers that belong to nobody, and put items back
//! in the trash they were in.
//!
//! Every write is inside the caller's transaction, and the caller commits once at the end. Nothing
//! here waits on the network: the body is spooled before the transaction opens, and the
//! photographs are not in it.

use std::collections::{BTreeMap, BTreeSet, VecDeque};

use sqlx::types::Json as SqlJson;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::import::document::ImportDocument;
use crate::inventories::model::create_owned;
use crate::items::model::Patch;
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
    /// Items whose parent the archive did not carry, placed at the top level ([`Order::detached`]).
    pub detached: i64,
    /// The archive's item id to the `deleted_at` it is put back in the trash with, for every item
    /// that goes back into the trash: its own, or -- for an item the archive calls live but whose
    /// box it calls trashed -- the nearest trashed ancestor's. See [`trash`].
    pub deleted_at: BTreeMap<Uuid, OffsetDateTime>,
}

/// The replay order, and which items arrive without the parent the archive named.
#[derive(Debug)]
pub struct Order {
    /// Indices into `doc.items`, parents before children.
    pub indices: Vec<usize>,
    /// Items whose `parent_id` names an item this archive does not carry. They are placed at the
    /// top level and counted, not refused: an export is not a snapshot, so a box deleted or purged
    /// while its contents were being written produces exactly this archive, and refusing it would
    /// refuse a person's only copy for a box that no longer exists. A loop is still refused -- it
    /// has no top to place anything at, and no export produces one.
    pub detached: BTreeSet<usize>,
}

/// Indices into `doc.items`, parents before children.
///
/// Iterative and by counting, never recursive: an archive can nest a thousand boxes and a
/// recursive walk would meet the stack before it met a limit. Whatever cannot be reached from a
/// root is a cycle, and naming the first of those items is more use than saying the tree is bad.
///
/// **Linearithmic, and that is the point.** The first version of this function made a pass over
/// everything still unplaced and placed whatever was ready; a legal manifest that lists a deep
/// parent chain child-first placed exactly ONE item per pass, so a 16 000-item archive took 66
/// seconds and 239 000 minimal items -- which fit in a 64 MiB manifest deflating to 1.36 MiB --
/// took hours of one pegged worker while holding the single import slot. It could not even be
/// cut short: the loop is synchronous, so the route's 600 s deadline never got a chance to fire.
/// This walks a children map from the roots instead, which is one visit per item plus the
/// `BTreeMap` lookup that resolves each parent id: O(n log n), whatever order the archive lists.
///
/// Every error sentence here is word for word the one the counting version produced, because a
/// client branches on them and an archive that was refused yesterday must be refused the same way
/// today.
pub fn order(doc: &ImportDocument) -> AppResult<Order> {
    let mut by_id: BTreeMap<Uuid, usize> = BTreeMap::new();
    for (index, item) in doc.items.iter().enumerate() {
        if by_id.insert(item.id, index).is_some() {
            return Err(AppError::field(
                &format!("items[{index}].id"),
                "appears twice in the archive",
            ));
        }
    }

    // Parent index -> its children, and the items that have no parent at all -- which includes an
    // item whose parent this archive does not carry (see `Order::detached`).
    let mut children: Vec<Vec<usize>> = vec![Vec::new(); doc.items.len()];
    let mut roots: Vec<usize> = Vec::new();
    let mut detached = BTreeSet::new();
    for (index, item) in doc.items.iter().enumerate() {
        match item.parent_id {
            None => roots.push(index),
            Some(parent) => match by_id.get(&parent) {
                Some(&at) => children[at].push(index),
                None => {
                    roots.push(index);
                    detached.insert(index);
                }
            },
        }
    }

    // Breadth first from the roots. A queue and not recursion, for the thousand-deep box; the
    // order within one parent is the archive's own, so a re-export of a re-import is stable.
    let mut out = Vec::with_capacity(doc.items.len());
    let mut queue: VecDeque<usize> = roots.into_iter().collect();
    while let Some(index) = queue.pop_front() {
        out.push(index);
        queue.extend(children[index].iter().copied());
    }

    if out.len() != doc.items.len() {
        // Whatever the walk never reached is waiting on something that is itself waiting: a loop,
        // or an item hanging off one. The lowest index of them is named, which is the item the
        // counting version named too.
        let mut reached = vec![false; doc.items.len()];
        for &index in &out {
            reached[index] = true;
        }
        let index = reached
            .iter()
            .position(|&seen| !seen)
            .expect("out is shorter than items, so one was missed");
        return Err(AppError::field(
            &format!("items[{index}].parent_id"),
            "is part of a loop: an item cannot be inside itself",
        ));
    }
    Ok(Order {
        indices: out,
        detached,
    })
}

/// The inventory and every item, live, with its tags and its number.
/// `order` is the caller's, computed BEFORE the transaction opened. Deliberately a parameter and
/// not a call: ordering a quarter of a million items is pure CPU, and doing it in here meant doing
/// it with a database transaction already open and the single import slot already held.
pub async fn inventory_and_items(
    tx: &mut PgTransaction<'_>,
    owner: Uuid,
    doc: &ImportDocument,
    order: &Order,
) -> AppResult<Built> {
    let mut v = Validator::new();
    let name = v.text("inventory.name", &doc.inventory.name, 1, 100);
    // The column's own check, said first, so a hand-edited value is a 422 naming the field and not
    // a constraint violation answered as a 500. Absent -- an archive from before the field was
    // exported -- is the column's default, 24.
    if !(0..=120).contains(&doc.inventory.default_warranty_months) {
        v.fail(
            "inventory.default_warranty_months",
            "must be between 0 and 120",
        );
    }
    v.finish()?;
    let warranty_months =
        i16::try_from(doc.inventory.default_warranty_months).expect("checked to be 0..=120");
    // Load-bearing, not tidiness: `inventories.next_number` carries a check constraint over
    // 0..=NUMBER_SPACE, and a manifest is a file somebody can edit. Without this clamp a
    // `"next_number": 2147483647` is a constraint violation, which is a 500 on a route whose whole
    // contract is that hostile input gets a sentence. `a_next_number_past_the_end_of_the_space_is
    // _clamped_and_never_a_500` is what says so.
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
    // The warranty default rides along for the same reason: `create_owned` takes the column's
    // default, and an inventory that said 36 months must not come back saying 24.
    sqlx::query!(
        "update inventories set created_at = $2, default_warranty_months = $3 where id = $1",
        inventory_id,
        doc.inventory.created_at,
        warranty_months
    )
    .execute(&mut **tx)
    .await?;
    // The advisory lock every writer of this inventory takes. Nobody else can see this inventory
    // yet, so it can never be contended -- it is taken because `numbers::assign_next` documents
    // that its callers hold it, and an import that quietly does not is an import that will be
    // wrong the day someone adds a second writer.
    queries::lock_inventory(tx, inventory_id, crate::config::LOCK_TIMEOUT).await?;

    let today = time::OffsetDateTime::now_utc().date();
    let mut ids = BTreeMap::new();
    let mut items = 0i64;
    let mut trashed = 0i64;
    let mut deleted_at: BTreeMap<Uuid, OffsetDateTime> = BTreeMap::new();

    for &index in &order.indices {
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
        // The purchase under the rules a PATCH obeys, with no receipt: the archive's receipt is
        // uploaded after the manifest and pointed at then (#377).
        let purchase = item.purchase.as_ref().map(|p| {
            let write = crate::items::purchase::PurchaseWrite {
                price_minor: p.price_minor,
                currency: p.currency.clone(),
                purchased_on: p.purchased_on,
                shop: p.shop.clone(),
                warranty_until: p.warranty_until,
                warranty_source: p.warranty_source,
                receipt_id: None,
            };
            crate::items::purchase::validate(&mut v, &field("purchase"), &write, today)
        });
        v.finish()?;

        let new_id = Uuid::now_v7();
        let parent = if order.detached.contains(&index) {
            None
        } else {
            item.parent_id
                .map(|old| *ids.get(&old).expect("order() placed the parent first"))
        };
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
        //
        // `claim`, not `replace_tags` / `set_number`, because `new_id` was minted three lines up
        // and holds nothing: what those two add -- deleting the item's old tags, reading and
        // deleting its old number -- is three statements per item that can only find nothing, and
        // at twenty thousand items they were sixty thousand round trips of a 33-second import
        // (perf-api PR). The claim, which is where every rule about a string lives, is the same
        // call either way. `an_import_spends_a_few_statements_per_item` counts them.
        tags::claim(tx, inventory_id, new_id, &tag_list, tags::Kind::Tag)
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
            tags::claim(
                tx,
                inventory_id,
                new_id,
                std::slice::from_ref(&number),
                tags::Kind::Number,
            )
            .await
            .map_err(|e| self_conflict(e, &field("number")))?;
        }

        if let Some(p) = purchase {
            crate::items::purchase::write(tx, inventory_id, new_id, &Patch::Value(p)).await?;
        }

        ids.insert(item.id, new_id);
        // Spec section 3, invariant 3: a trashed item has no live descendant. Every trash and
        // restore keeps it, and the purges lean on it -- `ON DELETE CASCADE` takes the whole
        // subtree, so a live item under a purged box would be deleted in silence. An archive can
        // still say it: one written while a box was trashed and restored under the export, or one
        // edited by hand. So an item the archive calls live goes into the trash with its nearest
        // trashed ancestor, in that ancestor's deletion group, exactly as trashing the box would
        // have taken it -- and a restore of the box brings it back with the box. Parents come
        // first in `order`, so the parent's verdict is already in the map.
        let parent_deleted = parent
            .and(item.parent_id)
            .and_then(|old| deleted_at.get(&old).copied());
        match item.deleted_at.or(parent_deleted) {
            Some(at) => {
                deleted_at.insert(item.id, at);
                trashed += 1;
            }
            None => items += 1,
        }
    }

    Ok(Built {
        inventory_id,
        ids,
        items,
        trashed,
        detached: i64::try_from(order.detached.len()).unwrap_or(i64::MAX),
        deleted_at,
    })
}

/// The numbers nobody holds, because their item was purged. A step of its own, after
/// `inventory_and_items`, because it is the last write an import makes that can fail on what the
/// archive says (decided question 20): every item row exists by the time it runs, so a collision
/// here is the late failure all-or-nothing is proved against. An ordinary purge leaves exactly
/// this row behind (`kind = 'number'`, `item_id` null), which is how the export produced the list
/// in the first place.
///
/// The counter is NOT moved here. It is the archive's `next_number`, clamped, and nothing else:
/// every string the archive holds -- a live number, a trashed one, a retired one, a tag -- is a
/// row by the time the next create runs, and the counter's walk skips every row, so nothing can
/// be reissued whatever the counter says. Carrying it past the highest number the archive held
/// was a second rule that broke the first: a person who typed the custom number `999-999` on the
/// server they exported from left that server numbering normally, and the restored inventory with
/// a counter of 1 000 000 that refused every create with `numbers_exhausted`.
///
/// **One statement, not one per number** (security review 2026-12-25): row by row, 100 000
/// retired numbers took 21 s with the slot and the transaction held. Every string is validated
/// first; then one query finds the first that collides -- with an earlier one in the list or with
/// a number or tag the items already hold, judged on the tag key as every claim is -- and names
/// it, which is the sentence the row-by-row version gave; then one `unnest` insert writes them all.
pub async fn retired_numbers(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    doc: &ImportDocument,
) -> AppResult<()> {
    if doc.retired_numbers.is_empty() {
        return Ok(());
    }
    let mut v = Validator::new();
    let tags: Vec<String> = doc
        .retired_numbers
        .iter()
        .enumerate()
        .map(|(n, tag)| {
            v.text(
                &format!("retired_numbers[{n}]"),
                tag,
                numbers::NUMBER_MIN,
                numbers::NUMBER_MAX,
            )
        })
        .collect();
    v.finish()?;
    let collision = sqlx::query!(
        r#"with listed as (
             select tag, ord, taldro_tag_key(tag) as key
             from unnest($2::text[]) with ordinality as l(tag, ord)
           ), ranked as (
             select tag, ord, key, row_number() over (partition by key order by ord) as rn
             from listed
           )
           select (ord - 1)::int as "index!", tag as "tag!"
           from ranked r
           where r.rn > 1
              or exists (select 1 from item_tags t
                         where t.inventory_id = $1 and t.tag_key = r.key)
           order by ord
           limit 1"#,
        inventory_id,
        &tags[..]
    )
    .fetch_optional(&mut **tx)
    .await?;
    if let Some(c) = collision {
        return Err(AppError::field(
            &format!("retired_numbers[{}]", c.index),
            &format!("{:?} is claimed twice in this archive", c.tag),
        ));
    }
    sqlx::query!(
        "insert into item_tags (inventory_id, tag, item_id, kind)
         select $1, unnest($2::text[]), null, 'number'",
        inventory_id,
        &tags[..]
    )
    .execute(&mut **tx)
    .await
    .map_err(|e| {
        if is_unique_violation(&e) {
            AppError::field(
                "retired_numbers",
                "a number is claimed twice in this archive",
            )
        } else {
            AppError::from(e)
        }
    })?;
    Ok(())
}

/// Back into the trash, last, so nothing before it has to reason about a half-trashed tree.
///
/// One `deletion_id` per distinct `deleted_at`, which is what preserves *what was thrown away
/// together* -- and therefore what a restore restores. The timestamps are the archive's, because
/// they are data: the consequence, that an old enough trashed item is purged by the next sweep,
/// is the retention policy working. `deleted_at` is [`Built::deleted_at`]: the archive's own
/// verdicts plus every live item it placed under a trashed one, which joins that one's group.
pub async fn trash(
    tx: &mut PgTransaction<'_>,
    deleted_at: &BTreeMap<Uuid, OffsetDateTime>,
    ids: &BTreeMap<Uuid, Uuid>,
) -> AppResult<()> {
    let mut groups: BTreeMap<OffsetDateTime, Uuid> = BTreeMap::new();
    for (old, &at) in deleted_at {
        let deletion_id = *groups.entry(at).or_insert_with(Uuid::now_v7);
        let id = ids.get(old).expect("every item was inserted");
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
        let order = order(&d).expect("a tree orders").indices;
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

    /// The archive an export produces when a box is purged while its contents are being written:
    /// the child is in it, the parent is not. It arrives at the top level and is counted, and its
    /// own children stay inside it.
    #[test]
    fn a_parent_that_is_not_in_the_archive_leaves_its_child_at_the_top_level() {
        let d = doc(&format!("{},{}", item(3, Some(2)), item(2, Some(9))));
        let order = order(&d).expect("a missing parent is not a refusal");
        assert_eq!(
            order.detached,
            BTreeSet::from([1]),
            "item 2, and only item 2"
        );
        assert_eq!(
            order.indices,
            vec![1, 0],
            "the orphan first, then what is inside it"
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

    /// **MUST-RUN mutation target.** The shape that used to take hours: a legal manifest listing
    /// one deep parent chain CHILD FIRST. The counting version placed exactly one item per pass
    /// over everything still unplaced, so this was quadratic -- the review measured 16 000 items
    /// at 66 seconds, and 239 000 of them fit in a manifest that deflates to 1.36 MiB. It held
    /// the single import slot, a database connection and a transaction the whole time, and the
    /// route's 600 s deadline could not fire because the loop is synchronous.
    ///
    /// The bound is deliberately generous -- the walk itself is well under a second on any host
    /// this runs on, and the assertion is not a benchmark. Five seconds is "not quadratic": the
    /// counting version does not finish this in an hour.
    /// Mutation: restore the pass-and-count loop -> this test never returns inside the bound.
    #[test]
    fn a_deep_chain_listed_child_first_orders_in_linear_time() {
        const N: usize = 200_000;
        // Built by hand rather than through `document::parse`: this is about `order`, and a
        // 60 MiB JSON fixture would measure serde instead.
        let id = |n: usize| {
            Uuid::parse_str(&format!("018f4b2c-0000-7000-8000-{n:012}")).expect("a uuid")
        };
        let mut d = doc("");
        d.items = (0..N)
            .rev()
            .map(|n| crate::inventories::import::document::ImportItem {
                id: id(n),
                // Item n hangs off item n-1, and the list runs from N-1 down to 0: every item but
                // the last one names a parent that has not been listed yet.
                parent_id: (n > 0).then(|| id(n - 1)),
                name: format!("Item {n}"),
                description: String::new(),
                quantity: 1,
                number: None,
                tags: Vec::new(),
                properties: BTreeMap::new(),
                created_at: d.inventory.created_at,
                updated_at: d.inventory.created_at,
                deleted_at: None,
                image: None,
                purchase: None,
            })
            .collect();

        let started = std::time::Instant::now();
        let order = order(&d).expect("a chain orders").indices;
        let took = started.elapsed();
        assert_eq!(order.len(), N, "every item is ordered exactly once");
        // Parents first: the list was child-first, so the order has to be the reverse of it.
        assert_eq!(d.items[order[0]].id, id(0), "the root comes first");
        assert_eq!(d.items[order[N - 1]].id, id(N - 1), "the leaf comes last");
        assert!(
            took < std::time::Duration::from_secs(5),
            "ordering {N} items took {took:?}: that is the quadratic loop, not a slow host"
        );
    }

    #[test]
    fn a_duplicated_item_id_is_refused() {
        let d = doc(&format!("{},{}", item(1, None), item(1, None)));
        assert!(order(&d).is_err(), "two items cannot be one item");
    }
}
