# Task 1: Crate skeleton, config, errors, health

**Files:**
- Create: `compose.yml`, `.env.example`
- Create: `api/Cargo.toml`, `api/rustfmt.toml`
- Create: `api/src/main.rs`, `api/src/lib.rs`, `api/src/config.rs`, `api/src/error.rs`, `api/src/validate.rs`, `api/src/openapi.rs`
- Test: `api/tests/health.rs`

**Interfaces:**
- Consumes: nothing.
- Produces: `AppState`, `build()`, `router()`, `AppError` with every variant, `AppJson`/`AppPath`/`AppQuery`, `error_finalizer`, `Validator`, `normalize_email`, `Config`, `openapi::ApiDoc`. Exact signatures in the README.

- [ ] **Step 1: Local Postgres**

Create `compose.yml` at the repository root:

```yaml
services:
  postgres:
    image: postgres:18-alpine
    environment:
      POSTGRES_USER: taldro
      POSTGRES_PASSWORD: taldro
      POSTGRES_DB: taldro
    ports:
      - "5432:5432"
    volumes:
      - pgdata:/var/lib/postgresql
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U taldro -d taldro"]
      interval: 2s
      timeout: 2s
      retries: 30
volumes:
  pgdata:
```

Create `.env.example`:

```
DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro
TALDRO_BIND=127.0.0.1:8080
TALDRO_DB_MAX_CONNECTIONS=10
TALDRO_MAX_IMAGE_BYTES=10485760
TALDRO_TRASH_RETENTION_DAYS=30
TALDRO_DOCS=true
TALDRO_LOG_FORMAT=text
RUST_LOG=info,taldro=debug
```

Run: `docker compose up -d postgres && docker compose ps`
Expected: postgres `healthy`.

- [ ] **Step 2: Cargo manifest**

Create `api/Cargo.toml`. All dependencies for the whole plan are declared now so later tasks never edit this file.

```toml
[package]
name = "taldro"
version = "0.0.0" # x-release-please-version
edition = "2024"
rust-version = "1.85"
publish = false

[lib]
path = "src/lib.rs"

[[bin]]
name = "taldro"
path = "src/main.rs"

[dependencies]
anyhow = "1"
argon2 = "0.5"
axum = { version = "0.8", features = ["macros"] }
base64 = "0.22"
clap = { version = "4", features = ["derive"] }
dotenvy = "0.15"
http = "1"
http-body-util = "0.1"
image = { version = "0.25", default-features = false, features = ["jpeg", "png", "webp"] }
kamadak-exif = "0.6"
metrics = "0.24"
metrics-exporter-prometheus = { version = "0.18", default-features = false }
rand = "0.8"
serde = { version = "1", features = ["derive"] }
serde_json = "1"
sha2 = "0.10"
sqlx = { version = "0.8", features = ["runtime-tokio", "tls-rustls", "postgres", "uuid", "time", "json", "migrate"] }
thiserror = "2"
time = { version = "0.3", features = ["serde-well-known", "macros"] }
tokio = { version = "1", features = ["full"] }
tower = { version = "0.5", features = ["util"] }
tower-http = { version = "0.6", features = ["trace", "timeout", "compression-gzip", "request-id", "limit", "util"] }
tracing = "0.1"
tracing-subscriber = { version = "0.3", features = ["env-filter", "json"] }
utoipa = { version = "5", features = ["axum_extras", "uuid", "time"] }
utoipa-axum = "0.2"
utoipa-swagger-ui = { version = "9", features = ["axum", "vendored"] }
uuid = { version = "1", features = ["v7", "serde"] }

[dev-dependencies]
base64 = "0.22"
bytes = "1"
```

Create `api/rustfmt.toml`:

```toml
edition = "2024"
```

- [ ] **Step 3: Config with unit tests**

Create `api/src/config.rs`:

