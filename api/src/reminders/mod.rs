//! Reminders (docs/superpowers/specs/2026-12-25-reminders.md): a digest a day of warranties ending
//! soon and maintenance tasks due, over email, ntfy or a webhook.

pub mod deliver;
pub mod digest;
pub mod due;
pub mod maintenance;
pub mod settings;
pub mod sweep;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(settings::get_reminders, settings::put_reminders))
        .routes(routes!(settings::test_reminders))
        .routes(routes!(maintenance::list_tasks, maintenance::create_task))
        .routes(routes!(maintenance::update_task, maintenance::delete_task))
        .routes(routes!(maintenance::done_task))
}
