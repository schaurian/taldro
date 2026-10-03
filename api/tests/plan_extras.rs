//! The AI extras switch (#377, D10, coordinator ruling 1): every plan that sells AI gets receipts.

use taldro::ai::ledger::Kind;
use taldro::plan::extras::extras_allowed;
use taldro::plan::key::Plan;

/// Mutation (MA7): the `match` in `extras_allowed` becomes `!matches!(plan, Some(Plan::Home))` ->
/// Home is refused and the assertion fails.
#[test]
fn every_ai_plan_allows_extras() {
    for plan in [
        None,
        Some(Plan::Home),
        Some(Plan::Teams),
        Some(Plan::Enterprise),
    ] {
        assert!(extras_allowed(plan), "{plan:?}");
    }
}

/// Only a receipt is an extra; the draft, the question and the find are AI itself.
#[test]
fn a_receipt_is_the_one_extra() {
    assert!(Kind::Receipt.is_extra());
    assert_eq!(Kind::Receipt.as_str(), "receipt");
    for k in [Kind::Draft, Kind::Ask, Kind::Find] {
        assert!(!k.is_extra(), "{k:?}");
    }
}
