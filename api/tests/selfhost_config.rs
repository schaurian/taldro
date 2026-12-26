//! `selfhost/compose.yml`, read by the parser that will actually read it.
//!
//! The file is what a stranger runs; the only way it can fail is at startup, in a container with
//! no shell, behind a `docker compose up` that says `dependency failed to start`. These tests
//! exist so that never happens: one proves the two secrets have no committed value, and one
//! builds the exact environment compose would hand the API container when `.env` carries nothing
//! but those two secrets, and boots `Config::from_lookup` on it.
//!
//! The second is not theatre. Several of the variables this file sets are parsed or matched
//! exhaustively and an EMPTY value is a startup failure, not a default: `TALDRO_AI_ACCESS`,
//! `TALDRO_REGISTRATION`, `TALDRO_LOG_FORMAT`, `TALDRO_SMTP_TLS` and `TALDRO_SMTP_PORT` among
//! them. Writing `${TALDRO_AI_ACCESS:-}` instead of `${TALDRO_AI_ACCESS:-all}` is a one-character
//! mistake that no YAML linter sees and that stops every fresh install dead.
//!
//! Neither test needs a database, Docker or a network — they read two files and call one function.

use std::collections::BTreeMap;
use std::path::PathBuf;

use taldro::config::{Config, Registration};

fn repo_file(relative: &str) -> String {
    let path: PathBuf = [env!("CARGO_MANIFEST_DIR"), "..", relative]
        .iter()
        .collect();
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("reading {}: {e}", path.display()))
}

/// The `environment:` mapping of one service, with compose's interpolation left intact.
///
/// A hand-written reader rather than a YAML crate: the api crate has no YAML dependency, this
/// plan adds none, and the shape being read is two-space indentation in a file this repository
/// writes. `api/tests/ci_database.rs` reads `.github/workflows/ci.yml` the same way and for the
/// same reason.
fn environment_of(service: &str) -> BTreeMap<String, String> {
    let yaml = repo_file("selfhost/compose.yml");
    let mut out = BTreeMap::new();
    let (mut in_service, mut in_env) = (false, false);
    for line in yaml.lines() {
        // A comment is not a key, and several of them carry a colon. Skipped before anything
        // else, so `# One variable, two readers: …` cannot enter the map as a variable.
        if line.trim_start().starts_with('#') {
            continue;
        }
        // Indent 2, ending in a colon: a service name.
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            in_env = false;
            continue;
        }
        if !in_service {
            continue;
        }
        // Indent 4: one of the service's own keys.
        if line.starts_with("    ") && !line.starts_with("     ") {
            in_env = line.trim() == "environment:";
            continue;
        }
        // Indent 6 under `environment:`: one variable.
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
        "selfhost/compose.yml has no environment block for the `{service}` service"
    );
    out
}

/// Whether one service declares a key at all, at indent 4 — used to prove the database publishes
/// no `ports:`.
fn service_has_key(service: &str, key: &str) -> bool {
    let yaml = repo_file("selfhost/compose.yml");
    let mut in_service = false;
    for line in yaml.lines() {
        if line.trim_start().starts_with('#') {
            continue;
        }
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            continue;
        }
        if in_service
            && line.starts_with("    ")
            && !line.starts_with("     ")
            && line.trim() == key
        {
            return true;
        }
    }
    false
}

/// What compose substitutes into one value. The four forms this file uses: `${VAR}` (empty when
/// unset), `${VAR:-default}` (the default when unset OR empty), `${VAR-default}` (the default only
/// when unset) and `${VAR:?message}` (compose refuses to start when unset or empty, so this is an
/// `Err`).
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
        } else if let Some((name, default)) = inner.split_once('-') {
            // `${VAR-default}`: the default only when unset, so an empty value stays empty --
            // how `TALDRO_BACKUP_DIR=` turns scheduled backups off.
            out.push_str(&env.get(name).cloned().unwrap_or_else(|| default.to_owned()));
        } else {
            out.push_str(&set(inner).unwrap_or_default());
        }
    }
    out.push_str(rest);
    Ok(out)
}

