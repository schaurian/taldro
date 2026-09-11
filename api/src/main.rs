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
    }
}

/// Everything both subcommands need: configuration, logging, a pool, an up-to-date schema.
async fn boot() -> anyhow::Result<(Config, PgPool)> {
    let config = Config::from_env()?;
    init_tracing(config.log_format);
    let pool = taldro::db::connect(&config).await?;
    taldro::db::migrate(&pool).await?;
    tracing::info!("migrations applied");
    // `login` verifies an unknown email against this hash so the answer takes the same time as a
    // known one. It is computed on first use, so without this the *first* unknown-email login
    // pays an argon2id hash that no later one does -- the exact timing signal it exists to
    // remove. Pay it here, before the listener is up.
    LazyLock::force(&password::DUMMY_HASH);
    Ok((config, pool))
}

async fn serve() -> anyhow::Result<()> {
    let (config, pool) = boot().await?;
    let bind = config.bind;
    let purge = taldro::tasks::spawn_purge_loop(pool.clone(), config.trash_retention_days);
    let state = AppState::new(pool, config);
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
    let mut serve_rx = shutdown_rx.clone();
    let server = axum::serve(listener, taldro::router(state)).with_graceful_shutdown(async move {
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
    if let Some(h) = purge {
        h.abort();
    }
    tracing::info!("stopped");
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
    boot().await?;
    Ok(())
}

/// Prints the document `build()` produces. The routes describe themselves, so nothing here needs
/// a database or the real configuration: the pool is lazy and is never dialled, which is what
/// lets CI regenerate the document without a server. `Config::for_tests` is the one ready-made
/// configuration that needs no environment at all -- the document does not depend on any of its
/// values.
async fn openapi() -> anyhow::Result<()> {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url)?;
    let (_, doc) = taldro::build(AppState::new(pool, config));
    println!("{}", doc.to_pretty_json()?);
    Ok(())
}

fn init_tracing(format: LogFormat) {
    let filter = tracing_subscriber::EnvFilter::try_from_default_env()
        .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info"));
    match format {
        LogFormat::Json => tracing_subscriber::fmt()
            .json()
            .with_env_filter(filter)
            .init(),
        LogFormat::Text => tracing_subscriber::fmt().with_env_filter(filter).init(),
    }
}
