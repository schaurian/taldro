//! The calibration of `DUP_FLOOR` (#378). `#[ignore]`d -- it loads the real 467 MB model, which
//! lives in the image and on the build host, never in CI:
//!
//! ```bash
//! bash scripts/fetch-embedding-model.sh
//! cd api && TALDRO_CALIBRATION_MODEL_DIR=models/multilingual-e5-small \
//!   TALDRO_DUP_SCORES_OUT=tests/fixtures/duplicates_scores.json \
//!   cargo nextest run --test it -E 'test(/^duplicates_calibrate::/)' --run-ignored all --no-capture
//! ```
//!
//! Through the handler's own embedding path: every household item as `passage_text`, every probe
//! as `query: ` + `find::term` in three shapes that all reach the route -- `N` the typed name,
//! `NP` the name with its properties, `F` name, properties and description (find's shape) -- and,
//! for the re-entries (A, B) only, `P`: the `F` term embedded as a passage, measured and not
//! assumed. Each probe is scored against its own household; the 8 nearest, cosine, nearest first,
//! go through `decide_with` at every floor from 0.860 to 0.960, with the household's items as the
//! exact candidates (the name signal and the vetoes are the rule's, not the model's).
//!
//! Classes (the spec's table): A re-entry in the same words, B re-entry in other words -- right
//! when the target is among the matches; C a sibling -- any match is a hint, at most one in five
//! tolerated; D a different thing of the same kind and E a thing the household does not hold --
//! any match is wrong. `TALDRO_DUP_SCORES_OUT` writes the recorded nearest lists that
//! `duplicates_rule.rs` replays in CI without the model.

use std::collections::BTreeMap;

use serde::Deserialize;
use taldro::ai::embed::bert::{BertEmbedder, MODEL_ID};
use taldro::ai::embed::{Embedder, passage_text, query_text};
use taldro::ai::find::term;
use taldro::items::duplicates::{
    BARCODE_KEY, Candidate, DuplicateProbe, MEANING_NEIGHBOURS, SERIAL_KEY, decide_with, vetoed,
};
use uuid::Uuid;

#[derive(Deserialize)]
struct Fixture {
    model: String,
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
    description: String,
    properties: BTreeMap<String, String>,
    #[serde(rename = "box")]
    is_box: bool,
}

#[derive(Deserialize)]
struct Probe {
    household: String,
    class: String,
    lang: String,
    name: String,
    properties: BTreeMap<String, String>,
    description: String,
    target: Option<String>,
}

const SHAPES: [&str; 4] = ["N", "NP", "F", "P"];

/// Per probe index and shape: the nearest item keys and their cosines.
type Recorded = BTreeMap<String, BTreeMap<&'static str, Vec<(String, f32)>>>;
/// The same, as `duplicates_scores.json` holds it.
type Written = BTreeMap<String, BTreeMap<String, Vec<(String, f64)>>>;

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

fn load() -> Fixture {
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/tests/fixtures/duplicates_calibration.json"
    );
    serde_json::from_str(&std::fs::read_to_string(path).expect("the fixture")).expect("its shape")
}

fn candidates(h: &Household, base: u128) -> Vec<Candidate> {
    h.items
        .iter()
        .enumerate()
        .map(|(i, it)| Candidate {
            id: Uuid::from_u128(base + i as u128),
            name: it.name.clone(),
            properties: it.properties.clone(),
            tags: Vec::new(),
            is_box: it.is_box,
        })
        .collect()
}

