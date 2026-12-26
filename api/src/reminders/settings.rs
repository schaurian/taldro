//! `GET|PUT /me/reminders` and `POST /me/reminders/test`.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::reminders::deliver;
use crate::reminders::digest::{Digest, MaintenanceLine, WarrantyLine};
use crate::validate::Validator;

pub const WARRANTY_DAYS_DEFAULT: i32 = 30;
pub const WARRANTY_DAYS_MAX: i32 = 365;
pub const URL_MAX: usize = 500;
pub const TOPIC_MAX: usize = 64;

/// A delivery channel.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum ReminderChannel {
    Email,
    Ntfy,
    Webhook,
}

/// The account's reminder settings. No stored row reads as everything off.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ReminderSettings {
    /// A reminder before an item's warranty ends.
    pub warranty: bool,
    /// How many days before; 1 to 365.
    pub warranty_days: i32,
    /// A reminder when a maintenance task is due.
    pub maintenance: bool,
    /// Mail to the account's address (only once it is verified).
    pub email: bool,
    /// The ntfy server, e.g. `https://ntfy.sh`; present exactly when `ntfy_topic` is.
    pub ntfy_server: Option<String>,
    pub ntfy_topic: Option<String>,
    /// A URL that receives a JSON POST.
    pub webhook_url: Option<String>,
    /// The channels this server offers. A channel not listed here is never used, whatever is set.
    pub available_channels: Vec<ReminderChannel>,
    /// The UTC hour from which a day's digest goes out.
    pub send_hour_utc: i32,
}

/// The whole setting, replaced at once.
#[derive(Debug, Clone, Deserialize, utoipa::ToSchema)]
pub struct ReminderSettingsWrite {
    pub warranty: bool,
    /// 1 to 365.
    #[schema(minimum = 1, maximum = 365)]
    pub warranty_days: i32,
    pub maintenance: bool,
    pub email: bool,
    /// `http(s)://…`, up to 500 characters; both or neither with `ntfy_topic`; blank clears it.
    #[serde(default)]
    #[schema(required = false, max_length = 500)]
    pub ntfy_server: Option<String>,
    /// 1 to 64 letters, digits, `-` or `_`, taken as sent (not trimmed); `""` clears it.
    #[serde(default)]
    #[schema(required = false, pattern = "^([A-Za-z0-9_-]{1,64})?$")]
    pub ntfy_topic: Option<String>,
    /// `http(s)://…`, up to 500 characters; blank clears it.
    #[serde(default)]
    #[schema(required = false, max_length = 500)]
    pub webhook_url: Option<String>,
}

/// One channel's answer to a test send.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ReminderDelivery {
    pub delivered: bool,
}

/// What a test send reached; a channel the account has not set up is absent.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct ReminderTestResult {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub email: Option<ReminderDelivery>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ntfy: Option<ReminderDelivery>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub webhook: Option<ReminderDelivery>,
}

/// The stored row, as the run and the handlers read it.
#[derive(Debug, Clone, Default)]
pub struct Stored {
    pub warranty: bool,
    pub warranty_days: i32,
    pub maintenance: bool,
    pub email: bool,
    pub ntfy_server: Option<String>,
    pub ntfy_topic: Option<String>,
    pub webhook_url: Option<String>,
}

pub fn available(state: &AppState) -> Vec<ReminderChannel> {
    // A demo's guests live thirty minutes and its loop never runs (main.rs): offer nothing.
    let Some(cfg) = state
        .config
        .reminders
        .as_ref()
        .filter(|_| state.config.demo.is_none())
    else {
        return Vec::new();
    };
    let mut out = Vec::new();
    if cfg.email && state.mail().is_some() {
        out.push(ReminderChannel::Email);
    }
    if cfg.ntfy {
        out.push(ReminderChannel::Ntfy);
    }
    if cfg.webhook {
        out.push(ReminderChannel::Webhook);
    }
    out
}

pub async fn load(pool: &sqlx::PgPool, user: Uuid) -> AppResult<Stored> {
    let row = sqlx::query!(
        "select warranty, warranty_days, maintenance, email, ntfy_server, ntfy_topic, webhook_url
         from reminder_settings where user_id = $1",
        user
    )
    .fetch_optional(pool)
    .await?;
    Ok(match row {
        Some(r) => Stored {
            warranty: r.warranty,
            warranty_days: r.warranty_days.into(),
            maintenance: r.maintenance,
            email: r.email,
            ntfy_server: r.ntfy_server,
            ntfy_topic: r.ntfy_topic,
            webhook_url: r.webhook_url,
        },
        None => Stored {
            warranty_days: WARRANTY_DAYS_DEFAULT,
            ..Stored::default()
        },
    })
}

