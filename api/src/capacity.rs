//! The process-wide memory budget for blocking work.
//!
//! Every limit in spec section 10 is per request, and a pod has one memory limit for all of them
//! together: 256 MiB in production, with one replica. Two kinds of work allocate far more than a
//! request body ever does, and both run on `spawn_blocking`, where nothing else bounds how many
//! run at once:
//!
//! - An argon2id hash or verify allocates its whole `m_cost` up front. Login pays it for every
//!   attempt, known email or not, so this is reachable without credentials. Measured on a release
//!   build under a 256 MiB cgroup: 12 concurrent logins peaked at 234 MiB, 14 were OOM-killed.
//! - An image decode allocates the decoded pixels, and a few hundred kilobytes of PNG can decode
//!   into hundreds of megabytes. `images::decode` bounds a single decode; this bounds how many run
//!   together.
//!
//! So both acquire permits from one weighted semaphore, counted in MiB, before they allocate, and
//! hold them until the blocking task that allocated has finished. A request that cannot get its
//! permits within [`BLOCKING_WAIT`] answers 503 `unavailable` with `Retry-After`, rather than
//! queueing without bound: a legitimate burst of two or three is absorbed by the wait, a flood is
//! refused, and the process survives either way.

use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;
use tokio::sync::{OwnedSemaphorePermit, Semaphore};

use crate::error::{AppError, AppResult};

/// The total, in MiB, of memory that blocking work may hold at once. Half the pod's 256 MiB limit.
///
/// What the other half is for, measured on a release build (API spec, section 12): the idle
/// process holds 3-4 MiB; every in-flight request holds its body, which for an image upload is
/// up to `TALDRO_MAX_IMAGE_BYTES * 4 / 3` of JSON plus the decoded bytes and is *not* counted
/// here; glibc keeps freed small allocations in per-thread arenas; and sqlx holds a copy of every
/// bytea it binds or reads. The unbudgeted process was OOM-killed at 14 concurrent hashes, about
/// 250 MiB of blocking work; capping that at half the pod leaves the other half for all the rest.
///
/// At this total: six argon2 operations at once (6 x [`ARGON2_MIB`] = 120), two decodes of the
/// app's usual upload (45 MiB each), or the largest decode `images::decode` admits (126 MiB) on
/// its own -- which takes a tenth of a second, well inside what a waiter waits.
///
/// Not configurable: like the request timeout it is a property of the pod the binary is built
/// for, and a knob would let a deployment re-open the OOM this exists to close.
pub const BLOCKING_BUDGET_MIB: u32 = 128;

/// What one argon2id hash or verify holds, in MiB: the crate default `m_cost` of 19 456 KiB is
/// 19 MiB of blocks, allocated in one piece, plus one MiB for everything else the call allocates.
/// Measured as the marginal cost of one more concurrent login: 19.2 MiB (known email) and
/// 19.0 MiB (unknown email, which verifies against the dummy hash), so 20 never under-counts.
pub const ARGON2_MIB: u32 = argon2::Params::DEFAULT_M_COST / 1024 + 1;

/// How long a request waits for its permits before answering 503. Long enough that a burst
/// clears -- one argon2id hash takes tens of milliseconds on a release build, so six at a time
/// drain a queue of dozens well inside it -- and short against the 30 s request timeout, so a
/// flood is refused while its requests still hold little.
pub const BLOCKING_WAIT: Duration = Duration::from_secs(2);

/// The `Retry-After` every 503 carries, in seconds. The budget frees within milliseconds of a
/// burst ending; a second is the smallest value the header can express.
pub const RETRY_AFTER_SECS: u32 = 1;

/// Allocations from this size up are mapped and unmapped on their own, never kept in an arena.
pub const MMAP_THRESHOLD_BYTES: usize = 1024 * 1024;

