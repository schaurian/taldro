//! CUPS over IPP on `localhost:631`: the queues and their media, Print-Job, and the outcome.

use std::time::{Duration, Instant};

use anyhow::{Context, bail};

use crate::ipp::{self, Request, Value, get, op, tag};
use crate::media::{self, Media};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Outcome {
    Printed,
    Failed(String),
}

#[derive(Debug, Clone, Default)]
pub struct Queue {
    pub name: String,
    pub make_model: Option<String>,
    pub device_uri: Option<String>,
    /// 3 idle, 4 processing, 5 stopped.
    pub state: i32,
    pub reasons: Vec<String>,
    pub jobs: i32,
    pub media_supported: Vec<String>,
    pub media_default: Option<String>,
    pub media_ready: Vec<String>,
    pub media_col_ready: Vec<Media>,
    /// The printable area's border: from the first `media-col-ready` that carries one, else
    /// `media-col-default` (a PPD queue's `HWMargins`/`ImageableArea`).
    pub margins: Option<media::Margins>,
}

/// How long trouble (an `-error` reason, `offline`) may last before the job is given up.
const TROUBLE: Duration = Duration::from_secs(30);
/// How long a job may take at all.
const GIVE_UP: Duration = Duration::from_secs(600);

pub struct Cups {
    http: reqwest::Client,
    base: String,
}

/// A reason as the API stores it: without CUPS's `-error`/`-warning`/`-report` suffix, lowercase,
/// every character but a-z, 0-9, `-` and `_` a `-` (a vendor's `com.brother.cover-open-error`
/// becomes `com-brother-cover-open`), at most 100 characters.
pub fn normalize_reason(r: &str) -> String {
    let r = ["-error", "-warning", "-report"]
        .iter()
        .find_map(|suffix| r.strip_suffix(suffix))
        .unwrap_or(r);
    let out: String = r
        .chars()
        .map(|c| c.to_ascii_lowercase())
        .map(|c| {
            if c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_' {
                c
            } else {
                '-'
            }
        })
        .take(100)
        .collect();
    if out.is_empty() {
        "unknown".to_owned()
    } else {
        out
    }
}

