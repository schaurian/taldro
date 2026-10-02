//! Control characters in client-supplied text, and the split spec section 10 draws through them.
//!
//! **Short text is strict.** A display name, a token name, an inventory or item name and a
//! property key are labels; a label carrying a TAB, a bell or an ESC renders wrong wherever it is
//! shown, and every one of those fields answers 422 naming the field. Tags always worked this way
//! — section 9 has said "no control characters" since the first draft — and the rest of the short
//! text fields now agree with them.
//!
//! **Long text is lenient, by decision.** A description and a property value are where a client
//! pastes what it has out of a PDF or a terminal, so every control character but U+0000 goes
//! through untouched. The stricter reading — everything but a newline, everywhere — was offered
//! and declined, so the tests below that assert a TAB *succeeds* are load-bearing: they are what
//! fails if someone later tightens the lenient half "for consistency".
//!
//! U+0000 is refused on both halves regardless, because Postgres `text` and `jsonb` cannot store
//! it; that rule and its 500 are `tests/nul.rs`.
//!
//! Four different characters are used across this file, because a rule written against
//! `char::is_control` should not be provable by one of them. Three are C0 — TAB U+0009, bell
//! U+0007, ESC U+001B — and the fourth, CSI U+009B, is C1: `Cc` is two ranges and the spec says
//! both, so narrowing the check to `char::is_ascii_control` has to fail here rather than pass.
//! CSI is the one that earns its place — it introduces an ANSI escape sequence wherever the label
//! is printed — and it sits on the tag assertion in particular, because tags are the field this
//! file exists to lock down.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// The message the strict fields answer with. Duplicated from `validate::NO_CONTROL` on purpose:
/// an integration test asserts what a client is told, not what the crate happens to hold.
const NO_CONTROL: &str = "must not contain control characters";

const TAB: char = '\u{9}';
const BELL: char = '\u{7}';
const ESC: char = '\u{1b}';
/// C1, and not White_Space, so it survives `trim` in the middle of a value the way the C0
/// characters above do.
const CSI: char = '\u{9b}';

/// Every strict field, on every route that writes it, each with a character embedded in an
/// otherwise ordinary value.
#[sqlx::test]
async fn every_short_text_field_rejects_a_control_character(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    // Account: the display name, on registration and on its own route.
    let code = invite(&app, &s, inv, "editor").await;
    expect_field_message(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse",
                    "display_name": format!("A{ESC}nn"), "invite_code": code }),
        )
        .await,
        "display_name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.patch(
            "/me",
            &s.token,
            json!({ "display_name": format!("Own{TAB}er") }),
        )
        .await,
        "display_name",
        NO_CONTROL,
    );

    // Token names, on both routes that mint a token.
    expect_field_message(
        &app.post_anon(
            "/auth/register",
            json!({ "email": "a@example.com", "password": "correct horse", "display_name": "A",
                    "token_name": format!("c{TAB}li"), "invite_code": code }),
        )
        .await,
        "token_name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse",
                    "token_name": format!("p{BELL}hone") }),
        )
        .await,
        "token_name",
        NO_CONTROL,
    );

    // Inventory names, on create and on rename. The create carries the C1 character: a name is
    // printed on a shelf card and in a log line, and CSI opens an escape sequence in both.
    expect_field_message(
        &app.post(
            "/inventories",
            &s.token,
            json!({ "name": format!("Gar{CSI}age") }),
        )
        .await,
        "name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.patch(
            &format!("/inventories/{inv}"),
            &s.token,
            json!({ "name": format!("Sh{BELL}ed") }),
        )
        .await,
        "name",
        NO_CONTROL,
    );

    // Item names, on create and on update.
    let items = format!("/inventories/{inv}/items");
    expect_field_message(
        &app.post(&items, &s.token, json!({ "name": format!("B{TAB}ox") }))
            .await,
        "name",
        NO_CONTROL,
    );
    let item = create_item(&app, &s, inv, json!({ "name": "Box" })).await;
    expect_field_message(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "name": format!("B{ESC}ox") }),
        )
        .await,
        "name",
        NO_CONTROL,
    );

    // Property keys, on create and on update. The 422 names the key as it was sent, control
    // character and all, the way every other property error does.
    expect_field_message(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "properties": { format!("col{BELL}our"): "red" } }),
        )
        .await,
        &format!("properties.col{BELL}our"),
        NO_CONTROL,
    );
    expect_field_message(
        &app.patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "properties": { format!("wid{TAB}th"): "4" } }),
        )
        .await,
        &format!("properties.wid{TAB}th"),
        NO_CONTROL,
    );

    // Tags have always refused them. Locked down here next to the fields that now agree, and with
    // the C1 character, because this is the rule the file is here to keep: a check narrowed to
    // `char::is_ascii_control` would take this tag silently.
    expect_field_message(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "tags": [format!("sh{CSI}elf")] }),
        )
        .await,
        "tags[0]",
        NO_CONTROL,
    );
    expect_field_message(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Box", "tags": [format!("sh{ESC}elf")] }),
        )
        .await,
        "tags[0]",
        NO_CONTROL,
    );
}

