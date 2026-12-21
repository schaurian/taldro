//! Actions from Ask taldro (#460): an editor's ask proposes, nothing changes until confirm, confirm
//! re-validates everything and writes all or nothing, and the confirmer can undo for 24 hours.
//! Each rule names the mutation that breaks it; MA1, MA3–MA6 and MA8 are must-run.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn op(kind: &str, items: &[Uuid], to: &[&str], value: &str) -> Value {
    json!({ "op": kind, "item_ids": items.iter().map(Uuid::to_string).collect::<Vec<_>>(),
            "pick_one": false, "to_ids": to, "value": value })
}

fn choice(kind: &str, items: &[Uuid], to: &[&str], value: &str) -> Value {
    let mut v = op(kind, items, to, value);
    v["pick_one"] = json!(true);
    v
}

async fn ask(app: &App, s: &Session, inv: Uuid, question: &str, thread: Option<&str>) -> Value {
    let mut body = json!({ "question": question });
    if let Some(t) = thread {
        body["thread_id"] = json!(t);
    }
    app.post(&format!("/inventories/{inv}/ai/ask"), &s.token, body)
        .await
        .expect(StatusCode::OK)
        .json()
}

/// Asks with the fake proposing `actions`; returns the proposal id.
async fn propose(app: &App, h: &Household, actions: Value) -> String {
    fake_proposes(app, actions);
    let a = ask(app, &h.s, h.inv, "Please change these", None).await;
    a["proposal"]["id"]
        .as_str()
        .unwrap_or_else(|| panic!("no proposal: {a}"))
        .to_owned()
}

async fn confirm(app: &App, h: &Household, id: &str, body: Value) -> common::Resp {
    app.post(
        &format!("/inventories/{}/ai/proposals/{id}/confirm", h.inv),
        &h.s.token,
        body,
    )
    .await
}

async fn undo(app: &App, s: &Session, inv: Uuid, change: &str) -> common::Resp {
    app.post(
        &format!("/inventories/{inv}/ai/changes/{change}/undo"),
        &s.token,
        json!({}),
    )
    .await
}

async fn item(app: &App, h: &Household, id: Uuid) -> Value {
    app.get(&format!("/inventories/{}/items/{id}", h.inv), &h.s.token)
        .await
        .expect(StatusCode::OK)
        .json()
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
        .fetch_one(pool)
        .await
        .unwrap()
}

fn s(id: Uuid) -> String {
    id.to_string()
}

/// MA1 (must-run). A viewer's ask is answer-only: the answer-only schema is sent, and an answer
/// that proposes anyway gets no proposal and stores none.
/// Mutation: `actions_on` ignores the role -> the schema assertion fails first.
#[sqlx::test]
async fn a_viewers_ask_is_sent_the_answer_only_schema_and_gets_no_proposal(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let viewer = direct_member(&pool, h.inv, "viewer@example.com", "viewer").await;
    fake_proposes(&app, json!([op("move", &[h.drill], &[&s(h.attic)], "")]));
    let a = ask(&app, &viewer, h.inv, "Move the drill to the attic", None).await;
    let schema = app.ai().last_schema().expect("a call");
    assert!(!schema.contains("\"actions\""), "{schema}");
    assert_eq!(a["proposal"], Value::Null);
    assert_eq!(count(&pool, "ai_proposals").await, 0);
}

/// With the switch off an owner's ask is answer-only too.
/// Mutation: `actions_on = m.role >= Role::Editor` -> a proposal comes back.
#[sqlx::test]
async fn with_actions_off_an_owners_ask_is_answer_only(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let h = household(&app).await;
    fake_proposes(&app, json!([op("move", &[h.drill], &[&s(h.attic)], "")]));
    let a = ask(&app, &h.s, h.inv, "Move the drill to the attic", None).await;
    assert!(!app.ai().last_schema().unwrap().contains("\"actions\""));
    assert_eq!(a["proposal"], Value::Null);
    assert_eq!(count(&pool, "ai_proposals").await, 0);
}