fn dto(state: &AppState, s: Stored) -> ReminderSettings {
    ReminderSettings {
        warranty: s.warranty,
        warranty_days: s.warranty_days,
        maintenance: s.maintenance,
        email: s.email,
        ntfy_server: s.ntfy_server,
        ntfy_topic: s.ntfy_topic,
        webhook_url: s.webhook_url,
        available_channels: available(state),
        send_hour_utc: state.config.reminders.as_ref().map_or(0, |r| r.hour.into()),
    }
}

/// `http` or `https`, a host, nothing else; trimmed, and an empty value is `None`.
pub fn url_ok(raw: &str) -> bool {
    match reqwest::Url::parse(raw) {
        Ok(u) => {
            matches!(u.scheme(), "http" | "https") && u.host_str().is_some_and(|h| !h.is_empty())
        }
        Err(_) => false,
    }
}

pub fn topic_ok(raw: &str) -> bool {
    (1..=TOPIC_MAX).contains(&raw.len())
        && raw
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

fn blank_is_none(v: &Option<String>) -> Option<String> {
    v.as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
}

/// The spec's rules, every failure on its field. Returns the row as stored.
pub fn validate(w: &ReminderSettingsWrite, offered: &[ReminderChannel]) -> AppResult<Stored> {
    let mut v = Validator::new();
    v.range_i32("warranty_days", w.warranty_days, 1, WARRANTY_DAYS_MAX);
    let ntfy_server = blank_is_none(&w.ntfy_server);
    // Not trimmed: the document's pattern `^([A-Za-z0-9_-]{1,64})?$` refuses " home", so the
    // handler must too, and only the empty string means "clear".
    let ntfy_topic = w.ntfy_topic.clone().filter(|t| !t.is_empty());
    let webhook_url = blank_is_none(&w.webhook_url);
    for (field, raw, url) in [
        ("ntfy_server", &w.ntfy_server, &ntfy_server),
        ("webhook_url", &w.webhook_url, &webhook_url),
    ] {
        // The length is the value as sent, as the document's `maxLength` counts it.
        if raw.as_ref().is_some_and(|r| r.chars().count() > URL_MAX) {
            v.fail(field, &format!("must be at most {URL_MAX} characters"));
        } else if let Some(u) = url
            && !url_ok(u)
        {
            v.fail(field, "must be an http or https URL");
        }
    }
    match (&ntfy_server, &ntfy_topic) {
        (Some(_), None) => v.fail("ntfy_topic", "is required with ntfy_server"),
        (None, Some(_)) => v.fail("ntfy_server", "is required with ntfy_topic"),
        (_, Some(t)) if !topic_ok(t) => {
            v.fail("ntfy_topic", "must be 1 to 64 letters, digits, '-' or '_'")
        }
        _ => {}
    }
    let refused = |c: ReminderChannel| !offered.contains(&c);
    if w.email && refused(ReminderChannel::Email) {
        v.fail("email", "is not offered by this server");
    }
    if ntfy_server.is_some() && refused(ReminderChannel::Ntfy) {
        v.fail("ntfy_server", "is not offered by this server");
    }
    if webhook_url.is_some() && refused(ReminderChannel::Webhook) {
        v.fail("webhook_url", "is not offered by this server");
    }
    v.finish()?;
    Ok(Stored {
        warranty: w.warranty,
        warranty_days: w.warranty_days,
        maintenance: w.maintenance,
        email: w.email,
        ntfy_server,
        ntfy_topic,
        webhook_url,
    })
}

/// The account's reminder settings and the channels this server offers.
#[utoipa::path(get, path = "/me/reminders", tag = "reminders", security(("bearer" = [])),
    responses((status = 200, description = "The settings; everything off when never set", body = ReminderSettings),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn get_reminders(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<Json<ReminderSettings>> {
    let s = load(&state.pool, user.id).await?;
    Ok(Json(dto(&state, s)))
}

/// Replace the account's reminder settings.
#[utoipa::path(put, path = "/me/reminders", tag = "reminders", security(("bearer" = [])),
    request_body = ReminderSettingsWrite,
    responses((status = 200, description = "Stored", body = ReminderSettings),
              (status = 400, description = "bad_request", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: details.reason token_read_only", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: a field breaks a rule, or names a channel this server does not offer", body = ErrorBody)))]
pub async fn put_reminders(
    State(state): State<AppState>,
    user: CurrentUser,
    AppJson(w): AppJson<ReminderSettingsWrite>,
) -> AppResult<Json<ReminderSettings>> {
    let s = validate(&w, &available(&state))?;
    sqlx::query!(
        "insert into reminder_settings
           (user_id, warranty, warranty_days, maintenance, email, ntfy_server, ntfy_topic, webhook_url)
         values ($1, $2, $3, $4, $5, $6, $7, $8)
         on conflict (user_id) do update set
           warranty = excluded.warranty, warranty_days = excluded.warranty_days,
           maintenance = excluded.maintenance, email = excluded.email,
           ntfy_server = excluded.ntfy_server, ntfy_topic = excluded.ntfy_topic,
           webhook_url = excluded.webhook_url, updated_at = now()",
        user.id,
        s.warranty,
        i16::try_from(s.warranty_days).unwrap_or(WARRANTY_DAYS_DEFAULT as i16),
        s.maintenance,
        s.email,
        s.ntfy_server,
        s.ntfy_topic,
        s.webhook_url
    )
    .execute(&state.pool)
    .await?;
    Ok(Json(dto(&state, s)))
}

/// One test mail per account per this many seconds.
pub const TEST_EMAIL_EVERY_SECS: i32 = 600;

/// Send a sample digest to every channel the account has set up, now. Says only whether each one
/// took it, never what the far end answered. Five a minute per account, and with email on, one
/// every ten minutes: a 429 then, and nothing is sent on any channel.
#[utoipa::path(post, path = "/me/reminders/test", tag = "reminders", security(("bearer" = [])),
    responses((status = 200, description = "Per configured channel, whether it was delivered", body = ReminderTestResult),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: details.reason token_read_only", body = ErrorBody),
              (status = 429, description = "rate_limited: details.retry_after_seconds; five a minute, and one test mail per ten minutes", body = ErrorBody)))]
