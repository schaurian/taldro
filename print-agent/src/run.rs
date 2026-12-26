//! The agent's loop (spec *The agent*): report the queues, long-poll for a job, print it once,
//! report the outcome; back off on network errors; stop when revoked.

use std::collections::HashMap;
use std::future::Future;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use base64::Engine;

use crate::api::{AgentJob, Api, ApiError, JobResult, QueueReport, ResultState};
use crate::config::{self, Config};
use crate::cups::{Cups, Outcome};
use crate::media::{self, Media, Source};
use crate::{brother, sysfs};

pub const MAX_WAIT: u32 = 25;
pub const MAX_BACKOFF: Duration = Duration::from_secs(60);
pub const HEARTBEAT: Duration = Duration::from_secs(30);
/// The most queues one report may carry (`api/src/printing/agent.rs`, `report_queues`).
pub const MAX_QUEUES: usize = 50;

#[derive(Debug, thiserror::Error)]
#[error("the server revoked this agent; pair it again with `taldro-print pair <api url> <code>`")]
pub struct Revoked;

pub trait Queues: Sync {
    fn list(&self) -> impl Future<Output = anyhow::Result<Vec<(String, Option<String>)>>> + Send;
    fn find_job(
        &self,
        queue: &str,
        name: &str,
    ) -> impl Future<Output = anyhow::Result<Option<i32>>> + Send;
    fn print(
        &self,
        queue: &str,
        name: &str,
        media: &str,
        pdf: Vec<u8>,
    ) -> impl Future<Output = anyhow::Result<i32>> + Send;
    fn wait(&self, queue: &str, job: i32) -> impl Future<Output = Outcome> + Send;
    fn media_supported(&self, queue: &str) -> impl Future<Output = Vec<String>> + Send;
}

pub trait Sensor: Sync {
    fn current(&self, queue: &str) -> impl Future<Output = Option<(Media, Source)>> + Send;
}

impl Queues for Cups {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        Ok(self
            .queues()
            .await?
            .into_iter()
            .map(|q| (q.name, q.make_model))
            .collect())
    }
    async fn find_job(&self, queue: &str, name: &str) -> anyhow::Result<Option<i32>> {
        Cups::find_job(self, queue, name).await
    }
    async fn print(
        &self,
        queue: &str,
        name: &str,
        media: &str,
        pdf: Vec<u8>,
    ) -> anyhow::Result<i32> {
        Cups::print(self, queue, name, media, pdf).await
    }
    async fn wait(&self, queue: &str, job: i32) -> Outcome {
        Cups::wait(self, queue, job).await
    }
    async fn media_supported(&self, queue: &str) -> Vec<String> {
        self.queues()
            .await
            .ok()
            .and_then(|qs| qs.into_iter().find(|q| q.name == queue))
            .map(|q| q.media_supported)
            .unwrap_or_default()
    }
}

/// What is loaded, from the first source that answers (spec *Automatic label fit*): a Brother
/// QL's own status while its queue is idle, the IPP `media-col-ready`/`media-ready`, then CUPS's
/// `media-default`. A busy or unreadable QL keeps its last reading.
pub struct CupsSensor {
    pub cups: Cups,
    pub sys: PathBuf,
    pub dev: PathBuf,
    last: Mutex<HashMap<String, (Media, Source)>>,
}

impl CupsSensor {
    pub fn new(cups: Cups) -> CupsSensor {
        CupsSensor {
            cups,
            sys: PathBuf::from("/sys"),
            dev: PathBuf::from("/dev"),
            last: Mutex::default(),
        }
    }

    fn last(&self, queue: &str) -> Option<(Media, Source)> {
        self.last.lock().expect("the readings").get(queue).copied()
    }
}

