//! `search::MEANING_FLOOR` against the REAL model's numbers, recorded in
//! `api/tests/fixtures/search_calibration.json` by `search_calibrate.rs` (the only place the real
//! model runs; CI never loads it). Pure: no database, no model, no route.
//!
//! The two claims the floor exists for, and each fails in its own direction:
//! - every `noise` term's BEST score is below the floor, so a keyboard mash answers "No items
//!   match" with nothing under it;
//! - every `synonym` term's named item is at or above it, so search by meaning still finds the
//!   head torch for "flashlight".

use serde_json::Value;
use taldro::search::MEANING_FLOOR;

fn terms() -> Vec<Value> {
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/tests/fixtures/search_calibration.json"
    );
    let doc: Value = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    doc["terms"].as_array().unwrap().clone()
}

fn of_kind(kind: &str) -> Vec<Value> {
    terms().into_iter().filter(|t| t["kind"] == kind).collect()
}

/// Mutation: lower `MEANING_FLOOR` below the highest noise score in the fixture -> this fails,
/// naming the term that would get a section of guesses.
#[test]
fn every_keyboard_mash_is_below_the_floor() {
    let noise = of_kind("noise");
    assert!(noise.len() >= 10, "the fixture lost its noise terms");
    for t in noise {
        let best = t["top"][0]["score"].as_f64().unwrap() as f32;
        assert!(
            best < MEANING_FLOOR,
            "{} {:?} scores {best} against {:?}, at or above the floor {MEANING_FLOOR}",
            t["lang"],
            t["term"],
            t["top"][0]["name"]
        );
    }
}

/// Mutation: raise `MEANING_FLOOR` above the lowest synonym's score -> this fails, naming the item
/// search by meaning would no longer find.
#[test]
fn every_synonym_still_reaches_its_item() {
    let synonyms = of_kind("synonym");
    assert!(synonyms.len() >= 10, "the fixture lost its synonym terms");
    for t in synonyms {
        let want = t["want_score"].as_f64().unwrap() as f32;
        assert!(
            want >= MEANING_FLOOR,
            "{} {:?} finds {:?} at {want}, under the floor {MEANING_FLOOR}",
            t["lang"],
            t["term"],
            t["want"]
        );
    }
}
