//! Leave one out (#374, the evaluation set): every item's place is the person's final choice,
//! so hide each one, vote with the rest, and compare. `#[ignore]`d -- it loads the real 467 MB
//! model, which lives in the image and in `api/models/`, never in CI:
//!
//! ```bash
//! bash scripts/fetch-embedding-model.sh
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test placement_calibrate --run-ignored all --no-capture
//! ```
//!
//! German, like staging's smoke inventory; the English rows measure the one-language limit.

use std::collections::BTreeMap;

use taldro::ai::embed::bert::{BertEmbedder, MODEL_ID};
use taldro::ai::embed::{Embedder, passage_text, query_text};
use taldro::ai::find::{FindMatch, term};
use taldro::items::placement::{NEIGHBOURS, Neighbour, Vote, vote_with};
use uuid::Uuid;

const BOXES: &[(&str, &[&str])] = &[
    (
        "Kiste 12 – Videokabel",
        &[
            "HDMI-Kabel 2 m",
            "HDMI-Kabel 5 m",
            "DisplayPort-Kabel",
            "VGA-Kabel",
            "Mini-HDMI-Adapter",
            "USB-C-auf-HDMI-Adapter",
        ],
    ),
    (
        "Kiste 3 – Batterien",
        &[
            "AA-Batterien",
            "AAA-Batterien",
            "9-Volt-Block",
            "Knopfzellen CR2032",
            "Akku-Ladegerät",
        ],
    ),
    (
        "Werkzeugkoffer",
        &[
            "Hammer",
            "Schraubendreher-Satz",
            "Kombizange",
            "Maßband",
            "Wasserwaage",
            "Inbusschlüssel",
        ],
    ),
    (
        "Küchenschublade",
        &[
            "Dosenöffner",
            "Korkenzieher",
            "Schneebesen",
            "Kartoffelschäler",
            "Pfannenwender",
        ],
    ),
    (
        "Erste-Hilfe-Kasten",
        &[
            "Pflaster",
            "Mullbinde",
            "Desinfektionsspray",
            "Fieberthermometer",
            "Verbandschere",
        ],
    ),
    (
        "Weihnachtskiste",
        &[
            "Lichterkette",
            "Christbaumkugeln",
            "Weihnachtsstern",
            "Adventskerzen",
        ],
    ),
];
const LOOSE: &[&str] = &[
    "Staubsauger",
    "Bügeleisen",
    "Trittleiter",
    "Laserdrucker",
    "Wäscheständer",
];
const ENGLISH: &[(&str, &str)] = &[
    ("HDMI cable", "Kiste 12 – Videokabel"),
    ("AA batteries", "Kiste 3 – Batterien"),
    ("claw hammer", "Werkzeugkoffer"),
    ("can opener", "Küchenschublade"),
    ("sticking plasters", "Erste-Hilfe-Kasten"),
    ("fairy lights", "Weihnachtskiste"),
];

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

enum Judged {
    Right,
    Wrong,
    Abstained,
}

fn judge(v: Vote, truth: Option<Uuid>) -> Judged {
    match v {
        Vote::Nothing => Judged::Abstained,
        Vote::Box { id, .. } if Some(id) == truth => Judged::Right,
        Vote::Top { .. } if truth.is_none() => Judged::Right,
        _ => Judged::Wrong,
    }
}

#[test]
#[ignore = "loads the real 467 MB model: run by hand when recalibrating"]
fn leave_one_out() {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    let embedder = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads");
    let box_id = |i: usize| Uuid::from_u128(i as u128 + 1);

    let mut items: Vec<(&str, Option<Uuid>)> = Vec::new();
    for (i, (_, things)) in BOXES.iter().enumerate() {
        for t in things.iter() {
            items.push((*t, Some(box_id(i))));
        }
    }
    for t in LOOSE.iter() {
        items.push((*t, None));
    }
    let passages: Vec<String> = items
        .iter()
        .map(|(name, _)| passage_text(name, "", &[], &BTreeMap::new()))
        .collect();
    let vectors = embedder.embed_passages(&passages).expect("the passages");
    let query = |words: &str| {
        embedder
            .embed_query(&query_text(&term(words, "", &BTreeMap::new())))
            .expect("the query")
    };
    let neighbours = |q: &[f32], skip: Option<usize>| -> Vec<Neighbour> {
        let mut scored: Vec<(usize, f32)> = vectors
            .iter()
            .enumerate()
            .filter(|(j, _)| Some(*j) != skip)
            .map(|(j, v)| (j, cosine(v, q)))
            .collect();
        scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        scored
            .into_iter()
            .take(NEIGHBOURS as usize)
            .map(|(j, score)| Neighbour {
                score,
                parent: items[j].1,
            })
            .collect()
    };
    let german: Vec<(Vec<f32>, Option<Uuid>, usize)> = items
        .iter()
        .enumerate()
        .map(|(k, (name, truth))| (query(name), *truth, k))
        .collect();
    let english: Vec<(Vec<f32>, Option<Uuid>)> = ENGLISH
        .iter()
        .map(|(name, b)| {
            let i = BOXES
                .iter()
                .position(|(n, _)| n == b)
                .expect("a fixture box");
            (query(name), Some(box_id(i)))
        })
        .collect();

    println!(
        "model {MODEL_ID}; {} German items, {} English",
        german.len(),
        english.len()
    );
    println!("floor  de_right de_wrong de_none  en_right en_wrong en_none");
    for step in 0..=12 {
        let floor = 0.80 + step as f32 * 0.01;
        let mut de = [0u32; 3];
        for (q, truth, k) in &german {
            let v = vote_with(&neighbours(q, Some(*k)), FindMatch::Meaning, floor);
            de[match judge(v, *truth) {
                Judged::Right => 0,
                Judged::Wrong => 1,
                Judged::Abstained => 2,
            }] += 1;
        }
        let mut en = [0u32; 3];
        for (q, truth) in &english {
            let v = vote_with(&neighbours(q, None), FindMatch::Meaning, floor);
            en[match judge(v, *truth) {
                Judged::Right => 0,
                Judged::Wrong => 1,
                Judged::Abstained => 2,
            }] += 1;
        }
        println!(
            "{floor:.2}  {:>8} {:>8} {:>7}  {:>8} {:>8} {:>7}",
            de[0], de[1], de[2], en[0], en[1], en[2]
        );
    }
}