impl Sensor for CupsSensor {
    async fn current(&self, queue: &str) -> Option<(Media, Source)> {
        let Ok(queues) = self.cups.queues().await else {
            return self.last(queue);
        };
        let q = queues.into_iter().find(|q| q.name == queue)?;
        // CUPS knows where the printer cannot print; whichever source says what is loaded, the
        // API lays the label out inside that border.
        let bordered = |(m, s): (Media, Source)| {
            (
                Media {
                    margins: m.margins.or(q.margins),
                    ..m
                },
                s,
            )
        };
        if q.make_model.as_deref().is_some_and(|m| m.contains("QL-"))
            && let Some(node) = q
                .device_uri
                .as_deref()
                .and_then(|u| sysfs::find_node(&self.sys, &self.dev, u))
        {
            if q.state == 3
                && q.jobs == 0
                && let Ok(raw) = brother::probe(node).await
                && let Ok(status) = brother::parse(&raw)
                && let Some(m) = status.media()
            {
                let reading = bordered((m, Source::Printer));
                self.last
                    .lock()
                    .expect("the readings")
                    .insert(queue.to_owned(), reading);
                return Some(reading);
            }
            return self.last(queue);
        }
        if let Some(m) = q.media_col_ready.first() {
            return Some(bordered((*m, Source::Printer)));
        }
        if let Some(m) = q.media_ready.iter().find_map(|k| media::from_keyword(k)) {
            return Some(bordered((m, Source::Printer)));
        }
        q.media_default
            .as_deref()
            .and_then(media::from_keyword)
            .map(|m| bordered((m, Source::Cups)))
    }
}

pub struct Backoff {
    cur: Duration,
}

impl Default for Backoff {
    fn default() -> Backoff {
        Backoff {
            cur: Duration::from_secs(1),
        }
    }
}

impl Backoff {
    pub fn next_delay(&mut self) -> Duration {
        let d = self.cur;
        self.cur = (self.cur * 2).min(MAX_BACKOFF);
        d
    }

    pub fn reset(&mut self) {
        self.cur = Duration::from_secs(1);
    }
}

fn outcome_result(o: Outcome) -> JobResult {
    match o {
        Outcome::Printed => JobResult {
            state: ResultState::Printed,
            reason: None,
            media: None,
        },
        Outcome::Failed(r) => JobResult {
            state: ResultState::Failed,
            reason: Some(r),
            media: None,
        },
    }
}

/// One job: its outcome if CUPS already has it (decided question 5), `media_changed` if another
/// roll is loaded, else printed through CUPS.
pub async fn handle<Q: Queues, S: Sensor>(
    api: &Api,
    cups: &Q,
    sensor: &S,
    job: AgentJob,
) -> Result<(), ApiError> {
    let name = format!("taldro-{}", job.job_id);
    // Only a queue this machine has now: a job naming any other is never sent to CUPS. CUPS not
    // answering says nothing about the queue: no result, so the server hands the job out again
    // (after 90 s) instead of failing it for good as `unknown-queue`.
    let queues = match cups.list().await {
        Ok(qs) => qs,
        Err(e) => {
            tracing::warn!(error = %e, "CUPS did not list its queues; the job is left for later");
            return Ok(());
        }
    };
    let known = queues.iter().any(|(q, _)| *q == job.queue);
    if !known {
        tracing::warn!(queue = %job.queue, "a job for a queue CUPS does not have");
        return api
            .result(
                job.job_id,
                &outcome_result(Outcome::Failed("unknown-queue".to_owned())),
            )
            .await;
    }
    // Whether CUPS already has it decides whether it is printed now: a lookup that failed is no
    // answer, and printing on it could print the label twice.
    let existing = match cups.find_job(&job.queue, &name).await {
        Ok(existing) => existing,
        Err(e) => {
            tracing::warn!(error = %e, "CUPS did not say whether it has the job; left for later");
            return Ok(());
        }
    };
    let outcome = if let Some(existing) = existing {
        cups.wait(&job.queue, existing).await
    } else {
        if job.media_source != Source::Manual
            && let Some((current, _)) = sensor.current(&job.queue).await
            && !current.same_as(&job.media)
        {
            let r = JobResult {
                state: ResultState::MediaChanged,
                reason: None,
                media: Some(current),
            };
            return api.result(job.job_id, &r).await;
        }
        match base64::engine::general_purpose::STANDARD.decode(&job.pdf_base64) {
            Err(_) => Outcome::Failed("bad-document".to_owned()),
            Ok(pdf) => {
                let supported = cups.media_supported(&job.queue).await;
                let media = media::media_option(&job.media, job.page_length_mm, &supported);
                match cups.print(&job.queue, &name, &media, pdf).await {
                    Ok(id) => cups.wait(&job.queue, id).await,
                    Err(e) => {
                        tracing::warn!(error = %e, queue = %job.queue, "CUPS refused the job");
                        Outcome::Failed("cups-refused".to_owned())
                    }
                }
            }
        }
    };
    api.result(job.job_id, &outcome_result(outcome)).await
}

