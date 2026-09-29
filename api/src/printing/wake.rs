//! How a new job reaches a waiting agent (label printers plan, decided question 4): one
//! `tokio::sync::Notify` per agent, in this process. A long-poll registers interest before it looks
//! for a job and re-checks every `Config::print_recheck`, so a job made on another replica is found
//! within that interval and nothing is ever lost.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use tokio::sync::Notify;
use uuid::Uuid;

#[derive(Clone, Default)]
pub struct Wake {
    waiters: Arc<Mutex<HashMap<Uuid, Arc<Notify>>>>,
}

impl Wake {
    /// The agent's notifier, made on first use. One entry per agent that ever long-polled here:
    /// bounded by the number of agents.
    pub fn handle(&self, agent: Uuid) -> Arc<Notify> {
        self.waiters
            .lock()
            .expect("the wake map")
            .entry(agent)
            .or_default()
            .clone()
    }

    /// Wakes every request of `agent` that is waiting now (or has enabled its `Notified`).
    pub fn notify(&self, agent: Uuid) {
        if let Some(n) = self.waiters.lock().expect("the wake map").get(&agent) {
            n.notify_waiters();
        }
    }
}