/// Every op through ask and GET: what the card reads, from the database.
#[sqlx::test]
async fn every_op_is_proposed_and_read_back(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([
            op("move", &[h.drill], &[&s(h.attic)], ""),
            op("move_contents", &[h.box3], &[&s(h.garage)], ""),
            op("set_quantity", &[h.batteries], &[], "12"),
            op("rename", &[h.shelf_a], &[], "Shelf B"),
            op("remove_tag", &[h.sleeping_bag], &[], "camping"),
            op("trash", &[h.garage], &[], ""),
        ]),
    )
    .await;
    let v = app
        .get(
            &format!("/inventories/{}/ai/proposals/{id}", h.inv),
            &h.s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["state"], "proposed");
    let ops = v["ops"].as_array().unwrap();
    assert_eq!(ops.len(), 6, "{v}");
    assert_eq!(ops[0]["items"][0]["name"], "Cordless drill");
    assert_eq!(ops[0]["items"][0]["path"][1]["name"], "Shelf A");
    assert_eq!(ops[0]["to"]["name"], "Attic");
    assert_eq!(ops[1]["contents_count"], 3);
    let names: Vec<&str> = ops[1]["contents"]
        .as_array()
        .unwrap()
        .iter()
        .map(|c| c["name"].as_str().unwrap())
        .collect();
    assert_eq!(names, ["Lantern", "Rope", "Tarp"]);
    assert_eq!(ops[2]["amount"], 12);
    assert_eq!(ops[2]["now_quantity"], 20);
    assert_eq!(ops[3]["value"], "Shelf B");
    assert_eq!(ops[4]["value"], "camping");
    // The garage holds the shelf and the drill.
    assert_eq!(ops[5]["contents_count"], 2);
    assert!(ops.iter().all(|o| o["blocked"].is_null()), "{v}");
    assert_eq!(
        count(&pool, "ai_action_changes").await,
        0,
        "nothing changed"
    );
}

/// An id of another inventory is no candidate: the op is dropped and there is no proposal.
/// Mutation: hydrate candidates without the inventory filter -> a proposal comes back.
#[sqlx::test]
async fn an_id_of_another_inventory_gives_no_proposal(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let other = create_inventory(&app, &h.s, "Other").await;
    let foreign = create_item(&app, &h.s, other, json!({ "name": "Cordless drill" })).await;
    fake_proposes(&app, json!([op("trash", &[foreign], &[], "")]));
    let a = ask(&app, &h.s, h.inv, "Trash the drill", None).await;
    assert_eq!(a["proposal"], Value::Null);
    assert_eq!(count(&pool, "ai_proposals").await, 0);
}

/// MA12. A box of 101 things is over the cap: no proposal, and the cap sentence replaces the prose.
/// Mutation: `MAX_ITEMS = 1000` -> a proposal comes back.
#[sqlx::test]
async fn a_box_of_101_things_gives_no_proposal_and_the_cap_sentence(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let big = create_item(&app, &h.s, h.inv, json!({ "name": "Big crate" })).await;
    for i in 0..101 {
        create_item(
            &app,
            &h.s,
            h.inv,
            json!({ "name": format!("thing {i}"), "parent_id": big }),
        )
        .await;
    }
    fake_proposes(
        &app,
        json!([op("move_contents", &[big], &[&s(h.attic)], "")]),
    );
    let a = ask(
        &app,
        &h.s,
        h.inv,
        "Move everything in the Big crate to the Attic",
        None,
    )
    .await;
    assert_eq!(a["proposal"], Value::Null, "{a}");
    assert_eq!(a["answer"], taldro::ai::actions::OVER_ITEMS);
}

