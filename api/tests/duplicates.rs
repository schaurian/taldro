//! `POST /inventories/{inv}/duplicates` for real (#378, P2): each signal end to end, meaning at
//! the floor, the exact-only path, trash and boxes, nothing written, the batch's order and limits,
//! and the seam bulk intake calls.
//!
//! The fake embedder is a bag of hashed words: a probe and a stored item with the same words are
//! a cosine of 1, with none in common 0. A synonym table is how a test says "Akkubohrer is a
//! Bohrmaschine".

use crate::common;

use std::collections::BTreeMap;
use std::sync::Arc;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use taldro::ai::embed::Embedder;
use taldro::ai::embed::fake::FakeEmbedder;
use taldro::items::duplicates::{DUP_FLOOR, DuplicateProbe};
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/duplicates")
}

async fn ask(app: &App, s: &Session, probes: Value) -> Vec<Value> {
    let got: Value = app
        .post(&path(s.inventory_id), &s.token, json!({ "probes": probes }))
        .await
        .expect(StatusCode::OK)
        .json();
    got["results"].as_array().expect("results").clone()
}

fn matches(result: &Value) -> Vec<Value> {
    result["matches"].as_array().expect("matches").clone()
}

async fn trash(app: &App, s: &Session, id: Uuid) {
    app.delete(
        &format!("/inventories/{}/items/{id}", s.inventory_id),
        &s.token,
    )
    .await
    .expect(StatusCode::NO_CONTENT);
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(sqlx::AssertSqlSafe(format!("select count(*) from {table}")))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// One probe per signal against a seeded household: the signal, the offer, the path root first.
#[sqlx::test]
async fn each_signal_end_to_end(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let garage = create_item(&app, &s, inv, json!({ "name": "Garage" })).await;
    let shelf = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Regal A", "parent_id": garage }),
    )
    .await;
    let drill = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Bohrmaschine", "parent_id": shelf }),
    )
    .await;
    let ladder = create_item(&app, &s, inv, json!({ "name": "Leiter", "tags": ["T-1"] })).await;
    let driver = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Akkuschrauber", "properties": { "serial": "SN-77" } }),
    )
    .await;
    let tape = create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Klebeband", "properties": { "barcode": "4006381333931" } }),
    )
    .await;
    app.settle_embeddings().await;

    let got = ask(
        &app,
        &s,
        json!([
            { "name": "", "tags": ["T-1"] },
            { "name": "irgendwas", "properties": { "serial": "sn 77" } },
            { "name": "", "properties": { "barcode": "400-6381333931" } },
            { "name": "  bohrmaschine " }
        ]),
    )
    .await;
    assert_eq!(got.len(), 4);
    let expected = [
        (ladder, "tag", false, "Leiter"),
        (driver, "serial", false, "Akkuschrauber"),
        (tape, "barcode", true, "Klebeband"),
        (drill, "name", true, "Bohrmaschine"),
    ];
    for (i, (id, signal, offer, name)) in expected.iter().enumerate() {
        let m = matches(&got[i]);
        assert_eq!(m.len(), 1, "probe {i}: {m:?}");
        assert_eq!(m[0]["id"], json!(id), "probe {i}");
        assert_eq!(m[0]["signal"], json!(signal), "probe {i}");
        assert_eq!(m[0]["add_offer"], json!(offer), "probe {i}");
        assert_eq!(m[0]["name"], json!(name), "probe {i}");
    }
    let drill_path = &matches(&got[3])[0]["path"];
    assert_eq!(
        drill_path,
        &json!([{ "id": garage, "name": "Garage" }, { "id": shelf, "name": "Regal A" }])
    );
    assert_eq!(matches(&got[0])[0]["path"], json!([]));
}

