//! `POST /inventories/import/csv`: a Homebox export or a spreadsheet into a new inventory
//! (spec docs/superpowers/specs/2026-12-25-homebox-csv-import.md).
//!
//! The Homebox fixtures are shaped like what Homebox writes: `fixtures/homebox/export.csv` in the
//! current header order (`reporting/io_row.go`: `HB.tags`, `HB.purchase_date`, custom fields
//! last), `legacy.csv` in the older one (`HB.labels`, `HB.purchase_time`, `MM/DD/YYYY`).

use crate::common;

use common::demo::demo_config;
use common::*;
use http::StatusCode;
use serde_json::Value;
use sqlx::PgPool;
use uuid::Uuid;

const EXPORT: &str = include_str!("fixtures/homebox/export.csv");
const LEGACY: &str = include_str!("fixtures/homebox/legacy.csv");

async fn post_csv(app: &App, s: &Session, query: &str, csv: &str) -> Resp {
    app.post_bytes(
        &format!("/inventories/import/csv?{query}"),
        &s.token,
        "text/csv",
        csv.as_bytes().to_vec(),
    )
    .await
}

/// A second person, made by SQL: `bootstrap` registers one fixed address, and a demo refuses
/// registration altogether.
async fn someone(pool: &PgPool, email: &str) -> Session {
    let inventory_id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, 'Home')")
        .bind(inventory_id)
        .execute(pool)
        .await
        .unwrap();
    direct_member(pool, inventory_id, email, "owner").await
}

async fn inventory_count(pool: &PgPool, user: Uuid) -> i64 {
    sqlx::query_scalar::<_, i64>("select count(*) from memberships where user_id = $1")
        .bind(user)
        .fetch_one(pool)
        .await
        .unwrap()
}

/// One imported item, read back from the database: its parent's name, quantity, description,
/// number and properties.
async fn item(pool: &PgPool, inv: Uuid, name: &str) -> (Option<String>, i32, String, Value) {
    sqlx::query_as::<_, (Option<String>, i32, String, Value)>(
        "select p.name, i.quantity, i.description, i.properties
         from items i left join items p on p.id = i.parent_id
         where i.inventory_id = $1 and i.name = $2",
    )
    .bind(inv)
    .bind(name)
    .fetch_one(pool)
    .await
    .unwrap_or_else(|e| panic!("{name}: {e}"))
}

/// A purchase row: price, currency, date, shop, warranty.
type Bought = (
    Option<i64>,
    Option<String>,
    Option<time::Date>,
    Option<String>,
    Option<time::Date>,
);

async fn number_of(pool: &PgPool, inv: Uuid, name: &str) -> Option<String> {
    sqlx::query_scalar::<_, String>(
        "select t.tag from item_tags t join items i on i.id = t.item_id
         where i.inventory_id = $1 and i.name = $2 and t.kind = 'number'",
    )
    .bind(inv)
    .bind(name)
    .fetch_optional(pool)
    .await
    .unwrap()
}

/// A dry run reports and writes nothing, and takes no cooldown: the import right after it works.
/// Mutation: claim the cooldown on a dry run too -> the import after it is a 429.
#[sqlx::test]
async fn a_dry_run_reports_writes_nothing_and_leaves_the_minute(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let before = inventory_count(&pool, s.user_id).await;

    let res = post_csv(&app, &s, "dry_run=true&currency=EUR", EXPORT)
        .await
        .expect(StatusCode::OK);
    let r = res.json();
    assert_eq!(r["dry_run"], true);
    assert_eq!(r["format"], "homebox", "detected from HB.name");
    assert_eq!(r["rows"], 6);
    assert_eq!(r["items"], 6);
    assert_eq!(
        r["containers"], 6,
        "Home, Garage, Shelf 2, Study, Desk Drawer, Kitchen"
    );
    assert_eq!(r["errors_total"], 0, "{r}");
    assert!(r["inventory"].is_null());
    assert_eq!(r["preview"][0]["name"], "Cordless Drill");
    assert_eq!(r["preview"][0]["row"], 2);
    assert_eq!(
        r["preview"][0]["location"],
        serde_json::json!(["Home", "Garage", "Shelf 2"])
    );
    assert_eq!(r["preview"][2]["inside"], "Toolbox");
    assert_eq!(
        inventory_count(&pool, s.user_id).await,
        before,
        "nothing made"
    );

    post_csv(&app, &s, "currency=EUR&name=From%20Homebox", EXPORT)
        .await
        .expect(StatusCode::CREATED);
}

