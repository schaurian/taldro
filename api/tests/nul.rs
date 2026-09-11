//! U+0000 in client-supplied text.
//!
//! Postgres cannot store it: a `text` bind carrying one fails at Bind time with SQLSTATE 22021
//! (`invalid byte sequence for encoding "UTF8": 0x00`) and a `jsonb` bind with 22P05
//! (`unsupported Unicode escape sequence`). Both used to surface as a 500 out of ordinary client
//! input, on writes and on reads alike — the Bind message fails before execution, so a `select`
//! is hit as hard as an `insert`. Every path below must answer 422 naming the field instead.
//!
//! A NUL reaches the server as the six characters `\u0000` inside a JSON string, or as `%00` in a
//! path or query, never as a zero byte in the request — which is why the check has to run after
//! deserialisation. `serde_json::json!` re-encodes `\u{0}` to `\u0000` on the wire, so these
//! bodies are byte-for-byte what a client sends.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// Asserts the documented 422: `validation_failed` whose `details` names `field`.
#[track_caller]
fn expect_field(res: &Resp, field: &str) {
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "validation_failed", "body: {}", res.text());
    let named: Vec<String> = res.json()["error"]["details"]
        .as_array()
        .map(|d| {
            d.iter()
                .filter_map(|e| e["field"].as_str().map(str::to_owned))
                .collect()
        })
        .unwrap_or_default();
    assert!(
        named.iter().any(|f| f == field),
        "details named {named:?}, not {field:?}: {}",
        res.text()
    );
}

/// The request Schemathesis reduced to a 500, cut to its essentials: `POST /inventories` with a
/// `name` carrying U+0000. This is the reported defect and the reason for everything below.
#[sqlx::test]
async fn creating_an_inventory_named_with_a_nul_is_a_422(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post("/inventories", &s.token, json!({ "name": "Garage\u{0}" }))
        .await;
    expect_field(&res, "name");
}

/// Every field routed through `Validator::text` or `Validator::long_text`, on each of its routes.
#[sqlx::test]
async fn every_validated_text_field_rejects_a_nul(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    // Inventories: rename as well as create.
    expect_field(
        &app.patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": "Shed\u{0}" }),
        )
        .await,
        "name",
    );

    // Account.
    expect_field(
        &app.patch("/me", &s.token, json!({ "display_name": "Owner\u{0}" }))
            .await,
        "display_name",
    );

    // Token names, on both routes that mint a token.
    expect_field(
        &app.post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse",
                    "token_name": "cli\u{0}" }),
        )
        .await,
        "token_name",
    );
    let code = invite(&app, &s, inv, "editor").await;
    expect_field(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse",
                    "display_name": "A", "token_name": "t\u{0}", "invite_code": code }),
        )
        .await,
        "token_name",
    );
    expect_field(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse",
                    "display_name": "A\u{0}", "invite_code": code }),
        )
        .await,
        "display_name",
    );

    // Items: name and description, on create and on update.
    let items = format!("/inventories/{inv}/items");
    expect_field(
        &app.post(&items, &s.token, json!({ "name": "Box\u{0}" }))
            .await,
        "name",
    );
    expect_field(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "description": "d\u{0}" }),
        )
        .await,
        "description",
    );
    let item = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
    expect_field(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "name": "Box\u{0}" }),
        )
        .await,
        "name",
    );
    expect_field(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "description": "d\u{0}" }),
        )
        .await,
        "description",
    );
}

/// `normalize_email` has its own path and its own error shape. Register reports it as a 422;
/// login deliberately keeps swallowing a malformed address into a 401, and must not start
/// telling an unauthenticated caller which addresses are well-formed.
#[sqlx::test]
async fn the_email_path_rejects_a_nul_without_changing_login(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let code = invite(&app, &s, s.inventory_id, "editor").await;
    expect_field(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a\u{0}@example.com", "password": "correct horse",
                    "display_name": "A", "invite_code": code }),
        )
        .await,
        "email",
    );

    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": "owner\u{0}@example.com", "password": "correct horse",
                    "token_name": "cli" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "body: {}", res.text());
    assert_eq!(res.code(), "invalid_credentials");
}

/// The invite code: a body field on `register`, and a path parameter on the two public invite
/// routes. axum percent-decodes `%00` into a real U+0000, and neither `trim` nor `to_uppercase`
/// removes it, so the unvalidated code reached `where code = $1`.
#[sqlx::test]
async fn the_invite_code_rejects_a_nul_in_the_body_and_in_the_path(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    expect_field(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse",
                    "display_name": "A", "invite_code": "ABCD\u{0}EFGH" }),
        )
        .await,
        "invite_code",
    );
    expect_field(
        &app.req("GET", "/api/v1/invites/ABCD%00EFGH", None, None)
            .await,
        "code",
    );
    expect_field(
        &app.req(
            "POST",
            "/api/v1/invites/ABCD%00EFGH/accept",
            Some(&s.token),
            None,
        )
        .await,
        "code",
    );
}