/// Makes the memory the budget gives back leave the process. Call once, first thing in `main`.
///
/// Without it the budget bounds what blocking work *uses* but not what the process *holds*.
/// glibc serves an allocation this large with `mmap` only until the first such block is freed;
/// then it raises its threshold to that block's size, so every later argon2 array of 19 MiB comes
/// from the arena of whichever thread runs it -- and an arena keeps what is freed into it until
/// it has twice the threshold spare. Tokio starts a fresh blocking thread whenever none is idle,
/// each thread gets its own arena, and each arena that ever ran a hash keeps its 19 MiB. Measured
/// on a release build under a 256 MiB cgroup, with the budget in place: ten bursts of 50 logins
/// held 236-242 MiB *between* bursts, a dozen arenas of retained hashes. With the threshold fixed
/// at 1 MiB, the same load peaked at 122-128 MiB and fell back to 7-12 MiB after every burst.
///
/// Setting the threshold explicitly also turns glibc's adjustment of it off, which is the point.
/// Everything smaller than a MiB -- nearly every allocation a request makes -- is unaffected. On
/// other allocators this is a no-op; they would need their own measurement.
pub fn return_large_frees_to_the_os() {
    #[cfg(all(target_os = "linux", target_env = "gnu"))]
    {
        // SAFETY: `mallopt` only sets a global allocator parameter; it is documented as safe to
        // call at any time and has no memory-safety preconditions.
        let ok = unsafe { libc::mallopt(libc::M_MMAP_THRESHOLD, MMAP_THRESHOLD_BYTES as i32) };
        if ok != 1 {
            tracing::warn!("mallopt(M_MMAP_THRESHOLD) failed; freed hashes may stay resident");
        }
    }
}

// An argon2 operation's weight covers its whole memory cost, and the budget takes a burst of
// three logins without making any of them wait.
const _: () = assert!(ARGON2_MIB as u64 * 1024 > argon2::Params::DEFAULT_M_COST as u64);
const _: () = assert!(BLOCKING_BUDGET_MIB / ARGON2_MIB >= 3);

/// A handle on the budget. Cheap to clone: every clone shares one semaphore.
#[derive(Clone, Debug)]
pub struct Budget {
    permits: Arc<Semaphore>,
    total_mib: u32,
    wait: Duration,
    /// See [`Budget::waiting`].
    waiting: Arc<AtomicUsize>,
}

/// Counts one acquisition in [`Budget::waiting`] for as long as it lives, and stops counting it on
/// every way out: granted, timed out, or dropped with the request that was waiting.
struct Waiting(Arc<AtomicUsize>);

impl Waiting {
    fn start(count: &Arc<AtomicUsize>) -> Waiting {
        count.fetch_add(1, Ordering::SeqCst);
        Waiting(Arc::clone(count))
    }
}

impl Drop for Waiting {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}

/// The permits one piece of blocking work holds. Move it into the `spawn_blocking` closure that
/// allocates, so it is released when that thread is done with the memory -- not when the request
/// future is dropped, which happens earlier on a timeout or a client disconnect while the thread
/// keeps running.
#[derive(Debug)]
pub struct Permit {
    _held: OwnedSemaphorePermit,
}

impl Budget {
    pub fn new(total_mib: u32, wait: Duration) -> Budget {
        Budget {
            permits: Arc::new(Semaphore::new(total_mib as usize)),
            total_mib,
            wait,
            waiting: Arc::new(AtomicUsize::new(0)),
        }
    }

    pub fn total_mib(&self) -> u32 {
        self.total_mib
    }

    /// MiB not held by anything right now; exported as a gauge by `/metrics`.
    pub fn available_mib(&self) -> usize {
        self.permits.available_permits()
    }

    /// How many acquisitions -- [`Budget::acquire`] and [`Budget::hold`] alike -- are in progress
    /// right now: queued for their permits, or being handed them.
    ///
    /// For the tests that hold the budget and park a request on it. A request queued here has
    /// already done everything its handler does before it hashes -- `login` and `POST
    /// /me/password` have read the account's password hash -- so a test that waits for this count
    /// knows the request is in flight with what it read, instead of sleeping a guessed number of
    /// milliseconds and hoping the request got that far on a loaded machine.
    pub fn waiting(&self) -> usize {
        self.waiting.load(Ordering::SeqCst)
    }