```rust
use std::net::SocketAddr;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

#[derive(Clone, Debug)]
pub struct Config {
    pub database_url: String,
    pub bind: SocketAddr,
    pub db_max_connections: u32,
    pub max_image_bytes: usize,
    pub trash_retention_days: u32,
    pub docs: bool,
    pub log_format: LogFormat,
}

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{0} is invalid: {1}")]
    Invalid(&'static str, String),
}

impl Config {
    pub fn from_env() -> Result<Config, ConfigError> {
        Self::from_lookup(|key| std::env::var(key).ok())
    }

    pub fn from_lookup(get: impl Fn(&str) -> Option<String>) -> Result<Config, ConfigError> {
        fn parse<T>(
            get: &impl Fn(&str) -> Option<String>,
            key: &'static str,
            default: T,
        ) -> Result<T, ConfigError>
        where
            T: std::str::FromStr,
            T::Err: std::fmt::Display,
        {
            match get(key) {
                None => Ok(default),
                Some(raw) => raw
                    .trim()
                    .parse()
                    .map_err(|e: T::Err| ConfigError::Invalid(key, e.to_string())),
            }
        }

        let database_url = get("DATABASE_URL")
            .filter(|v| !v.trim().is_empty())
            .ok_or(ConfigError::Missing("DATABASE_URL"))?;
        let log_format = match get("TALDRO_LOG_FORMAT").as_deref().map(str::trim) {
            None | Some("json") => LogFormat::Json,
            Some("text") => LogFormat::Text,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_LOG_FORMAT",
                    format!("expected json or text, got {other}"),
                ));
            }
        };
        Ok(Config {
            database_url,
            bind: parse(&get, "TALDRO_BIND", "0.0.0.0:8080".parse().expect("valid default"))?,
            db_max_connections: parse(&get, "TALDRO_DB_MAX_CONNECTIONS", 10)?,
            max_image_bytes: parse(&get, "TALDRO_MAX_IMAGE_BYTES", 10 * 1024 * 1024)?,
            trash_retention_days: parse(&get, "TALDRO_TRASH_RETENTION_DAYS", 30)?,
            docs: parse(&get, "TALDRO_DOCS", true)?,
            log_format,
        })
    }

    /// Configuration used by integration tests. The pool comes from `#[sqlx::test]`,
    /// so `database_url` is never dialled. The image limit is small so a 413 is cheap to trigger.
    pub fn for_tests() -> Config {
        Config {
            database_url: "postgres://unused@localhost/unused".to_owned(),
            bind: "127.0.0.1:0".parse().expect("valid"),
            db_max_connections: 2,
            max_image_bytes: 1024 * 1024,
            trash_retention_days: 30,
            docs: true,
            log_format: LogFormat::Text,
        }
    }

    /// JSON body limit: the largest image as base64 plus room for the rest of the document.
    pub fn body_limit(&self) -> usize {
        self.max_image_bytes * 4 / 3 + 65_536
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn lookup(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let map: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect();
        move |key| map.get(key).cloned()
    }

    #[test]
    fn defaults_apply_when_only_database_url_is_set() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.bind.port(), 8080);
        assert_eq!(c.db_max_connections, 10);
        assert_eq!(c.max_image_bytes, 10 * 1024 * 1024);
        assert_eq!(c.trash_retention_days, 30);
        assert!(c.docs);
        assert_eq!(c.log_format, LogFormat::Json);
    }

    #[test]
    fn missing_database_url_is_an_error() {
        let err = Config::from_lookup(lookup(&[])).unwrap_err();
        assert!(matches!(err, ConfigError::Missing("DATABASE_URL")));
    }

    #[test]
    fn invalid_number_names_the_variable() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "lots"),
        ]))
        .unwrap_err();
        assert!(matches!(err, ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)));
    }

    #[test]
    fn text_log_format_and_docs_off() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_LOG_FORMAT", "text"),
            ("TALDRO_DOCS", "false"),
        ]))
        .unwrap();
        assert_eq!(c.log_format, LogFormat::Text);
        assert!(!c.docs);
    }

    #[test]
    fn body_limit_covers_base64_growth() {
        let c = Config::for_tests();
        assert!(c.body_limit() > c.max_image_bytes * 4 / 3);
    }
}
```

- [ ] **Step 4: Error type and JSON extractors**

Create `api/src/error.rs`:

```rust
use axum::extract::rejection::{JsonRejection, PathRejection, QueryRejection};
use axum::extract::{FromRequest, FromRequestParts, Request};
use axum::http::StatusCode;
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use serde::Serialize;
use serde_json::{Value, json};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, utoipa::ToSchema)]
pub struct FieldError {
    pub field: String,
    pub message: String,
}

