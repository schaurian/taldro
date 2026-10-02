//! `ai::find::term` keeps the `serial` and `barcode` values out of the words, for BOTH callers
//! that embed a form: placement (#374) and duplicate detection (#378). Each route is asked with
//! the same properties and the embedder's own record of what it was handed is read back.
//!
//! Mutation (MA4, MUST-RUN): drop the `SERIAL_KEY`/`BARCODE_KEY` skip in `term` -> both tests
//! fail at the `assert_eq!` on the last query, which then ends in `4006381333931 SN-1`.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;

fn form() -> Value {
    json!({
        "name": "Bohrmaschine",
        "properties": { "serial": "SN-1", "barcode": "4006381333931", "colour": "blau" }
    })
}

#[sqlx::test]
async fn placement_embeds_no_serial_or_barcode(pool: PgPool) {
    let (app, embedder) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Garage" })).await;
    app.settle_embeddings().await;

    app.post(
        &format!("/inventories/{}/placement", s.inventory_id),
        &s.token,
        form(),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(
        embedder.queries().last().map(String::as_str),
        Some("query: Bohrmaschine blau")
    );
}

#[sqlx::test]
async fn duplicates_embed_no_serial_or_barcode(pool: PgPool) {
    let (app, embedder) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Garage" })).await;
    app.settle_embeddings().await;

    app.post(
        &format!("/inventories/{}/duplicates", s.inventory_id),
        &s.token,
        json!({ "probes": [form()] }),
    )
    .await
    .expect(StatusCode::OK);
    assert_eq!(
        embedder.queries().last().map(String::as_str),
        Some("query: Bohrmaschine blau")
    );
}
