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
}

impl Queues for FakeCups {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        Ok(vec![(
            "QL700".to_owned(),
            Some("Brother QL-700".to_owned()),
        )])
    }
    async fn find_job(&self, _queue: &str, _name: &str) -> anyhow::Result<Option<i32>> {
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