    /// Waits up to the configured time for `mib` MiB of the budget.
    ///
    /// The semaphore is fair: a large request at the head of the queue is not starved by small
    /// ones behind it. A request larger than the whole budget could never be served, so it is a
    /// bug in the caller's weight rather than a busy server, and answers 500 immediately; the
    /// weights are checked against the total when the configuration is loaded.
    pub async fn acquire(&self, mib: u32, what: &'static str) -> AppResult<Permit> {
        if mib > self.total_mib {
            return Err(AppError::Internal(anyhow::anyhow!(
                "{what} asked for {mib} MiB of a {} MiB budget",
                self.total_mib
            )));
        }
        let _waiting = Waiting::start(&self.waiting);
        let acquire = Arc::clone(&self.permits).acquire_many_owned(mib);
        match tokio::time::timeout(self.wait, acquire).await {
            Ok(Ok(permit)) => Ok(Permit { _held: permit }),
            // The semaphore is never closed; answer as if it were busy rather than panic.
            Ok(Err(_)) | Err(_) => {
                tracing::warn!(
                    what,
                    mib,
                    available_mib = self.available_mib(),
                    wait_ms = self.wait.as_millis(),
                    "memory budget exhausted; answering 503"
                );
                Err(AppError::Unavailable)
            }
        }
    }

