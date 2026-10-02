//! The calibration of `NEIGHBOUR_FLOOR` and `NEIGHBOUR_MARGIN` (#374). `#[ignore]`d -- it loads
//! the real 467 MB model, which lives in the image and on the build host, never in CI:
//!
//! ```bash
//! bash scripts/fetch-embedding-model.sh
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^placement_calibrate::/)' --run-ignored all --no-capture
//! ```
//!
//! Two kinds of probe, both through the handler's own embedding path (`query: ` + `find::term` for
//! the probe, `passage_text` for the rows, cosine, nearest first, boxes taking a neighbour slot and
//! not voting, as `places` has it):
//!
//! - **leave one out**: every item's place is the person's final choice, so hide it, vote with the
//!   rest, and compare (the owner's evaluation set, 2026-09-23);
//! - **typed**: a short name as a person types it, for a thing the inventory does not hold yet, with
//!   the box it belongs in -- or `NONE` for a thing that belongs in none of them, where any answer
//!   but abstaining is wrong.
//!
//! The first calibration had only the first kind, over a household of near duplicates ("HDMI-Kabel
//! 2 m" beside "HDMI-Kabel 5 m"), and its floor never answered a typed name (staging, 2026-09-28).
//! German, like staging's inventories; the English rows measure the one-language limit.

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

/// A household: its boxes and what is in them, the loose things, and typed probes with the box
/// each belongs in (`NONE`: none of them).
struct Household {
    name: &'static str,
    boxes: Vec<(&'static str, Vec<&'static str>)>,
    loose: Vec<&'static str>,
    typed: Vec<(&'static str, &'static str)>,
}

fn households() -> Vec<Household> {
    vec![
        Household {
            name: "six",
            boxes: BOXES.iter().map(|(b, t)| (*b, t.to_vec())).collect(),
            loose: LOOSE.to_vec(),
            typed: vec![
                ("HDMI Kabel", "Kiste 12 – Videokabel"),
                ("Scart-Kabel", "Kiste 12 – Videokabel"),
                ("Monitorkabel", "Kiste 12 – Videokabel"),
                ("Batterie", "Kiste 3 – Batterien"),
                ("Mignon-Akkus", "Kiste 3 – Batterien"),
                ("Lithium-Batterie", "Kiste 3 – Batterien"),
                ("Säge", "Werkzeugkoffer"),
                ("Schraubenschlüssel", "Werkzeugkoffer"),
                ("Zollstock", "Werkzeugkoffer"),
                ("Zange", "Werkzeugkoffer"),
                ("Nudelholz", "Küchenschublade"),
                ("Kochlöffel", "Küchenschublade"),
                ("Flaschenöffner", "Küchenschublade"),
                ("Reibe", "Küchenschublade"),
                ("Verband", "Erste-Hilfe-Kasten"),
                ("Schmerztabletten", "Erste-Hilfe-Kasten"),
                ("Pinzette", "Erste-Hilfe-Kasten"),
                ("Christbaumständer", "Weihnachtskiste"),
                ("Lametta", "Weihnachtskiste"),
                ("Weihnachtskugeln", "Weihnachtskiste"),
                ("Teddybär", "NONE"),
                ("Fahrradhelm", "NONE"),
                ("Kopfkissen", "NONE"),
                ("Gitarre", "NONE"),
                ("Blumenvase", "NONE"),
                ("Reisepass", "NONE"),
            ],
        },
        // The inventory staging answered `newest` for, 2026-09-28.
        Household {
            name: "two",
            boxes: vec![
                (
                    "Küchenschrank",
                    vec!["Kochtopf", "Bratpfanne", "Schneebesen"],
                ),
                ("Werkzeugkiste", vec!["Hammer", "Zange", "Schraubendreher"]),
            ],
            loose: vec![],
            typed: vec![
                ("Suppentopf", "Küchenschrank"),
                ("Topf", "Küchenschrank"),
                ("Pfanne", "Küchenschrank"),
                ("Sieb", "Küchenschrank"),
                ("Kochlöffel", "Küchenschrank"),
                ("Wasserpumpenzange", "Werkzeugkiste"),
                ("Schraubenschlüssel", "Werkzeugkiste"),
                ("Säge", "Werkzeugkiste"),
                ("Kreuzschraubendreher", "Werkzeugkiste"),
                ("Teddybär", "NONE"),
                ("Fahrradhelm", "NONE"),
                ("Reisepass", "NONE"),
            ],
        },
        // Near duplicates, as staging's smoke inventory has them ("Bohrmaschine 2").
        Household {
            name: "shelf",
            boxes: vec![
                (
                    "Regal B",
                    vec!["Bohrmaschine", "Akkuschrauber", "Stichsäge"],
                ),
                ("Kleiderschrank", vec!["Winterjacke", "Schal", "Handschuhe"]),
                ("Vorratsschrank", vec!["Mehl", "Zucker", "Nudeln"]),
            ],
            loose: vec!["Staubsauger"],
            typed: vec![
                ("Bohrmaschine 2", "Regal B"),
                ("Akkuschrauber 2", "Regal B"),
                ("Winterjacke 2", "Kleiderschrank"),
                ("Mütze", "Kleiderschrank"),
                ("Reis", "Vorratsschrank"),
                ("Bohrer", "Regal B"),
                ("Teddybär", "NONE"),
                ("Gitarre", "NONE"),
            ],
        },
    ]
}

