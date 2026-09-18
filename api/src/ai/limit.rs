//! The per-user rate limit on AI actions: `TALDRO_AI_DRAFTS_PER_MIN` requests a minute, in memory.
//!
//! In memory and therefore per replica, which the design accepts for the mail limiter too: the
//! rule is a brake on one person's phone taking forty photographs a minute, not a budget -- the
//! budget is the ledger, and that is in Postgres where every replica sees it.
//!
//! One `Mutex<HashMap<..>>` rather than a lock-free structure: it is taken once per AI request,
//! for the length of a deque push, against a handler that is about to spend a second on a network
//! round trip.

use std::collections::{HashMap, VecDeque};
use std::sync::Mutex;
use std::time::{Duration, Instant};
use uuid::Uuid;

/// The window the configuration is expressed in.
pub const WINDOW: Duration = Duration::from_secs(60);

/// Entries above which a `take` also sweeps every user whose window has passed. High enough that
/// no ordinary instance ever reaches it, low enough that a flood of accounts cannot grow this map
/// without bound.
const SWEEP_AT: usize = 10_000;

pub struct UserLimiter {
    per_window: u32,
    window: Duration,
    seen: Mutex<HashMap<Uuid, VecDeque<Instant>>>,
}

impl UserLimiter {
    pub fn new(per_window: u32) -> UserLimiter {
        UserLimiter::with_window(per_window, WINDOW)
    }

    /// The window as a parameter only so a test need not wait a minute to see the window pass.
    pub fn with_window(per_window: u32, window: Duration) -> UserLimiter {
        UserLimiter {
            per_window: per_window.max(1),
            window,
            seen: Mutex::new(HashMap::new()),
        }
    }

    /// Takes one slot for `user`, or says how many whole seconds are left until the oldest
    /// attempt in the window falls out of it. Never zero: a `Retry-After: 0` reads as "now".
    pub fn take(&self, user: Uuid) -> Result<(), u64> {
        let now = Instant::now();
        let mut seen = self.seen.lock().expect("the AI limiter");
        if seen.len() > SWEEP_AT {
            seen.retain(|_, attempts| {
                attempts
                    .iter()
                    .any(|at| now.duration_since(*at) < self.window)
            });
        }
        let attempts = seen.entry(user).or_default();
        while attempts
            .front()
            .is_some_and(|at| now.duration_since(*at) >= self.window)
        {
            attempts.pop_front();
        }
        if attempts.len() < self.per_window as usize {
            attempts.push_back(now);
            return Ok(());
        }
        let oldest = *attempts.front().expect("full, so not empty");
        let left = self.window.saturating_sub(now.duration_since(oldest));
        // An empty deque would be a user this map need not remember; a full one is not, so the
        // entry stays and the sweep above is what eventually drops it.
        Err(left.as_secs().max(1))
    }

    /// Drops every user whose window has passed. Called by the sweep above; public for the test
    /// that proves the map does not grow for ever.
    pub fn forget_stale(&self) {
        let now = Instant::now();
        let mut seen = self.seen.lock().expect("the AI limiter");
        seen.retain(|_, attempts| {
            attempts
                .iter()
                .any(|at| now.duration_since(*at) < self.window)
        });
    }

    /// How many users this limiter is holding. For the test above and nothing else.
    pub fn tracked(&self) -> usize {
        self.seen.lock().expect("the AI limiter").len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// n per window, then a refusal that names whole seconds -- never zero, which reads as "now"
    /// and is what turns a limit into a hot loop.
    /// Mutation: return `Ok(())` unconditionally -> the third `take` succeeds and `is_err` fails.
    #[test]
    fn a_user_gets_n_slots_a_window_and_then_a_wait() {
        let limiter = UserLimiter::new(2);
        let user = Uuid::now_v7();
        assert!(limiter.take(user).is_ok());
        assert!(limiter.take(user).is_ok());
        let wait = limiter.take(user).expect_err("the third is refused");
        assert!((1..=60).contains(&wait), "{wait}");
        assert!(
            limiter.take(Uuid::now_v7()).is_ok(),
            "another user has their own slots"
        );
    }

    /// The map cannot grow for ever: an account that took a slot and left is forgotten once its
    /// window has passed, or a server open to registration would leak one entry per account.
    /// Mutation: never remove an empty deque -> `assert_eq!(limiter.tracked(), 0)` fails.
    #[test]
    fn a_user_whose_window_has_passed_is_forgotten() {
        let limiter = UserLimiter::with_window(2, Duration::from_millis(1));
        let user = Uuid::now_v7();
        assert!(limiter.take(user).is_ok());
        assert_eq!(limiter.tracked(), 1);
        std::thread::sleep(Duration::from_millis(5));
        assert!(limiter.take(user).is_ok(), "the window has passed");
        limiter.forget_stale();
        std::thread::sleep(Duration::from_millis(5));
        limiter.forget_stale();
        assert_eq!(limiter.tracked(), 0);
    }
}