/// An `.env` with the two secrets and nothing else — what `./setup.sh` writes and what most
/// people will run forever.
fn minimal_env() -> BTreeMap<String, String> {
    BTreeMap::from([
        (
            "POSTGRES_PASSWORD".to_owned(),
            "not-a-real-password".to_owned(),
        ),
        // 86 base64 characters plus `==` decode to exactly 64 bytes, which is what the proxy
        // requires. Not a key: every character is the same.
        (
            "TALDRO_UI_COOKIE_KEY".to_owned(),
            format!("{}==", "A".repeat(86)),
        ),
        ("TALDRO_IMAGE_TAG".to_owned(), "local".to_owned()),
    ])
}

/// The environment compose would hand one service, with `.env` carrying only `env`.
fn container_env(service: &str, env: &BTreeMap<String, String>) -> BTreeMap<String, String> {
    let mut container = BTreeMap::new();
    for (key, raw) in environment_of(service) {
        let value = substitute(&raw, env)
            .unwrap_or_else(|e| panic!("selfhost/compose.yml cannot set {key}: {e}"));
        container.insert(key, value);
    }
    container
}

/// MUST-RUN mutation: give `POSTGRES_PASSWORD` a value in `selfhost/.env.example` (say
/// `POSTGRES_PASSWORD=taldro`) -> the first assertion fails with "selfhost/.env.example gives
/// POSTGRES_PASSWORD a value".
///
/// A shipped default for either of these is not a convenience, it is a key every installation in
/// the world shares: the AEAD cookie key unseals any session on any instance that kept it, and the
/// database password opens the database. Both are generated per install by `./setup.sh`, and this
/// test is what stops one being pasted back in "so the example works out of the box".
#[test]
fn neither_secret_has_a_value_in_a_committed_file() {
    let example = repo_file("selfhost/.env.example");
    for secret in ["POSTGRES_PASSWORD", "TALDRO_UI_COOKIE_KEY"] {
        let assignment = format!("{secret}=");
        let lines: Vec<&str> = example
            .lines()
            .map(str::trim)
            .filter(|l| l.starts_with(&assignment))
            .collect();
        assert_eq!(
            lines.len(),
            1,
            "selfhost/.env.example must assign {secret} exactly once, found {lines:?}"
        );
        assert_eq!(
            lines[0], assignment,
            "selfhost/.env.example gives {secret} a value; it must be empty and generated by ./setup.sh"
        );
    }

    // In the compose file each is reachable only through `${NAME:?…}`: a `:-` default there would
    // be the same shipped secret by another route, and a bare `${NAME}` would start the stack with
    // an empty password rather than refusing.
    let compose = repo_file("selfhost/compose.yml");
    for secret in ["POSTGRES_PASSWORD", "TALDRO_UI_COOKIE_KEY"] {
        for (n, line) in compose.lines().enumerate() {
            let Some(at) = line.find(&format!("${{{secret}")) else {
                continue;
            };
            assert!(
                line[at..].starts_with(&format!("${{{secret}:?")),
                "selfhost/compose.yml line {} reads {secret} without `:?`: {line}",
                n + 1
            );
        }
    }
}

/// MUST-RUN mutation: in `selfhost/compose.yml`, change `TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-all}`
/// to `TALDRO_AI_ACCESS: ${TALDRO_AI_ACCESS:-}` -> this test fails with
/// "the API refuses the environment selfhost/compose.yml would give it: TALDRO_AI_ACCESS is
/// invalid: expected all or taste, got ".
///
/// This is the whole promise, as a unit test: the file a stranger copies must boot with nothing in
/// `.env` but the two generated secrets.
#[test]
fn an_env_file_with_only_the_two_secrets_still_starts_the_api() {
    let container = container_env("api", &minimal_env());
    let config = Config::from_lookup(|k| container.get(k).cloned()).unwrap_or_else(|e| {
        panic!("the API refuses the environment selfhost/compose.yml would give it: {e}")
    });

    // The defaults a self-hosted instance ships with, asserted rather than assumed.
    assert_eq!(
        config.registration,
        Registration::Invite,
        "after the first account, nobody registers without a code"
    );
    assert!(
        config.mail.is_none(),
        "mail is off until TALDRO_SMTP_HOST is set"
    );
    assert!(
        config.ai.is_none(),
        "AI is off until TALDRO_AI_PROVIDER is set"
    );
    assert!(
        config.database_url.contains("not-a-real-password"),
        "the API dials the database with the generated password, not a literal one"
    );
    assert_eq!(
        config.bind.port(),
        8080,
        "the container always listens on 8080 inside itself"
    );
    assert_eq!(
        config.public_api_url, None,
        "an unset TALDRO_PUBLIC_API_URL reaches the API empty, which is no address"
    );
}

