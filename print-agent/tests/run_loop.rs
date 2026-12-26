//! The run loop against a fake API, a fake CUPS and a fake sensor (label printers plan, task 19).

mod common;

use std::sync::Mutex;
use std::time::Duration;

use common::fake_api::{FakeApi, job, roll62};
use serde_json::json;
use taldro_print::api::Api;
use taldro_print::cups::Outcome;
use taldro_print::media::{Kind, Media, Source};
use taldro_print::run::{self, Queues, Sensor};
use uuid::Uuid;

#[derive(Default)]
struct FakeCups {
    existing: Option<i32>,
    printed: Mutex<Vec<(String, String, String)>>,
    /// CUPS is down: listing its queues fails.
    list_fails: bool,
    /// Asking CUPS for an existing job fails.
    find_fails: bool,
    /// How long a job takes to print.
    takes: Duration,
}

impl Queues for FakeCups {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        if self.list_fails {
            anyhow::bail!("connection refused");
        }
        Ok(vec![(
            "QL700".to_owned(),
            Some("Brother QL-700".to_owned()),
        )])
    }
    async fn find_job(&self, _queue: &str, _name: &str) -> anyhow::Result<Option<i32>> {
        if self.find_fails {
            anyhow::bail!("connection reset");
        }
        Ok(self.existing)
    }
    async fn print(
        &self,
        queue: &str,
        name: &str,
        media: &str,
        _pdf: Vec<u8>,
    ) -> anyhow::Result<i32> {
        self.printed
            .lock()
            .unwrap()
            .push((queue.to_owned(), name.to_owned(), media.to_owned()));
        Ok(1)
    }
    async fn wait(&self, _queue: &str, _job: i32) -> Outcome {
        tokio::time::sleep(self.takes).await;
        Outcome::Printed
    }
    async fn media_supported(&self, _queue: &str) -> Vec<String> {
        Vec::new()
    }
}

struct Loaded(Option<(Media, Source)>);

impl Sensor for Loaded {
    async fn current(&self, _queue: &str) -> Option<(Media, Source)> {
        self.0
    }
}

fn roll(w: f32) -> Option<(Media, Source)> {
    Some((
        Media {
            width_mm: w,
            length_mm: None,
            kind: Kind::Continuous,
            margins: None,
        },
        Source::Printer,
    ))
}

async fn drive(
    api: &FakeApi,
    cups: &FakeCups,
    sensor: &Loaded,
    results: usize,
) -> Vec<(String, serde_json::Value)> {
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    let loop_ = run::run(&client, cups, sensor, async {
        let _ = rx.await;
    });
    let watch = async {
        let r = api.results(results).await;
        let _ = tx.send(());
        r
    };
    let (_, r) = tokio::join!(loop_, watch);
    r
}

#[tokio::test]
async fn a_job_prints_with_its_custom_size_and_reports_printed() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(id, "QL700", roll62(), "printer", 26.0, b"%PDF-1.7"));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(62.0)), 1).await;
    assert_eq!(r[0], (id.to_string(), json!({ "state": "printed" })));
    assert_eq!(
        *cups.printed.lock().unwrap(),
        [(
            "QL700".to_owned(),
            format!("taldro-{id}"),
            "Custom.62x26mm".to_owned()
        )]
    );
}

/// Mutation (MT2, must-run): `&& !current.same_as(&job.media)` -> `&& false` in `run::handle` ->
/// the job prints on the 29 mm roll it was not drawn for and `printed` is not empty. Nothing else
/// compares the loaded roll with the job's.
#[tokio::test]
async fn a_roll_swapped_mid_way_reports_media_changed_and_prints_nothing() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(id, "QL700", roll62(), "printer", 26.0, b"%PDF-1.7"));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(29.0)), 1).await;
    assert_eq!(r[0].1["state"], "media_changed");
    assert_eq!(
        r[0].1["media"],
        json!({ "width_mm": 29.0, "length_mm": null, "kind": "continuous" })
    );
    assert!(
        cups.printed.lock().unwrap().is_empty(),
        "nothing printed on the wrong labels"
    );
}

#[tokio::test]
async fn a_manual_media_is_never_checked() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "QL700",
        roll62(),
        "manual",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(29.0)), 1).await;
    assert_eq!(r[0].1["state"], "printed");
}

#[tokio::test]
async fn a_job_cups_already_has_is_not_printed_again() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "QL700",
        roll62(),
        "printer",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups {
        existing: Some(41),
        ..FakeCups::default()
    };
    let r = drive(&api, &cups, &Loaded(roll(62.0)), 1).await;
    assert_eq!(r[0].1["state"], "printed");
    assert!(cups.printed.lock().unwrap().is_empty());
}

