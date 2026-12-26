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
        min_free_bytes: 0,
    }
}

fn mode(path: &Path) -> u32 {
    use std::os::unix::fs::PermissionsExt;
    std::fs::metadata(path).unwrap().permissions().mode() & 0o777
}

async fn status_row_error(pool: &PgPool) -> Option<String> {
    sqlx::query_scalar("select last_error from backup_status")
        .fetch_one(pool)
        .await
        .unwrap()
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
    let receipt = app
        .post(
            &format!("/inventories/{}/receipts", s.inventory_id),
            &s.token,
            json!({ "source": { "kind": "text", "text": "Baumarkt Kessler\nBohrer 129,00" } }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json()["id"]
        .as_str()
        .unwrap()
        .to_owned();
    create_item(
        &app,
        &s,
        s.inventory_id,
        json!({ "name": "Bohrer", "purchase": { "receipt_id": receipt } }),
    )
    .await;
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
    // MUST-RUN mutation (B1): `head_as(.., false)` in `archive_one` -> no receipt in the archive.
    assert!(
        home.contains_key(&format!("receipts/{receipt}.txt")),
        "the receipts ride along too: a backup is the owners' copy: {:?}",
        home.keys()
    );
    // Mutation: DIR_MODE 0o755 / FILE_MODE 0o644 -> these fail. Receipts are in there.
    assert_eq!(mode(&written.dir), 0o700, "the run's directory");
    assert_eq!(mode(&written.dir.join(backup::MANIFEST)), 0o600);
    assert_eq!(
        mode(&written.dir.join(&manifest.inventories[0].file)),
        0o600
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
    // A FILE of a partial's name: not a run either, and it must not stop every run from now on.
    // Mutation: drop the `remove_file` branch -> the run below fails on it.
    std::fs::write(scratch.0.join(".partial-stray"), b"x").unwrap();
    // Not a run: rotation leaves whatever it did not write alone.
    std::fs::write(scratch.0.join("notes.txt"), b"mine").unwrap();

    let removed = backup::rotate(&scratch.0, 2).await.unwrap();
    assert_eq!(removed.len(), 2);
    assert_eq!(
        names(&scratch.0),
        vec![
            ".partial-20261225T050000Z".to_owned(),
            ".partial-stray".to_owned(),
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
    // A disk that cannot hold another run: no run starts, and none is half written.
    let mut cfg = config(&scratch.0, 1);
    cfg.min_free_bytes = u64::MAX;

    let failed = backup::run_if_due(&pool, &cfg).await;
    let failed = failed.expect_err("the run fails");
    assert!(
        format!("{failed:#}").contains("not enough free space"),
        "{failed:#}"
    );
    assert_eq!(
        names(&scratch.0),
        vec![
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
    // Mutation: return `row.last_error` unredacted -> the scratch path shows.
    let shown = status["last_error"].as_str().unwrap();
    assert!(shown.contains("not enough free space"), "{status}");
    assert!(shown.contains("TALDRO_BACKUP_DIR"), "{status}");
    assert!(
        !shown.contains(&*scratch.0.to_string_lossy()),
        "no path on the card: {status}"
    );
    assert!(status["last_error_at"].is_string());
    assert!(status["last_success_at"].is_null());
    assert_eq!(status["keep"], 1);
    assert_eq!(status["interval_seconds"], 3600);

    // Fixed, and due again: the success clears the error.
    let cfg = config(&scratch.0, 1);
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

/// MUST-RUN mutation (data): drop the `remove_dir_all(&partial)` on failure -> the half-written
/// run stays on a disk that may be full.
#[sqlx::test]
async fn a_run_that_fails_deletes_its_partial_directory_at_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let _s = bootstrap(&app).await;
    let scratch = Scratch::new();
    let full = |_pool: PgPool, _id: uuid::Uuid, path: PathBuf| async move {
        std::fs::write(&path, b"half an archive").unwrap();
        Err::<bool, _>(anyhow::Error::new(std::io::Error::other(
            "No space left on device",
        )))
    };
    let failed = backup::write_with(&pool, &scratch.0, datetime!(2026-12-25 09:00:00 UTC), full)
        .await
        .expect_err("a full disk fails the run");
    assert!(format!("{failed:#}").contains("No space left"));
    assert!(
        names(&scratch.0).is_empty(),
        "nothing of the run is left: {:?}",
        names(&scratch.0)
    );
}

/// MUST-RUN mutations (data): `Err(e) => return Err(e)` for every inventory error -> the other
/// inventory is not backed up; rotate after a run that skipped one -> the older run, the bad
/// inventory's only copy with keep = 1, is deleted.
#[sqlx::test]
async fn one_inventory_that_fails_is_skipped_recorded_and_rotates_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let garage = create_inventory(&app, &s, "Garage").await;
    create_item(&app, &s, garage, json!({ "name": "Ladder" })).await;
    let scratch = Scratch::new();
    backup::write(&pool, &scratch.0, datetime!(2026-12-25 01:00:00 UTC))
        .await
        .unwrap();
    let cfg = config(&scratch.0, 1);

    let bad = s.inventory_id;
    let one = move |pool: PgPool, id: uuid::Uuid, path: PathBuf| async move {
        if id == bad {
            std::fs::write(&path, b"half").unwrap();
            // A database error, not the destination's: that inventory only.
            return Err(anyhow::Error::new(sqlx::Error::RowNotFound).context("reading the items"));
        }
        backup::archive_one(pool, id, path).await
    };
    let failed = backup::run_if_due_with(&pool, &cfg, one)
        .await
        .expect_err("a run that skipped an inventory is no success");
    assert!(
        format!("{failed:#}").contains("1 of 2 inventories"),
        "{failed:#}"
    );

    let runs = names(&scratch.0);
    assert_eq!(runs.len(), 2, "the older run is kept: {runs:?}");
    let newest = scratch.0.join(&runs[1]);
    let manifest = read_manifest(&newest);
    assert_eq!(
        manifest
            .inventories
            .iter()
            .map(|i| i.id)
            .collect::<Vec<_>>(),
        vec![garage],
        "the rest is written"
    );
    assert_eq!(manifest.skipped.len(), 1);
    assert_eq!(manifest.skipped[0].id, bad);
    assert!(manifest.skipped[0].error.contains("reading the items"));
    assert_eq!(
        names(&newest),
        {
            let mut v = vec![
                manifest.inventories[0].file.clone(),
                backup::MANIFEST.to_owned(),
            ];
            v.sort();
            v
        },
        "the skipped inventory's half-written file is gone"
    );
    let error = status_row_error(&pool).await.expect("an error recorded");
    assert!(error.contains("not backed up"), "{error}");
}

/// MUST-RUN mutation: `Ok(run.await)` in place of `tokio::spawn(run).await` in `supervised` -> the
/// panic reaches the loop (this test) and ends it.
#[sqlx::test]
async fn a_panicking_run_is_a_recorded_failure_and_the_next_tick_runs(pool: PgPool) {
    let failed = backup::supervised(&pool, async {
        panic!("boom");
        #[allow(unreachable_code)]
        Ok(Outcome::NotDue)
    })
    .await
    .expect_err("a panic is a failure");
    assert!(format!("{failed:#}").contains("boom"), "{failed:#}");
    let error = status_row_error(&pool).await.expect("an error recorded");
    assert!(error.contains("boom"), "{error}");

    let next = backup::supervised(&pool, async { Ok(Outcome::NotDue) }).await;
    assert!(matches!(next, Ok(Outcome::NotDue)));
}
