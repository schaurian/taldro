//! Any OpenAI-compatible host: Ollama, vLLM, llama.cpp's server, a hosted endpoint. One POST to
//! the configured chat-completions URL, the image as a data URL, and `response_format`
//! `json_object` -- the one format every such host understands. The schema itself rides in the
//! prompt, which is what makes the same prompt work on a host that constrains nothing.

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

pub struct OpenAiProvider {
    http: reqwest::Client,
    endpoint: String,
    api_key: Option<String>,
    model: String,
    timeout: Duration,
}

impl OpenAiProvider {
    pub fn new(cfg: &AiConfig) -> anyhow::Result<OpenAiProvider> {
        Ok(OpenAiProvider {
            http: http_client(cfg.timeout)?,
            endpoint: cfg.endpoint.clone(),
            api_key: cfg.api_key.clone(),
            model: cfg.model.clone(),
            timeout: cfg.timeout,
        })
    }
}

#[derive(Serialize)]
struct Request<'a> {
    model: &'a str,
    max_tokens: u32,
    response_format: ResponseFormat,
    messages: [Message<'a>; 2],
}

#[derive(Serialize)]
struct ResponseFormat {
    #[serde(rename = "type")]
    kind: &'static str,
}

#[derive(Serialize)]
#[serde(untagged)]
enum Message<'a> {
    Text {
        role: &'static str,
        content: &'a str,
    },
    Parts {
        role: &'static str,
        content: [Part<'a>; 2],
    },
}

#[derive(Serialize)]
#[serde(tag = "type")]
enum Part<'a> {
    #[serde(rename = "text")]
    Text { text: &'a str },
    #[serde(rename = "image_url")]
    ImageUrl { image_url: ImageUrl },
}

#[derive(Serialize)]
struct ImageUrl {
    url: String,
}

fn request_body<'a>(model: &'a str, system: &'a str, user: &'a str, photo: &Photo) -> Request<'a> {
    Request {
        model,
        max_tokens: prompt::MAX_TOKENS,
        response_format: ResponseFormat {
            kind: "json_object",
        },
        messages: [
            Message::Text {
                role: "system",
                content: system,
            },
            Message::Parts {
                role: "user",
                content: [
                    Part::Text { text: user },
                    Part::ImageUrl {
                        image_url: ImageUrl {
                            url: format!(
                                "data:{};base64,{}",
                                photo.mime,
                                STANDARD.encode(&photo.bytes)
                            ),
                        },
                    },
                ],
            },
        ],
    }
}

#[derive(Deserialize)]
struct Answer {
    #[serde(default)]
    choices: Vec<Choice>,
    #[serde(default)]
    usage: Option<AnswerUsage>,
}

#[derive(Deserialize)]
struct Choice {
    message: ChoiceMessage,
}

#[derive(Deserialize)]
struct ChoiceMessage {
    #[serde(default)]
    content: String,
}

#[derive(Deserialize)]
struct AnswerUsage {
    #[serde(default)]
    prompt_tokens: i64,
    #[serde(default)]
    completion_tokens: i64,
}

/// A local model that was asked for JSON and answered with a fenced code block is the commonest
/// failure of this path, and it is one character of repair rather than a spent draft.
fn unfence(text: &str) -> &str {
    let text = text.trim();
    let Some(rest) = text.strip_prefix("```") else {
        return text;
    };
    let rest = rest.strip_prefix("json").unwrap_or(rest);
    rest.trim().trim_end_matches("```").trim()
}

