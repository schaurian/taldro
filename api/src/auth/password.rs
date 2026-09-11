use argon2::password_hash::SaltString;
use argon2::password_hash::rand_core::OsRng;
use argon2::{Argon2, PasswordHash, PasswordHasher, PasswordVerifier};
use std::sync::LazyLock;

use crate::error::{AppError, AppResult};

pub fn hash(password: &str) -> AppResult<String> {
    let salt = SaltString::generate(&mut OsRng);
    Argon2::default()
        .hash_password(password.as_bytes(), &salt)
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

pub async fn hash_async(password: String) -> AppResult<String> {
    tokio::task::spawn_blocking(move || hash(&password))
        .await
        .map_err(|e| AppError::Internal(e.into()))?
}

/// A failed join is not a wrong password: the blocking task panicked or the runtime is shutting
/// down. The caller has nowhere to put that distinction -- a login either succeeds or does not --
/// so the answer stays `false`, but it is logged rather than swallowed, because a password that
/// is silently always wrong looks exactly like a user who forgot it.
pub async fn verify_async(password: String, hash: String) -> bool {
    match tokio::task::spawn_blocking(move || verify(&password, &hash)).await {
        Ok(verified) => verified,
        Err(e) => {
            tracing::error!(error = %e, "password verification task failed; treating as a mismatch");
            false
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
}
