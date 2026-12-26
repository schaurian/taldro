pub mod export;
pub mod extract;
pub mod handlers;
pub mod import;
pub mod invites;
pub mod mailbox;
pub mod members;
pub mod model;
pub mod report;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(
            handlers::list_inventories,
            handlers::create_inventory
        ))
        .routes(routes!(
            handlers::get_inventory,
            handlers::update_inventory,
            handlers::delete_inventory
        ))
        .routes(routes!(export::export_inventory))
        .routes(routes!(report::inventory_report))
        .merge(
            // Its own group, and its own body rules. Every other route in this crate takes a
            // document; this one takes up to a hundred megabytes of archive, which the handler
            // spools and counts itself -- so the outer `DefaultBodyLimit` is switched off here
            // rather than raised. A raw `Body` extractor never consults it anyway, and leaving a
            // number in the extensions that nothing enforces is worse than leaving none.
            OpenApiRouter::new()
                .routes(routes!(import::import_inventory))
                .routes(routes!(import::sheet::import_csv))
                .layer(axum::extract::DefaultBodyLimit::disable()),
        )
        .routes(routes!(members::list_members))
        .routes(routes!(members::update_member, members::remove_member))
        .routes(routes!(invites::list_invites, invites::create_invite))
        .routes(routes!(invites::revoke_invite))
        .routes(routes!(invites::preview_invite))
        .routes(routes!(invites::accept_invite))
}
