use crate::common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use taldro::config::Config;

#[sqlx::test]
async fn openapi_document_lists_every_route_with_security(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK);
    let doc = res.json();
    assert_eq!(doc["info"]["title"], "taldro");
    let paths = doc["paths"].as_object().unwrap();
    for p in [
        "/api/v1/server",
        "/api/v1/auth/register",
        "/api/v1/auth/login",
        "/api/v1/auth/logout",
        "/api/v1/auth/verify",
        "/api/v1/auth/forgot",
        "/api/v1/auth/reset",
        "/api/v1/me/email",
        "/api/v1/me/verification/resend",
        "/api/v1/me",
        "/api/v1/me/password",
        "/api/v1/me/tokens",
        "/api/v1/me/tokens/{id}",
        "/api/v1/me/ai",
        "/api/v1/me/ai-consent",
        "/api/v1/lookup/{tag}",
        "/api/v1/inventories",
        "/api/v1/inventories/{inv}",
        "/api/v1/inventories/{inv}/export",
        "/api/v1/inventories/{inv}/report",
        "/api/v1/inventories/import",
        "/api/v1/inventories/{inv}/members",
        "/api/v1/inventories/{inv}/members/{user}",
        "/api/v1/inventories/{inv}/invites",
        "/api/v1/inventories/{inv}/invites/{id}",
        "/api/v1/invites/{code}",
        "/api/v1/invites/{code}/accept",
        "/api/v1/inventories/{inv}/items",
        "/api/v1/inventories/{inv}/items/{id}",
        "/api/v1/inventories/{inv}/items/{id}/restore",
        "/api/v1/inventories/{inv}/items/{id}/image",
        "/api/v1/inventories/{inv}/ai/draft",
        "/api/v1/inventories/{inv}/ai/find",
        "/api/v1/inventories/{inv}/ai/receipt",
        "/api/v1/inventories/{inv}/receipts",
        "/api/v1/inventories/{inv}/receipts/{id}",
        "/api/v1/inventories/{inv}/receipts/{id}/document",
        "/api/v1/inventories/{inv}/search",
        "/api/v1/inventories/{inv}/placement",
        "/api/v1/inventories/{inv}/duplicates",
        "/api/v1/inventories/{inv}/ai/ask",
        "/api/v1/inventories/{inv}/ai/threads",
        "/api/v1/inventories/{inv}/ai/threads/{id}",
        "/api/v1/inventories/{inv}/ai/proposals/{id}",
        "/api/v1/inventories/{inv}/ai/proposals/{id}/confirm",
        "/api/v1/inventories/{inv}/ai/proposals/{id}/cancel",
        "/api/v1/inventories/{inv}/ai/changes/{change}/undo",
        "/api/v1/inventories/{inv}/trash",
        "/api/v1/inventories/{inv}/trash/{id}",
        "/api/v1/inventories/{inv}/lookup/{tag}",
        "/api/v1/inventories/{inv}/printers",
        "/api/v1/inventories/{inv}/items/{id}/print",
        "/api/v1/agent/pair",
        "/api/v1/agent/jobs/next",
        "/api/v1/demo/session",
    ] {
        assert!(paths.contains_key(p), "missing {p}");
    }
    // Exactly these operations are public; every other one must declare bearer security.
    let public = [
        ("get", "/api/v1/server"),
        ("post", "/api/v1/auth/register"),
        ("post", "/api/v1/auth/login"),
        ("post", "/api/v1/auth/verify"),
        ("post", "/api/v1/auth/forgot"),
        ("post", "/api/v1/auth/reset"),
        ("get", "/api/v1/invites/{code}"),
        // A print agent pairs before it has a credential (label printers, decided question 3).
        ("post", "/api/v1/agent/pair"),
        // A demo starts anonymously (demo spec D3); off demo the route is a 404.
        ("post", "/api/v1/demo/session"),
    ];
    for (path, item) in paths {
        for (method, op) in item.as_object().unwrap() {
            let secured = op.get("security").is_some();
            let expect_public = public.contains(&(method.as_str(), path.as_str()));
            assert_eq!(secured, !expect_public, "{method} {path}");
        }
    }
    assert!(doc["components"]["securitySchemes"]["bearer"].is_object());
    assert!(doc["components"]["securitySchemes"]["agent"].is_object());
    assert!(doc["components"]["schemas"]["ErrorBody"].is_object());
}

/// Spec section 11's code table, each code with the status it is sent with: the set a generated
/// client branches on, so every one of them has to be readable from the document alone.
const ERROR_CODES: [(&str, &str); 28] = [
    ("bad_request", "400"),
    ("unauthorized", "401"),
    ("invalid_credentials", "401"),
    ("forbidden", "403"),
    ("bad_gateway", "502"),
    ("not_found", "404"),
    ("timeout", "408"),
    ("email_taken", "409"),
    ("tag_taken", "409"),
    ("number_retired", "409"),
    ("numbers_exhausted", "409"),
    ("cycle", "409"),
    ("last_owner", "409"),
    ("not_trashed", "409"),
    ("token_name_taken", "409"),
    ("conflict", "409"),
    // Actions from Ask taldro (#460): a proposal that can no longer be confirmed, and one whose
    // items changed since the ask.
    ("proposal_closed", "409"),
    ("proposal_stale", "409"),
    ("invite_expired", "410"),
    ("gone", "410"),
    ("payload_too_large", "413"),
    ("unsupported_media_type", "415"),
    ("validation_failed", "422"),
    // A receipt PDF with no text layer (#377): its own code, so a client can say "photograph it
    // instead" rather than point at a field.
    ("receipt_no_text", "422"),
    ("rate_limited", "429"),
    ("internal", "500"),
    // The 501 a route answers between the contract that publishes it and the PR that implements
    // it. Not on `ON_ANY_OPERATION`: exactly the operations whose implementation has not landed
    // answer it, and each names it on its own 501 row below.
    ("not_implemented", "501"),
    ("unavailable", "503"),
];

