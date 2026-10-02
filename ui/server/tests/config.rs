use taldro_ui::config::{Config, ConfigError, DEFAULT_MAX_BODY_BYTES, LogFormat};

// The brief wrote `use<'_>`, which rustc refuses here: `&[(&str, &str)]` elides three lifetimes
// and `'_` cannot say which one is captured. One named lifetime for all three is rustc's own
// suggestion, and the closure owns its data anyway, so nothing is actually borrowed.
fn env<'a>(pairs: &'a [(&'a str, &'a str)]) -> impl Fn(&str) -> Option<String> + use<'a> {
    let owned: Vec<(String, String)> = pairs
        .iter()
        .map(|(k, v)| ((*k).to_string(), (*v).to_string()))
        .collect();
    move |k: &str| owned.iter().find(|(n, _)| n == k).map(|(_, v)| v.clone())
}

const MINIMAL: &[(&str, &str)] = &[
    ("TALDRO_UI_API_URL", "http://taldro-staging"),
    ("TALDRO_UI_PUBLIC_ORIGIN", "https://staging.ui.taldro.com"),
    // 64 zero bytes.
    (
        "TALDRO_UI_COOKIE_KEY",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA==",
    ),
];

#[test]
fn defaults_are_the_documented_ones() {
    let c = Config::from_source(env(MINIMAL)).expect("minimal config");
    assert_eq!(c.bind.to_string(), "0.0.0.0:8080");
    assert_eq!(c.max_body_bytes, DEFAULT_MAX_BODY_BYTES);
    assert_eq!(c.max_body_bytes, 10_485_760 * 4 / 3 + 65536);
    assert_eq!(c.log_format, LogFormat::Json);
}

#[test]
fn api_url_is_required() {
    let missing: &[(&str, &str)] = &[("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example")];
    match Config::from_source(env(missing)) {
        Err(ConfigError::Missing("TALDRO_UI_API_URL")) => {}
        other => panic!("expected Missing(TALDRO_UI_API_URL), got {other:?}"),
    }
}

#[test]
fn public_origin_is_required() {
    let missing: &[(&str, &str)] = &[("TALDRO_UI_API_URL", "http://api")];
    match Config::from_source(env(missing)) {
        Err(ConfigError::Missing("TALDRO_UI_PUBLIC_ORIGIN")) => {}
        other => panic!("expected Missing(TALDRO_UI_PUBLIC_ORIGIN), got {other:?}"),
    }
}

#[test]
fn a_trailing_slash_is_trimmed_not_refused() {
    // ArgoCD values are hand-written YAML; a trailing slash there would otherwise produce
    // `http://api//api/v1/me` on every request, which upstream answers 404 for.
    let with_slash: Vec<(&str, &str)> = replaced("TALDRO_UI_API_URL", "http://taldro-staging/")
        .into_iter()
        .map(|(k, v)| {
            if k == "TALDRO_UI_PUBLIC_ORIGIN" {
                (k, "https://ui.example/")
            } else {
                (k, v)
            }
        })
        .collect();
    let c = Config::from_source(env(&with_slash)).expect("config");
    assert_eq!(c.api_url, "http://taldro-staging");
    assert_eq!(c.public_origin, "https://ui.example");
}

#[test]
fn an_origin_with_a_path_is_refused() {
    // `Origin` headers never carry a path, so a configured one can never match and every
    // mutating request would 403 with no clue why. Refuse at startup instead.
    let pathy: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example/app"),
    ];
    match Config::from_source(env(pathy)) {
        Err(ConfigError::Invalid {
            var: "TALDRO_UI_PUBLIC_ORIGIN",
            ..
        }) => {}
        other => panic!("expected Invalid(TALDRO_UI_PUBLIC_ORIGIN), got {other:?}"),
    }
}

#[test]
fn a_scheme_other_than_http_is_refused() {
    let bad: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "ftp://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
    ];
    assert!(matches!(
        Config::from_source(env(bad)),
        Err(ConfigError::Invalid {
            var: "TALDRO_UI_API_URL",
            ..
        })
    ));
}

#[test]
fn log_format_text_is_accepted_and_anything_else_refused() {
    let text: Vec<(&str, &str)> = MINIMAL
        .iter()
        .copied()
        .chain([("TALDRO_UI_LOG_FORMAT", "text")])
        .collect();
    assert_eq!(
        Config::from_source(env(&text)).expect("config").log_format,
        LogFormat::Text
    );

    let junk: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
        ("TALDRO_UI_LOG_FORMAT", "logfmt"),
    ];
    assert!(matches!(
        Config::from_source(env(junk)),
        Err(ConfigError::Invalid {
            var: "TALDRO_UI_LOG_FORMAT",
            ..
        })
    ));
}

#[test]
fn the_cookie_key_is_required_and_must_be_sixty_four_bytes() {
    let without: Vec<(&str, &str)> = MINIMAL
        .iter()
        .copied()
        .filter(|(k, _)| *k != "TALDRO_UI_COOKIE_KEY")
        .collect();
    assert!(matches!(
        Config::from_source(env(&without)),
        Err(ConfigError::Missing("TALDRO_UI_COOKIE_KEY"))
    ));

    // `cookie::Key::from` panics below 64 bytes, and a short key is a real weakening rather
    // than a convenience, so it is refused where the message can say so.
    let short = replaced("TALDRO_UI_COOKIE_KEY", "c2hvcnQ=");
    assert!(matches!(
        Config::from_source(env(&short)),
        Err(ConfigError::Invalid {
            var: "TALDRO_UI_COOKIE_KEY",
            ..
        })
    ));

    let junk = replaced("TALDRO_UI_COOKIE_KEY", "not base64 at all!!");
    assert!(matches!(
        Config::from_source(env(&junk)),
        Err(ConfigError::Invalid {
            var: "TALDRO_UI_COOKIE_KEY",
            ..
        })
    ));
}