    /// Takes `mib` MiB of the budget and holds it until the returned permit is dropped.
    ///
    /// For tests, which exhaust the budget deterministically by holding it, instead of racing real
    /// hashes. Waits as long as it takes.
    pub async fn hold(&self, mib: u32) -> Permit {
        let _waiting = Waiting::start(&self.waiting);
        Permit {
            _held: Arc::clone(&self.permits)
                .acquire_many_owned(mib)
                .await
                .expect("the semaphore is never closed"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn argon2_weight_covers_its_memory_cost() {
        // 19 456 KiB of blocks, rounded up to whole MiB, plus slack. The relations that must hold
        // whatever the numbers are checked at compile time, beside the constants.
        assert_eq!(ARGON2_MIB, 20);
        assert_eq!(BLOCKING_BUDGET_MIB / ARGON2_MIB, 6);
    }

    /// What `return_large_frees_to_the_os` is for, on the allocator it is for: an argon2-sized
    /// block allocated and freed on one thread and then on another -- the second is where glibc's
    /// own threshold would have kept it -- is handed back rather than retained.
    ///
    /// Measured through glibc's own books, not through `/proc/self/statm`. Resident size is the
    /// consequence this cares about, but it is also every other page the process happens to hold
    /// at that instant: under memory pressure the kernel reclaims file pages of a test binary
    /// between two reads of it and faults them straight back in, and that arrives as megabytes
    /// "retained" that no allocator ever held -- a red test on a busy machine and a green one on
    /// an idle machine, for code that did not change. `mallinfo2` answers the question directly:
    /// after the frees, how much is glibc still sitting on, as free space in its arenas
    /// (`fordblks`) or as mappings it has not given back (`hblkhd`)? Measured on w0 at 24-way CPU
    /// load, 26 runs, plain and under `cargo llvm-cov`: 129.3 KiB on every single one of them,
    /// against 19.0 MiB on every run with the `mallopt` call removed. Resident size is still
    /// reported in the failure message, where a number that moves is worth having and cannot fail
    /// the test.
    #[test]
    #[cfg(all(target_os = "linux", target_env = "gnu"))]
    fn a_freed_hash_array_does_not_stay_resident() {
        /// What glibc holds that no live allocation is using: free arena space plus anything it
        /// has mapped and not unmapped.
        fn held_by_the_allocator() -> usize {
            // SAFETY: `mallinfo2` reads the allocator's own counters and has no preconditions.
            let info = unsafe { libc::mallinfo2() };
            info.fordblks as usize + info.hblkhd as usize
        }
        fn resident_bytes() -> usize {
            let statm = std::fs::read_to_string("/proc/self/statm").unwrap();
            let pages: usize = statm.split_whitespace().nth(1).unwrap().parse().unwrap();
            pages * 4096
        }
        let mib = |bytes: usize| bytes as f64 / (1024.0 * 1024.0);

        return_large_frees_to_the_os();
        let before = held_by_the_allocator();
        let resident_before = resident_bytes();
        for _ in 0..2 {
            std::thread::spawn(|| {
                let block = vec![1u8; 19 * 1024 * 1024];
                std::hint::black_box(&block);
            })
            .join()
            .unwrap();
        }
        let retained = held_by_the_allocator().saturating_sub(before);
        assert!(
            retained < 8 * 1024 * 1024,
            "{:.1} MiB of two freed 19 MiB blocks is still held by the allocator \
             (resident {:.1} MiB before, {:.1} MiB after)",
            mib(retained),
            mib(resident_before),
            mib(resident_bytes()),
        );
    }

    #[tokio::test]
    async fn a_request_waits_for_permits_then_answers_unavailable() {
        let budget = Budget::new(40, Duration::from_millis(50));
        let held = budget.hold(30).await;
        assert_eq!(budget.available_mib(), 10);
        // Fits: granted at once.
        let small = budget.acquire(10, "test").await.unwrap();
        // Does not fit: waits the configured time, then 503.
        let started = std::time::Instant::now();
        let err = budget.acquire(1, "test").await.unwrap_err();
        assert!(matches!(err, AppError::Unavailable), "{err:?}");
        assert!(started.elapsed() >= Duration::from_millis(50));
        // Releasing makes room again.
        drop(small);
        drop(held);
        assert_eq!(budget.available_mib(), 40);
        budget.acquire(40, "test").await.unwrap();
    }

    #[tokio::test]
    async fn a_waiter_is_served_when_permits_free_up_inside_the_wait() {
        let budget = Budget::new(20, Duration::from_secs(5));
        let held = budget.hold(20).await;
        let waiter = {
            let budget = budget.clone();
            tokio::spawn(async move { budget.acquire(20, "test").await.map(drop) })
        };
        tokio::time::sleep(Duration::from_millis(20)).await;
        drop(held);
        waiter.await.unwrap().unwrap();
    }

    /// Mutation: drop the `Waiting` guard from `acquire` -> the first assertion reads 0 forever and
    /// the loop never ends; take the `fetch_sub` out of its `Drop` -> the counts after the grant and
    /// after the timeout read 1.
    #[tokio::test]
    async fn waiting_counts_a_queued_acquisition_until_it_is_granted_or_gives_up() {
        let budget = Budget::new(20, Duration::from_secs(60));
        let held = budget.hold(20).await;
        assert_eq!(
            budget.waiting(),
            0,
            "a hold that was granted is not waiting"
        );
        let waiter = {
            let budget = budget.clone();
            tokio::spawn(async move { budget.acquire(20, "test").await.map(drop) })
        };
        while budget.waiting() == 0 {
            tokio::task::yield_now().await;
        }
        assert_eq!(budget.waiting(), 1);
        drop(held);
        waiter.await.unwrap().unwrap();
        assert_eq!(budget.waiting(), 0, "granted");

        let short = Budget::new(20, Duration::from_millis(10));
        let _held = short.hold(20).await;
        short.acquire(20, "test").await.unwrap_err();
        assert_eq!(short.waiting(), 0, "gave up");
    }

    #[tokio::test]
    async fn a_weight_over_the_whole_budget_is_a_bug_not_a_busy_server() {
        let budget = Budget::new(20, Duration::from_secs(5));
        let started = std::time::Instant::now();
        let err = budget.acquire(21, "test").await.unwrap_err();
        assert!(matches!(err, AppError::Internal(_)), "{err:?}");
        assert!(started.elapsed() < Duration::from_secs(1), "and fails fast");
    }
}
