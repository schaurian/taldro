use std::path::PathBuf;
use std::process::ExitCode;

use clap::{Parser, Subcommand};
use taldro_print::config::{self, Config};

#[derive(Parser)]
#[command(name = "taldro-print", version = taldro_print::VERSION, about = "Prints taldro labels through CUPS")]
struct Cli {
    /// The config file; see `taldro_print::config::default_path`.
    #[arg(long, global = true)]
    config: Option<PathBuf>,
    /// Allow a plain `http://` API address that is not this machine. `pair` records it in the
    /// config, so `run` needs it only once.
    #[arg(long, global = true)]
    insecure: bool,
    #[command(subcommand)]
    cmd: Cmd,
}

#[derive(Subcommand)]
enum Cmd {
    /// Pair with an inventory: `taldro-print pair https://api.taldro.com ABCD2345`.
    Pair { api_url: String, code: String },
    /// Fetch jobs and print them, until stopped.
    Run,
    /// Report this machine's printers once and say whether the server accepts this agent.
    Status,
}

#[tokio::main]
async fn main() -> ExitCode {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into()),
        )
        .init();
    let cli = Cli::parse();
    let path = cli.config.unwrap_or_else(config::default_path);
    let outcome = match cli.cmd {
        Cmd::Pair { api_url, code } => {
            taldro_print::run::pair(&path, &api_url, &code, cli.insecure).await
        }
        Cmd::Run => match Config::load(&path) {
            Ok(c) => taldro_print::run::serve(c, cli.insecure).await,
            Err(e) => Err(e),
        },
        Cmd::Status => match Config::load(&path) {
            Ok(c) => taldro_print::run::status(c, cli.insecure).await,
            Err(e) => Err(e),
        },
    };
    match outcome {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) if e.downcast_ref::<taldro_print::run::Revoked>().is_some() => {
            eprintln!("taldro-print: {e}");
            ExitCode::from(2)
        }
        Err(e) => {
            eprintln!("taldro-print: {e:#}");
            ExitCode::FAILURE
        }
    }
}