/// The case the length bound only appears to catch: a value that is *nothing* but a control
/// character. `str::trim` removes White_Space, and a bell and an ESC are neither — so the value
/// survives the trim, counts as one character and satisfies `min = 1`. Checked after the bounds
/// the client would be told nothing at all; checked before them it is told the truth. Hence
/// `expect_field_message` rather than `expect_field`: naming the field is not enough here.
#[sqlx::test]
async fn a_value_that_is_only_a_control_character_is_reported_as_one(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;

    expect_field_message(
        &app.post(
            "/inventories",
            &s.token,
            json!({ "name": BELL.to_string() }),
        )
        .await,
        "name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": ESC.to_string() }),
        )
        .await,
        "name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.patch("/me", &s.token, json!({ "display_name": BELL.to_string() }))
            .await,
        "display_name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.post_anon(
            "/auth/login",
            json!({ "email": "owner@example.com", "password": "correct horse",
                    "token_name": ESC.to_string() }),
        )
        .await,
        "token_name",
        NO_CONTROL,
    );
    expect_field_message(
        &app.post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Box", "properties": { BELL.to_string(): "red" } }),
        )
        .await,
        &format!("properties.{BELL}"),
        NO_CONTROL,
    );

    // A TAB-only value is the one that really is empty: `trim` removes it, so the length bound
    // catches it first and says so. Both messages are true; this one is not a regression.
    expect_field_message(
        &app.post("/inventories", &s.token, json!({ "name": TAB.to_string() }))
            .await,
        "name",
        "must be at least 1 characters",
    );
}

/// The other half of the ordering, and the half a client actually feels: a value that breaks the
/// control rule *and* the length bound is told about the control character. The test above cannot
/// show this — a bell-only name satisfies `min = 1`, so the bound has nothing to say and either
/// ordering answers the same. Here it has, and must lose: a client told "at most 100 characters"
/// truncates, resubmits and is refused again for a reason it was never given, which is the
/// misleading-first-message failure spec section 10 promises cannot happen. So the length message
/// must be absent from `details` entirely, not merely second.
#[sqlx::test]
async fn a_control_character_outranks_the_length_bound(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;

    let too_long = format!("{}{BELL}{}", "a".repeat(80), "b".repeat(80));
    let res = app
        .post("/inventories", &s.token, json!({ "name": too_long }))
        .await;
    expect_field_message(&res, "name", NO_CONTROL);
    assert_eq!(
        field_messages(&res),
        vec![("name".to_owned(), NO_CONTROL.to_owned())],
        "the length bound reported as well, so a client can still be sent after the wrong fix"
    );

    let res = app
        .patch(
            "/me",
            &s.token,
            json!({ "display_name": format!("{}{ESC}", "x".repeat(200)) }),
        )
        .await;
    expect_field_message(&res, "display_name", NO_CONTROL);
    assert_eq!(
        field_messages(&res),
        vec![("display_name".to_owned(), NO_CONTROL.to_owned())]
    );
}

