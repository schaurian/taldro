//! Disposable email domains: the vendored list in `api/assets/disposable-email-domains/`
//! (CC0, see its README for the source commit and how to refresh it).
//!
//! A check against a list compiled into the binary, nothing more: no lookup leaves the server, and
//! nothing about the address is stored by it. Only an open server consults it (`register`): an
//! invite-only one has a member vouching for every newcomer.

use std::collections::HashSet;
use std::sync::LazyLock;

const LIST: &str = include_str!("../../assets/disposable-email-domains/blocklist.conf");

static DOMAINS: LazyLock<HashSet<&'static str>> = LazyLock::new(|| {
    LIST.lines()
        .map(str::trim)
        .filter(|l| !l.is_empty() && !l.starts_with('#'))
        .collect()
});

/// Whether `email`'s domain, or any parent domain of it, is on the list: `x@mailinator.com` and
/// `x@a.b.mailinator.com` both are, `x@taldromailinator.com` is not. Case-insensitive; an address
/// without an `@` is not disposable (validation refuses it before this is asked).
pub fn is_disposable(email: &str) -> bool {
    let Some((_, domain)) = email.rsplit_once('@') else {
        return false;
    };
    let domain = domain.trim().trim_end_matches('.').to_ascii_lowercase();
    let mut rest = domain.as_str();
    loop {
        if DOMAINS.contains(rest) {
            return true;
        }
        match rest.split_once('.') {
            Some((_, parent)) if parent.contains('.') => rest = parent,
            // A bare TLD is never on the list and never worth a lookup.
            _ => return false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation: `DOMAINS.contains(rest)` -> `false` -> every assertion that expects `true` fails.
    #[test]
    fn a_listed_domain_is_disposable() {
        assert!(is_disposable("someone@mailinator.com"));
        assert!(is_disposable("Someone@MAILINATOR.COM"));
        assert!(is_disposable("x@guerrillamail.com."));
    }

    /// Mutation: return after the first lookup instead of walking up -> the subdomain is allowed.
    #[test]
    fn a_subdomain_of_a_listed_domain_is_disposable() {
        assert!(is_disposable("someone@inbox.mailinator.com"));
        assert!(is_disposable("someone@a.b.mailinator.com"));
    }

    /// Mutation: a suffix match (`ends_with`) instead of a label walk -> `taldromailinator.com` is
    /// refused.
    #[test]
    fn an_ordinary_domain_is_not() {
        assert!(!is_disposable("someone@example.com"));
        assert!(!is_disposable("someone@gmail.com"));
        assert!(!is_disposable("someone@taldromailinator.com"));
        assert!(!is_disposable("no-at-sign"));
    }

    /// The vendored file is what the script promises: bare lowercase domains, and plenty of them.
    #[test]
    fn the_vendored_list_is_bare_domains() {
        assert!(DOMAINS.len() > 1000, "{}", DOMAINS.len());
        for d in DOMAINS.iter() {
            assert!(
                d.chars()
                    .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '.' || c == '-'),
                "{d:?}"
            );
        }
    }
}
