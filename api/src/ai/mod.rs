//! Autofill from photo: the provider switch, the prompt, the draft, and the ledger every provider
//! call is written into.

use axum::extract::DefaultBodyLimit;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub mod actions;
pub mod anthropic;
pub mod ask;
pub mod bulk;
pub mod consent;
pub mod draft;
pub mod embed;
pub mod fake;
pub mod find;
pub mod handlers;
pub mod ledger;
pub mod limit;
pub mod openai;
pub mod prompt;
pub mod provider;
pub mod receipt;
pub mod retention;
pub mod retrieve;
pub mod schema;
pub mod threads;

/// `image_body_limit` is `Config::body_limit()`, the same limit item create and update carry: a
/// draft is sent the same compressed JPEG an item is, so it needs the same room and nothing else
/// on this router does.
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::draft))
        // A find carries the same photograph a draft does, so it wants the same room and belongs
        // on the same router. It is deliberately NOT on `text_routes`.
        .routes(routes!(find::find))
        // A receipt (#377) is a photo, a PDF of up to 5 MiB or pasted text: the image's room.
        .routes(routes!(receipt::read_receipt))
        .layer(DefaultBodyLimit::max(image_body_limit))
}

/// The routes that are not scoped to one inventory, which keep the small default body limit.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::my_ai))
        .routes(routes!(
            consent::grant_ai_consent,
            consent::revoke_ai_consent
        ))
}

/// The AI routes that carry no image and keep the small default body limit. `ask` is here and
/// `draft` is not, deliberately: a question is a sentence, and a route that would accept a
/// megabyte of it is a route that pays to have a megabyte of it tokenised.
pub fn text_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(ask::ask))
        .routes(routes!(threads::list_threads, threads::delete_threads))
        .routes(routes!(threads::get_thread, threads::delete_thread))
        // Actions from Ask taldro (#460): a proposal is read, confirmed or cancelled, and a
        // confirmed change undone. None of them carries more than a list of picks.
        .routes(routes!(actions::handlers::get_proposal))
        .routes(routes!(actions::handlers::confirm_proposal))
        .routes(routes!(actions::handlers::cancel_proposal))
        .routes(routes!(actions::handlers::undo_change))
}
