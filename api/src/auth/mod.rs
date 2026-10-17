pub mod disposable;
pub mod dto;
pub mod email_change;
pub mod extract;
pub(crate) mod guard;
pub mod handlers;
pub mod password;
pub mod reset;
pub mod server_info;
pub mod set_password;
pub mod token;
pub mod tokens;
pub mod verify;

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
        .routes(routes!(verify::verify))
        .routes(routes!(verify::resend_verification))
        .routes(routes!(reset::forgot))
        .routes(routes!(reset::reset))
        .routes(routes!(email_change::change_email))
        .routes(routes!(handlers::list_tokens, tokens::create_token))
        .routes(routes!(handlers::revoke_token))
}
