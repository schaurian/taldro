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
}

/// The server's public settings: its version, its registration mode, whether it sends mail.
/// Only these three values, deliberately.
#[utoipa::path(get, path = "/server", tag = "server",
    responses((status = 200, description = "The server's public settings", body = ServerInfo)))]
pub async fn server_info(State(state): State<AppState>) -> Json<ServerInfo> {
    Json(ServerInfo {
        version: crate::version().to_owned(),
        registration: state.config.registration,
        email: state.config.mail.is_some(),
    })
}
