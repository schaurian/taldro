use std::net::SocketAddr;
use std::time::Duration;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

#[derive(Clone, Debug)]
pub struct Config {
    pub database_url: String,
    pub bind: SocketAddr,
    pub db_max_connections: u32,
    pub max_image_bytes: usize,
    pub trash_retention_days: u32,
    pub docs: bool,
    pub log_format: LogFormat,
    /// How long a request may take before the timeout layer answers 408. Not configurable: it is
    /// a backstop against a handler that never returns, not a knob per deployment.
    pub request_timeout: Duration,
    /// How long a request waits for its share of the memory budget before answering 503. Not
    /// configurable: `capacity::BLOCKING_WAIT` in every real process; a field only so a test can
    /// see the 503 without waiting for it.
    pub blocking_wait: Duration,
    /// `SET LOCAL lock_timeout` wherever an inventory lock is taken. Not configurable.
    pub lock_timeout: Duration,
    /// `statement_timeout` on every pooled connection. Not configurable.
    pub statement_timeout: Duration,
    /// How long a handler waits for a pooled connection before answering 503. Not configurable:
    /// [`crate::db::ACQUIRE_TIMEOUT`] in every real process; a field only so a test can choose
    /// whether it means to meet that 503 or must never meet it.
    pub acquire_timeout: Duration,
    /// Mounts the routes that exist only to drive a layer from a test, such as `/__slow`. Never
    /// true outside the test configuration.
    pub test_routes: bool,
    /// `TALDRO_PUBLIC_UI_URL` (#140): the origin a printed label's QR points at. Absent means labels carry
    /// the bare tag, which still scans in the apps and opens nothing in a phone's camera.
    pub public_ui_url: Option<String>,
}

/// The backstop against a handler that never returns: the timeout layer answers 408 after it.
pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

/// How long a writer waits for an inventory's lock before giving up with 503. Every handler that
/// takes one holds it for the few statements of one write -- images are decoded before the lock --
/// so a wait of seconds is already a pile-up, not a queue.
pub const LOCK_TIMEOUT: Duration = Duration::from_secs(5);

/// How long any one statement may run, lock waits included. Well under [`REQUEST_TIMEOUT`],
/// because that timeout drops the handler but not its query: Postgres goes on waiting on a lock
/// for a client that has left, and the pooled connection is unusable until it stops. This is what
/// makes it stop. A home inventory's longest statement, a purge cascade, runs in milliseconds.
pub const STATEMENT_TIMEOUT: Duration = Duration::from_secs(10);

/// Upper bound on `TALDRO_TRASH_RETENTION_DAYS`, a century.
///
/// The bound is what Postgres can subtract from `now()`, not what fits in the `i32`
/// `trash::purge_older_than` casts to: `now() - make_interval(days => 2147483647)` is `ERROR:
/// timestamp out of range`, so every value from roughly 2.4 million days upwards makes the hourly
/// sweep fail rather than delete anything. Values that large are configuration mistakes either
/// way, and rejecting them at startup is the only place that can still be loud about it.
pub const MAX_TRASH_RETENTION_DAYS: u32 = 36_500;

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{0} is invalid: {1}")]
    Invalid(&'static str, String),
}

impl Config {
    pub fn from_env() -> Result<Config, ConfigError> {
        Self::from_lookup(|key| std::env::var(key).ok())
    }

