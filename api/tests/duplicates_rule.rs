//! The duplicate rule over the RECORDED calibration scores (#378): no model, no database, in CI.
//! `duplicates_calibrate.rs` measured them with the real model and wrote
//! `fixtures/duplicates_scores.json`; here every probe, in the three shapes that reach the route
//! (`N`, `NP`, `F`), goes through `decide` -- the shipped `DUP_FLOOR` -- so a moved floor or a
//! removed veto turns red without the 467 MB model.

use std::collections::BTreeMap;

use serde::Deserialize;
use taldro::items::duplicates::{Candidate, Decided, DuplicateProbe, decide};
use uuid::Uuid;

/// Re-entries in other words the chosen floor catches over `N`, `NP` and `F` together (the
/// calibration table in `DUP_FLOOR`'s comment). A floor that catches fewer is a regression.
const RECORDED_B_CAUGHT: usize = 28;

#[derive(Deserialize)]
struct Fixture {
    households: Vec<Household>,
    probes: Vec<Probe>,
}

#[derive(Deserialize)]
struct Household {
    id: String,
    items: Vec<Item>,
}

#[derive(Deserialize)]
struct Item {
    key: String,
    name: String,
    properties: BTreeMap<String, String>,
    #[serde(rename = "box")]
    is_box: bool,
}

#[derive(Deserialize)]
struct Probe {
    household: String,
    class: String,
    name: String,
    properties: BTreeMap<String, String>,
    description: String,
    target: Option<String>,
}

#[derive(Deserialize)]
struct Scores {
    scores: BTreeMap<String, BTreeMap<String, Vec<(String, f32)>>>,
}

struct Outcome<'a> {
    probe: &'a Probe,
    shape: &'static str,
    target: Option<Uuid>,
    matches: Vec<Decided>,
}

fn read<T: for<'de> Deserialize<'de>>(name: &str) -> T {
    let path = format!("{}/tests/fixtures/{name}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).expect(&path)).expect("its shape")
}

/// Every probe in every shape that reaches the route, decided at the shipped floor.
fn decided<'a>(f: &'a Fixture, s: &Scores) -> Vec<Outcome<'a>> {
    let mut out = Vec::new();
    for (k, h) in f.households.iter().enumerate() {
        let cands: Vec<Candidate> = h
            .items
            .iter()
            .enumerate()
            .map(|(i, it)| Candidate {
                id: Uuid::from_u128(((k as u128 + 1) << 32) + i as u128),
                name: it.name.clone(),
                properties: it.properties.clone(),
                tags: Vec::new(),
                is_box: it.is_box,
            })
            .collect();
        let of = |key: &str| {
            &cands[h
                .items
                .iter()
                .position(|i| i.key == key)
                .expect("a fixture key")]
        };
        for (n, p) in f
            .probes
            .iter()
            .enumerate()
            .filter(|(_, p)| p.household == h.id)
        {
            let recorded = &s.scores[&n.to_string()];
            for shape in ["N", "NP", "F"] {
                let probe = DuplicateProbe {
                    name: p.name.clone(),
                    description: if shape == "F" {
                        p.description.clone()
                    } else {
                        String::new()
                    },
                    properties: if shape == "N" {
                        BTreeMap::new()
                    } else {
                        p.properties.clone()
                    },
                    tags: Vec::new(),
                };
                let meaning: Vec<(Candidate, f32)> = recorded[shape]
                    .iter()
                    .map(|(key, sc)| (of(key).clone(), *sc))
                    .collect();
                out.push(Outcome {
                    probe: p,
                    shape,
                    target: p.target.as_deref().map(|t| of(t).id),
                    matches: decide(&probe, &cands, &meaning),
                });
            }
        }
    }
    out
}

fn load() -> (Fixture, Scores) {
    (
        read("duplicates_calibration.json"),
        read("duplicates_scores.json"),
    )
}

#[test]
fn no_hint_for_a_different_or_absent_thing() {
    let (f, s) = load();
    let wrong: Vec<String> = decided(&f, &s)
        .iter()
        .filter(|o| matches!(o.probe.class.as_str(), "D" | "E") && !o.matches.is_empty())
        .map(|o| {
            format!(
                "{} ({}, {}): {:?}",
                o.probe.name, o.probe.class, o.shape, o.matches
            )
        })
        .collect();
    assert!(
        wrong.is_empty(),
        "hinted at a different or absent thing: {wrong:#?}"
    );
}

#[test]
fn siblings_hinted_at_most_one_in_five() {
    let (f, s) = load();
    let all = decided(&f, &s);
    let siblings: Vec<&Outcome> = all.iter().filter(|o| o.probe.class == "C").collect();
    let hinted = siblings.iter().filter(|o| !o.matches.is_empty()).count();
    assert!(!siblings.is_empty());
    assert!(
        hinted * 5 <= siblings.len(),
        "{hinted} of {} siblings hinted",
        siblings.len()
    );
}

#[test]
fn every_same_words_reentry_is_hinted() {
    let (f, s) = load();
    let missed: Vec<&str> = decided(&f, &s)
        .iter()
        .filter(|o| o.probe.class == "A" && o.shape == "N")
        .filter(|o| !o.matches.iter().any(|m| Some(m.id) == o.target))
        .map(|o| o.probe.name.as_str())
        .collect();
    assert!(missed.is_empty(), "same words, no hint: {missed:?}");
}

#[test]
fn other_words_reentries_caught() {
    let (f, s) = load();
    let caught = decided(&f, &s)
        .iter()
        .filter(|o| o.probe.class == "B")
        .filter(|o| o.matches.iter().any(|m| Some(m.id) == o.target))
        .count();
    assert!(
        caught >= RECORDED_B_CAUGHT,
        "{caught} < {RECORDED_B_CAUGHT}"
    );
}
