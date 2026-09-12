#![allow(dead_code)]

use axum::Router;
use axum::body::Body;
use bytes::Bytes;
use http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::Value;
use sqlx::PgPool;
use std::sync::LazyLock;
use taldro::config::Config;
use taldro::{AppState, router};
use tower::ServiceExt;
use uuid::Uuid;

pub struct App {
    pub router: Router,
    /// The state the router was built with, for the tests that reach past the HTTP surface: the
    /// capacity tests hold the memory budget through it.
    pub state: AppState,
}

impl App {
    pub fn new(pool: PgPool) -> App {
        App::with_config(pool, Config::for_tests())
    }

    /// For the tests that need one value of the configuration changed -- the request timeout, the
    /// budget's wait, the lock timeout. Everything else is `Config::for_tests`.
    ///
    /// The app gets a pool of its own, against the same database, built the way `main` builds
    /// one. `#[sqlx::test]`'s pool is for the *test*: it closes a connection one second after it
    /// goes idle and gives up on getting one after thirty, so under the app it turns nearly every
    /// request into a fresh connect and a thirty-second deadline on a fork on the server. On a CI
    /// host where Postgres sat inside a single 48-second checkpoint that deadline is reached, the
    /// pool answers `PoolTimedOut`, and the API turns that into the 503 `unavailable` that failed
    /// nine tests about the trash, a NUL byte and the OpenAPI document. This pool opens its
    /// connection once and keeps it -- there is nothing to reconnect for, and nothing to wait on.
    pub fn with_config(pool: PgPool, config: Config) -> App {
        let app_pool = taldro::db::pool_options(&config)
            // No reaper: a connection opened for the first request serves every later one, so no
            // request pays for opening one, whatever the machine is doing at the time.
            .min_connections(1)
            .idle_timeout(None::<std::time::Duration>)
            .max_lifetime(None::<std::time::Duration>)
            .connect_lazy_with(taldro::db::connect_options(
                &config,
                (*pool.connect_options()).clone(),
            ));
        // `#[sqlx::test]` drops the test database once it has closed its own pool, and a
        // connection still open on it would fail that `drop database`. Close with it.
        let (source, owned) = (pool.clone(), app_pool.clone());
        tokio::spawn(async move {
            source.close_event().await;
            owned.close().await;
        });
        App::on_pool(app_pool, config)
    }

    /// The app on exactly this pool, for the capacity tests: they build the pool whose behaviour
    /// they are about, and it must reach the handlers unchanged.
    pub fn on_pool(pool: PgPool, config: Config) -> App {
        let state = AppState::new(pool, config);
        App {
            router: router(state.clone()),
            state,
        }
    }

    pub async fn req(
        &self,
        method: &str,
        full_path: &str,
        token: Option<&str>,
        body: Option<Value>,
    ) -> Resp {
        let mut builder = Request::builder()
            .method(Method::from_bytes(method.as_bytes()).unwrap())
            .uri(full_path);
        if let Some(t) = token {
            builder = builder.header("authorization", format!("Bearer {t}"));
        }
        let request = match body {
            Some(v) => builder
                .header("content-type", "application/json")
                .body(Body::from(serde_json::to_vec(&v).unwrap()))
                .unwrap(),
            None => builder.body(Body::empty()).unwrap(),
        };
        let res = self.router.clone().oneshot(request).await.unwrap();
        let status = res.status();
        let headers = res.headers().clone();
        let body = res.into_body().collect().await.unwrap().to_bytes();
        Resp {
            status,
            headers,
            body,
        }
    }

    pub async fn get(&self, path: &str, token: &str) -> Resp {
        self.req("GET", &format!("/api/v1{path}"), Some(token), None)
            .await
    }
    pub async fn post(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
    pub async fn post_anon(&self, path: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), None, Some(body))
            .await
    }
    pub async fn patch(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("PATCH", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
    pub async fn delete(&self, path: &str, token: &str) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), None)
            .await
    }
    pub async fn delete_with(&self, path: &str, token: &str, body: Value) -> Resp {
        self.req("DELETE", &format!("/api/v1{path}"), Some(token), Some(body))
            .await
    }
}

