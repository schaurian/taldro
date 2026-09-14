//! Item numbers, spec section 9 "Numbers".
//!
//! A number is a row of `item_tags` with `kind = 'number'`: it lives in the same per-inventory
//! namespace as tags, so a string is held once per inventory whichever kind holds it, and both
//! lookups find an item by its number the way they find it by a tag. An item holds at most one.
//!
//! Two ways to get one. The inventory's counter hands out `000-000` to `999-999` when an item is
//! created without a number and the inventory's `numbering` is `auto`; a person can set any other
//! text instead, on create or on update. The two follow different rules, on purpose:
//!
//! - The counter never takes anything. It walks forward from `next_number` past every string the
//!   inventory holds -- a tag, a live item's number, a trashed item's number, a retired number --
//!   and hands out the first free one. It never re-issues a number on its own.
//! - A person's claim follows the tag rules of `tags::claim`: a live holder is a 409, a trashed
//!   holder yields, and a retired number is a 409 unless the inventory reuses numbers.

use sqlx::{PgConnection, PgTransaction};
use std::collections::HashSet;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::model::Numbering;
use crate::items::tags::{self, Kind};

/// How many numbers the counter has: `000-000` to `999-999`. It is also the largest value
/// `next_number` may hold, meaning "exhausted".
pub const NUMBER_SPACE: u32 = 1_000_000;
/// A custom number is short text (spec section 10): trimmed, 1 to 64 characters, no control
/// characters. Long enough for any label someone already printed.
pub const NUMBER_MIN: usize = 1;
pub const NUMBER_MAX: usize = 64;

/// The counter's rendering of `n`: `000-000` for 0, `012-345` for 12 345, `999-999` for 999 999.
/// The only place a number is formatted; the backfill in `0002_item_numbers.sql` spells the same
/// rule in SQL, and `tests/numbers.rs` holds the two to the same strings.
pub fn render_number(n: u32) -> String {
    debug_assert!(n < NUMBER_SPACE, "{n} is past the last number");
    format!("{:03}-{:03}", n / 1000, n % 1000)
}

/// The inverse of [`render_number`]: `Some(12345)` for `"012-345"`, `None` for anything the
/// counter could not have produced. A custom number may look like `000-042`; this says only that
/// it has the shape, not who issued it.
pub fn parse_number(s: &str) -> Option<u32> {
    let (high, low) = s.split_once('-')?;
    let digits = |part: &str| part.len() == 3 && part.bytes().all(|b| b.is_ascii_digit());
    if !digits(high) || !digits(low) {
        return None;
    }
    Some(high.parse::<u32>().ok()? * 1000 + low.parse::<u32>().ok()?)
}

