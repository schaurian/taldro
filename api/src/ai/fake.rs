//! The provider the tests use: it answers whatever it was told to answer, and counts the calls.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_parts` -- the same reason `mail::sink::MailSink` lives here.

use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use crate::ai::provider::{AiError, AiProvider, CompleteFuture, Completion, Usage};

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

/// What the fake answers a receipt with while it would otherwise answer the canned draft: a
/// German till receipt with two item lines, one food line and a deposit, the card's masked
/// number inside a name to prove the scrub, and a stated warranty on the drill.
pub const CANNED_RECEIPT: &str = r#"{
  "document": "receipt",
  "shop": "Baumarkt Kessler",
  "purchased_on": "30.09.2026",
  "currency": "EUR",
  "total": "164,48",
  "lines": [
    {"name": "Akku-Bohrschrauber", "brand": "Bosch", "model": "PSR 18", "quantity": 1,
     "line_total": "129,00", "kind": "item", "warranty_months": 36},
    {"name": "Zollstock ****4711", "brand": null, "model": null, "quantity": 2,
     "line_total": "19,98", "kind": "item", "warranty_months": null},
    {"name": "Brezel", "brand": null, "model": null, "quantity": 1,
     "line_total": "1,50", "kind": "food", "warranty_months": null},
    {"name": "Pfand", "brand": null, "model": null, "quantity": 1,
     "line_total": "14,00", "kind": "deposit", "warranty_months": null}
  ],
  "more": false
}"#;

/// What the fake answers an ask with until a test says otherwise. Two ids would be filled in by
/// the test that needs them (`set_answer`); the default cites none, because an answer whose ids
/// were all invented is exactly what `normalise_answer` has to survive.
pub const CANNED_ANSWER: &str =
    r#"{"answer":"The cordless drill is in the Garage, on Shelf B.","item_ids":[]}"#;

/// What the fake answers find's verification (`schema_name` `find_verify`) with until a test says
/// otherwise: the first entry. A pick leaves a find's answer exactly as it was, so every find test
/// written before the absence gate (#408) still reads the answer it always did.
pub const CANNED_VERIFY: &str = r#"{"match":1}"#;

/// The tokens the fake reports until a test says otherwise. Deliberately not round numbers: a
/// cost assertion that passes on 1000 and 100 would pass on a formula that swapped them.
pub const CANNED_USAGE: Usage = Usage {
    input_tokens: 1234,
    output_tokens: 87,
};

enum Outcome {
    /// The raw JSON text the fake "returned", whatever shape the caller asked for.
    Body(String, Usage),
    Upstream(String, Option<Usage>),
    /// The provider never accepted the request: a connect failure, or a status it refused with.
    Refused(String),
    Timeout,
}

pub struct FakeProvider {
    model: String,
    outcome: Mutex<Outcome>,
    calls: AtomicUsize,
    /// The photo of the last call, so a test can prove the bytes that arrived are the bytes that
    /// were uploaded rather than a thumbnail or a re-encode.
    last_photo: Mutex<Option<(String, Vec<u8>)>>,
    /// The two turns of the last call, joined by a newline. This is how a test proves what did and
    /// -- more to the point -- what did NOT reach the model: the scoping rule of `ask` is asserted
    /// against these bytes and not only against the answer, because an item that reached the
    /// prompt has already left its inventory whatever the model then said about it.
    last_prompt: Mutex<Option<String>>,
    /// The schema of the last call, as the bytes it would have been sent as, and its name. The
    /// bytes, because their KEY ORDER is part of the contract with a real provider and a `Value`
    /// would sort it away -- see `prompt::FIELD_ORDER`.
    last_schema: Mutex<Option<(String, &'static str)>>,
    /// What a `find_verify` call answers, apart from every other call, so one find can be its
    /// draft AND its verification. The schema names of every call, in order, beside it.
    verify: Mutex<Outcome>,
    schema_names: Mutex<Vec<&'static str>>,
}

impl FakeProvider {
    pub fn new(model: &str) -> FakeProvider {
        FakeProvider {
            model: model.to_owned(),
            outcome: Mutex::new(Outcome::Body(CANNED_DRAFT.to_owned(), CANNED_USAGE)),
            calls: AtomicUsize::new(0),
            last_photo: Mutex::new(None),
            last_prompt: Mutex::new(None),
            last_schema: Mutex::new(None),
            verify: Mutex::new(Outcome::Body(CANNED_VERIFY.to_owned(), CANNED_USAGE)),
            schema_names: Mutex::new(Vec::new()),
        }
    }

    /// The exact JSON a `find_verify` call "returned", with these tokens.
    pub fn set_verify_body(&self, json: &str, usage: Usage) {
        *self.verify.lock().expect("the fake") = Outcome::Body(json.to_owned(), usage);
    }