pub struct Resp {
    pub status: StatusCode,
    pub headers: HeaderMap,
    pub body: Bytes,
}

impl Resp {
    pub fn json(&self) -> Value {
        serde_json::from_slice(&self.body)
            .unwrap_or_else(|e| panic!("not json ({e}): {}", self.text()))
    }
    /// The error code. Panics with the whole body when the response is not an error document,
    /// so an unexpected success shows what actually came back.
    pub fn code(&self) -> String {
        match self.json()["error"]["code"].as_str() {
            Some(code) => code.to_owned(),
            None => panic!("not an error document: {}", self.text()),
        }
    }
    pub fn text(&self) -> String {
        String::from_utf8_lossy(&self.body).into_owned()
    }
    pub fn id(&self) -> Uuid {
        Uuid::parse_str(self.json()["id"].as_str().expect("id")).expect("uuid")
    }
    /// Panics with the body if the status differs, so failures show the error document.
    pub fn expect(self, status: StatusCode) -> Resp {
        assert_eq!(self.status, status, "body: {}", self.text());
        self
    }
    /// Asserts the answer spec section 10 gives a value past a limit: 422 `validation_failed`
    /// whose `details` name `field` and no other. The body in the message is cut short, because
    /// the value that was wrongly accepted can be ten thousand characters long.
    #[track_caller]
    pub fn expect_invalid(&self, field: &str) {
        let shown: String = self.text().chars().take(300).collect();
        assert_eq!(
            self.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "{field}: {shown}"
        );
        assert_eq!(self.code(), "validation_failed", "{field}: {shown}");
        let named: Vec<String> = self.json()["error"]["details"]
            .as_array()
            .map(|d| {
                d.iter()
                    .filter_map(|e| e["field"].as_str().map(str::to_owned))
                    .collect()
            })
            .unwrap_or_default();
        assert_eq!(named, [field], "{field}: {shown}");
    }
}

/// Asserts the documented 422: `validation_failed` whose `details` names `field`.
#[track_caller]
pub fn expect_field(res: &Resp, field: &str) {
    assert_eq!(
        res.status,
        StatusCode::UNPROCESSABLE_ENTITY,
        "body: {}",
        res.text()
    );
    assert_eq!(res.code(), "validation_failed", "body: {}", res.text());
    assert!(
        field_messages(res).iter().any(|(f, _)| f == field),
        "details named {:?}, not {field:?}: {}",
        field_messages(res),
        res.text()
    );
}

/// As [`expect_field`], and the message on that field must be `message` too. For a value whose
/// only fault is the one being tested, where another rule reporting on the same field would look
/// like a pass — a name that is nothing but a control character satisfies `min = 1`, so "must be
/// at least 1 characters" would name `name` just as truthfully and mean something else entirely.
#[track_caller]
pub fn expect_field_message(res: &Resp, field: &str, message: &str) {
    expect_field(res, field);
    let named = field_messages(res);
    assert!(
        named.iter().any(|(f, m)| f == field && m == message),
        "details were {named:?}, wanted {field:?}: {message:?}"
    );
}

/// The `(field, message)` pairs of a 422 body, in order.
pub fn field_messages(res: &Resp) -> Vec<(String, String)> {
    res.json()["error"]["details"]
        .as_array()
        .map(|d| {
            d.iter()
                .filter_map(|e| {
                    Some((
                        e["field"].as_str()?.to_owned(),
                        e["message"].as_str()?.to_owned(),
                    ))
                })
                .collect()
        })
        .unwrap_or_default()
}

pub struct Session {
    pub token: String,
    pub user_id: Uuid,
    pub inventory_id: Uuid,
}

/// Registers the first user. The instance must be empty; the user becomes owner of `Home`.
pub async fn bootstrap(app: &App) -> Session {
    let res = app
        .post_anon(
            "/auth/register",
            serde_json::json!({
                "email": "owner@example.com",
                "password": "correct horse",
                "display_name": "Owner",
                "token_name": "test"
            }),
        )
        .await
        .expect(StatusCode::CREATED);
    let body = res.json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
    }
}