/// A tag a live item holds blocks the op and names the holder; a trashed holder yields it.
/// Mutation: drop the `trashed` branch in `view::check` -> the second GET is still blocked.
#[sqlx::test]
async fn a_tag_held_by_a_live_item_shows_tag_taken_and_a_trashed_holder_yields(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(&app, &h, json!([op("add_tag", &[h.drill], &[], "camping")])).await;
    let path = format!("/inventories/{}/ai/proposals/{id}", h.inv);
    let v = app
        .get(&path, &h.s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["ops"][0]["blocked"], "tag_taken");
    assert_eq!(v["ops"][0]["blocked_by"]["name"], "Sleeping bag");
    app.delete(
        &format!("/inventories/{}/items/{}", h.inv, h.sleeping_bag),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let v = app
        .get(&path, &h.s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["ops"][0]["blocked"], Value::Null, "{v}");
    assert_eq!(v["ops"][0]["yields_from"]["name"], "Sleeping bag");
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK);
    assert_eq!(item(&app, &h, h.drill).await["tags"], json!(["camping"]));
}

/// The thread keeps the proposal under its assistant turn, and the next ask's history says what
/// became of it.
/// Mutation: `open_or_load` skips the history line -> the prompt assertion fails.
#[sqlx::test]
async fn the_thread_keeps_the_proposal_and_a_follow_up_reads_its_outcome(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    fake_proposes(&app, json!([op("move", &[h.drill], &[&s(h.attic)], "")]));
    let a = ask(&app, &h.s, h.inv, "Move the drill to the attic", None).await;
    let thread = a["thread_id"].as_str().unwrap().to_owned();
    let id = a["proposal"]["id"].as_str().unwrap().to_owned();
    app.post(
        &format!("/inventories/{}/ai/proposals/{id}/cancel", h.inv),
        &h.s.token,
        json!({}),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let t = app
        .get(
            &format!("/inventories/{}/ai/threads/{thread}", h.inv),
            &h.s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(t["messages"][1]["proposal"]["id"], json!(id));
    assert_eq!(t["messages"][1]["proposal"]["state"], "cancelled");
    assert_eq!(t["messages"][0]["proposal"], Value::Null);
    app.ai()
        .set_answer(r#"{"answer":"Fine.","item_ids":[],"actions":[]}"#);
    ask(&app, &h.s, h.inv, "ok", Some(&thread)).await;
    let prompt = app.ai().last_prompt().unwrap();
    assert!(
        prompt.contains("taldro proposed: move Cordless drill → Attic (cancelled)"),
        "{prompt}"
    );
    // Cancelled is closed.
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT);
}

/// Ruling 5a: "no, the other one" names nothing; the previous question's items are candidates
/// again, so the other drill can be proposed.
/// Mutation: pass `None` as `previous_question` to `hits_for_turn` -> no proposal.
#[sqlx::test]
async fn a_follow_up_that_names_nothing_reaches_the_previous_questions_items(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let cellar = create_item(&app, &h.s, h.inv, json!({ "name": "Cellar" })).await;
    let box2 = create_item(
        &app,
        &h.s,
        h.inv,
        json!({ "name": "Box 2", "parent_id": cellar }),
    )
    .await;
    let bosch = create_item(
        &app,
        &h.s,
        h.inv,
        json!({ "name": "Bosch drill", "parent_id": box2 }),
    )
    .await;
    // Twelve later items push the Bosch drill out of the recency block; it is not at the top level.
    for i in 0..12 {
        create_item(
            &app,
            &h.s,
            h.inv,
            json!({ "name": format!("sock {i}"), "parent_id": cellar }),
        )
        .await;
    }
    fake_proposes(&app, json!([op("move", &[h.drill], &[&s(h.attic)], "")]));
    let a = ask(&app, &h.s, h.inv, "Move the drill to the attic", None).await;
    let thread = a["thread_id"].as_str().unwrap().to_owned();
    fake_proposes(&app, json!([op("move", &[bosch], &[&s(h.attic)], "")]));
    let b = ask(&app, &h.s, h.inv, "no, the other one", Some(&thread)).await;
    assert_eq!(
        b["proposal"]["ops"][0]["items"][0]["name"], "Bosch drill",
        "{b}"
    );
}

/// Ruling 5a: "move it" after an answer that cited an item: the cited item is a candidate again.
/// Mutation: pass `&[]` as `referenced` to `hits_for_turn` -> no proposal.
#[sqlx::test]
async fn a_follow_up_reaches_the_items_the_last_answer_cited(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let cellar = create_item(&app, &h.s, h.inv, json!({ "name": "Cellar" })).await;
    let bosch = create_item(
        &app,
        &h.s,
        h.inv,
        json!({ "name": "Bosch drill", "parent_id": cellar }),
    )
    .await;
    // Recently changed, so the first answer may cite it; no word of either question names it.
    app.ai().set_answer(&format!(
        r#"{{"answer":"You lent Anna the Bosch drill.","item_ids":["{bosch}"],"actions":[]}}"#
    ));
    let a = ask(&app, &h.s, h.inv, "Which tool did I lend to Anna?", None).await;
    assert_eq!(a["items"][0]["name"], "Bosch drill", "{a}");
    let thread = a["thread_id"].as_str().unwrap().to_owned();
    // Twelve later items push it out of the recency block; it is not at the top level.
    for i in 0..12 {
        create_item(
            &app,
            &h.s,
            h.inv,
            json!({ "name": format!("sock {i}"), "parent_id": cellar }),
        )
        .await;
    }
    fake_proposes(&app, json!([op("move", &[bosch], &[&s(h.attic)], "")]));
    let b = ask(&app, &h.s, h.inv, "move it to the attic", Some(&thread)).await;
    assert_eq!(
        b["proposal"]["ops"][0]["items"][0]["name"], "Bosch drill",
        "{b}"
    );
}

/// MA3 (must-run). An item changed after the ask makes confirm 409 stale, nothing is written, and
/// the fresh proposal can be confirmed.
/// Mutation: drop the `updated_at` comparison in `confirm::is_stale` -> the move is written.
#[sqlx::test]
async fn an_item_changed_after_the_ask_makes_confirm_409_stale_and_writes_nothing(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("move", &[h.drill], &[&s(h.attic)], "")]),
    )
    .await;
    app.patch(
        &format!("/inventories/{}/items/{}", h.inv, h.drill),
        &h.s.token,
        json!({ "description": "lent to Anna" }),
    )
    .await
    .expect(StatusCode::OK);
    let e = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT)
        .json();
    assert_eq!(e["error"]["code"], "proposal_stale");
    assert!(
        e["error"]["details"]["proposal"]["ops"][0].is_object(),
        "{e}"
    );
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.shelf_a));
    assert_eq!(count(&pool, "ai_action_changes").await, 0);
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK);
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.attic));
}

