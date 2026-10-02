//! Any OpenAI-compatible host: Ollama, vLLM, llama.cpp's server, a hosted endpoint. One POST to
//! the configured chat-completions URL, the image as a data URL, and `response_format`
//! `json_object` -- the one format every such host understands. The schema itself rides in the
//! prompt, which is what makes the same prompt work on a host that constrains nothing.

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use serde::{Deserialize, Serialize};
use std::time::Duration;

use crate::ai::provider::{
    AiError, AiProvider, CompleteFuture, Completion, Usage, classify_send, for_the_log, http_client,
};
use crate::config::AiConfig;

pub struct OpenAiProvider {
    http: reqwest::Client,
    endpoint: String,
    api_key: Option<String>,
    model: String,
    timeout: Duration,
    /// `TALDRO_AI_EXTRA_BODY`, merged into every request body. Validated at boot to name no
    /// member [`Request`] writes (`config::AI_BODY_RESERVED`), so it adds and never overrides.
    extra_body: Option<serde_json::Map<String, serde_json::Value>>,
}

impl OpenAiProvider {
    pub fn new(cfg: &AiConfig) -> anyhow::Result<OpenAiProvider> {
        Ok(OpenAiProvider {
            http: http_client(cfg.timeout)?,
            endpoint: cfg.endpoint.clone(),
            api_key: cfg.api_key.clone(),
            model: cfg.model.clone(),
            timeout: cfg.timeout,
            extra_body: cfg.extra_body.clone(),
        })
    }
}

#[derive(Serialize)]
struct Request<'a> {
    model: &'a str,
    max_tokens: u32,
    response_format: ResponseFormat,
    messages: [Message; 2],
    /// The operator's own members, after taldro's: `chat_template_kwargs` for a Qwen-style model
    /// on llama.cpp or vLLM, say. Flattened, so they sit beside `model` and not under a key.
    #[serde(flatten)]
    extra: Option<&'a serde_json::Map<String, serde_json::Value>>,
}

#[derive(Serialize)]
struct ResponseFormat {
    #[serde(rename = "type")]
    kind: &'static str,
}

/// Owned strings rather than borrows, because the system turn is BUILT here -- the schema is
/// appended to it -- and a struct that borrowed it could not outlive the `format!`. One clone of a
/// prompt per HTTP request is nothing beside the request.
#[derive(Serialize)]
#[serde(untagged)]
enum Message {
    Text {
        role: &'static str,
        content: String,
    },
    Parts {
        role: &'static str,
        /// A `Vec` and not an array of two: a question carries one part and a draft two.
        content: Vec<Part>,
    },
}

#[derive(Serialize)]
#[serde(tag = "type")]
enum Part {
    #[serde(rename = "text")]
    Text { text: String },
    #[serde(rename = "image_url")]
    ImageUrl { image_url: ImageUrl },
}

#[derive(Serialize)]
struct ImageUrl {
    url: String,
}

fn request_body<'a>(
    model: &'a str,
    extra: Option<&'a serde_json::Map<String, serde_json::Value>>,
    req: &Completion<'_>,
) -> Request<'a> {
    // The schema rides in the system turn for an OpenAI-compatible host, because `json_object` is
    // the one response format every such host understands and it constrains the SHAPE and not the
    // FIELDS. It is appended rather than interpolated, so the prompt constants stay constants.
    let system = format!(
        "{}\nAnswer with JSON matching this schema:\n{}",
        req.system,
        req.schema.get()
    );
    let mut content = Vec::with_capacity(2);
    content.push(Part::Text {
        text: req.user.to_owned(),
    });
    if let Some(photo) = req.photo {
        content.push(Part::ImageUrl {
            image_url: ImageUrl {
                url: format!(
                    "data:{};base64,{}",
                    photo.mime,
                    STANDARD.encode(&photo.bytes)
                ),
            },
        });
    }
    Request {
        model,
        max_tokens: req.max_tokens,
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
                content,
            },
        ],
        extra,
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

/// The first choice's message and the two counts, whatever they are named here. The text is not
/// parsed: what shape it should have is the caller's business.
fn parse_response(body: &str) -> Result<(String, Usage), AiError> {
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
    Ok((unfence(&content).to_owned(), usage))
}

