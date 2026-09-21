//! The mailer the tests use: it keeps every mail it was handed and can be told to fail.
//! In the crate rather than under `tests/` because the integration tests are a separate crate and
//! hand it to `AppState::with_mailer`.

use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use tokio::sync::Semaphore;

use crate::mail::{Mail, MailError, Mailer, SendFuture};

#[derive(Default)]
pub struct MailSink {
    sent: Mutex<Vec<Mail>>,
    failing: AtomicBool,
    /// Shut, every send waits here until [`MailSink::release`].
    gate: Mutex<Option<Arc<Semaphore>>>,
    /// See [`MailSink::waiting`].
    waiting: AtomicUsize,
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

    /// Holds every send from now on at the door until [`MailSink::release`].
    ///
    /// What proves a handler answered without waiting for the mailer: while the gate is shut, a
    /// send the request path awaited cannot have finished, so a mail that turns up only after the
    /// gate opens was sent by something the request did not wait for.
    pub fn hold(&self) {
        *self.gate.lock().expect("the sink") = Some(Arc::new(Semaphore::new(0)));
    }

    /// How many sends are held at the shut gate right now.
    ///
    /// What tells a test that a handler is in the middle of its send -- it has read the account,
    /// decided to mail, and not yet stored the link -- without sleeping and hoping it got there.
    pub fn waiting(&self) -> usize {
        self.waiting.load(Ordering::SeqCst)
    }

    /// Lets everyone waiting through, and everyone after them.
    pub fn release(&self) {
        if let Some(gate) = self.gate.lock().expect("the sink").take() {
            gate.add_permits(Semaphore::MAX_PERMITS);
        }
    }
}

impl Mailer for MailSink {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a> {
        Box::pin(async move {
            let gate = self.gate.lock().expect("the sink").clone();
            if let Some(gate) = gate {
                // Uncounted on every way out, `send_link`'s timeout dropping this future included.
                struct Counted<'a>(&'a AtomicUsize);
                impl Drop for Counted<'_> {
                    fn drop(&mut self) {
                        self.0.fetch_sub(1, Ordering::SeqCst);
                    }
                }
                self.waiting.fetch_add(1, Ordering::SeqCst);
                let _counted = Counted(&self.waiting);
                let _permit = gate.acquire().await;
            }
            if self.failing.load(Ordering::SeqCst) {
                return Err(MailError::Smtp("the sink was told to fail".to_owned()));
            }
            self.sent.lock().expect("the sink").push(mail);
            Ok(())
        })
    }
}