fn parse_response(body: &str) -> Result<(RawDraft, Usage), AiError> {
    let answer: Answer = serde_json::from_str(body).map_err(|e| AiError::Upstream {
        message: format!(
            "the answer is not a chat completion ({e}): {}",
            for_the_log(body)
        ),
        usage: None,
    })?;
    // A host that reports nothing is still a host: zeroes are the honest ledger entry, and the
    // draft is worth having.
    let usage = answer.usage.map_or(Usage::default(), |u| Usage {
        input_tokens: u.prompt_tokens,
        output_tokens: u.completion_tokens,
    });
    let content = answer
        .choices
        .into_iter()
        .next()
        .map(|c| c.message.content)
        .ok_or_else(|| AiError::Upstream {
            message: "the answer has no choice".to_owned(),
            usage: Some(usage),
        })?;
    let raw =
        serde_json::from_str::<RawDraft>(unfence(&content)).map_err(|e| AiError::Upstream {
            message: format!(
                "the message is not a draft ({e}): {}",
                for_the_log(&content)
            ),
            usage: Some(usage),
        })?;
    Ok((raw, usage))
}

impl AiProvider for OpenAiProvider {
    fn name(&self) -> &'static str {
        "openai-compatible"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, system: &'a str, user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            let mut request = self.http.post(&self.endpoint).json(&request_body(
                &self.model,
                system,
                user,
                photo,
            ));
            if let Some(key) = &self.api_key {
                request = request.bearer_auth(key);
            }
            let response = request.send().await.map_err(|e| {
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

    /// The chat-completions shape every OpenAI-compatible host takes, Ollama included: the system
    /// turn as its own message, the image as a data URL beside the text, and `json_object` rather
    /// than a schema -- `json_schema` is the newer field and a host that does not know it answers
    /// 400, while the schema is in the prompt for every host either way.
    /// Mutation: send the image as `{"type":"image","source":...}` -> the `image_url` fails.
    #[test]
    fn the_request_is_the_chat_completions_shape() {
        let photo = Photo {
            mime: "image/png",
            bytes: vec![1, 2, 3],
        };
        let v = serde_json::to_value(request_body("llava", "sys", "usr", &photo)).unwrap();
        assert_eq!(v["model"], "llava");
        assert_eq!(v["max_tokens"], crate::ai::prompt::MAX_TOKENS);
        assert_eq!(v["response_format"]["type"], "json_object");
        assert_eq!(v["messages"][0]["role"], "system");
        assert_eq!(v["messages"][0]["content"], "sys");
        assert_eq!(v["messages"][1]["role"], "user");
        assert_eq!(v["messages"][1]["content"][0]["type"], "text");
        assert_eq!(v["messages"][1]["content"][0]["text"], "usr");
        assert_eq!(v["messages"][1]["content"][1]["type"], "image_url");
        assert_eq!(
            v["messages"][1]["content"][1]["image_url"]["url"],
            "data:image/png;base64,AQID"
        );
    }

    /// The answer, and the two names the same two counts go by here.
    /// Mutation: read `usage.input_tokens` -> the `Usage` assertion fails.
    #[test]
    fn the_response_yields_a_draft_and_its_two_token_counts() {
        let ok = r#"{"id":"chatcmpl-1","choices":[{"index":0,"finish_reason":"stop",
            "message":{"role":"assistant","content":"{\"name\":\"Cordless drill\"}"}}],
            "usage":{"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280}}"#;
        let (raw, usage) = parse_response(ok).expect("a draft");
        assert_eq!(raw.name, "Cordless drill");
        assert_eq!(
            usage,
            Usage {
                input_tokens: 1200,
                output_tokens: 80
            }
        );

        // A host that reports no usage at all is still a host: the draft is worth having and the
        // ledger row is worth writing, with the zeroes that are the honest answer.
        let no_usage = r#"{"choices":[{"message":{"content":"{\"name\":\"Hammer\"}"}}]}"#;
        assert_eq!(
            parse_response(no_usage).expect("a draft").1,
            Usage::default()
        );

        assert!(
            parse_response(r#"{"choices":[]}"#).is_err(),
            "no choice is no draft"
        );
        let fenced = r#"{"choices":[{"message":{"content":"```json\n{\"name\":\"Saw\"}\n```"}}]}"#;
        assert_eq!(
            parse_response(fenced).expect("a draft").0.name,
            "Saw",
            "a local model fencing its JSON is the commonest failure there is"
        );
    }
}
