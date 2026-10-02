//! The per-IP limit on the routes that send mail, and where a request's IP comes from.

use std::collections::{HashMap, VecDeque};
use std::convert::Infallible;
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use axum::extract::{ConnectInfo, FromRequestParts};
use axum::http::request::Parts;

use crate::config::IpLimit;
use crate::error::AppError;

/// The most keys this map ever holds. A hard ceiling, not a sweep threshold: a sweep alone only
/// bounds a map whose keys go quiet, and the keys of a flood do not -- an attacker who keeps
/// arriving from ten thousand addresses inside the window has every one of them survive a
/// `retain`, so the map grew without bound exactly in the case it was meant to bound.
const CAP: usize = 10_000;

/// What a full map is cut back to. The gap is what makes the cost amortized: one O(n) pass buys
/// `CAP - TARGET` insertions before the next one, so a hit costs about ten comparisons on average
/// rather than a full scan under a std `Mutex` on a tokio worker.
const TARGET: usize = CAP * 9 / 10;

/// A sliding-window counter per client address, in memory. One API replica today; if that
/// changes the limit becomes per replica, which the design accepts for a nuisance limiter.
#[derive(Clone, Debug)]
pub struct IpLimiter {
    hits: Arc<Mutex<HashMap<String, VecDeque<Instant>>>>,
    limit: IpLimit,
}

impl IpLimiter {
    pub fn new(limit: IpLimit) -> IpLimiter {
        IpLimiter {
            hits: Arc::new(Mutex::new(HashMap::new())),
            limit,
        }
    }

    /// Counts one attempt from `key`, or refuses it with the seconds until the window has room.
    ///
    /// Attempts, not deliveries: a limiter that only counted the mails that went out would tell
    /// an anonymous caller, ten requests in, which addresses have an account.
    pub fn hit(&self, key: &str) -> Result<(), AppError> {
        self.hit_at(key, Instant::now())
    }

    pub fn hit_at(&self, key: &str, now: Instant) -> Result<(), AppError> {
        let window = self.limit.window;
        let mut map = self.hits.lock().expect("the limiter map");
        // Only when a key that is not there yet would push the map past the ceiling: a hot key
        // arriving again costs one extra hash lookup, never a scan.
        if map.len() >= CAP && !map.contains_key(key) {
            // The cheap half first -- every key whose hits have all aged out goes for nothing.
            map.retain(|_, hits| {
                prune(hits, now, window);
                !hits.is_empty()
            });
            // Then, if a flood is still holding the map at the ceiling, the ceiling wins: the
            // least recently active keys are dropped until there is room. Dropping a key only
            // forgets hits, so the worst it can do is give one address its allowance back -- and
            // the address that loses its entry is by construction the one that has been quiet
            // longest.
            evict_oldest(&mut map, TARGET);
        }
        let hits = map.entry(key.to_owned()).or_default();
        prune(hits, now, window);
        if hits.len() >= self.limit.count as usize {
            let oldest = *hits.front().expect("count is at least 1");
            let wait = (oldest + window).saturating_duration_since(now);
            let secs = wait.as_secs() + u64::from(wait.subsec_nanos() > 0);
            return Err(AppError::RateLimited {
                retry_after_seconds: secs.max(1),
            });
        }
        hits.push_back(now);
        Ok(())
    }

    /// Gives back `key`'s most recent hit. For a limit on WRONG attempts that must still count
    /// every attempt atomically: count first with [`IpLimiter::hit`], refund when it was right.
    pub fn refund(&self, key: &str) {
        let mut map = self.hits.lock().expect("the limiter map");
        if let Some(hits) = map.get_mut(key) {
            hits.pop_back();
        }
    }
}

/// Drops keys until at most `target` are left, oldest last hit first.
///
/// One pass and one `select_nth_unstable`, not a sort: the order of the keys that stay does not
/// matter, only which ones they are. A key with no hits at all sorts first (`None < Some`), so it
/// goes before any key that still has one.
fn evict_oldest(map: &mut HashMap<String, VecDeque<Instant>>, target: usize) {
    if map.len() <= target {
        return;
    }
    let excess = map.len() - target;
    let mut newest: Vec<(Option<Instant>, String)> = map
        .iter()
        .map(|(key, hits)| (hits.back().copied(), key.clone()))
        .collect();
    newest.select_nth_unstable(excess - 1);
    for (_, key) in &newest[..excess] {
        map.remove(key);
    }
}