    /// A `find_verify` call times out.
    pub fn fail_verify_timeout(&self) {
        *self.verify.lock().expect("the fake") = Outcome::Timeout;
    }

    /// A `find_verify` call fails after the provider took it, reporting these tokens or none.
    pub fn fail_verify_upstream(&self, message: &str, usage: Option<Usage>) {
        *self.verify.lock().expect("the fake") = Outcome::Upstream(message.to_owned(), usage);
    }

    /// The schema name of every call so far, in order.
    pub fn schema_names(&self) -> Vec<&'static str> {
        self.schema_names.lock().expect("the fake").clone()
    }

    pub fn succeed(&self) {
        *self.outcome.lock().expect("the fake") =
            Outcome::Body(CANNED_DRAFT.to_owned(), CANNED_USAGE);
    }

    /// The exact JSON the provider "returned", for the draft-shape tests.
    pub fn set_body(&self, json: &str) {
        let usage = self.usage_now();
        *self.outcome.lock().expect("the fake") = Outcome::Body(json.to_owned(), usage);
    }

    /// The exact JSON the provider "returned", for the ask tests. The same setter as `set_body`
    /// under its own name, because a test that reads `set_answer` beside a question is a test that
    /// says what it means.
    pub fn set_answer(&self, json: &str) {
        self.set_body(json);
    }

    pub fn set_usage(&self, usage: Usage) {
        let body = match &*self.outcome.lock().expect("the fake") {
            Outcome::Body(body, _) => body.clone(),
            _ => CANNED_DRAFT.to_owned(),
        };
        *self.outcome.lock().expect("the fake") = Outcome::Body(body, usage);
    }

    /// A provider that ANSWERED and did not draft. `usage` is `Some` when the provider reported
    /// what it billed and `None` when the cost is unknown -- and unknown keeps the row.
    pub fn fail_upstream(&self, message: &str, usage: Option<Usage>) {
        *self.outcome.lock().expect("the fake") = Outcome::Upstream(message.to_owned(), usage);
    }

    /// A provider that never accepted the request: a non-2xx status, or a socket that never
    /// opened. This is the ONLY failure that hands the action back.
    pub fn fail_refused(&self, message: &str) {
        *self.outcome.lock().expect("the fake") = Outcome::Refused(message.to_owned());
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

    /// The system turn and the user turn of the last call, joined by a newline.
    pub fn last_prompt(&self) -> Option<String> {
        self.last_prompt.lock().expect("the fake").clone()
    }

    /// The bytes of the last call's schema, exactly as they would have gone over the wire.
    pub fn last_schema(&self) -> Option<String> {
        self.last_schema
            .lock()
            .expect("the fake")
            .as_ref()
            .map(|(bytes, _)| bytes.clone())
    }

    /// Which schema the last call asked for: `draft` or `answer`.
    pub fn last_schema_name(&self) -> Option<&'static str> {
        self.last_schema
            .lock()
            .expect("the fake")
            .as_ref()
            .map(|(_, name)| *name)
    }

    fn usage_now(&self) -> Usage {
        match &*self.outcome.lock().expect("the fake") {
            Outcome::Body(_, usage) => *usage,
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

    fn complete<'a>(&'a self, req: Completion<'a>) -> CompleteFuture<'a> {
        Box::pin(async move {
            self.calls.fetch_add(1, Ordering::SeqCst);
            *self.last_photo.lock().expect("the fake") = req
                .photo
                .map(|photo| (photo.mime.to_owned(), photo.bytes.clone()));
            *self.last_prompt.lock().expect("the fake") =
                Some(format!("{}\n{}", req.system, req.user));
            *self.last_schema.lock().expect("the fake") =
                Some((req.schema.get().to_owned(), req.schema_name));
            self.schema_names
                .lock()
                .expect("the fake")
                .push(req.schema_name);
            let outcome = if req.schema_name == "find_verify" {
                &self.verify
            } else {
                &self.outcome
            };
            match &*outcome.lock().expect("the fake") {
                // The body is handed back verbatim. The fake does not know what shape was asked
                // for and must not: a body that is not what the caller wanted is the caller's
                // parse failing, which is exactly what a real provider's prose does.
                // The canned draft is the fake's "nothing set"; a receipt call gets the canned
                // receipt in its place, so a receipt test need not set a body to get one.
                Outcome::Body(body, usage)
                    if req.schema_name == "receipt" && body == CANNED_DRAFT =>
                {
                    Ok((CANNED_RECEIPT.to_owned(), *usage))
                }
                Outcome::Body(body, usage) => Ok((body.clone(), *usage)),
                Outcome::Upstream(message, usage) => Err(AiError::Upstream {
                    message: message.clone(),
                    usage: *usage,
                }),
                Outcome::Refused(message) => Err(AiError::Refused {
                    message: message.clone(),
                }),
                Outcome::Timeout => Err(AiError::Timeout(Duration::from_secs(25))),
            }
        })
    }
}
