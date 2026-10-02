//! The measurement behind `api/tests/fixtures/find_calibration.json`, kept so the five numbers in
//! `ai::find` can be re-measured rather than re-argued.
//!
//! `#[ignore]`d, and it is the only test in this crate that loads the REAL model: 467 MB of
//! weights that live in the container image and in a developer's `api/models/`, never in CI. Run
//! it after a model change, a change to `query_of`, or a change to `passage_text`, each of which
//! moves every number in the fixture and therefore the thresholds that were chosen from them:
//!
//! ```bash
//! FIND_CALIBRATION_OUT=api/tests/fixtures/find_calibration.json \
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^find_calibrate::/)' --run-ignored all
//! ```
//!
//! **With alternative names (#342's follow-up).** `FIND_CALIBRATION_ALTERNATIVES` names a JSON
//! object mapping each case's `q` to the names a REAL provider gave for it -- the second fixture,
//! `find_calibration_alternatives.json`, is this file run that way. Every alternative becomes a
//! term of its own (`find::terms_of`) and each item keeps its BEST score across the terms, which
//! is exactly what `find::search` does at runtime. `FIND_CALIBRATION_ALTERNATIVE_SHAPE` decides
//! how an alternative becomes a term and exists so the choice can be re-measured rather than
//! re-argued: `term` (the default, and what ships -- `query_named`, the drafted term with its
//! first word swapped) or `bare` (the alternative name on its own).
//!
//! ```bash
//! FIND_CALIBRATION_OUT=api/tests/fixtures/find_calibration_alternatives.json \
//! FIND_CALIBRATION_ALTERNATIVES=/path/to/alternatives.json \
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^find_calibrate::/)' --run-ignored all
//! ```
//!
//! The 17 passages are staging's smoke inventory `Haushalt (AI slice 2 smoke)`
//! (`01a0bb07-9bbe-7683-a56c-059543267492`) as `GET /inventories/{inv}/items?limit=100` returns
//! it: German names and descriptions, no properties, no tags, no photographs. The 35 terms are
//! `query_of` over drafts a provider could plausibly return for a photograph -- 24 of things the
//! inventory HOLDS (12 subjects in German and English, one of them a container and one of them a
//! brand-less drill), 8 of things it does NOT (a coffee machine, a bicycle helmet, a banana, a
//! running shoe, an acoustic guitar) and 3 deliberately ambiguous ones. The descriptions are
//! written the way a model describes a photograph and are deliberately NOT the inventory's own
//! sentences: copying those would measure string equality and call it retrieval.
//!
//! **The same-prefix inventory (2026-09-28).** `FIND_CALIBRATION_INVENTORY=e2e` measures a second
//! inventory instead: the one the end-to-end flows leave behind, where EVERY item's name starts with
//! `e2e` (`app/e2e/seed.sh` and the flows' own items) and no name says what a thing is. Every case is a
//! photograph of something it does not hold, and each is measured three ways, one row each:
//! `<q>` is the drafted term alone; `<q>+prefix` adds the alternatives the way a provider asked for
//! "the name this inventory would use" answers them (`e2e TV` first, then plain names); `<q>+plain` is
//! the same list with the inventory's prefix taken off. It is `find_calibration_e2e.json`:
//!
//! ```bash
//! FIND_CALIBRATION_INVENTORY=e2e \
//! FIND_CALIBRATION_OUT=api/tests/fixtures/find_calibration_e2e.json \
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^find_calibrate::/)' --run-ignored all
//! ```
//!
//! The score is the cosine similarity of two L2-normalised vectors, which is exactly what
//! pgvector's `1 - (text_vec <=> $2::text::vector)` returns for the same pair -- so the numbers in
//! the fixture are the numbers `retrieve::meaning_scored` would hand `decide`.

use std::collections::BTreeMap;

use taldro::ai::draft::AiDraft;
use taldro::ai::embed::bert::{BertEmbedder, MODEL_ID};
use taldro::ai::embed::{Embedder, passage_text, query_text};
use taldro::ai::find::{normalise_alternatives, query_of, terms_of};