/// MA4 (must-run). A proposal past its thirty minutes is closed.
/// Mutation: drop the expiry from the confirm load -> the move is written.
#[sqlx::test]
async fn a_proposal_past_its_thirty_minutes_is_409_closed_and_writes_nothing(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("move", &[h.drill], &[&s(h.attic)], "")]),
    )
    .await;
    sqlx::query("update ai_proposals set expires_at = now() - interval '1 minute'")
        .execute(&pool)
        .await
        .unwrap();
    let e = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT)
        .json();
    assert_eq!(e["error"]["code"], "proposal_closed");
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.shelf_a));
}

/// MA5 (must-run). The body names choices, never values: a `to_id` on a fixed destination and
/// any other member are ignored.
/// Mutation: `dest = pick.to_id.or(stored)` -> the drill lands in the Garage.
#[sqlx::test]
async fn a_tampered_confirm_body_moves_the_item_to_the_stored_destination(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("move", &[h.drill], &[&s(h.attic)], "")]),
    )
    .await;
    confirm(
        &app,
        &h,
        &id,
        json!({ "picks": [{ "index": 0, "to_id": h.garage }], "skip": [],
                "ops": [{ "op": "trash" }], "value": "x" }),
    )
    .await
    .expect(StatusCode::OK);
    let d = item(&app, &h, h.drill).await;
    assert_eq!(d["parent_id"], json!(h.attic));
}

