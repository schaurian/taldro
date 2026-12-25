//! `POST /inventories/{inv}/ai/draft`: who may ask, what the image rules are, what a provider
//! failure looks like, and the ledger row every call leaves behind.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::provider::Usage;
use taldro::config::Config;
use uuid::Uuid;

fn body() -> Value {
    json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/ai/draft")
}

async fn rows(pool: &PgPool) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The happy path, end to end: the draft the provider produced, normalised by this API's rules,
/// with the model and the generic label the server configured -- and exactly one ledger row
/// carrying the provider's own token counts.
/// Mutation: drop the `settle` call -> the `input_tokens` assertion reads 0, not 1234.
#[sqlx::test]
async fn a_photo_becomes_a_draft_and_one_ledger_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let draft = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(draft["name"], "Cordless drill");
    assert_eq!(draft["model"], "fake-vision");
    assert_eq!(draft["generic"], true);
    assert_eq!(
        draft["properties"].as_object().unwrap().len(),
        5,
        "the fake drafts six properties; at most five reach a client"
    );
    assert_eq!(draft["tags"], json!(["tool", "power", "cordless"]));
    assert_eq!(draft["serial"], "SN-4711");
    assert_eq!(app.ai().calls(), 1);

    let row = sqlx::query_as::<
        _,
        (
            Option<Uuid>,
            Option<Uuid>,
            String,
            String,
            String,
            i32,
            i32,
            Option<i64>,
            bool,
        ),
    >(
        "select user_id, inventory_id, kind, provider, model, input_tokens, output_tokens,
                cost_micro_usd, taste from ai_usage",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(row.0, Some(s.user_id));
    assert_eq!(row.1, Some(s.inventory_id));
    assert_eq!(row.2, "draft");
    assert_eq!(row.3, "fake");
    assert_eq!(row.4, "fake-vision");
    assert_eq!(
        row.5, 1234,
        "the provider's own input count, not one this API computed"
    );
    assert_eq!(row.6, 87);
    assert_eq!(
        row.7, None,
        "no price list is configured, so the cost is unknown"
    );
    assert!(!row.8, "an `all` instance spends no taste allowance");
}

/// The photo that reaches the provider is the file that was uploaded: not a thumbnail, not a
/// re-encode, and typed by what its own bytes say rather than by what the client claimed.
/// Mutation: send the thumbnail instead -> the byte-equality assertion fails.
#[sqlx::test]
async fn the_provider_is_handed_the_uploaded_file(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let uploaded = png_base64();
    app.post(
        &path(s.inventory_id),
        &s.token,
        json!({ "image": { "base64": uploaded, "mime": "image/jpeg" } }),
    )
    .await
    .expect(StatusCode::OK);
    let (mime, bytes) = app.ai().last_photo().expect("the provider was called");
    assert_eq!(
        mime, "image/png",
        "the type is sniffed, never the client's word"
    );
    use base64::Engine;
    assert_eq!(
        base64::engine::general_purpose::STANDARD.encode(&bytes),
        uploaded,
        "the bytes the provider saw are the bytes that were uploaded"
    );
}

/// A 2000x1000 PNG, solid, so it is small on the wire and large in pixels.
fn wide_png_base64() -> String {
    let img = taldro::image::RgbImage::from_pixel(2000, 1000, taldro::image::Rgb([200, 30, 30]));
    let mut buf = std::io::Cursor::new(Vec::new());
    img.write_to(&mut buf, taldro::image::ImageFormat::Png)
        .unwrap();
    use base64::Engine;
    base64::engine::general_purpose::STANDARD.encode(buf.into_inner())
}

/// `TALDRO_AI_IMAGE_MAX_EDGE`: a photograph over the edge reaches the provider of a draft AND of a
/// find as a JPEG whose long edge is the edge, aspect kept; with the setting off the same upload
/// goes byte for byte -- the next test. (Under the edge it goes as uploaded too: the test above.)
/// Mutation: `photo_for_provider` ignores `max_edge` -> the draft's mime assertion reads
/// `image/png`. Mutation: find decodes its own photo again instead of calling
/// `photo_for_provider` -> the find's dimensions assertion fails on 2000x1000.
#[sqlx::test]
async fn a_photo_over_the_edge_is_shrunk_before_the_provider_sees_it(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("AI on").image_max_edge = Some(1280);
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let wide = wide_png_base64();
    let body = json!({ "image": { "base64": wide, "mime": "image/png" } });
    for route in ["draft", "find"] {
        app.post(
            &format!("/inventories/{}/ai/{route}", s.inventory_id),
            &s.token,
            body.clone(),
        )
        .await
        .expect(StatusCode::OK);
        let (mime, bytes) = app.ai().last_photo().expect("the provider was called");
        assert_eq!(mime, "image/jpeg", "{route}");
        let sent = taldro::image::load_from_memory(&bytes).expect("a JPEG");
        assert_eq!((sent.width(), sent.height()), (1280, 640), "{route}");
    }
}

