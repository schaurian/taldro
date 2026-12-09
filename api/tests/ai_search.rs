//! `GET /inventories/{inv}/search`: the word list, the meaning list, and the merge.
//!
//! Not an AI route. No provider is dialled, nothing leaves this server and nothing is billed --
//! which is exactly why `TALDRO_EMBEDDINGS=off` narrows it rather than breaking it.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::ai::embed::fake::FakeEmbedder;
use taldro::config::Config;
use uuid::Uuid;

async fn named(app: &App, s: &Session, inventory_id: Uuid, name: &str) -> String {
    create_item(
        app,
        s,
        inventory_id,
        json!({ "name": name, "description": "", "quantity": 1 }),
    )
    .await
    .to_string()
}

/// Word matches come first and are labelled `word`; an item only the embedding found is labelled
/// `meaning` and sits beneath them. That order is the product decision, and it is the order the
/// clients render without sorting anything themselves.
/// Mutation: label every hit `meaning` in `fuse` -> the first `matched` assertion fails.
#[sqlx::test]
async fn words_first_then_meaning(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings_config(
        pool,
        Config::for_tests_with_ai(),
        FakeEmbedder::with_synonyms(&[("bohrmaschine", "drill"), ("akkuschrauber", "drill")]),
    );
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = named(&app, &s, inv, "Cordless drill").await;
    let akku = named(&app, &s, inv, "Akkuschrauber").await;
    let pot = named(&app, &s, inv, "Kochtopf").await;
    app.settle_embeddings().await;

    let body = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let hits = body["hits"].as_array().unwrap();
    assert_eq!(hits[0]["id"], drill, "the word match is first");
    assert_eq!(hits[0]["matched"], "word");
    assert!(hits[0]["path"].is_array(), "and carries its path");
    // The meaning half is a NEAREST-NEIGHBOUR query, so in an inventory of three items it returns
    // all three: `order by <=> limit k` has no notion of "too far", and giving it one would be an
    // absolute cosine threshold -- exactly the calibration decided question 9 rejects, and one
    // that demonstrably cannot work for this model (api/tests/embed_model.rs measures unrelated
    // same-language items at 0.71-0.78 and a RELEVANT cross-lingual one at 0.75). What is true
    // for every model and every corpus size is the ORDER, so that is what is asserted: the
    // synonym outranks the unrelated item among the meaning hits.
    let by_meaning: Vec<&str> = hits
        .iter()
        .filter(|h| h["matched"] == "meaning")
        .map(|h| h["id"].as_str().unwrap())
        .collect();
    let rank = |id: &str| by_meaning.iter().position(|h| *h == id);
    let akku_at = rank(&akku).expect("the synonym is found by meaning");
    if let Some(pot_at) = rank(&pot) {
        assert!(
            akku_at < pot_at,
            "the synonym must outrank the unrelated item: {by_meaning:?}"
        );
    }
}

/// **MUST-RUN mutation M1.** Retrieval is scoped to one inventory, twice over. A member of two
/// inventories searching in one must not see an item of the other, whatever the words say.
/// Mutation: delete `and e.inventory_id = $1` from `retrieve::meaning` -> the `there` assertion
/// fails.
#[sqlx::test]
async fn a_search_never_reaches_another_inventory(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let other = create_inventory(&app, &s, "The workshop").await;
    let here = named(&app, &s, s.inventory_id, "Cordless drill").await;
    let there = named(&app, &s, other, "Cordless drill").await;
    app.settle_embeddings().await;

    let body = app
        .get(
            &format!("/inventories/{}/search?q=drill", s.inventory_id),
            &s.token,
        )
        .await
        .expect(StatusCode::OK)
        .json();
    let ids: Vec<&str> = body["hits"]
        .as_array()
        .unwrap()
        .iter()
        .map(|h| h["id"].as_str().unwrap())
        .collect();
    assert!(ids.contains(&here.as_str()));
    assert!(
        !ids.contains(&there.as_str()),
        "the same name in another inventory this caller is a member of: {ids:?}"
    );
}

