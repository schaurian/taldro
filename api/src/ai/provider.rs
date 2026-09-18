//! What an AI provider is, from the API's side: one call, one draft, and what the call cost.

use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use crate::ai::draft::RawDraft;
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

pub type DraftFuture<'a> =
    Pin<Box<dyn Future<Output = Result<(RawDraft, Usage), AiError>> + Send + 'a>>;

/// Something that drafts an item from one photograph: HTTP in every real process, the in-process
/// fake in the tests. A boxed future rather than an `async fn` in the trait, so the state can hold
/// it as `dyn AiProvider`, exactly as it holds `dyn Mailer`.
pub trait AiProvider: Send + Sync + 'static {
    /// The provider id written into every `ai_usage` row.
    fn name(&self) -> &'static str;
    /// The model id written into every `ai_usage` row and onto every draft.
    fn model(&self) -> &str;
    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a>;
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
