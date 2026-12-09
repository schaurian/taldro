//! The measurement behind `api/tests/fixtures/search_calibration.json`, kept so
//! `search::MEANING_FLOOR` can be re-measured rather than re-argued.
//!
//! `#[ignore]`d: it loads the REAL model (the weights live in the container image and in a
//! developer's `api/models/`, never in CI). Run it after a model change or a change to
//! `passage_text` / `query_text`, each of which moves every number in the fixture:
//!
//! ```bash
//! SEARCH_CALIBRATION_OUT=api/tests/fixtures/search_calibration.json \
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^search_calibrate::/)' --run-ignored all
//! ```
//!
//! The corpora are the two demo inventories every new account can load
//! (`api/assets/demo/inventory.{en,de}.json`, 38 items each, with their tags and properties),
//! embedded through `passage_text` exactly as an item write embeds them. The terms are of three
//! kinds, and `search_floor.rs` asserts on the first two:
//!
//! - `noise`: keyboard mashes and made-up words. Their BEST score against the inventory must sit
//!   below the floor, so a search for one answers "No items match".
//! - `synonym`: a word the item does NOT contain, for a thing the inventory holds ("flashlight" for
//!   the head torch). The named item must clear the floor, or search by meaning has lost the one
//!   thing it exists for.
//! - `absent`: a real word for a thing the inventory does not hold ("piano"). Recorded and not
//!   asserted: the model puts some of these just above any floor that keeps the synonyms, and the
//!   fixture says so in numbers rather than a test pretending otherwise.

use std::collections::BTreeMap;

use serde_json::{Value, json};
use taldro::ai::embed::bert::{BertEmbedder, MODEL_ID};
use taldro::ai::embed::{Embedder, passage_text, query_text};

/// (language, kind, term, the item the term means -- empty for noise and absent).
pub const TERMS: &[(&str, &str, &str, &str)] = &[
    ("en", "noise", "xyzzyqq", ""),
    ("en", "noise", "asdfgh", ""),
    ("en", "noise", "qwertyuiop", ""),
    ("en", "noise", "blorptang", ""),
    ("en", "noise", "zzzz", ""),
    ("en", "noise", "kjhkjhkjh", ""),
    ("en", "noise", "fnord wibble", ""),
    ("en", "noise", "jjjjj", ""),
    ("en", "synonym", "flashlight", "Head torch"),
    ("en", "synonym", "earphones", "Headphones"),
    ("en", "synonym", "notebook computer", "Old laptop"),
    ("en", "synonym", "bicycle", "Bike pump"),
    ("en", "synonym", "plasters", "First aid kit"),
    ("en", "synonym", "ornaments", "Glass baubles"),
    ("en", "synonym", "fairy lights", "String lights"),
    ("en", "synonym", "battery pack", "Power bank"),
    ("en", "synonym", "plug converter", "Travel adapter"),
    ("en", "synonym", "spoons and forks", "Silver cutlery"),
    ("en", "synonym", "needle and thread", "Sewing kit"),
    ("en", "synonym", "power drill", "Cordless drill"),
    ("en", "synonym", "xmas", "Christmas decorations"),
    ("en", "synonym", "gas cooker", "Camping stove"),
    ("en", "absent", "piano", ""),
    ("en", "absent", "passport", ""),
    ("en", "absent", "banana", ""),
    ("de", "noise", "xyzzyqq", ""),
    ("de", "noise", "asdfgh", ""),
    ("de", "noise", "qwertzuiop", ""),
    ("de", "noise", "blorptang", ""),
    ("de", "noise", "kjhkjhkjh", ""),
    ("de", "synonym", "Taschenlampe", "Stirnlampe"),
    ("de", "synonym", "Ohrhörer", "Kopfhörer"),
    ("de", "synonym", "Notebook", "Alter Laptop"),
    ("de", "synonym", "Fahrrad", "Fahrradpumpe"),
    ("de", "synonym", "Pflaster", "Verbandskasten"),
    ("de", "synonym", "Bohrmaschine", "Akkuschrauber"),
    ("de", "synonym", "Weihnachten", "Weihnachtsdeko"),
    ("de", "synonym", "Löffel und Gabeln", "Silberbesteck"),
    ("de", "synonym", "Nadel und Faden", "Nähkörbchen"),
    // Phrases: what a person types when they do not know the item's name.
    ("en", "synonym", "something to make holes in a wall", "Cordless drill"),
    ("en", "synonym", "light for my head", "Head torch"),
    ("de", "synonym", "etwas zum Bohren", "Akkuschrauber"),
    // Held out: chosen after the first runs, so a rule fitted to the terms above is tested on these.
    ("en", "noise", "qqqqqqqqqqqq", ""),
    ("en", "noise", "lkjasdlkfj", ""),
    ("en", "noise", "zxcvbnm", ""),
    ("en", "noise", "hjkl hjkl", ""),
    ("en", "noise", "aaaaaa bbbbbb", ""),
    ("de", "noise", "yxcvbnm", ""),
    ("de", "noise", "ööööö", ""),
    ("de", "noise", "plimbo wuzz", ""),
    ("en", "absent", "giraffe", ""),
    ("en", "absent", "lawn mower", ""),
    ("de", "absent", "Rasenmäher", ""),
    ("en", "synonym", "headlamp", "Head torch"),
    ("en", "synonym", "laptop", "Old laptop"),
    ("en", "synonym", "tent", "Tent pegs"),
    ("en", "synonym", "screwdrivers", "Screwdriver set"),
    ("de", "synonym", "Laptop", "Alter Laptop"),
    ("de", "synonym", "Zelt", "Zeltheringe"),
    ("de", "absent", "Klavier", ""),
    ("de", "absent", "Reisepass", ""),
];