/// Where a row votes: its box, the top level, or not at all (it is a box).
#[derive(Clone, Copy, PartialEq)]
enum Place {
    In(Uuid),
    Top,
    IsABox,
}

/// One probe's neighbour list, the truth, and which set it belongs to.
struct Probe {
    set: String,
    neighbours: Vec<Neighbour>,
    /// `None`: it belongs in none of these places, and only abstaining is right.
    truth: Option<Option<Uuid>>,
}

/// The rule #412 shipped: two likes at or above 0.85, the most cosine weight, more than half.
fn old_rule(ns: &[Neighbour]) -> Vote {
    let kept: Vec<&Neighbour> = ns.iter().filter(|n| n.score >= 0.85).collect();
    let total: f32 = kept.iter().map(|n| n.score).sum();
    let mut tally: Vec<(Option<Uuid>, f32, u32)> = Vec::new();
    for n in &kept {
        match tally.iter_mut().find(|(p, _, _)| *p == n.parent) {
            Some(t) => {
                t.1 += n.score;
                t.2 += 1;
            }
            None => tally.push((n.parent, n.score, 1)),
        }
    }
    let Some(mut best) = tally.first().copied() else {
        return Vote::Nothing;
    };
    for t in &tally[1..] {
        if t.1 > best.1 {
            best = *t;
        }
    }
    if best.2 < 2 || best.1 <= total * 0.5 {
        return Vote::Nothing;
    }
    match best.0 {
        Some(id) => Vote::Box {
            id,
            likes: best.2,
            of: kept.len() as u32,
        },
        None => Vote::Top {
            likes: best.2,
            of: kept.len() as u32,
        },
    }
}

/// 0 right, 1 wrong, 2 abstained.
fn judge(v: Vote, truth: Option<Option<Uuid>>) -> usize {
    match (v, truth) {
        (Vote::Nothing, _) => 2,
        (_, None) => 1,
        (Vote::Box { id, .. }, Some(t)) if Some(id) == t => 0,
        (Vote::Top { .. }, Some(None)) => 0,
        _ => 1,
    }
}