/// Every test user shares one password, and Argon2 is deliberately slow: hash it once.
static PASSWORD_HASH: LazyLock<String> =
    LazyLock::new(|| taldro::auth::password::hash("correct horse").expect("hashing a constant"));

/// Creates a user, a token and a membership directly in the database. Used until the invite
/// endpoints exist (Task 5) and afterwards wherever a test only needs "a user with role X".
pub async fn direct_member(pool: &PgPool, inventory_id: Uuid, email: &str, role: &str) -> Session {
    let user_id = Uuid::now_v7();
    let hash = PASSWORD_HASH.clone();
    sqlx::query(
        "insert into users (id, email, password_hash, display_name) values ($1, $2, $3, $4)",
    )
    .bind(user_id)
    .bind(email)
    .bind(hash)
    .bind(email)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query("insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)")
        .bind(inventory_id)
        .bind(user_id)
        .bind(role)
        .execute(pool)
        .await
        .unwrap();
    let t = taldro::auth::token::generate();
    sqlx::query(
        "insert into api_tokens (id, user_id, token_hash, name) values ($1, $2, $3, 'test')",
    )
    .bind(Uuid::now_v7())
    .bind(user_id)
    .bind(t.hash)
    .execute(pool)
    .await
    .unwrap();
    Session {
        token: t.plain,
        user_id,
        inventory_id,
    }
}

