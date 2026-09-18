use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::config::Registration;

/// What a client needs before it has an account: which actions to offer at all.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ServerInfo {
    /// The version the binary reports; the same string as this document's `info.version`.
    pub version: String,
    /// `invite`: registration needs an invite code, so a client shows the invite flow rather
    /// than a "Register" link.
    pub registration: Registration,
    /// Whether this server sends mail. "Forgot password?", "Resend verification" and "Change
    /// email" exist only when it does.
    ///
    /// The configuration, not the relay's reachability: a client asking this is deciding whether
    /// to draw a button, and whether the relay happens to be up is what the request that button
    /// makes finds out. Probing it here would put an SMTP dial on an anonymous route.
    pub email: bool,
    /// Which AI features this server has. All three false means no provider is configured, which
    /// is the mode a client shows no AI at all in.
    pub ai: AiInfo,
}

/// Which AI features this server has. Three booleans and nothing else: a client draws a button or
/// it does not, and nothing here says which provider or which model -- that is the operator's
/// business, and `generic` is the only part of it anyone needs.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiInfo {
    /// Whether `POST /inventories/{inv}/ai/draft` exists on this server.
    pub drafts: bool,
    /// Whether "ask taldro" exists. Always false in this release: the endpoint is not built, and
    /// a client that drew a chat would draw one that answers 404.
    pub ask: bool,
    /// Whether the apps should show the "generic model" label beside AI results.
    pub generic: bool,
}

/// The server's public settings: its version, its registration mode, whether it sends mail, and
/// which AI features it has. Only these values, deliberately.
#[utoipa::path(get, path = "/server", tag = "server",
    responses((status = 200, description = "The server's public settings", body = ServerInfo)))]
pub async fn server_info(State(state): State<AppState>) -> Json<ServerInfo> {
    Json(ServerInfo {
        version: crate::version().to_owned(),
        registration: state.config.registration,
        email: state.config.mail.is_some(),
        ai: AiInfo {
            drafts: state.ai.is_some(),
            // Not in this release; a literal, not a setting, so nothing can switch it on by
            // accident before the endpoint exists.
            ask: false,
            generic: state.config.ai.as_ref().is_some_and(|ai| ai.generic),
        },
    })
}