/// The whole mapping, read back from the database.
#[sqlx::test]
async fn a_homebox_export_arrives_as_places_items_properties_and_purchases(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = post_csv(&app, &s, "currency=EUR&name=From%20Homebox", EXPORT)
        .await
        .expect(StatusCode::CREATED);
    let r = res.json();
    assert_eq!(r["dry_run"], false);
    assert_eq!(r["inventory"]["name"], "From Homebox");
    let inv: Uuid = r["inventory"]["id"].as_str().unwrap().parse().unwrap();
    let count: i64 = sqlx::query_scalar("select count(*) from items where inventory_id = $1")
        .bind(inv)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(count, 12, "six items and six places");

    let (parent, qty, desc, props) = item(&pool, inv, "Cordless Drill").await;
    assert_eq!(parent.as_deref(), Some("Shelf 2"));
    assert_eq!(qty, 1);
    assert_eq!(
        desc,
        "18V drill, two batteries\n\nChuck slips a little\ncheck the clutch"
    );
    assert_eq!(props["Manufacturer"], "Makita");
    assert_eq!(props["Model number"], "DHP482Z");
    assert_eq!(props["Serial number"], "SN-48213377");
    assert_eq!(props["Insured"], "Yes");
    assert_eq!(props["Labels"], "Tools; Power Tools");
    assert_eq!(props["Colour"], "Teal");
    assert_eq!(props["Voltage"], "18V");
    assert!(props.get("Lifetime warranty").is_none());
    assert_eq!(
        number_of(&pool, inv, "Cordless Drill").await.as_deref(),
        Some("000-001")
    );
    let (price, currency, on, shop, until): Bought = sqlx::query_as(
        "select p.price_minor, p.currency, p.purchased_on, p.shop, p.warranty_until
             from item_purchases p join items i on i.id = p.item_id
             where i.inventory_id = $1 and i.name = 'Cordless Drill'",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(price, Some(12_999));
    assert_eq!(currency.as_deref(), Some("EUR"));
    assert_eq!(on, Some(time::macros::date!(2024 - 03 - 15)));
    assert_eq!(shop.as_deref(), Some("Hornbach"));
    assert_eq!(until, Some(time::macros::date!(2027 - 03 - 15)));

    let (parent, _, _, props) = item(&pool, inv, "Claw Hammer").await;
    assert_eq!(
        parent.as_deref(),
        Some("Toolbox"),
        "HB.parent_import_ref wins over the location"
    );
    assert_eq!(props["Lifetime warranty"], "Yes");

    let (parent, _, _, props) = item(&pool, inv, "Old Monitor").await;
    assert_eq!(parent.as_deref(), Some("Study"));
    assert_eq!(props["Archived"], "Yes");
    assert_eq!(props["Sold to"], "Kim");
    assert_eq!(props["Sold price"], "80");
    assert_eq!(props["Sold on"], "2025-01-10");
    let trashed: i64 = sqlx::query_scalar(
        "select count(*) from items where inventory_id = $1 and deleted_at is not null",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(trashed, 0, "archived is a property, never the trash");

    let (parent, qty, desc, _) = item(&pool, inv, "AA Batteries").await;
    assert_eq!(parent.as_deref(), Some("Desk Drawer"));
    assert_eq!(qty, 24);
    assert_eq!(
        desc, "=not a formula",
        "Homebox's formula quote is taken off"
    );
    assert_eq!(number_of(&pool, inv, "AA Batteries").await, None);

    let places: i64 = sqlx::query_scalar(
        "select count(*) from items where inventory_id = $1 and name = 'Home' and parent_id is null",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(places, 1, "one Home for every row that names it");

    // The counter starts where a new inventory's does and walks past every imported number: the
    // next items made by hand never reuse one.
    for n in 0..3 {
        let name = format!("New thing {n}");
        create_item(&app, &s, inv, serde_json::json!({ "name": name })).await;
        let got = number_of(&pool, inv, &name).await.expect("numbered");
        assert!(
            !["000-001", "000-002", "000-003", "000-004", "000-005"].contains(&got.as_str()),
            "{got} was imported"
        );
    }
}

#[sqlx::test]
async fn the_older_homebox_headers_import_too(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let r = post_csv(&app, &s, "currency=EUR", LEGACY)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(r["items"], 3);
    assert_eq!(r["containers"], 2);
    assert_eq!(r["inventory"]["name"], "Homebox");
    let inv: Uuid = r["inventory"]["id"].as_str().unwrap().parse().unwrap();
    let (parent, qty, _, props) = item(&pool, inv, "Sleeping Bag").await;
    assert_eq!(parent.as_deref(), Some("Shelf A"));
    assert_eq!(qty, 2);
    assert_eq!(props["Labels"], "Camping; Winter");
    let on: Option<time::Date> = sqlx::query_scalar(
        "select p.purchased_on from item_purchases p join items i on i.id = p.item_id
         where i.inventory_id = $1 and i.name = 'Tent'",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(on, Some(time::macros::date!(2020 - 08 - 14)), "MM/DD/YYYY");
}

/// MUST-RUN (data). A row error refuses the whole file unless the caller asked to skip it, and
/// the refusal writes nothing. Mutation: ignore `errors_total` on the import path -> the first
/// request is a 201 with an inventory of the valid rows.
#[sqlx::test]
async fn a_row_error_refuses_the_file_unless_skipped(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let bad = EXPORT.replace(",000-004,1,219.5,", ",000-004,1.5,219.5,");
    let before = inventory_count(&pool, s.user_id).await;

    let res = post_csv(&app, &s, "currency=EUR", &bad).await;
    expect_field_message(&res, "row 6: HB.quantity", "must be a whole number");
    assert_eq!(
        inventory_count(&pool, s.user_id).await,
        before,
        "nothing made"
    );

    // The cooldown was taken by the refused import; a fresh user shows the skip.
    let t = someone(&pool, "second@example.com").await;
    let dry = post_csv(&app, &t, "currency=EUR&dry_run=true", &bad)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(dry["errors_total"], 1);
    assert_eq!(dry["errors"][0]["row"], 6);
    assert_eq!(dry["errors"][0]["column"], "HB.quantity");
    assert_eq!(dry["skipped"], 1);
    let r = post_csv(&app, &t, "currency=EUR&skip_invalid=true", &bad)
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(r["items"], 5);
    assert_eq!(r["skipped"], 1);
}

/// A generic spreadsheet: semicolons, a `>` location path, columns chosen by the client, scannable
/// tags that must be unique.
/// Mutation: drop the cross-row `claimed` check in `build::plan` -> the dry run reports no error
/// and the duplicate tag only fails inside the transaction.
#[sqlx::test]
async fn a_spreadsheet_with_chosen_columns_imports(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let csv = "Thing;Where;How many;NFC;Price;Bought;Colour;Skip me\n\
               Winter tyres;Garage > Rack;4;04a1b2c3;\"1.234,50\";15.10.2023;black;x\n\
               Ski boots;Garage > Rack > Bag;1;04a1b2c4;€ 199;2024-01-02;;x\n\
               Kettle;;1;04a1b2c3;;;;\n";
    let cols = "name,location,quantity,tags,price,purchased_on,property,ignore";
    let dry = post_csv(
        &app,
        &s,
        &format!("dry_run=true&currency=EUR&columns={cols}"),
        csv,
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(dry["format"], "generic");
    assert_eq!(dry["errors_total"], 1, "{dry}");
    assert_eq!(dry["errors"][0]["row"], 4);
    assert_eq!(dry["errors"][0]["column"], "NFC");

    let fixed = csv.replace("Kettle;;1;04a1b2c3", "Kettle;;1;");
    let r = post_csv(
        &app,
        &s,
        &format!("currency=EUR&name=Garage&columns={cols}"),
        &fixed,
    )
    .await
    .expect(StatusCode::CREATED)
    .json();
    assert_eq!(r["items"], 3);
    assert_eq!(r["containers"], 3, "Garage, Rack, Bag");
    let inv: Uuid = r["inventory"]["id"].as_str().unwrap().parse().unwrap();
    let (parent, qty, _, props) = item(&pool, inv, "Winter tyres").await;
    assert_eq!(parent.as_deref(), Some("Rack"));
    assert_eq!(qty, 4);
    assert_eq!(props["Colour"], "black");
    assert!(props.get("Skip me").is_none());
    let (parent, _, _, _) = item(&pool, inv, "Kettle").await;
    assert_eq!(parent, None, "no location is the top level");
    let price: Option<i64> = sqlx::query_scalar(
        "select p.price_minor from item_purchases p join items i on i.id = p.item_id
         where i.inventory_id = $1 and i.name = 'Winter tyres'",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(price, Some(123_450));
    let tag: String = sqlx::query_scalar(
        "select t.tag from item_tags t join items i on i.id = t.item_id
         where i.inventory_id = $1 and i.name = 'Ski boots' and t.kind = 'tag'",
    )
    .bind(inv)
    .fetch_one(&pool)
    .await
    .unwrap();
    assert_eq!(tag, "04a1b2c4");
}

#[sqlx::test]
async fn guessed_columns_and_their_refusals(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let dry = post_csv(
        &app,
        &s,
        "dry_run=true",
        "Name,Location,Tags\nLamp,Hall,blue; tall\n",
    )
    .await
    .expect(StatusCode::OK)
    .json();
    assert_eq!(
        dry["columns"][2]["target"], "labels",
        "a tags header means labels"
    );
    let res = post_csv(&app, &s, "dry_run=true", "Colour,Size\nred,L\n").await;
    expect_field(&res, "columns");
    let res = post_csv(&app, &s, "dry_run=true&format=homebox", "Name\nLamp\n").await;
    expect_field(&res, "format");
    let res = post_csv(&app, &s, "dry_run=true&columns=name", "a,b\n1,2\n").await;
    expect_field(&res, "columns");
    let res = post_csv(&app, &s, "dry_run=true&currency=euro", "Name\nLamp\n").await;
    expect_field(&res, "currency");
}

#[sqlx::test]
async fn the_file_itself_is_refused_with_a_sentence(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let latin1 = app
        .post_bytes(
            "/inventories/import/csv?dry_run=true",
            &s.token,
            "text/csv",
            b"Name\nK\xe4se\n".to_vec(),
        )
        .await;
    expect_field(&latin1, "file");
    expect_field(&post_csv(&app, &s, "dry_run=true", "Name\n").await, "file");
    let zip = app
        .post_bytes(
            "/inventories/import/csv?dry_run=true",
            &s.token,
            "application/zip",
            b"Name\nLamp\n".to_vec(),
        )
        .await;
    assert_eq!(zip.status, StatusCode::UNSUPPORTED_MEDIA_TYPE);
}

/// MUST-RUN (limits). The ceiling as a literal: 8 MiB and one byte is a 413 before it is read.
/// Mutation: raise `MAX_CSV_BYTES` -> the body reaches the parser and the dry run answers 200
/// with a row error (a name of eight million characters) instead.
#[sqlx::test]
async fn a_body_one_byte_over_eight_mebibytes_is_a_413(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let mut body = b"Name\n".to_vec();
    body.resize(8 * 1024 * 1024 + 1, b'a');
    let res = app
        .post_bytes(
            "/inventories/import/csv?dry_run=true",
            &s.token,
            "text/csv",
            body,
        )
        .await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE, "{}", res.text());
}

/// MUST-RUN (limits). Rows plus the places they make count against the import item limit, on a
/// dry run too, before anything is written. Mutation: check `plan.items` instead of
/// `plan.doc.items.len()` -> 2 rows pass a limit of 3 although they make 4 items.
#[sqlx::test]
async fn rows_and_their_places_count_against_the_item_limit(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        taldro::config::Config::for_tests_with_import_limit(3),
    );
    let s = bootstrap(&app).await;
    let csv = "Name,Location\nA,Hall > Box\nB,Hall > Box\n";
    let res = post_csv(&app, &s, "dry_run=true", csv)
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "plan_item_limit");
    let ok = "Name,Location\nA,Hall\nB,Hall\n";
    post_csv(&app, &s, "", ok).await.expect(StatusCode::CREATED);
}

/// One import per user per minute, shared with the archive import.
#[sqlx::test]
async fn a_second_import_inside_the_minute_is_a_429(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    post_csv(&app, &s, "", "Name\nLamp\n")
        .await
        .expect(StatusCode::CREATED);
    post_csv(&app, &s, "", "Name\nLamp\n")
        .await
        .expect(StatusCode::TOO_MANY_REQUESTS);
}

#[sqlx::test]
async fn a_read_only_token_cannot_import_a_csv(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let token = read_only_token(&app, &s).await;
    let res = app
        .post_bytes(
            "/inventories/import/csv?dry_run=true",
            &token,
            "text/csv",
            b"Name\nLamp\n".to_vec(),
        )
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "token_read_only");
}

/// MUST-RUN (security boundary). A demo imports nothing (spec D7). Mutation: delete the
/// `("POST", "/api/v1/inventories/import/csv")` row of `BLOCKED` -> the dry run answers 200.
#[sqlx::test]
async fn a_demo_refuses_the_csv_import(pool: PgPool) {
    let app = App::with_config(pool.clone(), demo_config());
    let s = someone(&pool, "guest@demo.invalid").await;
    let res = post_csv(&app, &s, "dry_run=true", "Name\nLamp\n").await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "demo_disabled");
}

/// MUST-RUN (limits, adversary H3). Dry runs take no import slot, but they share a gate of
/// their own: with every dry-run slot held, the next dry run is a 503 at once, and it gets in
/// as soon as one comes back. Mutation: take the import slot for a dry run instead of the
/// dry-run gate -> the dry run answers 200 while the gate is full.
#[sqlx::test]
async fn dry_runs_share_a_gate_and_the_overflow_is_a_503(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let held: Vec<_> = (0..taldro::inventories::import::sheet::DRY_RUN_SLOTS)
        .map(|_| {
            app.state
                .csv_dry_runs
                .take()
                .expect("a dry-run slot is free")
        })
        .collect();
    post_csv(&app, &s, "dry_run=true", "Name\nLamp\n")
        .await
        .expect(StatusCode::SERVICE_UNAVAILABLE);
    drop(held);
    post_csv(&app, &s, "dry_run=true", "Name\nLamp\n")
        .await
        .expect(StatusCode::OK);
}

/// MUST-RUN (limits, adversary L2). A real import reads its body, under the 8 MiB ceiling,
/// before it takes the slot or the minute: an oversized upload is a 413 even while another
/// import holds the slot, and it does not cost its sender the minute. Mutation: take the slot
/// and claim the minute before `read_limited` -> a 503 while the slot is held, and a 429 for
/// the import after the 413.
#[sqlx::test]
async fn the_body_is_read_before_the_slot_and_the_minute_are_taken(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let mut big = b"Name\n".to_vec();
    big.resize(8 * 1024 * 1024 + 1, b'a');
    let slot = app
        .state
        .import_slots
        .take()
        .await
        .expect("the slot is free");
    let res = app
        .post_bytes("/inventories/import/csv", &s.token, "text/csv", big.clone())
        .await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE, "{}", res.text());
    drop(slot);
    let res = app
        .post_bytes("/inventories/import/csv", &s.token, "text/csv", big)
        .await;
    assert_eq!(res.status, StatusCode::PAYLOAD_TOO_LARGE, "{}", res.text());
    post_csv(&app, &s, "", "Name\nLamp\n")
        .await
        .expect(StatusCode::CREATED);
}