/// A queue's name as one path segment of a CUPS URL: every byte but the unreserved ones
/// percent-encoded, so a name can never reach another path or a query.
pub fn encode_queue(queue: &str) -> String {
    let mut out = String::with_capacity(queue.len());
    for b in queue.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(char::from(b));
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

fn meaningful(reasons: &[String]) -> Option<String> {
    reasons
        .iter()
        .find(|r| r.as_str() != "none")
        .map(|r| normalize_reason(r))
}

fn troubled(reasons: &[String]) -> Option<String> {
    reasons
        .iter()
        .find(|r| r.ends_with("-error") || r.as_str() == "offline-report")
        .map(|r| normalize_reason(r))
}

/// The printer's own words first: an `-error` reason says more than `paused`, which CUPS adds to
/// every stopped queue.
fn why(printer_reasons: &[String]) -> Option<String> {
    troubled(printer_reasons).or_else(|| meaningful(printer_reasons))
}

/// A job's outcome from CUPS's job and printer states, or `None` while it is still on its way.
pub fn judge(
    job_state: i32,
    job_reasons: &[String],
    printer_state: i32,
    printer_reasons: &[String],
    troubled_for: Duration,
) -> Option<Outcome> {
    match job_state {
        9 => return Some(Outcome::Printed),
        7 | 8 => {
            let why = why(printer_reasons)
                .or_else(|| meaningful(job_reasons))
                .unwrap_or_else(|| "aborted".to_owned());
            return Some(Outcome::Failed(why));
        }
        6 => {
            return Some(Outcome::Failed(
                why(printer_reasons).unwrap_or_else(|| "stopped".to_owned()),
            ));
        }
        _ => {}
    }
    if printer_state == 5
        && let Some(why) = why(printer_reasons)
    {
        return Some(Outcome::Failed(why));
    }
    if troubled_for >= TROUBLE {
        return troubled(printer_reasons).map(Outcome::Failed);
    }
    None
}

fn texts(v: &[Value]) -> Vec<String> {
    v.iter()
        .filter_map(|x| x.text().map(str::to_owned))
        .collect()
}

impl Cups {
    pub fn new(base: &str) -> Cups {
        Cups {
            // Not `Client::new()`: reqwest 0.13 without a provider panics there (see `tls`).
            http: crate::tls::client_builder()
                .build()
                .expect("the preconfigured TLS client builds"),
            base: base.trim_end_matches('/').to_owned(),
        }
    }

    fn server_uri(&self) -> String {
        self.base.replacen("http://", "ipp://", 1)
    }

    fn uri(&self, queue: &str) -> String {
        format!("{}{}", self.server_uri(), Self::path(queue))
    }

    fn path(queue: &str) -> String {
        format!("/printers/{}", encode_queue(queue))
    }

    async fn call(&self, path: &str, body: Vec<u8>) -> anyhow::Result<ipp::Response> {
        let res = self
            .http
            .post(format!("{}{path}", self.base))
            .header("content-type", "application/ipp")
            .body(body)
            .timeout(Duration::from_secs(30))
            .send()
            .await
            .context("CUPS did not answer")?;
        let bytes = res.error_for_status()?.bytes().await?;
        let r = ipp::decode(&bytes)?;
        if r.status >= 0x0100 {
            bail!("CUPS refused with IPP status {:#06x}", r.status);
        }
        Ok(r)
    }

    pub async fn queues(&self) -> anyhow::Result<Vec<Queue>> {
        let req = Request::new(op::CUPS_GET_PRINTERS, 1, &format!("{}/", self.server_uri()))
            .op_many(
                tag::KEYWORD,
                "requested-attributes",
                &[
                    "printer-name",
                    "printer-make-and-model",
                    "device-uri",
                    "printer-state",
                    "printer-state-reasons",
                    "queued-job-count",
                    "media-supported",
                    "media-default",
                    "media-ready",
                    "media-col-ready",
                    "media-col-default",
                ],
            );
        let r = match self.call("/", req.encode(&[])).await {
            Ok(r) => r,
            // A CUPS without a single queue answers client-error-not-found.
            Err(e) if e.to_string().contains("0x0406") => return Ok(Vec::new()),
            Err(e) => return Err(e),
        };
        Ok(r.all(tag::PRINTER)
            .map(|a| Queue {
                name: get(a, "printer-name")
                    .first()
                    .and_then(Value::text)
                    .unwrap_or_default()
                    .to_owned(),
                make_model: get(a, "printer-make-and-model")
                    .first()
                    .and_then(Value::text)
                    .map(str::to_owned),
                device_uri: get(a, "device-uri")
                    .first()
                    .and_then(Value::text)
                    .map(str::to_owned),
                state: get(a, "printer-state")
                    .first()
                    .and_then(Value::int)
                    .unwrap_or(0),
                reasons: texts(get(a, "printer-state-reasons")),
                jobs: get(a, "queued-job-count")
                    .first()
                    .and_then(Value::int)
                    .unwrap_or(0),
                media_supported: texts(get(a, "media-supported")),
                media_default: get(a, "media-default")
                    .first()
                    .and_then(Value::text)
                    .map(str::to_owned),
                media_ready: texts(get(a, "media-ready")),
                media_col_ready: get(a, "media-col-ready")
                    .iter()
                    .filter_map(|c| match c {
                        Value::Collection(m) => m.iter().find_map(|(n, v)| match (n.as_str(), v) {
                            ("media-size", Value::Collection(size)) => media::from_col(size),
                            _ => None,
                        }),
                        _ => None,
                    })
                    .collect(),
                margins: get(a, "media-col-ready")
                    .iter()
                    .chain(get(a, "media-col-default"))
                    .find_map(|c| match c {
                        Value::Collection(m) => media::margins_from_col(m),
                        _ => None,
                    }),
            })
            .filter(|q| !q.name.is_empty())
            .collect())
    }

    pub async fn print(
        &self,
        queue: &str,
        name: &str,
        media: &str,
        pdf: Vec<u8>,
    ) -> anyhow::Result<i32> {
        let req = Request::new(op::PRINT_JOB, 2, &self.uri(queue))
            .op(tag::NAME, "job-name", name)
            .op(tag::MIME, "document-format", "application/pdf")
            .job(tag::KEYWORD, "media", media);
        let r = self.call(&Self::path(queue), req.encode(&pdf)).await?;
        r.first(tag::JOB)
            .and_then(|a| get(a, "job-id").first().and_then(Value::int))
            .context("CUPS answered Print-Job without a job-id")
    }

    /// A job of this name on this queue, finished or not: the agent's journal (decided question 5).
    pub async fn find_job(&self, queue: &str, name: &str) -> anyhow::Result<Option<i32>> {
        let req = Request::new(op::GET_JOBS, 3, &self.uri(queue))
            .op(tag::KEYWORD, "which-jobs", "all")
            .op_many(
                tag::KEYWORD,
                "requested-attributes",
                &["job-id", "job-name"],
            );
        let r = self.call(&Self::path(queue), req.encode(&[])).await?;
        Ok(r.all(tag::JOB).find_map(|a| {
            (get(a, "job-name").first().and_then(Value::text) == Some(name))
                .then(|| get(a, "job-id").first().and_then(Value::int))
                .flatten()
        }))
    }

    pub async fn job_state(&self, queue: &str, job: i32) -> anyhow::Result<(i32, Vec<String>)> {
        let req = Request::new(op::GET_JOB_ATTRIBUTES, 4, &self.uri(queue))
            .op_int(tag::INTEGER, "job-id", job)
            .op_many(
                tag::KEYWORD,
                "requested-attributes",
                &["job-state", "job-state-reasons"],
            );
        let r = self.call(&Self::path(queue), req.encode(&[])).await?;
        let a = r.first(tag::JOB).context("no job attributes")?;
        Ok((
            get(a, "job-state")
                .first()
                .and_then(Value::int)
                .unwrap_or(0),
            texts(get(a, "job-state-reasons")),
        ))
    }

    pub async fn printer_state(&self, queue: &str) -> anyhow::Result<(i32, Vec<String>)> {
        let req = Request::new(op::GET_PRINTER_ATTRIBUTES, 5, &self.uri(queue)).op_many(
            tag::KEYWORD,
            "requested-attributes",
            &["printer-state", "printer-state-reasons"],
        );
        let r = self.call(&Self::path(queue), req.encode(&[])).await?;
        let a = r.first(tag::PRINTER).context("no printer attributes")?;
        Ok((
            get(a, "printer-state")
                .first()
                .and_then(Value::int)
                .unwrap_or(0),
            texts(get(a, "printer-state-reasons")),
        ))
    }

    pub async fn cancel(&self, queue: &str, job: i32) -> anyhow::Result<()> {
        let req =
            Request::new(op::CANCEL_JOB, 6, &self.uri(queue)).op_int(tag::INTEGER, "job-id", job);
        self.call(&Self::path(queue), req.encode(&[]))
            .await
            .map(|_| ())
    }

    /// Polls until [`judge`] decides, for at most ten minutes. A job given up is cancelled in CUPS,
    /// so it can never print later behind the person's back; **Print again** is a new job.
    pub async fn wait(&self, queue: &str, job: i32) -> Outcome {
        let started = Instant::now();
        let mut trouble_since: Option<Instant> = None;
        loop {
            let states = tokio::try_join!(self.job_state(queue, job), self.printer_state(queue));
            if let Ok(((js, jr), (ps, pr))) = states {
                trouble_since = if troubled(&pr).is_some() {
                    trouble_since.or(Some(Instant::now()))
                } else {
                    None
                };
                let troubled_for = trouble_since.map_or(Duration::ZERO, |t| t.elapsed());
                if let Some(outcome) = judge(js, &jr, ps, &pr, troubled_for) {
                    if matches!(outcome, Outcome::Failed(_)) && !matches!(js, 7..=9) {
                        let _ = self.cancel(queue, job).await;
                    }
                    return outcome;
                }
            }
            if started.elapsed() >= GIVE_UP {
                let _ = self.cancel(queue, job).await;
                return Outcome::Failed("timeout".to_owned());
            }
            tokio::time::sleep(Duration::from_secs(1)).await;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    /// Mutation (MT8): `normalize_reason` returning its input -> `media-empty-error` stays and
    /// the first assertion fails.
    #[test]
    fn a_reason_loses_its_severity_suffix() {
        assert_eq!(normalize_reason("media-empty-error"), "media-empty");
        assert_eq!(normalize_reason("offline-report"), "offline");
        assert_eq!(normalize_reason("toner-low-warning"), "toner-low");
        assert_eq!(normalize_reason("cover-open"), "cover-open");
    }

    /// Mutation (MT-R, must-run with M2): the `.map(|c| ... '-')` step dropped -> the vendor's
    /// dotted reason keeps its dots, which the API used to refuse, and the assertion fails.
    #[test]
    fn a_reason_becomes_a_keyword_the_api_takes() {
        assert_eq!(
            normalize_reason("com.brother.ql-cover-open-error"),
            "com-brother-ql-cover-open"
        );
        assert_eq!(normalize_reason("Media Empty"), "media-empty");
        assert_eq!(normalize_reason("cups_filter-failed"), "cups_filter-failed");
        assert_eq!(normalize_reason("-error"), "unknown");
        assert_eq!(normalize_reason(&"x".repeat(150)).len(), 100);
    }

    /// Mutation (MT-Q): `encode_queue` returning its input -> the name's `/` and `?` reach the
    /// URL and the assertion fails.
    #[test]
    fn a_queue_name_is_one_path_segment() {
        assert_eq!(encode_queue("QL700"), "QL700");
        assert_eq!(encode_queue("a/../jobs?x"), "a%2F..%2Fjobs%3Fx");
        assert_eq!(encode_queue("Büro 1"), "B%C3%BCro%201");
        let c = Cups::new("http://localhost:631");
        assert_eq!(c.uri("a/b"), "ipp://localhost:631/printers/a%2Fb");
    }

    #[test]
    fn judging_a_job() {
        let none: Vec<String> = vec!["none".into()];
        let empty = vec!["media-empty-error".to_owned()];
        let paused = vec!["paused".to_owned(), "media-empty-error".to_owned()];
        assert_eq!(
            judge(9, &[], 3, &none, Duration::ZERO),
            Some(Outcome::Printed)
        );
        assert_eq!(
            judge(8, &[], 3, &empty, Duration::ZERO),
            Some(Outcome::Failed("media-empty".into()))
        );
        assert_eq!(
            judge(3, &[], 5, &empty, Duration::ZERO),
            Some(Outcome::Failed("media-empty".into())),
            "a stopped printer"
        );
        assert_eq!(
            judge(3, &[], 5, &paused, Duration::ZERO),
            Some(Outcome::Failed("media-empty".into())),
            "the error, not `paused`"
        );
        assert_eq!(
            judge(5, &[], 4, &empty, Duration::from_secs(5)),
            None,
            "a moment of trouble is waited out"
        );
        assert_eq!(
            judge(5, &[], 4, &empty, Duration::from_secs(31)),
            Some(Outcome::Failed("media-empty".into()))
        );
        assert_eq!(
            judge(3, &[], 4, &none, Duration::from_secs(600)),
            None,
            "busy is not failed"
        );
        assert_eq!(
            judge(
                7,
                &["job-canceled-by-user".into()],
                3,
                &none,
                Duration::ZERO
            ),
            Some(Outcome::Failed("job-canceled-by-user".into()))
        );
    }
}
