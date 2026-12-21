//! The print agent's credential (spec *Security and limits*): `tpa_` and 32 random bytes,
//! base64url (decided question 1), SHA-256 at rest, bound to one agent row and through it to one
//! inventory. This extractor is taken by the four `/api/v1/agent/*` routes and by nothing else;
//! `CurrentUser` accepts `tal_` tokens only, so neither credential opens the other's routes.

use axum::extract::FromRequestParts;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::error::AppError;

pub const PREFIX: &str = "tpa_";

/// A new credential and its SHA-256: `tpa_` and 32 random bytes, base64url (decided question 1).
pub fn generate() -> (String, Vec<u8>) {
    use base64::Engine;
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    use rand::TryRng;
    let mut bytes = [0u8; 32];
    rand::rngs::SysRng
        .try_fill_bytes(&mut bytes)
        .expect("the OS random number generator failed");
    let plain = format!("{PREFIX}{}", URL_SAFE_NO_PAD.encode(bytes));
    let hash = crate::auth::token::hash_of(&plain);
    (plain, hash)
}

/// A paired, unrevoked agent.
#[derive(Clone, Debug)]
pub struct Agent {
    pub id: Uuid,
    pub inventory_id: Uuid,
}

/// The bearer of an `Authorization` header, scheme case-insensitive (RFC 9110 section 11.1), as
/// `CurrentUser` reads it.
pub(crate) fn bearer(parts: &Parts) -> Option<&str> {
    parts
        .headers
        .get(AUTHORIZATION)
        .and_then(|v| v.to_str().ok())?
        .split_once(' ')
        .filter(|(scheme, _)| scheme.eq_ignore_ascii_case("Bearer"))
        .map(|(_, token)| token.trim())
}

impl FromRequestParts<AppState> for Agent {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, AppError> {
        let plain = bearer(parts)
            .filter(|t| t.len() > PREFIX.len() && t.starts_with(PREFIX))
            .ok_or(AppError::Unauthorized)?;
        let hash = crate::auth::token::hash_of(plain);
        // One round trip: find the agent and stamp it seen. A revoked agent matches nothing, so
        // its very next request is a 401 (spec *Revocation*).
        let row = sqlx::query!(
            r#"update print_agents set last_seen_at = now()
               where credential_hash = $1 and revoked_at is null
               returning id, inventory_id"#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        Ok(Agent {
            id: row.id,
            inventory_id: row.inventory_id,
        })
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_credential_is_tpa_and_43_characters_and_hashes_to_32_bytes() {
        let (a, ha) = super::generate();
        let (b, _) = super::generate();
        assert!(a.starts_with(super::PREFIX) && a.len() == 47, "{a}");
        assert_ne!(a, b);
        assert_eq!(ha, crate::auth::token::hash_of(&a));
        assert_eq!(ha.len(), 32);
    }
}
