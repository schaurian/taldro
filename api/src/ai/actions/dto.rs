//! The contract of actions from Ask taldro (issue #460): what a client reads to draw the card,
//! what it sends to confirm one, and what undo answers. Every name and path in here is read from
//! the database when the view is built, never taken from what the model wrote.

use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::ai::actions::OpKind;
use crate::ai::ask::AskItem;

/// Where a proposal stands. `expired` is computed from `expires_at`, not swept.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum ProposalState {
    Proposed,
    Confirmed,
    Cancelled,
    Expired,
}

/// Why one op cannot be done as it stands now. A client sends a blocked op's index in `skip`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum Blocked {
    NotFound,
    PlaceGone,
    Cycle,
    TagTaken,
    WouldGoBelowZero,
    OutOfRange,
}

/// Why undo left one item as it is.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum UndoLeft {
    ChangedSince,
    TagTaken,
    PlaceGone,
}

/// One line of the card. Names and paths are read from the database when the view is built.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct OpView {
    /// Position in the proposal; what `skip` and `picks` name.
    pub index: u32,
    pub op: OpKind,
    /// The items acted on; empty when `choices` is not.
    pub items: Vec<AskItem>,
    /// pick_one: exactly one of these is meant.
    pub choices: Vec<AskItem>,
    /// move / move_contents: the destination; null with `to_top` or `to_choices`.
    pub to: Option<AskItem>,
    pub to_top: bool,
    pub to_choices: Vec<AskItem>,
    /// The tag or the new name; "" otherwise.
    pub value: String,
    /// set_quantity: the target; change_quantity: the signed delta.
    pub amount: Option<i32>,
    /// Quantity ops on a single item: its quantity now.
    pub now_quantity: Option<i32>,
    /// move_contents: the things that move, as read at ask.
    pub contents: Vec<AskItem>,
    /// move_contents: contents.len(); trash: live things inside the item now.
    pub contents_count: u32,
    pub blocked: Option<Blocked>,
    /// tag_taken: the live holder.
    pub blocked_by: Option<AskItem>,
    /// add_tag: a trashed holder that yields the tag on confirm.
    pub yields_from: Option<AskItem>,
}

/// An item undo did not put back, and why.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LeftItem {
    pub item: AskItem,
    pub reason: UndoLeft,
}

/// The change a confirmed proposal made, and whether it was undone.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ChangeView {
    pub change_id: Uuid,
    /// Items written.
    pub count: u32,
    #[serde(with = "time::serde::rfc3339")]
    pub undo_until: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub undone_at: Option<OffsetDateTime>,
    pub left: Vec<LeftItem>,
}

/// A proposal as the card draws it, re-validated against the inventory as it is now.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ProposalView {
    pub id: Uuid,
    pub state: ProposalState,
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
    pub ops: Vec<OpView>,
    /// Set once confirmed.
    pub change: Option<ChangeView>,
}

/// Which stored choice was picked, and which ops are skipped. Nothing else is read.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ConfirmRequest {
    #[serde(default)]
    pub picks: Vec<Pick>,
    #[serde(default)]
    pub skip: Vec<u32>,
}

/// The choice made on one op: `item_id` from its `choices`, `to_id` from its `to_choices`.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct Pick {
    pub index: u32,
    pub item_id: Option<Uuid>,
    pub to_id: Option<Uuid>,
}

/// What undo put back (`undone`, item ids) and what it left as it is.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct UndoResult {
    pub undone: Vec<Uuid>,
    pub left: Vec<LeftItem>,
}
