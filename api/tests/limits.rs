//! Spec section 10's validation limits, checked where they have to agree: the number
//! `api/openapi.json` promises and the value the API accepts or refuses.
//!
//! Every probe reads its bound out of the document and then drives the API at exactly that
//! bound, so this file holds no second copy of any limit. A schema that overstates one fails on
//! the value the document says is legal and the API rejects; one that understates it fails on the
//! value the document says is illegal and the API takes. Before the limits landed the document
//! carried no `maxLength`, `maximum`, `maxItems` or `maxProperties` at all and every one of these
//! tests fails at its first `limit()` call.
//!
//! Where two schemas state the same limit as two literals, both are driven, through the
//! operation that reads each: `CreateItem` through `POST .../items` and `UpdateItem` through
//! `PATCH .../items/{id}`, and `RegisterRequest`'s password, token-name and display-name bounds
//! beside the `ChangePasswordRequest`, `LoginRequest` and `UpdateMeRequest` copies. Probing one
//! of a pair would read like coverage and leave the other free to drift.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

/// The number at `pointer`, or a panic naming the keyword the document is missing.
#[track_caller]
fn limit(doc: &Value, pointer: &str) -> i64 {
    doc.pointer(pointer)
        .and_then(Value::as_i64)
        .unwrap_or_else(|| panic!("the document has no number at {pointer}"))
}

async fn document(app: &App) -> Value {
    app.req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json()
}

/// The two schemas an item body is read through, and the operation that reads each.
///
/// `UpdateItem` is not `CreateItem`: it repeats every one of these bounds as a literal of its
/// own (`api/src/items/model.rs`), so a probe that drove only `POST` would leave half of the
/// item limits unchecked while reading like it covered them.
const ITEM_SCHEMAS: [(&str, bool); 2] = [("CreateItem", false), ("UpdateItem", true)];

/// An inventory to probe `schema` in, and the item `PATCH` is driven against when it patches.
///
/// Each pass gets an inventory of its own because tags are unique per inventory: the `PATCH`
/// pass reuses the tag names the `POST` pass stored, and sharing an inventory would make those
/// a 409 rather than the success under test.
async fn scope(app: &App, s: &Session, schema: &str, patching: bool) -> (String, Option<Uuid>) {
    let inv = create_inventory(app, s, schema).await;
    let items = format!("/inventories/{inv}/items");
    let target = match patching {
        true => Some(create_item(app, s, inv, json!({ "name": "target" })).await),
        false => None,
    };
    (items, target)
}

#[sqlx::test]
async fn the_item_text_and_number_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;

    for (schema, patching) in ITEM_SCHEMAS {
        let (items, target) = scope(&app, &s, schema, patching).await;
        let p = format!("/components/schemas/{schema}/properties");
        // Every probe body below carries a valid `name` beside the field under test: a create
        // requires one and a patch simply rewrites it, so one body drives both operations.
        let send = async |body: Value| match target {
            Some(id) => app.patch(&format!("{items}/{id}"), &s.token, body).await,
            None => app.post(&items, &s.token, body).await,
        };
        let ok = match patching {
            true => StatusCode::OK,
            false => StatusCode::CREATED,
        };

        let name_min = limit(&doc, &format!("{p}/name/minLength"));
        let name_max = limit(&doc, &format!("{p}/name/maxLength"));
        assert!(name_min >= 1, "{schema}: a stored name cannot be empty");
        send(json!({ "name": "n".repeat(name_max as usize) }))
            .await
            .expect(ok);
        send(json!({ "name": "n".repeat(name_max as usize + 1) }))
            .await
            .expect_invalid("name");
        send(json!({ "name": "n".repeat(name_min as usize - 1) }))
            .await
            .expect_invalid("name");

        let description_max = limit(&doc, &format!("{p}/description/maxLength"));
        send(json!({ "name": "d", "description": "x".repeat(description_max as usize) }))
            .await
            .expect(ok);
        send(json!({ "name": "d", "description": "x".repeat(description_max as usize + 1) }))
            .await
            .expect_invalid("description");

        let quantity_min = limit(&doc, &format!("{p}/quantity/minimum"));
        let quantity_max = limit(&doc, &format!("{p}/quantity/maximum"));
        for good in [quantity_min, quantity_max] {
            send(json!({ "name": "q", "quantity": good }))
                .await
                .expect(ok);
        }
        for bad in [quantity_min - 1, quantity_max + 1] {
            send(json!({ "name": "q", "quantity": bad }))
                .await
                .expect_invalid("quantity");
        }

        // A custom item number is short text. Numbers are unique per inventory, so only one probe
        // here is expected to succeed; a repeat on the same item is a no-op.
        let number_min = limit(&doc, &format!("{p}/number/minLength"));
        let number_max = limit(&doc, &format!("{p}/number/maxLength"));
        assert!(number_min >= 1, "{schema}: a stored number cannot be empty");
        send(json!({ "name": "n", "number": "9".repeat(number_max as usize) }))
            .await
            .expect(ok);
        for bad in [
            "8".repeat(number_max as usize + 1),
            "8".repeat(number_min as usize - 1),
        ] {
            send(json!({ "name": "n", "number": bad }))
                .await
                .expect_invalid("number");
        }
    }
}