/// Other words for the same thing, at or above the floor, are a `meaning` match. With the
/// meaning signal not shipping (`DUP_FLOOR = None`) the same probe answers nothing.
/// Mutation: `(Some(x), Some(f)) if x > 1.0` in `decide_with` -> no meaning match, `m.len()` is 0.
#[sqlx::test]
async fn meaning_matches_at_the_floor(pool: PgPool) {
    let embedder = Arc::new(FakeEmbedder::with_synonyms(&[(
        "akkubohrer",
        "bohrmaschine",
    )]));
    let app = App::with_embedder(pool, embedder.clone() as Arc<dyn Embedder>);
    let s = bootstrap(&app).await;
    let drill = create_item(&app, &s, s.inventory_id, json!({ "name": "Bohrmaschine" })).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!([{ "name": "Akkubohrer" }])).await;
    let m = matches(&got[0]);
    match DUP_FLOOR {
        Some(_) => {
            assert_eq!(m.len(), 1, "{m:?}");
            assert_eq!(m[0]["id"], json!(drill));
            assert_eq!(m[0]["signal"], json!("meaning"));
            assert_eq!(m[0]["add_offer"], json!(true));
        }
        None => {
            println!("DUP_FLOOR is None: meaning does not ship, so meaning_never_answers");
            assert!(m.is_empty(), "{m:?}");
            assert!(embedder.queries().is_empty(), "embedded with no floor");
        }
    }
}

/// `TALDRO_EMBEDDINGS=off`: the exact signals and `name` still answer, and nothing fails.
/// Mutation (MA5, not run): `None => return Ok(vec![DuplicateResult::default(); n])` in `check`
/// -> the name and tag probes answer nothing.
#[sqlx::test]
async fn without_embeddings_name_still_answers(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let drill = create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrmaschine", "tags": ["T-1"] }),
    )
    .await;

    let got = ask(
        &app,
        &s,
        json!([{ "name": "Bohrmaschine" }, { "name": "", "tags": ["T-1"] }, { "name": "Akkubohrer" }]),
    )
    .await;
    assert_eq!(matches(&got[0])[0]["id"], json!(drill));
    assert_eq!(matches(&got[0])[0]["signal"], json!("name"));
    assert_eq!(matches(&got[1])[0]["signal"], json!("tag"));
    assert!(matches(&got[2]).is_empty());
}

#[sqlx::test]
async fn a_trashed_item_never_matches(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let drill = create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrmaschine", "tags": ["T-1"] }),
    )
    .await;
    app.settle_embeddings().await;
    trash(&app, &s, drill).await;

    let got = ask(
        &app,
        &s,
        json!([{ "name": "Bohrmaschine", "tags": ["T-1"] }]),
    )
    .await;
    assert!(matches(&got[0]).is_empty(), "{:?}", got[0]);
}

/// A box is never "the same thing" by its name, only by a tag, a serial or a barcode.
#[sqlx::test]
async fn a_box_matches_by_tag_not_by_name(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let kiste = create_item(&app, &s, inv, json!({ "name": "Kiste", "tags": ["K-1"] })).await;
    create_item(
        &app,
        &s,
        inv,
        json!({ "name": "Schraube", "parent_id": kiste }),
    )
    .await;
    app.settle_embeddings().await;

    let got = ask(
        &app,
        &s,
        json!([{ "name": "Kiste" }, { "name": "Kiste", "tags": ["K-1"] }]),
    )
    .await;
    assert!(matches(&got[0]).is_empty(), "{:?}", got[0]);
    let m = matches(&got[1]);
    assert_eq!(m[0]["id"], json!(kiste));
    assert_eq!(m[0]["signal"], json!("tag"));
    assert_eq!(m[0]["add_offer"], json!(false));
}