impl AiProvider for OpenAiProvider {
    fn name(&self) -> &'static str {
        "openai-compatible"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn complete<'a>(&'a self, req: Completion<'a>) -> CompleteFuture<'a> {
        Box::pin(async move {
            let mut request = self.http.post(&self.endpoint).json(&request_body(
                &self.model,
                self.extra_body.as_ref(),
                &req,
            ));
            if let Some(key) = &self.api_key {
                request = request.bearer_auth(key);
            }
            if let Some(t) = req.timeout {
                request = request.timeout(t);
            }
            let response = request
                .send()
                .await
                .map_err(|e| classify_send(&e, req.timeout.unwrap_or(self.timeout)))?;
            let status = response.status();
            // An empty body here is a connection that dropped mid-response; under a 2xx that is
            // an accepted request whose cost nobody knows, which is kept rather than released.
            let body = response.text().await.unwrap_or_default();
            if !status.is_success() {
                // Refused, not billed: the allowance goes back. See `AiError::Refused`.
                return Err(AiError::Refused {
                    message: format!("the provider answered {status}: {}", for_the_log(&body)),
                });
            }
            parse_response(&body)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::provider::Photo;

    fn completion<'a>(photo: Option<&'a Photo>) -> Completion<'a> {
        Completion {
            system: "sys",
            user: "usr",
            photo,
            schema: crate::ai::prompt::schema(),
            schema_name: "draft",
            max_tokens: crate::ai::prompt::MAX_TOKENS,
            timeout: None,
        }
    }

    /// The chat-completions shape every OpenAI-compatible host takes, Ollama included: the system
    /// turn as its own message WITH the schema appended, the image as a data URL beside the text,
    /// and `json_object` rather than a schema -- `json_schema` is the newer field and a host that
    /// does not know it answers 400, while the schema is in the prompt for every host either way.
    /// Mutation: send the image as `{"type":"image","source":...}` -> the `image_url` fails.
    #[test]
    fn the_request_is_the_chat_completions_shape() {
        let photo = Photo {
            mime: "image/png",
            bytes: vec![1, 2, 3],
        };
        let req = completion(Some(&photo));
        let v = serde_json::to_value(request_body("llava", None, &req)).unwrap();
        assert_eq!(v["model"], "llava");
        assert_eq!(v["max_tokens"], crate::ai::prompt::MAX_TOKENS);
        assert_eq!(v["response_format"]["type"], "json_object");
        assert_eq!(v["messages"][0]["role"], "system");
        let system = v["messages"][0]["content"].as_str().unwrap();
        assert!(system.starts_with("sys\n"), "{system}");
        assert!(
            system.contains(req.schema.get()),
            "the schema rides in the system turn, byte for byte: {system}"
        );
        assert_eq!(v["messages"][1]["role"], "user");
        assert_eq!(v["messages"][1]["content"][0]["type"], "text");
        assert_eq!(v["messages"][1]["content"][0]["text"], "usr");
        assert_eq!(v["messages"][1]["content"][1]["type"], "image_url");
        assert_eq!(
            v["messages"][1]["content"][1]["image_url"]["url"],
            "data:image/png;base64,AQID"
        );
    }

    /// A question is the same request with one content part and no data URL.
    /// Mutation: always push the image part -> the length assertion fails.
    #[test]
    fn a_question_carries_one_content_part() {
        let v = serde_json::to_value(request_body("llava", None, &completion(None))).unwrap();
        let content = v["messages"][1]["content"].as_array().unwrap();
        assert_eq!(content.len(), 1, "no photograph, no data URL: {content:?}");
        assert_eq!(content[0]["type"], "text");
    }

    /// The answer's text, and the two names the same two counts go by here.
    /// Mutation: read `usage.input_tokens` -> the `Usage` assertion fails.
    #[test]
    fn the_response_yields_the_text_and_its_two_token_counts() {
        let ok = r#"{"id":"chatcmpl-1","choices":[{"index":0,"finish_reason":"stop",
            "message":{"role":"assistant","content":"{\"name\":\"Cordless drill\"}"}}],
            "usage":{"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280}}"#;
        let (text, usage) = parse_response(ok).expect("the message");
        assert_eq!(text, r#"{"name":"Cordless drill"}"#);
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
            parse_response(no_usage).expect("the message").1,
            Usage::default()
        );

        assert!(
            parse_response(r#"{"choices":[]}"#).is_err(),
            "no choice is no answer"
        );
        let fenced = r#"{"choices":[{"message":{"content":"```json\n{\"name\":\"Saw\"}\n```"}}]}"#;
        assert_eq!(
            parse_response(fenced).expect("the message").0,
            r#"{"name":"Saw"}"#,
            "a local model fencing its JSON is the commonest failure there is"
        );
    }
}
