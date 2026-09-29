//! Label printers: pairing, agents, printers and jobs (docs/superpowers/specs/2026-09-28-label-printers-design.md).
//!
//! taldro never connects to a printer. A print agent (`print-agent/`, `taldro-print`) on the
//! printer's network pairs with an inventory, reports the CUPS queues it can print to, long-polls
//! `GET /api/v1/agent/jobs/next` and hands each job's PDF to CUPS. The API draws every label
//! (`crate::labels`), so the design of a label never needs an agent update.

pub mod agent;
pub mod agent_auth;
pub mod dto;
pub mod jobs;
pub mod pairing;
pub mod printers;
pub mod sweep;
pub mod wake;

use serde::Deserialize;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::AppState;

/// `/inventories/{inv}/printers/{id}` and `/inventories/{inv}/printer-agents/{id}`.
#[derive(Debug, Deserialize)]
pub struct PrinterPath {
    pub inv: Uuid,
    pub id: Uuid,
}

/// `/inventories/{inv}/print-jobs/{job}`.
#[derive(Debug, Deserialize)]
pub struct JobPath {
    pub inv: Uuid,
    pub job: Uuid,
}

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(pairing::create_pairing))
        .routes(routes!(printers::list_printers, printers::use_printer))
        .routes(routes!(printers::update_printer, printers::delete_printer))
        .routes(routes!(printers::delete_agent))
        .routes(routes!(jobs::test_print))
        .routes(routes!(jobs::list_printer_jobs, jobs::cancel_all_jobs))
        .routes(routes!(jobs::get_print_job, jobs::cancel_job))
        .routes(routes!(jobs::print_item))
        .routes(routes!(agent::pair_agent))
        .routes(routes!(agent::report_queues))
        .routes(routes!(agent::next_job))
        .routes(routes!(agent::report_result))
}
