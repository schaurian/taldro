pub mod duplicates;
pub mod generate;
pub mod handlers;
pub mod lookup;
pub mod model;
pub mod numbers;
pub mod placement;
pub mod purchase;
pub mod queries;
pub mod tags;
pub mod trash;
pub mod tree;
pub mod write;

use axum::extract::DefaultBodyLimit;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

/// `image_body_limit` is `Config::body_limit()`, the 13.4 MiB an image upload needs. Only item
/// create and update carry an image, so only they get it; every other route -- here and across
/// the API -- keeps the small default from `lib::build`, which is what stops a flood of large
/// bodies from buffering past the pod's memory limit. GET and DELETE on these two paths carry no
/// body, so the large limit never applies to them; it is set on the whole group because a body
/// limit gates the extractors, and only create and update run one.
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    let with_image = OpenApiRouter::new()
        .routes(routes!(handlers::list_items, handlers::create_item))
        .routes(routes!(
            handlers::get_item,
            handlers::update_item,
            trash::delete_item
        ))
        .layer(DefaultBodyLimit::max(image_body_limit));
    with_image
        .routes(routes!(handlers::generate_tag))
        .routes(routes!(trash::restore_item))
        .routes(routes!(trash::list_trash, trash::purge_all))
        .routes(routes!(trash::purge_item))
        .routes(routes!(lookup::lookup_in_inventory))
        .routes(routes!(crate::search::search))
        // #374. A sentence of words, never an image: the small default body limit, like search.
        .routes(routes!(placement::suggest_placement))
        // #378. Words, never an image: the small default body limit, like placement.
        .routes(routes!(duplicates::find_duplicates))
}

/// Routes that are not scoped to one inventory.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(lookup::lookup_everywhere))
}