pub async fn test_reminders(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<Json<ReminderTestResult>> {
    state
        .reminder_test_limiter
        .take(user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;
    let s = load(&state.pool, user.id).await?;
    let offered = available(&state);
    let today = OffsetDateTime::now_utc().date();
    let digest = Digest {
        warranty: vec![WarrantyLine {
            inventory_id: Uuid::nil(),
            inventory: "Example".into(),
            item_id: Uuid::nil(),
            item: "Dishwasher".into(),
            warranty_until: today
                .checked_add(time::Duration::days(s.warranty_days.into()))
                .unwrap_or(today),
        }],
        maintenance: vec![MaintenanceLine {
            inventory_id: Uuid::nil(),
            inventory: "Example".into(),
            item_id: Uuid::nil(),
            item: "Extractor hood".into(),
            task_id: Uuid::nil(),
            title: "Replace filter".into(),
            next_due: today,
        }],
    };
    let msg = deliver::Message {
        title: format!("Test: {}", digest.title()),
        text: format!(
            "This is a test. A real reminder looks like this:\n\n{}",
            digest.text(None)
        ),
        payload: digest.payload(today, true),
        click: state.config.public_ui_url.clone(),
    };
    let mail_now = s.email && offered.contains(&ReminderChannel::Email);
    if mail_now {
        email_test_slot(&state.pool, user.id).await?;
    }
    let client = deliver::client(
        state
            .config
            .reminders
            .as_ref()
            .is_some_and(|r| r.allow_private),
    );
    let mut result = ReminderTestResult {
        email: None,
        ntfy: None,
        webhook: None,
    };
    if mail_now {
        let to = verified_email(&state.pool, user.id).await?;
        let delivered = match to {
            Some(to) => deliver::email(&state, &to, &msg).await,
            None => false,
        };
        result.email = Some(ReminderDelivery { delivered });
    }
    if let (Some(server), Some(topic)) = (&s.ntfy_server, &s.ntfy_topic)
        && offered.contains(&ReminderChannel::Ntfy)
    {
        result.ntfy = Some(ReminderDelivery {
            delivered: deliver::ntfy(&client, server, topic, &msg).await,
        });
    }
    if let Some(url) = &s.webhook_url
        && offered.contains(&ReminderChannel::Webhook)
    {
        result.webhook = Some(ReminderDelivery {
            delivered: deliver::webhook(&client, url, &msg).await,
        });
    }
    Ok(Json(result))
}

/// Takes the account's test-mail slot, or answers 429 with the seconds until it is free again.
async fn email_test_slot(pool: &sqlx::PgPool, user: Uuid) -> AppResult<()> {
    let took = sqlx::query_scalar!(
        "update reminder_settings set test_email_at = now()
         where user_id = $1
           and (test_email_at is null or test_email_at <= now() - make_interval(secs => $2))
         returning user_id",
        user,
        f64::from(TEST_EMAIL_EVERY_SECS)
    )
    .fetch_optional(pool)
    .await?;
    if took.is_some() {
        return Ok(());
    }
    let wait = sqlx::query_scalar!(
        r#"select ceil(extract(epoch from test_email_at + make_interval(secs => $2) - now()))::int8 as "wait"
           from reminder_settings where user_id = $1"#,
        user,
        f64::from(TEST_EMAIL_EVERY_SECS)
    )
    .fetch_optional(pool)
    .await?
    .flatten()
    .unwrap_or(1);
    Err(AppError::RateLimited {
        retry_after_seconds: u64::try_from(wait).unwrap_or(1).max(1),
    })
}

/// The account's address, when it is verified; reminders never mail an unproven address.
pub async fn verified_email(pool: &sqlx::PgPool, user: Uuid) -> AppResult<Option<String>> {
    Ok(sqlx::query_scalar!(
        "select email from users where id = $1 and email_verified_at is not null",
        user
    )
    .fetch_optional(pool)
    .await?)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn write() -> ReminderSettingsWrite {
        ReminderSettingsWrite {
            warranty: true,
            warranty_days: 30,
            maintenance: true,
            email: false,
            ntfy_server: None,
            ntfy_topic: None,
            webhook_url: None,
        }
    }

    const ALL: [ReminderChannel; 3] = [
        ReminderChannel::Email,
        ReminderChannel::Ntfy,
        ReminderChannel::Webhook,
    ];

    /// Mutation: drop the scheme check in `url_ok` -> `file:///etc/passwd` is accepted.
    #[test]
    fn urls_must_be_http_or_https_with_a_host() {
        assert!(url_ok("https://ntfy.sh"));
        assert!(url_ok("http://192.168.1.5:8080/hook"));
        for bad in [
            "file:///etc/passwd",
            "ftp://x",
            "ntfy.sh",
            "https://",
            "javascript:alert(1)",
        ] {
            assert!(!url_ok(bad), "{bad}");
        }
    }

    #[test]
    fn ntfy_needs_both_halves_and_a_plain_topic() {
        let mut w = write();
        w.ntfy_server = Some("https://ntfy.sh".into());
        assert!(validate(&w, &ALL).is_err());
        w.ntfy_topic = Some("taldro home!".into());
        assert!(validate(&w, &ALL).is_err());
        w.ntfy_topic = Some("taldro-home_1".into());
        let s = validate(&w, &ALL).unwrap();
        assert_eq!(s.ntfy_topic.as_deref(), Some("taldro-home_1"));
        w.ntfy_server = Some("  ".into());
        assert!(validate(&w, &ALL).is_err(), "a topic without a server");
    }

    /// The document's pattern for `ntfy_topic` is `^([A-Za-z0-9_-]{1,64})?$`: `""` clears it and
    /// anything else is taken as sent, so a padded topic is refused rather than trimmed.
    /// Mutation: trim the topic before checking it -> " home-1 " is stored as "home-1".
    #[test]
    fn the_topic_is_not_trimmed_and_empty_clears_it() {
        let mut w = write();
        w.ntfy_server = Some("https://ntfy.sh".into());
        w.ntfy_topic = Some(" home-1 ".into());
        assert!(validate(&w, &ALL).is_err(), "a padded topic");
        w.ntfy_server = Some(String::new());
        w.ntfy_topic = Some(String::new());
        w.webhook_url = Some(String::new());
        let s = validate(&w, &ALL).unwrap();
        assert_eq!(
            (s.ntfy_server, s.ntfy_topic, s.webhook_url),
            (None, None, None)
        );
    }

    /// `maxLength` counts the value as sent, so padding cannot smuggle a longer one past it.
    /// Mutation: measure the trimmed URL -> 500 characters of URL plus a space is accepted.
    #[test]
    fn the_url_length_counts_the_value_as_sent() {
        let mut w = write();
        let url = format!("https://example.com/{}", "a".repeat(URL_MAX - 20));
        assert_eq!(url.chars().count(), URL_MAX);
        w.webhook_url = Some(url.clone());
        assert!(validate(&w, &ALL).is_ok());
        w.webhook_url = Some(format!("{url} "));
        assert!(validate(&w, &ALL).is_err());
    }

    /// Mutation: drop the `refused(ReminderChannel::Webhook)` check -> a server with webhooks off stores one.
    #[test]
    fn a_channel_the_operator_switched_off_is_refused() {
        let mut w = write();
        w.webhook_url = Some("https://example.com/hook".into());
        assert!(validate(&w, &[ReminderChannel::Email, ReminderChannel::Ntfy]).is_err());
        assert!(validate(&w, &ALL).is_ok());
        let mut w = write();
        w.email = true;
        assert!(validate(&w, &[ReminderChannel::Ntfy]).is_err());
    }

    #[test]
    fn warranty_days_are_bounded() {
        for (days, ok) in [(0, false), (1, true), (365, true), (366, false)] {
            let mut w = write();
            w.warranty_days = days;
            assert_eq!(validate(&w, &ALL).is_ok(), ok, "{days}");
        }
    }
}
