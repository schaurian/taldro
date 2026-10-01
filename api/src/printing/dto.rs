//! The wire of label printing: the user routes and the agent routes. Every type here is in the
//! published document; nothing here reads the database.

use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use utoipa::ToSchema;
use uuid::Uuid;

use crate::items::model::Patch;
use crate::validate::Validator;

/// What goes on a label. With item numbering off, "number" means the name.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum LabelContent {
    QrAndNumber,
    QrOnly,
    NumberOnly,
}

impl LabelContent {
    pub fn as_str(self) -> &'static str {
        match self {
            LabelContent::QrAndNumber => "qr_and_number",
            LabelContent::QrOnly => "qr_only",
            LabelContent::NumberOnly => "number_only",
        }
    }

    pub fn parse(s: &str) -> Option<LabelContent> {
        match s {
            "qr_and_number" => Some(LabelContent::QrAndNumber),
            "qr_only" => Some(LabelContent::QrOnly),
            "number_only" => Some(LabelContent::NumberOnly),
            _ => None,
        }
    }
}

/// A continuous roll or tape (the API chooses the length) or die-cut labels of a fixed size.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum MediaKind {
    Continuous,
    DieCut,
}

impl MediaKind {
    pub fn as_str(self) -> &'static str {
        match self {
            MediaKind::Continuous => "continuous",
            MediaKind::DieCut => "die_cut",
        }
    }

    pub fn parse(s: &str) -> Option<MediaKind> {
        match s {
            "continuous" => Some(MediaKind::Continuous),
            "die_cut" => Some(MediaKind::DieCut),
            _ => None,
        }
    }
}

/// Where a printer's media came from: the printer's own sensor, the CUPS queue's configured
/// default, or the owner's choice on the settings page.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum MediaSource {
    Printer,
    Cups,
    Manual,
}

impl MediaSource {
    pub fn as_str(self) -> &'static str {
        match self {
            MediaSource::Printer => "printer",
            MediaSource::Cups => "cups",
            MediaSource::Manual => "manual",
        }
    }

    pub fn parse(s: &str) -> Option<MediaSource> {
        match s {
            "printer" => Some(MediaSource::Printer),
            "cups" => Some(MediaSource::Cups),
            "manual" => Some(MediaSource::Manual),
            _ => None,
        }
    }
}

/// `waiting` until its agent takes it, `sent` while the agent prints it, then `printed`,
/// `failed` or `cancelled`, which are final.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum JobState {
    Waiting,
    Sent,
    Printed,
    Failed,
    Cancelled,
}

impl JobState {
    pub fn parse(s: &str) -> Option<JobState> {
        match s {
            "waiting" => Some(JobState::Waiting),
            "sent" => Some(JobState::Sent),
            "printed" => Some(JobState::Printed),
            "failed" => Some(JobState::Failed),
            "cancelled" => Some(JobState::Cancelled),
            _ => None,
        }
    }
}

/// What an agent reports about a job it took.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum AgentOutcome {
    Printed,
    Failed,
    /// The loaded labels differ from the ones the job was drawn for; `media` is what is loaded.
    MediaChanged,
}

/// The labels loaded in a printer.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize, ToSchema)]
pub struct Media {
    /// Across the feed, in millimetres, 6 to 120.
    #[schema(minimum = 6, maximum = 120)]
    pub width_mm: f32,
    /// Along the feed, in millimetres, 6 to 300, for die-cut labels; null for a continuous roll
    /// or tape.
    #[schema(minimum = 6, maximum = 300)]
    pub length_mm: Option<f32>,
    pub kind: MediaKind,
    /// Where the printer cannot print, as the agent's CUPS reports it. Absent from an agent that
    /// does not know (or predates it): the renderer then assumes a conservative default for the
    /// width (`labels::fit::default_margins`).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub margins: Option<Margins>,
}

/// The unprintable border of a page, in millimetres: `left`/`right` across the feed, `top`/`bottom`
/// along it -- IPP's `media-*-margin` (hundredths of a millimetre there), for the page as fed.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize, ToSchema)]
pub struct Margins {
    #[schema(minimum = 0, maximum = 20)]
    pub top_mm: f32,
    #[schema(minimum = 0, maximum = 20)]
    pub bottom_mm: f32,
    #[schema(minimum = 0, maximum = 20)]
    pub left_mm: f32,
    #[schema(minimum = 0, maximum = 20)]
    pub right_mm: f32,
}

impl Media {
    /// Within bounds, and a length exactly when die-cut.
    pub fn validate(&self, v: &mut Validator, field: &str) {
        if !(6.0..=120.0).contains(&self.width_mm) {
            v.fail(&format!("{field}.width_mm"), "must be 6 to 120");
        }
        match (self.kind, self.length_mm) {
            (MediaKind::DieCut, Some(l)) if (6.0..=300.0).contains(&l) => {}
            (MediaKind::DieCut, _) => v.fail(
                &format!("{field}.length_mm"),
                "must be 6 to 300 for die-cut labels",
            ),
            (MediaKind::Continuous, None) => {}
            (MediaKind::Continuous, Some(_)) => v.fail(
                &format!("{field}.length_mm"),
                "must be null for a continuous roll",
            ),
        }
        if let Some(m) = self.margins {
            for (name, value) in [
                ("top_mm", m.top_mm),
                ("bottom_mm", m.bottom_mm),
                ("left_mm", m.left_mm),
                ("right_mm", m.right_mm),
            ] {
                if !(0.0..=20.0).contains(&value) {
                    v.fail(&format!("{field}.margins.{name}"), "must be 0 to 20");
                }
            }
        }
    }

