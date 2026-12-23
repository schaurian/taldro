//! `taldro serve`, run as the binary a container runs: it comes up, answers `/readyz` on the
//! address it was given, and keeps running until it is told to stop.
//!
//! Every other test drives the router in-process, so this is the one that notices when the
//! binary's own server loop stops serving.

use sqlx::PgPool;
use std::time::{Duration, Instant};

const BIN: &str = env!("CARGO_BIN_EXE_taldro");

/// Mutation: `serve` -> `Ok(())` (the nightly's `main.rs` survivor) -> the binary exits 0 at once
/// and nothing ever answers `/readyz`.
#[sqlx::test]
async fn serve_listens_and_keeps_running(pool: PgPool) {
    // A free port: bound once by the OS and released, so the server can take it.
    let bind = std::net::TcpListener::bind("127.0.0.1:0")
        .and_then(|l| l.local_addr())
        .expect("a free local port");
    let mut child = tokio::process::Command::new(BIN)
        .arg("serve")
        .env_clear()
        .env("DATABASE_URL", super::set_password_cli::database_url(&pool))
        .env("TALDRO_BIND", bind.to_string())
        .env("TALDRO_METRICS_BIND", "off")
        // The model is half a gigabyte and has nothing to do with listening.
        .env("TALDRO_EMBEDDINGS", "off")
        .env("TALDRO_LOG_FORMAT", "text")
        // Its own pool on the test server, beside the 25 a test already holds (nextest.toml).
        .env("TALDRO_DB_MAX_CONNECTIONS", "2")
        // Not the crate directory: `main` reads a `.env` from wherever it starts.
        .current_dir(std::env::temp_dir())
        .kill_on_drop(true)
        .spawn()
        .expect("the taldro binary starts");
    let url = taldro::health_probe::probe_url(bind);
    // Generous: the build host's disk has stalled single fsyncs for 30 s under load.
    let deadline = Instant::now() + Duration::from_secs(120);
    loop {
        if let Some(status) = child.try_wait().expect("the child's status") {
            panic!("`taldro serve` exited ({status}) before it answered {url}");
        }
        if taldro::health_probe::probe(&url, Duration::from_secs(2))
            .await
            .is_ok()
        {
            break;
        }
        assert!(
            Instant::now() < deadline,
            "`taldro serve` never answered {url}"
        );
        tokio::time::sleep(Duration::from_millis(200)).await;
    }
    assert!(
        child.try_wait().expect("the child's status").is_none(),
        "`taldro serve` answered once and then exited"
    );
    child.kill().await.expect("the server stops");
}