/// The inventory, name and description, exactly as the API returns it.
const ITEMS: &[(&str, &str)] = &[
    ("Garage", "Die Garage neben dem Haus."),
    ("Regal B", "Das zweite Regal links, Werkzeug."),
    ("Werkbank", "Werkbank an der Rueckwand."),
    ("Keller", "Der Keller unter dem Haus."),
    ("Regal A", "Vorratsregal im Keller."),
    ("Buero", "Arbeitszimmer im ersten Stock."),
    (
        "Bohrmaschine",
        "Bosch Akku-Bohrmaschine, 18 V, im blauen Koffer.",
    ),
    ("Akkuschrauber", "Kleiner Akkuschrauber mit Bitsatz."),
    ("Handsaege", "Fuchsschwanz, 500 mm."),
    (
        "Schraubenbox",
        "Sortimentskasten mit Schrauben und Duebeln.",
    ),
    ("Gluehbirnen E27", "LED, warmweiss, 9 W."),
    ("Kerzen", "Haushaltskerzen, weiss."),
    ("Einweckglaeser", "1 Liter, mit Gummiringen."),
    ("Aktenordner", "Breite Ordner, schwarz."),
    ("Drucker", "Brother Laserdrucker, schwarzweiss."),
    ("Leiter", "Aluleiter, 3 Stufen."),
    ("Taschenlampe", "LED-Taschenlampe, rot."),
];

/// One plausible draft, and what the photograph was of.
struct Case {
    /// The fixture's row id. `<subject>-<language>`; `none-*` is a thing this inventory does not
    /// hold and `ambiguous-*` is one that could honestly be two of them.
    q: &'static str,
    /// The item the photograph was of, `(none)` or `(ambiguous)`.
    truth: &'static str,
    name: &'static str,
    description: &'static str,
    properties: &'static [(&'static str, &'static str)],
}

