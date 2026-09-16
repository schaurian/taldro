pub mod export;
pub mod extract;
pub mod handlers;
pub mod invites;
pub mod members;
pub mod model;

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
        .routes(routes!(members::list_members))
        .routes(routes!(members::update_member, members::remove_member))
        .routes(routes!(invites::list_invites, invites::create_invite))
        .routes(routes!(invites::revoke_invite))
        .routes(routes!(invites::preview_invite))
        .routes(routes!(invites::accept_invite))
}
