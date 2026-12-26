//! Reminders (docs/superpowers/specs/2026-12-25-reminders.md): settings, maintenance tasks, and the
//! run -- scoping, grouping, idempotency and delivery -- against a local ntfy/webhook stand-in and
//! the test mailer.

use crate::common::*;
use axum::Json;
use axum::extract::State;
use axum::routing::post;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::{Arc, Mutex};
use taldro::reminders::sweep::{self, REMINDER_LOCK_CLASS, REMINDER_LOCK_KEY};
use time::{Date, Duration, OffsetDateTime};
use uuid::Uuid;

/// A stand-in for ntfy and for a webhook receiver: records every POST body, answers `status`.
#[derive(Clone, Default)]
struct Hook {
    seen: Arc<Mutex<Vec<(String, Value)>>>,
    status: Arc<AtomicU16>,
}

impl Hook {
    async fn start() -> (Hook, String) {
        let hook = Hook::default();
        hook.status.store(200, Ordering::SeqCst);
        async fn record(
            State(h): State<Hook>,
            uri: http::Uri,
            Json(body): Json<Value>,
        ) -> StatusCode {
            h.seen.lock().unwrap().push((uri.path().to_owned(), body));
            StatusCode::from_u16(h.status.load(Ordering::SeqCst)).unwrap()
        }
        let app = axum::Router::new()
            .route("/", post(record))
            .route("/{*rest}", post(record))
            .with_state(hook.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        (hook, format!("http://{addr}"))
    }

    fn bodies(&self, path: &str) -> Vec<Value> {
        self.seen
            .lock()
            .unwrap()
            .iter()
            .filter(|(p, _)| p == path)
            .map(|(_, b)| b.clone())
            .collect()
    }

    fn fail(&self) {
        self.status.store(500, Ordering::SeqCst);
    }

    fn heal(&self) {
        self.status.store(200, Ordering::SeqCst);
    }
}

fn today() -> Date {
    OffsetDateTime::now_utc().date()
}

fn noon(day: Date) -> OffsetDateTime {
    day.with_hms(12, 0, 0).unwrap().assume_utc()
}

fn iso(d: Date) -> String {
    d.to_string()
}

async fn put_settings(app: &App, s: &Session, body: Value) -> Resp {
    app.req("PUT", "/api/v1/me/reminders", Some(&s.token), Some(body))
        .await
}

fn settings(webhook: Option<&str>) -> Value {
    json!({
        "warranty": true, "warranty_days": 30, "maintenance": true, "email": false,
        "webhook_url": webhook,
    })
}

async fn item_with_warranty(app: &App, s: &Session, inv: Uuid, name: &str, until: Date) -> Uuid {
    create_item(
        app,
        s,
        inv,
        json!({ "name": name, "purchase": {
            "purchased_on": iso(today() - Duration::days(700)),
            "warranty_until": iso(until), "warranty_source": "manual" } }),
    )
    .await
}

async fn task(app: &App, s: &Session, inv: Uuid, item: Uuid, title: &str, due: Date) -> Uuid {
    app.post(
        &format!("/inventories/{inv}/items/{item}/maintenance"),
        &s.token,
        json!({ "title": title, "every": 6, "unit": "month", "next_due": iso(due) }),
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

fn item_names(body: &Value, key: &str) -> Vec<String> {
    let mut names: Vec<String> = body[key]
        .as_array()
        .unwrap()
        .iter()
        .map(|l| l["item"].as_str().unwrap().to_owned())
        .collect();
    names.sort();
    names
}

#[sqlx::test]
async fn settings_start_off_and_round_trip(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap_verified(&app).await;
    let got = app
        .get("/me/reminders", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["warranty"], false);
    assert_eq!(got["warranty_days"], 30);
    assert_eq!(
        got["available_channels"],
        json!(["email", "ntfy", "webhook"])
    );
    let put = put_settings(
        &app,
        &s,
        json!({ "warranty": true, "warranty_days": 14, "maintenance": false, "email": true,
                "ntfy_server": "https://ntfy.example.com", "ntfy_topic": "home-1",
                "webhook_url": "  " }),
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(put["webhook_url"], Value::Null, "blank is none");
    let got = app
        .get("/me/reminders", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["warranty_days"], 14);
    assert_eq!(got["ntfy_topic"], "home-1");
    assert_eq!(got["email"], true);
    put_settings(
        &app,
        &s,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": true,
                                    "email": false, "webhook_url": "file:///etc/passwd" }),
    )
    .await
    .expect_invalid("webhook_url");
}

/// Spec, "Channels": `TALDRO_REMINDER_CHANNELS` decides what exists; a server without mail does
/// not offer email.
#[sqlx::test]
async fn the_operator_decides_which_channels_exist(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests();
    config.reminders.as_mut().unwrap().webhook = false;
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let got = app
        .get("/me/reminders", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(got["available_channels"], json!(["ntfy"]));
    put_settings(&app, &s, settings(Some("https://example.com/hook")))
        .await
        .expect_invalid("webhook_url");
    put_settings(
        &app,
        &s,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": true, "email": true }),
    )
    .await
    .expect_invalid("email");
}

#[sqlx::test]
async fn maintenance_tasks_are_listed_edited_and_done(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Extractor hood" })).await;
    let base = format!("/inventories/{inv}/items/{item}/maintenance");
    // Without a date, the first one is one interval from today.
    let created = app
        .post(
            &base,
            &owner.token,
            json!({ "title": " Replace filter ", "every": 2, "unit": "week" }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(created["title"], "Replace filter");
    assert_eq!(created["next_due"], iso(today() + Duration::weeks(2)));
    assert_eq!(created["last_done"], Value::Null);
    let id = created["id"].as_str().unwrap().to_owned();
    // A viewer reads, never writes.
    let list = app
        .get(&base, &viewer.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(list["tasks"].as_array().unwrap().len(), 1);
    app.post(
        &base,
        &viewer.token,
        json!({ "title": "x", "every": 1, "unit": "day" }),
    )
    .await
    .expect(StatusCode::FORBIDDEN);
    app.post(&format!("{base}/{id}/done"), &viewer.token, json!({}))
        .await
        .expect(StatusCode::FORBIDDEN);
    // Done: counted from today.
    let done = app
        .post(&format!("{base}/{id}/done"), &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(done["last_done"], iso(today()));
    assert_eq!(done["next_due"], iso(today() + Duration::weeks(2)));
    let patched = app
        .patch(
            &format!("{base}/{id}"),
            &owner.token,
            json!({ "every": 3, "unit": "day", "next_due": "2027-03-01" }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        (
            patched["every"].clone(),
            patched["unit"].clone(),
            patched["next_due"].clone()
        ),
        (json!(3), json!("day"), json!("2027-03-01"))
    );
    app.patch(
        &format!("{base}/{id}"),
        &owner.token,
        json!({ "title": null }),
    )
    .await
    .expect_invalid("title");
    app.post(
        &base,
        &owner.token,
        json!({ "title": "ok", "every": 0, "unit": "day" }),
    )
    .await
    .expect_invalid("every");
    // Another inventory's item is not reachable through this one.
    let other = create_inventory(&app, &owner, "Cellar").await;
    app.get(
        &format!("/inventories/{other}/items/{item}/maintenance"),
        &owner.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    app.delete(&format!("{base}/{id}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.delete(&format!("{base}/{id}"), &owner.token)
        .await
        .expect(StatusCode::NOT_FOUND);
    // A trashed item takes no new task.
    app.delete(&format!("/inventories/{inv}/items/{item}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    app.post(
        &base,
        &owner.token,
        json!({ "title": "x", "every": 1, "unit": "day" }),
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}

/// MUST-RUN (privacy). A digest lists only what the recipient's memberships let them see, only
/// live items, only inside their window -- and is grouped in one message.
/// Mutation: drop `join memberships m ...` from the warranty query -> the member is sent the
/// cellar's freezer.
#[sqlx::test]
async fn a_digest_lists_only_inventories_the_recipient_belongs_to(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    let home = owner.inventory_id;
    let cellar = create_inventory(&app, &owner, "Cellar").await;
    let member = direct_member(&pool, home, "kim@example.com", "viewer").await;
    item_with_warranty(
        &app,
        &owner,
        home,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    item_with_warranty(&app, &owner, home, "Far off", today() + Duration::days(200)).await;
    item_with_warranty(&app, &owner, home, "Expired", today() - Duration::days(1)).await;
    let trashed =
        item_with_warranty(&app, &owner, home, "Trashed", today() + Duration::days(5)).await;
    app.delete(
        &format!("/inventories/{home}/items/{trashed}"),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    item_with_warranty(&app, &owner, cellar, "Freezer", today() + Duration::days(3)).await;
    let hood = create_item(&app, &owner, home, json!({ "name": "Hood" })).await;
    task(&app, &owner, home, hood, "Replace filter", today()).await;
    let boiler = create_item(&app, &owner, cellar, json!({ "name": "Boiler" })).await;
    task(
        &app,
        &owner,
        cellar,
        boiler,
        "Service",
        today() - Duration::days(3),
    )
    .await;
    put_settings(&app, &member, settings(Some(&format!("{url}/member"))))
        .await
        .expect(StatusCode::OK);
    put_settings(&app, &owner, settings(Some(&format!("{url}/owner"))))
        .await
        .expect(StatusCode::OK);

    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!((report.ran, report.sent, report.failed), (true, 2, 0));

    let member_bodies = hook.bodies("/member");
    assert_eq!(member_bodies.len(), 1, "one message per user");
    assert_eq!(item_names(&member_bodies[0], "warranty"), ["Dishwasher"]);
    assert_eq!(item_names(&member_bodies[0], "maintenance"), ["Hood"]);
    let owner_bodies = hook.bodies("/owner");
    assert_eq!(owner_bodies.len(), 1);
    assert_eq!(
        item_names(&owner_bodies[0], "warranty"),
        ["Dishwasher", "Freezer"]
    );
    assert_eq!(
        item_names(&owner_bodies[0], "maintenance"),
        ["Boiler", "Hood"]
    );
    assert_eq!(owner_bodies[0]["event"], "taldro.reminders");
    assert_eq!(owner_bodies[0]["test"], false);
}

/// Leaving an inventory ends its reminders on the next run.
#[sqlx::test]
async fn a_removed_member_is_not_reminded(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    let home = owner.inventory_id;
    let member = direct_member(&pool, home, "kim@example.com", "editor").await;
    item_with_warranty(
        &app,
        &owner,
        home,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(&app, &member, settings(Some(&format!("{url}/member"))))
        .await
        .expect(StatusCode::OK);
    app.delete(
        &format!("/inventories/{home}/members/{}", member.user_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(report.sent, 0);
    assert!(hook.bodies("/member").is_empty());
}

/// MUST-RUN (idempotency). A second run on the same day -- a restart, a second replica -- sends
/// nothing, not even what fell due since; the next day sends only what is new.
/// Mutation: drop the `not exists (... reminder_digests ...)` from `recipients` and the
/// `on conflict do nothing` guard in `claim` (make `took` always true) -> the second run sends
/// again.
#[sqlx::test]
async fn a_second_run_never_sends_the_same_reminder_twice(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    let home = owner.inventory_id;
    item_with_warranty(
        &app,
        &owner,
        home,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(&app, &owner, settings(Some(&format!("{url}/owner"))))
        .await
        .expect(StatusCode::OK);
    sweep::run_once(&app.state, noon(today())).await.unwrap();
    let again = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(again.sent, 0);
    assert_eq!(hook.bodies("/owner").len(), 1);
    // Something new falling due later the same day waits for tomorrow: one message a day.
    let kettle = create_item(&app, &owner, home, json!({ "name": "Kettle" })).await;
    task(&app, &owner, home, kettle, "Descale", today()).await;
    let same_day = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(same_day.sent, 0);
    assert_eq!(hook.bodies("/owner").len(), 1);
    // Tomorrow: the dishwasher was already sent; the tasks that fell due are new.
    let hood = create_item(&app, &owner, home, json!({ "name": "Hood" })).await;
    task(
        &app,
        &owner,
        home,
        hood,
        "Replace filter",
        today() + Duration::days(1),
    )
    .await;
    let tomorrow = sweep::run_once(&app.state, noon(today() + Duration::days(1)))
        .await
        .unwrap();
    assert_eq!(tomorrow.sent, 1);
    let bodies = hook.bodies("/owner");
    assert_eq!(bodies.len(), 2);
    assert!(
        item_names(&bodies[1], "warranty").is_empty(),
        "{}",
        bodies[1]
    );
    assert_eq!(item_names(&bodies[1], "maintenance"), ["Hood", "Kettle"]);
    // The day after, nothing at all.
    let after = sweep::run_once(&app.state, noon(today() + Duration::days(2)))
        .await
        .unwrap();
    assert_eq!(after.sent, 0);
}

/// MUST-RUN (idempotency across replicas). A run that does not get the advisory lock does nothing.
/// Mutation: ignore `locked` (treat it as always true) -> the run sends while another holds it.
#[sqlx::test]
async fn a_run_without_the_lock_does_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    item_with_warranty(
        &app,
        &owner,
        owner.inventory_id,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(&app, &owner, settings(Some(&format!("{url}/owner"))))
        .await
        .expect(StatusCode::OK);
    let mut other = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock($1, $2)")
        .bind(REMINDER_LOCK_CLASS)
        .bind(REMINDER_LOCK_KEY)
        .execute(&mut *other)
        .await
        .unwrap();
    let held = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert!(!held.ran);
    assert!(hook.bodies("/owner").is_empty());
    other.rollback().await.unwrap();
    let free = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(free.sent, 1);
}

/// Every channel failing gives the day back, so the next run retries; nothing before the hour.
/// Mutation: drop the `release` call -> the retry sends nothing.
#[sqlx::test]
async fn a_failed_delivery_is_retried_and_nothing_goes_before_the_hour(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests();
    config.reminders.as_mut().unwrap().hour = 7;
    let app = App::with_config(pool.clone(), config);
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    item_with_warranty(
        &app,
        &owner,
        owner.inventory_id,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(&app, &owner, settings(Some(&format!("{url}/owner"))))
        .await
        .expect(StatusCode::OK);
    let early = sweep::run_once(&app.state, today().with_hms(6, 59, 0).unwrap().assume_utc())
        .await
        .unwrap();
    assert!(!early.ran);
    hook.fail();
    let failed = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!((failed.sent, failed.failed), (0, 1));
    hook.heal();
    let retried = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(retried.sent, 1);
    let bodies = hook.bodies("/owner");
    assert_eq!(bodies.len(), 2, "the failed attempt and the retry");
    assert_eq!(item_names(&bodies[1], "warranty"), ["Dishwasher"]);
}

/// ntfy's JSON publish and the mail both carry the same digest.
#[sqlx::test]
async fn ntfy_and_email_carry_the_digest(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap_verified(&app).await;
    item_with_warranty(
        &app,
        &owner,
        owner.inventory_id,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(
        &app,
        &owner,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": false, "email": true,
                "ntfy_server": url, "ntfy_topic": "taldro-home" }),
    )
    .await
    .expect(StatusCode::OK);
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(report.sent, 1);
    let ntfy = hook.bodies("/");
    assert_eq!(ntfy.len(), 1);
    assert_eq!(ntfy[0]["topic"], "taldro-home");
    assert_eq!(ntfy[0]["title"], "taldro: 1 warranty ending soon");
    let message = ntfy[0]["message"].as_str().unwrap();
    assert!(
        message.contains("Home\n  - Dishwasher: warranty ends"),
        "{message}"
    );
    let mail = app.mail().last_to(&owner.email).expect("a reminder mail");
    assert_eq!(mail.subject, "[taldro] 1 warranty ending soon");
    assert!(mail.body.contains("Dishwasher"), "{}", mail.body);
}

/// An unverified address is never mailed.
#[sqlx::test]
async fn an_unverified_address_gets_no_reminder_mail(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let owner = bootstrap(&app).await;
    item_with_warranty(
        &app,
        &owner,
        owner.inventory_id,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    put_settings(
        &app,
        &owner,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": false, "email": true }),
    )
    .await
    .expect(StatusCode::OK);
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(report.sent, 0);
    assert!(
        app.mail()
            .sent()
            .iter()
            .all(|m| !m.subject.contains("warranty"))
    );
}

/// The test send reports per channel and never the far end's answer; five a minute.
#[sqlx::test]
async fn a_test_send_reports_each_channel_and_is_limited(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    put_settings(
        &app,
        &owner,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": true, "email": false,
                "ntfy_server": url, "ntfy_topic": "t1", "webhook_url": format!("{url}/hook") }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        res,
        json!({ "ntfy": { "delivered": true }, "webhook": { "delivered": true } })
    );
    assert_eq!(hook.bodies("/hook")[0]["test"], true);
    hook.fail();
    let res = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(res["webhook"], json!({ "delivered": false }));
    for _ in 0..3 {
        app.post("/me/reminders/test", &owner.token, json!({}))
            .await
            .expect(StatusCode::OK);
    }
    app.post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS);
}

/// api-fuzz found the handler taking `""` for `ntfy_topic` while the document's pattern refused it.
/// `""` means "clear this field", so the document says so and the handler stores null.
/// Mutation: put the pattern back to `^[A-Za-z0-9_-]{1,64}$` -> the document refuses `""`.
#[sqlx::test]
async fn an_empty_string_clears_a_channel_and_the_document_allows_it(pool: PgPool) {
    let app = App::with_mail(pool);
    let s = bootstrap_verified(&app).await;
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let props = &doc["components"]["schemas"]["ReminderSettingsWrite"]["properties"];
    assert_eq!(props["ntfy_topic"]["pattern"], "^([A-Za-z0-9_-]{1,64})?$");
    for field in ["ntfy_server", "webhook_url"] {
        assert!(
            props[field].get("pattern").is_none(),
            "{field} has a pattern"
        );
        assert!(
            props[field].get("minLength").is_none(),
            "{field} has a minLength"
        );
    }
    let put = put_settings(
        &app,
        &s,
        json!({ "warranty": false, "warranty_days": 30, "maintenance": false, "email": false,
                "ntfy_server": "", "ntfy_topic": "", "webhook_url": "" }),
    )
    .await
    .expect(StatusCode::OK)
    .json();
    for field in ["ntfy_server", "ntfy_topic", "webhook_url"] {
        assert_eq!(put[field], Value::Null, "{field}");
    }
}

/// A server with private addresses refused, as every server is unless its operator says otherwise.
fn public_only(pool: PgPool) -> App {
    let mut config = taldro::config::Config::for_tests();
    config
        .reminders
        .as_mut()
        .expect("reminders on")
        .allow_private = false;
    App::with_config(pool, config)
}

/// MUST-RUN (SSRF). A user's ntfy server or webhook may not point at the API's own network:
/// loopback by address, and loopback by a name that resolves to it.
/// Mutation: skip the literal-address check in `deliver::post` -> the webhook at 127.0.0.1 is
/// reached; drop `dns_resolver(PublicOnly)` -> ntfy at `localhost` is reached.
#[sqlx::test]
async fn a_private_address_is_never_reached(pool: PgPool) {
    let app = public_only(pool.clone());
    let (hook, url) = Hook::start().await;
    let port = url.rsplit(':').next().unwrap().to_owned();
    let owner = bootstrap(&app).await;
    put_settings(
        &app,
        &owner,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": false, "email": false,
                "ntfy_server": format!("http://localhost:{port}"), "ntfy_topic": "t1",
                "webhook_url": format!("{url}/hook") }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        res,
        json!({ "ntfy": { "delivered": false }, "webhook": { "delivered": false } })
    );
    item_with_warranty(
        &app,
        &owner,
        owner.inventory_id,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!((report.sent, report.failed), (0, 1));
    assert!(
        hook.seen.lock().unwrap().is_empty(),
        "a private address was reached"
    );
}

/// MUST-RUN (SSRF). A redirect is not followed: a public URL cannot hand the request on to
/// somewhere else (a 307 keeps the method and the body).
/// Mutation: drop `.redirect(Policy::none())` from `deliver::client` -> the target gets the POST.
#[sqlx::test]
async fn a_redirect_is_not_followed(pool: PgPool) {
    let app = App::new(pool.clone());
    let (target, target_url) = Hook::start().await;
    let to = format!("{target_url}/stolen");
    let redirector = axum::Router::new().route(
        "/{*rest}",
        post(move || {
            let to = to.clone();
            async move {
                (
                    StatusCode::TEMPORARY_REDIRECT,
                    [(http::header::LOCATION, to)],
                )
            }
        }),
    );
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    tokio::spawn(async move { axum::serve(listener, redirector).await.unwrap() });
    let owner = bootstrap(&app).await;
    put_settings(&app, &owner, settings(Some(&format!("http://{addr}/hook"))))
        .await
        .expect(StatusCode::OK);
    let res = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(res, json!({ "webhook": { "delivered": false } }));
    assert!(
        target.bodies("/stolen").is_empty(),
        "the redirect was followed"
    );
}

/// A test mail is one per ten minutes per account: each costs the server's sender reputation.
/// Mutation: skip `email_test_slot` -> the second test mails again and answers 200.
#[sqlx::test]
async fn a_test_mail_is_once_per_ten_minutes(pool: PgPool) {
    let app = App::with_mail(pool.clone());
    let owner = bootstrap_verified(&app).await;
    put_settings(
        &app,
        &owner,
        json!({ "warranty": true, "warranty_days": 30, "maintenance": false, "email": true }),
    )
    .await
    .expect(StatusCode::OK);
    let res = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(res, json!({ "email": { "delivered": true } }));
    let mails = app.mail().sent().len();
    let again = app
        .post("/me/reminders/test", &owner.token, json!({}))
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS)
        .json();
    let wait = again["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .unwrap();
    assert!((1..=600).contains(&wait), "{again}");
    assert_eq!(
        app.mail().sent().len(),
        mails,
        "a second test mail went out"
    );
}

/// One account's failure does not stop the run for the others.
/// Mutation: `?` instead of the `match` on `remind(...)` in `run_once` -> the run returns the
/// owner's error and the member is never reminded.
#[sqlx::test]
async fn one_failing_account_does_not_stop_the_run(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    let home = owner.inventory_id;
    let member = direct_member(&pool, home, "kim@example.com", "editor").await;
    item_with_warranty(
        &app,
        &owner,
        home,
        "Dishwasher",
        today() + Duration::days(10),
    )
    .await;
    for (s, path) in [(&owner, "owner"), (&member, "member")] {
        put_settings(&app, s, settings(Some(&format!("{url}/{path}"))))
            .await
            .expect(StatusCode::OK);
    }
    sqlx::raw_sql(sqlx::AssertSqlSafe(format!(
        "create function fail_owner() returns trigger language plpgsql as $$
         begin if new.user_id = '{}' then raise exception 'boom'; end if; return new; end $$;
         create trigger fail_owner before insert on reminder_digests
         for each row execute function fail_owner();",
        owner.user_id
    )))
    .execute(&pool)
    .await
    .unwrap();
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!((report.sent, report.failed), (1, 1));
    assert_eq!(hook.bodies("/member").len(), 1);
    assert!(hook.bodies("/owner").is_empty());
}

/// MUST-RUN (privacy). A task on an item in the trash is not reminded about: trashed is gone to
/// everyone but the trash page.
/// Mutation: drop `i.deleted_at is null` from the maintenance query in `digest_for` -> the
/// trashed item's task is sent.
#[sqlx::test]
async fn a_task_on_a_trashed_item_is_not_reminded(pool: PgPool) {
    let app = App::new(pool.clone());
    let (hook, url) = Hook::start().await;
    let owner = bootstrap(&app).await;
    let home = owner.inventory_id;
    let kettle = create_item(&app, &owner, home, json!({ "name": "Kettle" })).await;
    task(&app, &owner, home, kettle, "Descale", today()).await;
    app.delete(&format!("/inventories/{home}/items/{kettle}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    put_settings(&app, &owner, settings(Some(&format!("{url}/owner"))))
        .await
        .expect(StatusCode::OK);
    let report = sweep::run_once(&app.state, noon(today())).await.unwrap();
    assert_eq!(report.sent, 0);
    assert!(hook.bodies("/owner").is_empty());
}