/// Every queue and what is loaded in it -- at most [`MAX_QUEUES`], the ones with labels the API
/// can lay out first: the server refuses a longer report whole, which left a print server with
/// many queues reporting none.
pub async fn heartbeat<Q: Queues, S: Sensor>(
    api: &Api,
    cups: &Q,
    sensor: &S,
) -> Result<(), ApiError> {
    let mut queues = Vec::new();
    for (queue, make_model) in cups.list().await.unwrap_or_default() {
        // Paper no label printer takes (an office printer's A4) is reported as unknown.
        let reading = sensor.current(&queue).await.filter(|(m, _)| m.in_range());
        queues.push(QueueReport {
            media: reading.map(|(m, _)| m),
            media_source: reading.map(|(_, s)| s),
            queue,
            make_model,
        });
    }
    // Stable: CUPS's order within each half.
    queues.sort_by_key(|q| q.media.is_none());
    queues.truncate(MAX_QUEUES);
    api.report(&queues).await
}

pub async fn run<Q: Queues, S: Sensor>(
    api: &Api,
    cups: &Q,
    sensor: &S,
    stop: impl Future<Output = ()>,
) -> anyhow::Result<()> {
    run_beating(api, cups, sensor, stop, HEARTBEAT).await
}

/// [`run`] with the heartbeat's interval as a parameter, for the tests.
pub async fn run_beating<Q: Queues, S: Sensor>(
    api: &Api,
    cups: &Q,
    sensor: &S,
    stop: impl Future<Output = ()>,
    every: Duration,
) -> anyhow::Result<()> {
    tokio::pin!(stop);
    let mut backoff = Backoff::default();
    let mut last_beat: Option<Instant> = None;
    loop {
        if last_beat.is_none_or(|t| t.elapsed() >= every) {
            if beat(api, cups, sensor).await.is_err() {
                return Err(Revoked.into());
            }
            last_beat = Some(Instant::now());
        }
        let step = async {
            match api.next(MAX_WAIT).await {
                // A job that is gone by the time its result is sent (cancelled meanwhile) is
                // the one 404 that is not trouble.
                Ok(Some(job)) => match handle(api, cups, sensor, job).await {
                    Err(ApiError::NotFound) => Ok(()),
                    r => r,
                },
                Ok(None) => Ok(()),
                Err(e) => Err(e),
            }
        };
        tokio::pin!(step);
        // The heartbeat goes on while a job is printing: CUPS may take minutes, and an agent
        // that is silent for 90 s is shown offline -- and its job cancellable -- while CUPS is
        // still printing it.
        let r = loop {
            let due = last_beat.map_or_else(tokio::time::Instant::now, |t| {
                tokio::time::Instant::from_std(t + every)
            });
            tokio::select! {
                _ = &mut stop => return Ok(()),
                r = &mut step => break r,
                _ = tokio::time::sleep_until(due) => {
                    if beat(api, cups, sensor).await.is_err() {
                        return Err(Revoked.into());
                    }
                    last_beat = Some(Instant::now());
                }
            }
        };
        match r {
            // A 404 from `next` is a server that does not have the route (a proxy, an old
            // API): backed off like any other failure, never asked again at once.
            Ok(()) => backoff.reset(),
            Err(ApiError::Unauthorized) => return Err(Revoked.into()),
            Err(e) => {
                let wait = backoff.next_delay();
                tracing::warn!(error = %e, retry_in_s = wait.as_secs(), "the server could not be reached");
                tokio::select! {
                    _ = &mut stop => return Ok(()),
                    _ = tokio::time::sleep(wait) => {}
                }
            }
        }
    }
}

