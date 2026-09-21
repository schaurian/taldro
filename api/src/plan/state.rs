//! The plan state one process holds: the keys it trusts, this server's own key in instance mode,
//! and the signature checks it has already done.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use time::OffsetDateTime;

use crate::config::Config;
use crate::plan::dto::PlanMode;
use crate::plan::key::{KeyError, Status, Verified, Verifier, verify};

/// `TALDRO_PLAN_KEY`, verified at boot. A wrapper so the key string can never reach a log line
/// through `Config`'s `Debug`: it names a customer, and the spec keeps it out of every log.
#[derive(Clone)]
pub struct InstanceKey(Arc<Verified>);

impl InstanceKey {
    pub fn new(verified: Verified) -> InstanceKey {
        InstanceKey(Arc::new(verified))
    }

    pub fn verified(&self) -> &Arc<Verified> {
        &self.0
    }
}

impl std::fmt::Debug for InstanceKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("InstanceKey")
            .field("jti", &self.0.claims.jti)
            .field("sub", &self.0.claims.sub)
            .finish_non_exhaustive()
    }
}

/// How many verified keys a process remembers before it forgets them all. Far above any real
/// server's number of customers; the ceiling is there so a flood of distinct garbage cannot grow
/// the map -- and garbage is never inserted anyway, only keys that verified.
pub const CACHE_CAP: usize = 10_000;

/// One per process, shared by every clone of `AppState`.
pub struct Plans {
    verifier: Verifier,
    instance: Option<Arc<Verified>>,
    /// Keyed by the key STRING, not by `jti`: two different strings carrying one `jti` must never
    /// share an answer (plan decided question 12).
    cache: Mutex<HashMap<String, Arc<Verified>>>,
    free_items: u32,
}

impl Plans {
    pub fn new(config: &Config) -> Plans {
        Plans {
            verifier: Verifier::builtin().extended(config.plan_pubkeys.clone()),
            instance: config.plan_key.as_ref().map(|k| Arc::clone(k.verified())),
            cache: Mutex::new(HashMap::new()),
            free_items: config.free_items,
        }
    }

    /// Derived, never configured: a server with `TALDRO_PLAN_KEY` is in instance mode.
    pub fn mode(&self) -> PlanMode {
        if self.instance.is_some() {
            PlanMode::Instance
        } else {
            PlanMode::Account
        }
    }

    pub fn instance(&self) -> Option<&Arc<Verified>> {
        self.instance.as_ref()
    }

    pub fn free_items(&self) -> u32 {
        self.free_items
    }

    /// Verifies a key once per process. The signature check is the one cost on the coverage path
    /// that is CPU rather than an index lookup, and every write to an inventory with a plan asks.
    pub fn verify(&self, key: &str) -> Result<Arc<Verified>, KeyError> {
        if let Some(hit) = self.cache.lock().expect("the plan cache").get(key) {
            return Ok(Arc::clone(hit));
        }
        let verified = Arc::new(verify(key, &self.verifier)?);
        let mut cache = self.cache.lock().expect("the plan cache");
        if cache.len() >= CACHE_CAP {
            cache.clear();
        }
        cache.insert(key.to_owned(), Arc::clone(&verified));
        Ok(verified)
    }

    /// How many keys are remembered. For the test below and nothing else.
    pub fn cached(&self) -> usize {
        self.cache.lock().expect("the plan cache").len()
    }
}

/// What the hourly job says about an instance key that is not in force, or `None` when it is.
/// The operator who set the key is the only person who can fix it, and a line at boot scrolls away.
pub fn instance_warning(key: &Verified, now: OffsetDateTime) -> Option<String> {
    match key.status(now) {
        Status::Active | Status::Grace => None,
        Status::Lapsed => Some(format!(
            "TALDRO_PLAN_KEY lapsed on {}: this server runs as Free until the renewed key is set",
            key.claims.exp.date()
        )),
        Status::NotYetValid => Some(format!(
            "TALDRO_PLAN_KEY is not valid before {}: this server runs as Free until then",
            key.claims.nbf.date()
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;
    use crate::plan::key::{Plan, Verifier};
    use crate::plan::testing::TestSigner;
    use time::Duration;

    /// The hourly line speaks only when the instance key is not in force, and says since when.
    /// Mutation: warn only on `Status::Lapsed` -> the not-yet-valid assertion reads `None`.
    #[test]
    fn the_instance_warning_speaks_only_when_the_key_is_not_in_force() {
        let s = TestSigner::new();
        let verifier = Verifier::new(s.public_keys());
        let now = OffsetDateTime::now_utc();
        let active = verify(&s.sign(&s.claims(Plan::Teams)), &verifier).unwrap();
        assert_eq!(instance_warning(&active, now), None);
        let mut c = s.claims(Plan::Teams);
        c.nbf -= Duration::days(800);
        c.exp = c.nbf + Duration::days(365);
        let lapsed = verify(&s.sign(&c), &verifier).unwrap();
        assert!(instance_warning(&lapsed, now).is_some_and(|w| w.contains("lapsed")));
        let mut f = s.claims(Plan::Teams);
        f.nbf += Duration::days(30);
        let future = verify(&s.sign(&f), &verifier).unwrap();
        assert!(instance_warning(&future, now).is_some_and(|w| w.contains("not valid before")));
    }

    /// A key string is verified once per process; a key the process does not trust is refused
    /// and never cached.
    /// Mutation: never insert into the cache -> `cached()` reads 0.
    #[test]
    fn a_key_is_verified_once_and_an_untrusted_one_is_not_remembered() {
        let s = TestSigner::new();
        let mut config = Config::for_tests();
        config.plan_pubkeys = s.public_keys();
        let plans = Plans::new(&config);
        assert_eq!(plans.mode(), PlanMode::Account);
        let key = s.sign(&s.claims(Plan::Home));
        let first = plans.verify(&key).expect("trusted");
        let again = plans.verify(&key).expect("trusted");
        assert!(
            Arc::ptr_eq(&first, &again),
            "the second answer is the cached one"
        );
        assert_eq!(plans.cached(), 1);
        let stranger = TestSigner::new();
        assert!(
            plans
                .verify(&stranger.sign(&stranger.claims(Plan::Home)))
                .is_err()
        );
        assert_eq!(plans.cached(), 1);
    }
}