/// The lenient half, on create and on update: a description keeps a TAB, a newline and anything
/// else short of U+0000, and comes back byte for byte. This is the decision, not a side effect of
/// one — do not "fix" these into 422s.
#[sqlx::test]
async fn descriptions_keep_tabs_newlines_and_the_rest(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let items = format!("/inventories/{}/items", s.inventory_id);

    // Two columns pasted out of a terminal: tabs, a newline, and an ANSI escape that came with it.
    let pasted = format!("width{TAB}4cm\nheight{TAB}2cm\n{ESC}[0m");
    let res = app
        .post(
            &items,
            &s.token,
            json!({ "name": "Box", "description": pasted }),
        )
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["description"], json!(pasted));
    let item = res.id();

    let edited = format!("re{TAB}vised\nsecond line\u{7}");
    let res = app
        .patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "description": edited }),
        )
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["description"], json!(edited));

    // And it round-trips out of the database, not just out of the handler's echo.
    let res = app.get(&format!("{items}/{item}"), &s.token).await;
    assert_eq!(res.json()["description"], json!(edited));
}

/// The other lenient field. A property *value* is pasted as readily as a description is, so it
/// keeps its control characters — while the key next to it does not. Both halves in one request,
/// because it is the pair that is the decision.
#[sqlx::test]
async fn property_values_keep_tabs_and_newlines_while_their_keys_do_not(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let items = format!("/inventories/{}/items", s.inventory_id);

    let value = format!("120{TAB}V\n60{TAB}Hz{ESC}");
    let res = app
        .post(
            &items,
            &s.token,
            json!({ "name": "Lamp", "properties": { "rating": value } }),
        )
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["properties"]["rating"], json!(value));
    let item = res.id();

    let edited = format!("240{TAB}V\n50{TAB}Hz");
    let res = app
        .patch(
            &format!("{items}/{item}"),
            &s.token,
            json!({ "properties": { "rating": edited } }),
        )
        .await
        .expect(StatusCode::OK);
    assert_eq!(res.json()["properties"]["rating"], json!(edited));
    assert_eq!(
        app.get(&format!("{items}/{item}"), &s.token).await.json()["properties"]["rating"],
        json!(edited)
    );

    // The key beside it is short text and is refused, in the same request shape.
    expect_field_message(
        &app.post(
            &items,
            &s.token,
            json!({ "name": "Lamp", "properties": { format!("rat{TAB}ing"): "120V" } }),
        )
        .await,
        &format!("properties.rat{TAB}ing"),
        NO_CONTROL,
    );
}

/// An email address is short text too, and it reaches `users.email` on registration and the lookup
/// on login. `normalize_email` already refused U+0000 and every whitespace character, so TAB, LF
/// and CR were a 422 while a bell or an ESC passed the shape checks and was stored: not a crash,
/// but an address nobody can type and a login nobody can repeat.
///
/// Login keeps its own answer. It maps every `normalize_email` error onto an empty address and a
/// 401, so an unauthenticated caller still cannot tell a malformed address from a wrong password.
#[sqlx::test]
async fn an_email_address_rejects_a_control_character(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let code = invite(&app, &s, inv, "editor").await;

    for bad in [BELL, ESC, CSI] {
        expect_field_message(
            &app.post_anon(
                "/auth/register",
                json!({ "email": format!("a{bad}b@example.com"), "password": "correct horse",
                        "display_name": "Ann", "invite_code": code }),
            )
            .await,
            "email",
            taldro::validate::NO_CONTROL,
        );
    }

    // The same address on login is a 401, not a 422: the shape of the address is not something an
    // unauthenticated caller gets to learn.
    let res = app
        .post_anon(
            "/auth/login",
            json!({ "email": format!("a{BELL}b@example.com"), "password": "correct horse",
                    "token_name": "phone" }),
        )
        .await;
    assert_eq!(res.status, http::StatusCode::UNAUTHORIZED);
    assert_eq!(res.code(), "invalid_credentials");
}