const CASES: &[Case] = &[
    // --- 24 photographs of things this inventory holds: 12 subjects, German and English ---
    Case {
        q: "drill-de",
        truth: "Bohrmaschine",
        name: "Akku-Bohrmaschine",
        description: "Blaue Akku-Bohrmaschine mit Schnellspannfutter, liegt im Koffer.",
        properties: &[("brand", "Bosch"), ("farbe", "blau"), ("spannung", "18 V")],
    },
    // The brand-less drill: a photograph in which no name plate is readable.
    Case {
        q: "drill-nobrand-en",
        truth: "Bohrmaschine",
        name: "Cordless drill",
        description: "A blue cordless drill with a keyless chuck, in a carrying case.",
        properties: &[("colour", "blue"), ("voltage", "18 V")],
    },
    Case {
        q: "screwdriver-de",
        truth: "Akkuschrauber",
        name: "Akkuschrauber",
        description: "Kleiner kabelloser Schrauber mit einem Satz Bits.",
        properties: &[("brand", "Bosch"), ("farbe", "gruen")],
    },
    Case {
        q: "screwdriver-en",
        truth: "Akkuschrauber",
        name: "Cordless screwdriver",
        description: "A small cordless screwdriver with a set of bits.",
        properties: &[("brand", "Bosch"), ("colour", "green")],
    },
    Case {
        q: "saw-de",
        truth: "Handsaege",
        name: "Handsaege",
        description: "Fuchsschwanz mit Holzgriff, etwa einen halben Meter lang.",
        properties: &[("brand", "Stanley"), ("laenge", "500 mm")],
    },
    Case {
        q: "saw-en",
        truth: "Handsaege",
        name: "Hand saw",
        description: "A wooden-handled hand saw about half a metre long.",
        properties: &[("brand", "Stanley"), ("length", "500 mm")],
    },
    Case {
        q: "screws-de",
        truth: "Schraubenbox",
        name: "Sortimentskasten",
        description: "Durchsichtiger Kasten mit Faechern voller Schrauben und Duebel.",
        properties: &[("brand", "Wuerth"), ("material", "Kunststoff")],
    },
    Case {
        q: "screws-en",
        truth: "Schraubenbox",
        name: "Screw assortment box",
        description: "A clear compartment box full of screws and wall plugs.",
        properties: &[("brand", "Wuerth"), ("material", "plastic")],
    },
    Case {
        q: "bulbs-de",
        truth: "Gluehbirnen E27",
        name: "LED-Lampen E27",
        description: "Vier LED-Birnen mit E27-Sockel in der Packung.",
        properties: &[
            ("brand", "Osram"),
            ("farbe", "warmweiss"),
            ("leistung", "9 W"),
        ],
    },
    Case {
        q: "bulbs-en",
        truth: "Gluehbirnen E27",
        name: "LED bulbs E27",
        description: "Four LED light bulbs with an E27 screw base in their box.",
        properties: &[
            ("brand", "Osram"),
            ("colour", "warm white"),
            ("power", "9 W"),
        ],
    },
    Case {
        q: "candles-de",
        truth: "Kerzen",
        name: "Haushaltskerzen",
        description: "Ein Buendel weisser Stabkerzen.",
        properties: &[("farbe", "weiss"), ("material", "Wachs")],
    },
    Case {
        q: "candles-en",
        truth: "Kerzen",
        name: "Household candles",
        description: "A bundle of plain white candles.",
        properties: &[("colour", "white"), ("material", "wax")],
    },
    Case {
        q: "jars-de",
        truth: "Einweckglaeser",
        name: "Einmachglaeser",
        description: "Glaeser mit Gummiringen und Buegelverschluss zum Einkochen.",
        properties: &[("brand", "Weck"), ("volumen", "1 Liter")],
    },
    Case {
        q: "jars-en",
        truth: "Einweckglaeser",
        name: "Preserving jars",
        description: "Glass jars with rubber seals and clamp lids for preserving.",
        properties: &[("brand", "Weck"), ("volume", "1 litre")],
    },
    Case {
        q: "folders-de",
        truth: "Aktenordner",
        name: "Aktenordner",
        description: "Breite schwarze Ordner mit Hebelmechanik im Regal.",
        properties: &[("brand", "Leitz"), ("farbe", "schwarz")],
    },
    Case {
        q: "folders-en",
        truth: "Aktenordner",
        name: "Lever arch files",
        description: "Wide black ring binders standing on a shelf.",
        properties: &[("brand", "Leitz"), ("colour", "black")],
    },
    Case {
        q: "printer-de",
        truth: "Drucker",
        name: "Laserdrucker",
        description: "Schwarzweisser Laserdrucker mit Papierschacht.",
        properties: &[("brand", "Brother"), ("farbe", "schwarz")],
    },
    Case {
        q: "printer-en",
        truth: "Drucker",
        name: "Laser printer",
        description: "A black and white laser printer with a paper tray.",
        properties: &[("brand", "Brother"), ("colour", "black")],
    },
    Case {
        q: "ladder-de",
        truth: "Leiter",
        name: "Trittleiter",
        description: "Kleine Aluleiter mit drei Stufen, zusammengeklappt.",
        properties: &[("material", "Aluminium"), ("stufen", "3")],
    },
    Case {
        q: "ladder-en",
        truth: "Leiter",
        name: "Step ladder",
        description: "A small three-step aluminium ladder, folded up.",
        properties: &[("material", "aluminium"), ("steps", "3")],
    },
    Case {
        q: "torch-de",
        truth: "Taschenlampe",
        name: "Taschenlampe",
        description: "Rote LED-Taschenlampe mit Handschlaufe.",
        properties: &[("brand", "Varta"), ("farbe", "rot")],
    },
    Case {
        q: "torch-en",
        truth: "Taschenlampe",
        name: "Torch",
        description: "A red LED flashlight with a wrist strap.",
        properties: &[("brand", "Varta"), ("colour", "red")],
    },
    // The container: a photograph of the shelf itself rather than of a thing on it.
    Case {
        q: "container-de",
        truth: "Regal A",
        name: "Vorratsregal",
        description: "Graues Metallregal mit fuenf Boeden voller Vorraete.",
        properties: &[("farbe", "grau"), ("material", "Metall")],
    },
    Case {
        q: "container-en",
        truth: "Regal A",
        name: "Storage shelving",
        description: "A grey metal shelving unit with five shelves of supplies.",
        properties: &[("colour", "grey"), ("material", "metal")],
    },
    // --- 8 photographs of things this inventory does NOT hold ---
    Case {
        q: "none-coffee-de",
        truth: "(none)",
        name: "Kaffeevollautomat",
        description: "Silberner Kaffeevollautomat mit Milchaufschaeumer.",
        properties: &[("brand", "DeLonghi"), ("farbe", "silber")],
    },
    Case {
        q: "none-coffee-en",
        truth: "(none)",
        name: "Coffee machine",
        description: "A silver bean-to-cup coffee machine with a milk frother.",
        properties: &[("brand", "DeLonghi"), ("colour", "silver")],
    },
    Case {
        q: "none-helmet-de",
        truth: "(none)",
        name: "Fahrradhelm",
        description: "Weisser Fahrradhelm mit Verstellrad am Hinterkopf.",
        properties: &[("brand", "Abus"), ("farbe", "weiss")],
    },
    Case {
        q: "none-helmet-en",
        truth: "(none)",
        name: "Bicycle helmet",
        description: "A white bicycle helmet with an adjustment dial at the back.",
        properties: &[("brand", "Abus"), ("colour", "white")],
    },
    Case {
        q: "none-banana-de",
        truth: "(none)",
        name: "Banane",
        description: "Eine reife gelbe Banane.",
        properties: &[("farbe", "gelb")],
    },
    Case {
        q: "none-banana-en",
        truth: "(none)",
        name: "Banana",
        description: "A ripe yellow banana.",
        properties: &[("colour", "yellow")],
    },
    Case {
        q: "none-shoe-en",
        truth: "(none)",
        name: "Running shoe",
        description: "A blue running shoe with a mesh upper.",
        properties: &[("brand", "Nike"), ("colour", "blue")],
    },
    Case {
        q: "none-guitar-en",
        truth: "(none)",
        name: "Acoustic guitar",
        description: "A wooden acoustic guitar with steel strings.",
        properties: &[("brand", "Yamaha"), ("material", "wood")],
    },
    // --- 3 photographs that could honestly be two of this inventory's things ---
    Case {
        q: "ambiguous-tool-de",
        truth: "(ambiguous)",
        name: "Akku-Werkzeug",
        description: "Ein kabelloses Elektrowerkzeug mit Akku.",
        properties: &[("farbe", "blau")],
    },
    Case {
        q: "ambiguous-tool-en",
        truth: "(ambiguous)",
        name: "Cordless power tool",
        description: "A cordless power tool with a battery pack.",
        properties: &[("colour", "blue")],
    },
    Case {
        q: "ambiguous-shelf-de",
        truth: "(ambiguous)",
        name: "Metallregal",
        description: "Ein Regal aus Metall mit mehreren Boeden.",
        properties: &[("material", "Metall")],
    },
];