/// `next_number`'s bounds, on both operations that write an `InventoryWrite`.
#[sqlx::test]
async fn the_inventory_counter_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;
    let pointer = "/components/schemas/InventoryWrite/properties/next_number";
    let min = limit(&doc, &format!("{pointer}/minimum"));
    let max = limit(&doc, &format!("{pointer}/maximum"));
    let patch = format!("/inventories/{}", s.inventory_id);

    for good in [min, max] {
        let body = json!({ "name": "Home", "next_number": good });
        app.post("/inventories", &s.token, body.clone())
            .await
            .expect(StatusCode::CREATED);
        app.patch(&patch, &s.token, body)
            .await
            .expect(StatusCode::OK);
    }
    for bad in [min - 1, max + 1] {
        let body = json!({ "name": "Home", "next_number": bad });
        app.post("/inventories", &s.token, body.clone())
            .await
            .expect_invalid("next_number");
        app.patch(&patch, &s.token, body)
            .await
            .expect_invalid("next_number");
    }
}

#[sqlx::test]
async fn the_tag_and_property_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;

    for (schema, patching) in ITEM_SCHEMAS {
        let (items, target) = scope(&app, &s, schema, patching).await;
        let p = format!("/components/schemas/{schema}/properties");
        let send = async |body: Value| match target {
            Some(id) => app.patch(&format!("{items}/{id}"), &s.token, body).await,
            None => app.post(&items, &s.token, body).await,
        };
        let ok = match patching {
            true => StatusCode::OK,
            false => StatusCode::CREATED,
        };

        // Tags are unique per inventory across every item, so each probe that is expected to
        // succeed uses tags of its own; two probes sharing one would be a 409 rather than the
        // success under test. A patch replaces the set wholesale, which releases the previous
        // probe's names again.
        let tags_max = limit(&doc, &format!("{p}/tags/maxItems"));
        let many: Vec<String> = (0..tags_max).map(|i| format!("count-{i}")).collect();
        send(json!({ "name": "t", "tags": many })).await.expect(ok);
        let too_many: Vec<String> = (0..=tags_max).map(|i| format!("over-{i}")).collect();
        send(json!({ "name": "t", "tags": too_many }))
            .await
            .expect_invalid("tags");

        let tag_min = limit(&doc, &format!("{p}/tags/items/minLength"));
        let tag_max = limit(&doc, &format!("{p}/tags/items/maxLength"));
        assert!(tag_min >= 1, "{schema}: a stored tag cannot be empty");
        send(json!({ "name": "t", "tags": ["g".repeat(tag_max as usize)] }))
            .await
            .expect(ok);
        for bad in [
            "g".repeat(tag_max as usize + 1),
            "g".repeat(tag_min as usize - 1),
        ] {
            send(json!({ "name": "t", "tags": [bad] }))
                .await
                .expect_invalid("tags[0]");
        }

        let keys_max = limit(&doc, &format!("{p}/properties/maxProperties"));
        let props = |n: i64| -> Value {
            json!(
                (0..n)
                    .map(|i| (format!("k{i}"), json!("v")))
                    .collect::<serde_json::Map<String, Value>>()
            )
        };
        send(json!({ "name": "p", "properties": props(keys_max) }))
            .await
            .expect(ok);
        send(json!({ "name": "p", "properties": props(keys_max + 1) }))
            .await
            .expect_invalid("properties");

        let key_min = limit(&doc, &format!("{p}/properties/propertyNames/minLength"));
        let key_max = limit(&doc, &format!("{p}/properties/propertyNames/maxLength"));
        let value_max = limit(
            &doc,
            &format!("{p}/properties/additionalProperties/maxLength"),
        );
        assert!(
            key_min >= 1,
            "{schema}: a stored property key cannot be empty"
        );
        send(json!({ "name": "p", "properties": {
            "k".repeat(key_max as usize): "v".repeat(value_max as usize) } }))
        .await
        .expect(ok);
        // The 422 names the key it is about, so each of these asserts on a different field.
        let long_key = "k".repeat(key_max as usize + 1);
        send(json!({ "name": "p", "properties": { long_key.clone(): "v" } }))
            .await
            .expect_invalid(&format!("properties.{long_key}"));
        send(json!({ "name": "p", "properties": { "": "v" } }))
            .await
            .expect_invalid("properties.");
        send(json!({ "name": "p", "properties": { "big": "v".repeat(value_max as usize + 1) } }))
            .await
            .expect_invalid("properties.big");
    }
}

