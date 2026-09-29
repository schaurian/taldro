//! The agent against a real cupsd with stub backends (tests/cups/cupsd-tests.sh starts it). Label
//! printers plan, task 19; decided question 20.
#![cfg(feature = "cups-tests")]

mod common;

use std::path::PathBuf;

use common::fake_api::{FakeApi, job, roll62};
use taldro_print::api::Api;
use taldro_print::cups::Cups;
use taldro_print::media::{Media, Source};
use taldro_print::run::{self, Sensor};
use uuid::Uuid;

struct Nothing;

impl Sensor for Nothing {
    async fn current(&self, _queue: &str) -> Option<(Media, Source)> {
        None
    }
}

fn cups() -> Cups {
    Cups::new(
        &std::env::var("TALDRO_TEST_CUPS")
            .expect("run through print-agent/tests/cups/cupsd-tests.sh"),
    )
}

/// Files the `taldro-ok` backend wrote for one job: `taldro-<job>-<cups id>.pdf`.
fn copies(job: Uuid) -> Vec<PathBuf> {
    let dir = PathBuf::from(std::env::var("TALDRO_TEST_PRINTED").unwrap());
    std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| {
            p.file_name()
                .unwrap()
                .to_string_lossy()
                .starts_with(&format!("taldro-{job}-"))
        })
        .collect()
}

async fn drive(api: &FakeApi, results: usize) -> Vec<(String, serde_json::Value)> {
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let cups = cups();
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    let loop_ = run::run(&client, &cups, &Nothing, async {
        let _ = rx.await;
    });
    let watch = async {
        let r = api.results(results).await;
        let _ = tx.send(());
        r
    };
    tokio::join!(loop_, watch).1
}

#[tokio::test]
async fn the_queues_are_listed() {
    let names: Vec<String> = cups()
        .queues()
        .await
        .unwrap()
        .into_iter()
        .map(|q| q.name)
        .collect();
    assert!(
        names.contains(&"ok".to_owned()) && names.contains(&"fail".to_owned()),
        "{names:?}"
    );
}

#[tokio::test]
async fn a_job_arrives_as_a_file_and_reports_printed() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(
        id,
        "ok",
        roll62(),
        "cups",
        26.0,
        b"%PDF-1.7\n%taldro\n",
    ));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "printed");
    let files = copies(id);
    assert_eq!(files.len(), 1, "{files:?}");
    assert_eq!(std::fs::read(&files[0]).unwrap(), b"%PDF-1.7\n%taldro\n");
}

/// Mutation (MT9): the stopped-printer arm of `cups::judge` answering `Outcome::Printed` -> the
/// out-of-labels backend reports `printed` and the state assertion fails.
#[tokio::test]
async fn a_failing_backend_reports_failed_with_its_reason() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "fail",
        roll62(),
        "cups",
        26.0,
        b"%PDF-1.7",
    ));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "failed");
    assert_eq!(r[0].1["reason"], "media-empty");
}

#[tokio::test]
async fn an_agent_that_was_offline_drains_its_waiting_jobs() {
    let api = FakeApi::start().await;
    let ids: Vec<Uuid> = (0..3).map(|_| Uuid::new_v4()).collect();
    for id in &ids {
        api.push(job(*id, "ok", roll62(), "cups", 26.0, b"%PDF-1.7"));
    }
    let r = drive(&api, 3).await;
    assert!(r.iter().all(|(_, v)| v["state"] == "printed"), "{r:?}");
    for id in ids {
        assert_eq!(copies(id).len(), 1);
    }
}

/// Mutation (MT1, must-run): `if let Some(existing) = cups.find_job(..)` -> `if let Some(existing)
/// = None::<i32>` in `run::handle` -> the job CUPS already printed before the "crash" is printed a
/// second time and `copies(id).len()` is 2. CUPS's job history is the agent's only journal.
#[tokio::test]
async fn a_restart_does_not_print_a_job_twice() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    let name = format!("taldro-{id}");
    // The agent before its crash: it handed the job to CUPS and died before reporting.
    let cups = cups();
    let before = cups
        .print("ok", &name, "Custom.62x26mm", b"%PDF-1.7".to_vec())
        .await
        .unwrap();
    assert!(matches!(
        cups.wait("ok", before).await,
        taldro_print::cups::Outcome::Printed
    ));
    // The server hands the job out again after 90 s; the restarted agent gets it.
    api.push(job(id, "ok", roll62(), "cups", 26.0, b"%PDF-1.7"));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "printed");
    assert_eq!(copies(id).len(), 1, "one label, not two");
}
