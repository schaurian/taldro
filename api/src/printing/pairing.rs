//! Pairing codes (spec *Setup and pairing*).

use std::time::Duration;

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use rand::{Rng, RngExt};
use sha2::{Digest, Sha256};
use sqlx::PgConnection;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner};
use crate::printing::dto::Pairing;

/// No 0, O, 1, I or L (decided question 13).
pub const ALPHABET: &[u8; 31] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 8;
/// Wrong codes per address per window (decided question 14).
pub const ATTEMPTS: u32 = 5;
pub const ATTEMPT_WINDOW: Duration = Duration::from_secs(600);

pub fn mint<R: Rng + ?Sized>(rng: &mut R) -> String {
    (0..CODE_LEN)
        .map(|_| ALPHABET[rng.random_range(0..ALPHABET.len())] as char)
        .collect()
}

/// What a person typed, as the code it was: upper case, no spaces, no dashes.
pub fn normalize(input: &str) -> String {
    input
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .flat_map(char::to_uppercase)
        .collect()
}

pub fn hash(code: &str) -> Vec<u8> {
    Sha256::digest(normalize(code).as_bytes()).to_vec()
}

/// The one statement that makes a code single use: whoever's update matches first gets the
/// inventory, and a used, expired or unknown code matches nothing.
pub async fn claim(conn: &mut PgConnection, code: &str) -> AppResult<Option<Uuid>> {
    Ok(sqlx::query_scalar!(
        r#"update print_pairings set used_at = now()
           where code_hash = $1 and used_at is null and expires_at > now()
           returning inventory_id"#,
        hash(code)
    )
    .fetch_optional(conn)
    .await?)
}

/// A single-use pairing code for a new print agent, valid ten minutes.
#[utoipa::path(post, path = "/inventories/{inv}/printers/pairings", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 201, description = "The code and where the agent must reach this server", body = Pairing),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn create_pairing(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<(StatusCode, Json<Pairing>)> {
    let code = mint(&mut rand::rng());
    let expires_at = sqlx::query_scalar!(
        r#"insert into print_pairings (id, inventory_id, code_hash, created_by, expires_at)
           values ($1, $2, $3, $4, now() + interval '10 minutes')
           returning expires_at"#,
        Uuid::now_v7(),
        m.inventory_id,
        hash(&code),
        m.user.id
    )
    .fetch_one(&state.pool)
    .await?;
    Ok((
        StatusCode::CREATED,
        Json(Pairing {
            code,
            expires_at,
            api_url: state.config.public_api_url.clone(),
        }),
    ))
}
