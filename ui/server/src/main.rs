use std::process::ExitCode;
use std::sync::Arc;

use clap::{Parser, Subcommand};
use taldro_ui::config::{Config, LogFormat};
use taldro_ui::{AppState, proxy, router, version};
use tracing_subscriber::EnvFilter;

#[derive(Parser)]
#[command(
    name = "taldro-ui",
    version = version(),
    about = "Static server and same-origin API proxy for the taldro web UI"
)]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Serve the bundle and proxy /api/v1/** (the default).
    Serve,
}

#[tokio::main]
async fn main() -> ExitCode {
    let _ = Cli::parse();

    let cfg = match Config::from_env() {
        Ok(c) => c,
        Err(e) => {
            eprintln!("taldro-ui: {e}");
            return ExitCode::FAILURE;
        }
    };

    let filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info"));
    match cfg.log_format {
        LogFormat::Json => {
            tracing_subscriber::fmt()
                .json()
                .with_env_filter(filter)
                .init();
        }
        LogFormat::Text => {
            tracing_subscriber::fmt().with_env_filter(filter).init();
        }
    }

    let bind = cfg.bind;
    let api_url = cfg.api_url.clone();
    let public_origin = cfg.public_origin.clone();
    let key = axum_extra::extract::cookie::Key::from(&cfg.cookie_key);
    let state = AppState {
        cfg: Arc::new(cfg),
        client: proxy::make_client(),
        key,
    };

    let listener = match tokio::net::TcpListener::bind(bind).await {
        Ok(l) => l,
        Err(e) => {
            eprintln!("taldro-ui: cannot bind {bind}: {e}");
            return ExitCode::FAILURE;
        }
    };
    tracing::info!(version = version(), %bind, %api_url, %public_origin, "taldro-ui listening");

    if let Err(e) = axum::serve(listener, router(state))
        .with_graceful_shutdown(shutdown())
        .await
    {
        tracing::error!(error = %e, "server stopped");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

async fn shutdown() {
    let ctrl_c = async { tokio::signal::ctrl_c().await.expect("ctrl-c handler") };
    #[cfg(unix)]
    let term = async {
        tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate())
            .expect("SIGTERM handler")
            .recv()
            .await;
    };
    #[cfg(not(unix))]
    let term = std::future::pending::<()>();
    tokio::select! { _ = ctrl_c => {}, _ = term => {} }
    tracing::info!("shutting down");
}