/// A trashed item is never a hit. Its embedding row is still there -- trash is reversible -- and
/// what keeps it out is the `deleted_at is null` join.
/// Mutation: drop `and i.deleted_at is null` from `retrieve::meaning` and the same predicate from
/// `hydrate` -> the empty assertion fails.
#[sqlx::test]
async fn a_trashed_item_is_not_a_hit(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = named(&app, &s, inv, "Cordless drill").await;
    app.settle_embeddings().await;
    app.delete(&format!("/inventories/{inv}/items/{id}"), &s.token)
        .await
        .expect(StatusCode::NO_CONTENT);

    let body = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        body["hits"].as_array().unwrap().is_empty(),
        "{:?}",
        body["hits"]
    );
    let row: i64 =
        sqlx::query_scalar("select count(*) from item_embeddings where item_id = $1::uuid")
            .bind(&id)
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(
        row, 1,
        "and its row is still there, because trash is reversible"
    );
}

/// With embeddings off the route still answers, and answers word matches. A server whose operator
/// switched the model off has a narrower search, not a broken one.
/// Mutation: return 503 when `state.embeddings` is None -> the 200 assertion fails.
#[sqlx::test]
async fn with_embeddings_off_search_still_answers_words(pool: PgPool) {
    let mut config = Config::for_tests();
    config.embeddings = false;
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let id = named(&app, &s, inv, "Cordless drill").await;

    let body = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let hits = body["hits"].as_array().unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0]["id"], id);
    assert_eq!(hits[0]["matched"], "word", "there is no other kind here");
}

/// A viewer may search -- reading is what this is -- and a non-member sees no inventory at all:
/// `404`, never `403`, like every other invisible resource in this API.
/// Mutation: require `Editor` -> the viewer row answers 403 and the first assertion fails.
#[sqlx::test]
async fn a_viewer_may_search_and_a_stranger_may_not(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    named(&app, &owner, inv, "Cordless drill").await;
    app.settle_embeddings().await;

    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let res = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &viewer.token)
        .await;
    assert_eq!(res.status, StatusCode::OK, "a viewer reads");

    let elsewhere = create_inventory(&app, &owner, "Somebody else's").await;
    let stranger = direct_member(&pool, elsewhere, "stranger@example.com", "owner").await;
    let res = app
        .get(
            &format!("/inventories/{inv}/search?q=drill"),
            &stranger.token,
        )
        .await;
    assert_eq!(
        res.status,
        StatusCode::NOT_FOUND,
        "a non-member sees no inventory, not a forbidden one"
    );
}

/// `q` and `limit` are validated like every other query parameter here, and the answer is a 422
/// that names the field.
/// Mutation: drop the `q` length check -> the 201-character row fails.
#[sqlx::test]
async fn an_empty_or_enormous_query_is_422(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let long = "x".repeat(201);
    for q in ["", "%20%20%20", &long] {
        let res = app
            .get(&format!("/inventories/{inv}/search?q={q}"), &s.token)
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "q = {q:?} must be refused"
        );
        assert_eq!(res.json()["error"]["code"], "validation_failed");
    }
    for limit in ["0", "51"] {
        let res = app
            .get(
                &format!("/inventories/{inv}/search?q=drill&limit={limit}"),
                &s.token,
            )
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "limit = {limit} must be refused"
        );
    }
}

