//! `POST /inventories/{inv}/ai/ask`: a question in, an answer and the items it rests on out.
//!
//! The four rules with teeth are asserted here and each names the mutation that breaks it:
//! nothing of another inventory reaches the PROMPT (M1), one question is one taste action (M3),
//! embeddings off still answers (M4), and a thread stores words and not prompts (M5). Two more
//! came with #289 and #290: an answer with no words is never shown and never free, and the
//! recency block keeps its order when every item matched the question. And #304: a reply that is
//! not the answer schema at all is never free either, and is called what it is.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::{AiAccess, Config};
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

async fn under(app: &App, s: &Session, inventory_id: Uuid, parent: &str, name: &str) -> String {
    create_item(
        app,
        s,
        inventory_id,
        json!({ "name": name, "description": "", "quantity": 1, "parent_id": parent }),
    )
    .await
    .to_string()
}

async fn ask(app: &App, s: &Session, inventory_id: Uuid, question: &str) -> Resp {
    app.post(
        &format!("/inventories/{inventory_id}/ai/ask"),
        &s.token,
        json!({ "question": question }),
    )
    .await
}

/// Every one of the six routes needs a bearer, because a contract that is open is a contract that
/// has to be closed later without anyone noticing it was ever open.
/// Mutation: hang `search` on the public router -> the first row fails.
#[sqlx::test]
async fn the_new_routes_need_a_bearer(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for (method, path) in [
        ("GET", format!("/api/v1/inventories/{inv}/search?q=x")),
        ("POST", format!("/api/v1/inventories/{inv}/ai/ask")),
        ("GET", format!("/api/v1/inventories/{inv}/ai/threads")),
    ] {
        let res = app.req(method, &path, None, Some(json!({}))).await;
        assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{method} {path}");
    }
}

/// A question becomes an answer, the items it rests on, and a thread to follow up in.
/// Mutation: return an empty `items` list from `Blocks::cited` -> the chips assertion fails.
#[sqlx::test]
async fn a_question_becomes_an_answer_with_the_items_it_rests_on(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = named(&app, &s, inv, "Garage").await;
    let drill = under(&app, &s, inv, &garage, "Cordless drill").await;
    app.settle_embeddings().await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"The cordless drill is in the Garage.","item_ids":["{drill}"]}}"#
    ));

    let body = ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["answer"], "The cordless drill is in the Garage.");
    let items = body["items"].as_array().unwrap();
    assert_eq!(items.len(), 1, "{body}");
    assert_eq!(items[0]["id"], drill);
    assert_eq!(items[0]["name"], "Cordless drill");
    assert_eq!(
        items[0]["path"][0]["name"], "Garage",
        "the chip knows where it is"
    );
    assert!(body["thread_id"].is_string());

    // The prompt the provider actually saw carried the item and its path.
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(prompt.contains("Cordless drill"), "{prompt}");
    assert!(prompt.contains(&drill), "the id it is told to cite");
    assert!(prompt.contains("Garage"), "{prompt}");
    assert_eq!(app.ai().last_schema_name(), Some("answer"));
}

