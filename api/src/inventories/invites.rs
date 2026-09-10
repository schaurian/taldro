use rand::Rng;
use sqlx::PgTransaction;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::model::{InventorySummary, Role, summary};

/// No I, O, 0, 1: codes are read aloud and typed.
const ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 10;

pub fn generate_code() -> String {
    let mut rng = rand::thread_rng();
    (0..CODE_LEN)
        .map(|_| ALPHABET[rng.gen_range(0..ALPHABET.len())] as char)
        .collect()
}

/// Joins `user_id` to the invite's inventory. Idempotent: an existing member keeps their role and
/// the use counter is not incremented. Locks the invite row so a use cap cannot be overrun.
pub async fn redeem(
    tx: &mut PgTransaction<'_>,
    code: &str,
    user_id: Uuid,
) -> AppResult<InventorySummary> {
    let invite = sqlx::query!(
        r#"select id, inventory_id, role as "role: Role", expires_at, max_uses, uses
           from invites where code = $1 for update"#,
        code
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("invite"))?;

    let expired = invite
        .expires_at
        .is_some_and(|e| e <= OffsetDateTime::now_utc());
    let exhausted = invite.max_uses.is_some_and(|max| invite.uses >= max);
    if expired || exhausted {
        return Err(AppError::InviteExpired);
    }

    let inserted = sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3) on conflict do nothing",
        invite.inventory_id,
        user_id,
        invite.role.as_str()
    )
    .execute(&mut **tx)
    .await?;
    if inserted.rows_affected() == 1 {
        sqlx::query!(
            "update invites set uses = uses + 1 where id = $1",
            invite.id
        )
        .execute(&mut **tx)
        .await?;
    }
    summary(&mut **tx, invite.inventory_id, user_id).await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn codes_use_the_unambiguous_alphabet() {
        let code = generate_code();
        assert_eq!(code.len(), CODE_LEN);
        assert!(code.bytes().all(|b| ALPHABET.contains(&b)));
        assert_ne!(code, generate_code());
    }
}
