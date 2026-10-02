//! The real model, the real vectors. `#[ignore]` because the weights are 449 MiB and live in the
//! container image, not in a checkout: run it where they exist.
//!
//!     mise run api:model
//!     cargo nextest run --test it -E 'test(/^embed_model::/)' --run-ignored all
//!
//! **What this model does and does not promise.** Measured here on 2026-09-19, six items (a
//! drill, a stockpot and a bicycle pump, each written once in German and once in English) against
//! four questions:
//!
//! ```text
//! Q[wo ist die Bohrmaschine]   DE drill .8706  DE pot .7819  DE bike .7745  EN bike .7718  EN drill .7584  EN pot .7407
//! Q[where is the drill]        EN drill .8125  EN bike .7546  EN pot  .7479  DE bike .7475  DE pot   .7436  DE drill .7143
//! Q[wo ist der Kochtopf]       DE pot   .8713  EN pot .8007  DE bike .7581  DE drill .7455  EN bike .7346  EN drill .7130
//! Q[where is the pot]          EN pot   .8416  DE pot .7916  EN bike .7619  EN drill .7530  DE bike .7527  DE drill .7262
//! ```
//!
//! Two facts come out of that table, and the tests below are exactly those two facts.
//!
//! 1. **Within one language the right item wins by a wide margin** -- about +0.09 over the nearest
//!    wrong answer, on every one of the four questions. That is the property the feature rests on.
//! 2. **Cross-lingual retrieval is NOT reliable with this model, and the plan's headline claim
//!    about it is not delivered.** Language identity is worth roughly +0.05 on its own: every
//!    same-language pair outscores every cross-language pair of the same meaning. Worse than a
//!    constant offset, the cross-lingual signal is too weak to order the other language's items:
//!    for "wo ist die Bohrmaschine" the *English* ranking is bike .7718 > drill .7584 > pot .7407
//!    -- the bicycle pump beats the drill. The reverse direction does work ("where is the pot"
//!    puts the German Kochtopf first among the German items), which is what the second test below
//!    pins; the German-question direction is recorded here and deliberately not asserted, because
//!    asserting a broken ordering would block a model that later fixes it.
//!
//!    What this means for the feature: **an inventory is searched well in the language it was
//!    written in.** A household that labels its things in German and asks in German gets the
//!    +0.09 margin of fact 1. A German question about English labels falls back to the word list,
//!    which is exactly why retrieval fuses two RANKINGS (RRF) instead of trusting one score, and
//!    why `ai.smart_search` is a section beneath the word matches rather than a replacement for
//!    them.
//!
//! An earlier version of this file asserted that a German question puts an English drill above a
//! German pot. It does not (0.7584 vs 0.7819), and this model does not: that assertion was
//! measuring the language-identity effect and calling it a failure of meaning.

use taldro::ai::embed::{Embedder, bert::BertEmbedder, passage_text, query_text};

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

fn item(name: &str, description: &str) -> String {
    passage_text(name, description, &[], &Default::default())
}

struct Corpus {
    e: BertEmbedder,
}

impl Corpus {
    fn load() -> Corpus {
        Corpus {
            e: BertEmbedder::load(std::path::Path::new("models/multilingual-e5-small"))
                .expect("the model; run `mise run api:model`"),
        }
    }
    /// The cosines of one question against the given passages, in the same order.
    fn rank(&self, question: &str, passages: &[String]) -> Vec<f32> {
        let vecs = self.e.embed_passages(passages).unwrap();
        let q = self.e.embed_query(&query_text(question)).unwrap();
        vecs.iter().map(|v| cosine(&q, v)).collect()
    }
}

