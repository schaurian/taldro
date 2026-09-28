//! The vote, without a database: which neighbours count, how much, and when nobody wins.

use std::collections::BTreeMap;

use taldro::ai::find::{FindMatch, term};
use taldro::items::placement::{NEIGHBOUR_FLOOR, Neighbour, Vote, vote};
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

/// The owner's cables: most of the things most like this are in one box, and the answer says how
/// many of how many.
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
            likes: 3,
            of: 4
        }
    );
}

/// Below the floor a neighbour is noise, not a like: an item the inventory does not hold still
/// scores 0.80-0.87 against the nearest thing it does (the find calibration).
/// Mutation (MP8): drop the floor filter -> `Box { a, 3, 3 }` where `Nothing` was expected.
#[test]
fn below_the_floor_nothing_votes() {
    let low = NEIGHBOUR_FLOOR - 0.01;
    let ns = [n(low, Some(a())), n(low, Some(a())), n(low, Some(a()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
}

/// Half is a tie, and a tie is not a place.
/// Mutation (MP9): drop the `weight <= total * MAJORITY` test -> `Box { a, 2, 4 }`.
#[test]
fn a_split_neighbourhood_decides_nothing() {
    let ns = [
        n(0.99, Some(a())),
        n(0.99, Some(b())),
        n(0.99, Some(a())),
        n(0.99, Some(b())),
    ];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
}

/// One neighbour is an anecdote.
/// Mutation (MP10): `MIN_LIKES = 1` -> `Box { a, 1, 1 }`.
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
