//! The two pure halves of find-by-photo: the search term, and the rule that decides what an
//! answer claims. No database, no model, no provider -- the scores are recorded data.

use std::collections::BTreeMap;

use taldro::ai::draft::AiDraft;
use taldro::ai::find::{
    MAX_ALTERNATIVES, QUERY_MAX, normalise_alternatives, query_named, query_of, terms_of,
};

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

/// An alternative name is searched in the SAME shape the drafted name is -- name, brand, the
/// other property values, then the description -- so its score lands on the scale the five
/// numbers of the `sure` rule were calibrated against. Only the first word changes.
/// Mutation: search the bare alternative (`terms.push(alternative.clone())`) -> the equality
/// below fails on the missing brand, values and sentence.
#[test]
fn an_alternative_is_searched_in_the_drafted_terms_shape() {
    let d = draft(
        "Cordless drill",
        "A blue drill with a keyless chuck.",
        &[("brand", "Bosch"), ("colour", "blue")],
    );
    assert_eq!(
        query_named(&d, "Bohrmaschine"),
        "Bohrmaschine Bosch blue A blue drill with a keyless chuck."
    );
    // And `query_of` IS `query_named` under the drafted name: one shape, not two.
    assert_eq!(query_of(&d), query_named(&d, "Cordless drill"));
}

/// The drafted term first, then one per alternative, and never the same term twice: a repeated
/// term is a second forward pass and a second nearest-neighbour query that answer what the first
/// one already answered.
/// **MUST-RUN mutation:** `terms_of` returns `vec![query_of(draft)]` -> the length assertion
/// fails; and `a_find_searches_the_alternative_names_too` goes red with it.
#[test]
fn every_alternative_becomes_a_term_and_no_term_is_searched_twice() {
    let d = draft("Cordless drill", "A blue drill.", &[("brand", "Bosch")]);
    let terms = terms_of(&d, &["Bohrmaschine".to_owned(), "Akkuschrauber".to_owned()]);
    assert_eq!(terms.len(), 3, "{terms:?}");
    assert_eq!(terms[0], query_of(&d), "the drafted term leads");
    assert!(terms[1].starts_with("Bohrmaschine "), "{terms:?}");
    assert!(terms[2].starts_with("Akkuschrauber "), "{terms:?}");

    // A term that is already in the list is not searched again.
    let terms = terms_of(&d, &["Bohrmaschine".to_owned(), "Bohrmaschine".to_owned()]);
    assert_eq!(terms.len(), 2, "{terms:?}");
    // No alternatives at all -- a provider that ignored the field -- is the drafted term alone,
    // which is exactly what every find did before #342's follow-up.
    assert_eq!(terms_of(&d, &[]), vec![query_of(&d)]);
}

