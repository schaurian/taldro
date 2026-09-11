use clap::{Parser, Subcommand};
use sqlx::PgPool;
use std::sync::Arc;
use taldro::AppState;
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
    Ok((config, pool))
}

async fn serve() -> anyhow::Result<()> {
    let (config, pool) = boot().await?;
    let bind = config.bind;
    let purge = taldro::tasks::spawn_purge_loop(pool.clone(), config.trash_retention_days);
    let state = AppState {
        pool,
        config: Arc::new(config),
    };
    let listener = tokio::net::TcpListener::bind(bind).await?;
    tracing::info!(%bind, "listening");
    axum::serve(listener, taldro::router(state)).await?;
    if let Some(h) = purge {
        h.abort();
    }
    Ok(())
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
    let (_, doc) = taldro::build(AppState {
        pool,
        config: Arc::new(config),
    });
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