#[derive(Debug, thiserror::Error)]
pub enum AppError {
    #[error("{0}")]
    BadRequest(String),
    #[error("authentication required")]
    Unauthorized,
    #[error("invalid email or password")]
    InvalidCredentials,
    #[error("insufficient role")]
    Forbidden,
    #[error("{0} not found")]
    NotFound(&'static str),
    #[error("email already registered")]
    EmailTaken,
    #[error("tag already assigned to another item")]
    TagTaken { tag: String, item_id: Uuid },
    #[error("move would create a cycle")]
    Cycle,
    #[error("would leave an inventory without an owner")]
    LastOwner { inventory_ids: Vec<Uuid> },
    #[error("item is not in the trash")]
    NotTrashed,
    #[error("invite expired or exhausted")]
    InviteExpired,
    #[error("payload too large")]
    PayloadTooLarge,
    #[error("unsupported image format")]
    UnsupportedMediaType,
    #[error("validation failed")]
    Validation(Vec<FieldError>),
    #[error("request timed out")]
    Timeout,
    #[error("service unavailable")]
    Unavailable,
    #[error("internal error")]
    Internal(#[from] anyhow::Error),
}

pub type AppResult<T> = Result<T, AppError>;

/// The error document shared by every failure response. Referenced from the OpenAPI document.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ErrorBody {
    pub error: ErrorDetail,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct ErrorDetail {
    pub code: String,
    pub message: String,
    #[schema(value_type = Option<Object>)]
    pub details: Value,
    pub request_id: String,
}

/// Placed into response extensions by `IntoResponse`; `error_finalizer` turns it into the body.
#[derive(Clone, Debug)]
pub struct ErrorPayload {
    pub code: &'static str,
    pub message: String,
    pub details: Value,
}

impl AppError {
    pub fn status(&self) -> StatusCode {
        use AppError::*;
        match self {
            BadRequest(_) => StatusCode::BAD_REQUEST,
            Unauthorized | InvalidCredentials => StatusCode::UNAUTHORIZED,
            Forbidden => StatusCode::FORBIDDEN,
            NotFound(_) => StatusCode::NOT_FOUND,
            EmailTaken | TagTaken { .. } | Cycle | LastOwner { .. } | NotTrashed => StatusCode::CONFLICT,
            InviteExpired => StatusCode::GONE,
            PayloadTooLarge => StatusCode::PAYLOAD_TOO_LARGE,
            UnsupportedMediaType => StatusCode::UNSUPPORTED_MEDIA_TYPE,
            Validation(_) => StatusCode::UNPROCESSABLE_ENTITY,
            Timeout => StatusCode::REQUEST_TIMEOUT,
            Unavailable => StatusCode::SERVICE_UNAVAILABLE,
            Internal(_) => StatusCode::INTERNAL_SERVER_ERROR,
        }
    }

    pub fn code(&self) -> &'static str {
        use AppError::*;
        match self {
            BadRequest(_) => "bad_request",
            Unauthorized => "unauthorized",
            InvalidCredentials => "invalid_credentials",
            Forbidden => "forbidden",
            NotFound(_) => "not_found",
            EmailTaken => "email_taken",
            TagTaken { .. } => "tag_taken",
            Cycle => "cycle",
            LastOwner { .. } => "last_owner",
            NotTrashed => "not_trashed",
            InviteExpired => "invite_expired",
            PayloadTooLarge => "payload_too_large",
            UnsupportedMediaType => "unsupported_media_type",
            Validation(_) => "validation_failed",
            Timeout => "timeout",
            Unavailable => "unavailable",
            Internal(_) => "internal",
        }
    }

    fn details(&self) -> Value {
        match self {
            AppError::NotFound(resource) => json!({ "resource": resource }),
            AppError::TagTaken { tag, item_id } => json!({ "tag": tag, "item_id": item_id }),
            AppError::LastOwner { inventory_ids } => json!({ "inventory_ids": inventory_ids }),
            AppError::Validation(errors) => json!(errors),
            _ => Value::Null,
        }
    }

    pub fn field(field: &str, message: &str) -> AppError {
        AppError::Validation(vec![FieldError {
            field: field.to_owned(),
            message: message.to_owned(),
        }])
    }
}

impl From<sqlx::Error> for AppError {
    fn from(e: sqlx::Error) -> Self {
        AppError::Internal(e.into())
    }
}

impl From<JsonRejection> for AppError {
    fn from(r: JsonRejection) -> Self {
        match r {
            JsonRejection::BytesRejection(_) => AppError::PayloadTooLarge,
            other => AppError::BadRequest(other.body_text()),
        }
    }
}

impl From<PathRejection> for AppError {
    fn from(r: PathRejection) -> Self {
        AppError::BadRequest(r.body_text())
    }
}

impl From<QueryRejection> for AppError {
    fn from(r: QueryRejection) -> Self {
        AppError::BadRequest(r.body_text())
    }
}

impl IntoResponse for AppError {
    fn into_response(self) -> Response {
        if let AppError::Internal(e) = &self {
            tracing::error!(error = format!("{e:#}"), "internal error");
        }
        let message = match &self {
            AppError::Internal(_) => "internal error".to_owned(),
            other => other.to_string(),
        };
        let payload = ErrorPayload {
            code: self.code(),
            message,
            details: self.details(),
        };
        (self.status(), Extension(payload)).into_response()
    }
}

/// Serialises an `ErrorPayload` left in the response extensions into the JSON error body,
/// adding the request id from the `x-request-id` request header. Must run inside
/// `SetRequestIdLayer`.
pub async fn error_finalizer(req: Request, next: Next) -> Response {
    let request_id = req
        .headers()
        .get("x-request-id")
        .and_then(|v| v.to_str().ok())
        .unwrap_or_default()
        .to_owned();
    let mut res = next.run(req).await;
    let Some(payload) = res.extensions_mut().remove::<ErrorPayload>() else {
        return res;
    };
    let status = res.status();
    let body = json!({
        "error": {
            "code": payload.code,
            "message": payload.message,
            "details": payload.details,
            "request_id": request_id,
        }
    });
    (status, Json(body)).into_response()
}

/// `axum::Json` whose rejection is an `AppError`, so malformed bodies use the shared error shape.
#[derive(FromRequest)]
#[from_request(via(Json), rejection(AppError))]
pub struct AppJson<T>(pub T);

#[derive(FromRequestParts)]
#[from_request(via(axum::extract::Path), rejection(AppError))]
pub struct AppPath<T>(pub T);

#[derive(FromRequestParts)]
#[from_request(via(axum::extract::Query), rejection(AppError))]
pub struct AppQuery<T>(pub T);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn statuses_and_codes_follow_the_spec() {
        let cases: Vec<(AppError, StatusCode, &str)> = vec![
            (AppError::BadRequest("x".into()), StatusCode::BAD_REQUEST, "bad_request"),
            (AppError::Unauthorized, StatusCode::UNAUTHORIZED, "unauthorized"),
            (AppError::InvalidCredentials, StatusCode::UNAUTHORIZED, "invalid_credentials"),
            (AppError::Forbidden, StatusCode::FORBIDDEN, "forbidden"),
            (AppError::NotFound("item"), StatusCode::NOT_FOUND, "not_found"),
            (AppError::EmailTaken, StatusCode::CONFLICT, "email_taken"),
            (AppError::TagTaken { tag: "t".into(), item_id: Uuid::nil() }, StatusCode::CONFLICT, "tag_taken"),
            (AppError::Cycle, StatusCode::CONFLICT, "cycle"),
            (AppError::LastOwner { inventory_ids: vec![] }, StatusCode::CONFLICT, "last_owner"),
            (AppError::NotTrashed, StatusCode::CONFLICT, "not_trashed"),
            (AppError::InviteExpired, StatusCode::GONE, "invite_expired"),
            (AppError::PayloadTooLarge, StatusCode::PAYLOAD_TOO_LARGE, "payload_too_large"),
            (AppError::UnsupportedMediaType, StatusCode::UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type"),
            (AppError::Validation(vec![]), StatusCode::UNPROCESSABLE_ENTITY, "validation_failed"),
            (AppError::Timeout, StatusCode::REQUEST_TIMEOUT, "timeout"),
            (AppError::Unavailable, StatusCode::SERVICE_UNAVAILABLE, "unavailable"),
            (AppError::Internal(anyhow::anyhow!("boom")), StatusCode::INTERNAL_SERVER_ERROR, "internal"),
        ];
        for (err, status, code) in cases {
            assert_eq!(err.status(), status, "{code}");
            assert_eq!(err.code(), code);
        }
    }

