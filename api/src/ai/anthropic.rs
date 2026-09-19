//! The Anthropic Messages API: `POST /v1/messages`, one image block, one text block, and the
//! answer constrained to the draft schema. Shapes taken from the Messages API reference, not from
//! memory: `x-api-key` and `anthropic-version: 2023-06-01` are required headers, the image is a
//! base64 `source` with its media type, structured output is `output_config.format`, and the two
//! token counts are `usage.input_tokens` and `usage.output_tokens`.

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use serde::{Deserialize, Serialize};
use std::time::Duration;

use crate::ai::draft::RawDraft;
use crate::ai::prompt;
use crate::ai::provider::{
    AiError, AiProvider, DraftFuture, Photo, Usage, for_the_log, http_client,
};
use crate::config::AiConfig;

/// The API version this crate's request and response types were written against. A pinned string,
/// because the header is what stops a future wire change from arriving unannounced.
pub const API_VERSION: &str = "2023-06-01";

pub struct AnthropicProvider {
    http: reqwest::Client,
    endpoint: String,
    api_key: String,
    model: String,
    timeout: Duration,
}

impl AnthropicProvider {
    pub fn new(cfg: &AiConfig) -> anyhow::Result<AnthropicProvider> {
        Ok(AnthropicProvider {
            http: http_client(cfg.timeout)?,
            endpoint: cfg.endpoint.clone(),
            api_key: cfg
                .api_key
                .clone()
                .ok_or_else(|| anyhow::anyhow!("the anthropic provider needs TALDRO_AI_API_KEY"))?,
            model: cfg.model.clone(),
            timeout: cfg.timeout,
        })
    }
}

#[derive(Serialize)]
struct Request<'a> {
    model: &'a str,
    max_tokens: u32,
    system: &'a str,
    messages: [Message<'a>; 1],
    /// Off, deliberately. A draft is a short extraction from one image; thinking would spend
    /// billed output tokens and seconds against a deadline that has to stay under 30 s, and there
    /// is nothing here to reason about that the schema does not already state.
    thinking: Thinking,
    output_config: OutputConfig,
}

#[derive(Serialize)]
struct Thinking {
    #[serde(rename = "type")]
    kind: &'static str,
}

#[derive(Serialize)]
struct OutputConfig {
    format: Format,
}

#[derive(Serialize)]
struct Format {
    #[serde(rename = "type")]
    kind: &'static str,
    /// A `RawValue`, not a `Value`: the schema's KEY ORDER is part of the contract with the model
    /// (see `prompt::FIELD_ORDER`) and a `Value` would sort it away when this struct is serialised.
    schema: Box<serde_json::value::RawValue>,
}

#[derive(Serialize)]
struct Message<'a> {
    role: &'static str,
    content: [Content<'a>; 2],
}

#[derive(Serialize)]
#[serde(tag = "type")]
enum Content<'a> {
    /// First, before the text: the reference puts the image ahead of the question it is about.
    #[serde(rename = "image")]
    Image { source: Source },
    #[serde(rename = "text")]
    Text { text: &'a str },
}

#[derive(Serialize)]
struct Source {
    #[serde(rename = "type")]
    kind: &'static str,
    media_type: &'static str,
    data: String,
}

fn request_body<'a>(model: &'a str, system: &'a str, user: &'a str, photo: &Photo) -> Request<'a> {
    Request {
        model,
        max_tokens: prompt::MAX_TOKENS,
        system,
        messages: [Message {
            role: "user",
            content: [
                Content::Image {
                    source: Source {
                        kind: "base64",
                        media_type: photo.mime,
                        data: STANDARD.encode(&photo.bytes),
                    },
                },
                Content::Text { text: user },
            ],
        }],
        thinking: Thinking { kind: "disabled" },
        output_config: OutputConfig {
            format: Format {
                kind: "json_schema",
                schema: prompt::schema(),
            },
        },
    }
}

#[derive(Deserialize)]
struct Answer {
    #[serde(default)]
    content: Vec<Block>,
    #[serde(default)]
    stop_reason: Option<String>,
    usage: AnswerUsage,
}

#[derive(Deserialize)]
#[serde(tag = "type")]
enum Block {
    #[serde(rename = "text")]
    Text { text: String },
    /// Any other block type the API may add. Ignored rather than refused: a new block beside the
    /// text is not a failed draft.
    #[serde(other)]
    Other,
}

#[derive(Deserialize)]
struct AnswerUsage {
    input_tokens: i64,
    output_tokens: i64,
}

fn parse_response(body: &str) -> Result<(RawDraft, Usage), AiError> {
    let answer: Answer = serde_json::from_str(body).map_err(|e| AiError::Upstream {
        message: format!(
            "the answer is not a Messages response ({e}): {}",
            for_the_log(body)
        ),
        usage: None,
    })?;
    let usage = Usage {
        input_tokens: answer.usage.input_tokens,
        output_tokens: answer.usage.output_tokens,
    };
    let stop = answer.stop_reason.as_deref().unwrap_or("");
    if stop == "refusal" || stop == "max_tokens" {
        // Both cost tokens and neither produced a draft, which is exactly the case the ledger
        // keeps a row for: the call was billed whatever the caller got.
        return Err(AiError::Upstream {
            message: format!("stop_reason {stop}"),
            usage: Some(usage),
        });
    }
    let text = answer
        .content
        .into_iter()
        .find_map(|b| match b {
            Block::Text { text } => Some(text),
            Block::Other => None,
        })
        .ok_or_else(|| AiError::Upstream {
            message: "the answer has no text block".to_owned(),
            usage: Some(usage),
        })?;
    let raw = serde_json::from_str::<RawDraft>(&text).map_err(|e| AiError::Upstream {
        message: format!(
            "the text block is not a draft ({e}): {}",
            for_the_log(&text)
        ),
        usage: Some(usage),
    })?;
    Ok((raw, usage))
}

