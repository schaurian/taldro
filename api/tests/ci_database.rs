//! The two files that have to agree about the CI database, checked against each other.
//!
//! `api/.config/nextest.toml` picks a thread count by an arithmetic over Postgres's connection
//! limit, and `.github/workflows/ci.yml` is where that limit is set. Until 2026-09-15 the
//! arithmetic lived only in a comment, and it was wrong in both directions: it was read as the
//! reason `test-threads` had to come down to 6 -- a 25% cut to the wall clock of every `api` job --
//! while the run that prompted it had failed for a different reason entirely, and nothing would
//! have caught the next person raising `test-threads` past what the service could serve.
//!
//! These tests are the comment made executable. They do not need a database; they read the two
//! files and the one value that comes from the code (`Config::for_tests().db_max_connections`).

use std::path::PathBuf;

/// sqlx's master pool, for `create database` and `drop database`: `max_connections(20)`
/// (sqlx-postgres 0.8.6, `src/testing/mod.rs:104`).
///
/// This is the ceiling for a whole test *process*, not for a whole run, and it already contains
/// `#[sqlx::test]`'s own pool. That pool is `max_connections(5)` (`src/testing/mod.rs:179`) but it
/// is built `.parent(master_pool)` (`:182`), and a parented pool is created with a semaphore
/// capacity of zero -- "the child pool must steal permits from the parent", sqlx-core 0.8.6
/// `src/pool/inner.rs:46-52`. So the five are five of the twenty, not five on top of them.
///
/// The master pool is a `static OnceCell` (`src/testing/mod.rs:21`), and nextest runs every test
/// in its own process, so there is one of these per concurrent test rather than one per run.
/// Bumping sqlx means checking all of that again.
const SQLX_MASTER_POOL_MAX: u32 = 20;

/// `superuser_reserved_connections`, Postgres's default: slots the test user cannot have.
const SUPERUSER_RESERVED: u32 = 3;

fn repo_file(relative: &str) -> String {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), relative].iter().collect();
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("reading {}: {e}", path.display()))
}

fn ci_yml() -> String {
    repo_file("../.github/workflows/ci.yml")
}

fn nextest_toml() -> String {
    repo_file(".config/nextest.toml")
}

/// The value after `needle` in `haystack`, as a number: `needle` up to the next non-digit.
fn number_after(haystack: &str, needle: &str, what: &str) -> u32 {
    let rest = haystack
        .split_once(needle)
        .unwrap_or_else(|| panic!("{what}: no `{needle}` in the file"))
        .1;
    let digits: String = rest
        .trim_start()
        .chars()
        .take_while(char::is_ascii_digit)
        .collect();
    digits
        .parse()
        .unwrap_or_else(|e| panic!("{what}: `{needle}` is not followed by a number ({e})"))
}

fn test_threads() -> u32 {
    number_after(&nextest_toml(), "test-threads =", "nextest.toml")
}

fn ci_max_connections() -> u32 {
    number_after(
        &ci_yml(),
        "alter system set max_connections =",
        "ci.yml postgres service",
    )
}

/// Every connection `test-threads` concurrent tests can hold has to fit in what the CI service
/// will serve.
///
/// The worst case for one test: sqlx's master pool for that test's process, which already contains
/// `#[sqlx::test]`'s own pool, plus the app's pool, which `App::with_config` builds separately at
/// `Config::for_tests().db_max_connections`. Times the number of tests running at once, because
/// nextest gives each one its own process and so its own master pool.
///
/// The point of asserting it here is that raising `test-threads` now fails a test rather than the
/// 54th test of a CI run, with a message that says which of the two files to change.
#[test]
fn the_ci_connection_limit_covers_every_connection_the_thread_count_can_ask_for() {
    let threads = test_threads();
    let app_pool_max = taldro::config::Config::for_tests().db_max_connections;
    let per_test = SQLX_MASTER_POOL_MAX + app_pool_max;
    let needed = threads * per_test;
    let configured = ci_max_connections();
    let available = configured - SUPERUSER_RESERVED;

    assert!(
        needed <= available,
        "nextest runs {threads} tests at a time, each in its own process, and each process can \
         hold {per_test} connections ({SQLX_MASTER_POOL_MAX} for sqlx's master pool, which \
         `#[sqlx::test]`'s own five are stolen from, + {app_pool_max} for the app's own pool): \
         {needed} connections against the {available} a non-superuser can have of ci.yml's \
         max_connections = {configured}. Raise `max_connections` in .github/workflows/ci.yml, \
         lower `db_max_connections` in Config::for_tests, or lower `test-threads` in \
         api/.config/nextest.toml."
    );
}

/// The CI database must not pay for durability, because nothing in it survives the test that wrote
/// it.
///
/// This is the fix for what actually made the `api` job slow, and it is a one-line thing to delete
/// by accident. Measured in the service container's own log: `sync=168.020 s` in a single
/// checkpoint on main's run for e1852c0, 398.9 s in fsync across that job, and `drop database`
/// queueing behind the checkpointer 33 times. With those settings off, a `create database` and two
/// migrations -- which is what all 168 integration tests pay before their first line runs -- stop
/// touching the disk at all.
#[test]
fn the_ci_database_runs_without_durability() {
    let ci = ci_yml();
    for setting in ["fsync", "full_page_writes", "synchronous_commit"] {
        assert!(
            ci.contains(&format!("alter system set {setting} = off")),
            "ci.yml must set `{setting} = off` on the throwaway CI postgres service. A test \
             database lives and dies inside one test, so an fsync for it buys nothing and costs \
             the whole job: this is what took the `api` job from ~10 to ~23 minutes."
        );
    }
}

/// Production must keep every one of those settings.
///
/// The guard on the test above: it asserts a string appears in a file, so on its own it would pass
/// just as happily if someone moved `fsync = off` into the chart or the compose file that runs a
/// real database. This is the rule `compose.test.yml` already states in prose next to the same
/// three flags -- "SAFE HERE, AND NOWHERE THAT KEEPS DATA [...] nothing under deploy/ sets any of
/// them, and nothing there should" -- with a test under it.
#[test]
fn nothing_that_keeps_data_turns_durability_off() {
    // The surfaces that describe a database somebody keeps. `compose.test.yml` is deliberately
    // absent: it is the throwaway stack `scripts/fuzz.sh` creates and destroys in the same script,
    // and it has carried these flags, with that reasoning, since before this test existed.
    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("..");
    let mut files: Vec<PathBuf> = vec![root.join("compose.yml")];
    files.retain(|p| p.is_file());
    let mut stack = vec![root.join("deploy")];
    while let Some(dir) = stack.pop() {
        let Ok(entries) = std::fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_dir() {
                stack.push(path);
            } else {
                files.push(path);
            }
        }
    }
    assert!(
        files.len() > 1,
        "this test found almost nothing to check ({files:?}); if the deployment surfaces moved, \
         point it at the new ones rather than leaving it passing vacuously"
    );

    let offenders: Vec<String> = files
        .iter()
        .filter(|p| {
            std::fs::read_to_string(p).is_ok_and(|t| {
                let t = t.to_lowercase().replace(' ', "");
                t.contains("fsync=off") || t.contains("fsync:off")
            })
        })
        .map(|p| p.display().to_string())
        .collect();
    assert!(
        offenders.is_empty(),
        "`fsync = off` trades crash durability for speed: with it the cluster can come back \
         corrupt rather than merely short a few commits, and the only supported recovery is to \
         throw it away. That is fine for a database a test creates and drops; it is not fine for \
         one that holds real inventories. Found it in: {offenders:?}"
    );
}
