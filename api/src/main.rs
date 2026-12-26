use clap::{Parser, Subcommand};
use sqlx::PgPool;
use std::sync::LazyLock;
use taldro::AppState;
use taldro::auth::password;
use taldro::config::{Config, LogFormat};

#[derive(Parser)]
#[command(name = "taldro", version = taldro::version(), about = "taldro inventory API")]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Run the HTTP server (default)
    Serve,
    /// Apply pending migrations and exit
    Migrate,
    /// Print the OpenAPI document to stdout and exit
    Openapi,
    /// Exit 0 when this container's own listener answers `/readyz`, non-zero otherwise.
    /// The image is distroless — no shell, no curl — so the binary is its own healthcheck.
    Healthcheck,
    /// Set an account's password: the reset of a server that sends no mail. Asks twice, without
    /// echo, on a terminal; otherwise reads one line from standard input. Never takes the
    /// password as an argument. Signs the account out everywhere: every session and API token
    /// is revoked, every link mailed to it void. Needs only DATABASE_URL.
    SetPassword {
        /// The account's email address, matched as sign-in matches it.
        email: String,
    },
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    // Before anything allocates a hash array or a picture: see its doc comment.
    taldro::capacity::return_large_frees_to_the_os();
    let _ = dotenvy::dotenv();
    let cli = Cli::parse();
    match cli.command.unwrap_or(Command::Serve) {
        Command::Serve => serve().await,
        Command::Migrate => migrate().await,
        Command::Openapi => openapi().await,
        Command::Healthcheck => healthcheck().await,
        Command::SetPassword { email } => set_password(&email).await,
    }
}

/// Everything both subcommands need: configuration, logging, a pool, an up-to-date schema.
///
/// The `LogHandle` comes back rather than being dropped here on purpose: dropping it shuts the
/// logging worker down, so the caller has to hold it for as long as it wants to be able to log.
async fn boot() -> anyhow::Result<(Config, PgPool, LogHandle)> {
    let config = Config::from_env()?;
    let log = init_tracing(config.log_format);
    // After the subscriber, so the hook's line goes through it rather than to stderr.
    taldro::panic::install_hook();
    let pool = taldro::db::connect(&config).await?;
    taldro::db::migrate(&pool).await?;
    tracing::info!("migrations applied");
    // `login` verifies an unknown email against this hash so the answer takes the same time as a
    // known one. It is computed on first use, so without this the *first* unknown-email login
    // pays an argon2id hash that no later one does -- the exact timing signal it exists to
    // remove. Pay it here, before the listener is up.
    LazyLock::force(&password::DUMMY_HASH);
    Ok((config, pool, log))
}