impl AiProvider for AnthropicProvider {
    fn name(&self) -> &'static str {
        "anthropic"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            let response = self
                .http
                .post(&self.endpoint)
                .header("x-api-key", &self.api_key)
                .header("anthropic-version", API_VERSION)
                .json(&request_body(&self.model, system, user, photo))
                .send()
                .await
                .map_err(|e| {
                    if e.is_timeout() {
                        AiError::Timeout(self.timeout)
                    } else {
                        AiError::Upstream {
                            message: format!("the request failed: {e}"),
                            usage: None,
                        }
                    }
                })?;
            let status = response.status();
            let body = response.text().await.unwrap_or_default();
            if !status.is_success() {
                // A non-2xx is not a billed call: no tokens were spent, so the allowance goes
                // back and the row is released.
                return Err(AiError::Upstream {
                    message: format!("the provider answered {status}: {}", for_the_log(&body)),
                    usage: None,
                });
            }
            parse_response(&body)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The Messages API request, field by field, because every one of them is a 400 or a wrong
    /// answer when it is missing: the image block before the text block, the base64 source with
    /// the sniffed media type, the system turn as a top-level field, the schema in
    /// `output_config.format`, and thinking switched off -- a draft is a short extraction, and
    /// thinking would spend billed output tokens and seconds against a 25 s deadline.
    /// Mutation: send the photo as `{"type":"text"}` -> the `source` assertion fails.
    #[test]
    fn the_request_is_the_messages_api_shape() {
        let photo = Photo {
            mime: "image/jpeg",
            bytes: vec![1, 2, 3],
        };
        let body = request_body("claude-sonnet-5", "sys", "usr", &photo);
        let v = serde_json::to_value(&body).expect("serialises");
        assert_eq!(v["model"], "claude-sonnet-5");
        assert_eq!(v["max_tokens"], crate::ai::prompt::MAX_TOKENS);
        assert_eq!(v["system"], "sys");
        assert_eq!(v["thinking"]["type"], "disabled");
        assert_eq!(v["output_config"]["format"]["type"], "json_schema");
        assert_eq!(
            v["output_config"]["format"]["schema"],
            crate::ai::prompt::schema_value()
        );
        let content = &v["messages"][0]["content"];
        assert_eq!(v["messages"][0]["role"], "user");
        assert_eq!(content[0]["type"], "image");
        assert_eq!(content[0]["source"]["type"], "base64");
        assert_eq!(content[0]["source"]["media_type"], "image/jpeg");
        assert_eq!(content[0]["source"]["data"], "AQID");
        assert_eq!(content[1]["type"], "text");
        assert_eq!(content[1]["text"], "usr");
    }

    /// The response: the draft is the first text block's text, and the usage is the two counts
    /// the API bills on. A `refusal` or a `max_tokens` stop is a call that cost tokens and
    /// produced no draft -- the exact case the ledger has to keep a row for.
    /// Mutation: return `usage: None` for a refusal -> the `Some(Usage ...)` assertion fails.
    #[test]
    fn the_response_yields_a_draft_or_a_priced_failure() {
        let ok = r#"{"id":"msg_1","model":"claude-sonnet-5","stop_reason":"end_turn",
            "content":[{"type":"text","text":"{\"name\":\"Cordless drill\"}"}],
            "usage":{"input_tokens":1200,"output_tokens":80}}"#;
        let (raw, usage) = parse_response(ok).expect("a draft");
        assert_eq!(raw.name, "Cordless drill");
        assert_eq!(
            usage,
            Usage {
                input_tokens: 1200,
                output_tokens: 80
            }
        );

        let refused = r#"{"id":"msg_2","model":"claude-sonnet-5","stop_reason":"refusal",
            "content":[],"usage":{"input_tokens":1200,"output_tokens":4}}"#;
        let err = parse_response(refused).expect_err("not a draft");
        assert_eq!(
            err.usage(),
            Some(Usage {
                input_tokens: 1200,
                output_tokens: 4
            })
        );

        let cut = r#"{"id":"msg_3","model":"claude-sonnet-5","stop_reason":"max_tokens",
            "content":[{"type":"text","text":"{\"name\":\"Cord"}],
            "usage":{"input_tokens":1200,"output_tokens":1024}}"#;
        assert!(
            parse_response(cut).is_err(),
            "half a JSON object is not a draft"
        );

        let prose = r#"{"id":"msg_4","model":"claude-sonnet-5","stop_reason":"end_turn",
            "content":[{"type":"text","text":"I am afraid I cannot."}],
            "usage":{"input_tokens":1200,"output_tokens":9}}"#;
        let err = parse_response(prose).expect_err("not a draft");
        assert_eq!(
            err.usage(),
            Some(Usage {
                input_tokens: 1200,
                output_tokens: 9
            })
        );
    }
}
