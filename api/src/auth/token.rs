use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::RngCore;
use sha2::{Digest, Sha256};

pub const PREFIX: &str = "tal_";

pub struct NewToken {
    pub plain: String,
    pub hash: Vec<u8>,
}

pub fn generate() -> NewToken {
    let mut bytes = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut bytes);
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
}
