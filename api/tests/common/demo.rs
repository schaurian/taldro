//! Helpers for the demo tests (docs/superpowers/plans/2026-10-13-demo-instance.md).

use serde_json::json;
use taldro::config::{Config, DemoConfig};
use taldro::demo::DEMO_ITEMS;

use super::{App, Resp};

/// `Config::for_tests()` as a demo instance with the default limits, no mail, no AI.
pub fn demo_config() -> Config {
    Config {
        demo: Some(DemoConfig {
            starts_per_hour: 5,
            starts_per_day: 200,
            live_guests: 25,
        }),
        free_items: DEMO_ITEMS,
        ..Config::for_tests()
    }
}

/// `POST /demo/session` from `ip` for the template in `lang`.
pub async fn start(app: &App, ip: &str, lang: &str) -> Resp {
    app.post_anon_from(ip, "/demo/session", json!({ "lang": lang }))
        .await
}
