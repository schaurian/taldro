//! Printers and agents (spec *Setup and pairing*, *Revocation*; label printers plan, task 10).

use crate::common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn an_agent_reports_its_queues_and_the_owner_uses_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "werkstatt-pi").await;
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": roll62(), "media_source": "printer" },
        { "queue": "Dymo", "make_model": "DYMO LabelWriter 450", "media": null, "media_source": null },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(view["printers"], json!([]));
    let agent = &view["agents"][0];
    assert_eq!(agent["name"], "werkstatt-pi");
    assert_eq!(agent["online"], true);
    assert_eq!(agent["queues"].as_array().unwrap().len(), 2);
    assert!(agent["queues"][0]["printer_id"].is_null());

    let ql = use_queue(&app, &owner, inv, agent_id, "QL700").await;
    let dymo = use_queue(&app, &owner, inv, agent_id, "Dymo").await;
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let printers = view["printers"].as_array().unwrap();
    assert_eq!(printers[0]["id"], ql.to_string());
    assert_eq!(
        printers[0]["is_default"], true,
        "the first printer is the default"
    );
    assert_eq!(printers[0]["media"], roll62());
    assert_eq!(printers[0]["media_source"], "printer");
    assert_eq!(printers[0]["fits"], true);
    assert_eq!(printers[1]["id"], dymo.to_string());
    assert_eq!(printers[1]["is_default"], false);
    assert!(printers[1]["media"].is_null());
    assert_eq!(printers[1]["fits"], false, "no media, nothing fits");
    assert_eq!(view["agents"][0]["queues"][0]["printer_id"], ql.to_string());
    let again = app
        .post(
            &format!("/inventories/{inv}/printers"),
            &owner.token,
            json!({ "agent_id": agent_id, "queue": "QL700" }),
        )
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(again.id(), ql, "Use this printer twice is the same printer");
    let unknown = app
        .post(
            &format!("/inventories/{inv}/printers"),
            &owner.token,
            json!({ "agent_id": agent_id, "queue": "Zebra" }),
        )
        .await;
    assert_eq!(
        unknown.status,
        StatusCode::NOT_FOUND,
        "a queue the agent never reported"
    );
}