#[test]
fn the_cookie_ttl_defaults_to_thirty_days_and_is_bounded() {
    assert_eq!(
        Config::from_source(env(MINIMAL))
            .expect("config")
            .cookie_ttl_days,
        30
    );

    let seven: Vec<(&str, &str)> = MINIMAL
        .iter()
        .copied()
        .chain([("TALDRO_UI_COOKIE_TTL_DAYS", "7")])
        .collect();
    assert_eq!(
        Config::from_source(env(&seven))
            .expect("config")
            .cookie_ttl_days,
        7
    );

    for bad in ["0", "366", "-1", "thirty"] {
        let cfg: Vec<(&str, &str)> = MINIMAL
            .iter()
            .copied()
            .chain([("TALDRO_UI_COOKIE_TTL_DAYS", bad)])
            .collect();
        assert!(
            matches!(
                Config::from_source(env(&cfg)),
                Err(ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_TTL_DAYS",
                    ..
                })
            ),
            "{bad} was accepted"
        );
    }
}

#[test]
fn debug_never_prints_the_cookie_key() {
    // `Config` is `Debug` because it is convenient, and one `tracing::debug!(?cfg)` added later
    // would put all 64 bytes of the master key into a JSON log line bound for the cluster's
    // aggregator. The hand-written impl is the guard; this is the test that keeps a future
    // `#[derive(Debug)]` from quietly restoring the leak.
    let key = [0x5au8; 64];
    let encoded = {
        use base64::Engine as _;
        base64::engine::general_purpose::STANDARD.encode(key)
    };
    // Written out rather than run through `env`, which borrows string literals: the key here is
    // computed so that a derived `Debug` would print bytes this test can recognise.
    let cfg = Config::from_source(|k: &str| match k {
        "TALDRO_UI_API_URL" => Some("http://taldro-staging".to_string()),
        "TALDRO_UI_PUBLIC_ORIGIN" => Some("https://staging.ui.taldro.com".to_string()),
        "TALDRO_UI_COOKIE_KEY" => Some(encoded.clone()),
        _ => None,
    })
    .expect("config");
    assert_eq!(cfg.cookie_key, key, "the key itself is still readable");

    let rendered = format!("{cfg:?}");
    assert!(
        rendered.contains(r#"cookie_key: "<redacted>""#),
        "the key is not redacted: {rendered}"
    );
    assert!(
        !rendered.contains("90, 90") && !rendered.contains("5a"),
        "key bytes leaked into Debug: {rendered}"
    );
    // The other fields still have to be there, or the impl has traded one problem for another.
    assert!(rendered.contains("http://taldro-staging"), "{rendered}");
    assert!(
        rendered.contains("https://staging.ui.taldro.com"),
        "{rendered}"
    );
    assert!(rendered.contains("cookie_ttl_days: 30"), "{rendered}");
}

/// MINIMAL with one variable replaced.
fn replaced(var: &'static str, value: &'static str) -> Vec<(&'static str, &'static str)> {
    MINIMAL
        .iter()
        .map(|(k, v)| if *k == var { (*k, value) } else { (*k, *v) })
        .collect()
}

/// `TALDRO_AI_TIMEOUT` is read here too, in the API's grammar and range (#379): unset or blank is
/// the API's 25 s default, `60s` and `2m` parse, and nothing outside 1 s to 300 s starts.
/// Mutation: drop the `d > MAX_AI_TIMEOUT` bound -> `301s` starts and the last refusal fails.
/// Mutation: ignore the variable (always the default) -> the `60s` assertion fails.
#[test]
fn the_ai_timeout_is_read_like_the_api_reads_it() {
    use std::time::Duration;
    let c = Config::from_source(env(MINIMAL)).expect("minimal config");
    assert_eq!(c.ai_timeout, Duration::from_secs(25));
    let at = |v: &'static str| Config::from_source(env(&with("TALDRO_AI_TIMEOUT", v)));
    assert_eq!(at("").expect("blank").ai_timeout, Duration::from_secs(25));
    assert_eq!(at("60s").expect("60s").ai_timeout, Duration::from_secs(60));
    assert_eq!(at("2m").expect("2m").ai_timeout, Duration::from_secs(120));
    for bad in ["0s", "soon", "60", "301s", "1h"] {
        let err = at(bad)
            .err()
            .unwrap_or_else(|| panic!("{bad} must be refused"));
        assert!(
            matches!(
                err,
                ConfigError::Invalid {
                    var: "TALDRO_AI_TIMEOUT",
                    ..
                }
            ),
            "{bad}: {err}"
        );
    }
}

/// MINIMAL with one more variable.
fn with(var: &'static str, value: &'static str) -> Vec<(&'static str, &'static str)> {
    let mut pairs = MINIMAL.to_vec();
    pairs.push((var, value));
    pairs
}
