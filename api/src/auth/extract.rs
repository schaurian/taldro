use axum::extract::FromRequestParts;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::auth::token;
use crate::error::AppError;

#[derive(Clone, Debug)]
pub struct CurrentUser {
    pub id: Uuid,
    pub token_id: Uuid,
}

impl FromRequestParts<AppState> for CurrentUser {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, AppError> {
        if let Some(cached) = parts.extensions.get::<CurrentUser>() {
            return Ok(cached.clone());
        }
        let header = parts
            .headers
            .get(AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .ok_or(AppError::Unauthorized)?;
        // RFC 9110 section 11.1: the scheme is case-insensitive, so `bearer` -- which several
        // client libraries send -- is the same credential as `Bearer`. Only the scheme is; the
        // token after it is compared byte for byte.
        let plain = header
            .split_once(' ')
            .filter(|(scheme, _)| scheme.eq_ignore_ascii_case("Bearer"))
            .map(|(_, token)| token.trim())
            .ok_or(AppError::Unauthorized)?;
        if !plain.starts_with(token::PREFIX) {
            return Err(AppError::Unauthorized);
        }
        let hash = token::hash_of(plain);
        // One round trip: read the token and, when its last use is older than five minutes
        // or unset, stamp it. The data-modifying CTE runs even though nothing selects from it.
        let row = sqlx::query!(
            r#"
            with found as (
                select id, user_id, last_used_at from api_tokens where token_hash = $1
            ),
            touched as (
                update api_tokens set last_used_at = now()
                where id = (select id from found)
                  and (last_used_at is null or last_used_at < now() - interval '5 minutes')
            )
            select id, user_id from found
            "#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        let user = CurrentUser {
            id: row.user_id,
            token_id: row.id,
        };
        tracing::Span::current().record("user_id", tracing::field::display(user.id));
        parts.extensions.insert(user.clone());
        Ok(user)
    }
}
