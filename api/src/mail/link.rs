//! The tokens in the links: how they are made, hashed, addressed and redeemed.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::TryRng;
use sha2::{Digest, Sha256};
use sqlx::{PgExecutor, PgTransaction};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};

/// Which mail a token belongs to. Stored as text with a check constraint, like `Role`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, sqlx::Type)]
#[sqlx(type_name = "text", rename_all = "snake_case")]
pub enum Kind {
    Verify,
    Reset,
    EmailChange,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Verify => "verify",
            Kind::Reset => "reset",
            Kind::EmailChange => "email_change",
        }
    }
}

pub struct LinkToken {
    pub plain: String,
    pub hash: Vec<u8>,
}

/// 32 random bytes, base64url without padding in the link (43 characters), SHA-256 of that string
/// in the database. No `tal_` prefix: this is not a bearer and must never pass as one.
pub fn generate() -> LinkToken {
    let mut bytes = [0u8; 32];
    // The OS RNG directly, as before; a failing one panics rather than handing out zeroes.
    rand::rngs::SysRng
        .try_fill_bytes(&mut bytes)
        .expect("the OS random number generator failed");
    let plain = URL_SAFE_NO_PAD.encode(bytes);
    let hash = hash_of(&plain);
    LinkToken { plain, hash }
}

pub fn hash_of(plain: &str) -> Vec<u8> {
    Sha256::digest(plain.as_bytes()).to_vec()
}

/// The page a link opens. An `email_change` opens the same page as a `verify`: the token carries
/// the new address, the page only posts the token.
pub fn url(public_ui_url: &str, kind: Kind, plain: &str) -> String {
    let page = match kind {
        Kind::Reset => "reset",
        Kind::Verify | Kind::EmailChange => "verify",
    };
    format!("{public_ui_url}/{page}?token={plain}")
}

pub struct Consumed {
    pub user_id: Uuid,
    pub kind: Kind,
    pub new_email: Option<String>,
}

/// A link token's row, as far as redeeming it is concerned.
struct Link {
    user_id: Uuid,
    kind: Kind,
    new_email: Option<String>,
    used_at: Option<OffsetDateTime>,
    expired: bool,
}

/// Whether `row` may be redeemed as one of `kinds`. The order of the checks is the order of
/// usefulness to a person: "already used" says more than "expired", and a token of the wrong kind
/// is as unknown as one that never existed.
fn redeemable(row: Option<Link>, kinds: &[Kind]) -> AppResult<Link> {
    let row = row.ok_or(AppError::NotFound("token"))?;
    if !kinds.contains(&row.kind) {
        return Err(AppError::NotFound("token"));
    }
    if row.used_at.is_some() {
        return Err(AppError::LinkGone("token_used"));
    }
    if row.expired {
        return Err(AppError::LinkGone("token_expired"));
    }
    Ok(row)
}

/// Refuses `plain` exactly as [`consume`] would, without locking or changing anything.
///
/// For a route that has expensive work to do before it can consume a link: `POST /auth/reset`
/// hashes the new password first, so that it holds no lock while it waits for the memory budget,
/// and asks here beforehand so that a made-up or spent token costs a row lookup, not an argon2
/// run. The answer is only a forecast; [`consume`] decides, under its locks.
pub async fn check(exec: impl PgExecutor<'_>, kinds: &[Kind], plain: &str) -> AppResult<()> {
    let row = sqlx::query_as!(
        Link,
        r#"select user_id, kind as "kind: Kind", new_email, used_at,
                  expires_at <= now() as "expired!"
           from mail_tokens where token_hash = $1"#,
        hash_of(plain)
    )
    .fetch_optional(exec)
    .await?;
    redeemable(row, kinds).map(drop)
}