/// Label printers pair with the address the API names (docs/printing.md), so the compose file
/// must pass it through.
///
/// Mutation: drop `TALDRO_PUBLIC_API_URL` from the api service's environment -> the assertion
/// fails with `None`.
#[test]
fn the_print_agents_address_reaches_the_api() {
    let mut env = minimal_env();
    env.insert(
        "TALDRO_PUBLIC_API_URL".to_owned(),
        "https://api.taldro.example.com/".to_owned(),
    );
    let container = container_env("api", &env);
    let config = Config::from_lookup(|k| container.get(k).cloned())
        .expect("a public API address is a valid configuration");
    assert_eq!(
        config.public_api_url.as_deref(),
        Some("https://api.taldro.example.com")
    );
}

/// The operator's own privacy policy and help address reach the API, which hands them to the web
/// and the apps in place of taldro.com's; unset, they reach it empty, which is "none".
///
/// Mutation: drop `TALDRO_PRIVACY_URL` from the api service's environment -> the first assertion
/// fails with `None`.
#[test]
fn the_operators_legal_links_reach_the_api() {
    let bare = container_env("api", &minimal_env());
    let config = Config::from_lookup(|k| bare.get(k).cloned()).expect("boots with none");
    assert_eq!(config.legal, taldro::config::LegalConfig::default());

    let mut env = minimal_env();
    env.insert(
        "TALDRO_PRIVACY_URL".to_owned(),
        "https://example.org/privacy".to_owned(),
    );
    env.insert(
        "TALDRO_PRIVACY_AI_URL".to_owned(),
        "https://example.org/privacy#ai".to_owned(),
    );
    env.insert(
        "TALDRO_SUPPORT_EMAIL".to_owned(),
        "help@example.org".to_owned(),
    );
    let container = container_env("api", &env);
    let config = Config::from_lookup(|k| container.get(k).cloned())
        .expect("the operator's links are a valid configuration");
    assert_eq!(
        config.legal.privacy_url.as_deref(),
        Some("https://example.org/privacy")
    );
    assert_eq!(
        config.legal.ai_privacy_url.as_deref(),
        Some("https://example.org/privacy#ai")
    );
    assert_eq!(
        config.legal.support_email.as_deref(),
        Some("help@example.org")
    );
}

/// The same environment with the optional mail variables set, which is what an `.env` edited by
/// hand looks like. Mail on requires a public URL, and the compose file must carry one to that
/// container or the API refuses to start with `TALDRO_PUBLIC_UI_URL is required`.
#[test]
fn turning_mail_on_needs_nothing_the_compose_file_does_not_already_pass() {
    let mut env = minimal_env();
    env.insert("TALDRO_SMTP_HOST".to_owned(), "smtp.example.net".to_owned());
    env.insert(
        "TALDRO_SMTP_FROM".to_owned(),
        "taldro <taldro@example.net>".to_owned(),
    );
    let container = container_env("api", &env);
    let config = Config::from_lookup(|k| container.get(k).cloned())
        .expect("mail on, with only the host and the sender set in .env");
    let mail = config.mail.expect("TALDRO_SMTP_HOST is set, so mail is on");
    assert_eq!(
        mail.smtp_port, 587,
        "the default port reaches the container as a number, not as an empty string"
    );
    assert!(
        mail.public_ui_url.starts_with("http"),
        "every link in every mail has a base, and it is the one the browser uses: {}",
        mail.public_ui_url
    );
}