/// Numbers `item_id` from its inventory's counter, when the inventory numbers automatically.
///
/// Callers hold `lock_inventory`: it is what makes "read `next_number`, find a free string, insert
/// it, move the counter" one step for every other writer of the inventory, the inventory's own
/// `PATCH` included. Two creates racing in one inventory therefore get two different numbers.
///
/// `numbers_exhausted` when no free number is left at or after `next_number`. The item insert
/// before this call is rolled back with it, so the create fails as a whole.
pub async fn assign_next(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<()> {
    let settings = sqlx::query!(
        r#"select numbering as "numbering: Numbering", next_number from inventories where id = $1"#,
        inventory_id
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("inventory"))?;
    if settings.numbering == Numbering::Off {
        return Ok(());
    }
    // The check constraint keeps it in 0..=1 000 000; a value past the space is exhausted.
    let from = u32::try_from(settings.next_number).unwrap_or(NUMBER_SPACE);
    let n = next_free(tx, inventory_id, from)
        .await?
        .ok_or(AppError::NumbersExhausted)?;
    sqlx::query!(
        "insert into item_tags (inventory_id, tag, item_id, kind) values ($1, $2, $3, 'number')",
        inventory_id,
        render_number(n),
        item_id
    )
    .execute(&mut **tx)
    .await?;
    // `greatest`, not a plain assignment: spec section 9 says the counter is monotonic, and this
    // is the one statement that could walk it back. Under `lock_inventory` it cannot -- the read
    // above and this write are one step, so `n + 1` is always past what the row holds -- so this
    // is belt and braces for the day that lock is weakened or dropped: a create that read
    // `next_number = 5` while an owner set it to 100 then leaves the 100 standing instead of
    // overwriting it with 6. `tests/numbers.rs` proves the lock; nothing can reach this `greatest`
    // while the lock stands, which is the point of it.
    sqlx::query!(
        "update inventories set next_number = greatest(next_number, $2) where id = $1",
        inventory_id,
        (n + 1) as i32
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

/// The first number at or after `from` whose rendering no row of the inventory holds, in any
/// kind and whatever became of its holder.
///
/// Candidates are probed a window at a time rather than one query each: the common case is that
/// `from` itself is free and one small query answers, and an owner who winds `next_number` back
/// over a few thousand issued numbers costs a handful of queries, not thousands. The window grows
/// so that a long run of taken numbers is crossed in few round trips.
async fn next_free(
    conn: &mut PgConnection,
    inventory_id: Uuid,
    from: u32,
) -> AppResult<Option<u32>> {
    let mut start = from;
    let mut window: u32 = 16;
    while start < NUMBER_SPACE {
        let end = start.saturating_add(window).min(NUMBER_SPACE);
        let candidates: Vec<String> = (start..end).map(render_number).collect();
        let taken: HashSet<String> = sqlx::query_scalar!(
            "select tag from item_tags where inventory_id = $1 and tag = any($2)",
            inventory_id,
            &candidates
        )
        .fetch_all(&mut *conn)
        .await?
        .into_iter()
        .collect();
        if let Some(free) = (start..end)
            .zip(&candidates)
            .find(|(_, c)| !taken.contains(*c))
        {
            return Ok(Some(free.0));
        }
        start = end;
        window = (window * 4).min(4096);
    }
    Ok(None)
}

/// Gives `item_id` the custom number `number`, replacing the one it had. The previous number is
/// dropped, not retired: the item still exists, so the string is simply free again. Setting the
/// number an item already has is a no-op.
///
/// The claim follows the tag rules (`tags::claim`): held by another live item is `tag_taken`, held
/// by a trashed item yields, retired is `number_retired` unless the inventory reuses numbers, and
/// held by this item as a tag is a 422 on `number`.
pub async fn set_number(
    tx: &mut PgTransaction<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    number: &str,
) -> AppResult<()> {
    let current = sqlx::query_scalar!(
        "select tag from item_tags where item_id = $1 and kind = 'number'",
        item_id
    )
    .fetch_optional(&mut **tx)
    .await?;
    if current.as_deref() == Some(number) {
        return Ok(());
    }
    clear_number(tx, item_id).await?;
    tags::claim(
        tx,
        inventory_id,
        item_id,
        &[number.to_owned()],
        Kind::Number,
    )
    .await
}

/// Removes `item_id`'s number, if it has one. The string is free again.
pub async fn clear_number(tx: &mut PgTransaction<'_>, item_id: Uuid) -> AppResult<()> {
    sqlx::query!(
        "delete from item_tags where item_id = $1 and kind = 'number'",
        item_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn renders_three_digits_a_dash_and_three_digits() {
        assert_eq!(render_number(0), "000-000");
        assert_eq!(render_number(1), "000-001");
        assert_eq!(render_number(999), "000-999");
        assert_eq!(render_number(1000), "001-000");
        assert_eq!(render_number(12_345), "012-345");
        assert_eq!(render_number(NUMBER_SPACE - 1), "999-999");
    }

    #[test]
    fn parses_what_it_renders_and_nothing_else() {
        assert_eq!(parse_number("012-345"), Some(12_345));
        for n in [0, 1, 42, 999, 1000, 500_500, NUMBER_SPACE - 1] {
            assert_eq!(parse_number(&render_number(n)), Some(n), "{n}");
        }
        for not_one in [
            "",
            "-",
            "12-345",
            "0012-345",
            "012-34",
            "012345",
            "012_345",
            "a12-345",
            "012-34a",
            " 012-345",
            "012-345 ",
            "+12-345",
            "012--45",
            "１２３-４５６",
        ] {
            assert_eq!(parse_number(not_one), None, "{not_one:?}");
        }
    }
}