    pub fn from_lookup(get: impl Fn(&str) -> Option<String>) -> Result<Config, ConfigError> {
        fn parse<T>(
            get: &impl Fn(&str) -> Option<String>,
            key: &'static str,
            default: T,
        ) -> Result<T, ConfigError>
        where
            T: std::str::FromStr,
            T::Err: std::fmt::Display,
        {
            match get(key) {
                None => Ok(default),
                Some(raw) => raw
                    .trim()
                    .parse()
                    .map_err(|e: T::Err| ConfigError::Invalid(key, e.to_string())),
            }
        }

        let database_url = get("DATABASE_URL")
            .filter(|v| !v.trim().is_empty())
            .ok_or(ConfigError::Missing("DATABASE_URL"))?;
        let log_format = match get("TALDRO_LOG_FORMAT").as_deref().map(str::trim) {
            None | Some("json") => LogFormat::Json,
            Some("text") => LogFormat::Text,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_LOG_FORMAT",
                    format!("expected json or text, got {other}"),
                ));
            }
        };
        let max_image_bytes = parse(&get, "TALDRO_MAX_IMAGE_BYTES", 10 * 1024 * 1024)?;
        let max_decode_mib = crate::images::decode::max_cost_mib(max_image_bytes);
        if max_decode_mib > crate::capacity::BLOCKING_BUDGET_MIB {
            // The decode of the largest image this would admit could never get its permits, so
            // every such upload would wait out the budget and answer 503 forever.
            return Err(ConfigError::Invalid(
                "TALDRO_MAX_IMAGE_BYTES",
                format!(
                    "the largest image decode would need {max_decode_mib} MiB of the {} MiB memory budget",
                    crate::capacity::BLOCKING_BUDGET_MIB
                ),
            ));
        }
        let trash_retention_days = parse(&get, "TALDRO_TRASH_RETENTION_DAYS", 30u32)?;
        if trash_retention_days > MAX_TRASH_RETENTION_DAYS {
            return Err(ConfigError::Invalid(
                "TALDRO_TRASH_RETENTION_DAYS",
                format!("must be at most {MAX_TRASH_RETENTION_DAYS}"),
            ));
        }
        let public_ui_url =
            match get("TALDRO_PUBLIC_UI_URL").map(|v| v.trim().trim_end_matches('/').to_owned()) {
                None => None,
                Some(v) if v.is_empty() => None,
                Some(v) if v.starts_with("http://") || v.starts_with("https://") => Some(v),
                Some(v) => {
                    return Err(ConfigError::Invalid(
                        "TALDRO_PUBLIC_UI_URL",
                        format!("expected an http(s) URL, got {v}"),
                    ));
                }
            };
        Ok(Config {
            database_url,
            bind: parse(
                &get,
                "TALDRO_BIND",
                "0.0.0.0:8080".parse().expect("valid default"),
            )?,
            db_max_connections: parse(&get, "TALDRO_DB_MAX_CONNECTIONS", 10)?,
            max_image_bytes,
            trash_retention_days,
            docs: parse(&get, "TALDRO_DOCS", true)?,
            log_format,
            request_timeout: REQUEST_TIMEOUT,
            blocking_wait: crate::capacity::BLOCKING_WAIT,
            lock_timeout: LOCK_TIMEOUT,
            statement_timeout: STATEMENT_TIMEOUT,
            acquire_timeout: crate::db::ACQUIRE_TIMEOUT,
            test_routes: false,
            public_ui_url,
        })
    }

    /// Configuration used by integration tests. The database is the one `#[sqlx::test]` made for
    /// the test -- the harness hands its connection details over, and `database_url` is never
    /// dialled. The image limit is small so a 413 is cheap to trigger.
    ///
    /// Every deadline this API answers 503 on is put where no honest test can reach it, for the
    /// reason spelled out on `request_timeout` below: a test that is not about capacity must not
    /// be able to read one back. They are wall-clock deadlines on a machine the suite does not
    /// own -- 188 tests, many at a time, one Postgres between them, and a CI node that also
    /// builds other things -- and when that machine stalls, the API refusing work it cannot do in
    /// time is correct behaviour and a test asserting `201` still fails. Measured on the CI host
    /// while this was written: 16 tests starting together, each dropping and creating a database,
    /// left Postgres inside a single checkpoint for 48 s, one `fsync` of it taking 32.6 s. The
    /// tests that want to see a 503 set the one deadline they are about, short, themselves.
    pub fn for_tests() -> Config {
        Config {
            database_url: "postgres://unused@localhost/unused".to_owned(),
            bind: "127.0.0.1:0".parse().expect("valid"),
            // What `#[sqlx::test]`'s own pool allows, so a test that fires several requests at
            // once behaves as it always has.
            db_max_connections: 5,
            max_image_bytes: 1024 * 1024,
            trash_retention_days: 30,
            docs: true,
            log_format: LogFormat::Text,
            // An hour, and absurd on purpose: under tests this layer must never fire by
            // accident, so the default is put where no honest request can reach it. The plan
            // asked for 1 s and that timed out nine auth tests -- one argon2id hash costs
            // ~0.4 s in an unoptimized build, and a registration under a parallel run costs
            // several times that. Any finite replacement is a calibration against one machine:
            // the slowest test observed here took 3.7 s, in a debug build, at 12-way
            // parallelism, on a shared CI runner, and a number a small multiple above that
            // turns a loaded runner into a confusing 408 in a test that is about something
            // else. Nothing needs the default to fire. A test that wants to *see* the layer
            // fire sets its own: `tests/middleware.rs` builds an app with a 100 ms timeout.
            request_timeout: Duration::from_secs(3600),
            // Minutes, for the same reason and by the same argument. These used to be the
            // production values -- two seconds on the budget, five on a lock, ten on a statement,
            // five on getting a pooled connection -- on the reasoning that no test waits on any of
            // them unless it means to. That reasoning holds only while the machine is healthy: on
            // a stalled one the wait happens anyway, and nine tests that are about the trash, a
            // NUL byte and the OpenAPI document read back `503 unavailable` from a `create item`
            // and a `lookup` that were doing nothing wrong. Nothing honest reaches these, and the
            // ordering the production values keep -- a lock wait gives up before the statement it
            // is part of, and that before the request -- is kept here too.
            blocking_wait: Duration::from_secs(600),
            lock_timeout: Duration::from_secs(600),
            statement_timeout: Duration::from_secs(1200),
            acquire_timeout: Duration::from_secs(600),
            test_routes: true,
            public_ui_url: None,
        }
    }

    /// The link a label's QR carries: `<TALDRO_PUBLIC_UI_URL>/t/<tag>`. A generated tag is `[a-z2-7-]`, so
    /// there is nothing here to percent-encode.
    pub fn tag_link(&self, tag: &str) -> Option<String> {
        self.public_ui_url
            .as_ref()
            .map(|base| format!("{base}/t/{tag}"))
    }

    /// JSON body limit for the two routes that carry an image: the largest image as base64 plus
    /// room for the rest of the document. Every other route gets [`SMALL_BODY_LIMIT`].
    pub fn body_limit(&self) -> usize {
        self.max_image_bytes * 4 / 3 + 65_536
    }
}

