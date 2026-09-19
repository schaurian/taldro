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
    /// Which AI features this server has. `drafts`, `ask` and `generic` all false means no
    /// provider is configured, which is the mode a client shows no AI at all in; `smart_search`
    /// is independent of a provider and may be true beside them.
    pub ai: AiInfo,
}

/// Which AI features this server has. Four booleans and nothing else: a client draws a button or
/// it does not, and nothing here says which provider or which model -- that is the operator's
/// business, and `generic` is the only part of it anyone needs.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiInfo {
    /// Whether `POST /inventories/{inv}/ai/draft` exists on this server.
    pub drafts: bool,
    /// Whether "ask taldro" exists. Still false here: the route is published and answers 501
    /// until the implementation lands, and a client that drew a chat would draw a broken one.
    pub ask: bool,
    /// Whether this server searches by meaning, so a client knows whether to draw the "by
    /// meaning" section beneath the word matches at all. Independent of `drafts` and `ask` once
    /// it is real: embeddings need no provider and nothing leaves the server.
    ///
    /// Still false here, for the same reason `ask` is: `GET /inventories/{inv}/search` is
    /// published and answers 501 until its implementation lands. A capability flag says the
    /// route WORKS, not that the code means to, and a client that drew the section against this
    /// document would draw a broken one. It becomes `config.embeddings` in the PR that makes the
    /// route real, and `ask` becomes `state.ai.is_some()` in the PR that makes that one real.
    pub smart_search: bool,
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
            smart_search: false,
            generic: state.config.ai.as_ref().is_some_and(|ai| ai.generic),
        },
    })
}