/// One variable, two readers. The single most common way a self-hosted install fails is an origin
/// that does not match the address bar: every mutating request then answers 403 "request origin
/// not allowed" and the sign-in page simply refuses. There is one place to set it, so the API's
/// mail links and the proxy's CSRF check cannot drift apart.
///
/// Mutation: set `TALDRO_UI_PUBLIC_ORIGIN` from its own variable -> the second assertion fails.
#[test]
fn the_api_and_the_proxy_read_one_public_url() {
    let api = environment_of("api");
    let ui = environment_of("ui");
    assert!(
        api["TALDRO_PUBLIC_UI_URL"].contains("${TALDRO_PUBLIC_URL"),
        "the API's link base is TALDRO_PUBLIC_URL, got {}",
        api["TALDRO_PUBLIC_UI_URL"]
    );
    assert!(
        ui["TALDRO_UI_PUBLIC_ORIGIN"].contains("${TALDRO_PUBLIC_URL"),
        "the proxy's Origin check is TALDRO_PUBLIC_URL, got {}",
        ui["TALDRO_UI_PUBLIC_ORIGIN"]
    );
    assert_eq!(
        api["TALDRO_PUBLIC_UI_URL"], ui["TALDRO_UI_PUBLIC_ORIGIN"],
        "the two must interpolate identically, defaults included"
    );
}

/// One variable, two readers, again (#379): the UI proxy's deadline for the AI routes is derived
/// from the API's provider timeout, so both containers must read `TALDRO_AI_TIMEOUT` with the
/// same default -- a raised timeout the proxy never sees is a 504 after the allowance was spent.
///
/// Mutation: drop `TALDRO_AI_TIMEOUT` from the `ui` service -> the `ui` lookup panics.
/// Mutation: give the `ui` service `${TALDRO_AI_TIMEOUT:-30s}` -> the equality fails.
#[test]
fn the_api_and_the_proxy_read_one_ai_timeout() {
    let api = environment_of("api");
    let ui = environment_of("ui");
    assert_eq!(api["TALDRO_AI_TIMEOUT"], "${TALDRO_AI_TIMEOUT:-25s}");
    assert_eq!(
        ui.get("TALDRO_AI_TIMEOUT")
            .expect("the ui service reads TALDRO_AI_TIMEOUT"),
        &api["TALDRO_AI_TIMEOUT"]
    );
}

/// Mutation: drop the `@sha256:` from the Postgres image -> the first assertion fails.
#[test]
fn every_image_is_pinned_and_none_is_latest_or_bitnami() {
    let compose = repo_file("selfhost/compose.yml");
    let images: Vec<&str> = compose
        .lines()
        .filter(|l| !l.trim_start().starts_with('#'))
        .filter_map(|l| l.trim().strip_prefix("image: "))
        .collect();
    assert!(
        images.len() >= 3,
        "expected at least postgres, api and ui, got {images:?}"
    );
    for image in images {
        if image.starts_with("ghcr.io/schaurian/taldro-") {
            assert!(
                image.contains("${TALDRO_IMAGE_TAG"),
                "the taldro images carry the one tag variable, got {image}"
            );
            continue;
        }
        assert!(
            image.contains("@sha256:"),
            "{image} is not pinned to a digest"
        );
        assert!(!image.contains(":latest"), "{image} floats on :latest");
        assert!(!image.contains("bitnami"), "{image} is a bitnami image");
    }
}