#[tokio::test]
async fn the_heartbeat_reports_every_queue_with_its_media() {
    let api = FakeApi::start().await;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    run::heartbeat(&client, &FakeCups::default(), &Loaded(roll(62.0)))
        .await
        .unwrap();
    let reports = api.state.lock().unwrap().reports.clone();
    assert_eq!(reports[0]["queues"][0]["queue"], "QL700");
    assert_eq!(reports[0]["queues"][0]["make_model"], "Brother QL-700");
    assert_eq!(reports[0]["queues"][0]["media"], roll62());
    assert_eq!(reports[0]["queues"][0]["media_source"], "printer");
    assert_eq!(api.state.lock().unwrap().bearers[0], "Bearer tpa_test");
}

/// Mutation (MT11): `Err(ApiError::Unauthorized) => return Err(Revoked.into())` in the heartbeat
/// arm of `run::run` -> a warning, and the loop keeps asking; the five-second timeout fails.
#[tokio::test]
async fn a_revoked_agent_stops_and_says_so() {
    let api = FakeApi::start().await;
    api.state.lock().unwrap().unauthorized = true;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let ended = tokio::time::timeout(
        Duration::from_secs(5),
        run::run(
            &client,
            &FakeCups::default(),
            &Loaded(None),
            std::future::pending(),
        ),
    )
    .await
    .expect("a revoked agent stops by itself");
    assert!(ended.unwrap_err().downcast_ref::<run::Revoked>().is_some());
}

/// Mutation (MT4, must-run): `redirect(Policy::none())` -> `redirect(Policy::limited(10))` in
/// `Api::new` -> the client follows the 307 and the second server is hit. reqwest would strip the
/// bearer on a cross-origin hop, which is why the assertion is on the hit itself, not on the
/// header: with `Policy::none()` nothing whatever reaches another host.
#[tokio::test]
async fn the_credential_never_follows_a_redirect() {
    let trap = FakeApi::start().await;
    let api = FakeApi::start().await;
    api.state.lock().unwrap().redirect_to = Some(format!("{}/api/v1/agent/jobs/next", trap.url));
    let client = Api::new(&api.url, Some("tpa_secret".to_owned())).unwrap();
    assert!(
        client.next(0).await.is_err(),
        "a redirect is an error, never followed"
    );
    assert_eq!(
        trap.state.lock().unwrap().hits,
        0,
        "nothing reached the other host"
    );
}

/// Mutation (MT-U): `if !known` -> `if false` in `run::handle` -> the job goes to CUPS on a
/// queue this machine never reported, `printed` is not empty and the reason is `printed`.
#[tokio::test]
async fn a_job_for_a_queue_cups_does_not_have_fails_unknown_queue() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(
        id,
        "Office/../admin",
        roll62(),
        "manual",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(62.0)), 1).await;
    assert_eq!(
        r[0],
        (
            id.to_string(),
            json!({ "state": "failed", "reason": "unknown-queue" })
        )
    );
    assert!(cups.printed.lock().unwrap().is_empty());
}

/// Mutation (MT-A): drop `.filter(|(m, _)| m.in_range())` in `run::heartbeat` -> the A4 sheet is
/// reported and the `is_null` assertion fails.
#[tokio::test]
async fn the_heartbeat_reports_paper_as_unknown_media() {
    let api = FakeApi::start().await;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let a4 = Media {
        width_mm: 210.0,
        length_mm: Some(297.0),
        kind: Kind::DieCut,
        margins: None,
    };
    run::heartbeat(
        &client,
        &FakeCups::default(),
        &Loaded(Some((a4, Source::Cups))),
    )
    .await
    .unwrap();
    let reports = api.state.lock().unwrap().reports.clone();
    assert_eq!(reports[0]["queues"][0]["queue"], "QL700");
    assert!(reports[0]["queues"][0]["media"].is_null(), "{}", reports[0]);
    assert!(reports[0]["queues"][0]["media_source"].is_null());
}

/// The loop for `for_`, then stopped.
async fn run_for(api: &FakeApi, cups: &FakeCups, sensor: &Loaded, for_: Duration) {
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    run::run(&client, cups, sensor, tokio::time::sleep(for_))
        .await
        .unwrap();
}

/// A server whose `next` is a 404 (a proxy in front of it, an API without the route) is backed
/// off from like any failure. Before, a 404 reset the backoff and the agent asked again at once:
/// 21 000 requests in ten seconds.
/// Mutation (must-run): `Ok(()) | Err(ApiError::NotFound) => backoff.reset()` in `run_beating` ->
/// hundreds of requests and the `nexts` assertion fails.
#[tokio::test]
async fn a_404_from_next_is_backed_off() {
    let api = FakeApi::start().await;
    api.state.lock().unwrap().next_not_found = true;
    run_for(
        &api,
        &FakeCups::default(),
        &Loaded(None),
        Duration::from_millis(2500),
    )
    .await;
    let nexts = api.state.lock().unwrap().nexts;
    assert!((1..=4).contains(&nexts), "{nexts} requests in 2.5 s");
}

