//! Plan keys for the integration tests: a configuration that trusts a test signer, instance mode,
//! and claims written straight into `plan_claims` for the tests that are about what a claim DOES
//! rather than how it is redeemed.

use sqlx::PgPool;
use taldro::config::Config;
use taldro::plan::key::{Claims, Verified, Verifier, verify};
use taldro::plan::state::InstanceKey;
use taldro::plan::testing::TestSigner;
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

/// `config`, trusting `signer`'s public key.
pub fn trusting(mut config: Config, signer: &TestSigner) -> Config {
    config.plan_pubkeys = signer.public_keys();
    config
}

/// `config` in instance mode under `key`.
pub fn instance(config: Config, signer: &TestSigner, key: &str) -> Config {
    let mut config = trusting(config, signer);
    config.plan_key = Some(InstanceKey::new(verified(signer, key)));
    config
}

pub fn verified(signer: &TestSigner, key: &str) -> Verified {
    verify(key, &Verifier::new(signer.public_keys())).expect("a test key verifies")
}

/// A live claim of `key` for `user_id`, the row redemption writes.
pub async fn insert_claim(pool: &PgPool, signer: &TestSigner, user_id: Uuid, key: &str) {
    let v = verified(signer, key);
    sqlx::query(
        "insert into plan_claims (key_id, subject, user_id, key, plan, expires_at)
         values ($1, $2, $3, $4, $5, $6)",
    )
    .bind(&v.claims.jti)
    .bind(&v.claims.sub)
    .bind(user_id)
    .bind(&v.key)
    .bind(v.claims.plan.as_str())
    .bind(v.claims.exp)
    .execute(pool)
    .await
    .unwrap();
}

/// Signs `claims`, writes the live claim for `user_id`, and returns the key.
pub async fn hold(pool: &PgPool, signer: &TestSigner, user_id: Uuid, claims: &Claims) -> String {
    let key = signer.sign(claims);
    insert_claim(pool, signer, user_id, &key).await;
    key
}

fn now() -> OffsetDateTime {
    OffsetDateTime::now_utc()
}

/// Lapsed more than a year ago: far past any grace.
pub fn lapsed(mut c: Claims) -> Claims {
    c.nbf -= Duration::days(800);
    c.exp = c.nbf + Duration::days(365);
    c
}

/// Expired three days ago, inside its fourteen days of grace.
pub fn in_grace(mut c: Claims) -> Claims {
    c.nbf -= Duration::days(400);
    c.exp = now() - Duration::days(3);
    c
}

/// Starts in twenty days.
pub fn not_yet_valid(mut c: Claims) -> Claims {
    c.nbf = now() + Duration::days(20);
    c.exp = c.nbf + Duration::days(365);
    c
}