/// Asking writes nothing: no item, no tag, no vector, no AI usage.
/// Mutation (MA6, not run): structural; a regression net.
#[sqlx::test]
async fn asking_writes_nothing(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrmaschine", "tags": ["T-1"] }),
    )
    .await;
    app.settle_embeddings().await;
    let tables = ["items", "item_tags", "item_embeddings", "ai_usage"];
    let mut before = Vec::new();
    for t in tables {
        before.push(count(&pool, t).await);
    }

    ask(
        &app,
        &s,
        json!([{ "name": "Bohrmaschine" }, { "name": "Akkubohrer", "tags": ["T-1"] }]),
    )
    .await;
    app.settle_embeddings().await;
    for (i, t) in tables.iter().enumerate() {
        assert_eq!(count(&pool, t).await, before[i], "{t}");
    }
}

/// One result per probe in the request's order; 0 and 51 probes and a 201-character name are
/// refused on the field that broke.
/// Mutation: `probes.len() > DUPLICATE_BATCH + 1` -> 51 probes answer 200.
#[sqlx::test]
async fn batch_order_and_limits(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let mut ids = Vec::new();
    for name in ["Alpha", "Beta", "Gamma"] {
        ids.push(create_item(&app, &s, s.inventory_id, json!({ "name": name })).await);
    }
    let got = ask(
        &app,
        &s,
        json!([{ "name": "gamma" }, { "name": "alpha" }, { "name": "beta" }]),
    )
    .await;
    let firsts: Vec<Value> = got.iter().map(|r| matches(r)[0]["id"].clone()).collect();
    assert_eq!(firsts, vec![json!(ids[2]), json!(ids[0]), json!(ids[1])]);

    let many: Vec<Value> = (0..51).map(|_| json!({ "name": "x" })).collect();
    for (probes, field) in [
        (json!([]), "probes"),
        (json!(many), "probes"),
        (json!([{ "name": "a".repeat(201) }]), "probes.0.name"),
        (
            json!([{ "name": "ok" }, { "name": "", "tags": [""] }]),
            "probes.1.tags[0]",
        ),
    ] {
        let res = app
            .post(&path(s.inventory_id), &s.token, json!({ "probes": probes }))
            .await;
        assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY, "{field}");
        let fields: Vec<String> = field_messages(&res).into_iter().map(|(f, _)| f).collect();
        assert_eq!(fields, vec![field.to_owned()]);
    }
}

/// The seam bulk intake calls: a draft's own serial and barcode become identifier properties;
/// its tags (category guesses) do not travel, and an empty serial is no serial.
/// Mutation: `tags: draft.tags.clone()` in `from_draft` -> the tags assertion fails.
#[test]
fn from_draft_carries_serial_and_barcode_not_tags() {
    let draft = taldro::ai::draft::AiDraft {
        name: "Bohrmaschine".to_owned(),
        description: "blau".to_owned(),
        properties: BTreeMap::from([("brand".to_owned(), "Bosch".to_owned())]),
        tags: vec!["werkzeug".to_owned()],
        serial: Some(" SN-1 ".to_owned()),
        barcode: Some("4006381333931".to_owned()),
        confidence: 0.9,
        from_image: Vec::new(),
        model: "m".to_owned(),
        generic: false,
    };
    let p = DuplicateProbe::from_draft(&draft);
    assert_eq!(p.name, "Bohrmaschine");
    assert_eq!(p.description, "blau");
    assert_eq!(
        p.properties,
        BTreeMap::from([
            ("barcode".to_owned(), "4006381333931".to_owned()),
            ("brand".to_owned(), "Bosch".to_owned()),
            ("serial".to_owned(), "SN-1".to_owned()),
        ])
    );
    assert!(p.tags.is_empty());

    let blank = taldro::ai::draft::AiDraft {
        serial: Some("  ".to_owned()),
        barcode: None,
        ..draft
    };
    assert!(
        !DuplicateProbe::from_draft(&blank)
            .properties
            .contains_key("serial")
    );
}