#[sqlx::test]
async fn the_account_and_inventory_name_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;

    for (pointer, path, field) in [
        (
            "/components/schemas/UpdateMeRequest/properties/display_name",
            "/me".to_owned(),
            "display_name",
        ),
        (
            "/components/schemas/InventoryWrite/properties/name",
            "/inventories".to_owned(),
            "name",
        ),
    ] {
        let min = limit(&doc, &format!("{pointer}/minLength"));
        let max = limit(&doc, &format!("{pointer}/maxLength"));
        assert!(min >= 1, "{field} cannot be empty");
        let send = async |value: String| match field {
            "display_name" => app.patch(&path, &s.token, json!({ field: value })).await,
            _ => app.post(&path, &s.token, json!({ field: value })).await,
        };
        assert!(
            send("a".repeat(max as usize)).await.status.is_success(),
            "{field}: the document's maxLength is past what the API takes"
        );
        send("a".repeat(max as usize + 1))
            .await
            .expect_invalid(field);
        send("a".repeat(min as usize - 1))
            .await
            .expect_invalid(field);
    }

    // A token name is bounded on the login body, where a valid one is a 200 and an over-long one
    // is refused before any password is verified.
    let pointer = "/components/schemas/LoginRequest/properties/token_name";
    let max = limit(&doc, &format!("{pointer}/maxLength"));
    let min = limit(&doc, &format!("{pointer}/minLength"));
    let login = async |name: String| {
        app.post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": name }),
        )
        .await
    };
    login("t".repeat(max as usize)).await.expect(StatusCode::OK);
    login("t".repeat(max as usize + 1))
        .await
        .expect_invalid("token_name");
    login("t".repeat(min as usize - 1))
        .await
        .expect_invalid("token_name");
}

#[sqlx::test]
async fn the_registration_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;

    // `RegisterRequest` writes the password, token-name and display-name bounds again rather
    // than sharing the copies `ChangePasswordRequest`, `LoginRequest` and `UpdateMeRequest`
    // carry, so the route that reads them is driven at each one too. The invite has no
    // `max_uses`, so every registration below may redeem the same code.
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    for field in ["password", "token_name", "display_name"] {
        let pointer = format!("/components/schemas/RegisterRequest/properties/{field}");
        let min = limit(&doc, &format!("{pointer}/minLength"));
        let max = limit(&doc, &format!("{pointer}/maxLength"));
        assert!(min >= 1, "{field} cannot be empty");
        // One address per field: the two refusals are 422s raised before any row is written, so
        // the address is still free for the registration that has to succeed.
        let register = async |value: String| {
            let mut body = json!({
                "email": format!("{field}@example.com"),
                "password": "correct horse",
                "display_name": "Probe",
                "token_name": "probe",
                "invite_code": code,
            });
            body[field] = json!(value);
            app.post_anon("/auth/register", body).await
        };
        register("v".repeat(max as usize + 1))
            .await
            .expect_invalid(field);
        register("v".repeat(min as usize - 1))
            .await
            .expect_invalid(field);
        register("v".repeat(max as usize))
            .await
            .expect(StatusCode::CREATED);
    }
}