/// Possible on any operation, so the document names them once, on `ErrorDetail.code`, rather
/// than on every response of every operation.
const ON_ANY_OPERATION: [&str; 3] = ["timeout", "unavailable", "internal"];

/// Which operation can answer which code: method, path under `/api/v1`, then the codes. Taken
/// from the spec -- the roles of section 7, the failures of sections 5 and 9, the table of
/// section 11 -- rather than from the handlers or the document, which are what it checks.
///
/// The three operations taking a `String` path parameter -- `GET /invites/{code}`,
/// `POST /invites/{code}/accept` and `GET /lookup/{tag}` -- answer 400 `bad_request` when the
/// segment percent-decodes to something that is not UTF-8 (`/lookup/%FF`), because axum's `Path`
/// extractor rejects before the handler runs. That is the "unparsable path value" row of spec
/// section 11 and it is now on their rows;
/// `a_path_segment_that_is_not_utf8_is_a_documented_400` holds the behaviour to it.
const RETURNS: [&str; 94] = [
    "GET    /server                               ",
    // The operator only (scheduled backups spec, B6): everyone else is a 403.
    "GET    /server/backup                        unauthorized forbidden",
    "POST   /auth/register                        bad_request forbidden not_found email_taken invite_expired payload_too_large validation_failed rate_limited",
    "POST   /auth/login                           bad_request invalid_credentials payload_too_large validation_failed",
    "POST   /auth/logout                          unauthorized",
    "POST   /auth/verify                          bad_request not_found email_taken gone payload_too_large validation_failed",
    "POST   /auth/forgot                          bad_request payload_too_large rate_limited unavailable",
    "POST   /auth/reset                           bad_request not_found gone payload_too_large validation_failed",
    "POST   /me/verification/resend               unauthorized rate_limited unavailable",
    "POST   /me/email                             bad_request unauthorized invalid_credentials email_taken payload_too_large validation_failed rate_limited unavailable",
    "GET    /me                                   unauthorized",
    "PATCH  /me                                   bad_request unauthorized payload_too_large validation_failed",
    "POST   /me/password                          bad_request unauthorized invalid_credentials payload_too_large validation_failed",
    "DELETE /me                                   bad_request unauthorized invalid_credentials last_owner payload_too_large",
    "GET    /me/tokens                            unauthorized",
    "POST   /me/tokens                            bad_request unauthorized forbidden token_name_taken payload_too_large validation_failed",
    "DELETE /me/tokens/{id}                       bad_request unauthorized not_found",
    "GET    /me/ai                                unauthorized",
    "PUT    /me/ai-consent                        unauthorized forbidden",
    "DELETE /me/ai-consent                        unauthorized forbidden",
    "GET    /lookup/{tag}                         bad_request unauthorized validation_failed",
    "GET    /inventories                          unauthorized",
    "POST   /inventories                          bad_request unauthorized payload_too_large validation_failed",
    "GET    /inventories/{inv}                    bad_request unauthorized not_found",
    "PATCH  /inventories/{inv}                    bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "DELETE /inventories/{inv}                    bad_request unauthorized forbidden not_found",
    "GET    /inventories/{inv}/export             bad_request unauthorized not_found rate_limited",
    "GET    /inventories/{inv}/report             bad_request unauthorized not_found rate_limited",
    "POST   /inventories/import                   bad_request unauthorized forbidden payload_too_large unsupported_media_type validation_failed rate_limited",
    "POST   /inventories/import/csv               bad_request unauthorized forbidden payload_too_large unsupported_media_type validation_failed rate_limited",
    "GET    /inventories/{inv}/members            bad_request unauthorized not_found",
    "PATCH  /inventories/{inv}/members/{user}     bad_request unauthorized forbidden not_found last_owner payload_too_large",
    "DELETE /inventories/{inv}/members/{user}     bad_request unauthorized forbidden not_found last_owner",
    "GET    /inventories/{inv}/invites            bad_request unauthorized forbidden not_found",
    "POST   /inventories/{inv}/invites            bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "DELETE /inventories/{inv}/invites/{id}       bad_request unauthorized forbidden not_found",
    "GET    /invites/{code}                       bad_request not_found invite_expired validation_failed",
    "POST   /invites/{code}/accept                bad_request unauthorized not_found invite_expired validation_failed",
    "GET    /inventories/{inv}/items              bad_request unauthorized not_found validation_failed",
    "POST   /inventories/{inv}/items              bad_request unauthorized forbidden not_found tag_taken number_retired numbers_exhausted payload_too_large unsupported_media_type validation_failed",
    "GET    /inventories/{inv}/items/{id}         bad_request unauthorized not_found",
    "PATCH  /inventories/{inv}/items/{id}         bad_request unauthorized forbidden not_found tag_taken number_retired cycle payload_too_large unsupported_media_type validation_failed",
    "DELETE /inventories/{inv}/items/{id}         bad_request unauthorized forbidden not_found",
    "POST   /inventories/{inv}/items/{id}/restore bad_request unauthorized forbidden not_found not_trashed",
    "GET    /inventories/{inv}/items/{id}/image   bad_request unauthorized not_found",
    "POST   /inventories/{inv}/ai/draft           bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type rate_limited bad_gateway",
    "POST   /inventories/{inv}/ai/find            bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type rate_limited bad_gateway",
    // Receipt intake (#377, docs/superpowers/plans/2026-10-02-receipt-intake.md).
    "POST   /inventories/{inv}/ai/receipt         bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type validation_failed receipt_no_text rate_limited bad_gateway",
    "POST   /inventories/{inv}/receipts           bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type validation_failed",
    "GET    /inventories/{inv}/receipts/{id}      bad_request unauthorized forbidden not_found",
    "GET    /inventories/{inv}/receipts/{id}/document bad_request unauthorized forbidden not_found",
    "DELETE /inventories/{inv}/receipts/{id}      bad_request unauthorized forbidden not_found",
    "GET    /inventories/{inv}/search             bad_request unauthorized not_found validation_failed",
    "POST   /inventories/{inv}/placement          bad_request unauthorized forbidden not_found payload_too_large",
    // Duplicate detection (docs/superpowers/plans/2026-10-01-duplicate-detection.md). P1 published
    // it answering 501; P2 implemented it and P5 took the 501 out of the document.
    "POST   /inventories/{inv}/duplicates         bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "POST   /inventories/{inv}/ai/ask             bad_request unauthorized forbidden not_found payload_too_large validation_failed rate_limited bad_gateway",
    "GET    /inventories/{inv}/ai/threads         bad_request unauthorized not_found",
    "DELETE /inventories/{inv}/ai/threads         bad_request unauthorized not_found",
    "GET    /inventories/{inv}/ai/threads/{id}    bad_request unauthorized not_found",
    "DELETE /inventories/{inv}/ai/threads/{id}    bad_request unauthorized not_found",
    // Actions from Ask taldro (docs/superpowers/plans/2026-10-02-ask-actions.md). C1 publishes
    // them answering 501; A1 lands the handlers and S1 takes the 501 out of the document.
    "GET    /inventories/{inv}/ai/proposals/{id}  bad_request unauthorized forbidden not_found not_implemented",
    "POST   /inventories/{inv}/ai/proposals/{id}/confirm bad_request unauthorized forbidden not_found proposal_closed proposal_stale payload_too_large validation_failed rate_limited not_implemented",
    "POST   /inventories/{inv}/ai/proposals/{id}/cancel bad_request unauthorized forbidden not_found proposal_closed rate_limited not_implemented",
    "POST   /inventories/{inv}/ai/changes/{change}/undo bad_request unauthorized forbidden not_found proposal_closed rate_limited not_implemented",
    "GET    /inventories/{inv}/trash              bad_request unauthorized not_found",
    "DELETE /inventories/{inv}/trash              bad_request unauthorized forbidden not_found",
    "DELETE /inventories/{inv}/trash/{id}         bad_request unauthorized forbidden not_found not_trashed",
    "GET    /inventories/{inv}/lookup/{tag}       bad_request unauthorized not_found validation_failed",
    "POST   /inventories/{inv}/items/{id}/tags/generate bad_request unauthorized forbidden not_found validation_failed",
    // Label printers (docs/superpowers/plans/2026-09-28-label-printers.md). PR P1 published these
    // answering 501; PR P2 landed every handler, and **Use this printer** is idempotent (no 409).
    "POST   /inventories/{inv}/printers/pairings  bad_request unauthorized forbidden not_found",
    "GET    /inventories/{inv}/printers           bad_request unauthorized not_found",
    "POST   /inventories/{inv}/printers           bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "PATCH  /inventories/{inv}/printers/{id}      bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "DELETE /inventories/{inv}/printers/{id}      bad_request unauthorized forbidden not_found",
    "POST   /inventories/{inv}/printers/{id}/test bad_request unauthorized forbidden not_found conflict",
    "GET    /inventories/{inv}/printers/{id}/jobs bad_request unauthorized not_found",
    "DELETE /inventories/{inv}/printers/{id}/jobs bad_request unauthorized forbidden not_found",
    "DELETE /inventories/{inv}/printer-agents/{id} bad_request unauthorized forbidden not_found",
    "GET    /inventories/{inv}/print-jobs/{job}   bad_request unauthorized not_found",
    "DELETE /inventories/{inv}/print-jobs/{job}   bad_request unauthorized forbidden not_found conflict",
    "POST   /inventories/{inv}/items/{id}/print   bad_request unauthorized forbidden not_found conflict payload_too_large validation_failed",
    "POST   /agent/pair                           bad_request payload_too_large validation_failed rate_limited",
    "PUT    /agent/printers                       bad_request unauthorized payload_too_large validation_failed",
    "GET    /agent/jobs/next                      bad_request unauthorized",
    "POST   /agent/jobs/{id}/result               bad_request unauthorized not_found payload_too_large",
    // The demo (docs/superpowers/plans/2026-10-13-demo-instance.md). C publishes it answering 501;
    // S implements it and takes the 501 out of the document.
    "POST   /demo/session                         bad_request not_found payload_too_large rate_limited not_implemented",
    // Reminders (docs/superpowers/specs/2026-12-25-reminders.md).
    "GET    /me/reminders                         unauthorized",
    "PUT    /me/reminders                         bad_request unauthorized forbidden payload_too_large validation_failed",
    "POST   /me/reminders/test                    unauthorized forbidden rate_limited",
    "GET    /inventories/{inv}/items/{id}/maintenance bad_request unauthorized not_found",
    "POST   /inventories/{inv}/items/{id}/maintenance bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "PATCH  /inventories/{inv}/items/{id}/maintenance/{task} bad_request unauthorized forbidden not_found payload_too_large validation_failed",
    "DELETE /inventories/{inv}/items/{id}/maintenance/{task} bad_request unauthorized forbidden not_found",
    "POST   /inventories/{inv}/items/{id}/maintenance/{task}/done bad_request unauthorized forbidden not_found",
];

