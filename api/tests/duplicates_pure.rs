//! Duplicate detection's pure rule (#378): signals, vetoes, the offer to add, the order. No
//! database, no model.

use std::collections::BTreeMap;

use taldro::items::duplicates::{
    Candidate, Decided, DuplicateProbe, DuplicateSignal, MAX_MATCHES, decide_with,
    normalise_barcode,
};
use uuid::Uuid;

const FLOOR: Option<f32> = Some(0.91);

fn props(kv: &[(&str, &str)]) -> BTreeMap<String, String> {
    kv.iter()
        .map(|(k, v)| (k.to_string(), v.to_string()))
        .collect()
}

fn cand(n: u128, name: &str, p: &[(&str, &str)], tags: &[&str], is_box: bool) -> Candidate {
    Candidate {
        id: Uuid::from_u128(n),
        name: name.to_owned(),
        properties: props(p),
        tags: tags.iter().map(|t| t.to_string()).collect(),
        is_box,
    }
}

fn probe(name: &str, p: &[(&str, &str)], tags: &[&str]) -> DuplicateProbe {
    DuplicateProbe {
        name: name.to_owned(),
        description: String::new(),
        properties: props(p),
        tags: tags.iter().map(|t| t.to_string()).collect(),
    }
}

fn signals(d: &[Decided]) -> Vec<DuplicateSignal> {
    d.iter().map(|d| d.signal).collect()
}

/// Exact candidates only.
fn exact(p: &DuplicateProbe, c: &Candidate) -> Vec<Decided> {
    decide_with(p, std::slice::from_ref(c), &[], FLOOR)
}

#[test]
fn tag_is_certain_even_on_a_box() {
    let d = exact(
        &probe("Kiste", &[], &["T-1"]),
        &cand(1, "Kabelkiste", &[], &["T-1"], true),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Tag]);
    assert!(!d[0].add_offer);
}

#[test]
fn serial_matches_through_dashes_and_case() {
    let d = exact(
        &probe("Router", &[("serial", "SN-12/34.a")], &[]),
        &cand(1, "Fritzbox", &[("serial", "sn1234A")], &[], false),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Serial]);
    assert!(!d[0].add_offer);
}

#[test]
fn a_upc_a_is_its_ean_13() {
    let d = exact(
        &probe("Cola", &[("barcode", "036000291452")], &[]),
        &cand(1, "Getränk", &[], &["0036000291452"], false),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Barcode]);
    assert!(d[0].add_offer);
    assert_eq!(normalise_barcode("1234567"), None);
    assert_eq!(normalise_barcode("12345678901234x"), None);
}

#[test]
fn name_matches_case_and_whitespace_folded() {
    let d = exact(
        &probe("  HDMI-kabel   2 m", &[], &[]),
        &cand(1, "HDMI-Kabel 2 m", &[], &[], false),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Name]);
    assert!(d[0].add_offer);
}

#[test]
fn a_disagreeing_property_vetoes_name_and_meaning() {
    let p = probe("HDMI-Kabel", &[("length", "2 m")], &[]);
    let other = cand(1, "HDMI-Kabel", &[("length", "5 m")], &[], false);
    assert_eq!(
        decide_with(
            &p,
            std::slice::from_ref(&other),
            &[(other.clone(), 0.99)],
            FLOOR
        ),
        []
    );
    let same = cand(1, "HDMI-Kabel", &[("length", "2 M")], &[], false);
    assert_eq!(signals(&exact(&p, &same)), [DuplicateSignal::Name]);
    let bare = cand(1, "HDMI-Kabel", &[], &[], false);
    assert_eq!(signals(&exact(&p, &bare)), [DuplicateSignal::Name]);
}

#[test]
fn a_box_matches_only_exactly() {
    let p = probe("Kabel", &[], &[]);
    let b = cand(1, "Kabel", &[], &[], true);
    assert_eq!(
        decide_with(&p, std::slice::from_ref(&b), &[(b.clone(), 0.99)], FLOOR),
        []
    );
}

#[test]
fn a_serial_on_either_side_offers_no_add() {
    let d = exact(
        &probe("Akku", &[("barcode", "4006381333931")], &[]),
        &cand(
            1,
            "Akku",
            &[("barcode", "4006381333931"), ("serial", "X1")],
            &[],
            false,
        ),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Barcode]);
    assert!(!d[0].add_offer, "the candidate's serial");
    let d = exact(
        &probe("Akku", &[("serial", "X2")], &[]),
        &cand(1, "Akku", &[], &[], false),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Name]);
    assert!(!d[0].add_offer, "the probe's serial");
}

#[test]
fn a_tag_match_offers_no_add() {
    let d = exact(
        &probe("Akku", &[], &["A-7"]),
        &cand(1, "Akku", &[], &["A-7"], false),
    );
    assert_eq!(signals(&d), [DuplicateSignal::Tag]);
    assert!(!d[0].add_offer);
}

#[test]
fn two_serials_are_two_things() {
    let d = exact(
        &probe("Akku", &[("serial", "X1")], &[]),
        &cand(1, "Akku", &[("serial", "X2")], &[], false),
    );
    assert_eq!(d, []);
}

#[test]
fn below_the_floor_is_nothing_and_none_ships_nothing() {
    let p = probe("Bohrer", &[], &[]);
    let c = cand(1, "Bohrmaschine", &[], &[], false);
    assert_eq!(decide_with(&p, &[], &[(c.clone(), 0.90)], Some(0.91)), []);
    assert_eq!(
        signals(&decide_with(&p, &[], &[(c.clone(), 0.91)], Some(0.91))),
        [DuplicateSignal::Meaning]
    );
    assert_eq!(decide_with(&p, &[], &[(c, 0.999)], None), []);
}

#[test]
fn strongest_first_and_three_at_most() {
    let p = probe(
        "Akku",
        &[("serial", "S1"), ("barcode", "4006381333931")],
        &["T-1"],
    );
    let by_meaning = cand(1, "Batterie", &[], &[], false);
    let by_name = cand(2, "Akku", &[], &[], false);
    let by_barcode = cand(3, "Zelle", &[], &["4006381333931"], false);
    let by_serial = cand(4, "Block", &[("serial", "S1")], &[], false);
    let by_tag = cand(5, "Pack", &[], &["T-1"], false);
    let exact = [by_name, by_barcode, by_serial, by_tag];
    let d = decide_with(&p, &exact, &[(by_meaning, 0.99)], FLOOR);
    assert_eq!(MAX_MATCHES, 3);
    assert_eq!(
        signals(&d),
        [
            DuplicateSignal::Tag,
            DuplicateSignal::Serial,
            DuplicateSignal::Barcode
        ]
    );
}

#[test]
fn one_candidate_once() {
    let p = probe("Akku", &[], &[]);
    let c = cand(1, "Akku", &[], &[], false);
    let d = decide_with(&p, std::slice::from_ref(&c), &[(c.clone(), 0.99)], FLOOR);
    assert_eq!(d.len(), 1);
    assert_eq!(d[0].signal, DuplicateSignal::Name);
    assert_eq!(d[0].score, 1.0);
}
