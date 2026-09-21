//! A signing pair made at test time, and claims to sign with it.
//!
//! In the library rather than behind `cfg(test)`, for the reason `ai::fake` is: the integration
//! tests are another crate and need it too. It forges nothing that matters -- it signs with a pair
//! it has just generated, under the id [`TEST_KID`], and no build trusts that pair unless
//! `TALDRO_PLAN_PUBKEYS` names its very public key. The production private keys live in Bitwarden.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use ring::signature::{Ed25519KeyPair, KeyPair};
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

use crate::plan::key::{Ai, Claims, PREFIX, Period, Plan, PublicKey};

pub const TEST_KID: &str = "test0000";

pub struct TestSigner {
    pair: Ed25519KeyPair,
    public: [u8; 32],
}

impl Default for TestSigner {
    fn default() -> Self {
        TestSigner::new()
    }
}

impl TestSigner {
    pub fn new() -> TestSigner {
        let rng = ring::rand::SystemRandom::new();
        let document = Ed25519KeyPair::generate_pkcs8(&rng).expect("a fresh Ed25519 pair");
        let pair = Ed25519KeyPair::from_pkcs8(document.as_ref()).expect("the pair just made");
        let mut public = [0u8; 32];
        public.copy_from_slice(pair.public_key().as_ref());
        TestSigner { pair, public }
    }

    /// The public half, as `Config.plan_pubkeys` holds it.
    pub fn public_keys(&self) -> Vec<PublicKey> {
        vec![PublicKey {
            kid: TEST_KID.to_owned(),
            bytes: self.public,
        }]
    }

    /// The public half, as `TALDRO_PLAN_PUBKEYS` spells it.
    pub fn pubkeys_env(&self) -> String {
        format!("{TEST_KID}:{}", URL_SAFE_NO_PAD.encode(self.public))
    }

    /// `claims`, signed, in the format `plan::key::verify` reads.
    pub fn sign(&self, claims: &Claims) -> String {
        let payload =
            URL_SAFE_NO_PAD.encode(serde_json::to_string(claims).expect("claims serialise"));
        let signature = URL_SAFE_NO_PAD.encode(self.pair.sign(payload.as_bytes()).as_ref());
        format!("{PREFIX}{payload}.{signature}")
    }

    /// An active key of `plan` with the working numbers, ten days into a year: a fresh customer
    /// (`sub`) and a fresh key (`jti`) every call. Tests move the dates and numbers they are about.
    pub fn claims(&self, plan: Plan) -> Claims {
        let now = OffsetDateTime::from_unix_timestamp(OffsetDateTime::now_utc().unix_timestamp())
            .expect("now, to the second");
        let (seats, items, ai) = match plan {
            Plan::Home => (
                1,
                2_000,
                Ai {
                    per_seat: 100,
                    pooled: false,
                    gateway: true,
                },
            ),
            Plan::Teams => (
                8,
                20_000,
                Ai {
                    per_seat: 300,
                    pooled: true,
                    gateway: true,
                },
            ),
            Plan::Enterprise => (
                0,
                0,
                Ai {
                    per_seat: 1,
                    pooled: true,
                    gateway: true,
                },
            ),
        };
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: TEST_KID.to_owned(),
            jti: format!("test-{}", Uuid::now_v7().simple()),
            sub: format!("cus_test_{}", Uuid::now_v7().simple()),
            name: "Test Customer".to_owned(),
            plan,
            seats,
            items,
            ai: Some(ai),
            period: Period::Month,
            nbf: now - Duration::days(10),
            exp: now + Duration::days(355),
            grace_days: 14,
            prev: None,
        }
    }
}
