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

mod common;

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