/// The dry run's limits, end to end: a path past 32 levels and more than 100 tags are row
/// errors the report names, and a line wider than 512 cells refuses the file.
#[sqlx::test]
async fn a_dry_run_names_rows_past_the_limits_and_refuses_a_file_too_wide(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let deep = (0..33)
        .map(|i| format!("L{i}"))
        .collect::<Vec<_>>()
        .join(" > ");
    let tags = (0..101)
        .map(|i| format!("T{i}"))
        .collect::<Vec<_>>()
        .join(";");
    let csv = format!("Name,Location,Scan tags\nDeep,{deep},\nTagged,,{tags}\nFine,Hall,T1\n");
    let r = post_csv(&app, &s, "dry_run=true&columns=name,location,tags", &csv)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(r["errors_total"], 2, "{r}");
    assert_eq!(r["errors"][0]["row"], 2);
    assert_eq!(r["errors"][0]["column"], "Location");
    assert_eq!(r["errors"][1]["row"], 3);
    assert_eq!(r["errors"][1]["column"], "Scan tags");
    assert_eq!(r["items"], 1);

    let wide = format!("Name{}\nLamp\n", ",x".repeat(512));
    expect_field(&post_csv(&app, &s, "dry_run=true", &wide).await, "file");
}

/// The CSV body is read under the archive import's upload deadline (security review 2026-12-25):
/// a client trickling its file is answered 408, not held for the route's whole deadline.
/// **MUST-RUN.** Mutation: drop the `tokio::time::timeout` around `read_limited` -> no answer
/// inside 30 s.
#[sqlx::test]
async fn a_trickling_csv_upload_ends_at_its_deadline(pool: PgPool) {
    use axum::body::{Body, Bytes};
    use futures_lite::StreamExt;
    use std::time::Duration;
    use tower::ServiceExt;

    let config = taldro::config::Config {
        import_upload_deadline: Duration::from_secs(2),
        ..taldro::config::Config::for_tests()
    };
    let app = App::with_config(pool, config);
    let s = bootstrap(&app).await;
    let trickle =
        futures_lite::stream::once(Ok::<_, std::io::Error>(Bytes::from_static(b"name\n")))
            .chain(futures_lite::stream::pending());
    let req = http::Request::post(taldro::inventories::import::sheet::CSV_IMPORT_PATH)
        .header("authorization", format!("Bearer {}", s.token))
        .header("content-type", "text/csv")
        .body(Body::from_stream(trickle))
        .unwrap();
    let res = tokio::time::timeout(Duration::from_secs(30), app.router.clone().oneshot(req))
        .await
        .expect("a trickling CSV upload was not cut off")
        .unwrap();
    assert_eq!(res.status(), StatusCode::REQUEST_TIMEOUT);
}

