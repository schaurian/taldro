//! What the plan routes, `GET /me/ai` and `GET /server` say about plans.
//!
//! The contract of issue #186, published before the behaviour behind it so the two client lanes
//! can start against it (docs/superpowers/plans/2026-09-21-plans-api.md, PR 1). Every number here
//! comes from a verified key or from the ledger; nothing here is a plan table.

use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::plan::key;

/// The plan in force. `free` is not a key: it is what an account or a server has without one, and
/// what a lapsed or not-yet-valid key grants.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlanName {
    Free,
    Home,
    Teams,
    Enterprise,
}

impl From<key::Plan> for PlanName {
    fn from(plan: key::Plan) -> PlanName {
        match plan {
            key::Plan::Home => PlanName::Home,
            key::Plan::Teams => PlanName::Teams,
            key::Plan::Enterprise => PlanName::Enterprise,
        }
    }
}

/// Where the plan comes from: `instance` (the operator's `TALDRO_PLAN_KEY`), `account` (a key this
/// account redeemed), `none`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlanSource {
    Instance,
    Account,
    None,
}

/// Where now falls in the key's term: `grace` changes nothing, `lapsed` is Free, `not_yet_valid`
/// is Free until the term starts. `none` without a key.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum PlanStatus {
    Active,
    Grace,
    Lapsed,
    NotYetValid,
    None,
}

impl From<key::Status> for PlanStatus {
    fn from(status: key::Status) -> PlanStatus {
        match status {
            key::Status::Active => PlanStatus::Active,
            key::Status::Grace => PlanStatus::Grace,
            key::Status::Lapsed => PlanStatus::Lapsed,
            key::Status::NotYetValid => PlanStatus::NotYetValid,
        }
    }
}

/// What a seat is on this plan: a member who can write (`members`: Teams, Enterprise) or a person
/// who uses AI this period (`ai_users`: Home). The clients word the seat line from it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum SeatCount {
    Members,
    AiUsers,
}

/// How this server gets its plan. `instance`: one customer, whose key covers every account and
/// every inventory, and nothing to redeem. `account`: accounts redeem keys.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlanMode {
    Instance,
    Account,
}

/// The billing period that was paid. A year is one period and grants twelve months at once.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum BillingPeriod {
    Month,
    Year,
}

impl From<key::Period> for BillingPeriod {
    fn from(period: key::Period) -> BillingPeriod {
        match period {
            key::Period::Month => BillingPeriod::Month,
            key::Period::Year => BillingPeriod::Year,
        }
    }
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct SeatsDto {
    /// The seats the plan was sold with; `0` means unlimited.
    pub of: u32,
    pub used: u64,
    pub counts: SeatCount,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ItemsDto {
    /// `0` means unlimited.
    pub limit: u32,
    /// Items in every inventory this plan covers, the trash left out: the inventory list's
    /// `item_count`, summed.
    pub used: u64,
    /// Over the limit. New items, edits and restores are refused until the count is back under;
    /// deleting, the trash, members, invites and export still work, and nothing was deleted.
    pub read_only: bool,
}

/// The plan's AI, for the caller's bucket: the whole plan's when `pooled`, the caller's own when
/// the plan counts AI per person.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlanAiDto {
    pub pooled: bool,
    /// Actions per seat per month, even on a yearly plan.
    pub per_seat: u32,
    pub period: BillingPeriod,
    #[serde(with = "time::serde::rfc3339")]
    pub period_start: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub period_end: OffsetDateTime,
    /// When the next period's grant arrives; `null` when no later period of this term grants any.
    #[serde(with = "time::serde::rfc3339::option")]
    pub resets_at: Option<OffsetDateTime>,
    /// This period's grant; `null` with `rolled_over` and `remaining` when the allowance is
    /// unlimited.
    pub granted: Option<u64>,
    /// What earlier periods left that is still valid (a grant is valid in its own period and the
    /// three after it).
    pub rolled_over: Option<u64>,
    pub remaining: Option<u64>,
}

/// One key the caller holds. Several are possible: a household plan and a business plan.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct HeldPlanDto {
    pub key_id: String,
    pub plan: PlanName,
    pub licensee: String,
    pub status: PlanStatus,
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
}

/// The plan this account is under: the server's own in instance mode, else the strongest key the
/// account holds, else Free. Never the key itself: `key_id` names it.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlanDto {
    pub plan: PlanName,
    pub source: PlanSource,
    pub status: PlanStatus,
    /// Who the key was issued to, verbatim: the About line's "Licensed to …". `null` on Free with
    /// no key; set on a lapsed key, so a client can say whose plan expired.
    pub licensee: Option<String>,
    #[serde(with = "time::serde::rfc3339::option")]
    pub starts_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339::option")]
    pub expires_at: Option<OffsetDateTime>,
    /// The first instant the plan is no longer honoured: `expires_at` plus the key's grace.
    #[serde(with = "time::serde::rfc3339::option")]
    pub grace_until: Option<OffsetDateTime>,
    pub key_id: Option<String>,
    /// Whether this server accepts `POST /me/plan/redeem`; false in instance mode.
    pub redeemable: bool,
    /// `null` on Free.
    pub seats: Option<SeatsDto>,
    pub items: ItemsDto,
    /// `null` when the key sells no AI, when the server counts no AI (`all`), and on Free -- where
    /// the taste is in `GET /me/ai`.
    pub ai: Option<PlanAiDto>,
    /// Every key this account holds on this server, the one shown above included. Empty in
    /// instance mode.
    pub held: Vec<HeldPlanDto>,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct RedeemRequest {
    /// The key as it was mailed. Whitespace and line breaks anywhere in it are removed first:
    /// mail clients wrap lines.
    pub key: String,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct ReleaseQuery {
    /// Which of the caller's keys to release; omitted, the one `GET /me/plan` shows.
    pub key_id: Option<String>,
}

/// The one plan fact that is nobody's private business: a property of the deployment.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlansInfo {
    pub mode: PlanMode,
}

/// A plan's AI allowance for the caller's bucket, as the AI surfaces show it.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct AllowanceDto {
    /// `null` when the allowance is unlimited -- no counter to show, never "none left".
    pub remaining: Option<u64>,
    pub granted: Option<u64>,
    pub rolled_over: Option<u64>,
    pub pooled: bool,
    #[serde(with = "time::serde::rfc3339")]
    pub period_start: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub period_end: OffsetDateTime,
    /// When the next grant arrives: what "No AI actions left until …" names. `null` when no later
    /// period of this term grants any.
    #[serde(with = "time::serde::rfc3339::option")]
    pub resets_at: Option<OffsetDateTime>,
}

/// On a plan whose seats are the people who use AI (Home).
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct AiSeatDto {
    /// Whether the caller holds a seat this period.
    pub held: bool,
    pub of: u32,
    pub used: u64,
}

#[derive(Debug, Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Query)]
pub struct MyAiQuery {
    /// Narrows the answer to what pays for AI in this inventory. The caller must be a member.
    pub inventory: Option<Uuid>,
}
