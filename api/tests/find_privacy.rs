//! The photograph is looked at and dropped. Nothing writes it -- and of the inventory itself,
//! exactly a dozen item NAMES leave this server and nothing more.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// The spec's promise, as a query.
///
/// A find creates no item, makes no thumbnail and stores no bytes: the image is decoded in
/// memory, sent to the provider a draft already goes to, and dropped when the handler returns.
/// The `ai_usage` row holds tokens and a cost and no content.
///
/// The fake provider is the other half of the assertion. It records the photograph it was handed,
/// so this test proves the bytes really did reach the handler and really were the ones uploaded
/// -- without it, a handler that dropped the image on the floor would pass every assertion below
/// and the test would be about nothing.
/// Mutation (MF7, MUST-RUN): write the photograph into `item_images` after the search -> the
/// stored-bytes assertion fails.
#[sqlx::test]
async fn nothing_of_the_photograph_is_stored(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    create_item(
        &app,
        &s,
        inv,
        serde_json::json!({ "name": "Kerzen", "description": "Haushaltskerzen" }),
    )
    .await;
    app.settle_embeddings().await;

    let count = |sql: &'static str| {
        let pool = pool.clone();
        async move {
            sqlx::query_scalar::<_, i64>(sql)
                .fetch_one(&pool)
                .await
                .unwrap()
        }
    };
    let items_before = count("select count(*) from items").await;
    let images_before = count("select count(*) from item_images").await;

    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);

    // It really was this photograph that was looked at.
    let (mime, bytes) = app.ai().last_photo().expect("the provider saw the photo");
    assert_eq!(mime, "image/png");
    assert_eq!(
        bytes,
        png_bytes(),
        "the bytes that arrived are the bytes sent"
    );

    assert_eq!(
        count("select count(*) from items").await,
        items_before,
        "a find created an item"
    );
    assert_eq!(
        count("select count(*) from item_images").await,
        images_before,
        "a find stored image bytes"
    );
    // And not under any other item's row either: the bytes are nowhere in the table.
    let stored: i64 =
        sqlx::query_scalar("select count(*) from item_images where bytes = $1 or thumb = $1")
            .bind(png_bytes())
            .fetch_one(&pool)
            .await
            .unwrap();
    assert_eq!(stored, 0, "the photograph is in item_images");

    // And the ledger row carries no content of any kind: there is no column it could go in.
    let cols: Vec<String> = sqlx::query_scalar(
        "select column_name::text from information_schema.columns where table_name = 'ai_usage'",
    )
    .fetch_all(&pool)
    .await
    .unwrap();
    for forbidden in ["image", "photo", "prompt", "answer", "body", "content"] {
        assert!(
            !cols.iter().any(|c| c.contains(forbidden)),
            "ai_usage has a {forbidden} column"
        );
    }
    // A find is not a conversation: it writes no turn anybody could read the photograph out of.
    assert_eq!(count("select count(*) from ai_messages").await, 0);
    assert_eq!(count("select count(*) from ai_threads").await, 0);
    // One row, and it is a find.
    let rows: Vec<(String, String)> =
        sqlx::query_as("select kind, outcome from ai_usage order by id")
            .fetch_all(&pool)
            .await
            .unwrap();
    assert_eq!(rows, vec![("find".to_owned(), "ok".to_owned())]);
}

/// What of the INVENTORY leaves this server with the photograph, since #342's follow-up: a
/// sample of item NAMES, live only, capped, and of this inventory alone.
///
/// The spec's data-flow already carries item names to the provider -- `ai/ask` sends a name, a
/// description, a path, a quantity and a time for up to forty of them (#282) -- so this is
/// inside that promise and strictly thinner than it. The assertions below are what "thinner"
/// means, in the bytes the provider was handed: no description, no property, no id, no path, no
/// quantity. The sample is not a list a model picks from; it is how it learns what language this
/// inventory is written in.
///
/// **MUST-RUN mutation (the cap):** raise the `limit` in `retrieve::recent_names` -> the
/// `Ding-01` assertion fails, because the thirteenth-oldest name reaches the provider.
/// **MUST-RUN mutation (live only):** drop `deleted_at is null` from `retrieve::recent_names` ->
/// the `Ding-14` assertion fails, and a name somebody threw away is sent to a third party.
#[sqlx::test]
async fn the_sample_of_names_is_capped_live_only_and_names_only(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Haushalt").await;
    let mut ids = Vec::new();
    for n in 1..=14 {
        ids.push(
            create_item(
                &app,
                &s,
                inv,
                json!({
                    "name": format!("Ding-{n:02}"),
                    "description": format!("Beschreibung-{n:02} geheim"),
                    "quantity": 7,
                }),
            )
            .await,
        );
    }
    // The most recently touched of all of them, thrown away: it must not be in the prompt.
    trash_item(&pool, ids[13]).await;

    app.post(
        &format!("/inventories/{inv}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    let prompt = app.ai().last_prompt().expect("a prompt");

    // Twelve names, the most recent live ones: Ding-13 down to Ding-02.
    let lines = prompt.matches("\n- Ding-").count();
    assert_eq!(lines, 12, "the sample is {lines} names long:\n{prompt}");
    assert!(prompt.contains("\n- Ding-13\n"), "{prompt}");
    assert!(prompt.contains("\n- Ding-02\n"), "{prompt}");
    assert!(
        !prompt.contains("Ding-14"),
        "a trashed item's name was sent to the provider:\n{prompt}"
    );
    assert!(
        !prompt.contains("Ding-01"),
        "the sample is not capped:\n{prompt}"
    );
    // Names ONLY. Not a description, not an id, not a quantity.
    assert!(
        !prompt.contains("geheim"),
        "an item's description reached the provider:\n{prompt}"
    );
    for id in &ids {
        assert!(
            !prompt.contains(&id.to_string()),
            "an item id reached the provider:\n{prompt}"
        );
    }
}

/// A name from another inventory can never reach this one's prompt. The rule of `find_scope.rs`,
/// on the one read this feature added -- and here it is not a wrong candidate but a disclosure
/// to a third party, which no later check could take back.
/// **MUST-RUN mutation:** drop `inventory_id = $1` from `retrieve::recent_names` -> the
/// `Geheimregal` assertion fails.
#[sqlx::test]
async fn another_inventorys_names_never_reach_the_prompt(pool: PgPool) {
    let (app, _embedder) = App::with_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let mine = create_inventory(&app, &s, "Haushalt").await;
    let theirs = create_inventory(&app, &s, "Werkstatt").await;
    create_item(
        &app,
        &s,
        mine,
        json!({ "name": "Bohrmaschine", "description": "Akku" }),
    )
    .await;
    create_item(
        &app,
        &s,
        theirs,
        json!({ "name": "Geheimregal", "description": "Akku" }),
    )
    .await;

    app.post(
        &format!("/inventories/{mine}/ai/find"),
        &s.token,
        photo_body(),
    )
    .await
    .expect(StatusCode::OK);
    let prompt = app.ai().last_prompt().expect("a prompt");
    assert!(prompt.contains("- Bohrmaschine\n"), "{prompt}");
    assert!(
        !prompt.contains("Geheimregal"),
        "an item of another inventory reached the provider:\n{prompt}"
    );
}
