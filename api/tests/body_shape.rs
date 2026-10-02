//! A request body has to be a JSON object.
//!
//! serde's derived `Deserialize` for a struct also accepts a JSON *array*: it implements
//! `visit_seq` beside `visit_map` and fills the fields positionally. Every DTO in this API was
//! therefore reachable as an array, and two different things went wrong depending on the DTO:
//!
//!   * where every field defaults -- `UpdateItem`, all of whose fields are a `Patch<T>` with
//!     `#[serde(default)]` -- `[]` deserialised to a struct of `Patch::Absent`, so `PATCH` answered
//!     200 to a body the schema calls illegal. That is the case the CI fuzz job found: "API
//!     accepted schema-violating request -- violates `type` (was object, became array)".
//!   * where a field is required, the array *filled it*: `["Renamed"]` renamed an inventory and
//!     `["owner@example.com", "correct horse", "tok"]` was a complete `LoginRequest`.
//!
//! `AppJson` now refuses a top-level non-object with 400 `bad_request` -- the same code this
//! repository already gives a body it cannot build the DTO from, a missing `name` on
//! `POST /items` included -- before the DTO is ever deserialised.
//!
//! Two 400s therefore leave this extractor and the message is what tells them apart: the guard
//! says `must be a JSON object`, while a body that is not valid JSON at all keeps axum's syntax
//! error, which names the line and column the parse broke at. Every test below asserts the
//! message, never only the status, because the status alone cannot tell the two apart.

use crate::common;

use axum::body::Body;
use common::*;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::error::MUST_BE_AN_OBJECT;
use tower::ServiceExt;

/// Every JSON type that is not an object. `[]` is the one the fuzz job found; `[1]` is the same
/// array with something in it, and the rest are the same rule -- one class of body, one answer, so
/// the whole class is held here.
fn not_objects() -> Vec<Value> {
    vec![
        json!([]),
        json!([1]),
        json!("x"),
        json!(123),
        json!(null),
        json!(true),
    ]
}

/// The documented answer to a body that is not an object: 400 `bad_request` whose message is the
/// guard's, not the syntax error's.
#[track_caller]
fn expect_not_an_object(res: &Resp) {
    assert_eq!(res.status, StatusCode::BAD_REQUEST, "body: {}", res.text());
    assert_eq!(res.code(), "bad_request", "body: {}", res.text());
    assert_eq!(
        res.json()["error"]["message"],
        MUST_BE_AN_OBJECT,
        "the guard's message, not another 400's: {}",
        res.text()
    );
}

/// A 400 that is *not* this guard's: same status, and the message says something else. What keeps
/// the guard from quietly swallowing the syntax error beside it.
#[track_caller]
fn expect_some_other_bad_request(res: &Resp) {
    assert_eq!(res.status, StatusCode::BAD_REQUEST, "body: {}", res.text());
    assert_eq!(res.code(), "bad_request", "body: {}", res.text());
    assert_ne!(
        res.json()["error"]["message"],
        MUST_BE_AN_OBJECT,
        "this body is not an object's worth of wrong: {}",
        res.text()
    );
}

#[sqlx::test]
async fn a_non_object_body_is_refused_on_every_route_that_takes_one(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = create_item(&app, &s, inv, json!({ "name": "Drill" })).await;
    let member = s.user_id;

    // Every body the schema types as an object, on every method that takes one.
    let routes: Vec<(&str, String)> = vec![
        ("PATCH", format!("/inventories/{inv}/items/{item}")),
        ("POST", format!("/inventories/{inv}/items")),
        ("PATCH", format!("/inventories/{inv}")),
        ("POST", "/inventories".to_owned()),
        ("PATCH", "/me".to_owned()),
        ("POST", "/me/password".to_owned()),
        ("DELETE", "/me".to_owned()),
        ("PATCH", format!("/inventories/{inv}/members/{member}")),
        ("POST", format!("/inventories/{inv}/invites")),
        ("POST", "/me/email".to_owned()),
        ("POST", "/me/tokens".to_owned()),
        ("POST", format!("/inventories/{inv}/ai/draft")),
    ];
    for (method, path) in &routes {
        for body in not_objects() {
            let res = app
                .req(
                    method,
                    &format!("/api/v1{path}"),
                    Some(&s.token),
                    Some(body.clone()),
                )
                .await;
            assert_eq!(
                res.status,
                StatusCode::BAD_REQUEST,
                "{method} {path} with {body}: {}",
                res.text()
            );
            expect_not_an_object(&res);
        }
    }

    // The anonymous routes too: nothing here depends on a credential.
    for path in [
        "/auth/register",
        "/auth/login",
        "/auth/forgot",
        "/auth/reset",
        "/auth/verify",
    ] {
        for body in not_objects() {
            let res = app
                .req("POST", &format!("/api/v1{path}"), None, Some(body.clone()))
                .await;
            assert_eq!(
                res.status,
                StatusCode::BAD_REQUEST,
                "POST {path} with {body}: {}",
                res.text()
            );
            expect_not_an_object(&res);
        }
    }
}