    /// Whether `validate` would pass: labels a label printer takes, not an office printer's paper.
    pub fn in_range(&self) -> bool {
        let mut v = Validator::new();
        self.validate(&mut v, "media");
        v.finish().is_ok()
    }

    /// The same labels, within half a millimetre (decided question 11).
    pub fn same_as(&self, other: &Media) -> bool {
        const TOLERANCE: f32 = 0.5;
        self.kind == other.kind
            && (self.width_mm - other.width_mm).abs() <= TOLERANCE
            && match (self.length_mm, other.length_mm) {
                (None, None) => true,
                (Some(a), Some(b)) => (a - b).abs() <= TOLERANCE,
                _ => false,
            }
    }
}

/// A pairing code for `taldro-print pair <api url> <code>`.
#[derive(Debug, Serialize, ToSchema)]
pub struct Pairing {
    /// 8 characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`. Single use.
    pub code: String,
    /// Ten minutes after it was made.
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
    /// `TALDRO_PUBLIC_API_URL`, the address the agent must reach; null when the server does not
    /// know its own public address.
    pub api_url: Option<String>,
}

/// A CUPS queue an agent reported.
#[derive(Debug, Clone, Serialize, Deserialize, ToSchema)]
pub struct AgentQueue {
    pub queue: String,
    pub make_model: Option<String>,
    pub media: Option<Media>,
    pub media_source: Option<MediaSource>,
    /// The printer made from this queue, or null while nobody chose **Use this printer**.
    pub printer_id: Option<Uuid>,
}

/// A paired agent and what it last reported.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrinterAgent {
    pub id: Uuid,
    pub name: String,
    pub version: String,
    /// Its last request was less than 90 seconds ago.
    pub online: bool,
    #[serde(with = "time::serde::rfc3339::option")]
    pub last_seen_at: Option<OffsetDateTime>,
    pub queues: Vec<AgentQueue>,
}

/// A printer of the inventory: one CUPS queue of one agent.
#[derive(Debug, Serialize, ToSchema)]
pub struct Printer {
    pub id: Uuid,
    pub agent_id: Uuid,
    pub queue: String,
    pub name: String,
    /// The one the New item switch prints on. Exactly one printer of an inventory is the default.
    pub is_default: bool,
    pub content: LabelContent,
    pub show_name: bool,
    /// What is loaded: the agent's latest report, else the owner's choice, else null.
    pub media: Option<Media>,
    pub media_source: Option<MediaSource>,
    /// The owner's choice, used only while the agent reports no media.
    pub manual_media: Option<Media>,
    /// Its agent's last request was less than 90 seconds ago.
    pub online: bool,
    /// Whether the printer's content fits the loaded labels. False means every print answers
    /// `409 label_too_small`; the settings page says why.
    pub fits: bool,
    /// Jobs waiting for this printer.
    pub waiting: i64,
}

/// `GET /inventories/{inv}/printers`.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintersView {
    pub printers: Vec<Printer>,
    /// Agents that are paired and not revoked, with their reported queues.
    pub agents: Vec<PrinterAgent>,
    /// The web page where printers are set up, `<TALDRO_PUBLIC_UI_URL>/inv/<inv>/printers`; null
    /// without a public UI URL.
    pub setup_url: Option<String>,
}

/// **Use this printer**: a printer from an agent's reported queue.
#[derive(Debug, Deserialize, ToSchema)]
pub struct NewPrinter {
    pub agent_id: Uuid,
    /// One of the agent's reported queues.
    #[schema(min_length = 1, max_length = 127)]
    pub queue: String,
}

/// Any subset; absent fields stay as they are.
#[derive(Debug, Default, Deserialize, ToSchema)]
pub struct PrinterPatch {
    /// 1 to 100 characters.
    #[serde(default)]
    #[schema(value_type = String, required = false, min_length = 1, max_length = 100)]
    pub name: Patch<String>,
    /// Only `true`: make this the inventory's default. `false` is refused.
    #[serde(default)]
    #[schema(value_type = bool, required = false)]
    pub is_default: Patch<bool>,
    #[serde(default)]
    #[schema(value_type = LabelContent, required = false)]
    pub content: Patch<LabelContent>,
    #[serde(default)]
    #[schema(value_type = bool, required = false)]
    pub show_name: Patch<bool>,
    /// The labels loaded, for a printer whose agent reports none; `null` clears the choice.
    #[serde(default)]
    #[schema(value_type = Option<Media>, nullable, required = false)]
    pub manual_media: Patch<Media>,
}