/// Redeems `plain` if it names a token of one of `kinds`, marks it used, and marks every other
/// open token of the same kind for the same user used with it -- a person who asked twice and
/// clicked once has no second link left to click.
///
/// Same kind only: this is the housekeeping rule, not the security one. A *credential* change
/// ends every open link of the account whatever its kind, and that is [`invalidate_all`], which
/// the three routes that change a credential call in the same transaction.
///
/// The account row is locked `for update` first, and the link's own row only after it. Both
/// callers go on to change the account -- a reset its password, an email-change link its address
/// -- and every other change of a credential takes the account row first too, before the token and
/// link rows it then ends (`auth::guard`). Taking the link row first was the opposite order: a
/// password change holding the account and waiting to end this link, and this redemption holding
/// the link and waiting for the account, deadlocked, and Postgres picked which of the two
/// survived. In this order the redemption waits for the change and finds its link ended, or the
/// change waits for the redemption (tests/credential_race.rs).
///
/// `for update` on the link row as well: two uses of one link at the same instant cannot both
/// pass; the second waits for the first to commit and finds `used_at` set.
pub async fn consume(
    tx: &mut PgTransaction<'_>,
    kinds: &[Kind],
    plain: &str,
) -> AppResult<Consumed> {
    let hash = hash_of(plain);
    sqlx::query_scalar!(
        "select u.id from users u join mail_tokens t on t.user_id = u.id
         where t.token_hash = $1 for update of u",
        hash
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("token"))?;
    let row = sqlx::query_as!(
        Link,
        r#"select user_id, kind as "kind: Kind", new_email, used_at,
                  expires_at <= now() as "expired!"
           from mail_tokens where token_hash = $1 for update"#,
        hash
    )
    .fetch_optional(&mut **tx)
    .await?;
    let row = redeemable(row, kinds)?;
    sqlx::query!(
        "update mail_tokens set used_at = now() where user_id = $1 and kind = $2 and used_at is null",
        row.user_id,
        row.kind.as_str()
    )
    .execute(&mut **tx)
    .await?;
    Ok(Consumed {
        user_id: row.user_id,
        kind: row.kind,
        new_email: row.new_email,
    })
}

/// Marks every open mail token of `user_id` used, whatever its kind.
///
/// The rule every credential change answers to: a completed password reset, `taldro set-password`
/// and a completed email change each end *every* link still sitting in a mailbox for that account,
/// in the transaction that changes the credential. A password change through `POST /me/password`
/// ends every link but the reset links ([`invalidate_all_but_resets`], #319). A link whose mail was
/// still in flight is not stored yet; the store's re-check ends it (`mail::Still`).
///
/// Why kind-blind. A leaked password lets the thief ask for an email change towards an address of
/// their own and simply hold the confirmation link, which lives as long as `TALDRO_MAIL_VERIFY_TTL`.
/// The owner then does the documented remedy -- reset the password -- and the thief opens the held
/// link afterwards: the account moves to their address, they reset it from there, and the owner is
/// locked out of their own account by the very step that was supposed to save it. The mirror is a
/// reset link left in the *old* mailbox after the address has moved. Neither is closed by ending
/// links of one kind, so the remedy has to end them all.
///
/// A plain first-time verification is not a credential change and deliberately does not come here:
/// it proves control of the mailbox the account already names, changes no secret, and ending the
/// reset link the same person asked for a minute earlier would break "register, ask for a reset,
/// then click verify" for no gain to anyone.
pub async fn invalidate_all(tx: &mut PgTransaction<'_>, user_id: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update mail_tokens set used_at = now() where user_id = $1 and used_at is null",
        user_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

/// Marks every open mail token of `user_id` used except its reset links: what a password change
/// made through `POST /me/password` ends (#319).
///
/// The reset link is the one exception because of who can make that change. A thief with the
/// password and a live session can, as often as they like, and a change that ended the reset link
/// let them void the owner's way back in as fast as it was mailed. Keeping it costs nothing: the
/// link sits in the mailbox the account names, whose holder can ask for a new one at any time
/// anyway, and spending it ends every session -- the thief's with the rest. Every other kind is
/// still ended, the email-change link a thief may be holding first among them.
pub async fn invalidate_all_but_resets(tx: &mut PgTransaction<'_>, user_id: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update mail_tokens set used_at = now()
         where user_id = $1 and used_at is null and kind <> 'reset'",
        user_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: store `plain` instead of the digest -> the 32-byte assertion reads 43.
    #[test]
    fn tokens_are_43_url_safe_characters_hashed_with_sha256() {
        let a = generate();
        let b = generate();
        assert_eq!(a.plain.len(), 43);
        assert!(
            a.plain
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
        );
        assert_ne!(a.plain, b.plain);
        assert_eq!(a.hash.len(), 32);
        assert_eq!(a.hash, hash_of(&a.plain));
        assert!(!a.plain.starts_with("tal_"));
    }

    /// Reset, verification and email-change links are looked up by this digest, so a link mailed
    /// before an upgrade must still find its row after it. Mutation: hash the bytes reversed -> the
    /// digest differs.
    #[test]
    fn the_stored_digest_is_sha256_of_the_link_token() {
        let hex: String = hash_of("known-answer-link")
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect();
        assert_eq!(
            hex,
            "09c6391c20153711800cc372c97f1caa390ad34d0989c66ee5c9dd94b6dc9106"
        );
    }

    #[test]
    fn links_open_the_page_of_their_kind() {
        assert_eq!(
            url("https://ui.test", Kind::Verify, "T"),
            "https://ui.test/verify?token=T"
        );
        assert_eq!(
            url("https://ui.test", Kind::EmailChange, "T"),
            "https://ui.test/verify?token=T"
        );
        assert_eq!(
            url("https://ui.test", Kind::Reset, "T"),
            "https://ui.test/reset?token=T"
        );
    }
}
