//! The API's integration tests, as ONE test binary (see `[[test]]` in Cargo.toml for why). Each
//! module below was a test crate of its own; its tests keep their names under the module's, so
//! `cargo nextest run --test it -E 'test(/^it::/)' -E 'test(/^find_rule::/)'` runs what `--test find_rule` used to.
//! nextest still runs every test in a process of its own, so a test that sets an environment
//! variable or fills a process-wide `static` is as isolated as it was.

mod common;

mod access_log;
mod ai_access;
mod ai_actions;
mod ai_actions_contract;
mod ai_actions_scope;
mod ai_ask;
mod ai_consent;
mod ai_draft;
mod ai_embeddings;
mod ai_search;
mod ai_server;
mod ai_threads;
mod ai_usage_retention;
mod api_tokens;
mod auth;
mod body_shape;
mod capacity;
mod ci_database;
mod connection;
mod control_chars;
mod credential_change;
mod credential_race;
mod db;
mod demo_block;
mod demo_contract;
mod demo_session;
mod demo_sweep;
mod demo_template;
mod duplicates;
mod duplicates_calibrate;
mod duplicates_contract;
mod duplicates_pure;
mod duplicates_rule;
mod duplicates_scope;
mod email_change;
mod embed_model;
mod export;
mod export_receipts;
mod fake_provider;
mod find;
mod find_absence;
mod find_after_import;
mod find_calibrate;
mod find_contract;
mod find_money;
mod find_privacy;
mod find_refusals;
mod find_rule;
mod find_scope;
mod harness;
mod health;
mod healthcheck;
mod images;
mod import;
mod import_hostile;
mod inventories;
mod invites;
mod items;
mod items_quantity_delta;
mod limits;
mod login_limits;
mod lookup;
mod mail;
mod mailpit;
mod members;
mod metrics_listener;
mod middleware;
mod nul;
mod numbers;
mod open_signup;
mod openapi;
mod panics;
mod placement;
mod placement_calibrate;
mod placement_contract;
mod placement_real_model;
mod placement_scope;
mod placement_vote;
mod plan_allowance;
mod plan_deleted_account;
mod plan_extras;
mod plan_items;
mod plan_lock_order;
mod plan_redeem;
mod plan_seats;
mod plans;
mod printing_contract;
mod printing_jobs;
mod printing_pairing;
mod printing_printers;
mod printing_schema;
mod purchases;
mod rate_limits;
mod receipt_contract;
mod receipt_pure;
mod receipt_route;
mod receipts;
mod receipts_pdf;
mod recovery_grief;
mod registration_mode;
mod reset;
mod search_calibrate;
mod search_floor;
mod selfhost_config;
mod set_password_cli;
mod tags_generate;
mod term_identifiers;
mod trash;
mod update;
mod verify;

/// Cargo no longer discovers `tests/*.rs` (`autotests = false`), so a file that is not declared
/// above is never compiled and its tests never run -- silently. This is what notices.
///
/// Mutation: delete any `mod <file>;` line above -> this test names that file and fails.
#[test]
fn every_test_file_is_a_module_of_this_binary() {
    let root = include_str!("it.rs");
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("tests");
    let mut missing = Vec::new();
    for entry in std::fs::read_dir(&dir).expect("api/tests") {
        let path = entry.expect("a directory entry").path();
        if path.extension().is_none_or(|e| e != "rs") {
            continue;
        }
        let stem = path
            .file_stem()
            .and_then(|s| s.to_str())
            .expect("a UTF-8 file name");
        if stem != "it" && !root.lines().any(|l| l == format!("mod {stem};")) {
            missing.push(stem.to_owned());
        }
    }
    assert!(
        missing.is_empty(),
        "test files never compiled into `it`: {missing:?}"
    );
}
