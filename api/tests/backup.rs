//! Scheduled backups (docs/superpowers/specs/2026-12-25-scheduled-backups.md): what a run writes,
//! what rotation keeps, what the lock and the claim stop, how a failure is recorded and who sees
//! the status -- and that a backup restores through the importer.

use crate::common;

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::time::Duration;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::backup::{self, Manifest, Outcome};
use taldro::config::{BackupConfig, Config};
use time::macros::datetime;

/// A directory of the test's own, gone when it is dropped.
struct Scratch(PathBuf);

impl Scratch {
    fn new() -> Scratch {
        let dir = std::env::temp_dir().join(format!("taldro-backup-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        Scratch(dir)
    }
}

impl Drop for Scratch {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn config(dir: &Path, keep: u32) -> BackupConfig {
    BackupConfig {
        dir: dir.to_owned(),
        interval: Duration::from_secs(3600),
        keep,
    }
}

/// The names in `dir`, sorted.
fn names(dir: &Path) -> Vec<String> {
    let mut out: Vec<String> = std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    out.sort();
    out
}

fn entries(archive: &[u8]) -> BTreeMap<String, Vec<u8>> {
    let mut zip = zip::ZipArchive::new(std::io::Cursor::new(archive.to_vec())).expect("a zip");
    let mut out = BTreeMap::new();
    for i in 0..zip.len() {
        let mut file = zip.by_index(i).unwrap();
        let mut bytes = Vec::new();
        std::io::Read::read_to_end(&mut file, &mut bytes).unwrap();
        out.insert(file.name().expect("a UTF-8 entry name").into_owned(), bytes);
    }
    out
}

/// `inventory.json` alone, which is what the clients' Import posts before the photographs.
fn manifest_only(archive: &[u8]) -> Vec<u8> {
    use std::io::Write;
    let manifest = entries(archive)
        .remove("inventory.json")
        .expect("a manifest");
    let mut out = std::io::Cursor::new(Vec::new());
    {
        let mut w = zip::ZipWriter::new(&mut out);
        w.start_file::<_, ()>("inventory.json", zip::write::SimpleFileOptions::default())
            .unwrap();
        w.write_all(&manifest).unwrap();
        w.finish().unwrap();
    }
    out.into_inner()
}

fn read_manifest(run: &Path) -> Manifest {
    serde_json::from_slice(&std::fs::read(run.join(backup::MANIFEST)).unwrap()).unwrap()
}

#[sqlx::test]
async fn a_run_writes_every_inventory_and_a_manifest_and_spends_no_cooldown(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Pic", "image": { "base64": png_base64(), "mime": "image/png" } }),
    )
    .await;
    create_item(&app, &s, garage, json!({ "name": "Ladder" })).await;
    let scratch = Scratch::new();

    let written = backup::write(&pool, &scratch.0, datetime!(2026-12-25 09:00:00 UTC))
        .await
        .expect("the run writes");

    assert_eq!(
        names(&scratch.0),
        vec!["taldro-backup-20261225T090000Z".to_owned()],
        "the run is renamed into place and no partial directory is left"
    );
    let manifest = read_manifest(&written.dir);
    assert_eq!(manifest.format, "taldro-backup");
    let ids: Vec<_> = manifest.inventories.iter().map(|i| i.id).collect();
    assert_eq!(
        ids,
        vec![s.inventory_id, garage],
        "every inventory, in creation order"
    );
    let mut expected_files: Vec<String> = manifest
        .inventories
        .iter()
        .map(|i| i.file.clone())
        .collect();
    expected_files.push(backup::MANIFEST.to_owned());
    expected_files.sort();
    assert_eq!(names(&written.dir), expected_files);

    let home = std::fs::read(written.dir.join(&manifest.inventories[0].file)).unwrap();
    assert_eq!(manifest.inventories[0].bytes, home.len() as u64);
    let home = entries(&home);
    let doc: serde_json::Value = serde_json::from_slice(&home["inventory.json"]).unwrap();
    assert_eq!(doc["exported_by"], backup::EXPORTED_BY);
    assert_eq!(doc["items"][0]["name"], "Pic");
    assert!(
        home.keys().any(|k| k.starts_with("images/")),
        "the photographs ride along: {:?}",
        home.keys()
    );
    let garage_doc =
        entries(&std::fs::read(written.dir.join(&manifest.inventories[1].file)).unwrap());
    let garage_doc: serde_json::Value =
        serde_json::from_slice(&garage_doc["inventory.json"]).unwrap();
    assert_eq!(garage_doc["items"][0]["name"], "Ladder");

    // Not an export by anybody: no member's minute is spent, so the owner exports at once.
    let cooldowns: i64 = sqlx::query_scalar("select count(*) from export_cooldowns")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(cooldowns, 0);
    app.get(&format!("/inventories/{}/export", s.inventory_id), &s.token)
        .await
        .expect(StatusCode::OK);
}

#[sqlx::test]
async fn a_backup_archive_restores_through_import(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let boxed = create_item(&app, &s, s.inventory_id, json!({ "name": "Box" })).await;
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Drill", "parent_id": boxed, "tags": ["tools"] }),
    )
    .await;
    let scratch = Scratch::new();
    let written = backup::write(&pool, &scratch.0, datetime!(2026-12-25 09:00:00 UTC))
        .await
        .unwrap();
    let file = &read_manifest(&written.dir).inventories[0].file;
    let archive = std::fs::read(written.dir.join(file)).unwrap();

    let made = app
        .post_bytes(
            "/inventories/import",
            &s.token,
            "application/zip",
            manifest_only(&archive),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    assert_eq!(made["items"], 2);
    let new_id = made["inventory"]["id"].as_str().unwrap().to_owned();
    let items = app
        .get(&format!("/inventories/{new_id}/items?limit=100"), &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    let items = items["items"].as_array().expect("an items array");
    let drill = items
        .iter()
        .find(|i| i["name"] == "Drill")
        .expect("the drill");
    let outer = items.iter().find(|i| i["name"] == "Box").expect("the box");
    assert_eq!(
        drill["parent_id"], outer["id"],
        "the tree survives the round trip"
    );
    assert_eq!(drill["tags"], json!(["tools"]));
}

#[sqlx::test]
async fn rotation_keeps_the_newest_runs_and_a_new_run_clears_a_dead_partial(pool: PgPool) {
    let scratch = Scratch::new();
    for hour in [1u8, 2, 3, 4] {
        let at = datetime!(2026-12-25 00:00:00 UTC)
            .replace_hour(hour)
            .unwrap();
        backup::write(&pool, &scratch.0, at).await.unwrap();
    }
    std::fs::create_dir(scratch.0.join(".partial-20261225T050000Z")).unwrap();
    // Not a run: rotation leaves whatever it did not write alone.
    std::fs::write(scratch.0.join("notes.txt"), b"mine").unwrap();

    let removed = backup::rotate(&scratch.0, 2).await.unwrap();
    assert_eq!(removed.len(), 2);
    assert_eq!(
        names(&scratch.0),
        vec![
            ".partial-20261225T050000Z".to_owned(),
            "notes.txt".to_owned(),
            "taldro-backup-20261225T030000Z".to_owned(),
            "taldro-backup-20261225T040000Z".to_owned(),
        ]
    );

    backup::write(&pool, &scratch.0, datetime!(2026-12-25 06:00:00 UTC))
        .await
        .unwrap();
    assert!(
        !names(&scratch.0).iter().any(|n| n.starts_with(".partial-")),
        "a half-written run is never a backup and goes on the next run"
    );
}

#[sqlx::test]
async fn the_lock_and_the_claim_let_one_run_through_per_interval(pool: PgPool) {
    let scratch = Scratch::new();
    let cfg = config(&scratch.0, 7);

    // Another replica, mid-run.
    let mut other = pool.acquire().await.unwrap().detach();
    let held: bool = sqlx::query_scalar("select pg_try_advisory_lock($1)")
        .bind(backup::LOCK_KEY)
        .fetch_one(&mut other)
        .await
        .unwrap();
    assert!(held);
    assert!(matches!(
        backup::run_if_due(&pool, &cfg).await.unwrap(),
        Outcome::Locked
    ));
    assert!(
        names(&scratch.0).is_empty(),
        "a locked-out runner writes nothing"
    );
    sqlx::Connection::close(other).await.unwrap();

    assert!(matches!(
        backup::run_if_due(&pool, &cfg).await.unwrap(),
        Outcome::Ran(_)
    ));
    // Inside the interval, on this replica or any other: not due.
    assert!(matches!(
        backup::run_if_due(&pool, &cfg).await.unwrap(),
        Outcome::NotDue
    ));
    assert_eq!(names(&scratch.0).len(), 1);

    // The lock went with the run's connection: a later run is due and takes it.
    sqlx::query("update backup_status set last_attempt_at = now() - interval '2 hours'")
        .execute(&pool)
        .await
        .unwrap();
    // A different second, so the second run has a name of its own.
    tokio::time::sleep(Duration::from_millis(1100)).await;
    assert!(matches!(
        backup::run_if_due(&pool, &cfg).await.unwrap(),
        Outcome::Ran(_)
    ));
    assert_eq!(names(&scratch.0).len(), 2);
}

#[sqlx::test]
async fn a_failing_run_deletes_nothing_and_the_operator_sees_why(pool: PgPool) {
    let scratch = Scratch::new();
    for hour in [1u8, 2] {
        let at = datetime!(2026-12-25 00:00:00 UTC)
            .replace_hour(hour)
            .unwrap();
        backup::write(&pool, &scratch.0, at).await.unwrap();
    }
    // A run cannot clear this away: a file where a dead partial directory would be.
    std::fs::write(scratch.0.join(".partial-blocker"), b"x").unwrap();
    let cfg = config(&scratch.0, 1);

    let failed = backup::run_if_due(&pool, &cfg).await;
    assert!(failed.is_err(), "the run fails");
    assert_eq!(
        names(&scratch.0),
        vec![
            ".partial-blocker".to_owned(),
            "taldro-backup-20261225T010000Z".to_owned(),
            "taldro-backup-20261225T020000Z".to_owned(),
        ],
        "keep = 1, and still both good runs are there: a failure never rotates"
    );

    let app = App::with_config(
        pool.clone(),
        Config {
            backup: Some(cfg.clone()),
            ..Config::for_tests()
        },
    );
    let s = bootstrap(&app).await;
    let status = app
        .get("/server/backup", &s.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(status["state"], "failing");
    assert!(
        !status["last_error"].as_str().unwrap().is_empty(),
        "{status}"
    );
    assert!(status["last_error_at"].is_string());
    assert!(status["last_success_at"].is_null());
    assert_eq!(status["keep"], 1);
    assert_eq!(status["interval_seconds"], 3600);

    // Fixed, and due again: the success clears the error.
    std::fs::remove_file(scratch.0.join(".partial-blocker")).unwrap();
    sqlx::query("update backup_status set last_attempt_at = now() - interval '2 hours'")
        .execute(&pool)
        .await
        .unwrap();
    backup::run_if_due(&pool, &cfg).await.unwrap();
    let status = app.get("/server/backup", &s.token).await.json();
    assert_eq!(status["state"], "ok");
    assert!(status["last_error"].is_null());
    assert_eq!(status["inventories"], 1);
    assert_eq!(
        names(&scratch.0).len(),
        1,
        "and the successful run rotated down to keep = 1"
    );
}

#[sqlx::test]
async fn only_the_operator_sees_the_backup_status(pool: PgPool) {
    let app = App::new(pool.clone());
    let operator = bootstrap(&app).await;
    let member = direct_member(&pool, operator.inventory_id, "second@example.com", "owner").await;

    let status = app
        .get("/server/backup", &operator.token)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(status["state"], "off");
    assert!(status["interval_seconds"].is_null());

    let refused = app
        .get("/server/backup", &member.token)
        .await
        .expect(StatusCode::FORBIDDEN);
    assert_eq!(refused.code(), "forbidden");
    app.req("GET", "/api/v1/server/backup", None, None)
        .await
        .expect(StatusCode::UNAUTHORIZED);
}
