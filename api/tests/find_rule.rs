//! The two pure halves of find-by-photo: the search term, and the rule that decides what an
//! answer claims. No database, no model, no provider -- the scores are recorded data.

use std::collections::BTreeMap;

use taldro::ai::draft::AiDraft;
use taldro::ai::find::{QUERY_MAX, query_of};

fn draft(name: &str, description: &str, properties: &[(&str, &str)]) -> AiDraft {
    AiDraft {
        name: name.to_owned(),
        description: description.to_owned(),
        properties: properties
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect::<BTreeMap<_, _>>(),
        tags: vec!["tool".to_owned()],
        serial: Some("SN-99812".to_owned()),
        barcode: Some("4006381333931".to_owned()),
        confidence: 0.9,
        from_image: vec!["name".to_owned()],
        model: "m".to_owned(),
        generic: false,
    }
}

/// The measured shape (spec, *From the draft to a search term*): name, brand, the other property
/// VALUES, then the description. The order is the one the calibration was measured in, and the
/// thresholds belong to it -- reordering this is recalibrating.
/// Mutation: drop the description -> the equality assertion fails on the missing sentence, and
/// with it the whole calibration this feature's honesty rests on.
#[test]
fn the_term_is_the_draft_as_a_person_would_say_it() {
    let q = query_of(&draft(
        "Cordless drill",
        "A blue drill with a keyless chuck.",
        &[("brand", "Bosch"), ("colour", "blue"), ("voltage", "18 V")],
    ));
    assert_eq!(
        q,
        "Cordless drill Bosch blue 18 V A blue drill with a keyless chuck."
    );
}

/// A serial and a barcode are exact strings, and an exact string in a nearest-neighbour term
/// pulls whatever number-shaped noise is closest -- it answers nothing and it moves every other
/// word's weight. The tags are a model's category guess and were NOT measured, so they are out
/// until somebody measures them (spec, *Follow-ups*).
/// Mutation: push `draft.serial` into the parts -> the `!contains("SN-99812")` assertion fails.
#[test]
fn the_term_carries_no_serial_no_barcode_and_no_tags() {
    let q = query_of(&draft("Drill", "", &[("brand", "Bosch")]));
    assert!(!q.contains("SN-99812"), "{q}");
    assert!(!q.contains("4006381333931"), "{q}");
    assert!(!q.contains("tool"), "{q}");
}

/// A property whose key is `brand` goes FIRST and by its value; the others follow in key order,
/// by their values. The keys are not in the term: "colour" is not what the thing is.
/// Mutation: join `format!("{k}: {v}")` -> the equality fails on the keys.
#[test]
fn brand_leads_and_no_key_is_in_the_term() {
    let q = query_of(&draft(
        "Lamp",
        "",
        &[("colour", "red"), ("brand", "Ikea"), ("watt", "9")],
    ));
    assert_eq!(q, "Lamp Ikea red 9");
}

/// Bounded, on a char boundary, because a description is free text and the word half builds an
/// `ilike` pattern out of this. 200 is `search::QUERY_MAX`, so a find and a typed search agree
/// about how much text a search term is.
/// Mutation: remove the truncation -> the length assertion fails.
#[test]
fn the_term_is_bounded_and_never_splits_a_character() {
    let q = query_of(&draft("Ärger", &"ä".repeat(500), &[]));
    assert!(q.chars().count() <= QUERY_MAX, "{}", q.chars().count());
    assert!(q.is_char_boundary(q.len()));
    assert!(q.starts_with("Ärger"), "{q}");
}

/// `normalise` has already stripped NUL from every field it returns, so this can only be a
/// regression -- and a NUL in an `ilike` parameter is SQLSTATE 22021 at Bind time, which is a
/// 500 out of ordinary input (the sweep that found `GET /search?q=%00`).
#[test]
fn the_term_holds_no_nul() {
    let q = query_of(&draft("a\u{0}b", "c\u{0}d", &[("k", "e\u{0}f")]));
    assert!(!q.contains('\u{0}'), "{q:?}");
}