    #[test]
    fn not_found_details_name_the_resource() {
        assert_eq!(AppError::NotFound("item").details(), json!({ "resource": "item" }));
    }
}
```

- [ ] **Step 5: Validator**

Create `api/src/validate.rs`:

```rust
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
        let AppError::Validation(fields) = err else { panic!() };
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
        let AppError::Validation(fields) = v.finish().unwrap_err() else { panic!() };
        assert_eq!(fields.len(), 2);
    }

    #[test]
    fn email_normalisation() {
        assert_eq!(normalize_email("  A@Example.COM "), Ok("a@example.com".to_owned()));
        assert!(normalize_email("nope").is_err());
        assert!(normalize_email("@example.com").is_err());
        assert!(normalize_email("a@localhost").is_err());
        assert!(normalize_email("a b@example.com").is_err());
        assert!(normalize_email("a@.com").is_err());
    }
}
```

- [ ] **Step 6: OpenAPI root and library entry**

Create `api/src/openapi.rs`:

```rust
use utoipa::openapi::security::{HttpAuthScheme, HttpBuilder, SecurityScheme};
use utoipa::{Modify, OpenApi};

#[derive(OpenApi)]
#[openapi(
    info(title = "taldro", description = "Home inventory with NFC and QR tags"),
    modifiers(&BearerScheme),
    components(schemas(crate::error::ErrorBody, crate::error::FieldError))
)]
pub struct ApiDoc;

