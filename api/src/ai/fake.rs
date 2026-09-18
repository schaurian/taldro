//! The provider the tests use: it answers whatever it was told to answer, and counts the calls.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_parts` -- the same reason `mail::sink::MailSink` lives here.

use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use crate::ai::provider::{AiError, AiProvider, DraftFuture, Photo, Usage};

/// What the fake answers until a test says otherwise: a full draft with six properties, so the
/// five-property ruling is exercised by the default and not only where a test remembers it.
pub const CANNED_DRAFT: &str = r#"{
  "name": "Cordless drill",
  "description": "An 18 V cordless drill with a keyless chuck.",
  "properties": {"brand":"Bosch","colour":"green","material":"plastic","model":"PSB 1800",
                 "size":"18V","weight":"1.2 kg"},
  "tags": ["tool", "power", "cordless"],
  "serial": "SN-4711",
  "barcode": "4006381333931",
  "confidence": 0.82,
  "from_image": ["name", "serial", "barcode"]
}"#;

/// The tokens the fake reports until a test says otherwise. Deliberately not round numbers: a
/// cost assertion that passes on 1000 and 100 would pass on a formula that swapped them.
pub const CANNED_USAGE: Usage = Usage {
    input_tokens: 1234,
    output_tokens: 87,
};

enum Outcome {
    Draft(String, Usage),
    Upstream(String, Option<Usage>),
    Timeout,
}

pub struct FakeProvider {
    model: String,
    outcome: Mutex<Outcome>,
    calls: AtomicUsize,
    /// The photo of the last call, so a test can prove the bytes that arrived are the bytes that
    /// were uploaded rather than a thumbnail or a re-encode.
    last_photo: Mutex<Option<(String, Vec<u8>)>>,
}

impl FakeProvider {
    pub fn new(model: &str) -> FakeProvider {
        FakeProvider {
            model: model.to_owned(),
            outcome: Mutex::new(Outcome::Draft(CANNED_DRAFT.to_owned(), CANNED_USAGE)),
            calls: AtomicUsize::new(0),
            last_photo: Mutex::new(None),
        }
    }

    pub fn succeed(&self) {
        *self.outcome.lock().expect("the fake") =
            Outcome::Draft(CANNED_DRAFT.to_owned(), CANNED_USAGE);
    }

    /// The exact JSON the provider "returned", for the draft-shape tests.
    pub fn set_body(&self, json: &str) {
        let usage = self.usage_now();
        *self.outcome.lock().expect("the fake") = Outcome::Draft(json.to_owned(), usage);
    }

    pub fn set_usage(&self, usage: Usage) {
        let body = match &*self.outcome.lock().expect("the fake") {
            Outcome::Draft(body, _) => body.clone(),
            _ => CANNED_DRAFT.to_owned(),
        };
        *self.outcome.lock().expect("the fake") = Outcome::Draft(body, usage);
    }

    /// A provider that answered and did not draft. `usage` is `Some` when the call was billed.
    pub fn fail_upstream(&self, message: &str, usage: Option<Usage>) {
        *self.outcome.lock().expect("the fake") = Outcome::Upstream(message.to_owned(), usage);
    }

    pub fn fail_timeout(&self) {
        *self.outcome.lock().expect("the fake") = Outcome::Timeout;
    }

    pub fn calls(&self) -> usize {
        self.calls.load(Ordering::SeqCst)
    }

    /// `(mime, bytes)` of the last photo handed to this provider.
    pub fn last_photo(&self) -> Option<(String, Vec<u8>)> {
        self.last_photo.lock().expect("the fake").clone()
    }

    fn usage_now(&self) -> Usage {
        match &*self.outcome.lock().expect("the fake") {
            Outcome::Draft(_, usage) => *usage,
            _ => CANNED_USAGE,
        }
    }
}

impl AiProvider for FakeProvider {
    fn name(&self) -> &'static str {
        "fake"
    }

    fn model(&self) -> &str {
        &self.model
    }

    fn draft<'a>(&'a self, _system: &'a str, _user: &'a str, photo: &'a Photo) -> DraftFuture<'a> {
        Box::pin(async move {
            self.calls.fetch_add(1, Ordering::SeqCst);
            *self.last_photo.lock().expect("the fake") =
                Some((photo.mime.to_owned(), photo.bytes.clone()));
            match &*self.outcome.lock().expect("the fake") {
                Outcome::Draft(body, usage) => {
                    let raw = serde_json::from_str(body).map_err(|e| AiError::Upstream {
                        message: format!("the fake was given a body that is not a draft: {e}"),
                        usage: Some(*usage),
                    })?;
                    Ok((raw, *usage))
                }
                Outcome::Upstream(message, usage) => Err(AiError::Upstream {
                    message: message.clone(),
                    usage: *usage,
                }),
                Outcome::Timeout => Err(AiError::Timeout(Duration::from_secs(25))),
            }
        })
    }
}
