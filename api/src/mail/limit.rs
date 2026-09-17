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

/// Above this many keys the whole map is swept on the next hit, so a flood of made-up addresses
/// cannot grow it without bound. Every key that still has a hit inside the window survives.
const SWEEP_AT: usize = 10_000;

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
        if map.len() > SWEEP_AT {
            map.retain(|_, hits| {
                prune(hits, now, window);
                !hits.is_empty()
            });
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

    #[test]
    fn keys_are_independent() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        l.hit_at("a", t0).unwrap();
        l.hit_at("b", t0).unwrap();
        assert!(l.hit_at("a", t0).is_err());
    }

    /// Mutation: drop the `map.retain` sweep -> the map keeps every key forever.
    #[test]
    fn a_full_map_is_swept_of_keys_outside_the_window() {
        let l = limiter(1, 60);
        let t0 = Instant::now();
        for i in 0..=SWEEP_AT {
            l.hit_at(&i.to_string(), t0).unwrap();
        }
        assert_eq!(l.hits.lock().unwrap().len(), SWEEP_AT + 1);
        l.hit_at("late", t0 + Duration::from_secs(61)).unwrap();
        assert_eq!(
            l.hits.lock().unwrap().len(),
            1,
            "only the fresh key survives the sweep"
        );
    }
}