/// Migration 0007 runs `create extension vector`, so a Postgres without pgvector fails to migrate
/// and the API never opens its listener — a self-hoster would see `dependency failed to start` and
/// nothing else. The developer stack moved to a pgvector image for the same reason; this is the
/// assertion that stops the self-hosted one being left behind next time.
///
/// Mutation: put `postgres:18-alpine@sha256:…` back -> this fails with "the self-hosted database
/// image is not a pgvector build".
#[test]
fn the_self_hosted_database_carries_the_extension_the_schema_requires() {
    let compose = repo_file("selfhost/compose.yml");
    let postgres = compose
        .lines()
        .filter(|l| !l.trim_start().starts_with('#'))
        .filter_map(|l| l.trim().strip_prefix("image: "))
        .find(|i| i.contains("postgres") || i.contains("pgvector"))
        .expect("selfhost/compose.yml names no database image");
    assert!(
        postgres.contains("pgvector"),
        "the self-hosted database image is not a pgvector build: {postgres}"
    );
    // The developer stack is the reference: one pgvector version across compose, CI and the
    // cluster, so an index behaves here the way it behaves there.
    let developer = repo_file("compose.yml");
    let reference = developer
        .lines()
        .filter(|l| !l.trim_start().starts_with('#'))
        .filter_map(|l| l.trim().strip_prefix("image: "))
        .find(|i| i.contains("pgvector"))
        .expect("compose.yml names no pgvector image");
    assert_eq!(
        postgres, reference,
        "the self-hosted and developer stacks must run the same database image"
    );
}

/// A database on a published port is how a self-hosted anything is found and emptied. Nothing
/// outside this file talks to it.
///
/// Mutation: add a `ports:` block to the postgres service -> this fails.
#[test]
fn the_database_publishes_no_port() {
    assert!(
        !service_has_key("postgres", "ports:"),
        "selfhost/compose.yml publishes the database; it must stay on the compose network"
    );
    assert!(
        service_has_key("api", "ports:"),
        "the app reaches the API directly, so it is published"
    );
    assert!(
        service_has_key("ui", "ports:"),
        "the browser reaches the proxy, so it is published"
    );
}

/// Compose substitutes every variable in the file before it looks at profiles, so a `${VAR:?…}`
/// on a service nobody enabled stops `docker compose up` for everybody. Exactly three variables
/// may be required, and all three are needed by a service that is always on.
///
/// Mutation: write `${TALDRO_UI_HOST:?set a hostname}` on the Caddy service -> this fails with
/// "selfhost/compose.yml requires TALDRO_UI_HOST, which only a profile needs".
#[test]
fn only_the_three_always_needed_variables_are_required() {
    let compose = repo_file("selfhost/compose.yml");
    let allowed = [
        "POSTGRES_PASSWORD",
        "TALDRO_UI_COOKIE_KEY",
        "TALDRO_IMAGE_TAG",
    ];
    for line in compose.lines() {
        let mut rest = line;
        while let Some(start) = rest.find("${") {
            let after = &rest[start + 2..];
            let end = after.find('}').unwrap_or(after.len());
            let inner = &after[..end];
            if let Some((name, _)) = inner.split_once(":?") {
                assert!(
                    allowed.contains(&name),
                    "selfhost/compose.yml requires {name}, which only a profile needs; use \
                     ${{{name}:-}} so `docker compose up` still works without that profile"
                );
            }
            rest = &after[end.min(after.len())..];
        }
    }
}

/// Compose warns "The \"X\" variable is not set" about every bare `${X}` that `.env` leaves unset,
/// on every command and whether or not a profile uses it. A stranger's first `docker compose up`
/// printed three such warnings for the TLS profile's hostnames, and the README had to say to ignore
/// them. Every interpolation outside a comment therefore says what happens when it is unset: a
/// default (`:-`, or `-` when empty must stay empty) or a refusal with a message (`:?`).
///
/// Mutation (SH-WARN): write `${TALDRO_UI_HOST}` back on the Caddy service -> this fails with
/// "selfhost/compose.yml interpolates ${TALDRO_UI_HOST} bare".
#[test]
fn no_interpolation_is_bare() {
    let compose = repo_file("selfhost/compose.yml");
    for line in compose.lines() {
        if line.trim_start().starts_with('#') {
            continue;
        }
        let mut rest = line;
        while let Some(start) = rest.find("${") {
            let after = &rest[start + 2..];
            let end = after.find('}').unwrap_or(after.len());
            let inner = &after[..end];
            assert!(
                // `-` alone (default only when unset) does not warn either.
                inner.contains(":-") || inner.contains(":?") || inner.contains('-'),
                "selfhost/compose.yml interpolates ${{{inner}}} bare; compose warns about it on \
                 every command when .env leaves it unset. Give it a default: ${{{inner}:-}}"
            );
            rest = &after[end.min(after.len())..];
        }
    }
}

