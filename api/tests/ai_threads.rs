//! The four thread routes: list, read, delete one, delete all -- and the retention sweep.
//!
//! A thread is what one person asked about one inventory. Another member cannot see it, deleting
//! the account takes it, and the hourly job sweeps what nobody has touched for the retention.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

async fn named(app: &App, s: &Session, inventory_id: Uuid, name: &str) -> String {
    create_item(
        app,
        s,
        inventory_id,
        json!({ "name": name, "description": "", "quantity": 1 }),
    )
    .await
    .to_string()
}

/// Asks one question and returns the thread it opened.
async fn asked(app: &App, s: &Session, inventory_id: Uuid, question: &str, answer: &str) -> String {
    app.ai().set_answer(answer);
    app.post(
        &format!("/inventories/{inventory_id}/ai/ask"),
        &s.token,
        json!({ "question": question }),
    )
    .await
    .expect(StatusCode::OK)
    .json()["thread_id"]
        .as_str()
        .unwrap()
        .to_owned()
}

/// The list is the caller's threads in this inventory, most recently touched first, each with the
/// number of turns in it -- what a client draws as a conversation list without opening any.
/// Mutation: order by `created_at` -> the "newest first" assertion fails after the follow-up.
#[sqlx::test]
async fn threads_are_listed_most_recently_touched_first(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    let first = asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;
    let second = asked(
        &app,
        &s,
        inv,
        "how many pots?",
        r#"{"answer":"Two.","item_ids":[]}"#,
    )
    .await;
    // A follow-up in the FIRST thread puts it back on top.
    app.post(
        &format!("/inventories/{inv}/ai/ask"),
        &s.token,
        json!({ "thread_id": first, "question": "and the bits?" }),
    )
    .await
    .expect(StatusCode::OK);

    let body = app
        .get(&format!("/inventories/{inv}/ai/threads"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let threads = body["threads"].as_array().unwrap();
    assert_eq!(threads.len(), 2, "{body}");
    assert_eq!(threads[0]["id"], first, "the one just touched: {body}");
    assert_eq!(threads[0]["title"], "where is the drill?");
    assert_eq!(threads[0]["message_count"], 4);
    assert_eq!(threads[1]["id"], second);
    assert_eq!(threads[1]["message_count"], 2);
}

/// A thread reads back with its turns oldest first, and every assistant turn carries the items it
/// rested on -- hydrated NOW, under this caller's membership, from the ids the message stored.
///
/// This is the whole point of storing ids and not copies: a conversation reopened a month later
/// draws links to where things are today. An item trashed since is simply absent, and an id of
/// another inventory cannot be hydrated at all.
/// **MUST-RUN mutation M1 (the read-back half):** drop `inventory_id = $1` from
/// `retrieve::cited_items` -> the "another inventory" assertion fails.
#[sqlx::test]
async fn a_thread_reads_back_with_the_items_its_answers_rest_on(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = named(&app, &s, inv, "Garage").await;
    let drill = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Cordless drill", "quantity": 1, "parent_id": garage }),
    )
    .await
    .to_string();
    let other = create_inventory(&app, &s, "The workshop").await;
    let elsewhere = named(&app, &s, other, "Zeiss Ikon Contaflex").await;
    let tid = asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        &format!(r#"{{"answer":"In the Garage.","item_ids":["{drill}"]}}"#),
    )
    .await;

    let body = app
        .get(&format!("/inventories/{inv}/ai/threads/{tid}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["title"], "where is the drill?");
    let messages = body["messages"].as_array().unwrap();
    assert_eq!(messages.len(), 2, "{body}");
    assert_eq!(messages[0]["role"], "user");
    assert_eq!(messages[0]["body"], "where is the drill?");
    assert!(
        messages[0]["items"].as_array().unwrap().is_empty(),
        "a question cites nothing"
    );
    assert_eq!(messages[1]["role"], "assistant");
    assert_eq!(messages[1]["body"], "In the Garage.");
    let items = messages[1]["items"].as_array().unwrap();
    assert_eq!(items.len(), 1, "{body}");
    assert_eq!(items[0]["id"], drill);
    assert_eq!(items[0]["name"], "Cordless drill");
    assert_eq!(
        items[0]["path"][0]["name"], "Garage",
        "the path it has NOW: {body}"
    );

    // An id of another inventory, written straight into the row, is not hydrated: the read is
    // scoped exactly as the retrieval is.
    sqlx::query(
        "update ai_messages set item_ids = array[$1::uuid, $2::uuid] where role = 'assistant'",
    )
    .bind(Uuid::parse_str(&drill).unwrap())
    .bind(Uuid::parse_str(&elsewhere).unwrap())
    .execute(&pool)
    .await
    .unwrap();
    let body = app
        .get(&format!("/inventories/{inv}/ai/threads/{tid}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let items = body["messages"][1]["items"].as_array().unwrap();
    assert_eq!(items.len(), 1, "another inventory was hydrated: {body}");
    assert_eq!(items[0]["id"], drill);

    // And an item trashed since is absent rather than a chip that opens nothing. The answer the
    // person was given is untouched -- it is what they were told.
    app.delete(&format!("/inventories/{inv}/items/{drill}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let body = app
        .get(&format!("/inventories/{inv}/ai/threads/{tid}"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        body["messages"][1]["items"].as_array().unwrap().is_empty(),
        "{body}"
    );
    assert_eq!(body["messages"][1]["body"], "In the Garage.");
}

/// Another member's thread is a 404 for every one of the four routes. Not a 403: a thread somebody
/// else owns is not a thing this caller is allowed to know exists.
/// Mutation: look a thread up by id alone -> the read and the delete answer 200 and 204.
#[sqlx::test]
async fn another_members_thread_is_invisible(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    let mine = asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;
    let other = direct_member(&pool, inv, "editor@example.com", "editor").await;

    let listed = app
        .get(&format!("/inventories/{inv}/ai/threads"), &other.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(listed["threads"].as_array().unwrap().is_empty(), "{listed}");
    let read = app
        .get(
            &format!("/inventories/{inv}/ai/threads/{mine}"),
            &other.token,
        )
        .await;
    assert_eq!(read.status, StatusCode::NOT_FOUND, "{}", read.text());
    assert_eq!(read.code(), "not_found");
    let deleted = app
        .delete(
            &format!("/inventories/{inv}/ai/threads/{mine}"),
            &other.token,
        )
        .await;
    assert_eq!(deleted.status, StatusCode::NOT_FOUND, "{}", deleted.text());
    // And clearing THEIR threads leaves mine alone.
    app.delete(&format!("/inventories/{inv}/ai/threads"), &other.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 1, "somebody else's clear-all took my thread");
}

/// Deleting one thread takes its messages with it, and says 204 once. A second delete is a 404,
/// because there is nothing there any more.
/// Mutation: leave the messages -> the ai_messages count fails.
#[sqlx::test]
async fn deleting_a_thread_takes_its_messages(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    let tid = asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;

    app.delete(&format!("/inventories/{inv}/ai/threads/{tid}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let messages: i64 = sqlx::query_scalar("select count(*) from ai_messages")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(messages, 0, "the messages went with the thread");
    let again = app
        .delete(&format!("/inventories/{inv}/ai/threads/{tid}"), &s.token)
        .await;
    assert_eq!(again.status, StatusCode::NOT_FOUND);
}

/// "Delete every conversation" means every conversation IN THIS INVENTORY. A person clearing their
/// questions about the garage has not asked to lose the ones about the office.
/// Mutation: drop `inventory_id = $2` -> the other inventory's thread goes too.
#[sqlx::test]
async fn deleting_every_thread_is_this_inventory_only(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let other = create_inventory(&app, &s, "The office").await;
    named(&app, &s, inv, "Cordless drill").await;
    named(&app, &s, other, "Stapler").await;
    asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;
    asked(
        &app,
        &s,
        other,
        "where is the stapler?",
        r#"{"answer":"On the desk.","item_ids":[]}"#,
    )
    .await;

    app.delete(&format!("/inventories/{inv}/ai/threads"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let left: Vec<Uuid> = sqlx::query_scalar("select inventory_id from ai_threads")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(left, vec![other], "the office kept its thread");
}

/// A thread untouched for longer than the retention is swept by the hourly job, and a thread that
/// was used yesterday is not. Kept for 30 days, says the privacy copy; this is that sentence.
/// Mutation: sweep on `created_at` instead of `updated_at` -> the "kept" assertion fails, because
/// an old thread with a recent follow-up would go.
#[sqlx::test]
async fn threads_are_swept_after_the_retention(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    let stale = asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;
    let kept = asked(
        &app,
        &s,
        inv,
        "how many pots?",
        r#"{"answer":"Two.","item_ids":[]}"#,
    )
    .await;
    // One is old and has not been touched since; the other STARTED long ago and was used today,
    // which is the case `created_at` would get wrong.
    sqlx::query("update ai_threads set created_at = now() - interval '31 days', updated_at = now() - interval '31 days' where id = $1")
        .bind(Uuid::parse_str(&stale).unwrap())
        .execute(&pool)
        .await
        .unwrap();
    sqlx::query("update ai_threads set created_at = now() - interval '31 days' where id = $1")
        .bind(Uuid::parse_str(&kept).unwrap())
        .execute(&pool)
        .await
        .unwrap();

    let swept = taldro::tasks::purge_stale_threads(&pool, 30)
        .await
        .expect("the sweep runs");
    assert_eq!(swept, 1);
    let left: Vec<Uuid> = sqlx::query_scalar("select id from ai_threads")
        .fetch_all(&pool)
        .await
        .unwrap();
    assert_eq!(left, vec![Uuid::parse_str(&kept).unwrap()]);
    let messages: i64 = sqlx::query_scalar("select count(*) from ai_messages")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(messages, 2, "the swept thread's messages went with it");
}

/// Deleting the account takes the threads. `ai_usage` keeps its rows with a null user because it
/// is a cost record; a thread is what somebody said and goes with them.
/// Mutation: change the foreign key to `on delete set null` -> migration 0007 refuses, because the
/// column is NOT NULL. That is the schema enforcing this rather than the code.
#[sqlx::test]
async fn deleting_the_account_takes_the_threads(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    asked(
        &app,
        &s,
        inv,
        "where is the drill?",
        r#"{"answer":"In the garage.","item_ids":[]}"#,
    )
    .await;

    sqlx::query("delete from users where id = $1")
        .bind(s.user_id)
        .execute(&pool)
        .await
        .unwrap();
    for table in ["ai_threads", "ai_messages"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}");
    }
    let ledger: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(ledger, 1, "the cost record survives the account");
}