struct BearerScheme;

impl Modify for BearerScheme {
    fn modify(&self, openapi: &mut utoipa::openapi::OpenApi) {
        let components = openapi.components.get_or_insert_with(Default::default);
        components.add_security_scheme(
            "bearer",
            SecurityScheme::Http(
                HttpBuilder::new()
                    .scheme(HttpAuthScheme::Bearer)
                    .bearer_format("tal_...")
                    .build(),
            ),
        );
    }
}
```

Create `api/src/lib.rs`:

```rust
pub mod config;
pub mod error;
pub mod openapi;
pub mod validate;

use axum::extract::Request;
use axum::routing::get;
use axum::{Json, Router};
use serde_json::{Value, json};
use std::sync::Arc;
use tower::ServiceBuilder;
use tower_http::request_id::{MakeRequestUuid, PropagateRequestIdLayer, SetRequestIdLayer};
use tower_http::trace::TraceLayer;
use utoipa::OpenApi;
use utoipa_axum::router::OpenApiRouter;

use crate::error::AppError;

#[derive(Clone)]
pub struct AppState {
    pub pool: sqlx::PgPool,
    pub config: Arc<config::Config>,
}

/// Builds the application router and the OpenAPI document that describes it.
pub fn build(state: AppState) -> (Router, utoipa::openapi::OpenApi) {
    let (api, openapi) = OpenApiRouter::with_openapi(openapi::ApiDoc::openapi())
        .nest("/api/v1", api_routes())
        .split_for_parts();

    let app = api
        .route("/healthz", get(healthz))
        .fallback(fallback)
        .layer(
            ServiceBuilder::new()
                .layer(SetRequestIdLayer::x_request_id(MakeRequestUuid))
                .layer(PropagateRequestIdLayer::x_request_id())
                .layer(TraceLayer::new_for_http().make_span_with(|req: &Request| {
                    let request_id = req
                        .headers()
                        .get("x-request-id")
                        .and_then(|v| v.to_str().ok())
                        .unwrap_or_default();
                    tracing::info_span!(
                        "request",
                        method = %req.method(),
                        path = %req.uri().path(),
                        request_id = %request_id,
                    )
                }))
                .layer(axum::middleware::from_fn(error::error_finalizer)),
        )
        .with_state(state);

    (app, openapi)
}

pub fn router(state: AppState) -> Router {
    build(state).0
}

fn api_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
}

async fn healthz() -> Json<Value> {
    Json(json!({ "status": "ok" }))
}

async fn fallback() -> AppError {
    AppError::NotFound("route")
}
```

- [ ] **Step 7: Binary**

Create `api/src/main.rs`:

```rust
use clap::{Parser, Subcommand};
use std::sync::Arc;
use taldro::config::{Config, LogFormat};
use taldro::AppState;