async fn serve() -> anyhow::Result<()> {
    let (config, pool, log) = boot().await?;
    let bind = config.bind;
    let config_metrics_bind = config.metrics_bind;
    let housekeeping = taldro::tasks::spawn_hourly(
        pool.clone(),
        config.trash_retention_days,
        config.ai_thread_retention_days,
    );
    // Every pod runs the loop; the advisory lock and the claim in `backup_status` pick the one
    // that writes (docs/superpowers/specs/2026-12-25-scheduled-backups.md).
    let backups = config
        .backup
        .clone()
        .map(|backup| taldro::backup::spawn(pool.clone(), backup));
    let state = AppState::new(pool, config)?;
    // A demo's guests come and go in thirty minutes; reminders are for households.
    let reminders = if state.config.demo.is_none() {
        taldro::tasks::spawn_reminders(state.clone())
    } else {
        None
    };
    // A demo instance builds (or re-verifies) its two template inventories before it listens:
    // a start without them would fail, so a boot that cannot build them must not come up.
    let demo_loop = if state.config.demo.is_some() {
        taldro::demo::template::ensure_all(&state)
            .await
            .map_err(|e| anyhow::anyhow!("building the demo templates failed: {e}"))?;
        tracing::info!("demo mode: guests are deleted after their minutes and every night");
        Some(taldro::tasks::spawn_demo(state.clone()))
    } else {
        None
    };
    // Resumable and bounded, so it is safe to start on every boot: it finds whatever has no row
    // and stops. A fresh instance does nothing; an instance upgrading into this release catches
    // up its whole inventory over a few minutes at 64 items a batch.
    if let Some(embeddings) = state.embeddings.clone() {
        tokio::spawn(async move {
            if let Err(e) = embeddings.backfill().await {
                tracing::error!(error = %e, "the embedding backfill failed");
            }
        });
    }
    let listener = tokio::net::TcpListener::bind(bind).await?;
    tracing::info!(%bind, "listening");
    // Shutdown in two halves, from one signal. The server stops accepting and waits for the
    // requests already in flight; the second arm caps that wait, because a connection that never
    // finishes must not hold the pod past its termination grace period.
    let (shutdown_tx, shutdown_rx) = tokio::sync::watch::channel(false);
    tokio::spawn(async move {
        shutdown_signal().await;
        tracing::info!("shutdown signal received");
        let _ = shutdown_tx.send(true);
    });
    // `/metrics` on a port of its own, which the ingress does not route (security audit M2).
    if let Some(metrics_bind) = config_metrics_bind {
        let listener = tokio::net::TcpListener::bind(metrics_bind).await?;
        tracing::info!(%metrics_bind, "metrics listening");
        let router = taldro::metrics::router(state.clone());
        let mut rx = shutdown_rx.clone();
        tokio::spawn(async move {
            let served = axum::serve(listener, router)
                .with_graceful_shutdown(async move {
                    let _ = rx.wait_for(|v| *v).await;
                })
                .await;
            if let Err(e) = served {
                tracing::error!(error = %e, "the metrics listener failed");
            }
        });
    }
    let mut serve_rx = shutdown_rx.clone();
    // With connect info, so `ClientIp` has a peer address to fall back on when no proxy set
    // `x-forwarded-for`. In a deployment the ingress always sets it; this is for a bare run.
    let server = axum::serve(
        listener,
        taldro::router(state).into_make_service_with_connect_info::<std::net::SocketAddr>(),
    )
    .with_graceful_shutdown(async move {
        let _ = serve_rx.wait_for(|v| *v).await;
    });
    let mut grace_rx = shutdown_rx;
    tokio::select! {
        result = server => result?,
        _ = async {
            let _ = grace_rx.wait_for(|v| *v).await;
            tokio::time::sleep(std::time::Duration::from_secs(20)).await;
        } => tracing::warn!("grace period elapsed with requests in flight; exiting"),
    }
    housekeeping.abort();
    if let Some(backups) = &backups {
        backups.abort();
    }
    if let Some(reminders) = reminders {
        reminders.abort();
    }
    if let Some(demo_loop) = demo_loop {
        demo_loop.abort();
    }
    // Before the guard flushes and the process leaves: say whether anything was lost. A dropped
    // line is the price of not blocking, but a silent gap in an access log is indistinguishable
    // from an idle period, and the two need very different responses.
    let dropped = log.dropped.dropped_lines();
    if dropped > 0 {
        tracing::warn!(
            dropped,
            "log lines dropped: a reader of stdout stalled for longer than the buffer holds"
        );
    }
    tracing::info!("stopped");
    drop(log);
    Ok(())
}

/// Resolves on the first SIGTERM or Ctrl-C. SIGTERM is the one that matters: it is what a
/// container runtime sends before the kill, and a process that ignores it is killed with
/// connections open.
async fn shutdown_signal() {
    let ctrl_c = async { tokio::signal::ctrl_c().await.expect("ctrl_c handler") };
    #[cfg(unix)]
    let terminate = async {
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("sigterm handler")
            .recv()
            .await;
    };
    #[cfg(not(unix))]
    let terminate = std::future::pending::<()>();
    tokio::select! {
        _ = ctrl_c => {},
        _ = terminate => {},
    }
}

async fn migrate() -> anyhow::Result<()> {
    // The handle is bound rather than dropped on the spot: `let _ = boot()` would shut the logging
    // worker down before `boot`'s own "migrations applied" line had been written out.
    let (_config, _pool, _log) = boot().await?;
    Ok(())
}

/// `GET /readyz` against this container's own listener. The bind address comes from the same
/// `Config::from_env` the server used, so a deployment that moved the port moves this too.
///
/// Three seconds: `/readyz` gives its database check two (API spec section 7), and a probe that
/// waited longer than the compose `timeout` would be killed mid-request and report nothing useful.
async fn healthcheck() -> anyhow::Result<()> {
    let config = Config::from_env()?;
    taldro::health_probe::probe(
        &taldro::health_probe::probe_url(config.bind),
        std::time::Duration::from_secs(3),
    )
    .await
}

/// `taldro set-password <email>`; `taldro::auth::set_password` has the rules it keeps.
///
/// Needs `DATABASE_URL` and nothing else, like `migrate` -- and unlike `migrate` it applies no
/// migration: a command that changes one password has no business changing the schema. It builds
/// no `AppState`, so the embedding model is never loaded, and it installs no logger, so what it
/// prints is only what is written here: the outcome on standard output, a refusal as one sentence
/// on standard error and exit status 1.
///
/// The database is reached before the password is asked for, so a wrong `DATABASE_URL` is said
/// before anybody has typed a password twice for nothing.
async fn set_password(email: &str) -> anyhow::Result<()> {
    use taldro::auth::set_password as cli;
    let outcome: Result<(), cli::Refusal> = async {
        let config = Config::from_env().map_err(anyhow::Error::from)?;
        let pool = taldro::db::connect(&config).await?;
        let password = cli::read_new_password()?;
        let result = cli::set_password(&pool, email, &password).await;
        pool.close().await;
        result
    }
    .await;
    if let Err(refusal) = outcome {
        eprintln!("{refusal}");
        std::process::exit(1);
    }
    println!(
        "The password is set. Every session and API token of that account is revoked, and every link mailed to it is void."
    );
    Ok(())
}

