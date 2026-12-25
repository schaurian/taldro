//! The three channels a digest goes out on. Each answers delivered or not; why not is logged here
//! and never handed back to a caller (spec, "Channels": the response of a user-named URL is not
//! read).

use std::time::Duration;

use serde_json::{Value, json};

use crate::AppState;
use crate::mail::{Mail, MailError, SEND_TIMEOUT};

/// How long one ntfy or webhook request may take, connect included.
pub const HTTP_TIMEOUT: Duration = Duration::from_secs(10);

/// What one digest looks like on the wire, built once and handed to every channel.
pub struct Message {
    pub title: String,
    pub text: String,
    /// The webhook body.
    pub payload: Value,
    /// Where tapping the ntfy notification goes: the UI, when this server knows its address.
    pub click: Option<String>,
}

/// The client every outbound reminder request uses: the API's rustls stack, no redirects (a
/// redirect would let a URL that looked public lead somewhere else), a bounded timeout.
pub fn client() -> reqwest::Client {
    crate::tls::client_builder()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(HTTP_TIMEOUT)
        .build()
        .expect("a reqwest client builds with the preconfigured rustls config")
}

/// ntfy's JSON publish: a POST to the server's root with the topic in the body.
pub async fn ntfy(client: &reqwest::Client, server: &str, topic: &str, msg: &Message) -> bool {
    let mut body = json!({
        "topic": topic,
        "title": format!("taldro: {}", msg.title),
        "message": msg.text,
        "tags": ["bell"],
    });
    if let Some(click) = &msg.click {
        body["click"] = Value::String(click.clone());
    }
    post(client, server, &body, "ntfy").await
}

pub async fn webhook(client: &reqwest::Client, url: &str, msg: &Message) -> bool {
    post(client, url, &msg.payload, "webhook").await
}

async fn post(client: &reqwest::Client, url: &str, body: &Value, channel: &'static str) -> bool {
    match client.post(url).json(body).send().await {
        Ok(r) if r.status().is_success() => true,
        Ok(r) => {
            tracing::warn!(
                channel,
                status = r.status().as_u16(),
                "reminder delivery refused"
            );
            false
        }
        Err(e) => {
            tracing::warn!(channel, error = %e.without_url(), "reminder delivery failed");
            false
        }
    }
}

/// Through the server's mailer, when it has one.
pub async fn email(state: &AppState, to: &str, msg: &Message) -> bool {
    let Some((_, mailer)) = state.mail() else {
        return false;
    };
    let mail = Mail {
        to: to.to_owned(),
        subject: format!("{}{}", crate::mail::template::SUBJECT_PREFIX, msg.title),
        body: format!(
            "{}\nYou get this because reminders are on in your taldro account settings.\n\n\u{1d54}\u{25ad}\u{1d54} taldro\n",
            msg.text
        ),
    };
    match tokio::time::timeout(SEND_TIMEOUT, mailer.send(mail))
        .await
        .unwrap_or(Err(MailError::Timeout))
    {
        Ok(()) => true,
        Err(e) => {
            metrics::counter!("taldro_mail_failures_total").increment(1);
            tracing::warn!(error = %e, "reminder mail failed");
            false
        }
    }
}
