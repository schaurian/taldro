//! Whose money a find spends, and when it is handed back. The rule of #293, on a second route.

use crate::common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use taldro::ai::provider::Usage;
use taldro::config::{AiAccess, Config};

async fn find_rows(pool: &PgPool) -> Vec<(String, String)> {
    sqlx::query_as::<_, (String, String)>("select kind, outcome from ai_usage order by id")
        .fetch_all(pool)
        .await
        .unwrap()
}

/// One row per call, under its own word, whatever came back.
///
/// Four outcomes, four rows, and not one of them free. `find` rather than `draft` because an
/// operator counting what the photographs cost has to be able to tell the two apart -- which
/// reusing `draft` would have hidden.
/// Mutation (MF2, MUST-RUN): reserve AFTER the provider call -> the timeout case writes no row
/// at all and the count assertion fails.
#[sqlx::test]
async fn one_ai_usage_row_per_call_kind_find_whatever_came_back(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::OK);

    app.ai().set_body("this is prose, not a draft");
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);

    app.ai().fail_upstream(
        "the model fell over",
        Some(Usage {
            input_tokens: 900,
            output_tokens: 0,
        }),
    );
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);

    app.ai().fail_timeout();
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);

    let rows = find_rows(&pool).await;
    assert_eq!(rows.len(), 4, "{rows:?}");
    assert!(rows.iter().all(|(kind, _)| kind == "find"), "{rows:?}");
    assert_eq!(
        rows.iter().map(|(_, o)| o.as_str()).collect::<Vec<_>>(),
        vec!["ok", "unparsed", "provider_error", "timeout"]
    );
}

/// The release rule, on this route: handed back ONLY when the provider never accepted the
/// request. Everything else was probably generated and probably billed, and a free way out of
/// an answer is one anybody could take on purpose.
/// Mutation (MF3, MUST-RUN): call `ledger::release` on every provider error -> the second
/// count assertion fails (three rows become none).
#[sqlx::test]
async fn a_provider_that_answered_keeps_the_action(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    // Refused: the provider never accepted it. The row goes; nobody paid for nothing.
    app.ai().fail_refused("no such model");
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);
    assert_eq!(
        find_rows(&pool).await.len(),
        0,
        "a refused request is released"
    );

    // Accepted, then failed three different ways. Every one of them is kept and counted.
    app.ai().fail_upstream(
        "fell over",
        Some(Usage {
            input_tokens: 900,
            output_tokens: 0,
        }),
    );
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);
    app.ai().fail_timeout();
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);
    app.ai().set_body("prose");
    app.post(&path, &s.token, photo_body())
        .await
        .expect(StatusCode::BAD_GATEWAY);
    assert_eq!(
        find_rows(&pool).await.len(),
        3,
        "an accepted request is never handed back"
    );
}

/// A find spends from the same counter a draft and a question spend from: one allowance, three
/// doors. A separate counter would let somebody photograph their way past a spent allowance.
#[sqlx::test]
async fn a_find_spends_the_same_taste_a_draft_spends(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 2;
    let (app, _embedder) = App::with_ai_and_embeddings_config(
        pool.clone(),
        config,
        taldro::ai::embed::fake::FakeEmbedder::new(),
    );
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;

    app.post(
        &format!("/inventories/{inv}/ai/draft"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    let e = app
        .post(
            &format!("/inventories/{inv}/ai/find"),
            &s.token,
            photo_body(),
        )
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(
        e["error"]["details"]["reason"],
        serde_json::json!("ai_allowance_used")
    );
    assert_eq!(
        app.ai().calls(),
        2,
        "a refused find never reaches the provider"
    );
}

/// One brake, not two. A person alternating a draft and a find is one person photographing at
/// one rate; two buckets of `TALDRO_AI_DRAFTS_PER_MIN` would let them photograph twice as fast.
/// Mutation: give `find` its own `UserLimiter` -> the 429 never arrives and the last assertion
/// fails.
#[sqlx::test]
async fn a_find_and_a_draft_share_one_brake(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("ai on").drafts_per_min = 2;
    let (app, _embedder) = App::with_ai_and_embeddings_config(
        pool,
        config,
        taldro::ai::embed::fake::FakeEmbedder::new(),
    );
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;

    app.post(
        &format!("/inventories/{inv}/ai/draft"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::TOO_MANY_REQUESTS);
}

/// The plan that covers the INVENTORY pays for a find in it -- not the finder's own standing. B
/// holds no plan; A's Teams plan covers A's inventory, so B's find there is A's plan's action.
/// Mutation (A1): reserve the find with no inventory (`ledger::reserve(.., None, Kind::Find)`) ->
/// nothing covers B, the find spends B's taste, and the attribution assertion fails.
#[sqlx::test]
async fn the_inventorys_plan_pays_for_a_find_in_it(pool: PgPool) {
    use taldro::plan::key::{Ai, Plan};
    use taldro::plan::testing::TestSigner;
    let signer = TestSigner::new();
    let mut config = plan::trusting(Config::for_tests_with_ai(), &signer);
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 25;
    let app = App::with_ai_config(pool.clone(), config);
    let a = bootstrap(&app).await;
    let b = direct_member(&pool, a.inventory_id, "b@example.com", "editor").await;
    let mut claims = signer.claims(Plan::Teams);
    claims.seats = 2;
    claims.ai = Some(Ai {
        per_seat: 10,
        pooled: true,
        gateway: true,
    });
    plan::hold(&pool, &signer, a.user_id, &claims).await;

    app.post(
        &format!("/inventories/{}/ai/find", a.inventory_id),
        &b.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);

    let (taste, subject, inventory): (bool, Option<String>, Option<uuid::Uuid>) = sqlx::query_as(
        "select taste, plan_subject, inventory_id from ai_usage where kind = 'find'",
    )
    .fetch_one(&pool)
    .await
    .unwrap();
    assert!(
        !taste,
        "a covered inventory never spends the finder's taste"
    );
    assert_eq!(subject.as_deref(), Some(claims.sub.as_str()));
    assert_eq!(inventory, Some(a.inventory_id));
}

/// A find is one of the free actions `GET /me/ai` counts down: a counter that skipped finds would
/// promise a person actions the next photograph would refuse.
/// Mutation (A2): add `and kind <> 'find'` to `ledger::taste_remaining`'s count -> 3 != 2.
#[sqlx::test]
async fn a_find_counts_down_the_free_actions_me_ai_shows(pool: PgPool) {
    let mut config = Config::for_tests_with_ai();
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = AiAccess::Taste;
    ai.taste_actions = 3;
    let app = App::with_ai_config(pool, config);
    let s = bootstrap(&app).await;
    let before = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(before["taste_remaining"], 3);

    app.post(
        &format!("/inventories/{}/ai/find", s.inventory_id),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);

    let after = app
        .get("/me/ai", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(after["taste_remaining"], 2, "a find costs one free action");
}