/// `TALDRO_AI_IMAGE_MAX_EDGE=off` (Anthropic's default): the same large upload goes byte for byte.
/// Mutation: shrink whatever the setting (`unwrap_or(1280)`) -> the mime assertion reads
/// `image/jpeg`.
#[sqlx::test]
async fn with_the_edge_off_a_large_photo_goes_as_uploaded(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("AI on").image_max_edge = None;
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let wide = wide_png_base64();
    let body = json!({ "image": { "base64": wide, "mime": "image/png" } });
    app.post(&path(s.inventory_id), &s.token, body)
        .await
        .expect(StatusCode::OK);
    let (mime, bytes) = app.ai().last_photo().expect("the provider was called");
    assert_eq!(mime, "image/png", "off sends the upload as it is");
    use base64::Engine;
    assert_eq!(
        base64::engine::general_purpose::STANDARD.encode(&bytes),
        wide
    );
}

/// A server with no provider offers nothing: 503 with the reason a client reads, no provider call
/// and no row. This is the "unset means no behaviour change" rule at its sharpest.
/// Mutation: drop the `ok_or(AppError::AiDisabled)` -> the handler panics or answers 500, and the
/// `assert_eq!(res.json()["error"]["details"]["reason"], "ai_disabled")` fails.
#[sqlx::test]
async fn without_a_provider_the_route_is_503_ai_disabled(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.code(), "unavailable");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_disabled");
    assert_eq!(res.headers["retry-after"], "1");
    assert_eq!(rows(&pool).await, 0, "a server with no AI writes no ledger");
}

/// Drafting is a write in everything but name: it spends the instance's money and fills a form
/// somebody is about to save. A viewer may not.
/// Mutation: `Member<Viewer>` -> the viewer's 403 becomes a 200 and the first assertion fails.
#[sqlx::test]
async fn a_viewer_may_not_draft_and_a_stranger_sees_no_inventory(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let viewer = direct_member(&pool, s.inventory_id, "viewer@example.com", "viewer").await;
    let res = app.post(&path(s.inventory_id), &viewer.token, body()).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.code(), "forbidden");
    let editor = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    app.post(&path(s.inventory_id), &editor.token, body())
        .await
        .expect(StatusCode::OK);
    let elsewhere = create_inventory(&app, &s, "Shed").await;
    let res = app.post(&path(elsewhere), &viewer.token, body()).await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a non-member is told nothing exists"
    );
    assert_eq!(
        app.ai().calls(),
        1,
        "only the editor's call reached the provider"
    );
}

/// The image rules are the item endpoints' rules, and they apply before anything is reserved or
/// spent: a body that is not base64 is a 400, a GIF is a 415, a file past the byte limit is a 413.
/// Mutation: skip `probe` -> the GIF is handed to the provider and the 415 assertion fails.
#[sqlx::test]
async fn the_image_limits_are_the_item_limits_and_they_bite_first(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    let cases = [
        (
            json!({"image": {"base64": "not base64!!"}}),
            StatusCode::BAD_REQUEST,
        ),
        (
            json!({"image": {"base64": "R0lGODlhAQABAAAAACw="}}),
            StatusCode::UNSUPPORTED_MEDIA_TYPE,
        ),
        (
            json!({"image": {"base64": "A".repeat(4 * (Config::for_tests().max_image_bytes + 1024) / 3)}}),
            StatusCode::PAYLOAD_TOO_LARGE,
        ),
    ];
    for (body, status) in cases {
        let res = app.post(&path(s.inventory_id), &s.token, body).await;
        assert_eq!(res.status, status, "{}", res.text());
    }
    assert_eq!(
        app.ai().calls(),
        0,
        "no provider call for an image this API would not store"
    );
    assert_eq!(rows(&pool).await, 0, "and no reservation either");
}

