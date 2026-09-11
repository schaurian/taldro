use crate::error::{AppError, AppResult, FieldError};

/// The message for U+0000, stated once because five modules enforce the rule and their tests
/// assert it.
///
/// Postgres cannot store the character. A `text` bind carrying one fails with SQLSTATE 22021
/// (`invalid byte sequence for encoding "UTF8": 0x00`) and a `jsonb` bind with 22P05
/// (`unsupported Unicode escape sequence`), both while the server processes the Bind message —
/// before execution, so a `select` fails as hard as an `insert`. Unrejected, ordinary client
/// input becomes the 500 that spec section 11 promises it can never become.
///
/// Only U+0000. Every other control character is storable, and whether a name may hold one is a
/// product question spec section 10 has not answered; this is a correctness rule of the `text`
/// type, not a limit. (Tags are the exception, and only because section 9 says so.)
pub const NO_NUL: &str = "must not contain the null character (U+0000)";

/// True when `value` carries U+0000. Trimming is no defence: `str::trim` removes White_Space and
/// U+0000 is `Cc`, so a value of a single NUL survives both `trim` and a `min = 1` length bound.
pub fn has_nul(value: &str) -> bool {
    value.contains('\0')
}

/// The one-shot form of [`Validator::no_nul`], for a handler with no other field errors to
/// accumulate — a path or query parameter. Returns the value so it can be bound directly.
pub fn no_nul_field<'a>(field: &str, value: &'a str) -> AppResult<&'a str> {
    if has_nul(value) {
        return Err(AppError::field(field, NO_NUL));
    }
    Ok(value)
}

#[derive(Default)]
pub struct Validator {
    errors: Vec<FieldError>,
}

impl Validator {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn fail(&mut self, field: &str, message: &str) {
        self.errors.push(FieldError {
            field: field.to_owned(),
            message: message.to_owned(),
        });
    }

    /// Reports [`NO_NUL`] on `field` when `value` carries U+0000. Returns false when it fired, so
    /// a caller with further checks can stop. The rule has to be reported for every value that
    /// breaks it: it is the length check that may be skipped, never this one.
    pub fn no_nul(&mut self, field: &str, value: &str) -> bool {
        if has_nul(value) {
            self.fail(field, NO_NUL);
            return false;
        }
        true
    }

    /// Trims, then checks the character count is within `min..=max`. Returns the trimmed value.
    pub fn text(&mut self, field: &str, value: &str, min: usize, max: usize) -> String {
        let trimmed = value.trim().to_owned();
        // Ahead of the bounds, and in place of them. A value of one NUL passes `min = 1`, so the
        // length check cannot be relied on to catch it; and a second message about the length
        // would not help a client whose value is unstorable either way.
        if !self.no_nul(field, &trimmed) {
            return trimmed;
        }
        let n = trimmed.chars().count();
        if n < min {
            self.fail(field, &format!("must be at least {min} characters"));
        } else if n > max {
            self.fail(field, &format!("must be at most {max} characters"));
        }
        trimmed
    }

    /// No trimming; checks the character count is at most `max`.
    pub fn long_text(&mut self, field: &str, value: &str, max: usize) -> String {
        if !self.no_nul(field, value) {
            return value.to_owned();
        }
        if value.chars().count() > max {
            self.fail(field, &format!("must be at most {max} characters"));
        }
        value.to_owned()
    }

    pub fn range_i32(&mut self, field: &str, value: i32, min: i32, max: i32) {
        if value < min || value > max {
            self.fail(field, &format!("must be between {min} and {max}"));
        }
    }

    pub fn finish(self) -> AppResult<()> {
        if self.errors.is_empty() {
            Ok(())
        } else {
            Err(AppError::Validation(self.errors))
        }
    }
}

/// Trims and lowercases. Accepts `local@domain.tld` shapes only.
pub fn normalize_email(raw: &str) -> Result<String, &'static str> {
    let email = raw.trim().to_lowercase();
    // Here rather than at the two call sites: `login` maps every `Err` onto an empty address and
    // a 401, which is the behaviour it should keep, and `register` maps it onto a 422 naming
    // `email`. Fixing the shared function gives each the right answer without touching either.
    // The whitespace test below does not cover it — U+0000 is `Cc`, not White_Space.
    if has_nul(&email) {
        return Err(NO_NUL);
    }
    let n = email.chars().count();
    if !(3..=254).contains(&n) {
        return Err("must be 3 to 254 characters");
    }
    let Some((local, domain)) = email.split_once('@') else {
        return Err("must contain @");
    };
    if local.is_empty()
        || domain.is_empty()
        || !domain.contains('.')
        || domain.starts_with('.')
        || domain.ends_with('.')
        || email.chars().any(char::is_whitespace)
    {
        return Err("is not a valid email address");
    }
    Ok(email)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn text_trims_and_reports_bounds() {
        let mut v = Validator::new();
        assert_eq!(v.text("name", "  Box  ", 1, 200), "Box");
        v.text("empty", "   ", 1, 10);
        v.text("long", &"x".repeat(11), 1, 10);
        let err = v.finish().unwrap_err();
        let AppError::Validation(fields) = err else {
            panic!()
        };
        assert_eq!(fields.len(), 2);
        assert_eq!(fields[0].field, "empty");
        assert_eq!(fields[1].field, "long");
    }

    #[test]
    fn range_checks_both_ends() {
        let mut v = Validator::new();
        v.range_i32("q", -1, 0, 10);
        v.range_i32("q2", 11, 0, 10);
        v.range_i32("ok", 5, 0, 10);
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(fields.len(), 2);
    }

    #[test]
    fn a_nul_is_reported_on_the_field_that_carries_it() {
        let mut v = Validator::new();
        // A lone NUL passes `min = 1`: `trim` leaves it (it is `Cc`, not White_Space) and it
        // counts as one character, so only the NUL check catches it.
        assert!(!'\u{0}'.is_whitespace());
        v.text("name", "\u{0}", 1, 100);
        v.long_text("description", "a\u{0}b", 10);
        assert!(v.no_nul("clean", "a b"));
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        let named: Vec<&str> = fields.iter().map(|f| f.field.as_str()).collect();
        assert_eq!(named, ["name", "description"]);
        assert!(fields.iter().all(|f| f.message == NO_NUL));
    }

    #[test]
    fn no_nul_field_names_the_parameter_it_was_given() {
        assert_eq!(no_nul_field("tag", "shelf").unwrap(), "shelf");
        let AppError::Validation(fields) = no_nul_field("tag", "sh\u{0}elf").unwrap_err() else {
            panic!()
        };
        assert_eq!(fields.len(), 1);
        assert_eq!(fields[0].field, "tag");
        assert_eq!(fields[0].message, NO_NUL);
    }

    #[test]
    fn email_normalisation() {
        assert_eq!(
            normalize_email("  A@Example.COM "),
            Ok("a@example.com".to_owned())
        );
        assert!(normalize_email("nope").is_err());
        assert!(normalize_email("@example.com").is_err());
        assert!(normalize_email("a@localhost").is_err());
        assert!(normalize_email("a b@example.com").is_err());
        assert!(normalize_email("a@.com").is_err());
        assert_eq!(normalize_email(" A\u{0}@Example.com "), Err(NO_NUL));
    }
}
