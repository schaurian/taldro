use sqlx::{Acquire, PgExecutor, PgTransaction};
use std::collections::HashSet;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::validate::{Validator, bound_broken, fold_key, nfc};

/// Spec section 9: a tag is 1 to 128 characters. `TAG_MIN` exists so `tags_schema` in
/// `items::model` and this validator read the same number.
pub const TAG_MIN: usize = 1;
pub const TAG_MAX: usize = 128;
/// Mirrors the property cap of spec section 10. Without it one request could carry the whole
/// body limit's worth of tags: validation is synchronous, so it would pin a worker thread, and
/// the insert would then write that many rows while holding the inventory lock.
pub const MAX_TAGS: usize = 100;

/// Trims, drops duplicates keeping first occurrence, and reports empty, oversized (counted as
/// sent) or control-character tags on `tags[i]`. A list longer than `MAX_TAGS` fails on `tags`
/// alone and is not walked.
pub fn validate_tags(v: &mut Validator, tags: &[String]) -> Vec<String> {
    if tags.len() > MAX_TAGS {
        v.fail("tags", &format!("must have at most {MAX_TAGS} tags"));
        return Vec::new();
    }
    let mut seen: HashSet<String> = HashSet::with_capacity(tags.len());
    let mut out: Vec<String> = Vec::with_capacity(tags.len());
    for (i, raw) in tags.iter().enumerate() {
        let tag = raw.trim().to_owned();
        // The upper bound on the tag as sent, the lower on what the trim leaves (issue #315).
        if bound_broken(raw, &tag, TAG_MIN, TAG_MAX).is_some() {
            v.fail(
                &format!("tags[{i}]"),
                &format!("must be {TAG_MIN} to {TAG_MAX} characters"),
            );
            continue;
        }
        // The rule tags have always had, now shared with the other short text fields of spec
        // section 10 rather than spelled out here: same message, one place to read it.
        if !v.no_control(&format!("tags[{i}]"), &tag) {
            continue;
        }
        // Stored composed, and one tag per key: `Box` and `BOX` in one list are one tag, the
        // first spelling kept, exactly as an exact duplicate always was.
        let tag = nfc(&tag);
        if seen.insert(fold_key(&tag)) {
            out.push(tag);
        }
    }
    out
}

/// Which of the two things an `item_tags` row is. The column is text with a check constraint, the
/// same way `Role` is stored.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Tag,
    Number,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Tag => "tag",
            Kind::Number => "number",
        }
    }
}

/// Whoever holds one of the strings being claimed: an item of this inventory, trashed or not, or
/// nobody -- a retired number, `item_id` null, whose item was purged.
pub(crate) struct Holder {
    pub tag: String,
    pub item_id: Option<Uuid>,
    pub kind: String,
    pub trashed: bool,
}

pub(crate) async fn holders(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    tags: &[String],
) -> AppResult<Vec<Holder>> {
    Ok(sqlx::query_as!(
        Holder,
        r#"select t.tag, t.item_id, t.kind, coalesce(i.deleted_at is not null, false) as "trashed!"
           from item_tags t left join items i on i.id = t.item_id and i.inventory_id = t.inventory_id
           where t.inventory_id = $1
             and t.tag_key = any(select taldro_tag_key(x) from unnest($2::text[]) as x)
           order by t.tag"#,
        inventory_id,
        tags
    )
    .fetch_all(exec)
    .await?)
}

/// What stops `item_id` from holding every one of `holders`' strings as `kind`, or `None` when
/// nothing does and the claim may proceed.
///
/// In order, because the first one found is the one reported: another LIVE item's hold is
/// `tag_taken` naming it -- it is the one a person has to go and deal with; a retired number is
/// `number_retired` unless the inventory reuses numbers; and the item's own hold on the string as
/// the other kind is a 422 on the field being written. A trashed holder stops nothing.
fn blocker(holders: &[Holder], item_id: Uuid, kind: Kind, reuse_numbers: bool) -> Option<AppError> {
    if let Some((tag, holder)) = holders
        .iter()
        .filter(|h| !h.trashed)
        .find_map(|h| h.item_id.filter(|id| *id != item_id).map(|id| (&h.tag, id)))
    {
        return Some(AppError::TagTaken {
            tag: tag.clone(),
            item_id: holder,
        });
    }
    if !reuse_numbers && let Some(retired) = holders.iter().find(|h| h.item_id.is_none()) {
        return Some(AppError::NumberRetired {
            tag: retired.tag.clone(),
        });
    }
    if let Some(own) = holders
        .iter()
        .find(|h| h.item_id == Some(item_id) && h.kind != kind.as_str())
    {
        return Some(match kind {
            Kind::Tag => AppError::field(
                "tags",
                &format!("must not contain this item's own number {}", own.tag),
            ),
            Kind::Number => AppError::field("number", "is already one of this item's tags"),
        });
    }
    None
}