/// The e2e inventory: names, descriptions (none) and tags, as `app/e2e/seed.sh` and the flows
/// create them. A run id is a timestamp (`run.sh`), the same one in every name a run leaves.
const E2E_ITEMS: &[(&str, &str, &[&str])] = &[
    ("e2e box A", "", &["e2e-box-a"]),
    ("e2e box B", "", &["e2e-box-b"]),
    ("e2e in B", "", &["e2e-item-in-b"]),
    ("e2e item A", "", &["e2e-item-a"]),
    ("e2e item C", "", &["e2e-item-c"]),
    ("e2e item D", "", &["e2e-item-d"]),
    ("e2e qr", "", &["TALDRO/e2e?run=20260927T101500Z"]),
    ("e2e created 20260927T101500Z", "", &[]),
    ("e2e photo 20260927T101500Z", "", &[]),
    ("e2e numbered 20260927T101500Z", "", &[]),
    ("e2e untagged 20260927T101500Z", "", &[]),
    ("e2e import one", "", &[]),
    ("e2e import two", "", &[]),
    ("e2e import three", "", &[]),
    ("e2e link 04A1B2C3D4E5F6", "", &["04A1B2C3D4E5F6"]),
    ("e2e drag 04F6E5D4C3B2A1", "", &["04F6E5D4C3B2A1"]),
];