/// The answer schema reaches the provider as the bytes it was authored as: closed objects, both
/// safe fields required, and `answer` before `item_ids`.
///
/// Key order is not cosmetic. With one identical draft request, Sonnet 5 answered with 42-47
/// output tokens and no properties when the schema's keys were serialised alphabetically and
/// 198-211 tokens with them when they were in the authored order (`ai::schema`). This asserts the
/// bytes that left the process, which is the only place a `Value` could not have sorted them.
/// **MUST-RUN mutation:** build `ask::schema` with `serde_json::json!` -> the order assertion
/// fails while every structural one stays green.
#[sqlx::test]
async fn the_answer_schema_reaches_the_provider_in_its_authored_key_order(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    named(&app, &s, s.inventory_id, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    ask(&app, &s, s.inventory_id, "where is the drill?")
        .await
        .expect(StatusCode::OK);

    let schema = app.ai().last_schema().expect("a schema");
    let keys: Vec<usize> = ["type", "additionalProperties", "required", "properties"]
        .iter()
        .map(|k| {
            schema
                .find(&format!("\"{k}\":"))
                .unwrap_or_else(|| panic!("{k} is missing from {schema}"))
        })
        .collect();
    let mut sorted = keys.clone();
    sorted.sort_unstable();
    assert_eq!(
        keys, sorted,
        "the top-level keys are out of order: {schema}"
    );
    assert!(
        schema.find("\"answer\":").unwrap() < schema.find("\"item_ids\":").unwrap(),
        "the prose is what was asked for and comes first: {schema}"
    );
    assert!(
        schema.contains(r#""additionalProperties":false"#),
        "an open object is a 400 at the provider: {schema}"
    );
    assert!(
        schema.contains(r#""required":["answer","item_ids"]"#),
        "both safe fields are required: {schema}"
    );
}

/// **MUST-RUN mutation M1 (the ask half).** A member of inventory A cannot get an item of
/// inventory B into an answer -- not into the citation list, and not into the prompt. The prompt
/// is asserted, not only the answer, because an item that reached the model already left this
/// inventory even if the model said nothing about it.
///
/// The question deliberately does NOT contain the other item's words: "camera" finds the Contaflex
/// through the MEANING half or not at all, and a nearest-neighbour query with no inventory scope
/// returns its k nearest from the whole table whatever the words were.
/// Mutation: delete `and e.inventory_id = $1` from `retrieve::meaning` -> the prompt assertion
/// fails.
#[sqlx::test]
async fn a_member_of_one_inventory_cannot_pull_an_item_of_another_into_an_answer(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "The workshop").await;
    let secret = named(&app, &s, other, "Zeiss Ikon Contaflex").await;
    named(&app, &s, s.inventory_id, "Cordless drill").await;
    app.settle_embeddings().await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"Here it is.","item_ids":["{secret}"]}}"#
    ));

    let body = ask(&app, &s, s.inventory_id, "where is the camera?")
        .await
        .expect(StatusCode::OK)
        .json();
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(
        !prompt.contains("Contaflex"),
        "another inventory reached the model: {prompt}"
    );
    assert!(!prompt.contains(&secret), "{prompt}");
    assert!(
        body["items"].as_array().unwrap().is_empty(),
        "and an id the model invented is dropped: {body}"
    );
}

/// **MUST-RUN mutation M3.** An ask spends exactly one taste action, the same counter a draft
/// spends, and writes one ledger row with `kind = 'ask'` and its real tokens.
/// Mutation: skip `ledger::reserve` in `ask` and dial the provider directly -> the
/// `taste_remaining` assertion fails.
#[sqlx::test]
async fn an_ask_spends_one_taste_action_like_a_draft(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);

    let before = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(before["taste_remaining"], 2);

    ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK);

    let after = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        after["taste_remaining"], 1,
        "a question costs what a photograph costs"
    );

    let (kind, input, taste, is_action): (String, i32, bool, bool) = sqlx::query_as(
        "select kind, input_tokens, taste, id = action_id from ai_usage order by created_at desc limit 1",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(kind, "ask");
    assert!(input > 0, "the real tokens the provider reported");
    assert!(taste);
    assert!(is_action, "and the row is its own action");

    // And the allowance runs out on the right question.
    ask(&app, &s, inv, "and the pot?")
        .await
        .expect(StatusCode::OK);
    let refused = ask(&app, &s, inv, "and the ladder?").await;
    assert_eq!(refused.status, StatusCode::FORBIDDEN, "{}", refused.text());
    assert_eq!(
        refused.json()["error"]["details"]["reason"],
        "ai_allowance_used"
    );
}

/// **MUST-RUN mutation M4 (the ask half).** With embeddings off, ask answers from word matches
/// alone. There is no vector, no `item_embeddings` row and no error -- just a narrower prompt.
///
/// The assertion is on the MATCHED BLOCK of the prompt and not on the prompt as a whole, and that
/// matters: a prompt carries three blocks, and an item created a moment ago is in "Recently
/// changed" whatever the retrieval did. A whole-prompt assertion passed with `retrieve::hits`
/// stubbed out to return nothing -- it was the recency block answering, not the word search -- so
/// the rule this test is about was not held by it at all.
/// Mutation: make `retrieve::hits` return `Ok(vec![])` when the embedder is `None` -> the matched
/// block becomes `- (none)` and this fails.
#[sqlx::test]
async fn with_embeddings_off_ask_still_answers_from_word_matches(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.embeddings = false;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = named(&app, &s, inv, "Cordless drill").await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"In the garage.","item_ids":["{drill}"]}}"#
    ));

    let body = ask(&app, &s, inv, "where is the Cordless drill?")
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["items"].as_array().unwrap().len(), 1, "{body}");
    let prompt = app.ai().last_prompt().unwrap();
    let matched = prompt
        .split("Items that match the question:\n")
        .nth(1)
        .expect("the prompt has a matched block")
        .split("\n\nRecently changed")
        .next()
        .expect("the matched block ends");
    assert!(
        matched.contains("Cordless drill") && matched.contains(&drill),
        "the WORD search carried it into the matched block: {prompt}"
    );
    let rows: i64 = sqlx::query_scalar("select count(*) from item_embeddings")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 0, "and nothing was embedded");
}