/// A provider that answered and did not draft: 502 with the spec's reason, nothing of the
/// provider's own words in the body, and -- because those tokens were spent -- a settled row.
/// Mutation: answer `AppError::Internal` -> the `bad_gateway` assertion fails.
#[sqlx::test]
async fn a_billed_upstream_failure_is_502_and_still_costs_a_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().fail_upstream(
        "quota exceeded for organisation acme, contact sales@example.com",
        Some(Usage {
            input_tokens: 1200,
            output_tokens: 4,
        }),
    );
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.code(), "bad_gateway");
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    let text = res.text();
    assert!(
        !text.contains("acme") && !text.contains("sales@"),
        "nothing of the provider is echoed: {text}"
    );
    let (input, output) =
        sqlx::query_as::<_, (i32, i32)>("select input_tokens, output_tokens from ai_usage")
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        (input, output),
        (1200, 4),
        "tokens were spent, so the ledger says so"
    );
}

/// A request the provider never accepted costs nothing: a status it refused with leaves no row
/// at all, so nobody's allowance pays for a provider that was down.
/// Mutation: settle the `AiError::Refused` arm of `ledger::settle_failure` instead of releasing
/// it -> `assert_eq!(rows(&pool).await, 0, ...)` reads 1.
#[sqlx::test]
async fn a_refused_request_leaves_no_row(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().fail_refused("the provider answered 503");
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(
        rows(&pool).await,
        0,
        "the request was never accepted, so nothing is charged"
    );
}

/// **MUST-RUN mutation.** A timeout is NOT a free call. The request went out; a non-streaming
/// request the client gave up on at 25 s has usually been generated, and generated tokens are
/// billed whether or not anyone read them. So the row stays -- counted against both allowances --
/// and says the cost is UNKNOWN rather than zero.
/// Mutation: `AiError::Timeout(_) => release(pool, id).await` in `ledger::settle_failure` ->
/// `assert_eq!(rows(&pool).await, 1, ...)` reads 0.
#[sqlx::test]
async fn a_timeout_keeps_a_counted_row_whose_cost_is_unknown(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().fail_timeout();
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(
        rows(&pool).await,
        1,
        "the provider had the request; the action is spent"
    );
    let (outcome, input, output, cost) = sqlx::query_as::<_, (String, i32, i32, Option<i64>)>(
        "select outcome, input_tokens, output_tokens, cost_micro_usd from ai_usage",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(outcome, "timeout", "and the ledger says what is known");
    assert_eq!((input, output), (0, 0));
    assert_eq!(cost, None, "unknown is not the same statement as free");
}

/// A 2xx whose body is not an answer is the same case as a timeout: the provider accepted the
/// request and produced something, and what it charged for that is unknown.
/// Mutation: release on `Upstream { usage: None }` -> the row count reads 0.
#[sqlx::test]
async fn a_2xx_that_does_not_parse_keeps_a_row_marked_unparsed(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai()
        .fail_upstream("the answer is not a Messages response", None);
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    let outcome = sqlx::query_scalar::<_, String>("select outcome from ai_usage")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(outcome, "unparsed");
}

/// **MUST-RUN mutations (#304).** A 200 whose text is not the JSON the draft schema asked for is
/// settled exactly as the ask handler settles one -- through the same function: kept, counted
/// against the lifetime allowance and the daily cap, the provider's own tokens and their cost on
/// the row, and the word `unparsed`. It used to be `ok`.
/// Mutation A: `ledger::settle_answer` releases the row for an `Unparsed` read -> the rows
/// assertion reads `[]`. Mutation B: it writes `Outcome::Ok` for one -> the word reads "ok" here
/// and in `ai_ask::a_reply_that_is_not_an_answer_is_kept_counted_and_unparsed` at once.
#[sqlx::test]
async fn a_reply_that_is_not_a_draft_is_kept_counted_and_unparsed(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = taldro::config::AiAccess::Taste;
    ai.taste_actions = 3;
    ai.taste_daily_cap = 1;
    ai.price_input = Some(taldro::config::parse_price("2").unwrap());
    ai.price_output = Some(taldro::config::parse_price("10").unwrap());
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    app.ai()
        .set_body("I see a green cordless drill on a workbench.");

    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_provider");
    assert!(
        !res.text().contains("workbench"),
        "what the provider wrote is not echoed: {}",
        res.text()
    );
    let rows: Vec<(String, i32, i32, Option<i64>)> =
        sqlx::query_as("select outcome, input_tokens, output_tokens, cost_micro_usd from ai_usage")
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
    app.ai().succeed();
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(
        res.status,
        StatusCode::SERVICE_UNAVAILABLE,
        "{}",
        res.text()
    );
    assert_eq!(res.json()["error"]["details"]["reason"], "ai_busy");
}

/// **Finding 9.** "A draft never proposes a location" was a sentence in the prompt and nothing
/// else -- a request to a third party, held by nothing this server controls. A photograph cannot
/// show where a thing belongs, so any location a model offers is invented, and an invented
/// location is the most expensive wrong field an inventory can carry: the person who trusts it
/// looks in the wrong place and concludes the thing is lost.
/// Mutation: drop the `LOCATION_KEYS` skip in `draft::normalise` -> `location` and `raum` are in
/// the draft's properties and the first assertion fails.
/// And the other half of the rule, that the list matches a key WHOLE: make it a substring test
/// (`LOCATION_KEYS.iter().any(|k| key.contains(k))`) -> `raumgewicht` is eaten with `raum` and the
/// property count is 3, not 4.
#[sqlx::test]
async fn a_draft_never_proposes_a_location_whatever_the_provider_says(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().set_body(
        r#"{"name":"Cordless drill",
            "properties":{"Location":"Garage / Shelf B","raum":"Keller","shelf":"B",
                          "Where":"in the blue box","brand":"Bosch","weight":"1.2 kg",
                          "raumgewicht":"280 g/m2","dishwasher":"no"},
            "tags":[],"confidence":0.8,"from_image":["name"]}"#,
    );
    let draft = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    let properties = draft["properties"].as_object().expect("an object");
    let offered: Vec<&String> = properties.keys().collect();
    for key in ["location", "raum", "shelf", "where"] {
        assert!(
            !properties.contains_key(key),
            "a draft proposed {key}: {offered:?}"
        );
    }
    // And the properties that are facts about the THING are still there, so this is a filter and
    // not a wholesale refusal -- and it matches a key WHOLE. `raumgewicht` contains `raum` and is
    // the drill case's density, not a claim about where the drill is; `dishwasher` is the example
    // the list's own comment gives. A prefix or substring match would eat both.
    assert_eq!(properties.len(), 4, "{offered:?}");
    assert_eq!(properties["brand"], "Bosch");
    assert_eq!(properties["weight"], "1.2 kg");
    assert_eq!(properties["raumgewicht"], "280 g/m2", "{offered:?}");
    assert_eq!(properties["dishwasher"], "no", "{offered:?}");
}

