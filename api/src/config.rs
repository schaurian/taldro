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
    /// Mounts the routes that exist only to drive a layer from a test, such as `/__slow`. Never
    /// true outside the test configuration.
    pub test_routes: bool,
}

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
        let trash_retention_days = parse(&get, "TALDRO_TRASH_RETENTION_DAYS", 30u32)?;
        if trash_retention_days > MAX_TRASH_RETENTION_DAYS {
            return Err(ConfigError::Invalid(
                "TALDRO_TRASH_RETENTION_DAYS",
                format!("must be at most {MAX_TRASH_RETENTION_DAYS}"),
            ));
        }
        Ok(Config {
            database_url,
            bind: parse(
                &get,
                "TALDRO_BIND",
                "0.0.0.0:8080".parse().expect("valid default"),
            )?,
            db_max_connections: parse(&get, "TALDRO_DB_MAX_CONNECTIONS", 10)?,
            max_image_bytes: parse(&get, "TALDRO_MAX_IMAGE_BYTES", 10 * 1024 * 1024)?,
            trash_retention_days,
            docs: parse(&get, "TALDRO_DOCS", true)?,
            log_format,
            request_timeout: Duration::from_secs(30),
            test_routes: false,
        })
    }

    /// Configuration used by integration tests. The pool comes from `#[sqlx::test]`,
    /// so `database_url` is never dialled. The image limit is small so a 413 is cheap to trigger.
    pub fn for_tests() -> Config {
        Config {
            database_url: "postgres://unused@localhost/unused".to_owned(),
            bind: "127.0.0.1:0".parse().expect("valid"),
            db_max_connections: 2,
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
            test_routes: true,
        }
    }

    /// JSON body limit: the largest image as base64 plus room for the rest of the document.
    pub fn body_limit(&self) -> usize {
        self.max_image_bytes * 4 / 3 + 65_536
    }
}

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
        assert!(
            !c.test_routes,
            "the test-only routes never exist in a real process"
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
