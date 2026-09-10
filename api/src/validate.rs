use crate::error::{AppError, AppResult, FieldError};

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

    /// Trims, then checks the character count is within `min..=max`. Returns the trimmed value.
    pub fn text(&mut self, field: &str, value: &str, min: usize, max: usize) -> String {
        let trimmed = value.trim().to_owned();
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
    }
}