/// A draft with no name is a provider failure, not a form: there would be nothing to show and
/// nothing to correct.
/// Mutation: let `normalise`'s `Err` through as a 200 -> the status assertion fails.
#[sqlx::test]
async fn a_nameless_draft_is_an_upstream_failure(pool: PgPool) {
    let app = App::with_ai(pool.clone());
    let s = bootstrap(&app).await;
    app.ai().set_body(r#"{"name":"   "}"#);
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::BAD_GATEWAY, "{}", res.text());
    assert_eq!(
        rows(&pool).await,
        1,
        "the call was billed even though it drafted nothing"
    );
}

/// `TALDRO_AI_DRAFTS_PER_MIN` per user, and the 429 says when to come back both in the body and
/// in the header a client library reads.
/// Mutation: drop the `take` call -> the third request is a 200 and the status assertion fails.
#[sqlx::test]
async fn the_rate_limit_is_per_user_and_says_when_to_return(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").drafts_per_min = 2;
    let app = App::with_ai_config(pool.clone(), config);
    let s = bootstrap(&app).await;
    let other = direct_member(&pool, s.inventory_id, "editor@example.com", "editor").await;
    for _ in 0..2 {
        app.post(&path(s.inventory_id), &s.token, body())
            .await
            .expect(StatusCode::OK);
    }
    let res = app.post(&path(s.inventory_id), &s.token, body()).await;
    assert_eq!(res.status, StatusCode::TOO_MANY_REQUESTS, "{}", res.text());
    assert_eq!(res.code(), "rate_limited");
    let seconds = res.json()["error"]["details"]["retry_after_seconds"]
        .as_u64()
        .unwrap();
    assert!(
        (1..=60).contains(&seconds),
        "a minute's window, never zero: {seconds}"
    );
    assert_eq!(res.headers["retry-after"], seconds.to_string().as_str());
    assert_eq!(
        app.ai().calls(),
        2,
        "a refused request never reaches the provider"
    );
    app.post(&path(s.inventory_id), &other.token, body())
        .await
        .expect(StatusCode::OK);
    assert_eq!(app.ai().calls(), 3, "the limit is per user, not per server");
}