/// True when `text` carries `code` as a word of its own, not merely inside a longer one. The codes
/// are snake_case identifiers, so anything other than a letter, a digit or `_` separates them.
fn names(text: &str, code: &str) -> bool {
    text.split(|c: char| !(c.is_ascii_alphanumeric() || c == '_'))
        .any(|word| word == code)
}

#[sqlx::test]
async fn every_response_is_described_and_every_error_code_is_named(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK);
    let doc = res.json();
    for (path, item) in doc["paths"].as_object().unwrap() {
        for (method, op) in item.as_object().unwrap() {
            let responses = op["responses"].as_object().unwrap();
            for (status, response) in responses {
                // `description` is required on the OpenAPI response object and is the label both
                // Swagger UI and Redoc print for the row.
                let description = response["description"].as_str().unwrap_or_default();
                assert!(
                    !description.is_empty(),
                    "{method} {path} {status}: no description"
                );
            }
            // Every JSON body arrives through `AppJson`, whose rejection of a body over the limit
            // is a 413 — so an operation taking a body can always answer one.
            if op.get("requestBody").is_some() {
                assert!(
                    responses.contains_key("413"),
                    "{method} {path} takes a body but does not document 413"
                );
            }
        }
    }

    // Every code is named on the response of every operation that can answer it, under the status
    // it is sent with. A search of the whole document would not do: `ErrorDetail.code` lists all
    // seventeen, so that one description would satisfy every code whatever the operations said.
    let rows: Vec<(String, String, Vec<&str>)> = RETURNS
        .iter()
        .map(|row| {
            let mut words = row.split_whitespace();
            let method = words.next().unwrap().to_lowercase();
            let path = format!("/api/v1{}", words.next().unwrap());
            (method, path, words.collect())
        })
        .collect();
    let mut tabled: Vec<(String, String)> = rows
        .iter()
        .map(|(method, path, _)| (method.clone(), path.clone()))
        .collect();
    let mut documented: Vec<(String, String)> = doc["paths"]
        .as_object()
        .unwrap()
        .iter()
        .flat_map(|(path, item)| {
            let methods = item.as_object().unwrap().keys();
            methods.map(move |method| (method.clone(), path.clone()))
        })
        .collect();
    tabled.sort();
    documented.sort();
    assert_eq!(
        tabled, documented,
        "RETURNS has to list exactly the document's operations"
    );
    let status_of = |code: &str| {
        ERROR_CODES
            .iter()
            .find(|(c, _)| *c == code)
            .map(|(_, status)| *status)
            .unwrap_or_else(|| panic!("{code} is not a code of spec section 11"))
    };
    for (method, path, codes) in &rows {
        let responses = &doc["paths"][path][method]["responses"];
        for code in codes {
            let status = status_of(code);
            let description = responses[status]["description"]
                .as_str()
                .unwrap_or_else(|| panic!("{method} {path} can answer {code} but has no {status}"));
            assert!(
                names(description, code),
                "{method} {path} can answer {code}, but its {status} does not name it: {description:?}"
            );
        }
    }
    // Every code of section 11 is checked somewhere: on the operations that answer it, or, for the
    // three possible anywhere, on `ErrorDetail.code`, the one place the document names them.
    let anywhere = doc["components"]["schemas"]["ErrorDetail"]["properties"]["code"]["description"]
        .as_str()
        .unwrap_or_default();
    for (code, _) in ERROR_CODES {
        if ON_ANY_OPERATION.contains(&code) {
            assert!(
                names(anywhere, code),
                "{code} is possible on any operation, but ErrorDetail.code does not say so: {anywhere:?}"
            );
        } else if code == "not_implemented"
            && !rows.iter().any(|(_, _, codes)| codes.contains(&code))
        {
            // No contract window is open (the last one, the receipt routes', closed in #377's PR P2), so
            // no row names this code -- and then no operation may document a 501 either: a 501 in
            // the document that RETURNS does not list is a window nobody is tracking.
            let open: Vec<String> = doc["paths"]
                .as_object()
                .unwrap()
                .iter()
                .flat_map(|(path, item)| {
                    item.as_object()
                        .unwrap()
                        .iter()
                        .filter(|(_, op)| !op["responses"]["501"].is_null())
                        .map(move |(method, _)| format!("{method} {path}"))
                })
                .collect();
            assert!(
                open.is_empty(),
                "these document a 501 that RETURNS does not list: {open:?}"
            );
        } else {
            assert!(
                rows.iter().any(|(_, _, codes)| codes.contains(&code)),
                "no operation in RETURNS answers {code}"
            );
        }
    }
}