fn prune(hits: &mut VecDeque<Instant>, now: Instant, window: Duration) {
    while hits
        .front()
        .is_some_and(|t| now.duration_since(*t) >= window)
    {
        hits.pop_front();
    }
}

/// The address the limiter keys on.
///
/// The last entry of `x-forwarded-for`: the one the nearest trusted proxy appended, which is
/// Traefik at the edge -- the UI container forwards the header as it received it
/// (`ui/server/src/proxy.rs`), so the entry is the same on both paths. The first entry would be
/// whatever the client chose to send. Without the header, the peer address when the listener
/// was started with connect info (`main.rs`); without that, one shared bucket. The API is only
/// reachable through the ingress in a deployment (NetworkPolicy), so the header is always there;
/// the fallbacks are for a bare `cargo run` and for tests.
pub struct ClientIp(pub String);

impl ClientIp {
    /// The key every per-address limit uses (mail, login, a pairing code, a plan code): an IPv6
    /// address by its /64, the block one subscriber is handed and can walk through at will;
    /// anything else as it is. Keyed on the full IPv6 address, a limit is 2^64 limits.
    pub fn network_key(&self) -> String {
        match self.0.parse::<std::net::IpAddr>() {
            Ok(std::net::IpAddr::V6(v6)) if v6.to_ipv4_mapped().is_none() => {
                let net = u128::from(v6) & !((1u128 << 64) - 1);
                format!("{}/64", std::net::Ipv6Addr::from(net))
            }
            Ok(std::net::IpAddr::V6(v6)) => v6.to_ipv4_mapped().expect("mapped").to_string(),
            _ => self.0.clone(),
        }
    }
}

impl<S: Send + Sync> FromRequestParts<S> for ClientIp {
    type Rejection = Infallible;