mod decide {
    use taldro::ai::find::{CANDIDATES, FLOOR, FindMatch, SURE_FLOOR, SURE_MARGIN, Scored, decide};
    use uuid::Uuid;

    /// Scored ids from bare numbers, best first, with stable ids so a failure names a position.
    fn scored(scores: &[f32]) -> Vec<Scored> {
        scores
            .iter()
            .enumerate()
            .map(|(i, &score)| Scored {
                id: Uuid::from_u128(i as u128 + 1),
                score,
            })
            .collect()
    }

    #[derive(serde::Deserialize)]
    struct Calibration {
        queries: Vec<Query>,
    }
    #[derive(serde::Deserialize)]
    struct Query {
        q: String,
        truth: String,
        top: Vec<Hit>,
    }
    #[derive(serde::Deserialize)]
    struct Hit {
        name: String,
        score: f32,
    }

    fn calibration() -> Calibration {
        serde_json::from_str(include_str!("fixtures/find_calibration.json")).expect("the fixture")
    }

    fn scores(q: &Query) -> Vec<f32> {
        q.top.iter().map(|h| h.score).collect()
    }

    /// THE test this feature's honesty rests on, over the measurement
    /// `api/tests/find_calibrate.rs` made on 2026-09-23.
    ///
    /// Every photograph the rule answers "Looks like" to is a photograph of the thing it names,
    /// and not one of the eleven photographs of things this inventory does NOT hold or could
    /// honestly hold two of is answered that way. The numbers are data and no model runs here,
    /// so this is fast, deterministic, and still the thing that goes red when somebody moves a
    /// threshold.
    /// Mutation (MF5, MUST-RUN): `decide` ignores `SURE_MARGIN` -> `the ambiguous photo is
    /// never sure` fails below, and this one fails on the sure count.
    #[test]
    fn the_measured_calibration_is_what_the_rule_claims() {
        let c = calibration();
        assert_eq!(c.queries.len(), 35);
        let (mut sure_right, mut sure_wrong, mut empty) = (0usize, Vec::new(), Vec::new());
        let (mut held, mut top1) = (0usize, 0usize);
        for q in &c.queries {
            let held_here = q.truth != "(none)" && q.truth != "(ambiguous)";
            // `kept` is positional, and position 0 of `top` is the name.
            let best = &q.top[0].name;
            if held_here {
                held += 1;
                if *best == q.truth {
                    top1 += 1
                }
            }
            let (kept, sure) = decide(scored(&scores(q)), FindMatch::Meaning);
            if kept.is_empty() {
                empty.push(q.q.clone());
                continue;
            }
            assert!(
                kept.len() <= CANDIDATES,
                "{}: {} candidates",
                q.q,
                kept.len()
            );
            if sure {
                if *best == q.truth {
                    sure_right += 1
                } else {
                    sure_wrong.push(q.q.clone())
                }
            }
        }
        assert_eq!(
            (held, top1),
            (24, 23),
            "the measured retrieval, before any rule"
        );
        assert_eq!(
            sure_right, 11,
            "the measured count of confident, correct answers"
        );
        assert_eq!(
            sure_wrong,
            Vec::<String>::new(),
            "a confident answer that is wrong"
        );
        // What `FLOOR` costs and what it buys, named row by row: four of the eight photographs
        // of things this inventory does not hold are answered "Nothing you have matches" -- and
        // so are three correct ones, every one of them an English draft of a German item, which
        // is the limit the spec records rather than a bug in this rule.
        assert_eq!(
            empty,
            vec![
                "drill-nobrand-en".to_owned(),
                "candles-en".to_owned(),
                "container-en".to_owned(),
                "none-coffee-en".to_owned(),
                "none-helmet-en".to_owned(),
                "none-shoe-en".to_owned(),
                "none-guitar-en".to_owned(),
            ],
            "the photographs nothing you have is near"
        );
    }