/// The AI answers a client cannot see on any one operation's response list, stated once on the
/// document: which reasons ride in `details` for the three statuses AI can produce.
/// Mutation: delete the sentence from `info.description` -> this fails on `ai_allowance_used`.
#[sqlx::test]
async fn the_ai_reasons_are_stated_on_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    for reason in [
        "ai_disabled",
        "ai_provider",
        "ai_allowance_used",
        "ai_busy",
        "email_unverified",
        "ai_actions_off",
    ] {
        assert!(
            names(description, reason),
            "info.description does not mention {reason}"
        );
    }
}

/// There are no paid plans (owner, 2026-12-22): the document has no plan route, no plan schema
/// and no plan refusal anywhere in it. `plan_item_limit` is the one survivor, and it is the
/// IMPORT plan's word for `TALDRO_IMPORT_ITEM_LIMIT`, not a price. The demo's own cap is stated.
/// Mutation: put `.merge(plan::handlers::routes())` back (or any `plan_expired` description) ->
/// the path or the word assertion fails.
#[sqlx::test]
async fn the_document_has_no_paid_plan_in_it(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let paths = doc["paths"].as_object().expect("paths");
    assert!(
        paths.keys().all(|p| !p.contains("/plan")),
        "a plan route is published"
    );
    let schemas = doc["components"]["schemas"].as_object().expect("schemas");
    for name in schemas.keys() {
        assert!(
            !["Plan", "Seat", "Allowance", "HeldPlan"]
                .iter()
                .any(|prefix| name.starts_with(prefix)),
            "schema {name} is a paid-plan schema"
        );
    }
    let text = doc.to_string().replace("plan_item_limit", "");
    for word in [
        "plan_items_exceeded",
        "plan_seats_used",
        "plan_allowance_used",
        "plan_expired",
        "plan_no_ai",
        "plan_no_receipts",
        "plan_key",
        "plan_instance_key",
        "plan_status",
        "\"seat\"",
        "\"allowance\"",
    ] {
        assert!(!text.contains(word), "the document still says {word}");
    }
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    assert!(names(description, "demo_item_limit"));
}

