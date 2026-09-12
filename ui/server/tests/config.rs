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
    let with_slash: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://taldro-staging/"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example/"),
    ];
    let c = Config::from_source(env(with_slash)).expect("config");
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
    let text: &[(&str, &str)] = &[
        ("TALDRO_UI_API_URL", "http://api"),
        ("TALDRO_UI_PUBLIC_ORIGIN", "https://ui.example"),
        ("TALDRO_UI_LOG_FORMAT", "text"),
    ];
    assert_eq!(
        Config::from_source(env(text)).expect("config").log_format,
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
