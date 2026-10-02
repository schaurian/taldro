//! `POST /inventories/{inv}/ai/find`: the published contract, and who reaches it.
//!
//! Written for PR F1, when the route answered `501` and both client lanes were being built
//! against exactly these types. PR F2 landed the handler, so the three tests that expected the
//! `501` now expect the real answer -- what this file holds to is unchanged: the handler is
//! reached only behind a bearer, inside a membership, and never at the item limit's expense.
//! PR F5 took the `501` out of the document once both client lanes had merged; the document
//! test below asserts it is gone.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::config::Config;
use uuid::Uuid;

fn body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/ai/find")
}

/// The window is closed: the handler answers, and `not_implemented` is no longer reachable on
/// this route. Asserted on the ANSWER here; the document's side is
/// `the_document_publishes_the_find_route_and_its_answer`.
/// Mutation: put `Err(AppError::NotImplemented)` back at the top of the handler -> the status
/// assertion fails (501 != 200).
#[sqlx::test]
async fn the_501_window_is_closed_and_the_route_answers(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let answer = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(answer["draft"].is_object(), "{answer}");
    assert!(answer["candidates"].is_array(), "{answer}");
    assert_eq!(answer["sure"], json!(false));
    // `Config::for_tests` has embeddings off, so this server answers from words.
    assert_eq!(answer["matched"], json!("words"));
}

