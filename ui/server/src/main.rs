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
    /// Exit 0 when this container's own listener answers `/healthz`, non-zero otherwise.
    /// The image is distroless — no shell, no curl — so the binary is its own healthcheck.
    Healthcheck,
}

#[tokio::main]
async fn main() -> ExitCode {
    let cli = Cli::parse();
    if let Some(Command::Healthcheck) = cli.command {
        return healthcheck().await;
    }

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

    // With connect info, so the proxy can append the peer to `x-forwarded-for`.
    if let Err(e) = axum::serve(
        listener,
        router(state).into_make_service_with_connect_info::<std::net::SocketAddr>(),
    )
        .with_graceful_shutdown(shutdown())
        .await
    {
        tracing::error!(error = %e, "server stopped");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

/// `GET /healthz` against this container's own listener, with the bind address read from the same
/// `Config::from_env` the server used.
async fn healthcheck() -> ExitCode {
    let cfg = match Config::from_env() {
        Ok(cfg) => cfg,
        Err(e) => {
            eprintln!("healthcheck: {e}");
            return ExitCode::FAILURE;
        }
    };
    match taldro_ui::health_probe::probe(
        &taldro_ui::health_probe::probe_url(cfg.bind),
        std::time::Duration::from_secs(3),
    )
    .await
    {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("healthcheck: {e}");
            ExitCode::FAILURE
        }
    }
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