/// Mutation (MP14): drop `and inventory_id = $2` from `use_printer`'s agent lookup -> the other
/// inventory's agent is accepted and the `NOT_FOUND` assertion gets a 201.
#[sqlx::test]
async fn a_printer_is_made_only_from_this_inventorys_agent(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let home = rig(&app, &owner, owner.inventory_id).await;
    let res = app
        .post(
            &format!("/inventories/{workshop}/printers"),
            &owner.token,
            json!({ "agent_id": home.agent_id, "queue": QUEUE }),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
}

#[sqlx::test]
async fn the_default_moves_and_there_is_never_a_second(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let first = rig(&app, &owner, inv).await;
    let second = rig(&app, &owner, inv).await;
    let moved = app
        .patch(
            &format!("/inventories/{inv}/printers/{}", second.printer_id),
            &owner.token,
            json!({ "is_default": true, "name": "Werkstatt" }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(moved["is_default"], true);
    assert_eq!(moved["name"], "Werkstatt");
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    let defaults: Vec<_> = view["printers"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|p| p["is_default"] == true)
        .collect();
    assert_eq!(defaults.len(), 1);
    assert_eq!(defaults[0]["id"], second.printer_id.to_string());
    let off = app
        .patch(
            &format!("/inventories/{inv}/printers/{}", first.printer_id),
            &owner.token,
            json!({ "is_default": false }),
        )
        .await;
    assert_eq!(off.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn a_chosen_media_is_used_until_the_printer_reports_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "pi").await;
    report(
        &app,
        &credential,
        json!([{ "queue": "Dymo", "make_model": null, "media": null, "media_source": null }]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let dymo = use_queue(&app, &owner, inv, agent_id, "Dymo").await;
    let chosen = app
        .patch(
            &format!("/inventories/{inv}/printers/{dymo}"),
            &owner.token,
            json!({ "manual_media": die(57.0, 32.0) }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(chosen["media"], die(57.0, 32.0));
    assert_eq!(chosen["media_source"], "manual");
    assert_eq!(chosen["fits"], true);
    report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": die(36.0, 89.0), "media_source": "cups" }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(view["printers"][0]["media"], die(36.0, 89.0));
    assert_eq!(view["printers"][0]["media_source"], "cups");
    assert_eq!(
        view["printers"][0]["manual_media"],
        die(57.0, 32.0),
        "the choice is kept for later"
    );
    let bad = report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": die(36.0, 89.0), "media_source": "manual" }])).await;
    assert_eq!(
        bad.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "an agent cannot claim a manual choice"
    );
}

/// Mutation (MP2, must-run): drop `and revoked_at is null` from the `Agent` extractor -> the
/// revoked agent keeps answering 204 and the `UNAUTHORIZED` assertion fails.
/// Mutation (MP13): drop the `revoke_if_idle` call in `delete_printer` -> the agent is never
/// revoked and the same assertion fails.
#[sqlx::test]
async fn removing_the_last_printer_revokes_its_agent_at_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let lonely = rig(&app, &owner, inv).await;
    let busy = rig(&app, &owner, inv).await;
    report(
        &app,
        &busy.credential,
        json!([
            { "queue": QUEUE, "make_model": null, "media": roll62(), "media_source": "printer" },
            { "queue": "Spare", "make_model": null, "media": roll62(), "media_source": "printer" },
        ]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let spare = use_queue(&app, &owner, inv, busy.agent_id, "Spare").await;

    app.delete(
        &format!("/inventories/{inv}/printers/{}", lonely.printer_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let res = next(&app, &lonely.credential, 0).await;
    assert_eq!(
        res.status,
        StatusCode::UNAUTHORIZED,
        "its last printer gone, the agent is revoked: {}",
        res.text()
    );

    app.delete(
        &format!("/inventories/{inv}/printers/{spare}"),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    next(&app, &busy.credential, 0)
        .await
        .expect(StatusCode::NO_CONTENT);
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(view["printers"][0]["id"], busy.printer_id.to_string());
    assert_eq!(
        view["printers"][0]["is_default"], true,
        "the default moved to the one left"
    );
    assert_eq!(
        view["agents"].as_array().unwrap().len(),
        1,
        "a revoked agent is not listed"
    );
}

#[sqlx::test]
async fn remove_agent_revokes_it_and_removes_its_printers(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let gone = rig(&app, &owner, inv).await;
    let kept = rig(&app, &owner, inv).await;
    app.delete(
        &format!("/inventories/{inv}/printer-agents/{}", gone.agent_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        next(&app, &gone.credential, 0).await.status,
        StatusCode::UNAUTHORIZED
    );
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    assert_eq!(view["printers"].as_array().unwrap().len(), 1);
    assert_eq!(view["printers"][0]["id"], kept.printer_id.to_string());
    assert_eq!(view["printers"][0]["is_default"], true);
    let again = app
        .delete(
            &format!("/inventories/{inv}/printer-agents/{}", gone.agent_id),
            &owner.token,
        )
        .await;
    assert_eq!(again.status, StatusCode::NOT_FOUND);
}

/// The printable area travels with the media: the agent reports CUPS's margins, the printer keeps
/// the latest, and a margin outside 0 to 20 mm is refused.
///
/// Mutation (P6-M7): drop `media_margins = $7` from `report_queues`' update -> the heartbeat's
/// new margins never reach the printer and the second assertion fails.
#[sqlx::test]
async fn the_reported_margins_reach_the_printer_and_follow_each_report(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "w0").await;
    let ql700 = json!({ "top_mm": 2.96, "bottom_mm": 2.96, "left_mm": 1.52, "right_mm": 1.52 });
    let media = |margins: &serde_json::Value| json!({ "width_mm": 29.0, "length_mm": null, "kind": "continuous", "margins": margins });
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": media(&ql700), "media_source": "printer" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    use_queue(&app, &owner, inv, agent_id, "QL700").await;
    async fn shown(app: &App, token: &str, path: &str) -> serde_json::Value {
        app.get(path, token).await.expect(StatusCode::OK).json()["printers"][0]["media"].clone()
    }
    let path = format!("/inventories/{inv}/printers");
    assert_eq!(
        shown(&app, &owner.token, &path).await,
        media(&ql700),
        "made from the report"
    );

    let wider = json!({ "top_mm": 3.0, "bottom_mm": 3.0, "left_mm": 2.0, "right_mm": 2.0 });
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": media(&wider), "media_source": "printer" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    assert_eq!(
        shown(&app, &owner.token, &path).await,
        media(&wider),
        "the latest report wins"
    );

    let silly = json!({ "top_mm": 3.0, "bottom_mm": 3.0, "left_mm": 25.0, "right_mm": 2.0 });
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": media(&silly), "media_source": "printer" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    assert!(
        shown(&app, &owner.token, &path).await.is_null(),
        "a reading out of range is not believed: the labels are unknown"
    );
}

/// An office printer's queue (A4, 210 mm) no longer sinks the whole report: it is listed without
/// media, so its printer asks which labels are loaded, and the label printer beside it is kept.
///
/// Mutation (M1, must-run): `if !m.in_range()` -> `m.validate(&mut v, ...)` (refuse the report
/// again) -> the report is a 422 and the `NO_CONTENT` expectation fails.
#[sqlx::test]
async fn a_paper_queue_is_listed_without_media_and_the_report_stands(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "pi").await;
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": roll62(), "media_source": "printer" },
        { "queue": "Office", "make_model": "HP LaserJet", "media": die(210.0, 297.0), "media_source": "cups" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let queues = view["agents"][0]["queues"].as_array().unwrap();
    assert_eq!(queues.len(), 2, "{queues:?}");
    assert_eq!(queues[0]["queue"], "QL700");
    assert_eq!(queues[0]["media"], roll62());
    assert_eq!(queues[1]["queue"], "Office");
    assert!(queues[1]["media"].is_null(), "{:?}", queues[1]);
    assert!(queues[1]["media_source"].is_null(), "{:?}", queues[1]);

    use_queue(&app, &owner, inv, agent_id, "QL700").await;
    let office = use_queue(&app, &owner, inv, agent_id, "Office").await;
    // A printer made earlier keeps up with the report too: the next one clears its media.
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": null, "media": roll62(), "media_source": "printer" },
        { "queue": "Office", "make_model": null, "media": { "width_mm": 216.0, "length_mm": null, "kind": "continuous" }, "media_source": "printer" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    let view = app
        .get(&format!("/inventories/{inv}/printers"), &owner.token)
        .await
        .json();
    let printers = view["printers"].as_array().unwrap();
    assert_eq!(printers[0]["media"], roll62());
    assert_eq!(printers[1]["id"], office.to_string());
    assert!(printers[1]["media"].is_null(), "{:?}", printers[1]);
}

/// Mutation (U3, must-run): drop `and revoked_at is null` from `use_printer`'s agent lookup -> a
/// printer is made from the revoked agent's queue (201) and the `NOT_FOUND` assertion fails.
#[sqlx::test]
async fn a_revoked_agents_queue_cannot_be_used(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    report(
        &app,
        &r.credential,
        json!([
            { "queue": QUEUE, "make_model": null, "media": roll62(), "media_source": "printer" },
            { "queue": "Spare", "make_model": null, "media": roll62(), "media_source": "printer" },
        ]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.delete(
        &format!("/inventories/{inv}/printers/{}", r.printer_id),
        &owner.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    next(&app, &r.credential, 0)
        .await
        .expect(StatusCode::UNAUTHORIZED);
    let res = app
        .post(
            &format!("/inventories/{inv}/printers"),
            &owner.token,
            json!({ "agent_id": r.agent_id, "queue": "Spare" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
}