#[sqlx::test]
async fn swagger_ui_is_served_and_can_be_disabled(pool: PgPool) {
    let app = App::new(pool.clone());
    let res = app.req("GET", "/docs/", None, None).await;
    assert_eq!(res.status, StatusCode::OK);
    assert!(res.text().contains("swagger"));

    let mut config = Config::for_tests();
    config.docs = false;
    let app_off = App::with_config(pool, config);
    assert_eq!(
        app_off.req("GET", "/openapi.json", None, None).await.status,
        StatusCode::NOT_FOUND
    );
    assert_eq!(
        app_off.req("GET", "/docs/", None, None).await.status,
        StatusCode::NOT_FOUND
    );
}

#[sqlx::test]
async fn metrics_endpoint_renders_prometheus_text(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    // An extension method is attacker-chosen and must not mint a series of its own.
    app.req("ZZZZZ1", "/api/v1/me", None, None).await;
    let res = app
        .req("GET", "/metrics", None, None)
        .await
        .expect(StatusCode::OK);
    let text = res.text();
    assert!(text.contains("http_requests_total"), "{text}");
    assert!(text.contains("route=\"/api/v1/me\""), "{text}");
    assert!(text.contains("taldro_db_pool_size"), "{text}");
    assert!(text.contains("method=\"other\""), "{text}");
    assert!(!text.contains("ZZZZZ1"), "{text}");
}

/// Every operation that hashes a password or decodes an image can meet the memory budget, so
/// each documents the 503 and the `Retry-After` it carries; the two that take an image document
/// the pixel budget's 413, and so do the two AI routes that take a photograph -- `ai/draft` and
/// `ai/find` -- which read an image header and answer the same 413 for a photograph over the
/// pixel budget, and a 503 when no provider is configured or the day's AI budget is gone. A
/// generated client reads its retry policy from exactly these rows.
#[sqlx::test]
async fn capacity_statuses_are_documented_where_they_are_reachable(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let budgeted = [
        // The import first, outside the slice below: it documents its 503 (the single slot, with
        // Retry-After) and no longer decodes a photograph, so it has no pixel budget to name.
        ("post", "/api/v1/inventories/import"),
        ("post", "/api/v1/auth/register"),
        ("post", "/api/v1/auth/login"),
        ("post", "/api/v1/me/password"),
        ("delete", "/api/v1/me"),
        ("post", "/api/v1/auth/reset"),
        ("post", "/api/v1/me/email"),
        ("post", "/api/v1/inventories/{inv}/ai/ask"),
        ("post", "/api/v1/inventories/{inv}/items"),
        ("patch", "/api/v1/inventories/{inv}/items/{id}"),
        ("post", "/api/v1/inventories/{inv}/ai/draft"),
        ("post", "/api/v1/inventories/{inv}/ai/find"),
    ];
    for (method, path) in budgeted {
        let responses = &doc["paths"][path][method]["responses"];
        let unavailable = &responses["503"];
        assert!(
            unavailable["description"]
                .as_str()
                .is_some_and(|d| d.starts_with("unavailable")),
            "{method} {path} does not document 503 unavailable"
        );
        assert!(
            unavailable["headers"]["Retry-After"].is_object(),
            "{method} {path}: the 503 must document Retry-After"
        );
    }
    for (method, path) in &budgeted[8..] {
        let too_large = doc["paths"][path][method]["responses"]["413"]["description"]
            .as_str()
            .unwrap_or_default();
        assert!(
            too_large.contains("8 000 000 pixels"),
            "{method} {path}: the 413 must name the pixel budget, not only the byte limit: {too_large}"
        );
    }
}