/// One print job, as the clients and the settings page see it.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintJob {
    pub id: Uuid,
    pub printer_id: Uuid,
    pub printer_name: String,
    /// Null for a test print.
    pub item_id: Option<Uuid>,
    pub item_name: Option<String>,
    pub state: JobState,
    /// Why a job failed: CUPS's reason without its severity (`media-empty`, `offline`), or
    /// `media_changed`, `label_too_small`.
    pub reason: Option<String>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub sent_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339::option")]
    pub finished_at: Option<OffsetDateTime>,
}

/// A printer's waiting and recent jobs, newest first.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintJobs {
    pub jobs: Vec<PrintJob>,
}

/// `POST …/items/{id}/print`. Every field is optional: the default printer and its settings.
#[derive(Debug, Default, Deserialize, ToSchema)]
pub struct PrintRequest {
    pub printer_id: Option<Uuid>,
    pub content: Option<LabelContent>,
    pub show_name: Option<bool>,
    /// On a continuous roll, the QR code at the full printable width.
    pub large: Option<bool>,
}

/// The job a print created.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintQueued {
    pub job: PrintJob,
}

/// `POST /agent/pair`.
#[derive(Debug, Deserialize, ToSchema)]
pub struct PairRequest {
    /// Case and dashes do not matter.
    #[schema(min_length = 1, max_length = 32)]
    pub code: String,
    /// The agent's host name, shown on the settings page.
    #[schema(min_length = 1, max_length = 100)]
    pub agent_name: String,
    #[schema(min_length = 1, max_length = 40)]
    pub version: String,
}

/// The agent's credential, shown once.
#[derive(Debug, Serialize, ToSchema)]
pub struct PairResponse {
    pub agent_id: Uuid,
    /// `tpa_` and 43 characters. Accepted on `/api/v1/agent/*` only.
    pub credential: String,
    pub inventory_name: String,
}

/// One CUPS queue and what is loaded in it.
#[derive(Debug, Clone, Serialize, Deserialize, ToSchema)]
pub struct QueueReport {
    #[schema(min_length = 1, max_length = 127)]
    pub queue: String,
    #[schema(max_length = 200)]
    pub make_model: Option<String>,
    pub media: Option<Media>,
    /// `printer` or `cups`; required with `media`.
    pub media_source: Option<MediaSource>,
}

/// `PUT /agent/printers`: every queue the agent can print to, replacing the last report.
#[derive(Debug, Deserialize, ToSchema)]
pub struct QueuesReport {
    /// At most 50.
    pub queues: Vec<QueueReport>,
}

/// A job for the agent: the PDF and the media it was drawn for, nothing else.
#[derive(Debug, Serialize, ToSchema)]
pub struct AgentJob {
    pub job_id: Uuid,
    pub queue: String,
    pub media: Media,
    /// `manual` media cannot be checked by the agent; `printer` and `cups` can.
    pub media_source: MediaSource,
    /// The PDF page's length along the feed, in millimetres: the die-cut length, or the length the
    /// API chose on a roll. The agent names the CUPS media from it (`Custom.62x26mm`).
    pub page_length_mm: f32,
    /// One PDF page at the media's size.
    pub pdf_base64: String,
}

/// `POST /agent/jobs/{id}/result`.
#[derive(Debug, Deserialize, ToSchema)]
pub struct JobResult {
    pub state: AgentOutcome,
    /// With `failed`: 1 to 100 characters of `a-z`, `0-9`, `-`, `_`.
    pub reason: Option<String>,
    /// With `media_changed`: what is loaded now.
    pub media: Option<Media>,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn roll(w: f32) -> Media {
        Media {
            width_mm: w,
            length_mm: None,
            kind: MediaKind::Continuous,
            margins: None,
        }
    }

    #[test]
    fn media_is_the_same_within_half_a_millimetre_and_of_the_same_kind() {
        assert!(roll(62.0).same_as(&roll(62.4)));
        assert!(!roll(62.0).same_as(&roll(62.6)));
        let die = Media {
            width_mm: 29.0,
            length_mm: Some(90.0),
            kind: MediaKind::DieCut,
            margins: None,
        };
        assert!(!roll(29.0).same_as(&die));
        assert!(die.same_as(&Media {
            length_mm: Some(90.3),
            ..die
        }));
    }

    #[test]
    fn a_length_is_there_exactly_for_die_cut_labels() {
        let mut v = Validator::new();
        Media {
            width_mm: 62.0,
            length_mm: Some(30.0),
            kind: MediaKind::Continuous,
            margins: None,
        }
        .validate(&mut v, "media");
        Media {
            width_mm: 29.0,
            length_mm: None,
            kind: MediaKind::DieCut,
            margins: None,
        }
        .validate(&mut v, "media");
        Media {
            width_mm: 3.0,
            length_mm: None,
            kind: MediaKind::Continuous,
            margins: None,
        }
        .validate(&mut v, "media");
        assert!(v.finish().is_err());
        let mut ok = Validator::new();
        roll(62.0).validate(&mut ok, "media");
        assert!(ok.finish().is_ok());
    }
}
