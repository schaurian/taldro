use axum::Json;
use axum::extract::State;
use serde::Serialize;

use crate::AppState;
use crate::ai::receipt::{self, ReceiptInputs};
use crate::config::Registration;
use crate::demo::DemoInfo;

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
    /// Which AI features this server has. `drafts`, `ask`, `find` and `generic` all false means
    /// no provider is configured, which is the mode a client shows no AI at all in;
    /// `smart_search` is independent of a provider and may be true beside them.
    pub ai: AiInfo,
    /// `null` unless this is a demo instance (`TALDRO_DEMO=on`), where it says how long a demo
    /// lives and how many AI actions it has. Always sent; declared optional so the apps' own
    /// fixtures keep compiling (they ignore it).
    #[schema(required = false)]
    pub demo: Option<DemoInfo>,
    /// How long this server keeps what it deletes on its own, so a client can say the real
    /// number instead of "after a while". Always sent; declared optional so the apps' own
    /// fixtures keep compiling.
    #[schema(required = false)]
    pub retention: RetentionInfo,
    /// Where this instance's privacy policy and help live. Always sent; declared optional so a
    /// client can tell a server older than the field (absent: keep its own built-in links) from
    /// one whose operator set none (present, with nulls: draw no link).
    #[schema(required = false)]
    pub legal: LegalInfo,
}

/// The operator's own links (`TALDRO_PRIVACY_URL`, `TALDRO_PRIVACY_AI_URL`,
/// `TALDRO_SUPPORT_EMAIL`). `null` means the operator set none, and a client draws no link rather
/// than taldro.com's, whose policy does not speak for this server.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LegalInfo {
    /// This instance's privacy policy, an http(s) URL.
    pub privacy_url: Option<String>,
    /// The part of it about the AI provider; the privacy policy itself unless set apart.
    pub ai_privacy_url: Option<String>,
    /// Where "Help & feedback" mails go. `null`: the taldro project's own address.
    pub support_email: Option<String>,
}

/// The two clocks the hourly job runs (`tasks::retention`), in days. `0` means the job is off
/// for that kind and nothing is ever removed automatically.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct RetentionInfo {
    /// Days an item stays in the trash before it is removed for good (`TALDRO_TRASH_RETENTION_DAYS`).
    /// `0`: kept until somebody empties the trash.
    pub trash_days: u32,
    /// Days an Ask conversation nobody has touched is kept (`TALDRO_AI_THREAD_RETENTION_DAYS`).
    /// `0`: kept until its owner deletes it.
    pub ask_thread_days: u32,
}

/// Which AI features this server has: booleans, and which receipt inputs ship. A client draws a
/// button or it does not, and nothing here says which provider or which model -- that is the
/// operator's business, and `generic` is the only part of it anyone needs.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiInfo {
    /// Whether `POST /inventories/{inv}/ai/draft` exists on this server.
    pub drafts: bool,
    /// Whether `POST /inventories/{inv}/ai/find` exists on this server: Look up's **AI photo**
    /// option, which drafts a photograph and matches the draft against this inventory (#342).
    ///
    /// The same value as `drafts` today -- both are "a provider is configured" -- and a field of
    /// its own so the two can be gated apart without a client change. The Look up screen depends
    /// on `find` and the create form on `drafts`: the day anything gates one and not the other --
    /// a provider whose model cannot see, an operator switch --
    /// must be a change in one server and not in three clients.
    pub find: bool,
    /// Whether "ask taldro" exists on this server: true exactly when a provider is configured.
    /// Not affected by `smart_search` -- ask with embeddings off is ask working, on a narrower
    /// retrieval, and a client draws the same chat either way.
    pub ask: bool,
    /// Whether this server searches by meaning, so a client knows whether to draw the "by
    /// meaning" section beneath the word matches at all. Independent of `drafts` and `ask` once
    /// it is real: embeddings need no provider and nothing leaves the server.
    ///
    /// It is `TALDRO_EMBEDDINGS` and nothing else: a server with no provider at all still
    /// searches by meaning, because embeddings are computed here and never leave.
    pub smart_search: bool,
    /// Whether the apps should show the "generic model" label beside AI results.
    pub generic: bool,
    /// Whether `POST /inventories/{inv}/ai/receipt` reads receipts on this server: a provider is
    /// configured and at least one input in `receipt_inputs` ships (#377). Declared optional so
    /// the clients' own fixtures still compile; always sent.
    #[schema(required = false)]
    pub receipts: bool,
    /// Which receipt inputs ship, as the calibration measured them: a client offers exactly
    /// these. Always sent, whether or not `receipts` is true.
    #[schema(required = false)]
    pub receipt_inputs: ReceiptInputs,
    /// Whether an editor's ask may propose changes (`TALDRO_AI_ACTIONS`).
    pub actions: bool,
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
            find: state.ai.is_some(),
            ask: state.ai.is_some(),
            smart_search: state.config.embeddings,
            generic: state.config.ai.as_ref().is_some_and(|ai| ai.generic),
            receipts: state.ai.is_some() && receipt::INPUTS.ships_something(),
            receipt_inputs: receipt::INPUTS,
            actions: state.config.ai.as_ref().is_some_and(|a| a.actions),
        },
        demo: DemoInfo::of(&state.config),
        retention: RetentionInfo {
            trash_days: state.config.trash_retention_days,
            ask_thread_days: state.config.ai_thread_retention_days,
        },
        legal: LegalInfo {
            privacy_url: state.config.legal.privacy_url.clone(),
            ai_privacy_url: state.config.legal.ai_privacy_url.clone(),
            support_email: state.config.legal.support_email.clone(),
        },
    })
}