/// True when `schema` admits an explicit JSON `null`. utoipa writes that two ways: a scalar gets
/// `"type": ["string", "null"]`, a `$ref` gets a `oneOf` with a `{"type": "null"}` branch beside
/// it, and a client reading only one of the two forms would misread half the document.
fn accepts_null(schema: &serde_json::Value) -> bool {
    let type_says = match &schema["type"] {
        serde_json::Value::String(t) => t == "null",
        serde_json::Value::Array(ts) => ts.iter().any(|t| t == "null"),
        _ => false,
    };
    let branch_says = ["oneOf", "anyOf"].iter().any(|key| {
        schema[key]
            .as_array()
            .is_some_and(|branches| branches.iter().any(accepts_null))
    });
    type_says || branch_says
}

/// Spec section 9: `null` is a value for `parent_id`, `image` and `number` -- the root, no image,
/// and no custom number (the counter's, on create; none at all, on update) -- and a 422 on the
/// other five fields, on `POST` and `PATCH` alike. Three statements have to agree
/// about that: the API's answer, the property's nullability in the document, and the prose on the
/// schema that carries the properties. They did not. `UpdateItem`'s description said "only
/// `parent_id` takes it as a value" while the `image` property beside it said "`null` removes the
/// image", so a client believing the schema could not remove an image and a client believing the
/// property could.
#[sqlx::test]
async fn the_item_schemas_mark_exactly_the_fields_that_take_an_explicit_null(pool: PgPool) {
    const TAKES_NULL: [&str; 3] = ["parent_id", "image", "number"];
    const REFUSES_NULL: [&str; 5] = ["name", "description", "quantity", "tags", "properties"];

    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let items = format!("/inventories/{}/items", s.inventory_id);
    let id = app
        .post(&items, &s.token, serde_json::json!({ "name": "Box" }))
        .await
        .expect(StatusCode::CREATED)
        .id();

    for field in TAKES_NULL.iter().chain(REFUSES_NULL.iter()) {
        let takes_null = TAKES_NULL.contains(field);
        // `name` is the one field a create may not omit, so the create body carries it and then
        // has it overwritten when it is the field under test.
        let mut create = serde_json::Map::new();
        create.insert("name".to_owned(), serde_json::json!("Box"));
        create.insert((*field).to_owned(), serde_json::Value::Null);
        let mut patch = serde_json::Map::new();
        patch.insert((*field).to_owned(), serde_json::Value::Null);
        for (schema_name, res) in [
            (
                "CreateItem",
                app.post(&items, &s.token, serde_json::Value::Object(create))
                    .await,
            ),
            (
                "UpdateItem",
                app.patch(
                    &format!("{items}/{id}"),
                    &s.token,
                    serde_json::Value::Object(patch),
                )
                .await,
            ),
        ] {
            let accepted = res.status.is_success();
            assert_eq!(
                accepted,
                takes_null,
                "{schema_name}.{field}: section 9 says null is {}, the API answered {}: {}",
                if takes_null { "a value" } else { "a 422" },
                res.status,
                res.text()
            );
            if !accepted {
                expect_field(&res, field);
            }
            let property = &doc["components"]["schemas"][schema_name]["properties"][field];
            assert!(!property.is_null(), "{schema_name} has no {field} property");
            assert_eq!(
                accepts_null(property),
                accepted,
                "{schema_name}.{field}: the document says nullable={}, the API answered {}",
                accepts_null(property),
                res.status
            );
        }
    }

    // And the prose on the schema has to name the same pair the properties do. Nothing else in
    // this test reads the description, so nothing else would have caught it contradicting them.
    for schema_name in ["CreateItem", "UpdateItem"] {
        let described = doc["components"]["schemas"][schema_name]["description"]
            .as_str()
            .unwrap_or_default();
        for field in TAKES_NULL {
            assert!(
                names(described, field),
                "{schema_name}: {field} takes an explicit null, but the schema description does not say so: {described:?}"
            );
        }
    }
}

/// Spec section 9, "Numbers", as a generated client reads it: the item's number on every item and
/// on both item writes, the numbering settings on the inventory and on its write, and `numbering`
/// as the two values the API accepts. The committed Kotlin and TypeScript clients are generated
/// from exactly these properties, so a field missing here is a field no client can send or see.
#[sqlx::test]
async fn the_numbering_fields_are_in_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let schemas = &doc["components"]["schemas"];
    for (schema, field) in [
        ("ItemDto", "number"),
        ("CreateItem", "number"),
        ("UpdateItem", "number"),
        ("InventorySummary", "numbering"),
        ("InventorySummary", "next_number"),
        ("InventorySummary", "reuse_numbers"),
        ("InventoryWrite", "numbering"),
        ("InventoryWrite", "next_number"),
        ("InventoryWrite", "reuse_numbers"),
    ] {
        assert!(
            schemas[schema]["properties"][field].is_object(),
            "{schema} has no {field}"
        );
    }
    for write in ["CreateItem", "UpdateItem"] {
        assert_eq!(schemas[write]["properties"]["number"]["maxLength"], 64);
    }
    for schema in ["InventorySummary", "InventoryWrite"] {
        let next = &schemas[schema]["properties"]["next_number"];
        assert_eq!(next["minimum"], 0, "{schema}");
        assert_eq!(next["maximum"], 1_000_000, "{schema}");
    }
    assert_eq!(
        schemas["Numbering"]["enum"],
        serde_json::json!(["auto", "off"])
    );
    let required = schemas["InventoryWrite"]["required"].as_array().unwrap();
    assert_eq!(
        required,
        &[serde_json::json!("name")],
        "only the name is required"
    );
}