/// MA6 (must-run). All or nothing: one stale op of two writes neither.
/// Mutation: skip a stale step instead of failing the confirm -> the drill moves.
#[sqlx::test]
async fn one_stale_op_of_two_writes_neither(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([
            op("move", &[h.drill], &[&s(h.attic)], ""),
            op("set_quantity", &[h.batteries], &[], "12"),
        ]),
    )
    .await;
    app.patch(
        &format!("/inventories/{}/items/{}", h.inv, h.batteries),
        &h.s.token,
        json!({ "name": "AA cells" }),
    )
    .await
    .expect(StatusCode::OK);
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT);
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.shelf_a));
    assert_eq!(item(&app, &h, h.batteries).await["quantity"], 20);
    assert_eq!(count(&pool, "ai_action_changes").await, 0);
}

/// MA9. Confirmed once.
/// Mutation: confirm accepts state `confirmed` -> the second confirm writes rows again.
#[sqlx::test]
async fn a_second_confirm_is_409_closed_and_writes_nothing_twice(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("set_quantity", &[h.batteries], &[], "12")]),
    )
    .await;
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK);
    let e = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT)
        .json();
    assert_eq!(e["error"]["code"], "proposal_closed");
    assert_eq!(count(&pool, "ai_action_changes").await, 1);
}

/// MA10. A pick must be one of the stored choices; a choice needs one; skipping all is no confirm.
/// Mutation: accept any live item as a pick -> the attic is trashed.
#[sqlx::test]
async fn a_pick_outside_the_stored_choices_is_422(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([choice("trash", &[h.drill, h.batteries], &[], "")]),
    )
    .await;
    confirm(
        &app,
        &h,
        &id,
        json!({ "picks": [{ "index": 0, "item_id": h.attic }] }),
    )
    .await
    .expect(StatusCode::UNPROCESSABLE_ENTITY);
    confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    confirm(&app, &h, &id, json!({ "skip": [0] }))
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(count(&pool, "ai_action_changes").await, 0);
    let v = confirm(
        &app,
        &h,
        &id,
        json!({ "picks": [{ "index": 0, "item_id": h.batteries }] }),
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(v["state"], "confirmed");
    assert_eq!(v["change"]["count"], 1);
    app.get(
        &format!("/inventories/{}/items/{}", h.inv, h.batteries),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    item(&app, &h, h.drill).await;
}

/// MA11. Contents are read at ask; exactly those move.
/// Mutation: `confirm` re-reads the source's children -> the new thing moves too.
#[sqlx::test]
async fn a_thing_put_in_the_box_after_the_ask_stays_in_the_box(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("move_contents", &[h.box3], &[&s(h.attic)], "")]),
    )
    .await;
    let late = create_item(
        &app,
        &h.s,
        h.inv,
        json!({ "name": "Late", "parent_id": h.box3 }),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["change"]["count"], 3);
    for t in h.things {
        assert_eq!(item(&app, &h, t).await["parent_id"], json!(h.attic));
    }
    assert_eq!(item(&app, &h, late).await["parent_id"], json!(h.box3));
}

