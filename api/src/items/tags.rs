use sqlx::{Acquire, PgExecutor, PgTransaction};
use std::collections::HashSet;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::validate::Validator;

/// Spec section 9: a tag is 1 to 128 characters. `TAG_MIN` exists so `tags_schema` in
/// `items::model` and this validator read the same number.
pub const TAG_MIN: usize = 1;
pub const TAG_MAX: usize = 128;
/// Mirrors the property cap of spec section 10. Without it one request could carry the whole
/// body limit's worth of tags: validation is synchronous, so it would pin a worker thread, and
/// the insert would then write that many rows while holding the inventory lock.
pub const MAX_TAGS: usize = 100;

/// Trims, drops duplicates keeping first occurrence, and reports empty, oversized or
/// control-character tags on `tags[i]`. A list longer than `MAX_TAGS` fails on `tags` alone and
/// is not walked.
pub fn validate_tags(v: &mut Validator, tags: &[String]) -> Vec<String> {
    if tags.len() > MAX_TAGS {
        v.fail("tags", &format!("must have at most {MAX_TAGS} tags"));
        return Vec::new();
    }
    let mut seen: HashSet<String> = HashSet::with_capacity(tags.len());
    let mut out: Vec<String> = Vec::with_capacity(tags.len());
    for (i, raw) in tags.iter().enumerate() {
        let tag = raw.trim().to_owned();
        let n = tag.chars().count();
        if !(TAG_MIN..=TAG_MAX).contains(&n) {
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
        if seen.insert(tag.clone()) {
            out.push(tag);
        }
    }
    out
}

/// The item holding any of `tags` in this inventory, live or trashed, other than `item_id`.
struct Holder {
    tag: String,
    item_id: Uuid,
}

async fn holder(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    tags: &[String],
) -> AppResult<Option<Holder>> {
    Ok(sqlx::query_as!(
        Holder,
        "select tag, item_id from item_tags where inventory_id = $1 and tag = any($2) and item_id <> $3 order by tag limit 1",
        inventory_id,
        tags,
        item_id
    )
    .fetch_optional(exec)
    .await?)
}

/// Replaces the item's tag set. Errors with `TagTaken` naming the holder if any tag belongs to
/// another item of the inventory, trashed or not. Callers hold `lock_inventory`, so the check
/// before the insert is normally enough; the unique index on `(inventory_id, tag)` is the
/// fallback spec section 9 asks for, mapped to the same 409 rather than a 500. The insert runs
/// inside a savepoint because a failed statement poisons the whole transaction, and the holder
/// has to be read back afterwards.
pub async fn replace_tags(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    tags: &[String],
) -> AppResult<()> {
    if let Some(conflict) = holder(&mut **tx, inventory_id, item_id, tags).await? {
        return Err(AppError::TagTaken {
            tag: conflict.tag,
            item_id: conflict.item_id,
        });
    }
    sqlx::query!("delete from item_tags where item_id = $1", item_id)
        .execute(&mut **tx)
        .await?;
    let mut sp = tx.begin().await?;
    let inserted = sqlx::query!(
        "insert into item_tags (inventory_id, tag, item_id) select $1, unnest($2::text[]), $3",
        inventory_id,
        tags,
        item_id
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
            // The writer that beat us to the tag has committed by now, so it can be named.
            match holder(&mut **tx, inventory_id, item_id, tags).await? {
                Some(conflict) => Err(AppError::TagTaken {
                    tag: conflict.tag,
                    item_id: conflict.item_id,
                }),
                // Unreachable through the API: `validate_tags` drops duplicates, so the only
                // other way to violate the key is a caller passing the same tag twice.
                None => Err(AppError::Internal(anyhow::anyhow!(
                    "item_tags unique violation with no holder: {e}"
                ))),
            }
        }
    }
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
