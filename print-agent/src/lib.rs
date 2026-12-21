//! taldro-print: fetches label print jobs from a taldro server and hands them to CUPS
//! (docs/superpowers/specs/2026-09-28-label-printers-design.md, *The agent*). It knows nothing
//! about items or layouts: every label arrives as a finished PDF with the media it was drawn for.

pub mod api;
pub mod brother;
pub mod config;
pub mod cups;
pub mod ipp;
pub mod media;
pub mod run;
pub mod sysfs;
pub mod tls;

/// The version the binary reports: `TALDRO_VERSION` set by the release build, else the crate's.
pub const VERSION: &str = match option_env!("TALDRO_VERSION") {
    Some(v) => v,
    None => env!("CARGO_PKG_VERSION"),
};