/// The handler is behind the bearer, not in front of it: an anonymous caller learns nothing
/// from this route, including whether the inventory in the path exists.
/// Mutation: take `CurrentUser` instead of `Member<Viewer>` -> the non-member below reaches the
/// handler; this test still passes, which is why both assertions are needed and why they are
/// separate tests.
#[sqlx::test]
async fn an_anonymous_caller_is_refused_before_the_handler(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let res = app
        .req(
            "POST",
            &format!("/api/v1{}", path(s.inventory_id)),
            None,
            Some(body()),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
}

/// A member of nothing gets the 404 every inventory route gives: the extractor runs first, and
/// this route must not become the way to learn which inventories exist.
/// Mutation (MUST-RUN): take `CurrentUser` instead of `Member<Viewer>` -> this reaches the
/// handler and the assertion fails.
#[sqlx::test]
async fn a_caller_who_is_not_a_member_is_told_nothing(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let owner = bootstrap(&app).await;
    let stranger = direct_member(&pool, owner.inventory_id, "stranger@example.com", "viewer").await;
    let elsewhere = create_inventory(&app, &owner, "Shed").await;
    let res = app.post(&path(elsewhere), &stranger.token, body()).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    assert_eq!(res.code(), "not_found");
}

/// `Member<Viewer>`, as `ai/ask` is and unlike `ai/draft`: finding what you already own is
/// reading. A viewer reaches the handler rather than a 403.
/// Mutation: `Member<Editor>` -> this answers 403 and the assertion fails.
#[sqlx::test]
async fn a_viewer_reaches_the_route(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    app.post(&path(owner.inventory_id), &viewer.token, body())
        .await
        .expect(StatusCode::OK);
}

/// THE rule the route's class in `plan::guard::ROUTES` exists for, held from the contract on:
/// an inventory at its item limit can still be searched by photograph.
///
/// A find saves nothing, and somebody at their limit is exactly the person who most needs to see
/// what they already own before buying a second one; the refusal belongs where the CREATE is,
/// which is why `ai/draft` carries `plan_items_exceeded` and this route does not. The guard runs
/// in `Member`, BEFORE the handler, so this held from the contract on -- and an `ai/find` absent
/// from the table would default to `Class::Create` and answer 403 here.
/// Mutation (MF8): `Class::Exit` -> `Class::Create` in `plan::guard::ROUTES` -> this fails with
/// 403 plan_items_exceeded where the 200 is expected. `find_refusals.rs` holds the same rule
/// against the real handler with embeddings on; this one is its twin on the word path.
#[sqlx::test]
async fn a_full_inventory_can_still_be_searched_by_photograph(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.free_items = 1;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    sqlx::query(
        "insert into items (id, inventory_id, name) values (gen_random_uuid(), $1, 'Kerzen')",
    )
    .bind(s.inventory_id)
    .execute(&pool)
    .await
    .unwrap();

    // The limit is real: a second item is refused.
    let res = app
        .post(
            &format!("/inventories/{}/items", s.inventory_id),
            &s.token,
            json!({ "name": "Bohrmaschine" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        json!("plan_items_exceeded")
    );

    // And the find answers.
    app.post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK);
}

/// The document is what the clients generate from. Asserted here rather than by reading the
/// committed file, because `mise run api:openapi` writes that file from these very annotations
/// and a test that read it would only be testing the generator.
#[sqlx::test]
async fn the_document_publishes_the_find_route_and_its_answer(pool: PgPool) {
    let app = App::with_ai(pool);
    let doc: Value = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();

    let route = &doc["paths"]["/api/v1/inventories/{inv}/ai/find"]["post"];
    assert!(route.is_object(), "the route is not in the document");
    for status in [
        "200", "400", "401", "403", "404", "413", "415", "429", "502", "503",
    ] {
        assert!(
            route["responses"][status].is_object(),
            "no {status} documented"
        );
    }
    // The contract window is closed and the document says so: a 501 beside `ai.find: true` is
    // the drift `ask_is_true_where_its_route_answers` exists to catch.
    assert!(
        route["responses"]["501"].is_null(),
        "the find route still documents a 501"
    );

    let answer = &doc["components"]["schemas"]["FindAnswer"]["properties"];
    for field in ["draft", "candidates", "sure", "matched"] {
        assert!(answer[field].is_object(), "FindAnswer has no {field}");
    }

    // The candidate IS an item row. utoipa writes a `#[serde(flatten)]` as an `allOf` -- the same
    // way it writes `SearchHit` -- so what a client generates from is `ItemDto` PLUS three
    // fields, and the assertion has to be about the composition rather than about a flat
    // property list that utoipa never produces.
    let candidate = &doc["components"]["schemas"]["FindCandidate"];
    let parts = candidate["allOf"]
        .as_array()
        .expect("FindCandidate is an allOf");
    assert_eq!(parts[0]["$ref"], json!("#/components/schemas/ItemDto"));
    for field in ["path", "score"] {
        assert!(
            parts[1]["properties"][field].is_object(),
            "FindCandidate has no {field}"
        );
    }
    // And the item half really does carry the fields both clients draw a row from.
    let item = &doc["components"]["schemas"]["ItemDto"]["properties"];
    for field in ["id", "name", "number", "image"] {
        assert!(item[field].is_object(), "ItemDto has no {field}");
    }

    assert_eq!(
        doc["components"]["schemas"]["AiInfo"]["properties"]["find"]["type"],
        json!("boolean")
    );
    // `matched` is the two words a client branches on, and nothing else.
    assert_eq!(
        doc["components"]["schemas"]["FindMatch"]["enum"],
        json!(["meaning", "words"])
    );
}

/// A find's deadline is longer than the default: its budget holds the photograph's upload, the
/// provider call (25 s by default) and the search, and at the default 30 s a slow find answered 408
/// after its action was spent. Still under the UI proxy's 45 s, so the API writes the answer.
/// Mutation: drop the find arm from `deadline_for` -> the first assertion fails (30s == 30s).
#[test]
fn a_find_gets_a_longer_deadline_than_the_default() {
    use http::Method;
    use std::time::Duration;
    let configured = taldro::config::REQUEST_TIMEOUT;
    let inv = uuid::Uuid::now_v7();
    let find = format!("/api/v1/inventories/{inv}/ai/find");

    let deadline = taldro::deadline_for(
        &Method::POST,
        &find,
        configured,
        taldro::config::DEFAULT_AI_TIMEOUT,
    );
    assert!(deadline > configured, "{deadline:?}");
    assert_eq!(deadline, Duration::from_secs(40));
    assert!(
        deadline < Duration::from_secs(45),
        "the UI proxy's upstream timeout must stay the outer one"
    );

    // Only that route, and only a POST to it.
    assert_eq!(
        taldro::deadline_for(
            &Method::GET,
            &find,
            configured,
            taldro::config::DEFAULT_AI_TIMEOUT
        ),
        configured
    );
    for other in [
        format!("/api/v1/inventories/{inv}/ai/draft"),
        format!("/api/v1/inventories/{inv}/ai/find/x"),
        format!("/api/v1/inventories/{inv}/x/ai/find"),
        "/api/v1/inventories//ai/find".to_owned(),
    ] {
        assert_eq!(
            taldro::deadline_for(
                &Method::POST,
                &other,
                configured,
                taldro::config::DEFAULT_AI_TIMEOUT
            ),
            configured,
            "{other}"
        );
    }
}
