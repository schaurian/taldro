//! Taldro-minted tags, spec "Fresh tags for printing".
//!
//! `tt-` marks a tag as one taldro issued, which is what lets a scanner recognise a printed label's link
//! (`CodePayload`) and what makes `generate` idempotent without a column of its own.

use rand::{Rng, RngExt};

pub const PREFIX: &str = "tt-";
/// 16 characters of base32 is 80 bits: a household would have to print more labels than there are
/// atoms in the wall they go on before a collision is worth a second thought, and the claim is
/// checked anyway.
pub const BODY: usize = 16;
pub const ALPHABET: &[u8; 32] = b"abcdefghijklmnopqrstuvwxyz234567";

/// `tt-` and 16 lowercase base32 characters, drawn from 10 random bytes five bits at a time.
pub fn mint<R: Rng + ?Sized>(rng: &mut R) -> String {
    let mut bytes = [0u8; BODY * 5 / 8];
    rng.fill(&mut bytes);
    let mut out = String::with_capacity(PREFIX.len() + BODY);
    out.push_str(PREFIX);
    for i in 0..BODY {
        let bit = i * 5;
        let hi = u16::from(bytes[bit / 8]) << 8;
        let lo = u16::from(*bytes.get(bit / 8 + 1).unwrap_or(&0));
        let window = (hi | lo) >> (11 - (bit % 8));
        out.push(ALPHABET[usize::from(window) & 0x1f] as char);
    }
    out
}

/// Whether `tag` has the shape [`mint`] produces. It says nothing about who holds it.
pub fn is_generated(tag: &str) -> bool {
    let Some(body) = tag.strip_prefix(PREFIX) else {
        return false;
    };
    body.len() == BODY && body.bytes().all(|b| ALPHABET.contains(&b))
}

#[cfg(test)]
mod tests {
    use super::*;
    use rand::SeedableRng;

    #[test]
    fn a_minted_tag_is_the_prefix_and_sixteen_base32_characters() {
        let mut rng = rand::rngs::StdRng::seed_from_u64(7);
        for _ in 0..1000 {
            let tag = mint(&mut rng);
            assert_eq!(tag.len(), PREFIX.len() + BODY);
            assert!(tag.starts_with(PREFIX), "{tag}");
            assert!(
                tag[PREFIX.len()..]
                    .chars()
                    .all(|c| ALPHABET.contains(&(c as u8))),
                "{tag} is not lowercase base32"
            );
            assert!(is_generated(&tag), "{tag}");
        }
    }

    #[test]
    fn nothing_else_is_generated() {
        for not_one in [
            "",
            "tt-",
            "tt-abcdefghijklmn2",
            "tt-abcdefghijklmn234",
            "tt-ABCDEFGHIJKLMN23",
            "tt-abcdefghijklmn01",
            "xx-abcdefghijklmn23",
            "4006381333931",
        ] {
            assert!(!is_generated(not_one), "{not_one:?}");
        }
    }

    #[test]
    fn two_mints_differ() {
        let mut rng = rand::rngs::StdRng::seed_from_u64(1);
        assert_ne!(mint(&mut rng), mint(&mut rng));
    }
}