/// Every item of a demo inventory, as `(name, passage)`.
pub fn corpus(lang: &str) -> Vec<(String, String)> {
    let path = format!(
        "{}/assets/demo/inventory.{lang}.json",
        env!("CARGO_MANIFEST_DIR")
    );
    let doc: Value = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    let mut out = Vec::new();
    fn walk(nodes: &[Value], out: &mut Vec<(String, String)>) {
        for n in nodes {
            let name = n["name"].as_str().unwrap().to_owned();
            let description = n["description"].as_str().unwrap_or("");
            let tags: Vec<String> = n["tags"]
                .as_array()
                .map(|a| a.iter().map(|t| t.as_str().unwrap().to_owned()).collect())
                .unwrap_or_default();
            let properties: BTreeMap<String, String> = n["properties"]
                .as_object()
                .map(|o| {
                    o.iter()
                        .map(|(k, v)| (k.clone(), v.as_str().unwrap().to_owned()))
                        .collect()
                })
                .unwrap_or_default();
            out.push((
                name.clone(),
                passage_text(&name, description, &tags, &properties),
            ));
            if let Some(c) = n["children"].as_array() {
                walk(c, out);
            }
        }
    }
    walk(doc["items"].as_array().unwrap(), &mut out);
    out
}

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

#[test]
#[ignore = "needs the bundled model; run with --run-ignored all where api/models exists"]
fn measure_the_search_calibration() {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .unwrap_or_else(|_| "models/multilingual-e5-small".to_owned());
    let out = std::env::var("SEARCH_CALIBRATION_OUT")
        .expect("SEARCH_CALIBRATION_OUT: where to write the fixture");
    let e = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model");

    let mut rows = Vec::new();
    for lang in ["en", "de"] {
        let items = corpus(lang);
        let passages: Vec<String> = items.iter().map(|(_, p)| p.clone()).collect();
        let vecs = e.embed_passages(&passages).unwrap();
        for (l, kind, term, want) in TERMS.iter().filter(|t| t.0 == lang) {
            let _ = l;
            let q = e.embed_query(&query_text(term)).unwrap();
            let mut scored: Vec<(&str, f32)> = items
                .iter()
                .zip(&vecs)
                .map(|((name, _), v)| (name.as_str(), cosine(&q, v)))
                .collect();
            scored.sort_by(|a, b| b.1.total_cmp(&a.1));
            let target = scored.iter().find(|(n, _)| n == want).map(|(_, s)| *s);
            println!(
                "{lang} {kind:8} {term:20} best {:.4} ({}) target {:?}",
                scored[0].1, scored[0].0, target
            );
            rows.push(json!({
                "lang": lang,
                "kind": kind,
                "term": term,
                "want": want,
                "want_score": target.map(|s| (s * 10000.0).round() / 10000.0),
                "all": scored.iter().map(|(n, s)| json!({
                    "name": n, "score": (s * 10000.0).round() / 10000.0
                })).collect::<Vec<_>>(),
                "top": scored.iter().take(5).map(|(n, s)| json!({
                    "name": n, "score": (s * 10000.0).round() / 10000.0
                })).collect::<Vec<_>>(),
            }));
        }
    }
    let mut text = String::from("{\"model\":");
    text.push_str(&serde_json::to_string(MODEL_ID).unwrap());
    text.push_str(",\n \"terms\":[\n");
    let lines: Vec<String> = rows
        .iter()
        .map(|r| format!("  {}", serde_json::to_string(r).unwrap()))
        .collect();
    text.push_str(&lines.join(",\n"));
    text.push_str("]}\n");
    std::fs::write(&out, &text).expect("the fixture is written");
}