/// **MUST-RUN mutation M5.** A thread holds the question as typed and the answer as returned, and
/// nothing else: not the assembled prompt, not the candidate list, not the system turn. That is
/// the sentence the clients' privacy copy makes about this server.
/// Mutation: store the assembled user turn in `ai_messages.body` -> the `no prompt` assertion
/// fails.
#[sqlx::test]
async fn a_thread_stores_the_question_and_the_answer_and_not_the_prompt(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Cordless drill", "quantity": 1,
                "description": "Serial SN-4711, bought in 2019, kept in the blue case." }),
    )
    .await
    .to_string();
    app.settle_embeddings().await;
    app.ai().set_answer(&format!(
        r#"{{"answer":"In the garage.","item_ids":["{drill}"]}}"#
    ));

    ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK);

    let bodies: Vec<(String, String)> =
        sqlx::query_as("select role, body from ai_messages order by created_at, id")
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(bodies.len(), 2);
    assert_eq!(
        bodies[0],
        ("user".to_owned(), "where is the drill?".to_owned())
    );
    assert_eq!(
        bodies[1],
        ("assistant".to_owned(), "In the garage.".to_owned())
    );
    for (_, body) in &bodies {
        assert!(
            !body.contains("Items that match"),
            "the prompt is not stored: {body}"
        );
        assert!(
            !body.contains("You answer questions"),
            "nor the system turn: {body}"
        );
        assert!(!body.contains("SN-4711"), "nor the item's own text: {body}");
    }
    let title: String = sqlx::query_scalar("select title from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(
        title, "where is the drill?",
        "the person's own words, cut to 60"
    );
    // The cited ids ARE stored: a thread holds references, which is what lets it be read back with
    // the item's name and path as they are then.
    let cited: Vec<Uuid> =
        sqlx::query_scalar("select item_ids from ai_messages where role = 'assistant'")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(cited, vec![Uuid::parse_str(&drill).unwrap()]);
}

/// A follow-up continues the thread, and the earlier turns reach the prompt so "and the other
/// one?" means something.
/// Mutation: never load the history -> the prompt assertion fails.
#[sqlx::test]
async fn a_follow_up_carries_the_thread(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    let first = ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK)
        .json();
    let tid = first["thread_id"].as_str().unwrap().to_owned();

    let second = app
        .post(
            &format!("/inventories/{inv}/ai/ask"),
            &s.token,
            json!({ "thread_id": tid, "question": "and how many are there?" }),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(second["thread_id"], tid, "the same thread");
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(prompt.contains("Earlier in this conversation:"), "{prompt}");
    assert!(prompt.contains("you: where is the drill?"), "{prompt}");
    assert!(prompt.contains("taldro: In the garage."), "{prompt}");
    let rows: i64 = sqlx::query_scalar("select count(*) from ai_threads")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(rows, 1, "a follow-up opens no second thread");
}