/// Prints the document `build()` produces. The routes describe themselves, so nothing here needs
/// a database or the real configuration: the pool is lazy and is never dialled, which is what
/// lets CI regenerate the document without a server. `Config::for_tests` is the one ready-made
/// configuration that needs no environment at all -- the document does not depend on any of its
/// values.
///
/// `without_embeddings`, because that configuration has embeddings ON and the model lives only in
/// the container image: loading half a gigabyte of weights to print a JSON document would make
/// `mise run api:openapi` fail on every developer machine.
async fn openapi() -> anyhow::Result<()> {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url)?;
    let (_, doc) = taldro::build(AppState::without_embeddings(pool, config)?);
    println!("{}", doc.to_pretty_json()?);
    Ok(())
}

/// How many formatted lines the logging worker may hold before it starts dropping them.
///
/// The number is the depth of the stall this survives, not a memory budget: the fuzz job that
/// exposed the problem sustained about 300 responses a second, so 8192 lines is roughly 27
/// seconds of a completely stalled reader before the first line is lost -- comfortably more than
/// the 30-second freeze it recorded was able to do damage in, and still only a few MiB against the
/// 256 MiB the staging pod runs in. Raising it buys a longer stall and costs proportional memory.
const BUFFERED_LINES: usize = 8192;

/// Logging that a stalled reader of stdout cannot turn into an outage.
///
/// `tracing_subscriber::fmt()`'s default writer is `std::io::stdout()`, and writing to it is a
/// blocking `write(2)`. Under a container runtime that fd is a pipe with a 64 KiB buffer whose
/// only reader is the runtime itself, and `AccessLog::on_response` in lib.rs writes one line to it
/// per response, from a tokio worker thread, in the response path. At a few hundred responses a
/// second that buffer holds about one second of traffic. If the runtime stops draining it for
/// longer than that -- because it was descheduled, or throttled, or is itself waiting on memory --
/// the next `tracing::info!` blocks its worker inside the kernel, every other worker follows it in
/// as soon as it logs, and the runtime stops serving. Nothing observes this: no error, no 5xx, no
/// timeout, because nothing in the process is waiting on anything the process can see.
///
/// It is not hypothetical. The api-fuzz job of CI run 34715615944 recorded it exactly:
///
///   * the API emitted nothing at all between 20:08:21.423 and 20:08:51.635 -- a 30.21 s silence
///     in the middle of a run that was serving 300-400 responses a second on either side of it;
///   * the last line written before that silence carries a container-log timestamp 31.1 s later
///     than the timestamp the API itself stamped on it, against a median delivery skew of 0.000 s
///     over the other 5,206 lines of the same run. The process was blocked inside that write;
///   * it reported a maximum latency of 81.3 ms across 5,204 responses and not one 5xx, because
///     `on_response` is handed the latency as an argument and only then blocks;
///   * and four in-flight requests -- one per fuzzing worker -- crossed the client's 10 s read
///     timeout, which is what turned a stall in the log pipe into a red required check.
///
/// So the write gets its own thread and a bounded queue, and the queue drops rather than blocks
/// when it is full. That is the whole point of `lossy(true)` and it is the right trade for this
/// particular log: an access line is best-effort and a served request is not. What is left is a
/// thread that can block for as long as the reader likes without any request noticing, and a
/// counter of what that cost, reported by `serve` on the way out.
fn init_tracing(format: LogFormat) -> LogHandle {
    let filter = tracing_subscriber::EnvFilter::try_from_default_env()
        .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info"));
    let (writer, guard) = tracing_appender::non_blocking::NonBlockingBuilder::default()
        .lossy(true)
        .buffered_lines_limit(BUFFERED_LINES)
        .finish(std::io::stdout());
    let dropped = writer.error_counter();
    match format {
        LogFormat::Json => tracing_subscriber::fmt()
            .json()
            .with_env_filter(filter)
            .with_writer(writer)
            .init(),
        LogFormat::Text => tracing_subscriber::fmt()
            .with_env_filter(filter)
            .with_writer(writer)
            .init(),
    }
    LogHandle {
        _guard: guard,
        dropped,
    }
}

/// Keeps the logging worker alive, and counts what it had to throw away.
///
/// Dropping this flushes what the worker still holds, so it has to outlive every line the process
/// wants written -- which is why `boot` hands it back to its caller instead of letting it fall out
/// of scope at the end of initialisation. The drop cannot itself become the hang it exists to
/// prevent: `WorkerGuard`'s own `Drop` waits 100 ms to hand over the shutdown message and 1 s for
/// the acknowledgement, and gives up rather than joining a thread that is stuck in `write(2)`.
struct LogHandle {
    _guard: tracing_appender::non_blocking::WorkerGuard,
    dropped: tracing_appender::non_blocking::ErrorCounter,
}