/// One heartbeat; `Err` only when the server revoked this agent.
async fn beat<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S) -> Result<(), Revoked> {
    match heartbeat(api, cups, sensor).await {
        Err(ApiError::Unauthorized) => Err(Revoked),
        Err(e) => {
            tracing::warn!(error = %e, "could not report the printers");
            Ok(())
        }
        Ok(()) => Ok(()),
    }
}

fn host_name() -> String {
    std::fs::read_to_string("/etc/hostname")
        .ok()
        .map(|s| s.trim().to_owned())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "taldro-print".to_owned())
}

pub async fn pair(path: &Path, api_url: &str, code: &str, insecure: bool) -> anyhow::Result<()> {
    let api = Api::with_insecure(api_url, None, insecure)?;
    // A pairing code is spent by the exchange: find out first that the credential it buys can be
    // written, or it is lost and the owner has to make a new code (`sudo` forgotten).
    Config::check_writable(path)?;
    let paired = match api.pair(code, &host_name()).await {
        Err(ApiError::Status(400)) => {
            anyhow::bail!("the pairing code is not valid: make a new one on the Printers page")
        }
        Err(ApiError::Status(429)) => {
            anyhow::bail!("too many wrong codes from here; wait ten minutes")
        }
        other => other?,
    };
    Config {
        api_url: api_url.trim_end_matches('/').to_owned(),
        agent_id: paired.agent_id,
        credential: paired.credential,
        cups_url: config::default_cups(),
        insecure,
    }
    .save(path)?;
    println!(
        "Paired with {}. Configuration written to {}.",
        paired.inventory_name,
        path.display()
    );
    println!("Start it: sudo systemctl enable --now taldro-print");
    Ok(())
}

pub async fn serve(c: Config, insecure: bool) -> anyhow::Result<()> {
    let api = Api::with_insecure(
        &c.api_url,
        Some(c.credential.clone()),
        insecure || c.insecure,
    )?;
    let cups = Cups::new(&c.cups_url);
    let sensor = CupsSensor::new(Cups::new(&c.cups_url));
    tracing::info!(version = crate::VERSION, api = %c.api_url, agent = %c.agent_id, "taldro-print is running");
    let stop = async {
        let mut term = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("SIGTERM");
        tokio::select! { _ = tokio::signal::ctrl_c() => {}, _ = term.recv() => {} }
    };
    run(&api, &cups, &sensor, stop).await
}

pub async fn status(c: Config, insecure: bool) -> anyhow::Result<()> {
    let api = Api::with_insecure(
        &c.api_url,
        Some(c.credential.clone()),
        insecure || c.insecure,
    )?;
    let cups = Cups::new(&c.cups_url);
    let sensor = CupsSensor::new(Cups::new(&c.cups_url));
    println!(
        "taldro-print {}, agent {}, server {}",
        crate::VERSION,
        c.agent_id,
        c.api_url
    );
    for (queue, model) in Queues::list(&cups).await? {
        let reading = sensor.current(&queue).await;
        println!("  {queue} ({}): {:?}", model.unwrap_or_default(), reading);
    }
    match heartbeat(&api, &cups, &sensor).await {
        Ok(()) => println!("The server accepts this agent."),
        Err(ApiError::Unauthorized) => return Err(Revoked.into()),
        Err(e) => return Err(e.into()),
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation (MT12): `.min(MAX_BACKOFF)` dropped in `Backoff::next_delay` -> the seventh wait is 64 s.
    #[test]
    fn backoff_doubles_to_a_minute() {
        let mut b = Backoff::default();
        let waits: Vec<u64> = (0..8).map(|_| b.next_delay().as_secs()).collect();
        assert_eq!(waits, [1, 2, 4, 8, 16, 32, 60, 60]);
        b.reset();
        assert_eq!(b.next_delay(), Duration::from_secs(1));
    }
}