/// CUPS down while a job arrives: no result, so the server hands the job out again; before, the
/// job failed for good as `unknown-queue`.
/// Mutation (must-run): `Err(_) => return Ok(())` on `cups.list()` in `handle` -> treated as an
/// empty list, the job's result is `unknown-queue` and `results` is not empty.
#[tokio::test]
async fn cups_down_leaves_the_job_for_later() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "QL700",
        roll62(),
        "printer",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups {
        list_fails: true,
        ..FakeCups::default()
    };
    run_for(&api, &cups, &Loaded(roll(62.0)), Duration::from_millis(800)).await;
    let st = api.state.lock().unwrap();
    assert_eq!(st.nexts.min(1), 1, "the job was taken");
    assert!(st.results.is_empty(), "{:?}", st.results);
    assert!(cups.printed.lock().unwrap().is_empty());
}

/// CUPS could not say whether it already has the job: printing anyway could print the label a
/// second time, so the job is left for later.
/// Mutation (must-run): `.unwrap_or(None)` on `find_job` -> the label is printed and reported.
#[tokio::test]
async fn a_failed_lookup_never_prints_a_second_copy() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "QL700",
        roll62(),
        "printer",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups {
        find_fails: true,
        ..FakeCups::default()
    };
    run_for(&api, &cups, &Loaded(roll(62.0)), Duration::from_millis(800)).await;
    assert!(api.state.lock().unwrap().results.is_empty());
    assert!(cups.printed.lock().unwrap().is_empty());
}

/// A job CUPS takes minutes over: the agent keeps reporting meanwhile, so the server neither shows
/// it offline nor lets the owner cancel a label that is still printing.
/// Mutation: the `sleep_until(due)` arm dropped from `run_beating` -> one report, before the job.
#[tokio::test]
async fn the_heartbeat_goes_on_while_a_job_prints() {
    let api = FakeApi::start().await;
    api.push(job(
        Uuid::new_v4(),
        "QL700",
        roll62(),
        "printer",
        26.0,
        b"%PDF-1.7",
    ));
    let cups = FakeCups {
        takes: Duration::from_millis(1500),
        ..FakeCups::default()
    };
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let sensor = Loaded(roll(62.0));
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    let loop_ = run::run_beating(
        &client,
        &cups,
        &sensor,
        async {
            let _ = rx.await;
        },
        Duration::from_millis(200),
    );
    let watch = async {
        api.results(1).await;
        let reports = api.state.lock().unwrap().reports.len();
        let _ = tx.send(());
        reports
    };
    let (_, reports) = tokio::join!(loop_, watch);
    assert!(reports >= 4, "{reports} reports while the job printed");
}

struct ManyQueues(usize);

impl Queues for ManyQueues {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        Ok((0..self.0).map(|i| (format!("Q{i:02}"), None)).collect())
    }
    async fn find_job(&self, _queue: &str, _name: &str) -> anyhow::Result<Option<i32>> {
        Ok(None)
    }
    async fn print(&self, _: &str, _: &str, _: &str, _: Vec<u8>) -> anyhow::Result<i32> {
        Ok(1)
    }
    async fn wait(&self, _queue: &str, _job: i32) -> Outcome {
        Outcome::Printed
    }
    async fn media_supported(&self, _queue: &str) -> Vec<String> {
        Vec::new()
    }
}

/// Labels in the last few queues only.
struct LoadedFrom(usize);

impl Sensor for LoadedFrom {
    async fn current(&self, queue: &str) -> Option<(Media, Source)> {
        let i: usize = queue[1..].parse().unwrap();
        if i >= self.0 { roll(62.0) } else { None }
    }
}

/// A print server with more queues than one report may carry (50) reports the ones with labels
/// first and stops at 50; before, it sent them all and the server refused the report whole.
/// Mutation: drop `queues.truncate(MAX_QUEUES)` -> 60 queues reported.
/// Mutation: drop the sort -> Q55..Q59, the label printers, are cut.
#[tokio::test]
async fn sixty_queues_report_the_label_printers_first_and_fifty_in_all() {
    let api = FakeApi::start().await;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    run::heartbeat(&client, &ManyQueues(60), &LoadedFrom(55))
        .await
        .unwrap();
    let report = api.state.lock().unwrap().reports[0].clone();
    let names: Vec<&str> = report["queues"]
        .as_array()
        .unwrap()
        .iter()
        .map(|q| q["queue"].as_str().unwrap())
        .collect();
    assert_eq!(names.len(), run::MAX_QUEUES);
    assert_eq!(names[..5], ["Q55", "Q56", "Q57", "Q58", "Q59"]);
    assert_eq!(names[5], "Q00");
}

/// A pairing code is spent by the exchange: a config file that cannot be written is found out
/// before the code goes to the server.
/// Mutation: drop `Config::check_writable(path)?` in `run::pair` -> the server is asked (`hits`).
#[tokio::test]
async fn pairing_checks_the_config_can_be_written_before_it_spends_the_code() {
    let api = FakeApi::start().await;
    let dir = tempfile::tempdir().unwrap();
    let file = dir.path().join("not-a-directory");
    std::fs::write(&file, "").unwrap();
    let path = file.join("config.toml");
    let r = run::pair(&path, &api.url, "ABCD-EFGH", false).await;
    assert!(r.is_err());
    assert_eq!(api.state.lock().unwrap().hits, 0, "the code never left");
}
