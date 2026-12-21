use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::TryRng;
use sha2::{Digest, Sha256};

pub const PREFIX: &str = "tal_";

pub struct NewToken {
    pub plain: String,
    pub hash: Vec<u8>,
}

pub fn generate() -> NewToken {
    let mut bytes = [0u8; 32];
    // The OS RNG directly, as before; a failing one panics rather than handing out zeroes.
    rand::rngs::SysRng
        .try_fill_bytes(&mut bytes)
        .expect("the OS random number generator failed");
    let plain = format!("{PREFIX}{}", URL_SAFE_NO_PAD.encode(bytes));
    let hash = hash_of(&plain);
    NewToken { plain, hash }
}

pub fn hash_of(plain: &str) -> Vec<u8> {
    Sha256::digest(plain.as_bytes()).to_vec()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shape_uniqueness_and_hash() {
        let a = generate();
        let b = generate();
        assert!(a.plain.starts_with(PREFIX));
        assert_eq!(a.plain.len(), 47);
        assert_ne!(a.plain, b.plain);
        assert_eq!(a.hash.len(), 32);
        assert_eq!(a.hash, hash_of(&a.plain));
        assert_ne!(a.hash, b.hash);
    }

    /// Bearer tokens are stored as this digest only, so it must stay byte-for-byte SHA-256 of the
    /// plain token across sha2 upgrades, or every issued token stops matching its row.
    /// Mutation: hash `plain.trim_start_matches(PREFIX)` -> the digest differs.
    #[test]
    fn the_stored_digest_is_sha256_of_the_plain_token() {
        let hex: String = hash_of("tal_known-answer")
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect();
        assert_eq!(
            hex,
            "b51d4a067904ac9ad212af294a2ec240055cffa7b1e4f1736e599d449921d7d1"
        );
    }
}
