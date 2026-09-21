//! Plans: the signed plan key a customer is sold, and the arithmetic derived from its claims.
//!
//! Nothing here reads the clock, the environment, a socket or the database. The API's plan
//! resolution (`TALDRO_PLAN_KEY`, `plan_claims`, the per-inventory cache) sits above this module
//! and is not part of it; the `plan_key` binary sits beside it and shares it by construction, so
//! the tool that issues a key and the server that reads one can never disagree about what it means.

pub mod allowance;
pub mod dto;
pub mod handlers;
pub mod key;
pub mod period;
