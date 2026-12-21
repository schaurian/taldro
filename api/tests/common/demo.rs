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
        item_limit: Some(DEMO_ITEMS),
        ..Config::for_tests()
    }
}

/// `POST /demo/session` from `ip` for the template in `lang`.
pub async fn start(app: &App, ip: &str, lang: &str) -> Resp {
    app.post_anon_from(ip, "/demo/session", json!({ "lang": lang }))
        .await
}

/// `demo_config` with the AI taste on (the fake provider): `actions` per guest, `daily_cap` per
/// day for the instance, as the demo chart sets them (spec D10).
pub fn demo_ai_config(actions: u32, daily_cap: u32) -> Config {
    let mut config = Config {
        demo: demo_config().demo,
        item_limit: Some(DEMO_ITEMS),
        ..Config::for_tests_with_ai()
    };
    let ai = config.ai.as_mut().expect("ai on");
    ai.access = taldro::config::AiAccess::Taste;
    ai.taste_actions = actions;
    ai.taste_daily_cap = daily_cap;
    config
}

/// A started demo, from its `201`.
pub struct Guest {
    pub token: String,
    pub user_id: uuid::Uuid,
    pub inventory_id: uuid::Uuid,
    pub expires_at: String,
}

/// `start` that must succeed.
pub async fn guest(app: &App, ip: &str, lang: &str) -> Guest {
    let res = start(app, ip, lang).await;
    assert_eq!(
        res.status,
        http::StatusCode::CREATED,
        "body: {}",
        res.text()
    );
    let body = res.json();
    Guest {
        token: body["token"].as_str().expect("token").to_owned(),
        user_id: body["user"]["id"].as_str().unwrap().parse().unwrap(),
        inventory_id: body["inventory"]["id"].as_str().unwrap().parse().unwrap(),
        expires_at: body["expires_at"].as_str().unwrap().to_owned(),
    }
}
