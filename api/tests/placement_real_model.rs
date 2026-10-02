//! `POST /inventories/{inv}/placement` with the REAL model, through the real code path: items
//! created over HTTP, embedded by the store's worker, the probe answered by the route. `#[ignore]`d
//! -- it loads the 467 MB model, which lives in the image and on the build host, never in CI:
//!
//! ```bash
//! TALDRO_CALIBRATION_MODEL_DIR=/mnt/build/taldro-models/multilingual-e5-small \
//!   cargo nextest run --test it -E 'test(/^placement_real_model::/)' --run-ignored all --no-capture
//! ```
//!
//! The inventory is the one staging answered `newest` for on 2026-09-28 (sha-edd5d62): a kitchen
//! cupboard and a toolbox, three short German names each, and probes typed as a person types them.

use crate::common;

use std::collections::BTreeMap;
use std::sync::Arc;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::embed::Embedder;
use taldro::ai::embed::bert::BertEmbedder;
use taldro::items::placement::{NEIGHBOUR_FLOOR, NEIGHBOURS, places};
use uuid::Uuid;

fn embedder() -> Arc<dyn Embedder> {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    Arc::new(BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads"))
}

/// Every neighbour the route would see for `name`, with its cosine, its box and whether it clears
/// the floor -- printed, so a failure says why.
async fn explain(app: &App, inv: Uuid, name: &str, boxes: &BTreeMap<Uuid, &str>) {
    let e = app.state.embeddings.as_deref().expect("embeddings on");
    let words = taldro::ai::find::term(name, "", &BTreeMap::new());
    let v = e
        .embedder()
        .embed_query(&taldro::ai::embed::query_text(&words))
        .unwrap();
    let scored = taldro::ai::retrieve::meaning_scored(
        &app.state.pool,
        inv,
        &v,
        e.embedder().model(),
        NEIGHBOURS,
    )
    .await
    .unwrap();
    let ids: Vec<Uuid> = scored.iter().map(|(id, _)| *id).collect();
    let names: BTreeMap<Uuid, String> =
        sqlx::query_as::<_, (Uuid, String)>("select id, name from items where id = any($1)")
            .bind(&ids)
            .fetch_all(&app.state.pool)
            .await
            .unwrap()
            .into_iter()
            .collect();
    let places = places(&app.state.pool, inv, &ids).await.unwrap();
    println!("probe {name:?} (floor {NEIGHBOUR_FLOOR}):");
    for (id, score) in &scored {
        let place = match places.get(id) {
            None => "(does not vote)".to_owned(),
            Some(None) => "top level".to_owned(),
            Some(Some(p)) => boxes.get(p).copied().unwrap_or("?").to_owned(),
        };
        let pass = if *score >= NEIGHBOUR_FLOOR {
            "counts"
        } else {
            "below"
        };
        println!("  {score:.4} {pass:6} {:<20} in {place}", names[id]);
    }
}

async fn ask(app: &App, s: &Session, name: &str) -> Value {
    app.post(
        &format!("/inventories/{}/placement", s.inventory_id),
        &s.token,
        json!({ "name": name }),
    )
    .await
    .expect(StatusCode::OK)
    .json()
}

/// Kochtopf, Bratpfanne, Schneebesen in "Küchenschrank"; Hammer, Zange, Schraubendreher in
/// "Werkzeugkiste" (created last, so it is the newest box). A soup pot belongs with the pots, a
/// spanner with the tools; a teddy bear, a bicycle helmet and a passport with neither.
///
/// Staging answered `newest -> Werkzeugkiste` for every one of these on 2026-09-28 (sha-edd5d62).
/// Mutations (MUST-RUN): the old rule back -> fails at "Suppentopf" (`newest`, where `likes` was
/// expected); drop the floor test in `vote_with` -> fails at "Fahrradhelm" (`likes` ->
/// Werkzeugkiste: screwdriver 0.8515, kitchen 0.8117).
#[sqlx::test]
#[ignore = "loads the real 467 MB model: runs on the build host"]
async fn short_typed_names_find_the_box_their_likes_live_in(pool: PgPool) {
    let app = App::with_embedder(pool, embedder());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let mut boxes = BTreeMap::new();
    for (name, things) in [
        ("Küchenschrank", ["Kochtopf", "Bratpfanne", "Schneebesen"]),
        ("Werkzeugkiste", ["Hammer", "Zange", "Schraubendreher"]),
    ] {
        let b = create_item(&app, &s, inv, json!({ "name": name })).await;
        boxes.insert(b, name);
        for t in things {
            create_item(&app, &s, inv, json!({ "name": t, "parent_id": b })).await;
        }
    }
    app.settle_embeddings().await;

    // (probe, the box it belongs in; "" for none of them)
    let probes = [
        ("Suppentopf", "Küchenschrank"),
        ("Pfanne", "Küchenschrank"),
        ("Kochlöffel", "Küchenschrank"),
        ("Schraubenschlüssel", "Werkzeugkiste"),
        ("Kreuzschraubendreher", "Werkzeugkiste"),
        // The model cannot tell: 0.8218 from the pliers, 0.8200 from the whisk. Any answer but
        // the kitchen is acceptable; the kitchen would be a confident wrong one.
        ("Wasserpumpenzange", "?Werkzeugkiste"),
        ("Teddybär", ""),
        ("Fahrradhelm", ""),
        ("Reisepass", ""),
    ];
    let mut failures = Vec::new();
    for (probe, want) in probes {
        explain(&app, inv, probe, &boxes).await;
        let got = ask(&app, &s, probe).await["suggestion"].clone();
        let rule = got["rule"].as_str().unwrap_or("").to_owned();
        let place = got["place"]["name"].as_str().unwrap_or("").to_owned();
        println!("  -> {rule} {place} ({} of {})", got["likes"], got["of"]);
        let ok = match want {
            "" => rule != "likes" && rule != "top",
            w if w.starts_with('?') => rule != "likes" || place == w[1..],
            w => rule == "likes" && place == w,
        };
        if !ok {
            failures.push(format!("{probe}: {rule} {place}, wanted {want:?}"));
        }
    }
    assert!(failures.is_empty(), "{failures:#?}");
}
