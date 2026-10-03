//! Which plans get the AI extras (#377, D10, coordinator ruling 1).

use crate::plan::key::Plan;

/// Whether a plan that sells AI also gets the AI extras (receipts; bulk if it returns). One
/// switch for both. `None`: no plan covers (the taste, or an `all` server). Answers yes for every
/// plan today; gating an extra later is one arm here, refused as `403 plan_no_receipts` before any
/// row is written (`ai::ledger::reserve`).
pub fn extras_allowed(plan: Option<Plan>) -> bool {
    match plan {
        None | Some(Plan::Home | Plan::Teams | Plan::Enterprise) => true,
    }
}
