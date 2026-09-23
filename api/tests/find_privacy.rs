//! The photograph is looked at and dropped. Nothing writes it.

mod common;

use common::*;
use http::StatusCode;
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