/// A thread_id that names nobody's thread, or somebody else's, is 404. Not 403: a thread another
/// member owns is not a thing this caller is allowed to know exists. And it is refused BEFORE
/// anything is reserved, so a client bug costs nothing.
/// Mutation: look up the thread by id alone -> the other-member row answers 200.
#[sqlx::test]
async fn another_members_thread_is_not_found(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let other = direct_member(&pool, inv, "editor@example.com", "editor").await;
    named(&app, &s, inv, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    let mine = ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK)
        .json()["thread_id"]
        .as_str()
        .unwrap()
        .to_owned();

    let before: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    for (token, tid) in [
        (&other.token, mine.clone()),
        (&s.token, Uuid::now_v7().to_string()),
    ] {
        let res = app
            .post(
                &format!("/inventories/{inv}/ai/ask"),
                token,
                json!({ "thread_id": tid, "question": "and the pot?" }),
            )
            .await;
        assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
        assert_eq!(res.code(), "not_found");
    }
    let after: i64 = sqlx::query_scalar("select count(*) from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(after, before, "a 404 spends nothing");
}

/// Without a provider, ask is 503 ai_disabled and not one row is written anywhere.
/// Mutation: open the thread before the provider check -> the ai_threads count fails.
#[sqlx::test]
async fn without_a_provider_ask_is_503_and_writes_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = ask(&app, &s, s.inventory_id, "where is the drill?").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_disabled");
    for table in ["ai_threads", "ai_messages", "ai_usage"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}");
    }
}

/// The per-minute limit is TALDRO_AI_ASKS_PER_MIN, its own counter, and it does not eat the
/// draft limiter's slots.
/// Mutation: share one limiter -> the "drafts still work" assertion fails.
#[sqlx::test]
async fn asks_have_their_own_per_minute_limit(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").asks_per_min = 1;
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);

    ask(&app, &s, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK);
    let refused = ask(&app, &s, inv, "and the pot?").await;
    assert_eq!(refused.status, StatusCode::TOO_MANY_REQUESTS);
    assert_eq!(refused.code(), "rate_limited");
    assert!(refused.headers.contains_key("retry-after"));

    // The drafts limiter is untouched: a chat window must not lock the camera button.
    app.ai().succeed();
    app.post(
        &format!("/inventories/{inv}/ai/draft"),
        &s.token,
        json!({ "image": { "base64": png_base64() } }),
    )
    .await
    .expect(StatusCode::OK);
}

/// The question is validated before anything is reserved: empty, whitespace, 2001 characters and
/// a NUL are 422, and no ledger row and no thread exist afterwards.
/// Mutation: validate after `reserve` -> the ai_usage count assertion fails.
#[sqlx::test]
async fn a_bad_question_costs_nothing(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for question in [
        String::new(),
        "   ".to_owned(),
        "x".repeat(2001),
        "where is the \u{0} drill?".to_owned(),
    ] {
        let res = app
            .post(
                &format!("/inventories/{inv}/ai/ask"),
                &s.token,
                json!({ "question": question }),
            )
            .await;
        res.expect_invalid("question");
    }
    for table in ["ai_usage", "ai_threads"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}");
    }
    assert_eq!(app.ai().calls(), 0, "and no provider call was made");
}

/// A provider that fails is 502 ai_provider, its message is not echoed, and the thread is NOT
/// written -- there is no answer to record. The action is settled or released exactly as a
/// draft's is.
/// Mutation: write the thread before the provider call -> the ai_messages count fails.
#[sqlx::test]
async fn a_provider_failure_is_502_and_leaves_no_half_thread(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;

    // Billed: the call cost tokens and produced nothing, so the row is settled and kept.
    app.ai().fail_upstream(
        "the model is overloaded, says upstream",
        Some(taldro::ai::provider::Usage {
            input_tokens: 1200,
            output_tokens: 4,
        }),
    );
    let res = ask(&app, &s, inv, "where is the drill?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    assert!(
        !res.text().contains("overloaded"),
        "a third party's prose never reaches the caller: {}",
        res.text()
    );

    // And an answer that is not the JSON the schema asked for is the same 502.
    app.ai().set_answer("I am afraid I cannot.");
    let res = ask(&app, &s, inv, "where is the drill?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());

    for table in ["ai_threads", "ai_messages"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}: no half thread");
    }
    let settled: i64 =
        sqlx::query_scalar("select count(*) from ai_usage where input_tokens > 0 and kind = 'ask'")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert!(settled >= 1, "the billed call kept its row");
}

