pub mod dto;
pub mod extract;
pub mod handlers;
pub mod password;
pub mod server_info;
pub mod token;
pub mod tokens;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(server_info::server_info))
        .routes(routes!(handlers::register))
        .routes(routes!(handlers::login))
        .routes(routes!(handlers::logout))
        .routes(routes!(
            handlers::me,
            handlers::update_me,
            handlers::delete_me
        ))
        .routes(routes!(handlers::change_password))
        .routes(routes!(handlers::list_tokens))
        .routes(routes!(handlers::revoke_token))
}