/// The probe in one shape, as the rule sees it: `N` carries no properties and no description.
fn probe_in(p: &Probe, shape: &str) -> DuplicateProbe {
    DuplicateProbe {
        name: p.name.clone(),
        description: if shape == "F" || shape == "P" {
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
    }
}

fn fixture_is_sound(f: &Fixture) {
    assert_eq!(
        f.model, MODEL_ID,
        "the fixture names the model it was built for"
    );
    let count = |c: &str| f.probes.iter().filter(|p| p.class == c).count();
    for (c, n) in [("A", 30), ("B", 40), ("C", 30), ("D", 25), ("E", 25)] {
        assert!(count(c) >= n, "class {c}: {} < {n}", count(c));
    }
    assert!(f.probes.len() >= 150);
    let identifier = |p: &BTreeMap<String, String>| {
        p.keys().any(|k| {
            let k = k.trim().to_lowercase();
            k == SERIAL_KEY || k == BARCODE_KEY
        })
    };
    assert!(
        !f.probes.iter().any(|p| identifier(&p.properties)),
        "a probe carries an identifier"
    );
    assert!(
        !f.households
            .iter()
            .flat_map(|h| &h.items)
            .any(|i| identifier(&i.properties)),
        "an item carries an identifier"
    );
    for p in &f.probes {
        let h = f
            .households
            .iter()
            .find(|h| h.id == p.household)
            .expect("a fixture household");
        match (p.class.as_str(), &p.target) {
            ("A" | "B" | "C", Some(t)) => assert!(
                h.items.iter().any(|i| &i.key == t && !i.is_box),
                "{}: no item {t}",
                p.name
            ),
            ("D" | "E", None) => {}
            _ => panic!("{}: class {} with target {:?}", p.name, p.class, p.target),
        }
    }
}

#[test]
#[ignore = "loads the real 467 MB model: run by hand when recalibrating"]
fn floor() {
    let f = load();
    fixture_is_sound(&f);
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    let embedder = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads");

    // Per probe and shape: the nearest keys and their cosines, rounded as recorded.
    let mut recorded: Recorded = BTreeMap::new();
    let mut vectors: BTreeMap<&str, Vec<Vec<f32>>> = BTreeMap::new();
    for h in &f.households {
        let passages: Vec<String> = h
            .items
            .iter()
            .map(|i| passage_text(&i.name, &i.description, &[], &i.properties))
            .collect();
        vectors.insert(
            &h.id,
            embedder.embed_passages(&passages).expect("the passages"),
        );
    }
    for (n, p) in f.probes.iter().enumerate() {
        let h = f.households.iter().find(|h| h.id == p.household).unwrap();
        let rows = &vectors[h.id.as_str()];
        let mut per: BTreeMap<&str, Vec<(String, f32)>> = BTreeMap::new();
        for shape in SHAPES {
            if shape == "P" && !matches!(p.class.as_str(), "A" | "B") {
                continue;
            }
            let q = probe_in(p, shape);
            let words = term(&q.name, &q.description, &q.properties);
            let v = if shape == "P" {
                embedder
                    .embed_passages(&[format!("passage: {words}")])
                    .expect("the probe")
                    .remove(0)
            } else {
                embedder
                    .embed_query(&query_text(&words))
                    .expect("the probe")
            };
            let mut scored: Vec<(usize, f32)> = rows
                .iter()
                .enumerate()
                .map(|(j, r)| (j, cosine(r, &v)))
                .collect();
            scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
            per.insert(
                shape,
                scored
                    .into_iter()
                    .take(MEANING_NEIGHBOURS as usize)
                    .map(|(j, s)| (h.items[j].key.clone(), (s * 10_000.0).round() / 10_000.0))
                    .collect(),
            );
        }
        recorded.insert(n.to_string(), per);
    }
    if let Ok(out) = std::env::var("TALDRO_DUP_SCORES_OUT") {
        // Four decimals as written, not the f32's f64 expansion: the same f32 reads back.
        let four = |s: f32| (f64::from(s) * 10_000.0).round() / 10_000.0;
        let scores: Written = recorded
            .iter()
            .map(|(n, per)| {
                let per = per
                    .iter()
                    .map(|(shape, near)| {
                        let near = near.iter().map(|(k, s)| (k.clone(), four(*s))).collect();
                        (shape.to_string(), near)
                    })
                    .collect();
                (n.clone(), per)
            })
            .collect();
        let json = serde_json::json!({ "model": MODEL_ID, "scores": scores });
        std::fs::write(&out, serde_json::to_string(&json).unwrap() + "\n").expect("the scores");
        println!("wrote {out}");
    }
    table(&f, &recorded);
}

/// right / wrong / missed per class and shape, every floor; and which floors pass the spec.
fn table(f: &Fixture, recorded: &Recorded) {
    let cands: BTreeMap<&str, Vec<Candidate>> = f
        .households
        .iter()
        .enumerate()
        .map(|(k, h)| (h.id.as_str(), candidates(h, (k as u128 + 1) << 32)))
        .collect();
    let classes = ["A", "B", "C", "D", "E"];
    let total = |c: &str| f.probes.iter().filter(|p| p.class == c).count();
    let langs = |c: &str, l: &str| {
        f.probes
            .iter()
            .filter(|p| p.class == c && p.lang == l)
            .count()
    };
    println!(
        "model {MODEL_ID}; {} probes: {}",
        f.probes.len(),
        classes
            .map(|c| format!(
                "{c} {} (de {} en {})",
                total(c),
                langs(c, "de"),
                langs(c, "en")
            ))
            .join(", ")
    );
    // The highest unvetoed D/E meaning score per shape: the floor's headroom.
    let mut top_de: BTreeMap<&str, (f32, String)> = BTreeMap::new();
    for (n, p) in f.probes.iter().enumerate() {
        if !matches!(p.class.as_str(), "D" | "E") {
            continue;
        }
        let cs = &cands[p.household.as_str()];
        let h = f.households.iter().find(|h| h.id == p.household).unwrap();
        for (shape, near) in &recorded[&n.to_string()] {
            let q = probe_in(p, shape);
            for (key, s) in near {
                let c = &cs[h.items.iter().position(|i| &i.key == key).unwrap()];
                let e = top_de.entry(shape).or_insert((0.0, String::new()));
                if !vetoed(&q, c) && *s > e.0 {
                    *e = (*s, format!("{} -> {}", p.name, c.name));
                }
            }
        }
    }
    for (shape, (s, what)) in &top_de {
        println!("highest unvetoed D/E score, {shape}: {s:.4} ({what})");
    }
    let headroom = ["N", "NP", "F"]
        .iter()
        .map(|s| top_de.get(s).map_or(0.0, |t| t.0))
        .fold(0.0, f32::max);
    println!("floor  shape  A r/w/m     B r/w/m     C hinted  D wrong  E wrong");
    let mut verdicts = Vec::new();
    for step in 0..=20 {
        let floor = 0.86 + step as f32 * 0.005;
        let (mut ab, mut c_hint, mut c_n, mut de) = (0u32, 0u32, 0u32, 0u32);
        for shape in SHAPES {
            let mut t: BTreeMap<&str, [u32; 3]> = BTreeMap::new();
            for (n, p) in f.probes.iter().enumerate() {
                let Some(near) = recorded[&n.to_string()].get(shape) else {
                    continue;
                };
                let h = f.households.iter().find(|h| h.id == p.household).unwrap();
                let cs = &cands[p.household.as_str()];
                let meaning: Vec<(Candidate, f32)> = near
                    .iter()
                    .map(|(k, s)| {
                        (
                            cs[h.items.iter().position(|i| &i.key == k).unwrap()].clone(),
                            *s,
                        )
                    })
                    .collect();
                let d = decide_with(&probe_in(p, shape), cs, &meaning, Some(floor));
                let target = p
                    .target
                    .as_ref()
                    .map(|k| cs[h.items.iter().position(|i| &i.key == k).unwrap()].id);
                let cell = match p.class.as_str() {
                    "A" | "B" if d.iter().any(|m| Some(m.id) == target) => 0,
                    _ if d.is_empty() => 2,
                    _ => 1,
                };
                t.entry(p.class.as_str()).or_default()[cell] += 1;
            }
            let g = |c: &str| t.get(c).copied().unwrap_or_default();
            if shape != "P" {
                ab += g("A")[0] + g("B")[0];
                c_hint += g("C")[1];
                c_n += g("C")[1] + g("C")[2];
                de += g("D")[1] + g("E")[1];
            }
            let rwm = |c: &str| format!("{:>3}/{:>2}/{:>2}", g(c)[0], g(c)[1], g(c)[2]);
            println!(
                "{floor:.3}  {shape:<5}  {}  {}  {:>8}  {:>7}  {:>7}",
                rwm("A"),
                rwm("B"),
                g("C")[1],
                g("D")[1],
                g("E")[1]
            );
        }
        let pass = de == 0 && headroom <= floor - 0.005 + 1e-6 && c_hint * 5 <= c_n;
        println!(
            "{floor:.3}  N+NP+F: A+B caught {ab}, C hinted {c_hint}/{c_n}, D/E wrong {de}, headroom {:+.4} -> {}",
            floor - headroom,
            if pass { "PASS" } else { "fail" }
        );
        verdicts.push((floor, pass, ab));
    }
    let plateau: Vec<String> = verdicts
        .windows(3)
        .filter(|w| w.iter().all(|v| v.1))
        .map(|w| format!("{:.3} ({} caught)", w[1].0, w[1].2))
        .collect();
    println!("passing with both neighbours passing: {plateau:?}");
}
