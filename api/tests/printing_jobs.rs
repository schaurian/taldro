//! Print jobs (spec *Printing*, *Security and limits*; label printers plan, tasks 11 and 12).

use crate::common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

fn print_path(inv: Uuid, item: Uuid) -> String {
    format!("/inventories/{inv}/items/{item}/print")
}

/// The width of a PDF's page in millimetres, from its MediaBox.
fn page_mm(pdf: &[u8]) -> (f32, f32) {
    let s = String::from_utf8_lossy(pdf);
    let at = s.find("/MediaBox [").unwrap() + "/MediaBox [".len();
    let n: Vec<f32> = s[at..]
        .split(']')
        .next()
        .unwrap()
        .split_whitespace()
        .map(|v| v.parse().unwrap())
        .collect();
    (n[2] * 25.4 / 72.0, n[3] * 25.4 / 72.0)
}

async fn pdf_of(pool: &PgPool, job: &str) -> Option<Vec<u8>> {
    sqlx::query_scalar("select pdf from print_jobs where id = $1::uuid")
        .bind(job)
        .fetch_one(pool)
        .await
        .unwrap()
}

#[sqlx::test]
async fn an_editor_prints_on_the_default_printer_and_the_item_gets_one_tag(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Akkuschrauber" })).await;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let job = app
        .post(&print_path(inv, item), &editor.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED)
        .json()["job"]
        .clone();
    assert_eq!(job["state"], "waiting");
    assert_eq!(job["printer_name"], QUEUE);
    assert_eq!(job["item_id"], item.to_string());
    assert_eq!(job["item_name"], "Akkuschrauber");
    let (w, h) = page_mm(&pdf_of(&pool, job["id"].as_str().unwrap()).await.unwrap());
    assert!(
        (w - 62.0).abs() < 0.01 && (20.0..=120.0).contains(&h),
        "{w} × {h}"
    );
    app.post(&print_path(inv, item), &editor.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let detail = app
        .get(&format!("/inventories/{inv}/items/{item}"), &owner.token)
        .await
        .json();
    let tags: Vec<&str> = detail["tags"]
        .as_array()
        .unwrap()
        .iter()
        .map(|t| t.as_str().unwrap())
        .collect();
    assert_eq!(
        tags.len(),
        1,
        "one generated tag however often it prints: {tags:?}"
    );
    assert!(tags[0].starts_with("tt-"));
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(view["printers"][0]["waiting"], 2);
}

#[sqlx::test]
async fn no_printer_unknown_printer_and_unknown_media_are_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let none = app
        .post(&print_path(inv, item), &owner.token, json!({}))
        .await;
    assert_eq!(none.status, StatusCode::CONFLICT);
    assert_eq!(none.json()["error"]["details"]["reason"], "no_printer");
    let (agent, credential) = pair(&app, &owner, inv, "pi").await;
    report(
        &app,
        &credential,
        json!([{ "queue": "Dymo", "make_model": null, "media": null, "media_source": null }]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    use_queue(&app, &owner, inv, agent, "Dymo").await;
    let unknown = app
        .post(&print_path(inv, item), &owner.token, json!({}))
        .await;
    assert_eq!(unknown.status, StatusCode::CONFLICT);
    assert_eq!(
        unknown.json()["error"]["details"]["reason"],
        "media_unknown"
    );
    let elsewhere = app
        .post(
            &print_path(inv, item),
            &owner.token,
            json!({ "printer_id": Uuid::now_v7() }),
        )
        .await;
    assert_eq!(elsewhere.status, StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn a_label_too_small_is_refused_before_anything_is_stored(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent, credential) = pair(&app, &owner, inv, "pi").await;
    report(&app, &credential, json!([{ "queue": "PT", "make_model": null,
        "media": { "width_mm": 12.0, "length_mm": null, "kind": "continuous" }, "media_source": "printer" }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    use_queue(&app, &owner, inv, agent, "PT").await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let refused = app
        .post(&print_path(inv, item), &owner.token, json!({}))
        .await;
    assert_eq!(refused.status, StatusCode::CONFLICT);
    assert_eq!(
        refused.json()["error"]["details"]["reason"],
        "label_too_small"
    );
    let detail = app
        .get(&format!("/inventories/{inv}/items/{item}"), &owner.token)
        .await
        .json();
    assert_eq!(detail["tags"], json!([]), "a refused label mints no tag");
    let jobs: i64 = sqlx::query_scalar("select count(*) from print_jobs")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(jobs, 0);
    app.post(
        &print_path(inv, item),
        &owner.token,
        json!({ "content": "number_only" }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
}

/// Mutation (MP5, must-run): `if waiting >= MAX_WAITING` -> `if false` in `check_ceiling` -> the
/// 501st job is accepted and the `CONFLICT` assertion fails; `check_ceiling` is the only count.
#[sqlx::test]
async fn the_501st_waiting_job_is_print_queue_full(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    sqlx::query(
        "insert into print_jobs (id, inventory_id, printer_id, options, media, pdf)
         select gen_random_uuid(), $1, $2, '{}', '{}', '\\x25504446' from generate_series(1, 500)",
    )
    .bind(inv)
    .bind(r.printer_id)
    .execute(&pool)
    .await
    .unwrap();
    let full = app
        .post(&print_path(inv, item), &owner.token, json!({}))
        .await;
    assert_eq!(full.status, StatusCode::CONFLICT, "{}", full.text());
    assert_eq!(
        full.json()["error"]["details"]["reason"],
        "print_queue_full"
    );
    let test = app
        .post(
            &format!("/inventories/{inv}/printers/{}/test", r.printer_id),
            &owner.token,
            json!({}),
        )
        .await;
    assert_eq!(test.status, StatusCode::CONFLICT, "a test print counts too");
    let one: Uuid = sqlx::query_scalar("select id from print_jobs limit 1")
        .fetch_one(&pool)
        .await
        .unwrap();
    app.delete(
        &format!("/inventories/{inv}/print-jobs/{one}"),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.post(&print_path(inv, item), &owner.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
}

#[sqlx::test]
async fn a_waiting_job_is_cancelled_once_and_cancel_all_clears_the_printer(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let mut ids = Vec::new();
    for _ in 0..3 {
        let job = app
            .post(&print_path(inv, item), &owner.token, json!({}))
            .await
            .expect(StatusCode::ACCEPTED)
            .json();
        ids.push(job["job"]["id"].as_str().unwrap().to_owned());
    }
    app.delete(
        &format!("/inventories/{inv}/print-jobs/{}", ids[0]),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let again = app
        .delete(
            &format!("/inventories/{inv}/print-jobs/{}", ids[0]),
            &owner.token,
        )
        .await;
    assert_eq!(again.status, StatusCode::CONFLICT);
    assert_eq!(
        again.json()["error"]["details"]["reason"],
        "job_not_waiting"
    );
    assert!(
        pdf_of(&pool, &ids[0]).await.is_none(),
        "a cancelled job keeps no PDF"
    );
    app.delete(
        &format!("/inventories/{inv}/printers/{}/jobs", r.printer_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let list = app
        .get(
            &format!("/inventories/{inv}/printers/{}/jobs", r.printer_id),
            &owner.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let states: Vec<&str> = list["jobs"]
        .as_array()
        .unwrap()
        .iter()
        .map(|j| j["state"].as_str().unwrap())
        .collect();
    assert_eq!(states, ["cancelled", "cancelled", "cancelled"]);
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let foreign = app
        .get(
            &format!("/inventories/{workshop}/print-jobs/{}", ids[1]),
            &owner.token,
        )
        .await;
    assert_eq!(
        foreign.status,
        StatusCode::NOT_FOUND,
        "a job is read through its own inventory only"
    );
}

#[sqlx::test]
async fn a_test_print_is_a_job_without_an_item(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let job = app
        .post(
            &format!("/inventories/{inv}/printers/{}/test", r.printer_id),
            &owner.token,
            json!({}),
        )
        .await
        .expect(StatusCode::ACCEPTED)
        .json();
    assert!(job["item_id"].is_null());
    let primary: String = sqlx::query_scalar("select options->'label'->>'primary' from print_jobs")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(primary, "taldro test");
}

async fn printed_job(app: &App, owner: &Session, _rig: &Rig) -> String {
    let item = create_item(app, owner, owner.inventory_id, json!({ "name": "Drill" })).await;
    app.post(
        &print_path(owner.inventory_id, item),
        &owner.token,
        json!({}),
    )
    .await
    .expect(StatusCode::ACCEPTED)
    .json()["job"]["id"]
        .as_str()
        .unwrap()
        .to_owned()
}

#[sqlx::test]
async fn an_agent_takes_the_job_prints_it_and_reports(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    let job = next(&app, &r.credential, 0)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(job["job_id"], id.as_str());
    assert_eq!(job["queue"], QUEUE);
    assert_eq!(job["media"], roll62());
    assert_eq!(job["media_source"], "printer");
    use base64::Engine;
    let pdf = base64::engine::general_purpose::STANDARD
        .decode(job["pdf_base64"].as_str().unwrap())
        .unwrap();
    assert!(pdf.starts_with(b"%PDF-"));
    assert_eq!(
        job.as_object().unwrap().len(),
        6,
        "the PDF and its media, nothing else: {job}"
    );
    assert!((20.0..=120.0).contains(&job["page_length_mm"].as_f64().unwrap()));
    let sent = app
        .get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token)
        .await
        .json();
    assert_eq!(sent["state"], "sent");
    result(&app, &r.credential, &id, json!({ "state": "printed" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let done = app
        .get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token)
        .await
        .json();
    assert_eq!(done["state"], "printed");
    assert!(!done["finished_at"].is_null());
    let again = result(
        &app,
        &r.credential,
        &id,
        json!({ "state": "failed", "reason": "offline" }),
    )
    .await;
    assert_eq!(
        again.status,
        StatusCode::NOT_FOUND,
        "a printed job is final"
    );
}

/// Mutation (MP12): drop `pdf = null,` from `jobs::finish` -> the PDF survives and the first
/// assertion fails.
#[sqlx::test]
async fn a_printed_job_keeps_no_label(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    result(&app, &r.credential, &id, json!({ "state": "printed" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert!(
        pdf_of(&pool, &id).await.is_none(),
        "the PDF is gone once printed"
    );
    let label: Option<serde_json::Value> =
        sqlx::query_scalar("select options->'label' from print_jobs where id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(label.is_none(), "and so are its words");
}

/// Mutation (MP1, must-run): `where p.agent_id = $1` -> `where $1::uuid is not null` in
/// `jobs::take` -> Home's agent takes the Workshop's job and the first `NO_CONTENT` fails. The
/// take query is the only filter between an agent and every job in the database.
#[sqlx::test]
async fn an_agent_never_sees_another_inventorys_jobs(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let home = rig(&app, &owner, owner.inventory_id).await;
    let other = rig(&app, &owner, workshop).await;
    let item = create_item(&app, &owner, workshop, json!({ "name": "Saw" })).await;
    app.post(&print_path(workshop, item), &owner.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED);
    let res = next(&app, &home.credential, 0).await;
    assert_eq!(
        res.status,
        StatusCode::NO_CONTENT,
        "Home's agent got {}",
        res.text()
    );
    next(&app, &other.credential, 0)
        .await
        .expect(StatusCode::OK);
}

/// Mutation (MP6, must-run): `interval '90 seconds'` -> `interval '0 seconds'` in `jobs::take` ->
/// the second `next` hands the same job out again and the `NO_CONTENT` assertion fails. Nothing
/// else keeps a sent job from a second print while its agent is still printing it.
#[sqlx::test]
async fn a_sent_job_is_not_handed_out_again_while_its_agent_works_on_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let res = next(&app, &r.credential, 0).await;
    assert_eq!(res.status, StatusCode::NO_CONTENT, "{}", res.text());
    sqlx::query("update print_jobs set sent_at = now() - interval '91 seconds'")
        .execute(&pool)
        .await
        .unwrap();
    let again = next(&app, &r.credential, 0)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        again["job_id"],
        id.as_str(),
        "a crashed agent gets its job back after 90 s"
    );
}

/// Mutation (MP9): `and p.agent_id = $2` -> `and $2::uuid is not null` in `jobs::finish` -> the
/// other agent's report lands and the `NOT_FOUND` assertion fails.
#[sqlx::test]
async fn an_agent_cannot_report_another_agents_job(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let mine = rig(&app, &owner, inv).await;
    let other = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &mine).await;
    next(&app, &mine.credential, 0).await.expect(StatusCode::OK);
    let res = result(&app, &other.credential, &id, json!({ "state": "printed" })).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    let job = app
        .get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token)
        .await
        .json();
    assert_eq!(job["state"], "sent");
}

/// Mutation (MP10): drop `and state = 'waiting'` from `cancel_job` -> the sent job is cancelled
/// (204) while its agent prints it, and the `CONFLICT` assertion fails.
#[sqlx::test]
async fn a_sent_job_cannot_be_cancelled(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let res = app
        .delete(
            &format!("/inventories/{}/print-jobs/{id}", owner.inventory_id),
            &owner.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "job_not_waiting");
}

/// Mutation (MP11): `labels::render(&media,` -> `labels::render(&old.media,` in `jobs::redraw` ->
/// the job is handed out again drawn for the old roll and the page-width assertion fails.
#[sqlx::test]
async fn a_swapped_roll_redraws_the_job_for_the_new_media(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    result(
        &app,
        &r.credential,
        &id,
        json!({ "state": "media_changed", "media": die(29.0, 90.0) }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token)
            .await
            .json()["state"],
        "waiting"
    );
    let job = next(&app, &r.credential, 0)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(job["media"], die(29.0, 90.0));
    use base64::Engine;
    let pdf = base64::engine::general_purpose::STANDARD
        .decode(job["pdf_base64"].as_str().unwrap())
        .unwrap();
    let (w, h) = page_mm(&pdf);
    assert!(
        (w - 29.0).abs() < 0.01 && (h - 90.0).abs() < 0.01,
        "redrawn for 29 × 90: {w} × {h}"
    );
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(
        view["printers"][0]["media"],
        die(29.0, 90.0),
        "the printer knows what is loaded now"
    );
}

#[sqlx::test]
async fn the_fourth_swap_fails_the_job(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    for round in 0..4 {
        next(&app, &r.credential, 0).await.expect(StatusCode::OK);
        let media = if round % 2 == 0 {
            die(29.0, 90.0)
        } else {
            roll62()
        };
        result(
            &app,
            &r.credential,
            &id,
            json!({ "state": "media_changed", "media": media }),
        )
        .await
        .expect(StatusCode::NO_CONTENT);
    }
    let job = app
        .get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token)
        .await
        .json();
    assert_eq!(job["state"], "failed");
    assert_eq!(job["reason"], "media_changed");
}

#[sqlx::test]
async fn a_failed_job_says_why(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    result(
        &app,
        &r.credential,
        &id,
        json!({ "state": "failed", "reason": "media-empty" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let job = job_of(&app, &owner, &id).await;
    assert_eq!(
        (job["state"].as_str(), job["reason"].as_str()),
        (Some("failed"), Some("media-empty"))
    );
}

async fn job_of(app: &App, owner: &Session, id: &str) -> serde_json::Value {
    app.get(
        &format!("/inventories/{}/print-jobs/{id}", owner.inventory_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::OK)
    .json()
}

/// A reason that is no CUPS keyword -- a vendor's dotted one, markup, nothing at all -- still
/// finishes the job, as `unknown`; it used to be a 422 that left the job `sent` for good.
///
/// Mutation (M2a, must-run): `.unwrap_or("unknown")` -> refuse with 422 again (the old
/// `v.fail("reason", ...)` before `finish`) -> the first `NO_CONTENT` assertion fails.
#[sqlx::test]
async fn a_reason_that_is_not_a_keyword_finishes_the_job_as_unknown(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    for reason in [
        json!("com.brother.ql-cover-open-error"),
        json!("<script>"),
        json!("x".repeat(101)),
        serde_json::Value::Null,
    ] {
        let id = printed_job(&app, &owner, &r).await;
        next(&app, &r.credential, 0).await.expect(StatusCode::OK);
        let res = result(
            &app,
            &r.credential,
            &id,
            json!({ "state": "failed", "reason": reason }),
        )
        .await;
        assert_eq!(
            res.status,
            StatusCode::NO_CONTENT,
            "{reason}: {}",
            res.text()
        );
        let job = job_of(&app, &owner, &id).await;
        assert_eq!(
            (job["state"].as_str(), job["reason"].as_str()),
            (Some("failed"), Some("unknown")),
            "{reason}"
        );
    }
}

/// A roll swapped for something no label printer takes (A4 paper, or no reading at all) fails
/// the job `media_unknown` instead of a 422 the agent would repeat forever.
///
/// Mutation (M2b, must-run): `Some(m) if m.in_range()` -> `Some(m)` (redraw whatever is
/// reported) -> the A4 roll is stored on the printer and the job waits again; the `failed`
/// assertion fails.
#[sqlx::test]
async fn a_swap_to_paper_fails_the_job_media_unknown(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    for media in [die(210.0, 297.0), serde_json::Value::Null] {
        let id = printed_job(&app, &owner, &r).await;
        next(&app, &r.credential, 0).await.expect(StatusCode::OK);
        let res = result(
            &app,
            &r.credential,
            &id,
            json!({ "state": "media_changed", "media": media }),
        )
        .await;
        assert_eq!(
            res.status,
            StatusCode::NO_CONTENT,
            "{media}: {}",
            res.text()
        );
        let job = job_of(&app, &owner, &id).await;
        assert_eq!(
            (job["state"].as_str(), job["reason"].as_str()),
            (Some("failed"), Some("media_unknown")),
            "{media}"
        );
    }
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(
        view["printers"][0]["media"],
        roll62(),
        "the printer keeps its roll"
    );
}

/// An owner can clear a job its agent took and never answered for; an editor, and anyone within
/// the 90 s the agent has, cannot -- nor anyone while the agent still reports (it heartbeats
/// while CUPS prints, and CUPS may yet print the label).
///
/// Mutation (must-run): drop the `and not exists (... last_seen_at ...)` clause of `cancel_job` ->
/// the owner's cancel while the agent reports lands (204) and its `CONFLICT` assertion fails.
/// Mutation (M2c, must-run): drop the `or ($3 and state = 'sent' and ...)` branch of
/// `cancel_job` -> the owner's cancel is a 409 and the `NO_CONTENT` assertion fails.
/// Mutation (M2d): `$3 and` -> `true and` -> the editor's cancel lands (204) and its `CONFLICT`
/// assertion fails.
#[sqlx::test]
async fn an_owner_cancels_a_job_sent_more_than_90_s_ago(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let path = format!("/inventories/{inv}/print-jobs/{id}");
    let early = app.delete(&path, &owner.token).await;
    assert_eq!(
        early.status,
        StatusCode::CONFLICT,
        "within 90 s: {}",
        early.text()
    );
    sqlx::query(
        "update print_jobs set sent_at = now() - interval '91 seconds' where id = $1::uuid",
    )
    .bind(&id)
    .execute(&pool)
    .await
    .unwrap();
    let reporting = app.delete(&path, &owner.token).await;
    assert_eq!(
        reporting.status,
        StatusCode::CONFLICT,
        "the agent still reports: {}",
        reporting.text()
    );
    sqlx::query("update print_agents set last_seen_at = now() - interval '91 seconds'")
        .execute(&pool)
        .await
        .unwrap();
    let by_editor = app.delete(&path, &editor.token).await;
    assert_eq!(
        by_editor.status,
        StatusCode::CONFLICT,
        "{}",
        by_editor.text()
    );
    let res = app.delete(&path, &owner.token).await;
    assert_eq!(res.status, StatusCode::NO_CONTENT, "{}", res.text());
    assert_eq!(job_of(&app, &owner, &id).await["state"], "cancelled");
    assert!(pdf_of(&pool, &id).await.is_none());
    let late = result(&app, &r.credential, &id, json!({ "state": "printed" })).await;
    assert_eq!(
        late.status,
        StatusCode::NOT_FOUND,
        "a cancelled job takes no result"
    );
    assert_eq!(job_of(&app, &owner, &id).await["state"], "cancelled");
}

/// Mutation (U1, must-run): drop `and inventory_id = $2` from `cancel_job`'s update -> the job is
/// cancelled through another inventory's path (204) and the `NOT_FOUND` assertion fails.
#[sqlx::test]
async fn a_job_is_not_cancelled_through_another_inventory(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    let res = app
        .delete(
            &format!("/inventories/{workshop}/print-jobs/{id}"),
            &owner.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    assert_eq!(job_of(&app, &owner, &id).await["state"], "waiting");
}

/// Mutation (U2, must-run): `j.state = 'sent'` -> `j.state in ('sent', 'waiting')` in
/// `jobs::finish` -> a result for a job the agent never took is recorded (204) and the
/// `NOT_FOUND` assertion fails.
#[sqlx::test]
async fn a_result_for_a_job_never_taken_is_404(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    for body in [
        json!({ "state": "printed" }),
        json!({ "state": "failed", "reason": "offline" }),
    ] {
        let res = result(&app, &r.credential, &id, body).await;
        assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    }
    assert_eq!(job_of(&app, &owner, &id).await["state"], "waiting");
    assert!(pdf_of(&pool, &id).await.is_some());
}

/// A test print counts the ceiling under the inventory lock, as a print does: it queues behind a
/// holder of the lock.
///
/// Mutation (A4): drop `lock_inventory` from `test_print` -> nothing waits on a lock and
/// `wait_until_lock_blocked` panics.
#[sqlx::test]
async fn a_test_print_takes_the_inventory_lock(pool: PgPool) {
    let app = std::sync::Arc::new(App::new(pool.clone()));
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let mut gate = pool.begin().await.unwrap();
    sqlx::query("select pg_advisory_xact_lock(hashtext($1::text))")
        .bind(inv.to_string())
        .execute(&mut *gate)
        .await
        .unwrap();
    let task = {
        let (app, token) = (app.clone(), owner.token.clone());
        let printer = r.printer_id;
        tokio::spawn(async move {
            app.post(
                &format!("/inventories/{inv}/printers/{printer}/test"),
                &token,
                json!({}),
            )
            .await
        })
    };
    wait_until_lock_blocked(&pool, LOCK_WAIT).await;
    gate.commit().await.unwrap();
    task.await.unwrap().expect(StatusCode::ACCEPTED);
}

/// Mutation (MP8): drop `state.print_wake.notify(printer.agent_id);` in `jobs::enqueue` -> with a
/// one-hour re-check the long-poll sleeps through the new job and answers 204 after 25 s; the
/// `OK` assertion fails.
#[sqlx::test]
async fn a_waiting_agent_is_woken_by_a_new_job(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests();
    config.print_recheck = std::time::Duration::from_secs(3600);
    let app = App::with_config(pool.clone(), config);
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let item = create_item(&app, &owner, owner.inventory_id, json!({ "name": "Drill" })).await;
    let (polled, printed) = tokio::join!(next(&app, &r.credential, 25), async {
        tokio::time::sleep(std::time::Duration::from_millis(300)).await;
        app.post(
            &print_path(owner.inventory_id, item),
            &owner.token,
            json!({}),
        )
        .await
    });
    assert_eq!(printed.status, StatusCode::ACCEPTED);
    assert_eq!(
        polled.status,
        StatusCode::OK,
        "the new job woke the waiting agent: {}",
        polled.text()
    );
}

#[sqlx::test]
async fn the_long_poll_answers_204_when_nothing_comes(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let started = std::time::Instant::now();
    next(&app, &r.credential, 1)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert!(
        started.elapsed() >= std::time::Duration::from_millis(900),
        "it held the request"
    );
}

#[sqlx::test]
async fn the_sweep_forgets_finished_jobs_after_30_days(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let old = printed_job(&app, &owner, &r).await;
    let fresh = printed_job(&app, &owner, &r).await;
    sqlx::query("update print_jobs set state = 'printed', finished_at = now() - interval '31 days', pdf = null where id = $1::uuid")
        .bind(&old)
        .execute(&pool)
        .await
        .unwrap();
    taldro::printing::sweep::run(&pool).await.unwrap();
    let left: Vec<Uuid> = sqlx::query_scalar("select id from print_jobs")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(
        left,
        [fresh.parse::<Uuid>().unwrap()],
        "a waiting job never expires"
    );
}