/// The release rule holds for a question exactly as it does for a photograph, because both go
/// through `ledger::settle_failure`: a refused request leaves no row, a timeout leaves a counted
/// one whose cost is unknown.
/// Mutation: `AiError::Timeout(_) => release(...)` in `ledger::settle_failure` -> the second
/// `assert_eq!(rows(&pool).await, 1, ...)` reads 0. Mutation: settle the `Refused` arm -> the
/// first assertion reads 1.
#[sqlx::test]
async fn a_refused_ask_leaves_no_row_and_a_timed_out_one_is_counted(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;

    async fn rows(pool: &PgPool) -> i64 {
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
            .fetch_one(pool)
            .await
            .unwrap()
    }

    app.ai().fail_refused("the provider answered 429");
    let res = ask(&app, &s, inv, "where is the drill?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(rows(&pool).await, 0, "never accepted, never charged");

    app.ai().fail_timeout();
    let res = ask(&app, &s, inv, "where is the drill?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(rows(&pool).await, 1, "accepted, so the action is spent");
    let (outcome, cost) =
        sqlx::query_as::<_, (String, Option<i64>)>("select outcome, cost_micro_usd from ai_usage")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!((outcome.as_str(), cost), ("timeout", None));
}

/// Ask is reading, so a viewer may ask. Draft needs an editor because it exists to create an item;
/// asking where something is, is not writing.
/// Mutation: take `Member<Editor>` -> the viewer's 200 fails.
#[sqlx::test]
async fn a_viewer_may_ask(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    ask(&app, &viewer, inv, "where is the drill?")
        .await
        .expect(StatusCode::OK);
}

/// **MUST-RUN mutations (#290).** An answer with no letter and no digit in it -- staging's `,` --
/// is never shown as an answer, and it is never free. The person gets the 502 `ai_provider` both
/// clients already say "No answer this time" for; the thread is not written; and the ledger row
/// stays, with the provider's own tokens and its cost, under the word `degenerate`. The action
/// stays spent because the provider billed it, and because a free path out of an answer is one
/// anybody could take on purpose ("answer with only a comma").
/// Mutation A: accept a degenerate answer in `normalise_answer` -> the status assertion reads 200.
/// Mutation B: hand the action back for it (`ledger::settle_failure` with `AiError::Refused`) ->
/// `the provider billed it; the action is spent` reads 2 instead of 1.
#[sqlx::test]
async fn an_answer_with_no_words_is_never_shown_and_never_free(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 2;
    ai.price_input = Some(taldro::config::parse_price("2").unwrap());
    ai.price_output = Some(taldro::config::parse_price("10").unwrap());
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = named(&app, &s, inv, "Garage").await;
    app.ai()
        .set_answer(&format!(r#"{{"answer":" , ","item_ids":["{garage}"]}}"#));

    let res = ask(&app, &s, inv, "what is at the top level?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    for table in ["ai_threads", "ai_messages"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}: a comma is not a turn of a conversation");
    }

    let rows: Vec<(String, i32, i32, Option<i64>)> = sqlx::query_as(
        "select outcome, input_tokens, output_tokens, cost_micro_usd from ai_usage where kind = 'ask'",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    // 1234 input at $2/MTok is 2468 micro-USD, 87 output at $10/MTok is 870: the fake's usage.
    assert_eq!(
        rows,
        vec![("degenerate".to_owned(), 1234, 87, Some(3338))],
        "the row stays, with what the provider billed, under its own word"
    );
    let left = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        left["taste_remaining"], 1,
        "the provider billed it; the action is spent"
    );

    // And the next answer that has words in it is an answer, as ever.
    app.ai()
        .set_answer(r#"{"answer":"The Garage.","item_ids":[]}"#);
    let body = ask(&app, &s, inv, "what is at the top level?")
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["answer"], "The Garage.");
}

/// **MUST-RUN mutations (#304).** A 200 whose text is not the JSON the answer schema asked for --
/// prose, here -- is settled exactly the way #293 settles a response nobody could read: the row is
/// KEPT, it counts against the lifetime allowance and the instance's daily cap, and it says
/// `unparsed`. Unlike #293's case the provider did report what it billed, so the row carries its
/// tokens and their cost. It used to say `ok`, which hid the failure from anybody counting them.
/// Mutation A: `ledger::settle_answer` releases the row for an `Unparsed` read -> the rows
/// assertion reads `[]`. Mutation B: it writes `Outcome::Ok` for one -> the word reads "ok", in
/// this test and in the draft's (`a_reply_that_is_not_a_draft_is_kept_counted_and_unparsed`)
/// at once, which is what proves the two handlers settle through the same function.
#[sqlx::test]
async fn a_reply_that_is_not_an_answer_is_kept_counted_and_unparsed(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 3;
    ai.taste_daily_cap = 1;
    ai.price_input = Some(taldro::config::parse_price("2").unwrap());
    ai.price_output = Some(taldro::config::parse_price("10").unwrap());
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Garage").await;
    app.ai().set_answer("Im Keller, neben der Garage.");

    let res = ask(&app, &s, inv, "what is at the top level?").await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    assert!(
        !res.text().contains("Keller"),
        "what the provider wrote is not echoed: {}",
        res.text()
    );
    for table in ["ai_threads", "ai_messages"] {
        let rows: i64 =
            sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
                .fetch_one(&pool)
                .await
                .unwrap();
        assert_eq!(rows, 0, "{table}: prose is not a turn of a conversation");
    }

    let rows: Vec<(String, i32, i32, Option<i64>)> = sqlx::query_as(
        "select outcome, input_tokens, output_tokens, cost_micro_usd from ai_usage where kind = 'ask'",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    // 1234 input at $2/MTok is 2468 micro-USD, 87 output at $10/MTok is 870: the fake's usage.
    assert_eq!(
        rows,
        vec![("unparsed".to_owned(), 1234, 87, Some(3338))],
        "the row stays, with what the provider billed, under the word for what happened"
    );
    let left = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        left["taste_remaining"], 2,
        "the provider billed it; the lifetime action is spent"
    );
    // The daily cap is one, and this call took it.
    app.ai()
        .set_answer(r#"{"answer":"The Garage.","item_ids":[]}"#);
    let res = ask(&app, &s, inv, "what is at the top level?").await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
}

/// **MUST-RUN mutation (#289).** In an inventory small enough that the meaning search returns
/// every item -- staging's smoke inventory had fifteen, and k is twenty -- every item lands in
/// "Items that match the question", and the recency block used to be `- (none)`: the model had no
/// order at all, and every line said the same day. The recency block now lists every recently
/// changed item MOST RECENT FIRST, naming the ones written out above, and the top level lists
/// the roots the same way.
/// Mutation A: `order by updated_at asc` in `retrieve::recent` -> the order assertion fails.
/// Mutation B: `Blocks::new` skips an item an earlier block wrote out (the old rule) -> the
/// recency block reads `- (none)` and the same assertion fails.
#[sqlx::test]
async fn the_recency_block_is_most_recent_first_when_every_item_matched(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = named(&app, &s, inv, "Garage").await;
    under(&app, &s, inv, &garage, "Cordless drill").await;
    named(&app, &s, inv, "Kitchen").await;
    under(&app, &s, inv, &garage, "Ladder").await;
    app.settle_embeddings().await;
    app.ai()
        .set_answer(r#"{"answer":"The ladder, a moment ago.","item_ids":[]}"#);

    ask(&app, &s, inv, "what did I add recently?")
        .await
        .expect(StatusCode::OK);
    let prompt = app.ai().last_prompt().expect("a prompt");
    let block = |heading: &str| -> String {
        prompt
            .split(heading)
            .nth(1)
            .and_then(|rest| rest.split_once("\n<items>\n"))
            .and_then(|(_, rest)| rest.split("\n</items>").next())
            .unwrap_or_else(|| panic!("no block {heading}: {prompt}"))
            .to_owned()
    };
    let matched = block("Items that match the question:");
    for name in ["Garage", "Cordless drill", "Kitchen", "Ladder"] {
        assert!(
            matched.contains(&format!("| {name} |")),
            "the premise: the meaning search returned every item: {prompt}"
        );
    }
    // #304: each line's time comes with its age, worked out by the server from the item's own
    // `updated_at`. "just now" on any healthy run; a minute is allowed for a slow build host.
    for line in matched.lines() {
        assert!(
            line.ends_with("(just now)") || line.ends_with(" min ago)"),
            "{line}"
        );
    }
    assert_eq!(
        block("\nRecently changed, most recent first"),
        "- Ladder (listed above)\n- Kitchen (listed above)\n- Cordless drill (listed above)\n- Garage (listed above)",
        "{prompt}"
    );
    assert_eq!(
        block("\nAt the top level:"),
        "- Garage (listed above)\n- Kitchen (listed above)",
        "{prompt}"
    );
}