    async fn from_request_parts(parts: &mut Parts, _state: &S) -> Result<Self, Infallible> {
        let forwarded = parts
            .headers
            .get("x-forwarded-for")
            .and_then(|v| v.to_str().ok())
            .and_then(|v| v.rsplit(',').map(str::trim).find(|s| !s.is_empty()))
            .map(str::to_owned);
        let peer = parts
            .extensions
            .get::<ConnectInfo<SocketAddr>>()
            .map(|c| c.0.ip().to_string());
        Ok(ClientIp(
            forwarded.or(peer).unwrap_or_else(|| "unknown".to_owned()),
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn limiter(count: u32, window_secs: u64) -> IpLimiter {
        IpLimiter::new(IpLimit {
            count,
            window: Duration::from_secs(window_secs),
        })
    }

    fn retry(err: AppError) -> u64 {
        match err {
            AppError::RateLimited {
                retry_after_seconds,
            } => retry_after_seconds,
            other => panic!("{other:?}"),
        }
    }

    /// Mutation: round the wait down instead of up -> the 59.5 s row reads 0, and a client told
    /// "0" retries at once into the same answer.
    #[test]
    fn the_limit_admits_count_hits_then_refuses_until_the_window_slides() {
        let l = limiter(2, 60);
        let t0 = Instant::now();
        l.hit_at("a", t0).unwrap();
        l.hit_at("a", t0 + Duration::from_secs(10)).unwrap();
        assert_eq!(
            retry(l.hit_at("a", t0 + Duration::from_secs(20)).unwrap_err()),
            40
        );
        // Rounded up, so the wait a client is told is never shorter than the wait it faces: at
        // 58.5 s in, 1.5 s are left and "1" would send it back into the same refusal.
        assert_eq!(
            retry(
                l.hit_at("a", t0 + Duration::from_millis(58_500))
                    .unwrap_err()
            ),
            2
        );
        // And never zero, which `max(1)` covers on its own: a client told "0" retries at once.
        assert_eq!(
            retry(
                l.hit_at("a", t0 + Duration::from_millis(59_500))
                    .unwrap_err()
            ),
            1
        );
        l.hit_at("a", t0 + Duration::from_secs(60)).unwrap();
        assert_eq!(
            retry(l.hit_at("a", t0 + Duration::from_secs(61)).unwrap_err()),
            9
        );
    }

    /// Mutation (L5): `network_key` returning `self.0.clone()` -> two addresses of one /64 get
    /// two keys and the first assertion fails.
    #[test]
    fn ipv6_is_keyed_by_its_64_and_ipv4_by_its_address() {
        let key = |s: &str| ClientIp(s.to_owned()).network_key();
        assert_eq!(
            key("2001:db8:1:2::1"),
            key("2001:db8:1:2:ffff:ffff:ffff:ffff")
        );
        assert_eq!(key("2001:db8:1:2::1"), "2001:db8:1:2::/64");
        assert_ne!(key("2001:db8:1:2::1"), key("2001:db8:1:3::1"));
        assert_eq!(key("203.0.113.7"), "203.0.113.7");
        assert_eq!(key("::ffff:203.0.113.7"), "203.0.113.7");
        assert_eq!(key("unknown"), "unknown");
    }

    #[test]
    fn keys_are_independent() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        l.hit_at("a", t0).unwrap();
        l.hit_at("b", t0).unwrap();
        assert!(l.hit_at("a", t0).is_err());
    }

    /// Label printers, decided question 14: a right pairing code gives its hit back.
    /// Mutation: `refund` does nothing -> the third `hit_at(..).unwrap()` panics.
    #[test]
    fn a_refund_gives_back_the_last_hit() {
        let l = limiter(2, 600);
        let now = Instant::now();
        l.hit_at("a", now).unwrap();
        l.refund("a");
        l.hit_at("a", now).unwrap();
        l.hit_at("a", now).unwrap();
        assert!(
            l.hit_at("a", now).is_err(),
            "two hits stand after the refund"
        );
        l.refund("nobody");
    }

    /// Mutation: drop the `map.retain` sweep -> the map keeps every key forever.
    #[test]
    fn a_full_map_is_swept_of_keys_outside_the_window() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        for i in 0..CAP {
            l.hit_at(&i.to_string(), t0).unwrap();
        }
        assert_eq!(l.hits.lock().unwrap().len(), CAP);
        l.hit_at("late", t0 + Duration::from_secs(61)).unwrap();
        assert_eq!(
            l.hits.lock().unwrap().len(),
            1,
            "only the fresh key survives the sweep"
        );
    }

    /// The probe the review used, and the case a sweep alone does not cover: every key keeps
    /// arriving inside the window, so nothing ages out and `retain` frees nothing.
    /// Mutation: drop the `evict_oldest` call -> the map ends at 15 001 keys, not at the cap.
    #[test]
    fn a_map_of_keys_that_never_go_quiet_is_still_bounded() {
        let l = limiter(5, 3_600);
        let t0 = Instant::now();
        for i in 0..=CAP {
            l.hit_at(&format!("a{i}"), t0).unwrap();
        }
        for i in 0..5_000 {
            l.hit_at(&format!("b{i}"), t0 + Duration::from_secs(1))
                .unwrap();
        }
        let len = l.hits.lock().unwrap().len();
        assert!(len <= CAP, "the map holds {len} keys, above the cap {CAP}");
    }

    /// What eviction costs a legitimate caller: the key it drops is the one that has been quiet
    /// longest, never the one that just arrived.
    /// Mutation: evict the *newest* keys instead -> the fresh key is gone and this reads `false`.
    #[test]
    fn eviction_drops_the_least_recently_active_key() {
        let l = limiter(5, 3_600);
        let t0 = Instant::now();
        l.hit_at("quiet", t0).unwrap();
        for i in 0..CAP - 1 {
            l.hit_at(&format!("k{i}"), t0 + Duration::from_secs(1))
                .unwrap();
        }
        l.hit_at("fresh", t0 + Duration::from_secs(2)).unwrap();
        let map = l.hits.lock().unwrap();
        assert!(!map.contains_key("quiet"), "the quiet key was evicted");
        assert!(map.contains_key("fresh"), "the arriving key is kept");
    }
}