#[sqlx::test]
async fn the_password_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;
    let pointer = "/components/schemas/ChangePasswordRequest/properties/new_password";
    let min = limit(&doc, &format!("{pointer}/minLength"));
    let max = limit(&doc, &format!("{pointer}/maxLength"));

    // Validation runs before the current password is verified, so the two refusals cost no hash
    // and need no correct credential.
    for bad in ["p".repeat(min as usize - 1), "p".repeat(max as usize + 1)] {
        app.post(
            "/me/password",
            &s.token,
            json!({ "current_password": "wrong", "new_password": bad }),
        )
        .await
        .expect_invalid("new_password");
    }
    // The two ends of the range are accepted, each becoming the password the next change quotes.
    let shortest = "p".repeat(min as usize);
    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": "correct horse", "new_password": shortest }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    app.post(
        "/me/password",
        &s.token,
        json!({ "current_password": shortest, "new_password": "p".repeat(max as usize) }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
}

#[sqlx::test]
async fn the_email_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;
    let pointer = "/components/schemas/RegisterRequest/properties/email";
    let min = limit(&doc, &format!("{pointer}/minLength"));
    let max = limit(&doc, &format!("{pointer}/maxLength"));

    // The low bound is the one limit no request can isolate: a three-character address breaks the
    // shape rule too, so its 422 would say nothing about the length. It is checked against the
    // constant `normalize_email` reads instead.
    assert_eq!(min as usize, taldro::validate::EMAIL_MIN);
    assert_eq!(max as usize, taldro::validate::EMAIL_MAX);

    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    let domain = "@example.com";
    let local = "a".repeat(max as usize - domain.len());
    let register = async |email: String| {
        app.post_anon(
            "/auth/register",
            json!({
                "email": email,
                "password": "correct horse",
                "display_name": "Long",
                "invite_code": code,
            }),
        )
        .await
    };
    register(format!("{local}{domain}"))
        .await
        .expect(StatusCode::CREATED);
    register(format!("a{local}{domain}"))
        .await
        .expect_invalid("email");
}

#[sqlx::test]
async fn the_invite_and_list_limits_are_the_ones_the_api_enforces(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;
    let invites = format!("/inventories/{}/invites", s.inventory_id);

    for field in ["expires_in_hours", "max_uses"] {
        let pointer = format!("/components/schemas/InviteWrite/properties/{field}");
        let min = limit(&doc, &format!("{pointer}/minimum"));
        let max = limit(&doc, &format!("{pointer}/maximum"));
        for ok in [min, max] {
            app.post(&invites, &s.token, json!({ "role": "viewer", field: ok }))
                .await
                .expect(StatusCode::CREATED);
        }
        for bad in [min - 1, max + 1] {
            app.post(&invites, &s.token, json!({ "role": "viewer", field: bad }))
                .await
                .expect_invalid(field);
        }
    }

    let items = format!("/inventories/{}/items", s.inventory_id);
    let parameter = doc["paths"]["/api/v1/inventories/{inv}/items"]["get"]["parameters"]
        .as_array()
        .expect("the list operation has parameters")
        .iter()
        .find(|p| p["name"] == "limit")
        .expect("the list operation documents `limit`")
        .clone();
    let min = limit(&parameter, "/schema/minimum");
    let max = limit(&parameter, "/schema/maximum");
    for ok in [min, max] {
        app.get(&format!("{items}?limit={ok}"), &s.token)
            .await
            .expect(StatusCode::OK);
    }
    for bad in [min - 1, max + 1] {
        app.get(&format!("{items}?limit={bad}"), &s.token)
            .await
            .expect_invalid("limit");
    }
}

