//! The re-checks a request makes, in the transaction that writes, of what it was authorised by.
//!
//! A request that acts on a credential learns what it may do before it writes: `login`, `POST
//! /me/password`, `POST /me/email` and `DELETE /me` read the account's password hash and verify
//! it -- queueing for the argon2 memory budget first, up to two seconds, and paying for one or two
//! argon2 runs -- and every authenticated request found its session in the extractor. A password
//! change that commits in between is invisible to the write that follows, and before #312 that
//! write went ahead: a login with the old password minted a working token after a reset, a thief's
//! password change wrote the leaked password back over the operator's, and a thief's email change
//! stored its link after the reset had ended every link. The remedy for a leaked password did not
//! evict a thief who kept one request in flight.
//!
//! So the write re-checks, under a lock, everything the request relied on, and does nothing if any
//! of it has gone:
//!
//! * The **account row** first, always. Every password change locks it -- `replace_password`
//!   updates it, `taldro set-password` and `link::consume` lock it `for update` before anything
//!   else -- so a share lock here either waits for a change in progress and then sees its result,
//!   or makes the change wait until this transaction has committed, and the change then ends
//!   whatever this one wrote: a later statement of the change sees a committed row that an earlier
//!   snapshot would not have. One lock order, the account row before any token or link row, is
//!   also what keeps two of these from deadlocking on each other.
//! * The **password hash** the request verified, compared on that locked row. Argon2 salts every
//!   hash, so any change -- even back to the same password -- is a different string.
//! * The **session** the request came with, `for key share`, which a revocation's `delete` waits
//!   for: revoked before, and the write is refused; revoked after, and the revocation still ends
//!   it.

use sqlx::PgTransaction;
use uuid::Uuid;

use crate::error::{AppError, AppResult};

/// Share-locks the account row for the rest of `tx` and checks it still has `verified_hash`.
///
/// `invalid_credentials` when it does not -- the password the caller proved is no longer the
/// account's -- and when the account is gone.
pub(crate) async fn password_unchanged(
    tx: &mut PgTransaction<'_>,
    user_id: Uuid,
    verified_hash: &str,
) -> AppResult<()> {
    sqlx::query_scalar!(
        "select id from users where id = $1 and password_hash = $2 for share",
        user_id,
        verified_hash
    )
    .fetch_optional(&mut **tx)
    .await?
    .map(drop)
    .ok_or(AppError::InvalidCredentials)
}

/// Share-locks the account row for the rest of `tx`, for a write that verified no password but
/// must not cross a password change either. `unauthorized` when the account is gone.
pub(crate) async fn account_held(tx: &mut PgTransaction<'_>, user_id: Uuid) -> AppResult<()> {
    sqlx::query_scalar!("select id from users where id = $1 for share", user_id)
        .fetch_optional(&mut **tx)
        .await?
        .map(drop)
        .ok_or(AppError::Unauthorized)
}

/// Key-share-locks the session `token_id` of `user_id` for the rest of `tx` and checks it still
/// exists. `unauthorized` when it does not: the request is no longer authenticated.
///
/// After the account row, never before it: see the module comment on the one lock order.
pub(crate) async fn session_live(
    tx: &mut PgTransaction<'_>,
    user_id: Uuid,
    token_id: Uuid,
) -> AppResult<()> {
    sqlx::query_scalar!(
        "select id from api_tokens where id = $1 and user_id = $2 for key share",
        token_id,
        user_id
    )
    .fetch_optional(&mut **tx)
    .await?
    .map(drop)
    .ok_or(AppError::Unauthorized)
}