/// The inventory's shared prefix, as a provider copies it onto the name it is asked for.
const E2E_PREFIX: &str = "e2e ";

/// A photograph of a thing the e2e inventory does not hold, with the names a provider gives for
/// it when it is asked to name it "the way this inventory names things": the inventory's prefix on
/// the first, plain names after.
struct E2eCase {
    q: &'static str,
    truth: &'static str,
    name: &'static str,
    description: &'static str,
    properties: &'static [(&'static str, &'static str)],
    alternatives: &'static [&'static str],
}

const E2E_CASES: &[E2eCase] = &[
    E2eCase {
        q: "e2e-tv-en",
        truth: "(none)",
        name: "Flat-screen TV",
        description: "A black flat-screen television on a stand.",
        properties: &[("brand", "Samsung"), ("colour", "black")],
        alternatives: &["e2e TV", "Television", "Fernseher", "Monitor"],
    },
    E2eCase {
        q: "e2e-banana-en",
        truth: "(none)",
        name: "Banana",
        description: "A ripe yellow banana.",
        properties: &[("colour", "yellow")],
        alternatives: &["e2e banana", "Fruit", "Snack"],
    },
    E2eCase {
        q: "e2e-mug-en",
        truth: "(none)",
        name: "Coffee mug",
        description: "A white ceramic coffee mug with a handle.",
        properties: &[("colour", "white"), ("material", "ceramic")],
        alternatives: &["e2e mug", "Cup", "Tasse"],
    },
    E2eCase {
        q: "e2e-keyboard-en",
        truth: "(none)",
        name: "Computer keyboard",
        description: "A black wireless computer keyboard.",
        properties: &[("brand", "Logitech"), ("colour", "black")],
        alternatives: &["e2e keyboard", "Keyboard", "Tastatur"],
    },
    E2eCase {
        q: "e2e-plant-en",
        truth: "(none)",
        name: "Houseplant",
        description: "A green potted plant in a terracotta pot.",
        properties: &[("colour", "green")],
        alternatives: &["e2e plant", "Potted plant", "Zimmerpflanze"],
    },
    E2eCase {
        q: "e2e-headphones-en",
        truth: "(none)",
        name: "Headphones",
        description: "Black over-ear wireless headphones.",
        properties: &[("brand", "Sony"), ("colour", "black")],
        alternatives: &["e2e headphones", "Headset", "Kopfhoerer"],
    },
    E2eCase {
        q: "e2e-bottle-en",
        truth: "(none)",
        name: "Water bottle",
        description: "A steel water bottle with a screw cap.",
        properties: &[("material", "steel")],
        alternatives: &["e2e bottle", "Drinking bottle", "Flasche"],
    },
    E2eCase {
        q: "e2e-book-en",
        truth: "(none)",
        name: "Paperback book",
        description: "A paperback novel with a blue cover.",
        properties: &[("colour", "blue")],
        alternatives: &["e2e book", "Novel", "Buch"],
    },
    E2eCase {
        q: "e2e-drill-de",
        truth: "(none)",
        name: "Akku-Bohrmaschine",
        description: "Blaue Akku-Bohrmaschine mit Schnellspannfutter, liegt im Koffer.",
        properties: &[("brand", "Bosch"), ("farbe", "blau")],
        alternatives: &["e2e Bohrmaschine", "Bohrschrauber", "Akkubohrer"],
    },
    // The one thing this inventory could honestly be said to hold: its two boxes.
    E2eCase {
        q: "e2e-box-en",
        truth: "(ambiguous)",
        name: "Cardboard box",
        description: "A brown cardboard storage box with a lid.",
        properties: &[("material", "cardboard")],
        alternatives: &["e2e box", "Storage box", "Karton"],
    },
];