/// A `maxLength` is counted on the value as sent, whitespace included, and the value is stored
/// trimmed (issue #315). The CI fuzz job found the gap on `POST /inventories` and `POST
/// /me/tokens`: a name of `maxLength` characters behind a leading space was a 201, because the
/// bound was read after the trim. Every short-text field the document bounds is driven here, each
/// through the operation that reads it, at the two values that tell the readings apart:
///
///   * `over` -- one space and `max` characters: `max + 1` as sent, `max` once trimmed. The
///     document calls it illegal, so the answer is the 422 naming that field.
///   * `at` -- `max - 1` characters and one space: `max` as sent. Legal, taken, and stored (and
///     echoed, where the operation echoes it) without the space.
///
/// Mutation (M1): count the trimmed value against `max` in `validate::bound_broken` -> the first
/// `over` probe, `POST /inventories`, answers 201 and `expect_invalid("name")` fails.
#[sqlx::test]
async fn an_upper_bound_counts_the_value_as_sent_and_the_store_keeps_it_trimmed(pool: PgPool) {
    // Mail on, because `POST /me/email` answers 503 without it; no cooldown, because the owner's
    // own registration already sent this account a mail.
    let app = App::with_mail_no_cooldown(pool);
    let s = bootstrap(&app).await;
    let doc = document(&app).await;
    let max = |schema: &str, field: &str| {
        limit(
            &doc,
            &format!("/components/schemas/{schema}/properties/{field}/maxLength"),
        ) as usize
    };
    let over = |c: &str, max: usize| format!(" {}", c.repeat(max));
    let at = |c: &str, max: usize| format!("{} ", c.repeat(max - 1));
    let stored = |c: &str, max: usize| c.repeat(max - 1);

    // `InventoryWrite.name`, on both operations that write one.
    let m = max("InventoryWrite", "name");
    app.post("/inventories", &s.token, json!({ "name": over("i", m) }))
        .await
        .expect_invalid("name");
    let created = app
        .post("/inventories", &s.token, json!({ "name": at("i", m) }))
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(created.json()["name"], stored("i", m));
    let inventory = format!("/inventories/{}", created.id());
    app.patch(&inventory, &s.token, json!({ "name": over("j", m) }))
        .await
        .expect_invalid("name");
    let patched = app
        .patch(&inventory, &s.token, json!({ "name": at("j", m) }))
        .await
        .expect(StatusCode::OK);
    assert_eq!(patched.json()["name"], stored("j", m));

    // `CreateTokenRequest.name`.
    let m = max("CreateTokenRequest", "name");
    app.post("/me/tokens", &s.token, json!({ "name": over("t", m) }))
        .await
        .expect_invalid("name");
    let token = app
        .post("/me/tokens", &s.token, json!({ "name": at("t", m) }))
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(token.json()["name"], stored("t", m));

    // `UpdateMeRequest.display_name`.
    let m = max("UpdateMeRequest", "display_name");
    app.patch("/me", &s.token, json!({ "display_name": over("d", m) }))
        .await
        .expect_invalid("display_name");
    let me = app
        .patch("/me", &s.token, json!({ "display_name": at("d", m) }))
        .await
        .expect(StatusCode::OK);
    assert_eq!(me.json()["display_name"], stored("d", m));

    // `LoginRequest.token_name`.
    let m = max("LoginRequest", "token_name");
    let login = async |name: String| {
        app.post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse", "token_name": name }),
        )
        .await
    };
    login(over("l", m)).await.expect_invalid("token_name");
    login(at("l", m)).await.expect(StatusCode::OK);

    // `RegisterRequest`: its two names and its address. One refusal per field, each with the other
    // two valid; then one registration with all three padded to their bound, which must succeed.
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    let domain = "@example.com";
    let email_max = max("RegisterRequest", "email");
    let register = async |display_name: String, token_name: String, email: String| {
        app.post_anon(
            "/auth/register",
            json!({
                "email": email,
                "password": "correct horse",
                "display_name": display_name,
                "token_name": token_name,
                "invite_code": code,
            }),
        )
        .await
    };
    let name_max = max("RegisterRequest", "display_name");
    let token_max = max("RegisterRequest", "token_name");
    register(
        over("r", name_max),
        "probe".into(),
        "one@example.com".into(),
    )
    .await
    .expect_invalid("display_name");
    register(
        "Probe".into(),
        over("r", token_max),
        "two@example.com".into(),
    )
    .await
    .expect_invalid("token_name");
    // An address of `max` characters behind a space: it would be a legal address once trimmed.
    let long_local = "a".repeat(email_max - domain.len());
    register(
        "Probe".into(),
        "probe".into(),
        format!(" {long_local}{domain}"),
    )
    .await
    .expect_invalid("email");
    let fits_local = "b".repeat(email_max - domain.len() - 1);
    let registered = register(
        at("r", name_max),
        at("r", token_max),
        format!(" {fits_local}{domain}"),
    )
    .await
    .expect(StatusCode::CREATED)
    .json();
    assert_eq!(registered["user"]["display_name"], stored("r", name_max));
    assert_eq!(registered["user"]["email"], format!("{fits_local}{domain}"));

    // `ChangeEmailRequest.new_email`: the same address rule, on the other operation that reads it.
    let email_max = max("ChangeEmailRequest", "new_email");
    let change = async |email: String| {
        app.post(
            "/me/email",
            &s.token,
            json!({ "new_email": email, "current_password": "correct horse" }),
        )
        .await
    };
    change(format!(" {}{domain}", "c".repeat(email_max - domain.len())))
        .await
        .expect_invalid("new_email");
    change(format!(
        " {}{domain}",
        "c".repeat(email_max - domain.len() - 1)
    ))
    .await
    .expect(StatusCode::ACCEPTED);

    // The link tokens: `VerifyRequest.token` and `ResetRequest.token`. A padded token at the bound
    // names nothing, so it is the 404 of an unknown token -- the point is that it is not the 422.
    for (schema, path) in [
        ("VerifyRequest", "/auth/verify"),
        ("ResetRequest", "/auth/reset"),
    ] {
        let m = max(schema, "token");
        let send = async |token: String| {
            app.post_anon(
                path,
                json!({ "token": token, "new_password": "correct horse" }),
            )
            .await
        };
        send(over("k", m)).await.expect_invalid("token");
        send(at("k", m)).await.expect(StatusCode::NOT_FOUND);
    }

    // The item's short text, through both schemas that carry it. The four `at` values go in one
    // body, so each schema's success is one request; they use four different characters because a
    // number and a tag share one namespace.
    for (schema, patching) in ITEM_SCHEMAS {
        let (items, target) = scope(&app, &s, schema, patching).await;
        let send = async |body: Value| match target {
            Some(id) => app.patch(&format!("{items}/{id}"), &s.token, body).await,
            None => app.post(&items, &s.token, body).await,
        };
        let ok = match patching {
            true => StatusCode::OK,
            false => StatusCode::CREATED,
        };
        let p = format!("/components/schemas/{schema}/properties");
        let name_max = max(schema, "name");
        let number_max = max(schema, "number");
        let tag_max = limit(&doc, &format!("{p}/tags/items/maxLength")) as usize;
        let key_max = limit(&doc, &format!("{p}/properties/propertyNames/maxLength")) as usize;

        send(json!({ "name": over("n", name_max) }))
            .await
            .expect_invalid("name");
        send(json!({ "name": "n", "number": over("9", number_max) }))
            .await
            .expect_invalid("number");
        send(json!({ "name": "n", "tags": [over("g", tag_max)] }))
            .await
            .expect_invalid("tags[0]");
        // The 422 names the key as it was sent.
        let long_key = over("k", key_max);
        send(json!({ "name": "n", "properties": { long_key.clone(): "v" } }))
            .await
            .expect_invalid(&format!("properties.{long_key}"));

        let item = send(json!({
            "name": at("n", name_max),
            "number": at("9", number_max),
            "tags": [at("g", tag_max)],
            "properties": { at("k", key_max): "v" },
        }))
        .await
        .expect(ok)
        .json();
        assert_eq!(item["name"], stored("n", name_max), "{schema}");
        assert_eq!(item["number"], stored("9", number_max), "{schema}");
        assert_eq!(item["tags"], json!([stored("g", tag_max)]), "{schema}");
        assert_eq!(
            item["properties"],
            json!({ stored("k", key_max): "v" }),
            "{schema}"
        );
    }
}