/// The lookup tag, on both lookup routes. The column looks protected because every *write* to
/// `item_tags.tag` goes through `validate_tags`, which already rejects control characters — but
/// these two routes bind an unvalidated path parameter against the same column, and the bind
/// fails before the comparison happens.
#[sqlx::test]
async fn the_lookup_tag_rejects_a_nul(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    expect_field(
        &app.get(&format!("/inventories/{inv}/lookup/ab%00cd"), &s.token)
            .await,
        "tag",
    );
    expect_field(&app.get("/lookup/ab%00cd", &s.token).await, "tag");
}

/// The search term reaches `name ilike $4`; `escape_like` escapes `\ % _` and nothing else.
#[sqlx::test]
async fn the_item_search_term_rejects_a_nul(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    expect_field(
        &app.get(&format!("/inventories/{inv}/items?q=a%00b"), &s.token)
            .await,
        "q",
    );
}

/// `properties` is the one `jsonb` column, and it fails with a different Postgres error (22P05)
/// than every `text` column (22021). The key is as dangerous as the value, and `validate_properties`
/// skips to the next entry after a bad key — so the key needs its own check, not one bolted onto
/// the value branch.
#[sqlx::test]
async fn item_properties_reject_a_nul_in_a_key_or_a_value(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let items = format!("/inventories/{inv}/items");

    expect_field(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "properties": { "col\u{0}our": "red" } }),
        )
        .await,
        "properties.col\u{0}our",
    );
    expect_field(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "properties": { "colour": "re\u{0}d" } }),
        )
        .await,
        "properties.colour",
    );

    // And on the update path, which routes through the same validator.
    let item = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
    expect_field(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "properties": { "colour": "re\u{0}d" } }),
        )
        .await,
        "properties.colour",
    );
    expect_field(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "properties": { "col\u{0}our": "red" } }),
        )
        .await,
        "properties.col\u{0}our",
    );
}

/// The nested JSONB cases the defect report asks about: a NUL in an object key, in a string
/// value and inside an array element, each below the top level of `properties`.
///
/// None of them can reach the database, and not because of the NUL check: `properties` is typed
/// `BTreeMap<String, String>`, a flat map of strings, exactly as spec section 9 specifies ("A flat
/// JSON object of string keys to string values"). Anything nested fails to deserialise and is the
/// documented 400 `bad_request`, before any validator runs. This test is the standing proof of
/// that, and the alarm that would fire if `properties` were ever widened to free-form JSON — at
/// which point the two scalar checks in `validate_properties` must become a recursive walk,
/// because `jsonb` rejects `\u0000` in a key or a string at any depth.
#[sqlx::test]
async fn nested_properties_carrying_a_nul_cannot_reach_the_database(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let items = format!("/inventories/{}/items", s.inventory_id);
    let nested = [
        // A NUL in an object key at depth 2.
        json!({ "dims": { "wid\u{0}th": "4" } }),
        // A NUL in a string value at depth 3.
        json!({ "dims": { "inner": { "width": "4\u{0}" } } }),
        // A NUL inside an array element at depth 2.
        json!({ "dims": ["4", "wid\u{0}th"] }),
    ];
    for properties in nested {
        let res = app
            .post(
                &items,
                &s.token,
                json!({ "name": "Box", "properties": properties }),
            )
            .await;
        assert_eq!(
            res.status,
            StatusCode::BAD_REQUEST,
            "properties {properties}: {}",
            res.text()
        );
        assert_eq!(res.code(), "bad_request", "properties {properties}");
    }
}

/// Tags were already safe — `validate_tags` rejects every control character because spec section 9
/// says a tag has none. Locked down so the rule cannot be relaxed into a 500.
#[sqlx::test]
async fn item_tags_reject_a_nul(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let items = format!("/inventories/{}/items", s.inventory_id);
    expect_field(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "tags": ["sh\u{0}elf"] }),
        )
        .await,
        "tags[0]",
    );
}

/// The two client strings that carry a NUL harmlessly, because neither is ever bound: a password
/// is only ever seen as an Argon2 hash (ASCII), and an image's `mime` is advisory — the server
/// stores the type it sniffs from the bytes. Both stay accepted; a NUL check on either would be
/// a behaviour change with no defect behind it.
#[sqlx::test]
async fn passwords_and_advisory_mime_types_still_accept_a_nul(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "correct horse", "new_password": "nul\u{0}inside" }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);

    app.post(
        &format!("/inventories/{}/items", s.inventory_id),
        &s.token,
        json!({ "name": "Box", "image": { "base64": png_base64(), "mime": "image/p\u{0}ng" } }),
    )
    .await
    .expect(StatusCode::CREATED);
}
