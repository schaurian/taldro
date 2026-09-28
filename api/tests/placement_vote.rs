//! The vote, without a database: which neighbours count, how much, and when nobody wins.

use std::collections::BTreeMap;

use taldro::ai::find::{FindMatch, term};
use taldro::items::placement::{NEIGHBOUR_FLOOR, NEIGHBOUR_MARGIN, Neighbour, Vote, vote};
use uuid::Uuid;

fn a() -> Uuid {
    Uuid::from_u128(0xA)
}
fn b() -> Uuid {
    Uuid::from_u128(0xB)
}
fn n(score: f32, parent: Option<Uuid>) -> Neighbour {
    Neighbour { score, parent }
}

/// The owner's cables: the things most like this are in one box, and the answer says how many
/// in a row, nearest first, before the first one somewhere else.
#[test]
fn the_likes_live_in_one_box() {
    let ns = [
        n(0.99, Some(a())),
        n(0.98, Some(a())),
        n(0.97, Some(b())),
        n(0.96, Some(a())),
    ];
    assert_eq!(
        vote(&ns, FindMatch::Meaning),
        Vote::Box {
            id: a(),
            likes: 2,
            of: 3
        }
    );
}

/// Staging, 2026-09-28: "Suppentopf" against a kitchen cupboard and a toolbox, the real model's
/// numbers. Only the nearest like clears the floor; the rule used to want two and answered the
/// newest box.
/// Mutation (MP11, MUST-RUN): the old rule back (two likes at or above the floor, majority of
/// the weight) -> `Nothing` where `Box { a, 3, 4 }` was expected.
#[test]
fn one_clear_nearest_like_places_a_typed_name() {
    let ns = [
        n(0.8661, Some(a())),
        n(0.8114, Some(a())),
        n(0.7994, Some(a())),
        n(0.7984, Some(b())),
        n(0.7658, Some(b())),
        n(0.7502, Some(b())),
    ];
    assert_eq!(
        vote(&ns, FindMatch::Meaning),
        Vote::Box {
            id: a(),
            likes: 3,
            of: 4
        }
    );
}

/// Below the floor the nearest thing is noise, not a like: an item the inventory does not hold
/// still scores 0.76-0.85 against the nearest thing it does ("Fahrradhelm": the toolbox's
/// screwdriver at 0.8515, then the kitchen at 0.8117).
/// Mutation (MP8, MUST-RUN): drop the floor test -> `Box { a, 2, 3 }` where `Nothing` was expected.
#[test]
fn below_the_floor_nothing_votes() {
    let low = NEIGHBOUR_FLOOR - 0.01;
    let ns = [
        n(low, Some(a())),
        n(low - 0.03, Some(a())),
        n(low - 0.04, Some(b())),
    ];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
}

/// A near tie between two places is not a place: the model is saying it cannot tell.
/// Mutation (MP9, MUST-RUN): drop the margin test -> `Box { a, 1, 2 }` where `Nothing` was
/// expected.
#[test]
fn a_near_tie_between_places_decides_nothing() {
    let top = NEIGHBOUR_FLOOR + 0.02;
    let ns = [
        n(top, Some(a())),
        n(top - NEIGHBOUR_MARGIN / 2.0, Some(b())),
        n(top - 0.05, Some(a())),
    ];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
    // ...and one margin apart it is one.
    let ns = [
        n(top, Some(a())),
        n(top - NEIGHBOUR_MARGIN - 0.001, Some(b())),
    ];
    assert_eq!(
        vote(&ns, FindMatch::Meaning),
        Vote::Box {
            id: a(),
            likes: 1,
            of: 2
        }
    );
}

/// One item in the whole inventory is an anecdote with nothing to compare it against.
/// Mutation (MP10): `MIN_OF = 1` -> `Box { a, 1, 1 }`.
#[test]
fn one_like_is_an_anecdote() {
    assert_eq!(
        vote(&[n(0.99, Some(a()))], FindMatch::Meaning),
        Vote::Nothing
    );
}

/// When the likes are loose, the answer is the top level -- which is what stops the newest-box
/// rule from filing a loose kind of thing into a box.
/// Mutation: map a `None` winner to `Vote::Nothing` -> this fails.
#[test]
fn the_top_level_can_win() {
    let ns = [n(0.99, None), n(0.98, None), n(0.97, Some(a()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Top { likes: 2, of: 3 });
}

/// On the word path half is still a tie, and a tie is not a place.
/// Mutation: drop the `MAJORITY` test in `by_count` -> `Box { a, 2, 4 }`.
#[test]
fn a_split_word_neighbourhood_decides_nothing() {
    let ns = [
        n(0.0164, Some(a())),
        n(0.0161, Some(b())),
        n(0.0159, Some(a())),
        n(0.0156, Some(b())),
    ];
    assert_eq!(vote(&ns, FindMatch::Words), Vote::Nothing);
}

/// The word path's scores are reciprocal-rank scores, about 0.016: no floor, one vote each.
/// Mutation: apply the floor on `Words` -> `Nothing`.
#[test]
fn the_word_path_has_no_floor() {
    let ns = [
        n(0.0164, Some(a())),
        n(0.0161, Some(a())),
        n(0.0159, Some(b())),
    ];
    assert_eq!(
        vote(&ns, FindMatch::Words),
        Vote::Box {
            id: a(),
            likes: 2,
            of: 3
        }
    );
}

/// The placement's words are find's words: name, brand, the other values, the description.
/// Mutation: drop the brand branch from `term` -> the brand moves after "black".
#[test]
fn the_words_are_finds_words() {
    let properties = BTreeMap::from([
        ("brand".to_owned(), "Belkin".to_owned()),
        ("colour".to_owned(), "black".to_owned()),
    ]);
    assert_eq!(
        term(" HDMI cable ", "2 m, braided", &properties),
        "HDMI cable Belkin black 2 m, braided"
    );
    assert_eq!(term("", "", &BTreeMap::new()), "");
    assert_eq!(term("a\u{0}b", "", &BTreeMap::new()), "ab");
}