/// The JSON body limit for every route that does not carry an image. Login, registration, a
/// password change, an account deletion, an inventory or member or invite write: the largest of
/// them sends a few hundred bytes, so 16 KiB is generous and anything past it is a client bug or
/// an attempt to spend memory. Applying [`Config::body_limit`] -- the 13.4 MiB an image needs --
/// to these routes let a handful of concurrent large-body requests buffer past the pod's 256 MiB
/// limit and OOM the single replica before any handler, validation, or the memory budget ran, and
/// on the anonymous auth routes no credentials were needed to do it. Only item create and update
/// carry the large limit now; see `items::routes`.
pub const SMALL_BODY_LIMIT: usize = 16 * 1024;

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn lookup(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let map: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect();
        move |key| map.get(key).cloned()
    }

    /// Mutation: drop `trim_end_matches('/')` and the link gains a double slash, failing the first
    /// assertion.
    #[test]
    fn the_public_ui_url_loses_its_trailing_slash_and_builds_a_tag_link() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.taldro.com/"),
        ]))
        .unwrap();
        assert_eq!(
            c.tag_link("tt-abcdefghijklmn23").as_deref(),
            Some("https://ui.taldro.com/t/tt-abcdefghijklmn23")
        );
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(bare.tag_link("tt-abcdefghijklmn23").is_none());
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_PUBLIC_UI_URL", "ui.taldro.com"),
            ]))
            .is_err(),
            "an origin with no scheme is a configuration mistake, not a link"
        );
    }

    #[test]
    fn defaults_apply_when_only_database_url_is_set() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.bind.port(), 8080);
        assert_eq!(c.db_max_connections, 10);
        assert_eq!(c.max_image_bytes, 10 * 1024 * 1024);
        assert_eq!(c.trash_retention_days, 30);
        assert!(c.docs);
        assert_eq!(c.log_format, LogFormat::Json);
        assert_eq!(c.request_timeout, Duration::from_secs(30));
        assert_eq!(c.blocking_wait, crate::capacity::BLOCKING_WAIT);
        assert_eq!(c.lock_timeout, LOCK_TIMEOUT);
        assert_eq!(c.statement_timeout, STATEMENT_TIMEOUT);
        assert_eq!(c.acquire_timeout, crate::db::ACQUIRE_TIMEOUT);
        assert!(
            !c.test_routes,
            "the test-only routes never exist in a real process"
        );
    }

    /// A lock wait is one statement, so it has to give up before the statement does, and the
    /// statement before the request: each bound answers for the one outside it. Waiting on the
    /// memory budget and on a pooled connection comes before any of them and is shorter still.
    ///
    /// The test configuration keeps the same ordering with every value pushed out of reach, so
    /// this asserts it for both: the relation is what makes each 503 mean what it says, and a
    /// test configuration that inverted it would answer the wrong one.
    #[test]
    fn every_wait_is_bounded_inside_the_request_timeout() {
        for c in [
            Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap(),
            Config::for_tests(),
        ] {
            assert!(c.lock_timeout < c.statement_timeout);
            assert!(c.statement_timeout < c.request_timeout);
            assert!(c.blocking_wait < c.request_timeout);
            assert!(c.acquire_timeout < c.request_timeout);
        }
    }

    /// Nothing an honest test does can reach a capacity deadline, so no test that is not about
    /// capacity can read back a 503 because the machine it runs on was busy. Five minutes is two
    /// orders of magnitude past the slowest request this suite has been seen to make on a loaded
    /// runner, and six times the longest stall the CI host's Postgres has been caught in.
    #[test]
    fn the_test_configuration_puts_every_capacity_deadline_out_of_reach() {
        let c = Config::for_tests();
        for (what, wait) in [
            ("the memory budget", c.blocking_wait),
            ("a lock", c.lock_timeout),
            ("a statement", c.statement_timeout),
            ("a pooled connection", c.acquire_timeout),
            ("the request", c.request_timeout),
        ] {
            assert!(
                wait >= Duration::from_secs(300),
                "waiting for {what} gives up after {wait:?}, which a busy machine can reach"
            );
        }
    }

    /// The largest image the limit admits has to be decodable inside the memory budget; a limit
    /// past that would turn every large upload into a 503 that no retry can fix.
    #[test]
    fn an_image_limit_the_memory_budget_cannot_decode_is_rejected() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "104857600"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
        // The documented ceiling, spec section 12: 12 780 544 bytes is accepted, one more is not.
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "12780544"),
        ]))
        .unwrap();
        assert_eq!(c.max_image_bytes, 12_780_544);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_MAX_IMAGE_BYTES", "12780545"),
            ]))
            .is_err()
        );
    }

    #[test]
    fn missing_database_url_is_an_error() {
        let err = Config::from_lookup(lookup(&[])).unwrap_err();
        assert!(matches!(err, ConfigError::Missing("DATABASE_URL")));
    }

    #[test]
    fn invalid_number_names_the_variable() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "lots"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
    }

    #[test]
    fn retention_past_the_interval_range_is_rejected() {
        let over = (u64::from(MAX_TRASH_RETENTION_DAYS) + 1).to_string();
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &over),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_TRASH_RETENTION_DAYS", _)
        ));

        let at_limit = MAX_TRASH_RETENTION_DAYS.to_string();
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &at_limit),
        ]))
        .unwrap();
        assert_eq!(c.trash_retention_days, MAX_TRASH_RETENTION_DAYS);
        // The accepted maximum has to be one the sweep can actually hand to Postgres; that it is
        // subtractable from `now()` is asserted against a real server in
        // `tests/trash.rs::the_largest_accepted_retention_is_one_postgres_can_subtract`.
        assert!(
            c.trash_retention_days < 2_400_000,
            "past roughly 2.4 million days `now() - make_interval(days => …)` is out of range"
        );
    }

    #[test]
    fn text_log_format_and_docs_off() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_LOG_FORMAT", "text"),
            ("TALDRO_DOCS", "false"),
        ]))
        .unwrap();
        assert_eq!(c.log_format, LogFormat::Text);
        assert!(!c.docs);
    }

    #[test]
    fn body_limit_covers_base64_growth() {
        let c = Config::for_tests();
        assert!(c.body_limit() > c.max_image_bytes * 4 / 3);
    }
}
