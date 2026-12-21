//! What an AI provider is, from the API's side: one call, its answer as text, and what it cost.

use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use crate::config::{AiConfig, AiProviderKind};

/// What one provider call cost, as the provider itself reported it. Never computed here: the
/// ledger's numbers have to be the ones the invoice will be built from.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Usage {
    pub input_tokens: i64,
    pub output_tokens: i64,
}

/// One image on its way to a provider: the file exactly as it was uploaded, and the type sniffed
/// from its own bytes rather than the one the client claimed.
pub struct Photo {
    pub mime: &'static str,
    pub bytes: Vec<u8>,
}

/// What went wrong with one provider call, told apart by the only question the ledger has to
/// answer: **did the provider accept the request?**
///
/// A request the provider accepted has usually been generated, and generated tokens are billed
/// whatever this API then made of the answer -- a client that gave up after 25 seconds does not
/// make a model stop writing. So only [`AiError::Refused`] hands the action back; everything else
/// is kept and counted. [`crate::ai::ledger::settle_failure`] is the one place that decides it.
#[derive(Debug, thiserror::Error)]
pub enum AiError {
    /// The provider demonstrably never accepted the request: a connect, DNS or TLS failure before
    /// any response, or a status it refused the request with (4xx, 5xx and 429 are not billed).
    /// Nothing can have been generated, so the reservation is released.
    #[error("{message}")]
    Refused { message: String },
    /// The provider accepted the request, answered, and the answer was not a draft: a body that
    /// did not parse, a refusal, content that is not the JSON the schema asked for, or a
    /// connection dropped mid-response. `message` is for the log and never for the caller.
    /// `usage` is `Some` exactly when the provider itself reported what it billed; `None` means
    /// the cost is UNKNOWN, which is not the same statement as free.
    #[error("{message}")]
    Upstream {
        message: String,
        usage: Option<Usage>,
    },
    /// The request was sent and nothing came back inside `TALDRO_AI_TIMEOUT`. The silence says
    /// nothing about whether an answer was generated, so the action stays spent.
    #[error("the provider did not answer within {0:?}")]
    Timeout(Duration),
}

impl AiError {
    /// What the provider said it billed, when it said anything at all. For every variant but
    /// [`AiError::Refused`] a `None` means "unknown"; there it means "nothing".
    pub fn usage(&self) -> Option<Usage> {
        match self {
            AiError::Upstream { usage, .. } => *usage,
            AiError::Refused { .. } | AiError::Timeout(_) => None,
        }
    }
}

/// What a failure of `send()` means for the ledger, shared by both clients so they cannot drift.
///
/// `send()` returns once the response head has arrived, so every error here happened before there
/// was a response -- but not all of them happened before there was a REQUEST. `is_connect()` is
/// the one that says so: no connection was established, so no byte of the request reached the
/// provider. A read timeout is the opposite case, and anything this code cannot name falls to the
/// rule: when in doubt, KEEP.
///
/// The order matters. A CONNECT timeout is both `is_connect()` and `is_timeout()`, and it is the
/// release case -- the request never went out.
pub(crate) fn classify_send(e: &reqwest::Error, timeout: Duration) -> AiError {
    if e.is_connect() {
        AiError::Refused {
            message: format!("the provider was not reachable: {e}"),
        }
    } else if e.is_timeout() {
        AiError::Timeout(timeout)
    } else {
        AiError::Upstream {
            message: format!("the request failed: {e}"),
            usage: None,
        }
    }
}

/// One call to a provider: the two turns, the photograph if there is one, and the schema the
/// answer is constrained to.
///
/// One request type and not two, because a question and a photograph ARE the same call with a
/// different schema and no image. Two methods would have meant two copies of the request builder,
/// the error mapping and the usage extraction in each of the two clients, which is two places for
/// a wire change to be applied to one of.
pub struct Completion<'a> {
    pub system: &'a str,
    pub user: &'a str,
    /// `Some` for a draft, `None` for a question. A client with no photo sends one content part.
    pub photo: Option<&'a Photo>,
    /// The JSON schema the answer must match, as the BYTES it will be sent as.
    ///
    /// A [`RawValue`](serde_json::value::RawValue) and not a `Value`, because the schema's key
    /// order is part of the contract with the model and a `Value` would sort it away the moment
    /// the request body is serialised -- see [`crate::ai::prompt::FIELD_ORDER`], where the
    /// measurement is: 150 output tokens and every property of a draft.
    pub schema: Box<serde_json::value::RawValue>,
    /// Which schema this is -- `draft` or `answer`. Not sent to either provider: it names the call
    /// in a log line and lets the test fake prove that each caller asked for its own schema.
    pub schema_name: &'static str,
    pub max_tokens: u32,
    /// A per-call override of the client's total timeout. `None` keeps `TALDRO_AI_TIMEOUT`; the
    /// bulk call, which writes up to twelve drafts in one answer, sets its own.
    pub timeout: Option<Duration>,
}

/// The raw JSON **text** the provider produced, and what the call cost. Text and not a parsed
/// shape: each caller parses its own, so a second schema is a second `serde` type in the module
/// that owns it and not a second method here.
pub type CompleteFuture<'a> =
    Pin<Box<dyn Future<Output = Result<(String, Usage), AiError>> + Send + 'a>>;

/// Something that answers one constrained completion: HTTP in every real process, the in-process
/// fake in the tests. A boxed future rather than an `async fn` in the trait, so the state can hold
/// it as `dyn AiProvider`, exactly as it holds `dyn Mailer`.
pub trait AiProvider: Send + Sync + 'static {
    /// The provider id written into every `ai_usage` row.
    fn name(&self) -> &'static str;
    /// The model id written into every `ai_usage` row and onto every draft.
    fn model(&self) -> &str;
    fn complete<'a>(&'a self, req: Completion<'a>) -> CompleteFuture<'a>;
}

/// The provider a real process runs on.
///
/// Fallible, because a configuration whose client cannot be built is a process that would boot,
/// look healthy, and answer 502 to every draft.
pub fn build(cfg: &AiConfig) -> anyhow::Result<Arc<dyn AiProvider>> {
    Ok(match cfg.provider {
        AiProviderKind::Anthropic => Arc::new(crate::ai::anthropic::AnthropicProvider::new(cfg)?),
        AiProviderKind::OpenAiCompatible => Arc::new(crate::ai::openai::OpenAiProvider::new(cfg)?),
    })
}

/// The shared client settings. One `reqwest::Client` per provider, built once: it owns the
/// connection pool, and building one per call would pay a TLS handshake on every photograph.
pub(crate) fn http_client(timeout: Duration) -> reqwest::Result<reqwest::Client> {
    crate::tls::client_builder()
        // The whole call, connect and body included. This is the deadline the configuration
        // names, and it is strictly below the request timeout so this is what fires first.
        .timeout(timeout)
        .connect_timeout(Duration::from_secs(5))
        .user_agent(concat!("taldro/", env!("CARGO_PKG_VERSION")))
        .build()
}

/// What goes into a log line about a provider's body. Providers answer with prose, with HTML from
/// a proxy in front of them, and occasionally with a page of it; a log line is for finding out
/// what happened, not for keeping a copy.
pub(crate) fn for_the_log(body: &str) -> String {
    body.chars().take(400).collect()
}
