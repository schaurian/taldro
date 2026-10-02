//! Every way this route says no, and the one way it must not.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;

/// No provider: the draft's own answer, so a client that already words `ai_disabled` needs
/// nothing new. `GET /server`'s `ai.find` means the option is not drawn at all, and this is
/// what a stale client gets.
#[sqlx::test]
async fn a_server_without_ai_refuses_a_find_the_way_it_refuses_a_draft(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let e = app
        .post(
            &format!("/inventories/{}/ai/find", s.inventory_id),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::SERVICE_UNAVAILABLE)
        .json();
    assert_eq!(e["error"]["details"]["reason"], json!("ai_disabled"));
}

/// THE rule this test exists for: a covering plan at its item limit still answers a find.
///
/// Finding what you already have is exactly what somebody at their limit needs most, and the
/// route saves nothing -- the refusal belongs where the CREATE is, and `ai/draft` already
/// carries it because a draft ends in a save. `ai/find` is in the item-limit guard's route
/// table as a `Class::Exit`, beside `ai/ask`, and absent from it would default to `Class::Create`
/// and answer 403 here.
/// Mutation (MF8): `Class::Exit` -> `Class::Create` for `ai/find` in `plan::guard::ROUTES` ->
/// this fails with a 403 where the 200 is expected.
#[sqlx::test]
async fn a_full_plan_can_still_look_something_up(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.free_items = 1;
    let (app, _embedder) = App::with_ai_and_embeddings_config(
        pool,
        config,
        taldro::ai::embed::fake::FakeEmbedder::new(),
    );
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Kerzen", "description": "Haushaltskerzen" }),
    )
    .await;
    app.settle_embeddings().await;

    // The limit is real: a second item is refused.
    let res = app
        .post(
            &format!("/inventories/{inv}/items"),
            &s.token,
            json!({ "name": "Bohrmaschine" }),
        )
        .await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        json!("plan_items_exceeded")
    );

    // And the find still works.
    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
}

/// A viewer may look something up, as a viewer may ask a question. The write it leads to is the
/// item routes' business and the clients gate it on `caps.write`.
#[sqlx::test]
async fn a_viewer_may_find(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.test", "viewer").await;
    app.post(
        &format!("/inventories/{}/ai/find", owner.inventory_id),
        &viewer.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
}

/// The image rules are the item rules, because it is the item's own `image` object -- and every
/// one of them bites BEFORE anything is reserved, which is the order the handler is written in.
/// Mutation: move `ledger::reserve` above the decode -> the `ai_usage` count assertion fails.
#[sqlx::test]
async fn the_photograph_obeys_the_item_rules(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    let cases = [
        (
            json!({ "image": { "base64": "not base64!!" } }),
            StatusCode::BAD_REQUEST,
        ),
        (
            json!({ "image": { "base64": "R0lGODlhAQABAAAAACw=" } }),
            StatusCode::UNSUPPORTED_MEDIA_TYPE,
        ),
        (
            json!({ "image": { "base64": "A".repeat(4 * (Config::for_tests().max_image_bytes + 1024) / 3) } }),
            StatusCode::PAYLOAD_TOO_LARGE,
        ),
    ];
    for (body, status) in cases {
        let res = app.post(&path, &s.token, body).await;
        assert_eq!(res.status, status, "{}", res.text());
    }
    assert_eq!(
        app.ai().calls(),
        0,
        "no provider call for an image this API would not store"
    );
    assert_eq!(
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
            .fetch_one(&pool)
            .await
            .unwrap(),
        0,
        "and nothing was reserved for any of the three"
    );
}

/// `TALDRO_EMBEDDINGS=off`: the route answers from the word search, says which half answered,
/// and NEVER claims. A self-hosted instance without pgvector gets "could be one of these" and
/// never a false "looks like".
/// Mutation (MF6's route-level twin): `decide` applied to the word path -> `candidates` is
/// empty (an RRF score is 0.0164, below `FLOOR`) and the first assertion fails.
#[sqlx::test]
async fn without_embeddings_a_find_answers_from_words_and_never_claims(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    // `fake::CANNED_DRAFT` names a "Cordless drill", so a word match exists for it.
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Cordless drill", "description": "An 18 V drill" }),
    )
    .await;

    let body = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 1, "{body}");
    assert_eq!(body["matched"], json!("words"));
    assert_eq!(body["sure"], json!(false), "the word half never claims");
    // And `GET /server` told the client so before it drew anything.
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["smart_search"], json!(false));
    assert_eq!(info["ai"]["find"], json!(true));
}
