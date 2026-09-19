//! The `ui` service of `selfhost/compose.yml`, read by the parser that will actually read it.
//! The API's half lives in `api/tests/selfhost_config.rs`; the two crates share no code, so the
//! twenty lines of reader below are duplicated rather than extracted into a third crate.

use std::collections::BTreeMap;
use std::path::PathBuf;

use taldro_ui::config::Config;

fn repo_file(relative: &str) -> String {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), "..", "..", relative]
        .iter()
        .collect();
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("reading {}: {e}", path.display()))
}

fn environment_of(service: &str) -> BTreeMap<String, String> {
    let yaml = repo_file("selfhost/compose.yml");
    let mut out = BTreeMap::new();
    let (mut in_service, mut in_env) = (false, false);
    for line in yaml.lines() {
        // A comment is not a key, and several of them carry a colon.
        if line.trim_start().starts_with('#') {
            continue;
        }
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            in_env = false;
            continue;
        }
        if !in_service {
            continue;
        }
        if line.starts_with("    ") && !line.starts_with("     ") {
            in_env = line.trim() == "environment:";
            continue;
        }
        if in_env
            && line.starts_with("      ")
            && !line.starts_with("       ")
            && let Some((key, value)) = line.trim().split_once(':')
        {
            out.insert(
                key.trim().to_owned(),
                value.trim().trim_matches('"').to_owned(),
            );
        }
    }
    assert!(
        !out.is_empty(),
        "selfhost/compose.yml has no environment block for `{service}`"
    );
    out
}

fn substitute(raw: &str, env: &BTreeMap<String, String>) -> Result<String, String> {
    let mut out = String::new();
    let mut rest = raw;
    while let Some(start) = rest.find("${") {
        out.push_str(&rest[..start]);
        let close = rest[start..]
            .find('}')
            .ok_or_else(|| format!("unterminated interpolation in {raw:?}"))?;
        let inner = &rest[start + 2..start + close];
        rest = &rest[start + close + 1..];
        let set = |name: &str| env.get(name).filter(|v| !v.is_empty()).cloned();
        if let Some((name, default)) = inner.split_once(":-") {
            out.push_str(&set(name).unwrap_or_else(|| default.to_owned()));
        } else if let Some((name, message)) = inner.split_once(":?") {
            match set(name) {
                Some(v) => out.push_str(&v),
                None => return Err(format!("{name} is required: {message}")),
            }
        } else {
            out.push_str(&set(inner).unwrap_or_default());
        }
    }
    out.push_str(rest);
    Ok(out)
}

fn container_env(env: &BTreeMap<String, String>) -> BTreeMap<String, String> {
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of("ui") {
        let value = substitute(&raw, env)
            .unwrap_or_else(|e| panic!("selfhost/compose.yml cannot set {key}: {e}"));
        container.insert(key, value);
    }
    container
}

/// The proxy's half of the promise: the file a stranger copies must boot this container with
/// nothing in `.env` but the two generated secrets.
///
/// Mutation: change `TALDRO_UI_COOKIE_TTL_DAYS: ${TALDRO_UI_COOKIE_TTL_DAYS:-30}` to
/// `${TALDRO_UI_COOKIE_TTL_DAYS:-}` -> this fails with "the proxy refuses the environment
/// selfhost/compose.yml would give it: TALDRO_UI_COOKIE_TTL_DAYS is invalid".
#[test]
fn an_env_file_with_only_the_two_secrets_still_starts_the_proxy() {
    let env = BTreeMap::from([
        (
            "POSTGRES_PASSWORD".to_owned(),
            "not-a-real-password".to_owned(),
        ),
        (
            "TALDRO_UI_COOKIE_KEY".to_owned(),
            format!("{}==", "A".repeat(86)),
        ),
        ("TALDRO_IMAGE_TAG".to_owned(), "local".to_owned()),
    ]);
    let container = container_env(&env);
    let config = Config::from_source(|k| container.get(k).cloned()).unwrap_or_else(|e| {
        panic!("the proxy refuses the environment selfhost/compose.yml would give it: {e}")
    });

    assert_eq!(
        config.api_url, "http://api:8080",
        "the proxy reaches the API over the compose network, never over a published port"
    );
    assert_eq!(
        config.public_origin, "http://localhost:8080",
        "the default install is reached at http://localhost:8080 and nowhere else"
    );
    assert_eq!(
        config.cookie_key.len(),
        64,
        "the AEAD key is exactly 64 bytes"
    );
    assert_eq!(config.cookie_ttl_days, 30);
    assert!(
        config.apple_app_id.is_none(),
        "a self-hosted instance serves no apple-app-site-association: no iPhone should be taught \
         that a domain with no app has one"
    );
}

/// The proxy refuses a public origin that carries a path, and a self-hoster who types one would
/// otherwise get a container that will not start with no clue why. The compose file passes
/// TALDRO_PUBLIC_URL through verbatim, so the refusal has to be the one the README describes.
#[test]
fn a_public_url_with_a_path_is_refused_by_name() {
    let env = BTreeMap::from([
        (
            "TALDRO_UI_COOKIE_KEY".to_owned(),
            format!("{}==", "A".repeat(86)),
        ),
        (
            "TALDRO_PUBLIC_URL".to_owned(),
            "https://example.com/taldro".to_owned(),
        ),
    ]);
    let container = container_env(&env);
    let err = Config::from_source(|k| container.get(k).cloned())
        .expect_err("an origin with a path is not an origin");
    assert!(
        format!("{err}").contains("TALDRO_UI_PUBLIC_ORIGIN"),
        "the refusal names the variable a reader can fix: {err}"
    );
}
