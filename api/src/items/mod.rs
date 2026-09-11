pub mod handlers;
pub mod lookup;
pub mod model;
pub mod queries;
pub mod tags;
pub mod trash;
pub mod tree;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::list_items, handlers::create_item))
        .routes(routes!(
            handlers::get_item,
            handlers::update_item,
            trash::delete_item
        ))
        .routes(routes!(trash::restore_item))
        .routes(routes!(trash::list_trash, trash::purge_all))
        .routes(routes!(trash::purge_item))
        .routes(routes!(lookup::lookup_in_inventory))
}

/// Routes that are not scoped to one inventory.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(lookup::lookup_everywhere))
}
