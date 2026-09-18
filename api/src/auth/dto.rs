use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::auth::tokens::TokenKind;
use crate::inventories::model::InventorySummary;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct RegisterRequest {
    /// Trimmed and lowercased before the bounds are read, so the 3 to 254 is the address after
    /// normalisation. It must also carry an `@` with a non-empty local part and a dot in the
    /// domain, and no control character; `format: email` is the schema's word for that half.
    #[schema(format = Email, min_length = 3, max_length = 254)]
    pub email: String,
    #[schema(min_length = 8, max_length = 128)]
    pub password: String,
    /// Trimmed; no control characters.
    #[schema(min_length = 1, max_length = 100)]
    pub display_name: String,
    /// Required unless this is the very first user of the instance.
    pub invite_code: Option<String>,
    /// Name for the token issued with the account, e.g. the device. Defaults to "first login".
    #[schema(min_length = 1, max_length = 100)]
    pub token_name: Option<String>,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct LoginRequest {
    /// Verified, not validated: this route looks the address up rather than checking its shape,
    /// so one it cannot make sense of is the same 401 as a wrong password. No `format` and no
    /// bounds, deliberately -- spec section 10 has login keep its own answer and map every
    /// address error onto a 401, so that an unauthenticated caller cannot tell a malformed
    /// address from a wrong password. Either would promise a 422 this route never sends for this
    /// field, and would stop a generated client sending an address the API would have accepted.
    /// `RegisterRequest::email` carries them, because that route does answer 422 on the address.
    pub email: String,
    /// No bounds, and deliberately none: login never validates the password, it verifies it, and
    /// an address or a password it cannot make sense of is the same 401 as a wrong one. Bounding
    /// the field here would promise a 422 that spec section 5 says this route must never send.
    pub password: String,
    #[schema(min_length = 1, max_length = 100)]
    pub token_name: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct UserDto {
    pub id: Uuid,
    pub email: String,
    pub display_name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    /// When the address was confirmed; `null` until the verification link is used. Always set
    /// on a server without mail, where every account counts as verified.
    // On every response, and still declared optional in the document for the reason the
    // numbering fields on `InventorySummary` are: the committed app and web clients build
    // `UserDto` values in their tests, and a required field would stop those compiling until
    // the web and Android plans rewrite them. Then `required = false` can go.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub email_verified_at: Option<OffsetDateTime>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AuthResponse {
    pub token: String,
    pub user: UserDto,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct RegisterResponse {
    pub token: String,
    pub user: UserDto,
    pub inventory: InventorySummary,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct TokenDto {
    pub id: Uuid,
    pub name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub last_used_at: Option<OffsetDateTime>,
    pub current: bool,
    // The three below are on every response and still declared optional in the document, for
    // the reason `UserDto::email_verified_at` is: the committed clients build `TokenDto` values
    // in their tests. The web and Android plans drop `required = false` once they carry them.
    /// `session`: a login; `api`: a named token created with `POST /me/tokens`.
    #[schema(required = false)]
    pub kind: TokenKind,
    /// When the token stops working; `null` for one that never does. A token past it is not listed.
    #[serde(with = "time::serde::rfc3339::option")]
    #[schema(required = false)]
    pub expires_at: Option<OffsetDateTime>,
    /// A read-only token may only GET and HEAD.
    #[schema(required = false)]
    pub read_only: bool,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct UpdateMeRequest {
    /// Trimmed; no control characters.
    #[schema(min_length = 1, max_length = 100)]
    pub display_name: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ChangePasswordRequest {
    /// Unbounded for the reason `LoginRequest::password` is: it is verified, not validated, and a
    /// wrong one is a 401.
    pub current_password: String,
    #[schema(min_length = 8, max_length = 128)]
    pub new_password: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DeleteMeRequest {
    /// Unbounded: verified, not validated; a wrong one is a 401.
    pub password: String,
}
