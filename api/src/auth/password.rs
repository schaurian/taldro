use argon2::{Argon2, PasswordHash, PasswordHasher, PasswordVerifier};
use std::sync::LazyLock;

use crate::capacity::{ARGON2_MIB, Budget};
use crate::error::{AppError, AppResult};

/// Argon2id, v19, m=19456 t=2 p=1 (the crate defaults), with a 16-byte salt from the OS RNG
/// (`getrandom`, argon2's default feature) -- the same hash argon2 0.5 wrote with `SaltString`.
pub fn hash(password: &str) -> AppResult<String> {
    Argon2::default()
        .hash_password(password.as_bytes())
        .map(|h| h.to_string())
        .map_err(|e| AppError::Internal(anyhow::anyhow!("hashing password: {e}")))
}

pub fn verify(password: &str, hash: &str) -> bool {
    let Ok(parsed) = PasswordHash::new(hash) else {
        return false;
    };
    Argon2::default()
        .verify_password(password.as_bytes(), &parsed)
        .is_ok()
}

/// A real hash verified against when the email is unknown, so login takes the same time either way.
pub static DUMMY_HASH: LazyLock<String> =
    LazyLock::new(|| hash("dummy-password-for-constant-time").expect("hashing a constant"));

/// Hashes off the async runtime, holding [`ARGON2_MIB`] of the memory budget while it runs, or
/// answers 503 when that does not come in time.
pub async fn hash_async(budget: &Budget, password: String) -> AppResult<String> {
    let permit = budget.acquire(ARGON2_MIB, "argon2 hash").await?;
    tokio::task::spawn_blocking(move || {
        // Released when the hash is done, not when the request is: see `capacity::Permit`.
        let _permit = permit;
        hash(&password)
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))?
}

/// Verifies off the async runtime, holding [`ARGON2_MIB`] of the memory budget while it runs.
///
/// Every caller asks the budget the same way whatever it verifies against: `login` passes the
/// dummy hash for an unknown email through this same call, so an unknown email waits for the same
/// permits and is refused with the same 503 as a known one. A budget check that only one of the
/// two paths paid would tell a caller which emails exist.
///
/// A failed join is not a wrong password: the blocking task panicked or the runtime is shutting
/// down. The caller has nowhere to put that distinction -- a login either succeeds or does not --
/// so the answer stays `false`, but it is logged rather than swallowed, because a password that
/// is silently always wrong looks exactly like a user who forgot it.
pub async fn verify_async(budget: &Budget, password: String, hash: String) -> AppResult<bool> {
    let permit = budget.acquire(ARGON2_MIB, "argon2 verify").await?;
    match tokio::task::spawn_blocking(move || {
        let _permit = permit;
        verify(&password, &hash)
    })
    .await
    {
        Ok(verified) => Ok(verified),
        Err(e) => {
            tracing::error!(error = %e, "password verification task failed; treating as a mismatch");
            Ok(false)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_and_rejections() {
        let h = hash("hunter22").unwrap();
        assert!(h.starts_with("$argon2id$"));
        assert!(verify("hunter22", &h));
        assert!(!verify("hunter23", &h));
        assert!(!verify("hunter22", "not a hash"));
        assert!(!verify("anything", &DUMMY_HASH));
    }

    /// Written by argon2 0.5.3 (`SaltString::generate(&mut OsRng)` + `hash_password`, the code this
    /// module had before 0.6) for "correct horse battery staple". Every password in the database
    /// was hashed that way, so a crate upgrade that stopped verifying this locks every user out.
    /// Mutation: change one character of the stored hash -> the first assertion fails.
    const ARGON2_0_5_HASH: &str = "$argon2id$v=19$m=19456,t=2,p=1$YQjFKgsDKcqZi9y1mO35Dw$YsMSVjN6jWnaiJdcPzuAkyGHp+3L40nfX37YiJFissk";

    #[test]
    fn a_hash_from_argon2_0_5_still_verifies() {
        assert!(verify("correct horse battery staple", ARGON2_0_5_HASH));
        assert!(!verify("correct horse battery stapler", ARGON2_0_5_HASH));
    }

    /// The parameters and salt length of a fresh hash are the ones 0.5 wrote, so old and new rows
    /// cost the same to check. Mutation: `Argon2::new(.., Params::new(8192, 2, 1, None))` -> the
    /// prefix differs.
    #[test]
    fn a_fresh_hash_keeps_the_old_parameters_and_salt_length() {
        let h = hash("hunter22").unwrap();
        assert!(h.starts_with("$argon2id$v=19$m=19456,t=2,p=1$"), "{h}");
        let parsed = PasswordHash::new(&h).unwrap();
        assert_eq!(parsed.salt.unwrap().len(), 16);
        let old = PasswordHash::new(ARGON2_0_5_HASH).unwrap();
        assert_eq!(old.salt.unwrap().len(), 16);
        assert_ne!(hash("hunter22").unwrap(), h, "a fresh salt every time");
    }
}