fn probes(embedder: &BertEmbedder) -> Vec<Probe> {
    let mut out = Vec::new();
    let mut next = 0u128;
    for h in households() {
        let mut rows: Vec<(&str, Place)> = Vec::new();
        let mut ids: BTreeMap<&str, Uuid> = BTreeMap::new();
        for (b, things) in &h.boxes {
            next += 1;
            let id = Uuid::from_u128(next);
            ids.insert(*b, id);
            rows.push((*b, Place::IsABox));
            for t in things {
                rows.push((*t, Place::In(id)));
            }
        }
        for t in &h.loose {
            rows.push((*t, Place::Top));
        }
        let passages: Vec<String> = rows
            .iter()
            .map(|(name, _)| passage_text(name, "", &[], &BTreeMap::new()))
            .collect();
        let vectors = embedder.embed_passages(&passages).expect("the passages");
        let near = |name: &str, skip: Option<usize>| -> Vec<Neighbour> {
            let q = embedder
                .embed_query(&query_text(&term(name, "", &BTreeMap::new())))
                .expect("the probe");
            let mut scored: Vec<(usize, f32)> = vectors
                .iter()
                .enumerate()
                .filter(|(j, _)| Some(*j) != skip)
                .map(|(j, v)| (j, cosine(v, &q)))
                .collect();
            scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
            // The database's 8 nearest, THEN the boxes dropped: a box takes a slot.
            scored
                .into_iter()
                .take(NEIGHBOURS as usize)
                .filter_map(|(j, score)| match rows[j].1 {
                    Place::In(id) => Some(Neighbour {
                        score,
                        parent: Some(id),
                    }),
                    Place::Top => Some(Neighbour {
                        score,
                        parent: None,
                    }),
                    Place::IsABox => None,
                })
                .collect()
        };
        for (k, (name, place)) in rows.iter().enumerate() {
            let truth = match place {
                Place::In(id) => Some(*id),
                Place::Top => None,
                Place::IsABox => continue,
            };
            out.push(Probe {
                set: format!("{} left out", h.name),
                neighbours: near(name, Some(k)),
                truth: Some(truth),
            });
        }
        for (name, b) in &h.typed {
            let truth = if *b == "NONE" {
                None
            } else {
                Some(Some(*ids.get(b).expect("a fixture box")))
            };
            out.push(Probe {
                set: format!("{} typed", h.name),
                neighbours: near(name, None),
                truth,
            });
        }
        if h.name == "six" {
            for (name, b) in ENGLISH {
                out.push(Probe {
                    set: "English".to_owned(),
                    neighbours: near(name, None),
                    truth: Some(Some(ids[b])),
                });
            }
        }
    }
    out
}

fn tally(probes: &[Probe], rule: impl Fn(&[Neighbour]) -> Vote) -> BTreeMap<String, [u32; 3]> {
    let mut t: BTreeMap<String, [u32; 3]> = BTreeMap::new();
    for p in probes {
        t.entry(p.set.clone()).or_default()[judge(rule(&p.neighbours), p.truth)] += 1;
    }
    t
}

fn row(label: &str, t: &BTreeMap<String, [u32; 3]>) {
    let mut german = [0u32; 3];
    let mut cells = Vec::new();
    for (set, c) in t {
        if set != "English" {
            for i in 0..3 {
                german[i] += c[i];
            }
        }
        cells.push(format!("{set} {}/{}/{}", c[0], c[1], c[2]));
    }
    println!(
        "{label}  {:>3} {:>3} {:>3}   {}",
        german[0],
        german[1],
        german[2],
        cells.join("  ")
    );
}

#[test]
#[ignore = "loads the real 467 MB model: run by hand when recalibrating"]
fn floor_and_margin() {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    let embedder = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads");
    let probes = probes(&embedder);
    let german = probes.iter().filter(|p| p.set != "English").count();
    println!(
        "model {MODEL_ID}; {german} German probes, {} English; right/wrong/none",
        probes.len() - german
    );
    println!("floor  margin  right wrong none (German)   per set");
    for f in 0..=8 {
        let floor = 0.84 + f as f32 * 0.005;
        for m in [0.0f32, 0.005, 0.01, 0.015, 0.02, 0.03] {
            let t = tally(&probes, |ns| vote_with(ns, FindMatch::Meaning, floor, m));
            row(&format!("{floor:.3}  {m:.3} "), &t);
        }
    }
    row("old rule (2 likes >= 0.85)", &tally(&probes, old_rule));
}