/// #456: a batch is ONE forward pass and ONE neighbour statement, and each probe still gets its
/// own neighbours back -- including around probes with no words, which are not embedded at all.
/// Mutation (MB1, MUST-RUN): `embed_queries(&wanted)` -> one `embed_query` per text -> the call
/// count assertion fails. Mutation (MB2, MUST-RUN): map the statement's lists back over every probe
/// rather than only the embedded ones -> the wordless probes take the next probe's neighbours.
#[sqlx::test]
async fn a_batch_is_embedded_once_and_each_probe_keeps_its_own_neighbours(pool: PgPool) {
    let embedder = Arc::new(FakeEmbedder::with_synonyms(&[
        ("akkubohrer", "bohrmaschine"),
        ("stehleiter", "leiter"),
        ("klebeband", "tesafilm"),
    ]));
    let app = App::with_embedder(pool, embedder.clone() as Arc<dyn Embedder>);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let drill = create_item(&app, &s, inv, json!({ "name": "Bohrmaschine" })).await;
    let ladder = create_item(&app, &s, inv, json!({ "name": "Leiter" })).await;
    let tape = create_item(&app, &s, inv, json!({ "name": "Tesafilm" })).await;
    app.settle_embeddings().await;

    // A full batch: three meanings and a wordless probe, round and round.
    let kinds = [
        Some(("Akkubohrer", drill)),
        None,
        Some(("Stehleiter", ladder)),
        Some(("Klebeband", tape)),
    ];
    let probes: Vec<Value> = (0..50)
        .map(|i| match kinds[i % kinds.len()] {
            Some((name, _)) => json!({ "name": name }),
            None => json!({ "name": "" }),
        })
        .collect();
    let before = embedder.calls();
    let got = ask(&app, &s, json!(probes)).await;
    assert_eq!(got.len(), 50);
    if DUP_FLOOR.is_none() {
        assert_eq!(embedder.calls(), before, "embedded with no floor");
        return;
    }
    assert_eq!(embedder.calls() - before, 1, "a batch is one forward pass");
    for (i, result) in got.iter().enumerate() {
        let ids: Vec<Value> = matches(result).iter().map(|m| m["id"].clone()).collect();
        match kinds[i % kinds.len()] {
            Some((name, want)) => assert_eq!(ids, vec![json!(want)], "probe {i} ({name})"),
            None => assert!(ids.is_empty(), "probe {i} has no words: {ids:?}"),
        }
    }
}

/// `meaning_scored_many` answers, per vector and in order, exactly what `meaning_scored` answers
/// for that vector alone -- closest first, `limit` each -- and keeps both of its scopes.
/// Mutation (MB3): `order by q.ord, n.distance desc` -> the lists come back farthest first.
/// Mutation (MB4, MUST-RUN): drop `i.inventory_id = $1` -> B's misfiled row reaches A's answer.
/// Mutation (MB5, MUST-RUN): drop `e.inventory_id = $1` -> the misfiled row reaches B's answer.
#[sqlx::test]
async fn many_vectors_answer_as_each_alone_and_stay_scoped(pool: PgPool) {
    use taldro::ai::retrieve::{meaning_scored, meaning_scored_many};
    fn towards(i: usize, j: usize, w: f32) -> [f32; 384] {
        let mut v = [0.0f32; 384];
        v[i] = 1.0;
        v[j] += w;
        v
    }
    let a = seed_inventory_with_embeddings(
        &pool,
        "A",
        &[
            ("eins", towards(0, 1, 0.1)),
            ("zwei", towards(0, 1, 0.5)),
            ("drei", towards(1, 0, 0.2)),
            ("vier", towards(2, 0, 0.0)),
        ],
    )
    .await;
    let b = seed_inventory_with_embeddings(&pool, "B", &[("fremd", towards(0, 1, 0.1))]).await;
    let queries = vec![
        towards(0, 1, 0.0).to_vec(),
        towards(1, 0, 0.0).to_vec(),
        towards(2, 1, 0.3).to_vec(),
    ];

    let many = meaning_scored_many(&pool, a.inventory_id, &queries, "test", 2)
        .await
        .unwrap();
    assert_eq!(many.len(), 3);
    for (q, got) in queries.iter().zip(&many) {
        let alone = meaning_scored(&pool, a.inventory_id, q, "test", 2)
            .await
            .unwrap();
        assert_eq!(got, &alone);
        assert_eq!(got.len(), 2);
        assert!(got[0].1 > got[1].1, "closest first: {got:?}");
    }
    assert_eq!(many[0][0].0, a.item_ids[0]);
    assert_eq!(many[1][0].0, a.item_ids[2]);
    assert_eq!(many[2][0].0, a.item_ids[3]);

    // B's one row, its embedding misfiled under A: each scope excludes it on its own.
    misfile_embedding(&pool, b.item_ids[0], a.inventory_id).await;
    let all = meaning_scored_many(&pool, a.inventory_id, &queries, "test", 10)
        .await
        .unwrap();
    assert!(
        all.iter().flatten().all(|(id, _)| *id != b.item_ids[0]),
        "an item of another inventory reached A's candidates"
    );
    let all = meaning_scored_many(&pool, b.inventory_id, &queries, "test", 10)
        .await
        .unwrap();
    assert!(
        all.iter().flatten().all(|(id, _)| *id != b.item_ids[0]),
        "the misfiled embedding row reached B through the item's own column"
    );
    assert!(
        meaning_scored_many(&pool, a.inventory_id, &[], "test", 10)
            .await
            .unwrap()
            .is_empty()
    );
}