/// axum's `Path` extractor percent-decodes a `String` segment and rejects the request before the
/// handler runs when the result is not UTF-8, which the error layer maps to 400 `bad_request` --
/// the "unparsable path value" row of spec section 11. `%FF` is the shape: a legal URI escape and
/// not a legal UTF-8 sequence. Three operations take such a segment and documented no 400 at all,
/// so a generated client had no branch for a status it can be sent. The document now lists it;
/// this is what holds the document to the behaviour.
#[sqlx::test]
async fn a_path_segment_that_is_not_utf8_is_a_documented_400(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let targets = [
        ("GET", "/api/v1/invites/%FF".to_owned()),
        ("POST", "/api/v1/invites/%FF/accept".to_owned()),
        ("GET", "/api/v1/lookup/%FF".to_owned()),
        (
            "GET",
            format!("/api/v1/inventories/{}/lookup/%FF", s.inventory_id),
        ),
    ];
    for (method, path) in &targets {
        let res = app.req(method, path, Some(&s.token), None).await;
        assert_eq!(
            res.status,
            StatusCode::BAD_REQUEST,
            "{method} {path}: {}",
            res.text()
        );
        assert_eq!(res.code(), "bad_request", "{method} {path}");
    }
}

/// Two answers are possible on every operation that takes a bearer and are stated once, on the
/// document, rather than on forty responses: a client reads them from `info.description`.
#[sqlx::test]
async fn the_extractor_wide_answers_are_stated_on_the_document(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    for reason in ["token_expired", "token_read_only"] {
        assert!(
            names(description, reason),
            "info.description does not mention {reason}"
        );
    }
}

/// Two rules the document states once, in `info.description`, because they hold on every
/// operation rather than on one (issue #315): a `maxLength` counts short text as sent, and a query
/// parameter an operation does not declare is ignored.
///
/// The second is also kept here, on operations that declare parameters and on one that declares
/// none; `tests/images.rs` keeps it on the image route, where the fuzz job found it and where a
/// client is likeliest to add one. Schemathesis reads an operation's parameter list as closed and
/// sends an undeclared one as negative data; this API reads it as open, the way it reads a JSON
/// body, and `scripts/schemathesis.toml` says so to the fuzzer with `allow-extra-parameters`.
/// Mutation (M2b): delete the query-parameter paragraph from `info.description` in
/// `src/openapi.rs` -> the first assertion fails.
#[sqlx::test]
async fn an_undeclared_query_parameter_is_ignored_and_the_document_says_so(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let description = doc["info"]["description"].as_str().unwrap_or_default();
    for rule in [
        "A query parameter that an operation does not declare is ignored, on every operation",
        "Its `maxLength` counts the value as sent",
    ] {
        assert!(
            description.contains(rule),
            "info.description does not state: {rule}"
        );
    }

    // The fuzz job's own parameter, repeated and carrying a C0 control character, beside a cache
    // key of the kind a client would really add.
    let extra = "cache=1&O=%F2%BF%8D%96%F1%BF%84%8F&O=%15";
    let inv = s.inventory_id;
    for path in [
        "/me".to_owned(),
        format!("/inventories/{inv}/items?limit=5"),
        "/me/ai".to_owned(),
    ] {
        let plain = app.get(&path, &s.token).await.expect(StatusCode::OK);
        let joiner = if path.contains('?') { '&' } else { '?' };
        let with_extra = app
            .get(&format!("{path}{joiner}{extra}"), &s.token)
            .await
            .expect(StatusCode::OK);
        assert_eq!(plain.json(), with_extra.json(), "{path}");
    }
}

