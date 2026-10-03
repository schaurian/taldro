//! The canonical mailbox of an address, and its keyed hash: what a removal remembers about the
//! person once their account is gone (security audit M3 follow-up). The rule is the hosted-billing
//! design's (*The taste*): lower-cased, a `+tag` stripped on every domain, dots stripped on
//! `gmail.com` / `googlemail.com` (one mailbox, so the domain is folded to `gmail.com` too). The
//! hash is HMAC-SHA256 under `TALDRO_MAILBOX_HMAC_KEY`, or, while that is unset, the per-database
//! key migration 0020 generated. Without the key the hash is not reversible by trying addresses,
//! and the table holding it holds no address.
//!
//! Setting `TALDRO_MAILBOX_HMAC_KEY` later changes every hash: the removals recorded before keep
//! their account half (`member_removals`) but lose their mailbox half. Set it once, early.

use ring::hmac;
use sqlx::PgExecutor;
use uuid::Uuid;

use crate::config::Config;
use crate::error::AppResult;

/// `K.Doe+shop@GoogleMail.com` and `kdoe@gmail.com` are one mailbox; `k.doe@example.com` and
/// `kdoe@example.com` are two.
pub fn canonical(email: &str) -> String {
    let email = email.trim().to_lowercase();
    let Some((local, domain)) = email.rsplit_once('@') else {
        return email;
    };
    let local = local.split_once('+').map_or(local, |(base, _)| base);
    match domain {
        "gmail.com" | "googlemail.com" => format!("{}@gmail.com", local.replace('.', "")),
        _ => format!("{local}@{domain}"),
    }
}

pub fn hmac_of(key: &[u8], email: &str) -> Vec<u8> {
    let key = hmac::Key::new(hmac::HMAC_SHA256, key);
    hmac::sign(&key, canonical(email).as_bytes())
        .as_ref()
        .to_vec()
}

/// The key: the configured one, else the database's own.
pub async fn key(exec: impl PgExecutor<'_>, config: &Config) -> AppResult<Vec<u8>> {
    if let Some(k) = &config.mailbox_hmac_key {
        return Ok(k.0.clone());
    }
    Ok(
        sqlx::query_scalar!("select value from instance_secrets where name = 'mailbox_hmac'")
            .fetch_one(exec)
            .await?,
    )
}

/// The mailbox hash of `user_id`'s current address.
pub async fn of_user(
    conn: &mut sqlx::PgConnection,
    config: &Config,
    user_id: Uuid,
) -> AppResult<Vec<u8>> {
    let email = sqlx::query_scalar!("select email from users where id = $1", user_id)
        .fetch_one(&mut *conn)
        .await?;
    let key = key(&mut *conn, config).await?;
    Ok(hmac_of(&key, &email))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_mailbox_however_it_is_spelled() {
        assert_eq!(canonical(" K.Doe+shop@GoogleMail.com "), "kdoe@gmail.com");
        assert_eq!(canonical("k.d.oe@gmail.com"), "kdoe@gmail.com");
        assert_eq!(canonical("Ann+x@Example.com"), "ann@example.com");
        // Dots matter outside Gmail.
        assert_ne!(canonical("a.nn@example.com"), canonical("ann@example.com"));
        assert_eq!(
            hmac_of(b"k", "ANN+1@example.com"),
            hmac_of(b"k", "ann@example.com")
        );
        assert_ne!(
            hmac_of(b"k", "ann@example.com"),
            hmac_of(b"other", "ann@example.com")
        );
    }
}