/// #456's measurement, not a gate: a full batch of 50 against a household of 200 items, the real
/// model, the route end to end in process. Prints the median of seven asks after one warm-up.
///
///   TALDRO_CALIBRATION_MODEL_DIR=<dir> cargo nextest run --release --test it \
///     -E 'test(=duplicates::a_full_batch_timed_with_the_real_model)' --run-ignored all --no-capture
#[sqlx::test]
#[ignore = "loads the real 467 MB model: run on the build host"]
async fn a_full_batch_timed_with_the_real_model(pool: PgPool) {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    let embedder = taldro::ai::embed::bert::BertEmbedder::load(std::path::Path::new(&dir))
        .expect("the model loads");
    let app = App::with_embedder(pool, Arc::new(embedder) as Arc<dyn Embedder>);
    let s = bootstrap(&app).await;
    const WORDS: [&str; 20] = [
        "Bohrmaschine",
        "Leiter",
        "Tesafilm",
        "Schraubenzieher",
        "Hammer",
        "Zange",
        "Kabeltrommel",
        "Verlängerungskabel",
        "Taschenlampe",
        "Batterien",
        "Glühbirne",
        "Werkzeugkasten",
        "Säge",
        "Akkuschrauber",
        "Wasserwaage",
        "Maßband",
        "Dübel",
        "Schrauben",
        "Nägel",
        "Pinsel",
    ];
    for i in 0..200 {
        let name = format!("{} {}", WORDS[i % WORDS.len()], i / WORDS.len());
        create_item(&app, &s, s.inventory_id, json!({ "name": name })).await;
    }
    app.settle_embeddings().await;
    let probes: Vec<Value> = (0..50)
        .map(|i| json!({ "name": format!("{} neu {i}", WORDS[(i * 7) % WORDS.len()]) }))
        .collect();
    ask(&app, &s, json!(probes)).await;
    let mut ms = vec![0u128; 7];
    for m in &mut ms {
        let t = std::time::Instant::now();
        let got = ask(&app, &s, json!(probes)).await;
        *m = t.elapsed().as_millis();
        assert_eq!(got.len(), 50);
    }
    ms.sort_unstable();
    println!(
        "DUP_BATCH_50_MS median={} min={} max={} all={ms:?}",
        ms[3], ms[0], ms[6]
    );
}