/// Replaces the item's tag set. The item's number is not a tag and is left exactly as it was: a
/// `PATCH` of `tags` can never take an item's number away.
pub async fn replace_tags(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    tags: &[String],
) -> AppResult<()> {
    clear_tags(tx, item_id).await?;
    claim(tx, inventory_id, item_id, tags, Kind::Tag).await
}

/// Removes every tag of the item, and never its number.
pub async fn clear_tags(tx: &mut PgTransaction<'_>, item_id: Uuid) -> AppResult<()> {
    sqlx::query!(
        "delete from item_tags where item_id = $1 and kind = 'tag'",
        item_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

/// Binds every one of `tags` to `item_id` as `kind`. The one rule for a person claiming a string,
/// a tag and a custom number alike; the counter in `numbers::assign_next` never claims, it only
/// takes what nobody holds.
///
/// Invariant: at most one holder per `(inventory_id, tag)` at every instant. The primary key of
/// `item_tags` states it in the schema; this function decides *which* holder that is.
///
/// "The same string" is judged on its key, `taldro_tag_key` (migration 0034: NFKC, then full case
/// folding), not on the exact text: `BOX`, `box` and the fullwidth `ｂｏｘ` are one tag here, so a
/// look-alike cannot be claimed beside the one it imitates (security review 2026-12-25). The key
/// is computed by the database on both sides of the comparison, so the two can never disagree.
/// Rows written before the key existed were given theirs by the migration and keep their own
/// spelling; two of them that collide stay as they are, and only a new claim is judged.
///
/// A string held by a LIVE item of the inventory is `TagTaken`, naming that item. A string held
/// by a TRASHED item is yielded: the trashed holder's row goes in the same transaction, the string
/// is bound to `item_id`, and the trashed item stays in the trash, restorable, without it. That is
/// the owner's rule -- "when I delete something it should be gone" -- so a scan or a lookup of a
/// re-used tag or number reaches the item that has it now, never the one in the trash. A RETIRED
/// number, the row a purge left behind, is `NumberRetired`: "every id is only used once", so it
/// stays taken -- unless the inventory's `reuse_numbers` is on, when the retired row is replaced.
///
/// Callers hold `lock_inventory`, so the check before the insert is normally enough; the unique
/// index on `(inventory_id, tag)` is the fallback spec section 9 asks for, mapped to the same 409
/// rather than a 500. The insert runs inside a savepoint because a failed statement poisons the
/// whole transaction, and the holder has to be read back afterwards.
pub async fn claim(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    tags: &[String],
    kind: Kind,
) -> AppResult<()> {
    if tags.is_empty() {
        return Ok(());
    }
    let found = holders(&mut **tx, inventory_id, tags).await?;
    // Read only when it can matter: a retired row is the one holder the setting decides about.
    let reuse_numbers = match found.iter().any(|h| h.item_id.is_none()) {
        true => reuses_numbers(&mut **tx, inventory_id).await?,
        false => false,
    };
    if let Some(stop) = blocker(&found, item_id, kind, reuse_numbers) {
        return Err(stop);
    }
    // Every other holder of one of `tags` is trashed or retired by now (anything else returned
    // above), so this is the move: their rows go, and the insert below binds the strings to
    // `item_id`. Under `lock_inventory` nothing can trash or restore an item of this inventory in
    // between, and the `deleted_at` filter makes the statement itself unable to take a live
    // item's string, whatever happened to the check.
    //
    // Sent only when `found` names such a row. Almost every claim -- every fresh tag, every
    // number an import replays -- finds no holder at all, and the delete was a round trip that
    // could only match nothing (perf-api PR). Were a trashed holder somehow missed here, the
    // insert below would hit the primary key and answer `tag_taken`, never take the string.
    let trashed_holder = found
        .iter()
        .any(|h| h.trashed && h.item_id != Some(item_id));
    if trashed_holder {
        sqlx::query!(
            r#"delete from item_tags t using items i
           where i.id = t.item_id and i.inventory_id = t.inventory_id
             and t.inventory_id = $1 and t.item_id <> $3
             and t.tag_key = any(select taldro_tag_key(x) from unnest($2::text[]) as x)
             and i.deleted_at is not null"#,
            inventory_id,
            tags,
            item_id
        )
        .execute(&mut **tx)
        .await?;
    }
    if reuse_numbers {
        sqlx::query!(
            "delete from item_tags where inventory_id = $1 and item_id is null
               and tag_key = any(select taldro_tag_key(x) from unnest($2::text[]) as x)",
            inventory_id,
            tags
        )
        .execute(&mut **tx)
        .await?;
    }
    let mut sp = tx.begin().await?;
    let inserted = sqlx::query!(
        "insert into item_tags (inventory_id, tag, item_id, kind) select $1, unnest($2::text[]), $3, $4",
        inventory_id,
        tags,
        item_id,
        kind.as_str()
    )
    .execute(&mut *sp)
    .await;
    match inserted {
        Ok(_) => {
            sp.commit().await?;
            Ok(())
        }
        Err(e) => {
            sp.rollback().await?;
            if !is_tag_unique_violation(&e) {
                return Err(e.into());
            }
            // The writer that beat us to the string has committed by now, so it can be named --
            // trashed or not: a create or update always leaves a live holder, and one trashed
            // since is still the row that refused the insert. A purge that retired the string in
            // between is the other committed answer, reported as retired whatever the setting:
            // this write read the rows it was allowed to replace before the insert.
            let mut found = holders(&mut **tx, inventory_id, tags).await?;
            found.retain(|h| h.item_id != Some(item_id));
            for h in &mut found {
                h.trashed = false;
            }
            match blocker(&found, item_id, kind, false) {
                Some(conflict) => Err(conflict),
                // Unreachable through the API: `validate_tags` drops duplicates, so the only
                // other way to violate the key is a caller passing the same tag twice.
                None => Err(AppError::Internal(anyhow::anyhow!(
                    "item_tags unique violation with no holder: {e}"
                ))),
            }
        }
    }
}

async fn reuses_numbers(exec: impl PgExecutor<'_>, inventory_id: Uuid) -> AppResult<bool> {
    Ok(sqlx::query_scalar!(
        "select reuse_numbers from inventories where id = $1",
        inventory_id
    )
    .fetch_optional(exec)
    .await?
    .unwrap_or(false))
}

/// A Postgres unique violation (SQLSTATE 23505) on the `item_tags` primary key.
fn is_tag_unique_violation(e: &sqlx::Error) -> bool {
    let sqlx::Error::Database(db) = e else {
        return false;
    };
    db.code().as_deref() == Some("23505") && db.constraint().is_none_or(|c| c == "item_tags_pkey")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn trims_dedupes_and_reports() {
        let mut v = Validator::new();
        let out = validate_tags(
            &mut v,
            &[
                " a ".into(),
                "a".into(),
                "".into(),
                "b\nc".into(),
                "x".repeat(129),
            ],
        );
        assert_eq!(out, vec!["a".to_owned()]);
        let crate::error::AppError::Validation(errs) = v.finish().unwrap_err() else {
            panic!()
        };
        let fields: Vec<&str> = errs.iter().map(|e| e.field.as_str()).collect();
        assert_eq!(fields, ["tags[2]", "tags[3]", "tags[4]"]);
    }

    #[test]
    fn a_c1_control_character_is_refused_like_a_c0_one() {
        // The rule section 9 has given tags since the first draft is "no control characters", and
        // `Cc` is two ranges. A tag carrying CSI (U+009B) is not merely odd: it opens an ANSI
        // escape sequence on any terminal that prints the tag, and it is invisible in the body
        // that stored it. Asserted here rather than only through a route, so the tags path is
        // pinned whatever the shared helper is later rewritten to.
        let mut v = Validator::new();
        let out = validate_tags(&mut v, &["sh\u{9b}elf".into(), "shelf".into()]);
        assert_eq!(out, vec!["shelf".to_owned()]);
        let crate::error::AppError::Validation(errs) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(errs.len(), 1);
        assert_eq!(errs[0].field, "tags[0]");
        assert_eq!(errs[0].message, crate::validate::NO_CONTROL);
    }

    #[test]
    fn too_many_tags_fail_once_without_walking_the_list() {
        let mut v = Validator::new();
        let tags: Vec<String> = (0..=MAX_TAGS).map(|i| format!("t{i}")).collect();
        assert!(validate_tags(&mut v, &tags).is_empty());
        let crate::error::AppError::Validation(errs) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(errs.len(), 1);
        assert_eq!(errs[0].field, "tags");

        let mut v = Validator::new();
        let tags: Vec<String> = (0..MAX_TAGS).map(|i| format!("t{i}")).collect();
        assert_eq!(validate_tags(&mut v, &tags).len(), MAX_TAGS);
        assert!(v.finish().is_ok());
    }
}
