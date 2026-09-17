//! API tokens: the kind of a bearer, and (from Task 10 on) their expiry sweep and creation.

use serde::{Deserialize, Serialize};

/// What a row of `api_tokens` is: a login session, or a named token a person created to act as
/// themselves from a script. Stored as text with a check constraint, the same way `Role` is.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, sqlx::Type, utoipa::ToSchema,
)]
#[serde(rename_all = "lowercase")]
#[sqlx(type_name = "text", rename_all = "lowercase")]
pub enum TokenKind {
    Session,
    Api,
}

impl TokenKind {
    pub fn as_str(self) -> &'static str {
        match self {
            TokenKind::Session => "session",
            TokenKind::Api => "api",
        }
    }
}