/// The provider's names are untrusted text held to the rules a NAME is held to, plus this
/// route's two: the drafted name again is not an alternative, and at most `MAX_ALTERNATIVES`
/// survive -- in the order given, because the prompt asks for the inventory's own word first.
/// **MUST-RUN mutation:** drop the NUL/control filter -> the `no_nul` assertion fails, and a NUL
/// in an `ilike` parameter is SQLSTATE 22021 at Bind time, which is a 500 out of ordinary input.
/// Mutation: drop the cap -> the length assertion fails.
#[test]
fn an_alternative_name_is_cleaned_deduplicated_and_capped() {
    let kept = normalise_alternatives(
        vec![
            "  Bohrmaschine  ".to_owned(),
            "cordless drill".to_owned(), // the drafted name again, in another case
            "BOHRMASCHINE".to_owned(),   // an alternative already kept, in another case
            String::new(),
            "   ".to_owned(),
            "Akkuschrauber".to_owned(),
            "Schlagbohrer".to_owned(),
            "Bohrer".to_owned(),
            "Bohrgeraet".to_owned(), // the fifth: over the cap
        ],
        "Cordless drill",
    );
    assert_eq!(
        kept,
        vec![
            "Bohrmaschine".to_owned(),
            "Akkuschrauber".to_owned(),
            "Schlagbohrer".to_owned(),
            "Bohrer".to_owned(),
        ]
    );
    assert_eq!(kept.len(), MAX_ALTERNATIVES);

    let cleaned = normalise_alternatives(vec!["Bohr\u{0}masch\tine".to_owned()], "Drill");
    assert_eq!(cleaned, vec!["Bohrmaschine".to_owned()], "no_nul");

    // Bounded, because a "name" of ten thousand characters is a provider ignoring its schema and
    // an `ilike` pattern nobody asked for.
    let long = normalise_alternatives(vec!["ä".repeat(1000)], "Drill");
    assert_eq!(long[0].chars().count(), 200, "NAME_MAX");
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
        /// The names the real provider gave for this photograph. Empty in the 2026-09-23 baseline
        /// fixture, which was measured before there were any.
        #[serde(default)]
        alternatives: Vec<String>,
    }
    #[derive(serde::Deserialize)]
    struct Hit {
        name: String,
        score: f32,
    }

    fn calibration() -> Calibration {
        serde_json::from_str(include_str!("fixtures/find_calibration.json")).expect("the fixture")
    }

    /// The same 35 photographs, with the alternative names a REAL provider gave for each one
    /// (`api/tests/fixtures/find_calibration_alternatives.json`, measured 2026-09-23 through
    /// `find_calibrate.rs` with `FIND_CALIBRATION_ALTERNATIVES`). Every alternative is a term of
    /// its own and each item keeps its best score, which is what `find::search` does.
    fn with_alternatives() -> Calibration {
        serde_json::from_str(include_str!("fixtures/find_calibration_alternatives.json"))
            .expect("the fixture")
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
        // `FLOOR` was 0.82 until 2026-09-23 and threw seven of these away, three of them CORRECT
        // English drafts of German items -- `drill-nobrand-en` among them, a real photograph of a
        // real drill in an inventory that holds one. At 0.79 nothing is emptied on this
        // inventory, and the eleven confident answers are the SAME eleven: the sure count does
        // not move between 0.82, 0.80 and 0.79, which is this measurement saying that the floor
        // was never the number carrying the claim. See `find::FLOOR` for the table.
        assert_eq!(
            empty,
            Vec::<String>::new(),
            "at 0.79 no photograph is answered `Nothing you have matches` on this inventory"
        );
    }

    /// **The measurement this feature's second half exists for**, over the same 35 photographs
    /// with the names a real provider gave for each (cost: 0.1175 USD, 35 calls).
    ///
    /// | | sure and right | sure and wrong | empty | best candidate is the right one |
    /// |---|---|---|---|---|
    /// | before, `FLOOR` 0.82 | 11 | 0 | 7 | 23/24 |
    /// | before, `FLOOR` 0.79 | 11 | 0 | 0 | 23/24 |
    /// | **after, `FLOOR` 0.79** | **15** | **0** | **0** | **24/24** |
    ///
    /// Four more confident, correct answers, and every one of the four is an ENGLISH draft of a
    /// German item -- `screwdriver-en`, `saw-en`, `ladder-en`, `torch-en` -- which is #342's
    /// finding answered. `container-en`'s best candidate stops being the wrong one (`Aktenordner`
    /// at 0.8100) and becomes the right one (`Regal A` at 0.8267), which is the 24th.
    ///
    /// And nothing is bought on the other side: not one of the eleven photographs of a thing this
    /// inventory does not hold, or could honestly hold two of, is answered `sure` -- the absent
    /// ones move by hundredths (`none-shoe-en` 0.7967 -> 0.7993, `none-helmet-en` 0.8082 ->
    /// 0.8086), because an alternative name for a shoe is still a name for a shoe.
    /// **MUST-RUN mutation:** `terms_of` returns `vec![query_of(draft)]` -> the sure count falls
    /// to 11 and this fails naming it; the four English rows below fail with it.
    #[test]
    fn the_alternative_names_are_what_make_an_english_draft_of_a_german_item_sure() {
        let before = calibration();
        let after = with_alternatives();
        assert_eq!(after.queries.len(), 35);

        let judge = |c: &Calibration| {
            let (mut sure, mut wrong, mut empty, mut top1) =
                (Vec::new(), Vec::new(), Vec::new(), 0usize);
            for q in &c.queries {
                let held = q.truth != "(none)" && q.truth != "(ambiguous)";
                if held && q.top[0].name == q.truth {
                    top1 += 1;
                }
                let (kept, is_sure) = decide(scored(&scores(q)), FindMatch::Meaning);
                if kept.is_empty() {
                    empty.push(q.q.clone());
                } else if is_sure {
                    if q.top[0].name == q.truth {
                        sure.push(q.q.clone())
                    } else {
                        wrong.push(q.q.clone())
                    }
                }
            }
            (sure, wrong, empty, top1)
        };
        let (sure_before, _, _, top1_before) = judge(&before);
        let (sure_after, wrong_after, empty_after, top1_after) = judge(&after);

        assert_eq!(
            sure_before.len(),
            11,
            "the measured baseline, at this floor"
        );
        assert_eq!(sure_after.len(), 15, "what the alternative names bought");
        assert_eq!(
            wrong_after,
            Vec::<String>::new(),
            "a confident answer that is wrong"
        );
        assert_eq!(empty_after, Vec::<String>::new());
        assert_eq!((top1_before, top1_after), (23, 24), "the retrieval itself");

        // Named, so a future change says WHICH photograph it cost: the four English drafts of
        // German items that the inventory's own word for the thing made confident.
        let gained: Vec<&String> = sure_after
            .iter()
            .filter(|q| !sure_before.contains(q))
            .collect();
        assert_eq!(
            gained,
            vec!["screwdriver-en", "saw-en", "ladder-en", "torch-en"],
            "the English drafts an inventory-language name made sure"
        );
        assert!(
            sure_before.iter().all(|q| sure_after.contains(q)),
            "an answer that was confident before stopped being so: {sure_before:?} -> {sure_after:?}"
        );

        // The provider really did answer in the inventory's language: `drill-nobrand-en`'s
        // alternatives are German, for an English draft. Without that, none of the above happens.
        let drill = after
            .queries
            .iter()
            .find(|q| q.q == "drill-nobrand-en")
            .expect("the row");
        assert!(
            drill.alternatives.contains(&"Bohrmaschine".to_owned()),
            "{:?}",
            drill.alternatives
        );
    }

    /// The claim still refuses every photograph it refused before, WITH the alternatives in the
    /// search: more names must not buy confidence about a thing this inventory does not hold.
    /// **MUST-RUN mutation (MF5's twin):** drop the margin from `decide` -> this fails naming
    /// `none-banana-de`, exactly as its baseline twin does.
    #[test]
    fn the_alternative_names_never_make_an_absent_thing_sure() {
        for q in with_alternatives()
            .queries
            .iter()
            .filter(|q| q.truth == "(ambiguous)" || q.truth == "(none)")
        {
            let (_, sure) = decide(scored(&scores(q)), FindMatch::Meaning);
            assert!(!sure, "{} was answered as a sure match", q.q);
        }
    }

    /// The same-prefix inventory (`api/tests/fixtures/find_calibration_e2e.json`, measured
    /// 2026-09-28, #408): every item is named `e2e ...`, nothing in it is what the photographs are
    /// of, and a provider asked for "the name this inventory would use" copies the prefix onto its
    /// first alternative. That prefix lifts EVERY item by 0.027-0.046 -- the `+prefix` rows reach
    /// 0.8770 -- so this is the inventory where two near-equal noise scores sit closest to
    /// `SURE_FLOOR`. The claim must refuse all thirty rows, drafted alone, with the prefix and
    /// without it.
    ///
    /// What this fixture does NOT support, and why no absence rule ships (#408): the absent rows
    /// are still answered "could be one of these" -- their margins run 0.0000-0.0089 here and up to
    /// 0.0138 in Haushalt, while a present and correct photograph there clears its second by 0.0014
    /// (`container-de`) or 0.0156 (`container-en`). No threshold has headroom on both sides.
    /// **MUST-RUN mutation (MF5's third twin):** drop the margin from `decide` -> this fails
    /// naming `e2e-banana-en+prefix` (0.8770 against 0.8746).
    #[test]
    fn the_same_prefix_inventory_is_never_sure() {
        let c: Calibration =
            serde_json::from_str(include_str!("fixtures/find_calibration_e2e.json"))
                .expect("the fixture");
        assert_eq!(c.queries.len(), 30, "ten photographs, three ways each");
        for q in &c.queries {
            assert!(
                q.truth == "(none)" || q.truth == "(ambiguous)",
                "{}: this inventory holds none of these",
                q.q
            );
            let (_, sure) = decide(scored(&scores(q)), FindMatch::Meaning);
            assert!(!sure, "{} was answered as a sure match", q.q);
        }
        // The prefix is what puts these rows near the claim at all: every `+prefix` row scores
        // above its `+plain` twin. If a model or prompt change removes that, this fixture is
        // measuring something else and should be re-read, not just kept green.
        for q in c.queries.iter().filter(|q| q.q.ends_with("+prefix")) {
            let plain = q.q.replace("+prefix", "+plain");
            let twin = c.queries.iter().find(|p| p.q == plain).expect("the twin");
            assert!(
                q.top[0].score > twin.top[0].score + 0.02,
                "{}: {} is not clearly above {}",
                q.q,
                q.top[0].score,
                twin.top[0].score
            );
        }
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
    ///
    /// **MUST-RUN mutation (the floor, downwards):** `FLOOR = 0.75` -> the "everything below the
    /// floor" assertion below fails, because `[0.78, 0.77]` is then offered as two candidates.
    /// The calibration test above does NOT catch that move -- 0.75 and 0.79 give the same 11/0/0
    /// over the 35 measured terms -- so this is the assertion that holds the bottom, and
    /// `the_measured_calibration_is_what_the_rule_claims` holds the top.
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
        let (kept, sure) = decide(scored(&[0.78, 0.77]), FindMatch::Meaning);
        assert!(kept.is_empty(), "{FLOOR} is the floor and 0.78 is under it");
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