/// The bug as the fuzz job reported it, kept on its own so a failure names it: an empty array to
/// `PATCH` an item was a 200 that changed nothing, where the schema says the body is an object.
#[sqlx::test]
async fn an_empty_array_is_not_an_empty_patch(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = create_item(&app, &s, inv, json!({ "name": "Drill" })).await;

    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{item}"),
            &s.token,
            json!([]),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::BAD_REQUEST,
        "an empty array is not an empty patch: {}",
        res.text()
    );
    expect_not_an_object(&res);

    // And the object form of the same request is untouched: an empty patch is still a 200 that
    // leaves the item alone, so the guard refuses the shape and not the emptiness.
    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{item}"),
            &s.token,
            json!({}),
        )
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["name"], "Drill");
}

/// The half of the bug the fuzzer could not see, because it needs a *successful* request to show
/// it: on a DTO with required fields the array did not merely parse, it filled the fields in
/// declaration order. Each of these was a 2xx before the guard.
#[sqlx::test]
async fn an_array_cannot_fill_fields_positionally(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    // `InventoryWrite { name, .. }`: one string was enough to rename an inventory.
    let res = app
        .patch(&format!("/inventories/{inv}"), &s.token, json!(["Renamed"]))
        .await;
    expect_not_an_object(&res);
    let after = app
        .get(&format!("/inventories/{inv}"), &s.token)
        .await
        .expect(StatusCode::OK);
    assert_eq!(
        after.json()["name"],
        "Home",
        "the array must not have renamed it"
    );

    // `UpdateMeRequest { display_name }`: likewise.
    let res = app.patch("/me", &s.token, json!(["Hacked"])).await;
    expect_not_an_object(&res);
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK);
    assert_eq!(
        me.json()["display_name"],
        "Owner",
        "the array must not have renamed the user"
    );

    // `LoginRequest { email, password, token_name }`: three strings were a complete credential, so
    // this is the one that mattered most -- an array body reached the success path of login.
    let res = app
        .req(
            "POST",
            "/api/v1/auth/login",
            None,
            Some(json!(["owner@example.com", "correct horse", "by array"])),
        )
        .await;
    expect_not_an_object(&res);
    assert!(res.json()["token"].is_null(), "no token: {}", res.text());

    // The object form of that same login still works, so the guard costs the real client nothing.
    let res = app
        .req(
            "POST",
            "/api/v1/auth/login",
            None,
            Some(json!({
                "email": "owner@example.com",
                "password": "correct horse",
                "token_name": "by object"
            })),
        )
        .await
        .expect(StatusCode::OK);
    assert!(res.json()["token"].is_string(), "body: {}", res.text());
}

/// The guard only claims a body it can parse. Anything serde_json cannot read keeps axum's syntax
/// error, which names the line and column -- "must be a JSON object" would be a worse thing to say
/// about `{not json`. Both are 400, so this asserts the *message*: that is the only thing that
/// distinguishes them, and without it the guard could swallow the syntax error unnoticed.
#[sqlx::test]
async fn a_body_that_is_not_valid_json_keeps_the_syntax_error(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;

    for body in ["[1,", "\"unterminated", "{not json", "", "[] []"] {
        let req = Request::post("/api/v1/inventories")
            .header("authorization", format!("Bearer {}", s.token))
            .header("content-type", "application/json")
            .body(Body::from(body))
            .unwrap();
        let res = app.router.clone().oneshot(req).await.unwrap();
        let status = res.status();
        let headers = res.headers().clone();
        let bytes = res.into_body().collect().await.unwrap().to_bytes();
        let res = Resp {
            status,
            headers,
            body: bytes,
        };
        assert_eq!(
            res.status,
            StatusCode::BAD_REQUEST,
            "{body:?}: {}",
            res.text()
        );
        expect_some_other_bad_request(&res);
    }
}

/// Valid JSON of a wrong type *inside* an object is unchanged: that is a body the DTO could not be
/// built from, and it keeps its own message. The guard is about the top level only.
#[sqlx::test]
async fn a_wrongly_typed_field_inside_an_object_is_unchanged(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let item = create_item(&app, &s, inv, json!({ "name": "Drill" })).await;

    let res = app
        .patch(
            &format!("/inventories/{inv}/items/{item}"),
            &s.token,
            json!({ "quantity": "not a number" }),
        )
        .await;
    expect_some_other_bad_request(&res);
}