/// A capability flag says the route WORKS, not that the code means to. This is the test that
/// makes each flip a forced move: it asserts the flag and its route TOGETHER, so they cannot drift
/// apart in either direction.
///
/// Both flags have flipped now. `smart_search` is `TALDRO_EMBEDDINGS`, because `GET /search`
/// answers for real and needs no provider -- a server with no AI at all still searches by meaning,
/// because embeddings are computed here and never leave. `ask` is `state.ai.is_some()`, because
/// `POST /ai/ask` answers for real. Until it did, this test asserted the opposite pair and is what
/// would have caught the flag being flipped a PR early, when a client drawing a chat against this
/// document would have drawn a broken one.
/// Mutation: pin `ask` back to a literal `false` -> the flag assertion fails while its route below
/// still answers 200.
#[sqlx::test]
async fn ask_is_true_where_its_route_answers(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let ai = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json()["ai"]
        .clone();
    assert_eq!(ai["drafts"], true, "slice 1 shipped this one");
    assert_eq!(ai["ask"], true, "and the route below answers");
    assert_eq!(ai["find"], true, "and so does the find below (#342)");
    assert_eq!(
        ai["smart_search"], false,
        "Config::for_tests has embeddings off, and the flag follows the configuration"
    );

    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    create_item(
        &app,
        &s,
        inv,
        serde_json::json!({ "name": "Cordless drill", "quantity": 1 }),
    )
    .await;
    app.ai()
        .set_answer(r#"{"answer":"In the garage.","item_ids":[]}"#);
    let res = app
        .req(
            "POST",
            &format!("/api/v1/inventories/{inv}/ai/ask"),
            Some(&s.token),
            Some(serde_json::json!({"question": "where is the drill?"})),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::OK,
        "the flag is true, so the route must answer: {}",
        res.text()
    );
    assert_eq!(res.json()["answer"], "In the garage.");

    // The third flag, and the newest (#342). `ai.find` has been true since the contract PR, when
    // the route still answered 501 -- Decided question 11, the one place the pair was allowed to
    // be out of step, and it is in step from here on.
    //
    // `succeed()` first: the ask above left the fake answering an ASK, and a find asks for a
    // DRAFT with the draft's own schema. Without it the provider's answer parses as nothing and
    // the route answers 502 -- which is the route working, not the flag being wrong.
    app.ai().succeed();
    let res = app
        .req(
            "POST",
            &format!("/api/v1/inventories/{inv}/ai/find"),
            Some(&s.token),
            Some(serde_json::json!({
                "image": { "base64": png_base64(), "mime": "image/png" }
            })),
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::OK,
        "ai.find is true, so the route must answer: {}",
        res.text()
    );
    let answer = res.json();
    // Embeddings are off in `Config::for_tests`, so this server answers from words and never
    // claims -- and it still answers, which is the half of the rule the flag is about.
    assert_eq!(answer["matched"], serde_json::json!("words"));
    assert_eq!(answer["sure"], serde_json::json!(false));

    // And the document no longer promises a 501 anywhere on the six routes that used to answer
    // one, `ai/find` included since PR F5. A flag that is true beside a documented 501 is the
    // drift this pair exists to catch.
    // Mutation: put the `501` row back into `find.rs`'s annotation -> the `ai/find` line fails
    // with "post /api/v1/inventories/{inv}/ai/find still documents a 501".
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    for (path, method) in [
        ("/api/v1/inventories/{inv}/ai/ask", "post"),
        ("/api/v1/inventories/{inv}/ai/threads", "get"),
        ("/api/v1/inventories/{inv}/ai/threads", "delete"),
        ("/api/v1/inventories/{inv}/ai/threads/{id}", "get"),
        ("/api/v1/inventories/{inv}/ai/threads/{id}", "delete"),
        ("/api/v1/inventories/{inv}/ai/find", "post"),
    ] {
        let responses = &doc["paths"][path][method]["responses"];
        assert!(
            responses.is_object(),
            "{method} {path} is not in the document at all"
        );
        assert!(
            responses["501"].is_null(),
            "{method} {path} still documents a 501"
        );
    }
}

/// The other half of the rule, and the one that proves a flip really happened: with embeddings on,
/// `smart_search` is true AND `GET /search` answers 200. Its own test because it needs its own
/// database — two `bootstrap`s against one pool register the same address twice.
/// Mutation: pin `smart_search` back to a literal `false` -> the flag assertion fails while the
/// route below still answers 200, which is the drift this pair exists to catch.
#[sqlx::test]
async fn smart_search_is_true_where_the_route_answers(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings_config(
        pool,
        Config {
            embeddings: true,
            ..Config::for_tests_with_ai()
        },
        taldro::ai::embed::fake::FakeEmbedder::new(),
    );
    let ai = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json()["ai"]
        .clone();
    assert_eq!(
        ai["smart_search"], true,
        "embeddings on, and the route answers"
    );
    let s = bootstrap(&app).await;
    let res = app
        .get(
            &format!("/inventories/{}/search?q=drill", s.inventory_id),
            &s.token,
        )
        .await;
    assert_eq!(res.status, StatusCode::OK, "and it really answers");
}

/// Actions from Ask taldro (#460), as a generated client reads them: an answer and a thread turn
/// MAY carry a proposal and usually do not, so `proposal` is nullable and not required on both --
/// a client that made it required would fail to decode every answer a viewer gets -- and
/// `ai.actions` is a plain boolean every server sends.
/// Mutation: drop `proposal` from `AskAnswer` -> the first assertion fails.
#[sqlx::test]
async fn a_proposal_is_nullable_on_an_answer_and_a_turn(pool: PgPool) {
    let app = App::new(pool);
    let doc = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let schemas = &doc["components"]["schemas"];
    for owner in ["AskAnswer", "ThreadMessage"] {
        let proposal = &schemas[owner]["properties"]["proposal"];
        assert!(proposal.is_object(), "{owner} has no proposal");
        assert!(accepts_null(proposal), "{owner}.proposal is not nullable");
        let required = schemas[owner]["required"].as_array().unwrap();
        assert!(
            !required.iter().any(|r| r == "proposal"),
            "{owner}.proposal must not be required"
        );
    }
    assert_eq!(
        schemas["AiInfo"]["properties"]["actions"]["type"],
        "boolean"
    );
    assert!(
        schemas["AiInfo"]["required"]
            .as_array()
            .unwrap()
            .iter()
            .any(|r| r == "actions")
    );
    for schema in ["ProposalView", "OpView", "ConfirmRequest", "UndoResult"] {
        assert!(schemas[schema].is_object(), "{schema} is not published");
    }
}