#[derive(Parser)]
#[command(name = "taldro", version, about = "taldro inventory API")]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Run the HTTP server (default)
    Serve,
    /// Apply pending migrations and exit
    Migrate,
    /// Print the OpenAPI document to stdout and exit
    Openapi,
}

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let _ = dotenvy::dotenv();
    let cli = Cli::parse();
    match cli.command.unwrap_or(Command::Serve) {
        Command::Serve => serve().await,
        Command::Migrate => anyhow::bail!("migrate is implemented in Task 2"),
        Command::Openapi => anyhow::bail!("openapi is implemented in Task 11"),
    }
}

async fn serve() -> anyhow::Result<()> {
    let config = Config::from_env()?;
    init_tracing(config.log_format);
    let pool = sqlx::PgPool::connect_lazy(&config.database_url)?; // replaced by db::connect in Task 2
    let bind = config.bind;
    let state = AppState { pool, config: Arc::new(config) };
    let listener = tokio::net::TcpListener::bind(bind).await?;
    tracing::info!(%bind, "listening");
    axum::serve(listener, taldro::router(state)).await?;
    Ok(())
}

fn init_tracing(format: LogFormat) {
    let filter = tracing_subscriber::EnvFilter::try_from_default_env()
        .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info"));
    match format {
        LogFormat::Json => tracing_subscriber::fmt().json().with_env_filter(filter).init(),
        LogFormat::Text => tracing_subscriber::fmt().with_env_filter(filter).init(),
    }
}
```

- [ ] **Step 8: Health test**

Create `api/tests/health.rs`:

```rust
use axum::body::Body;
use http::{Request, StatusCode};
use http_body_util::BodyExt;
use std::sync::Arc;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;

fn app() -> axum::Router {
    let config = Config::for_tests();
    let pool = sqlx::PgPool::connect_lazy(&config.database_url).unwrap();
    router(AppState { pool, config: Arc::new(config) })
}

async fn json(res: axum::response::Response) -> serde_json::Value {
    let bytes = res.into_body().collect().await.unwrap().to_bytes();
    serde_json::from_slice(&bytes).unwrap()
}

#[tokio::test]
async fn healthz_returns_ok() {
    let res = app()
        .oneshot(Request::get("/healthz").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::OK);
    assert_eq!(json(res).await["status"], "ok");
}

#[tokio::test]
async fn unknown_route_is_json_not_found_carrying_the_request_id() {
    let res = app()
        .oneshot(
            Request::get("/nope")
                .header("x-request-id", "abc-123")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(res.status(), StatusCode::NOT_FOUND);
    assert_eq!(res.headers()["x-request-id"], "abc-123");
    let body = json(res).await;
    assert_eq!(body["error"]["code"], "not_found");
    assert_eq!(body["error"]["request_id"], "abc-123");
    assert_eq!(body["error"]["details"]["resource"], "route");
}

#[tokio::test]
async fn request_id_is_generated_when_absent() {
    let res = app()
        .oneshot(Request::get("/nope").body(Body::empty()).unwrap())
        .await
        .unwrap();
    let id = res.headers()["x-request-id"].to_str().unwrap().to_owned();
    assert!(uuid::Uuid::parse_str(&id).is_ok(), "{id}");
    assert_eq!(json(res).await["error"]["request_id"], id);
}
```

- [ ] **Step 9: Run tests to verify they fail**

Run from `api/`: `cargo test`
Expected: compile errors until the source files exist; once they do, all three health tests pass on the first run because the implementation was written alongside. That is acceptable for the skeleton task only; every later task runs the failing test first.

- [ ] **Step 10: Run tests, lints, and the binary**

Run: `cargo test && cargo fmt --check && cargo clippy --all-targets -- -D warnings`
Expected: unit tests in config, error, validate pass; 3 health tests pass; no warnings.

Run: `DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro TALDRO_LOG_FORMAT=text cargo run -- serve` in one terminal and `curl -s -i localhost:8080/healthz` in another.
Expected: `HTTP/1.1 200 OK`, `x-request-id` header, body `{"status":"ok"}`. Stop the server with Ctrl+C.

- [ ] **Step 11: Commit**

```bash
git add compose.yml .env.example api/
git commit -m "feat(api): crate skeleton with config, error shape, health endpoint"
```