/// Both profiles exist, are spelled as the plan and the README spell them, and neither is on by
/// default. A profile named `TLS` or `AI` would make every instruction in the README wrong.
#[test]
fn the_two_optional_profiles_are_named_tls_and_ai() {
    let compose = repo_file("selfhost/compose.yml");
    let profiles: Vec<&str> = compose
        .lines()
        .filter(|l| !l.trim_start().starts_with('#'))
        .filter_map(|l| l.trim().strip_prefix("profiles: "))
        .collect();
    assert_eq!(profiles, vec!["[tls]", "[ai]"], "got {profiles:?}");
    for always_on in ["postgres", "api", "ui"] {
        assert!(
            !environment_of(always_on).is_empty(),
            "the {always_on} service must exist and carry an environment block"
        );
        assert!(
            !service_declares_a_profile(always_on),
            "the {always_on} service is behind a profile; the three that make taldro work are not"
        );
    }
}

/// Whether one service carries a `profiles:` key, whatever the list after it says.
fn service_declares_a_profile(service: &str) -> bool {
    let yaml = repo_file("selfhost/compose.yml");
    let mut in_service = false;
    for line in yaml.lines() {
        if line.trim_start().starts_with('#') {
            continue;
        }
        if line.starts_with("  ") && !line.starts_with("   ") && line.trim_end().ends_with(':') {
            in_service = line.trim().trim_end_matches(':') == service;
            continue;
        }
        if in_service
            && line.starts_with("    ")
            && !line.starts_with("     ")
            && line.trim().starts_with("profiles:")
        {
            return true;
        }
    }
    false
}

/// Ollama holds a model of several gigabytes. Without a named volume every `docker compose down`
/// throws it away and the next start downloads it again.
#[test]
fn the_model_and_the_certificates_survive_a_restart() {
    let compose = repo_file("selfhost/compose.yml");
    for volume in ["pgdata:", "ollama:", "caddy_data:"] {
        assert!(
            compose.lines().any(|l| l.trim() == volume),
            "selfhost/compose.yml declares no {volume} volume"
        );
    }
}

/// Scheduled backups are on in a fresh install, into the volume the compose file mounts, and an
/// empty `TALDRO_BACKUP_DIR=` in `.env` is how they are turned off.
///
/// Mutation: write `${TALDRO_BACKUP_DIR:-/var/lib/taldro/backups}` -> the empty value no longer
/// turns them off and the second assertion fails.
#[test]
fn backups_are_on_by_default_and_an_empty_dir_turns_them_off() {
    let container = container_env("api", &minimal_env());
    let config = Config::from_lookup(|k| container.get(k).cloned()).unwrap();
    let backup = config.backup.expect("a fresh install backs up");
    assert_eq!(
        backup.dir,
        std::path::PathBuf::from("/var/lib/taldro/backups")
    );
    // Three, not the binary's seven: the default volume shares its disk with the database.
    // Mutation: `${TALDRO_BACKUP_KEEP:-7}` in compose.yml -> this fails.
    assert_eq!(backup.keep, 3);
    assert!(
        repo_file("selfhost/compose.yml").contains(":/var/lib/taldro/backups"),
        "the directory the API writes to is a mounted volume, not the container's own layer"
    );

    let mut env = minimal_env();
    env.insert("TALDRO_BACKUP_DIR".to_owned(), String::new());
    let container = container_env("api", &env);
    let config = Config::from_lookup(|k| container.get(k).cloned()).unwrap();
    assert_eq!(config.backup, None, "TALDRO_BACKUP_DIR= turns them off");
}