/// A CSV import makes an inventory, so it counts against `TALDRO_INVENTORY_LIMIT` like a create
/// and an archive import (security review 2026-12-25). A dry run makes nothing and is not refused.
/// **MUST-RUN.** Mutations: drop both limit calls from `import_csv` -> the import is a 201.
#[sqlx::test]
async fn a_csv_import_past_the_inventory_limit_is_refused(pool: PgPool) {
    let app = App::with_config(
        pool.clone(),
        taldro::config::Config::for_tests_with_inventory_limit(1),
    );
    let s = bootstrap(&app).await;
    let before = inventory_count(&pool, s.user_id).await;
    post_csv(&app, &s, "dry_run=true&columns=name", "name\nKettle\n")
        .await
        .expect(StatusCode::OK);
    let res = post_csv(&app, &s, "columns=name", "name\nKettle\n")
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(res.json()["error"]["details"]["reason"], "inventory_limit");
    assert_eq!(inventory_count(&pool, s.user_id).await, before);
}

/// The tag bound of the archive import holds here too: four tags per admitted item across the
/// file. Mutation: drop the `check_strings` call from `import_csv` -> the import is a 201.
#[sqlx::test]
async fn a_csv_with_more_tags_than_the_limit_admits_is_refused(pool: PgPool) {
    let app = App::with_config(
        pool,
        taldro::config::Config::for_tests_with_import_limit(2),
    );
    let s = bootstrap(&app).await;
    let csv = "name,tags\nA,\"t1;t2;t3;t4;t5\"\nB,\"u1;u2;u3;u4\"\n";
    let res = post_csv(&app, &s, "columns=name,tags", csv)
        .await
        .expect(StatusCode::UNPROCESSABLE_ENTITY);
    assert!(
        field_messages(&res).iter().any(|(f, _)| f == "items"),
        "{:?}",
        field_messages(&res)
    );
}