/// **MUST-RUN M1, the half a single-predicate mutation cannot reach.**
///
/// The meaning path is scoped THREE times independently: `item_embeddings.inventory_id`, the join
/// to `items` for `i.inventory_id`, and again in `hydrate`. That is deliberate defence in depth --
/// this is the one rule here whose failure is a disclosure rather than a bug -- and it has a
/// consequence for testing: removing any ONE of the three changes no observable behaviour, because
/// the other two still hold. So `a_search_never_reaches_another_inventory` above cannot go red on a
/// single predicate, and neither can this test. What this test adds is the failure mode the
/// denormalised column actually invites: a row whose `inventory_id` DISAGREES with its item's.
/// With such a row present, each predicate is the one that excludes it in a different direction,
/// and the leak the three of them prevent is visible from both sides.
///
/// Mutation that goes red: remove all three scopes (`e.inventory_id = $1`, `i.inventory_id = $1`
/// and `hydrate`'s `inventory_id = $1`) -> searching the OTHER inventory returns the item.
#[sqlx::test]
async fn a_mismatched_embedding_row_leaks_in_neither_direction(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let here = s.inventory_id;
    let there = create_inventory(&app, &s, "The workshop").await;
    let id = named(&app, &s, here, "Cordless drill").await;
    app.settle_embeddings().await;

    // Corrupt the denormalised column: the row now claims to belong to the other inventory while
    // its item still belongs to this one. Nothing in the API can write this; it is what a bad
    // migration, a restored backup or a future bug would leave behind.
    sqlx::query("update item_embeddings set inventory_id = $1 where item_id = $2::uuid")
        .bind(there)
        .bind(&id)
        .execute(&pool)
        .await
        .unwrap();

    // From the OTHER inventory, where the embedding row now claims to live: the item is still not
    // reachable, because its item row says otherwise and `hydrate` says so again.
    let body = app
        .get(&format!("/inventories/{there}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let ids: Vec<&str> = body["hits"]
        .as_array()
        .unwrap()
        .iter()
        .map(|h| h["id"].as_str().unwrap())
        .collect();
    assert!(
        !ids.contains(&id.as_str()),
        "an embedding row claiming another inventory must not carry its item there: {ids:?}"
    );

    // And from its own inventory it is still found -- by word, because the meaning list now
    // excludes it on `e.inventory_id`. A corrupted vector row costs recall, never privacy.
    let body = app
        .get(&format!("/inventories/{here}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let hits = body["hits"].as_array().unwrap();
    assert_eq!(hits.len(), 1, "still found at home: {hits:?}");
    assert_eq!(hits[0]["id"], id);
    assert_eq!(
        hits[0]["matched"], "word",
        "and by word only, because the meaning list excluded the mismatched row"
    );
}

/// **Finding 4: the half the route cannot reach.** `retrieve::meaning` scopes twice --
/// `e.inventory_id = $1` on the embedding row's denormalised column, and `i.inventory_id = $1`
/// through the join to the item -- and `hydrate` scopes a third time. Through the HTTP route all
/// three hold at once, so deleting any single one of them changes nothing observable; the review
/// showed that M1's named mutation, `delete and e.inventory_id = $1`, does NOT go red, and the
/// join predicate -- whose loss WOULD leak an item into an inventory it does not belong to --
/// was covered by nothing at all.
///
/// So this test calls `meaning` directly, where the two predicates are alone, with the one row
/// that makes them disagree: an item that lives in B whose embedding row claims A.
///
/// Neither predicate is redundant, and each one is pinned by one assertion here:
/// - delete `i.inventory_id = $1` (the join) -> the row is a candidate for A, its `e` column says
///   A, and the FIRST assertion fails. That is the leak: B's item, in A's results.
/// - delete `e.inventory_id = $1` -> the row is a candidate for B, its item is in B, and the
///   SECOND assertion fails.
///
/// They are kept as defence in depth against the row itself, which nothing in the API can write
/// and which a bad migration, a restored backup or a future bug can leave behind.
#[sqlx::test]
async fn each_scope_of_the_meaning_query_holds_on_its_own(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let a = s.inventory_id;
    let b = create_inventory(&app, &s, "The workshop").await;
    let id = named(&app, &s, b, "Cordless drill").await;
    app.settle_embeddings().await;

    // The row now claims inventory A while its item still lives in inventory B.
    sqlx::query("update item_embeddings set inventory_id = $1 where item_id = $2::uuid")
        .bind(a)
        .bind(&id)
        .execute(&pool)
        .await
        .unwrap();

    let embeddings = app.state.embeddings.clone().expect("embeddings on");
    let text = taldro::ai::embed::query_text("drill");
    let vector = embeddings.embedder().embed_query(&text).expect("a vector");
    let item_id = Uuid::parse_str(&id).unwrap();

    let in_a = taldro::ai::retrieve::meaning(&pool, a, &vector, embeddings.embedder().model(), 10)
        .await
        .expect("the meaning list answers");
    assert!(
        !in_a.contains(&item_id),
        "the join predicate is what keeps B's item out of A's results: {in_a:?}"
    );

    let in_b = taldro::ai::retrieve::meaning(&pool, b, &vector, embeddings.embedder().model(), 10)
        .await
        .expect("the meaning list answers");
    assert!(
        !in_b.contains(&item_id),
        "and `e.inventory_id` is what keeps a row that disowned its inventory out of it: {in_b:?}"
    );

    // Not a test that passes because nothing matches: with the row honest, it is found.
    sqlx::query("update item_embeddings set inventory_id = $1 where item_id = $2::uuid")
        .bind(b)
        .bind(&id)
        .execute(&pool)
        .await
        .unwrap();
    let honest =
        taldro::ai::retrieve::meaning(&pool, b, &vector, embeddings.embedder().model(), 10)
            .await
            .expect("the meaning list answers");
    assert!(
        honest.contains(&item_id),
        "an honest row IS a meaning hit, so the two assertions above mean something"
    );
}

/// At most five hits found by MEANING alone, after however many word matches there are.
///
/// The floor (`search::MEANING_FLOOR`) takes the far guesses out; this cap is what is left for the
/// near ones. Nine items that all mean "drill" clear the floor, so without the cap all eight
/// non-word ones would be listed "by meaning" -- a section nobody reads to the end.
/// **MUST-RUN mutation:** raise `search::MEANING_MAX` to 50 -> the "at most five" assertion fails.
#[sqlx::test]
async fn at_most_five_hits_are_by_meaning_alone(pool: PgPool) {
    let near = [
        "Bohrmaschine",
        "Akkuschrauber",
        "Schlagbohrer",
        "Bohrhammer",
        "Tischbohrer",
        "Bohrfutter",
        "Bohrer",
        "Bohrständer",
    ];
    // The fake embedder lower-cases a word before it looks a synonym up.
    let lower: Vec<String> = near.iter().map(|n| n.to_lowercase()).collect();
    let pairs: Vec<(&str, &str)> = lower.iter().map(|n| (n.as_str(), "drill")).collect();
    let (app, _e) = App::with_ai_and_embeddings_config(
        pool,
        Config::for_tests_with_ai(),
        FakeEmbedder::with_synonyms(&pairs),
    );
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = named(&app, &s, inv, "Cordless drill").await;
    for other in near {
        named(&app, &s, inv, other).await;
    }
    app.settle_embeddings().await;

    let body = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let hits = body["hits"].as_array().unwrap();
    assert_eq!(hits[0]["id"], drill, "the word match is still first");
    assert_eq!(hits[0]["matched"], "word");
    let by_meaning = hits.iter().filter(|h| h["matched"] == "meaning").count();
    assert_eq!(
        by_meaning, 5,
        "eight near items must not all be 'close in meaning': {hits:?}"
    );
    // And the word half is not cut by it: the cap counts only what the embedding alone found.
    assert_eq!(hits.len(), 6, "{hits:?}");
}

/// **MUST-RUN mutation M-FLOOR.** A term that means nothing finds nothing by meaning (review r1,
/// P1 #3: "xyzzyqq" listed five items "by meaning" and no word that nothing matched). The nearest
/// neighbours of a keyboard mash are still neighbours -- `order by <=> limit k` returns k of them
/// whatever the distance -- so the search door cuts them at `search::MEANING_FLOOR`. A synonym is
/// near (the fake embedder puts it AT the word it stands for) and survives the same cut.
/// Mutation: pass `None` instead of `Some(MEANING_FLOOR)` in `search::search` -> the gibberish
/// search lists all three items by meaning and the first assertion fails.
#[sqlx::test]
async fn gibberish_finds_nothing_by_meaning_and_a_synonym_still_does(pool: PgPool) {
    let (app, _e) = App::with_ai_and_embeddings_config(
        pool,
        Config::for_tests_with_ai(),
        FakeEmbedder::with_synonyms(&[("akkuschrauber", "drill")]),
    );
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    named(&app, &s, inv, "Cordless drill").await;
    let akku = named(&app, &s, inv, "Akkuschrauber").await;
    let pot = named(&app, &s, inv, "Kochtopf").await;
    app.settle_embeddings().await;

    let body = app
        .get(&format!("/inventories/{inv}/search?q=xyzzyqq"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(
        body["hits"].as_array().unwrap().is_empty(),
        "a keyboard mash matches nothing, by word or by meaning: {body}"
    );

    let body = app
        .get(&format!("/inventories/{inv}/search?q=drill"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let by_meaning: Vec<&str> = body["hits"]
        .as_array()
        .unwrap()
        .iter()
        .filter(|h| h["matched"] == "meaning")
        .map(|h| h["id"].as_str().unwrap())
        .collect();
    assert_eq!(by_meaning, vec![akku.as_str()], "only the synonym is near: {body}");
    assert!(!by_meaning.contains(&pot.as_str()));
}