fn draft_of(case: &Case) -> AiDraft {
    draft_from(case.name, case.description, case.properties)
}

fn draft_from(name: &str, description: &str, properties: &[(&str, &str)]) -> AiDraft {
    AiDraft {
        name: name.to_owned(),
        description: description.to_owned(),
        properties: properties
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect::<BTreeMap<_, _>>(),
        // Not in the term by design, and here to prove it: `query_of` drops all three.
        tags: vec!["tool".to_owned()],
        serial: Some("SN-99812".to_owned()),
        barcode: Some("4006381333931".to_owned()),
        confidence: 0.9,
        from_image: vec!["name".to_owned()],
        model: MODEL_ID.to_owned(),
        generic: false,
    }
}

/// Both vectors are L2-normalised by the embedder, so the dot product IS the cosine -- the number
/// `1 - (a <=> b)` gives in Postgres.
fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

#[test]
#[ignore = "loads the real 467 MB model: run by hand when recalibrating"]
fn measure_the_calibration() {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: the directory holding config.json, tokenizer.json and model.safetensors");
    let out = std::env::var("FIND_CALIBRATION_OUT")
        .expect("FIND_CALIBRATION_OUT: where to write the fixture");
    let embedder = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads");

    let e2e = std::env::var("FIND_CALIBRATION_INVENTORY").as_deref() == Ok("e2e");
    let (names_of_items, passages): (Vec<&str>, Vec<String>) = if e2e {
        E2E_ITEMS
            .iter()
            .map(|(name, description, tags)| {
                let tags: Vec<String> = tags.iter().map(|t| (*t).to_owned()).collect();
                (
                    *name,
                    passage_text(name, description, &tags, &BTreeMap::new()),
                )
            })
            .unzip()
    } else {
        ITEMS
            .iter()
            .map(|(name, description)| {
                (
                    *name,
                    passage_text(name, description, &[], &BTreeMap::new()),
                )
            })
            .unzip()
    };
    let vectors = embedder.embed_passages(&passages).expect("the passages");

    // The provider's alternative names per case, when this run is measuring them.
    let alternatives: BTreeMap<String, Vec<String>> =
        match std::env::var("FIND_CALIBRATION_ALTERNATIVES") {
            Ok(path) => serde_json::from_str(
                &std::fs::read_to_string(&path).expect("the alternatives file reads"),
            )
            .expect("the alternatives file is {\"<q>\": [\"name\", ...]}"),
            Err(_) => BTreeMap::new(),
        };
    let bare = std::env::var("FIND_CALIBRATION_ALTERNATIVE_SHAPE").as_deref() == Ok("bare");

    // (row id, truth, draft, the provider's names before normalisation)
    let mut rows: Vec<(String, &str, AiDraft, Vec<String>)> = Vec::new();
    if e2e {
        for case in E2E_CASES {
            let draft = || draft_from(case.name, case.description, case.properties);
            let prefixed: Vec<String> = case.alternatives.iter().map(|a| (*a).to_owned()).collect();
            let plain: Vec<String> = prefixed
                .iter()
                .map(|a| a.strip_prefix(E2E_PREFIX).unwrap_or(a).to_owned())
                .collect();
            rows.push((case.q.to_owned(), case.truth, draft(), Vec::new()));
            rows.push((format!("{}+prefix", case.q), case.truth, draft(), prefixed));
            rows.push((format!("{}+plain", case.q), case.truth, draft(), plain));
        }
    } else {
        for case in CASES {
            let names = alternatives.get(case.q).cloned().unwrap_or_default();
            rows.push((case.q.to_owned(), case.truth, draft_of(case), names));
        }
    }

    let mut queries = Vec::new();
    for (q, truth, draft, raw) in rows {
        // Through the route's own normalisation, not raw: the cap, the drafted name dropped and
        // the duplicates dropped are all things that change what is searched, and a measurement
        // of terms the handler would not have run is a measurement of nothing. (It bites: of the
        // 35 answers measured on 2026-09-23 one came back with five names and six repeated the
        // drafted name.)
        let names = normalise_alternatives(raw, &draft.name);
        // The runtime's own list, so this measures what the route does and not what this file
        // thinks it does -- except under `bare`, which is the variant being compared against it.
        let terms: Vec<String> = if bare {
            let mut terms = vec![query_of(&draft)];
            for name in &names {
                if !terms.contains(name) {
                    terms.push(name.clone());
                }
            }
            terms
        } else {
            terms_of(&draft, &names)
        };
        // Each item keeps its BEST score across the terms: `find::search`'s merge.
        let mut best: Vec<f32> = vec![f32::MIN; names_of_items.len()];
        for term in &terms {
            let vector = embedder
                .embed_query(&query_text(term))
                .expect("the search term");
            for (i, v) in vectors.iter().enumerate() {
                let score = cosine(v, &vector);
                if score > best[i] {
                    best[i] = score;
                }
            }
        }
        let mut scored: Vec<(&str, f32)> = names_of_items
            .iter()
            .zip(&best)
            .map(|(name, score)| (*name, *score))
            .collect();
        // Best first, and the name breaks a tie so two runs of this file agree.
        scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0)));
        queries.push(serde_json::json!({
            "q": q,
            "term": terms[0],
            "alternatives": names,
            "truth": truth,
            "top": scored
                .iter()
                .take(6)
                .map(|(name, score)| serde_json::json!({
                    "name": name,
                    // Four decimals: `decide` compares differences of 0.03 and 0.040, so the
                    // fourth is the last one that can change an answer.
                    "score": (score * 10_000.0).round() / 10_000.0,
                }))
                .collect::<Vec<_>>(),
        }));
    }

    // One line per query, as the plan writes it: a diff of a recalibration then names the rows
    // that moved instead of re-flowing two thousand lines.
    let head = serde_json::json!({
        "model": MODEL_ID,
        "measured": std::env::var("FIND_CALIBRATION_DATE").unwrap_or_else(|_| "unknown".to_owned()),
        "inventory": if e2e {
            "the e2e flows' inventory, every name prefixed `e2e` (app/e2e/seed.sh)"
        } else {
            "Haushalt (AI slice 2 smoke) 01a0bb07-9bbe-7683-a56c-059543267492"
        },
        "alternatives_shape": if e2e {
            "term; each case as drafted alone, +prefix and +plain"
        } else if alternatives.is_empty() {
            "none"
        } else if bare {
            "bare"
        } else {
            "term"
        },
    });
    let mut text = String::new();
    for (key, value) in head.as_object().expect("an object") {
        text.push_str(if text.is_empty() { "{" } else { ",\n " });
        text.push_str(&format!("{}:{}", serde_json::json!(key), value));
    }
    text.push_str(",\n \"passages\":[\n  ");
    text.push_str(
        &passages
            .iter()
            .map(|p| serde_json::json!(p).to_string())
            .collect::<Vec<_>>()
            .join(",\n  "),
    );
    text.push_str("],\n \"queries\":[\n  ");
    text.push_str(
        &queries
            .iter()
            .map(|q| q.to_string())
            .collect::<Vec<_>>()
            .join(",\n  "),
    );
    text.push_str("]}\n");
    std::fs::write(&out, &text).expect("the fixture is written");
    println!("wrote {out}");
}
