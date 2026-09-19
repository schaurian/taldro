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

#[derive(Debug, thiserror::Error)]
pub enum AiError {
    /// The provider answered and it was not a draft: a non-2xx status, a body that did not parse,
    /// a refusal, or content that is not the JSON the schema asked for. `message` is for the log
    /// and never for the caller. `usage` is `Some` exactly when the call was billed -- a 200 that
    /// produced no draft still cost tokens, and the ledger has to say so.
    #[error("{message}")]
    Upstream {
        message: String,
        usage: Option<Usage>,
    },
    /// Nothing came back inside `TALDRO_AI_TIMEOUT`. Nothing is billed for a request whose answer
    /// never arrived, so it carries no usage and the allowance is handed back.
    #[error("the provider did not answer within {0:?}")]
    Timeout(Duration),
}

impl AiError {
    pub fn usage(&self) -> Option<Usage> {
        match self {
            AiError::Upstream { usage, .. } => *usage,
            AiError::Timeout(_) => None,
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
    reqwest::Client::builder()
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
