pub mod extract;
pub mod handlers;
pub mod invites;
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
}