    /// The ambiguous ones and the absent ones, named. A photograph of "a metal shelf" in an
    /// inventory holding `Regal A` and `Regal B` is the case the margin exists for:
    /// `ambiguous-shelf-de` scores 0.8824 against 0.8645, which clears the sure floor and misses
    /// the margin by 0.0221, so the person is shown both and picks. `none-banana-de` is the same
    /// shape on the other side: 0.8707 against a preserving jar, a claim the floor alone would
    /// have made about a fruit this household does not own.
    /// Mutation (MF5, MUST-RUN): drop the margin from `decide` -> this fails naming
    /// `none-banana-de`, the first such row.
    #[test]
    fn the_ambiguous_photo_is_never_sure() {
        let c = calibration();
        for q in c
            .queries
            .iter()
            .filter(|q| q.truth == "(ambiguous)" || q.truth == "(none)")
        {
            let (_, sure) = decide(scored(&scores(q)), FindMatch::Meaning);
            assert!(!sure, "{} was answered as a sure match", q.q);
        }
    }

    /// The word path's scores are reciprocal-rank scores -- about 0.016 for a first place -- and
    /// the floor, the spread and the margin are calibrated for cosine similarity. Applying them
    /// there would drop every candidate; claiming `sure` there would be a claim about a number
    /// that means nothing. So: every candidate is kept, in order, and `sure` is false.
    /// Mutation (MF6, MUST-RUN): `decide` treats `Words` like `Meaning` -> the first assertion
    /// fails (the list is empty, because 0.0164 is below `FLOOR`).
    #[test]
    fn without_embeddings_nothing_is_ever_sure() {
        let rrf = scored(&[1.0 / 61.0, 1.0 / 62.0, 1.0 / 63.0]);
        let (kept, sure) = decide(rrf, FindMatch::Words);
        assert_eq!(kept.len(), 3, "the word list is kept whole, up to the cap");
        assert!(!sure);

        // Even a word list that happens to look like a confident cosine answer.
        let (kept, sure) = decide(scored(&[0.99, 0.10]), FindMatch::Words);
        assert_eq!(kept.len(), 2);
        assert!(!sure, "the word half never claims");
    }

    /// A single candidate above the floor has nothing to be clear OF, so the floor alone
    /// decides. Below the sure floor it is still offered -- "could be one of these", with one.
    #[test]
    fn one_candidate_is_decided_by_the_floor_alone() {
        let (kept, sure) = decide(scored(&[0.91, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 1);
        assert!(sure);
        let (kept, sure) = decide(scored(&[0.83, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 1);
        assert!(!sure, "0.83 is above the floor and below the sure floor");
    }

    /// The second, independent guard. Two poor matches far apart clear the margin and must not
    /// clear the claim: 0.86 is not "looks like", however far ahead of 0.80 it is.
    /// Mutation: drop `SURE_FLOOR` from `decide` -> this fails.
    #[test]
    fn a_wide_margin_between_two_poor_matches_is_not_a_claim() {
        let (kept, sure) = decide(scored(&[0.865, 0.821]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        assert!(
            !sure,
            "{SURE_FLOOR} is the second guard and it is what refuses this"
        );
        const {
            assert!(
                0.865 - 0.821 > SURE_MARGIN,
                "the margin alone would have said yes"
            )
        };
    }

    /// The spread cut, and the floor that comes before it.
    #[test]
    fn the_list_is_cut_by_the_spread_and_never_below_two() {
        // Five above the floor, but only two within 0.03 of the best -> two, not five.
        let (kept, _) = decide(scored(&[0.95, 0.94, 0.87, 0.86, 0.85]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        // One runaway best and one distant second: still two, because a comparison of one is a
        // claim and this list is not making one.
        let (kept, sure) = decide(scored(&[0.95, 0.83, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        assert!(sure, "the second is far behind, so this one IS a claim");
        // Everything below the floor: nothing at all.
        let (kept, sure) = decide(scored(&[0.81, 0.80]), FindMatch::Meaning);
        assert!(kept.is_empty());
        assert!(!sure);
        // Never more than the cap, however many clear the floor and the spread.
        let (kept, _) = decide(
            scored(&[0.95, 0.949, 0.948, 0.947, 0.946, 0.945]),
            FindMatch::Meaning,
        );
        assert_eq!(kept.len(), CANDIDATES);
        const { assert!(FLOOR < 0.945, "the six scores above are all over the floor") };
    }
}