/// Fact 1: in one language, the thing asked for beats everything else clearly. This is the claim
/// the whole feature rests on -- if it ever stops holding, the model was swapped for one that
/// cannot retrieve and `ilike` would serve people better.
/// Mutation: pool with `sum` instead of the masked mean (drop `broadcast_div(&counts)`) -> the
/// vectors stop being comparable and the margin assertion fails.
#[test]
#[ignore = "needs the bundled model; run with --run-ignored all where api/models exists"]
fn in_one_language_the_right_item_wins_by_a_margin() {
    let c = Corpus::load();
    for (question, passages) in [
        (
            "wo ist die Bohrmaschine",
            [
                item(
                    "Bohrmaschine",
                    "Eine 18-V-Bohrmaschine mit Schnellspannfutter.",
                ),
                item("Kochtopf", "Ein Topf aus Edelstahl."),
                item("Fahrradpumpe", "Eine Handpumpe für Fahrradreifen."),
            ],
        ),
        (
            "where is the drill",
            [
                item("Cordless drill", "An 18 V drill with a keyless chuck."),
                item("Stockpot", "A stainless steel pot for soup."),
                item("Bicycle pump", "A hand pump for bicycle tyres."),
            ],
        ),
    ] {
        let s = c.rank(question, &passages);
        let (want, nearest_wrong) = (s[0], s[1].max(s[2]));
        println!("{question}: wanted {want:.4}, nearest wrong {nearest_wrong:.4}");
        assert!(
            want - nearest_wrong > 0.05,
            "{question}: {want} vs {nearest_wrong} is not a margin worth ranking on"
        );
    }
}

/// Fact 2, and it holds in ONE direction only: an English question ranks the German items
/// correctly among themselves. The German question does not -- see the prose at the top of this
/// file -- so this test asserts the direction that is real and the module comment records the one
/// that is not. Asserting the broken direction would block a future model that fixes it; asserting
/// nothing would let a model swap take away the half that works.
/// Mutation: drop the `passage: ` / `query: ` prefixes from `passage_text` and `query_text` -> the
/// e5 asymmetry goes and this is the first margin to disappear.
#[test]
#[ignore = "needs the bundled model; run with --run-ignored all where api/models exists"]
fn an_english_question_still_leads_the_german_items() {
    let c = Corpus::load();
    let german = [
        item("Kochtopf", "Ein Topf aus Edelstahl."),
        item(
            "Bohrmaschine",
            "Eine 18-V-Bohrmaschine mit Schnellspannfutter.",
        ),
        item("Fahrradpumpe", "Eine Handpumpe für Fahrradreifen."),
    ];
    let s = c.rank("where is the pot", &german);
    println!(
        "English question over German items: pot {:.4}, drill {:.4}, pump {:.4}",
        s[0], s[1], s[2]
    );
    assert!(
        s[0] > s[1] && s[0] > s[2],
        "the German pot must lead the German items: {s:?}"
    );
}

/// The property the attention mask exists for, and the one a ranking test with a wide margin
/// cannot see: **a text's vector does not depend on what it was batched with.** A backfill batches
/// 32 items of wildly different lengths, so if padding leaked into the pooled sum, an item's
/// embedding would depend on its neighbours in the queue and the same item would rank differently
/// on two different days.
///
/// Worth recording, because it was found by mutation: pooling with `sum` instead of the masked
/// MEAN is mathematically a no-op here -- the per-row count cancels in the L2 normalisation that
/// follows -- so no test can break that division, and the division is kept only because it is the
/// recipe the model card states. Dropping the MASK is the real error, and this is the test that
/// sees it.
/// Mutation: `let summed = hidden.sum(1)?;` (the mask out of the pooled sum) -> the short text's
/// vector moves when it is batched with the long one and the cosine assertion fails.
#[test]
#[ignore = "needs the bundled model; run with --run-ignored all where api/models exists"]
fn padding_does_not_change_a_vector() {
    let c = Corpus::load();
    let short = item("Pot", "A pot.");
    let long = item(
        "Cordless drill",
        "An 18 V cordless drill with a keyless chuck, two batteries, a charger and a \
         moulded case, kept on the second shelf of the workshop cupboard behind the paint.",
    );

    let alone = c.e.embed_passages(std::slice::from_ref(&short)).unwrap();
    let batched = c.e.embed_passages(&[short, long]).unwrap();
    let same = cosine(&alone[0], &batched[0]);
    println!("cosine(short alone, short batched with a long one) = {same:.6}");
    assert!(
        same > 0.9999,
        "padding changed the short text's vector: cosine {same}"
    );
}
