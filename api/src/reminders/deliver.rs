//! The three channels a digest goes out on. Each answers delivered or not; why not is logged here
//! and never handed back to a caller (spec, "Channels": the response of a user-named URL is not
//! read).

use std::net::{IpAddr, Ipv4Addr, SocketAddr};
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
/// redirect would let a URL that looked public lead somewhere else), no proxy from the
/// environment, a bounded timeout, and -- unless the operator allows it with
/// `TALDRO_REMINDER_ALLOW_PRIVATE=on` -- only public addresses. A user names these URLs, so
/// without that a reminder could reach the API's own loopback, the cloud metadata service or
/// anything else on the cluster network.
pub struct Outbound {
    client: reqwest::Client,
    allow_private: bool,
}

pub fn client(allow_private: bool) -> Outbound {
    let mut b = crate::tls::client_builder()
        .redirect(reqwest::redirect::Policy::none())
        .no_proxy()
        .timeout(HTTP_TIMEOUT);
    if !allow_private {
        // Checked on the addresses the connection is made to, not on a lookup done beforehand,
        // so a name that resolves to a public address once and a private one the next time (DNS
        // rebinding) cannot get through.
        b = b.dns_resolver(PublicOnly);
    }
    Outbound {
        client: b
            .build()
            .expect("a reqwest client builds with the preconfigured rustls config"),
        allow_private,
    }
}

/// Resolves with the system resolver and keeps only public addresses; none left is an error.
struct PublicOnly;

impl reqwest::dns::Resolve for PublicOnly {
    fn resolve(&self, name: reqwest::dns::Name) -> reqwest::dns::Resolving {
        let host = name.as_str().to_owned();
        Box::pin(async move {
            let addrs: Vec<SocketAddr> = tokio::net::lookup_host((host.as_str(), 0))
                .await?
                .filter(|a| is_public(a.ip()))
                .collect();
            if addrs.is_empty() {
                return Err("the name resolves to no public address".into());
            }
            Ok(Box::new(addrs.into_iter()) as reqwest::dns::Addrs)
        })
    }
}

/// An address on the public internet: not loopback, private (RFC 1918, CGNAT, ULA), link-local,
/// unspecified, multicast, broadcast, documentation or reserved, in any IPv6 form that embeds an
/// IPv4 address (mapped, compatible, NAT64) judged by that address.
pub fn is_public(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => v4_is_public(v4),
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return v4_is_public(v4);
            }
            let seg = v6.segments();
            // ::a.b.c.d (deprecated IPv4-compatible) and 64:ff9b::/96 (NAT64) carry an IPv4.
            if seg[..6] == [0, 0, 0, 0, 0, 0] || seg[..6] == [0x64, 0xff9b, 0, 0, 0, 0] {
                let o = v6.octets();
                return v4_is_public(Ipv4Addr::new(o[12], o[13], o[14], o[15]));
            }
            !(v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (seg[0] & 0xffc0) == 0xfe80 // link-local fe80::/10
                || (seg[0] & 0xfe00) == 0xfc00 // unique local fc00::/7
                || (seg[0] & 0xffc0) == 0xfec0 // site-local fec0::/10
                || (seg[0] == 0x2001 && seg[1] == 0x0db8)) // documentation
        }
    }
}

fn v4_is_public(ip: Ipv4Addr) -> bool {
    let o = ip.octets();
    !(ip.is_loopback()
        || ip.is_private()
        || ip.is_link_local()
        || ip.is_unspecified()
        || ip.is_multicast()
        || ip.is_broadcast()
        || ip.is_documentation()
        || o[0] == 0 // "this network"
        || (o[0] == 100 && (o[1] & 0xc0) == 64) // CGNAT 100.64.0.0/10
        || (o[0] == 192 && o[1] == 0 && o[2] == 0) // IETF protocol assignments
        || (o[0] == 198 && (o[1] & 0xfe) == 18) // benchmarking 198.18.0.0/15
        || o[0] >= 240) // reserved
}

/// ntfy's JSON publish: a POST to the server's root with the topic in the body.
pub async fn ntfy(out: &Outbound, server: &str, topic: &str, msg: &Message) -> bool {
    let mut body = json!({
        "topic": topic,
        "title": format!("taldro: {}", msg.title),
        "message": msg.text,
        "tags": ["bell"],
    });
    if let Some(click) = &msg.click {
        body["click"] = Value::String(click.clone());
    }
    post(out, server, &body, "ntfy").await
}

pub async fn webhook(out: &Outbound, url: &str, msg: &Message) -> bool {
    post(out, url, &msg.payload, "webhook").await
}

async fn post(out: &Outbound, url: &str, body: &Value, channel: &'static str) -> bool {
    // A literal address never reaches the resolver, so it is judged here.
    if !out.allow_private
        && let Ok(u) = reqwest::Url::parse(url)
    {
        // The parser has already normalised `http://2130706433/` and friends to dotted form.
        let host = u.host_str().unwrap_or_default();
        let literal = host
            .trim_start_matches('[')
            .trim_end_matches(']')
            .parse::<IpAddr>();
        if literal.is_ok_and(|ip| !is_public(ip)) {
            tracing::warn!(channel, "reminder delivery refused: not a public address");
            return false;
        }
    }
    match out.client.post(url).json(body).send().await {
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

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: drop the CGNAT, ULA or mapped-address arm -> that address counts as public.
    #[test]
    fn only_public_addresses_are_public() {
        for private in [
            "127.0.0.1",
            "10.1.2.3",
            "172.16.0.1",
            "192.168.1.5",
            "169.254.169.254",
            "100.64.0.1",
            "100.127.255.255",
            "0.0.0.0",
            "224.0.0.1",
            "255.255.255.255",
            "::1",
            "::",
            "fe80::1",
            "fc00::1",
            "fd12:3456::1",
            "ff02::1",
            "::ffff:127.0.0.1",
            "::ffff:169.254.169.254",
            "::ffff:10.0.0.1",
            "::127.0.0.1",
            "64:ff9b::a9fe:a9fe",
        ] {
            assert!(!is_public(private.parse().unwrap()), "{private}");
        }
        for public in [
            "1.1.1.1",
            "100.128.0.1",
            "159.69.1.1",
            "2a01:4f8::1",
            "::ffff:1.1.1.1",
        ] {
            assert!(is_public(public.parse().unwrap()), "{public}");
        }
    }
}