/// Every op confirms; each item gets one change row with what it was and what it became.
#[sqlx::test]
async fn every_op_confirms_and_the_change_rows_hold_before_and_after(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([
            op("move", &[h.drill], &[&s(h.attic)], ""),
            op("change_quantity", &[h.batteries], &[], "-2"),
            op("add_tag", &[h.box3], &[], "summer"),
            op("remove_tag", &[h.sleeping_bag], &[], "camping"),
            op("rename", &[h.shelf_a], &[], "Shelf B"),
        ]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["change"]["count"], 5, "{v}");
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.attic));
    assert_eq!(item(&app, &h, h.batteries).await["quantity"], 18);
    assert_eq!(item(&app, &h, h.box3).await["tags"], json!(["summer"]));
    assert_eq!(item(&app, &h, h.sleeping_bag).await["tags"], json!([]));
    assert_eq!(item(&app, &h, h.shelf_a).await["name"], "Shelf B");
    let (before, after): (Value, Value) =
        sqlx::query_as("select before, after from ai_action_changes where item_id = $1")
            .bind(h.batteries)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        (before["quantity"].clone(), after["quantity"].clone()),
        (json!(20), json!(18))
    );
    let id = propose(
        &app,
        &h,
        json!([
            op("move_contents", &[h.box3], &[&s(h.garage)], ""),
            op("set_quantity", &[h.batteries], &[], "7"),
            op("trash", &[h.attic], &[], ""),
        ]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(v["change"]["count"], 5, "{v}");
    assert_eq!(
        item(&app, &h, h.things[0]).await["parent_id"],
        json!(h.garage)
    );
    assert_eq!(item(&app, &h, h.batteries).await["quantity"], 7);
    app.get(
        &format!("/inventories/{}/items/{}", h.inv, h.drill),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}

/// A blocked op that is not skipped is stale and carries the fresh card; skipped, the rest is done.
#[sqlx::test]
async fn a_blocked_op_not_skipped_is_409_stale(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([
            op("move", &[h.drill], &[&s(h.attic)], ""),
            op("set_quantity", &[h.sleeping_bag], &[], "2"),
        ]),
    )
    .await;
    app.delete(
        &format!("/inventories/{}/items/{}", h.inv, h.attic),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let e = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::CONFLICT)
        .json();
    assert_eq!(
        e["error"]["details"]["proposal"]["ops"][0]["blocked"],
        "place_gone"
    );
    confirm(&app, &h, &id, json!({ "skip": [0] }))
        .await
        .expect(StatusCode::OK);
    assert_eq!(item(&app, &h, h.sleeping_bag).await["quantity"], 2);
}

/// MA14. With the switch off confirm is refused, and a change already made can still be undone.
/// Mutation: drop the switch check in confirm -> the second confirm is 200.
#[sqlx::test]
async fn with_actions_off_confirm_is_503_and_undo_still_works(pool: PgPool) {
    let on = app_with_actions(pool.clone());
    let h = household(&on).await;
    let first = propose(
        &on,
        &h,
        json!([op("set_quantity", &[h.batteries], &[], "12")]),
    )
    .await;
    let second = propose(&on, &h, json!([op("rename", &[h.drill], &[], "Drill")])).await;
    let v = confirm(&on, &h, &first, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    let off = App::with_ai(pool.clone());
    let e = confirm(&off, &h, &second, json!({}))
        .await
        .expect(StatusCode::SERVICE_UNAVAILABLE)
        .json();
    assert_eq!(e["error"]["details"]["reason"], "ai_actions_off");
    undo(&off, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::OK);
    assert_eq!(item(&off, &h, h.batteries).await["quantity"], 20);
}

/// MA8 (must-run). Undo leaves an item changed since and names it; the rest goes back.
/// Mutation: skip the `updated_at` comparison in `undo` -> the drill goes back to Shelf A.
#[sqlx::test]
async fn undo_leaves_an_item_renamed_since_and_names_it_changed_since(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([
            op("move", &[h.drill], &[&s(h.attic)], ""),
            op("set_quantity", &[h.batteries], &[], "12"),
        ]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    app.patch(
        &format!("/inventories/{}/items/{}", h.inv, h.drill),
        &h.s.token,
        json!({ "name": "Makita" }),
    )
    .await
    .expect(StatusCode::OK);
    let u = undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(u["undone"], json!([h.batteries]));
    assert_eq!(u["left"][0]["item"]["id"], json!(h.drill));
    assert_eq!(u["left"][0]["reason"], "changed_since");
    let d = item(&app, &h, h.drill).await;
    assert_eq!(d["parent_id"], json!(h.attic));
    assert_eq!(d["name"], "Makita");
    assert_eq!(item(&app, &h, h.batteries).await["quantity"], 20);
    // A second undo is closed, and the thread shows Done and then Undone after a reload.
    undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::CONFLICT);
    let p = app
        .get(
            &format!("/inventories/{}/ai/proposals/{id}", h.inv),
            &h.s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(p["change"]["undone_at"].is_string(), "{p}");
    assert_eq!(p["change"]["left"][0]["reason"], "changed_since");
}

/// MA17. Undoing a trash restores that deletion only: a child trashed earlier stays in the trash.
/// Mutation: restore by item id, not `deletion_id` -> the rope comes back.
#[sqlx::test]
async fn undoing_a_trash_leaves_a_child_trashed_earlier_in_the_trash(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    app.delete(
        &format!("/inventories/{}/items/{}", h.inv, h.things[1]),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let id = propose(&app, &h, json!([op("trash", &[h.box3], &[], "")])).await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    app.get(
        &format!("/inventories/{}/items/{}", h.inv, h.things[0]),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
    undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::OK);
    item(&app, &h, h.box3).await;
    item(&app, &h, h.things[0]).await;
    app.get(
        &format!("/inventories/{}/items/{}", h.inv, h.things[1]),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NOT_FOUND);
}

/// Undo of a move whose old place is gone leaves the item; after 24 hours undo is closed.
#[sqlx::test]
async fn undo_of_a_move_whose_old_place_was_trashed_leaves_it_place_gone(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("move", &[h.drill], &[&s(h.attic)], "")]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    app.delete(
        &format!("/inventories/{}/items/{}", h.inv, h.shelf_a),
        &h.s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let u = undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(u["left"][0]["reason"], "place_gone", "{u}");
    assert_eq!(item(&app, &h, h.drill).await["parent_id"], json!(h.attic));

    let id = propose(
        &app,
        &h,
        json!([op("set_quantity", &[h.batteries], &[], "3")]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    sqlx::query("update ai_action_changes set done_at = now() - interval '25 hours'")
        .execute(&pool)
        .await
        .unwrap();
    let e = undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::CONFLICT)
        .json();
    assert_eq!(e["error"]["code"], "proposal_closed");
}

/// Undo of a removed tag another item took since leaves it `tag_taken`.
#[sqlx::test]
async fn undo_of_remove_tag_after_someone_took_the_tag_leaves_it_tag_taken(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    let id = propose(
        &app,
        &h,
        json!([op("remove_tag", &[h.sleeping_bag], &[], "camping")]),
    )
    .await;
    let v = confirm(&app, &h, &id, json!({}))
        .await
        .expect(StatusCode::OK)
        .json();
    let change = v["change"]["change_id"].as_str().unwrap().to_owned();
    app.patch(
        &format!("/inventories/{}/items/{}", h.inv, h.attic),
        &h.s.token,
        json!({ "tags": ["camping"] }),
    )
    .await
    .expect(StatusCode::OK);
    let u = undo(&app, &h.s, h.inv, &change)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(u["left"][0]["reason"], "tag_taken", "{u}");
}

/// MA16. Changes are kept 90 days, then swept.
/// Mutation: `CHANGE_RETENTION_DAYS = 9000` -> the old row stays.
#[sqlx::test]
async fn the_hourly_sweep_removes_changes_older_than_ninety_days(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let h = household(&app).await;
    for amount in ["12", "13"] {
        let id = propose(
            &app,
            &h,
            json!([op("set_quantity", &[h.batteries], &[], amount)]),
        )
        .await;
        confirm(&app, &h, &id, json!({}))
            .await
            .expect(StatusCode::OK);
    }
    sqlx::query(
        "update ai_action_changes set done_at = now() - interval '91 days'
          where id = (select id from ai_action_changes order by id limit 1)",
    )
    .execute(&pool)
    .await
    .unwrap();
    assert_eq!(
        taldro::tasks::purge_old_action_changes(&pool)
            .await
            .unwrap(),
        1
    );
    assert_eq!(count(&pool, "ai_action_changes").await, 1);
}

/// Confirm, cancel and undo share a brake of thirty a minute.
/// Mutation: `ACTIONS_PER_MIN = 1000` -> the thirty-first is 404.
#[sqlx::test]
async fn the_thirty_first_action_in_a_minute_is_429(pool: PgPool) {
    let app = app_with_actions(pool.clone());
    let s = bootstrap(&app).await;
    for i in 0..31 {
        let res = app
            .post(
                &format!(
                    "/inventories/{}/ai/proposals/{}/cancel",
                    s.inventory_id,
                    Uuid::now_v7()
                ),
                &s.token,
                json!({}),
            )
            .await;
        let want = if i < 30 {
            StatusCode::NOT_FOUND
        } else {
            StatusCode::TOO_MANY_REQUESTS
        };
        assert_eq!(res.status, want, "call {i}");
    }
}

/// `TALDRO_AI_ACTIONS_PER_MIN` sizes the brake: at 2 the third action in the minute is the 429.
/// Mutation: lib.rs sizes `ai_action_limiter` from `ACTIONS_PER_MIN` again -> the third is 404.
#[sqlx::test]
async fn the_actions_per_minute_knob_sizes_the_brake(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("AI on");
    ai.actions = true;
    ai.actions_per_min = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    for i in 0..3 {
        let res = app
            .post(
                &format!(
                    "/inventories/{}/ai/proposals/{}/cancel",
                    s.inventory_id,
                    Uuid::now_v7()
                ),
                &s.token,
                json!({}),
            )
            .await;
        let want = if i < 2 {
            StatusCode::NOT_FOUND
        } else {
            StatusCode::TOO_MANY_REQUESTS
        };
        assert_eq!(res.status, want, "call {i}");
    }
}

/// The shared writes: the range guard writes nothing, and a trash round-trips through restore
/// without bringing back a child trashed before it.
mod write {
    use super::*;
    use taldro::items::write;

    #[sqlx::test]
    async fn add_quantity_refuses_below_zero_and_trash_round_trips(pool: PgPool) {
        let app = App::new(pool.clone());
        let s = bootstrap(&app).await;
        let inv = s.inventory_id;
        let aa = create_item(&app, &s, inv, json!({ "name": "AA", "quantity": 20 })).await;
        let b = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
        let kids: Vec<Uuid> = {
            let mut v = Vec::new();
            for n in ["a", "b", "c"] {
                v.push(create_item(&app, &s, inv, json!({ "name": n, "parent_id": b })).await);
            }
            v
        };
        let mut tx = pool.begin().await.unwrap();
        assert!(
            write::add_quantity(&mut tx, inv, aa, -21)
                .await
                .unwrap()
                .is_none()
        );
        assert!(
            write::add_quantity(&mut tx, inv, aa, -20)
                .await
                .unwrap()
                .is_some()
        );
        tx.rollback().await.unwrap();
        let q: i32 = sqlx::query_scalar("select quantity from items where id = $1")
            .bind(aa)
            .fetch_one(&pool)
            .await
            .unwrap();
        assert_eq!(q, 20);

        app.delete(&format!("/inventories/{inv}/items/{}", kids[2]), &s.token)
            .await
            .expect(StatusCode::NO_CONTENT);
        let mut tx = pool.begin().await.unwrap();
        let (deletion, _) = write::trash_subtree(&mut tx, inv, b).await.unwrap();
        write::restore_deletion(&mut tx, inv, b, deletion)
            .await
            .unwrap();
        tx.commit().await.unwrap();
        let live: Vec<bool> = sqlx::query_scalar(
            "select deleted_at is null from items where id = any($1) order by name",
        )
        .bind(&kids)
        .fetch_all(&pool)
        .await
        .unwrap();
        assert_eq!(live, [true, true, false]);
    }
}
