//! `/etc/taldro-print/config.toml` (or `$XDG_CONFIG_HOME/taldro-print/config.toml`): the API's
//! address, the agent's id and its credential. Written 0600, always.

use std::fs::OpenOptions;
use std::io::Write;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};

use anyhow::Context;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Config {
    /// The API's address, as the pairing command named it: `https://api.taldro.com`.
    pub api_url: String,
    pub agent_id: Uuid,
    /// `tpa_…`. Never logged.
    pub credential: String,
    /// Where CUPS answers IPP.
    #[serde(default = "default_cups")]
    pub cups_url: String,
    /// Paired with `--insecure`: a plain `http://` API that is not on this machine is allowed.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub insecure: bool,
}

pub fn default_cups() -> String {
    "http://localhost:631".to_owned()
}

/// `$TALDRO_PRINT_CONFIG`, else `/etc/taldro-print/config.toml` when `/etc/taldro-print` exists
/// (the systemd install), else `$XDG_CONFIG_HOME/taldro-print/config.toml` (or `~/.config/…`).
pub fn default_path() -> PathBuf {
    if let Some(p) = std::env::var_os("TALDRO_PRINT_CONFIG") {
        return PathBuf::from(p);
    }
    let system = Path::new("/etc/taldro-print");
    if system.is_dir() {
        return system.join("config.toml");
    }
    let base = std::env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))
        .unwrap_or_else(|| PathBuf::from("."));
    base.join("taldro-print/config.toml")
}

impl Config {
    pub fn load(path: &Path) -> anyhow::Result<Config> {
        let text =
            std::fs::read_to_string(path).with_context(|| format!("reading {}", path.display()))?;
        toml::from_str(&text).with_context(|| format!("parsing {}", path.display()))
    }

    /// Whether [`Config::save`] could write `path`: its directory made, and a file created and
    /// removed in it the way `save` creates one.
    pub fn check_writable(path: &Path) -> anyhow::Result<()> {
        let dir = path.parent().context("a config path has a directory")?;
        let cannot = || format!("{} cannot be written (run it with sudo?)", path.display());
        std::fs::create_dir_all(dir).with_context(cannot)?;
        let probe = dir.join(format!(".config.toml.{}", Uuid::new_v4()));
        OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&probe)
            .with_context(cannot)?;
        std::fs::remove_file(&probe).with_context(cannot)?;
        Ok(())
    }

    /// Written to a new file created 0600 beside the target, then renamed over it: the credential
    /// is never on disk with any other mode, not even for an instant.
    pub fn save(&self, path: &Path) -> anyhow::Result<()> {
        let dir = path.parent().context("a config path has a directory")?;
        std::fs::create_dir_all(dir)?;
        let tmp = dir.join(format!(".config.toml.{}", Uuid::new_v4()));
        let mut f = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&tmp)?;
        f.write_all(toml::to_string(self)?.as_bytes())?;
        f.sync_all()?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt;

    fn sample() -> Config {
        Config {
            api_url: "https://api.taldro.com".to_owned(),
            agent_id: uuid::Uuid::nil(),
            credential: format!("tpa_{}", "x".repeat(43)),
            cups_url: default_cups(),
            insecure: false,
        }
    }

    /// Mutation (MT3, must-run): `.mode(0o600)` -> `.mode(0o644)` in `Config::save` -> the file is
    /// world-readable and the mode assertion fails. Nothing else sets the mode: the file is new
    /// each time and then renamed over the old one.
    #[test]
    fn the_credential_file_is_readable_by_its_owner_only() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("taldro-print/config.toml");
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(&path, "old").unwrap();
        std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o644)).unwrap();
        sample().save(&path).unwrap();
        let mode = std::fs::metadata(&path).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o600, "{mode:o}");
        assert_eq!(Config::load(&path).unwrap(), sample());
    }

    #[test]
    fn cups_defaults_to_localhost() {
        let text = "api_url = \"https://api.taldro.com\"\nagent_id = \"00000000-0000-0000-0000-000000000000\"\ncredential = \"tpa_x\"\n";
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("config.toml");
        std::fs::write(&path, text).unwrap();
        assert_eq!(
            Config::load(&path).unwrap().cups_url,
            "http://localhost:631"
        );
    }
}
