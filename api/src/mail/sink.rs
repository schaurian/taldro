//! The mailer the tests use: it keeps every mail it was handed and can be told to fail.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_mailer`.

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::mail::{Mail, MailError, Mailer, SendFuture};

#[derive(Default)]
pub struct MailSink {
    sent: Mutex<Vec<Mail>>,
    failing: AtomicBool,
}

impl MailSink {
    pub fn sent(&self) -> Vec<Mail> {
        self.sent.lock().expect("the sink").clone()
    }

    /// The newest mail to `to`, if any.
    pub fn last_to(&self, to: &str) -> Option<Mail> {
        self.sent().into_iter().rev().find(|m| m.to == to)
    }

    /// Whether every send from now on fails, the way an unreachable relay would.
    pub fn set_failing(&self, failing: bool) {
        self.failing.store(failing, Ordering::SeqCst);
    }
}

impl Mailer for MailSink {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a> {
        Box::pin(async move {
            if self.failing.load(Ordering::SeqCst) {
                return Err(MailError::Smtp("the sink was told to fail".to_owned()));
            }
            self.sent.lock().expect("the sink").push(mail);
            Ok(())
        })
    }
}