pub async fn create_inventory(app: &App, s: &Session, name: &str) -> Uuid {
    app.post(
        "/inventories",
        &s.token,
        serde_json::json!({ "name": name }),
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

/// Creates an invite to `inventory_id` with `role` and returns its code.
pub async fn invite(app: &App, s: &Session, inventory_id: Uuid, role: &str) -> String {
    app.post(
        &format!("/inventories/{inventory_id}/invites"),
        &s.token,
        serde_json::json!({ "role": role }),
    )
    .await
    .expect(StatusCode::CREATED)
    .json()["code"]
        .as_str()
        .unwrap()
        .to_owned()
}

/// Registers a new user against an invite code; the session's inventory is the invite's.
pub async fn register_with_invite(app: &App, code: &str, email: &str) -> Session {
    let body = app
        .post_anon(
            "/auth/register",
            serde_json::json!({
                "email": email, "password": "correct horse", "display_name": email, "invite_code": code
            }),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
    }
}

pub async fn create_item(app: &App, s: &Session, inventory_id: Uuid, body: Value) -> Uuid {
    app.post(
        &format!("/inventories/{inventory_id}/items"),
        &s.token,
        body,
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use taldro::image::{ImageBuffer, Rgb, RgbImage};

fn red_4x2() -> RgbImage {
    ImageBuffer::from_fn(4, 2, |_, _| Rgb([255u8, 0, 0]))
}

/// 4x2 red PNG.
pub fn png_base64() -> String {
    let mut buf = std::io::Cursor::new(Vec::new());
    red_4x2()
        .write_to(&mut buf, taldro::image::ImageFormat::Png)
        .unwrap();
    STANDARD.encode(buf.into_inner())
}

/// 4x2 red baseline JPEG with a minimal EXIF APP1 segment declaring orientation 6 (rotate 90° CW).
/// After orientation the image is 2x4.
pub fn jpeg_orientation6_base64() -> String {
    let mut buf = std::io::Cursor::new(Vec::new());
    red_4x2()
        .write_to(&mut buf, taldro::image::ImageFormat::Jpeg)
        .unwrap();
    let jpeg = buf.into_inner();
    assert_eq!(&jpeg[..2], &[0xFF, 0xD8]);
    // APP1: marker, length (34), "Exif\0\0", TIFF header (II, 42, IFD at 8), 1 entry:
    // tag 0x0112 Orientation, type SHORT, count 1, value 6, then next-IFD 0.
    #[rustfmt::skip]
    let app1: [u8; 36] = [
        0xFF, 0xE1, 0x00, 0x22, b'E', b'x', b'i', b'f', 0x00, 0x00,
        b'I', b'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
        0x01, 0x00,
        0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00,
    ];
    let mut out = Vec::with_capacity(jpeg.len() + app1.len());
    out.extend_from_slice(&jpeg[..2]);
    out.extend_from_slice(&app1);
    out.extend_from_slice(&jpeg[2..]);
    STANDARD.encode(out)
}

/// How long a race test waits for the request under test to reach the lock it has to queue behind.
/// Generous on purpose: it is the deadline for a hang, not a calibration against a machine --
/// [`wait_until_lock_blocked`] returns as soon as the wait appears in `pg_stat_activity`.
pub const LOCK_WAIT: std::time::Duration = std::time::Duration::from_secs(30);

/// Opens the pool's first connection and hands it straight back, retrying until `timeout` rather
/// than giving up at the pool's own `acquire_timeout`.
///
/// `acquire_timeout` bounds *opening* a connection as much as it bounds waiting for a busy one, and
/// opening one is a fork on the server: on a loaded machine it can take seconds. For the tests that
/// are about that timeout, that would be the test's own setup failing on the deadline it means to
/// measure -- so they open the connection here first, where the only limit is a generous one.
/// `#[sqlx::test]` allows thirty seconds for the same thing.
pub async fn wait_until_connected(pool: &PgPool, timeout: std::time::Duration) {
    let deadline = std::time::Instant::now() + timeout;
    loop {
        match pool.acquire().await {
            Ok(conn) => {
                drop(conn);
                return;
            }
            Err(e) => {
                assert!(
                    std::time::Instant::now() < deadline,
                    "no connection to the test database within {timeout:?}: {e}"
                );
                tokio::time::sleep(std::time::Duration::from_millis(50)).await;
            }
        }
    }
}

/// Blocks until `pool` holds at least `n` idle connections, and panics if it does not within
/// `timeout`.
///
/// "The request is finished" and "its connection is back in the pool" are not the same instant:
/// sqlx returns a connection from the task that drops it, after rolling back whatever the request
/// left open. A test that wants to prove a connection survived something waits for it here, which
/// is also what keeps that wait out of whatever deadline the pool itself is configured with.
pub async fn wait_until_idle(pool: &PgPool, n: usize, timeout: std::time::Duration) {
    let deadline = std::time::Instant::now() + timeout;
    loop {
        if pool.num_idle() >= n {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "the pool had {} idle connections, not {n}, within {timeout:?}",
            pool.num_idle()
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}

/// Blocks until some backend in this test's database is waiting on a lock, and panics if none is
/// within `timeout`.
///
/// Every test that drives a lock race calls this instead of sleeping a fixed time. A request only
/// reaches the lock it has to queue behind after everything that comes before it in the handler,
/// and for the two routes that take a password that is an argon2 verify costing about a second in
/// an unoptimized build -- so `sleep(1000)` followed by `assert!(!task.is_finished())` asserts that
/// hashing is slow, not that the handler waits, and the interleaving the test means to set up
/// happens in whatever order the machine decides. Waiting for the lock itself is exact and costs
/// only as long as it takes.
///
/// `#[sqlx::test]` gives every test its own database, so the only backend that can be waiting on a
/// lock in `current_database()` is the request under test: the transaction the test holds open is
/// idle, and this poll excludes its own connection.
pub async fn wait_until_lock_blocked(pool: &PgPool, timeout: std::time::Duration) {
    let deadline = std::time::Instant::now() + timeout;
    loop {
        let blocked: bool = sqlx::query_scalar(
            "select exists (select 1 from pg_stat_activity
               where datname = current_database()
                 and wait_event_type = 'Lock'
                 and pid <> pg_backend_pid())",
        )
        .fetch_one(pool)
        .await
        .unwrap();
        if blocked {
            return;
        }
        assert!(
            std::time::Instant::now() < deadline,
            "nothing was waiting on a lock within {timeout:?}: the request under test never queued"
        );
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
    }
}
