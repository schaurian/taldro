use axum::extract::FromRequestParts;
use axum::http::Method;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::auth::token;
use crate::auth::tokens::TokenKind;
use crate::error::AppError;

#[derive(Clone, Debug)]
pub struct CurrentUser {
    pub id: Uuid,
    pub token_id: Uuid,
    pub kind: TokenKind,
    pub read_only: bool,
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
        // Whether the token is past its `expires_at` is answered by the same clock as the stamp.
        let row = sqlx::query!(
            r#"
            with found as (
                select id, user_id, kind, expires_at, read_only, last_used_at
                from api_tokens where token_hash = $1
            ),
            touched as (
                update api_tokens set last_used_at = now()
                where id = (select id from found)
                  and (last_used_at is null or last_used_at < now() - interval '5 minutes')
            )
            select id, user_id, kind as "kind: TokenKind", read_only,
                   coalesce(expires_at <= now(), false) as "expired!"
            from found
            "#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        if row.expired {
            // Gone for good on the request that met it: the hourly sweep would remove it within
            // the hour anyway, and a token that keeps answering "expired" is a token that keeps
            // being tried.
            sqlx::query!("delete from api_tokens where id = $1", row.id)
                .execute(&state.pool)
                .await?;
            return Err(AppError::TokenExpired);
        }
        let user = CurrentUser {
            id: row.user_id,
            token_id: row.id,
            kind: row.kind,
            read_only: row.read_only,
        };
        // By method and in one place, so a write route added later cannot forget it: HEAD is the
        // GET it stands for, and everything else changes something. Written as two comparisons
        // rather than the plan's `matches!`: `Method::GET` is an associated constant of a type
        // that is not structural-match, so it cannot be a pattern.
        if user.read_only && parts.method != Method::GET && parts.method != Method::HEAD {
            return Err(AppError::TokenReadOnly);
        }
        tracing::Span::current().record("user_id", tracing::field::display(user.id));
        parts.extensions.insert(user.clone());
        Ok(user)
    }
}

/// `Option<CurrentUser>`: for the public routes that answer a signed-in caller differently. No
/// `Authorization` header is `None`, and so is one that names no live token -- a stale bearer on a
/// public page is an anonymous visit, not a 401. Anything else (a database error) still fails.
impl axum::extract::OptionalFromRequestParts<AppState> for CurrentUser {
    type Rejection = AppError;

    async fn from_request_parts(
        parts: &mut Parts,
        state: &AppState,
    ) -> Result<Option<Self>, AppError> {
        if !parts.headers.contains_key(AUTHORIZATION) {
            return Ok(None);
        }
        match <CurrentUser as FromRequestParts<AppState>>::from_request_parts(parts, state).await {
            Ok(user) => Ok(Some(user)),
            Err(AppError::Unauthorized | AppError::TokenExpired) => Ok(None),
            Err(e) => Err(e),
        }
    }
}
