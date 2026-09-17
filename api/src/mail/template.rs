//! The three mail texts. Plain files with three placeholders, no HTML, one link each.

use std::time::Duration;

use crate::mail::link::Kind;

const VERIFY: &str = include_str!("templates/verify.txt");
const RESET: &str = include_str!("templates/reset.txt");
const EMAIL_CHANGE: &str = include_str!("templates/email_change.txt");

pub const SUBJECT_PREFIX: &str = "[taldro] ";

pub fn subject(kind: Kind) -> String {
    let what = match kind {
        Kind::Verify => "Verify your email",
        Kind::Reset => "Reset your password",
        Kind::EmailChange => "Confirm your new email",
    };
    format!("{SUBJECT_PREFIX}{what}")
}

/// The subject and the body of one mail.
///
/// The display name is substituted last, after the link and the TTL: it is the one value a person
/// typed, and a name that happens to contain `{{link}}` must land in the mail as those characters,
/// not as a second copy of the link.
pub fn render(kind: Kind, display_name: &str, link: &str, ttl: Duration) -> (String, String) {
    let template = match kind {
        Kind::Verify => VERIFY,
        Kind::Reset => RESET,
        Kind::EmailChange => EMAIL_CHANGE,
    };
    let body = template
        .replace("{{link}}", link)
        .replace("{{ttl}}", &format_ttl(ttl))
        .replace("{{display_name}}", display_name);
    (subject(kind), body)
}

/// `24 hours`, `90 minutes`, `45 seconds`, `7 days`: the largest unit that divides the duration
/// exactly, with days only from two days up so the default reads as the "24h" it was set as.
pub fn format_ttl(ttl: Duration) -> String {
    let s = ttl.as_secs();
    let (n, unit) = if s >= 2 * 86_400 && s.is_multiple_of(86_400) {
        (s / 86_400, "day")
    } else if s > 0 && s.is_multiple_of(3600) {
        (s / 3600, "hour")
    } else if s > 0 && s.is_multiple_of(60) {
        (s / 60, "minute")
    } else {
        (s, "second")
    };
    format!("{n} {unit}{}", if n == 1 { "" } else { "s" })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: drop `[taldro] ` from `subject` -> "the subject is not prefixed".
    #[test]
    fn every_template_has_one_link_and_states_the_ttl() {
        for kind in [Kind::Verify, Kind::Reset, Kind::EmailChange] {
            let (subject, body) = render(
                kind,
                "Kim",
                "https://ui.test/x?token=T",
                Duration::from_secs(3600),
            );
            assert!(subject.starts_with("[taldro] "), "{subject}");
            assert_eq!(
                body.matches("https://ui.test/x?token=T").count(),
                1,
                "{body}"
            );
            assert!(body.contains("1 hour"), "{body}");
            assert!(body.contains("Hi Kim,"), "{body}");
            assert!(!body.contains("{{"), "a placeholder survived: {body}");
            assert!(!body.contains('<'), "no HTML: {body}");
            assert!(
                body.ends_with("ᵔ▭ᵔ taldro\n"),
                "missing brand signature: {body}"
            );
        }
    }

    /// Mutation: substitute the display name first -> the link count reads 2.
    #[test]
    fn a_display_name_is_never_expanded() {
        let (_, body) = render(
            Kind::Verify,
            "{{link}}",
            "https://ui.test/v?token=T",
            Duration::from_secs(60),
        );
        assert_eq!(body.matches("https://ui.test/v?token=T").count(), 1);
        assert!(body.contains("Hi {{link}},"), "{body}");
    }

    /// Mutation: drop the two-day floor on the `day` arm -> `24 hours` reads `1 day`.
    #[test]
    fn ttls_read_naturally() {
        assert_eq!(format_ttl(Duration::from_secs(45)), "45 seconds");
        assert_eq!(format_ttl(Duration::from_secs(60)), "1 minute");
        assert_eq!(format_ttl(Duration::from_secs(5400)), "90 minutes");
        assert_eq!(format_ttl(Duration::from_secs(3600)), "1 hour");
        assert_eq!(format_ttl(Duration::from_secs(86_400)), "24 hours");
        assert_eq!(format_ttl(Duration::from_secs(7 * 86_400)), "7 days");
    }
}
