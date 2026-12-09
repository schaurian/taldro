//! `search::MEANING_FLOOR` against the REAL model's numbers, recorded in
//! `api/tests/fixtures/search_calibration.json` by `search_calibrate.rs` (the only place the real
//! model runs; CI never loads it). Pure: no database, no model, no route.
//!
//! The floor is precision-first (see its doc): with this model a keyboard mash and a far synonym
//! overlap, so the fixture's synonyms split into the ones the floor keeps and the ones it gives up.
//! Both lists are written out here, so moving the floor in either direction fails a test that names
//! the term it changed.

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

fn best(t: &Value) -> f32 {
    t["top"][0]["score"].as_f64().unwrap() as f32
}

/// The synonyms whose item the floor keeps: what search by meaning still finds.
const KEPT: [&str; 7] = [
    "tent",
    "laptop",
    "Zelt",
    "screwdrivers",
    "gas cooker",
    "xmas",
    "Laptop",
];

/// **MUST-RUN mutation M-FLOOR-LOW.** A keyboard mash, and a word for something nobody owns, finds
/// NOTHING by meaning: its best item in the whole inventory is below the floor (review r1, P1 #3).
/// Mutation: `MEANING_FLOOR = 0.845` -> "qqqqqqqqqqqq" (0.850) clears it and this fails naming it.
#[test]
fn no_keyboard_mash_and_no_absent_thing_clears_the_floor() {
    let far: Vec<Value> = terms()
        .into_iter()
        .filter(|t| t["kind"] == "noise" || t["kind"] == "absent")
        .collect();
    assert!(far.len() >= 25, "the fixture lost its noise terms");
    for t in far {
        assert!(
            best(&t) < MEANING_FLOOR,
            "{} {} {:?} reaches {} ({:?}), at or above the floor {MEANING_FLOOR}",
            t["kind"],
            t["lang"],
            t["term"],
            best(&t),
            t["top"][0]["name"]
        );
    }
}

/// **MUST-RUN mutation M-FLOOR-HIGH.** The near synonyms still reach their item, and it is their
/// NEAREST item, so it is the first card of the section.
/// Mutation: `MEANING_FLOOR = 0.87` -> "gas cooker" (0.865) is lost and this fails naming it.
#[test]
fn the_near_synonyms_still_reach_their_item() {
    let all = terms();
    for term in KEPT {
        let t = all
            .iter()
            .find(|t| t["kind"] == "synonym" && t["term"] == term)
            .unwrap_or_else(|| panic!("{term} is not in the fixture"));
        let want = t["want_score"].as_f64().unwrap() as f32;
        assert!(
            want >= MEANING_FLOOR,
            "{term:?} finds {:?} at {want}, under the floor {MEANING_FLOOR}",
            t["want"]
        );
        assert_eq!(
            t["top"][0]["name"], t["want"],
            "{term:?}: the item is the nearest"
        );
    }
}

/// The trade, written down: every OTHER synonym is below the floor, so a lower floor that would
/// find them shows up here as a list to update, not as a silent change of what search shows.
#[test]
fn the_far_synonyms_are_the_known_price() {
    let given_up: Vec<String> = terms()
        .iter()
        .filter(|t| t["kind"] == "synonym")
        .filter(|t| !KEPT.contains(&t["term"].as_str().unwrap()))
        .filter(|t| t["want_score"].as_f64().unwrap() as f32 >= MEANING_FLOOR)
        .map(|t| t["term"].as_str().unwrap().to_owned())
        .collect();
    assert!(
        given_up.is_empty(),
        "these synonyms clear the floor but are not in KEPT: {given_up:?}"
    );
}
