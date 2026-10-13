#![allow(dead_code)]

pub mod demo;
pub mod mailpit;
pub mod plan;
pub mod printing;

use axum::Router;
use axum::body::Body;
use bytes::Bytes;
use http::{HeaderMap, Method, Request, StatusCode};
use http_body_util::BodyExt;
use serde_json::Value;
use sqlx::PgPool;
use sqlx::Postgres;
use sqlx::pool::PoolConnection;
use std::sync::{Arc, LazyLock};
use taldro::ai::embed::Embedder;
use taldro::ai::embed::fake::FakeEmbedder;
use taldro::ai::embed::store::Embeddings;
use taldro::ai::fake::FakeProvider;
use taldro::ai::provider::AiProvider;
use taldro::config::Config;
use taldro::mail::Mailer;
use taldro::mail::sink::MailSink;
use taldro::{AppState, router};
use tower::ServiceExt;
use uuid::Uuid;

pub struct App {
    pub router: Router,
    /// The state the router was built with, for the tests that reach past the HTTP surface: the
    /// capacity tests hold the memory budget through it.
    pub state: AppState,
    /// Every mail the app sent, when it was built with `App::with_mail`; `None` means mail is
    /// off, as `Config::for_tests` has it.
    pub mail: Option<Arc<MailSink>>,
    /// The fake provider this app drafts with, when it was built with `App::with_ai`; `None`
    /// means AI is off, as `Config::for_tests` has it.
    pub ai: Option<Arc<FakeProvider>>,
}

impl App {
    pub fn new(pool: PgPool) -> App {
        App::with_config(pool, Config::for_tests())
    }

    /// For the tests that need one value of the configuration changed -- the request timeout, the
    /// budget's wait, the lock timeout. Everything else is `Config::for_tests`.
    pub fn with_config(pool: PgPool, config: Config) -> App {
        let app_pool = app_pool(&pool, &config);
        App::on_pool(app_pool, config)
    }

    /// The app on exactly this pool, for the capacity tests: they build the pool whose behaviour
    /// they are about, and it must reach the handlers unchanged.
    /// `without_embeddings`, because `Config::for_tests` has embeddings on and the real model is a
    /// 467 MB file that lives only in the container image. A test that wants the store builds it
    /// with a fake embedder: `App::with_ai_and_embeddings`.
    pub fn on_pool(pool: PgPool, config: Config) -> App {
        let state = AppState::without_embeddings(pool, config)
            .expect("the test configuration builds a state");
        App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: None,
        }
    }

    /// The app with mail on, delivered to a sink this returns through `mail()`.
    pub fn with_mail(pool: PgPool) -> App {
        App::with_mail_config(pool, Config::for_tests_with_mail())
    }

    /// `with_mail` without the cooldown, for the tests that send twice to one address on purpose.
    pub fn with_mail_no_cooldown(pool: PgPool) -> App {
        let mut config = Config::for_tests_with_mail();
        config.mail.as_mut().expect("mail on").resend_cooldown = std::time::Duration::ZERO;
        App::with_mail_config(pool, config)
    }

    pub fn with_mail_config(pool: PgPool, config: Config) -> App {
        assert!(config.mail.is_some(), "with_mail_config needs mail on");
        let sink = Arc::new(MailSink::default());
        let app_pool = app_pool(&pool, &config);
        let state = AppState::with_mailer(app_pool, config, Some(sink.clone() as Arc<dyn Mailer>));
        App {
            router: router(state.clone()),
            state,
            mail: Some(sink),
            ai: None,
        }
    }

    /// The sink this app sends into. Panics on an app built without mail, which is a test
    /// asserting about mails on a server that has none.
    pub fn mail(&self) -> &MailSink {
        self.mail.as_deref().expect("built with App::with_mail")
    }

    /// Waits for every mail a handler started in the background.
    ///
    /// `POST /auth/forgot` sends off the request path (it is the one anonymous mail route, and an
    /// awaited send made its answer a clock that told the caller whether the address had an
    /// account). A test that asserts about that mail waits here first: exact, and the only
    /// alternative to sleeping a guessed number of milliseconds.
    pub async fn settle(&self) {
        self.state.mail_tasks.join().await;
    }

    /// The app with AI on, answered by a fake this returns through `ai()`.
    pub fn with_ai(pool: PgPool) -> App {
        App::with_ai_config(pool, Config::for_tests_with_ai())
    }

    /// `with_ai` with one value of the AI configuration changed: the allowance, the daily cap,
    /// the prices, the rate limit.
    pub fn with_ai_config(pool: PgPool, config: Config) -> App {
        let ai_config = config.ai.clone().expect("with_ai_config needs AI on");
        let provider = Arc::new(FakeProvider::new(&ai_config.model));
        let app_pool = app_pool(&pool, &config);
        let state = AppState::with_parts(
            app_pool,
            config,
            None,
            Some(provider.clone() as Arc<dyn AiProvider>),
            None,
        );
        App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: Some(provider),
        }
    }

    /// AI on and embeddings on, both fake: the provider answers a canned draft or answer, and the
    /// embedder hashes words into vectors.
    ///
    /// The embedder comes back beside the app rather than through a method on it, because a field
    /// on `App` would have to be written out in the four places a test builds one literally — two
    /// of which are about the capacity budget and have nothing to do with this.
    /// `App::embeddings()` reads the store off the state, and `settle_embeddings` is how a test
    /// waits for the queue.
    pub fn with_ai_and_embeddings(pool: PgPool) -> (App, Arc<FakeEmbedder>) {
        App::with_ai_and_embeddings_config(pool, Config::for_tests_with_ai(), FakeEmbedder::new())
    }

    /// `with_ai_and_embeddings` with the configuration or the embedder chosen by the caller: a
    /// synonym table, or an allowance the test is about.
    pub fn with_ai_and_embeddings_config(
        pool: PgPool,
        config: Config,
        embedder: FakeEmbedder,
    ) -> (App, Arc<FakeEmbedder>) {
        let ai_config = config
            .ai
            .clone()
            .expect("with_ai_and_embeddings needs AI on");
        let provider = Arc::new(FakeProvider::new(&ai_config.model));
        let embedder = Arc::new(embedder);
        let app_pool = app_pool(&pool, &config);
        let embeddings = Embeddings::new(app_pool.clone(), embedder.clone() as Arc<dyn Embedder>);
        let state = AppState::with_parts(
            app_pool,
            config,
            None,
            Some(provider.clone() as Arc<dyn AiProvider>),
            Some(embeddings),
        );
        let app = App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: Some(provider),
        };
        (app, embedder)
    }

    /// Embeddings on (fake), and NO provider: the server placement (#374) must work on, because
    /// nothing about it is an AI action. `App::new` is the other half -- no provider and no
    /// embeddings, the word path.
    pub fn with_embeddings(pool: PgPool) -> (App, Arc<FakeEmbedder>) {
        let config = Config::for_tests();
        let embedder = Arc::new(FakeEmbedder::new());
        let app_pool = app_pool(&pool, &config);
        let embeddings = Embeddings::new(app_pool.clone(), embedder.clone() as Arc<dyn Embedder>);
        let state = AppState::with_parts(app_pool, config, None, None, Some(embeddings));
        let app = App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: None,
        };
        (app, embedder)
    }

    /// Embeddings on with THIS embedder and no provider: the real model, for the `#[ignore]`d
    /// tests that run on the build host where the 467 MB model lives.
    pub fn with_embedder(pool: PgPool, embedder: Arc<dyn Embedder>) -> App {
        let config = Config::for_tests();
        let app_pool = app_pool(&pool, &config);
        let embeddings = Embeddings::new(app_pool.clone(), embedder);
        let state = AppState::with_parts(app_pool, config, None, None, Some(embeddings));
        App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: None,
        }
    }

    /// The fake this app drafts with. Panics on an app built without AI, which is a test
    /// asserting about drafts on a server that has none.
    pub fn ai(&self) -> &FakeProvider {
        self.ai.as_deref().expect("built with App::with_ai")
    }

    /// The AI configuration this app was built with. Panics on an app built without AI.
    pub fn ai_config(&self) -> &taldro::config::AiConfig {
        self.state
            .config
            .ai
            .as_ref()
            .expect("built with App::with_ai")
    }

    /// The embedding store this app writes through. Panics on an app built without one, which is a
    /// test asserting about vectors on a server that computes none.
    pub fn embeddings(&self) -> &Arc<Embeddings> {
        self.state
            .embeddings
            .as_ref()
            .expect("built with App::with_ai_and_embeddings")
    }

    /// Waits until the embedding worker has taken everything this test enqueued.
    ///
    /// Deterministic, and idempotent: it compares two counters the store keeps — ids accepted by
    /// the queue against ids the worker has drained — rather than waiting for "one more than I
    /// last saw", which after a settled queue would wait for a write nobody made. A test with
    /// embeddings off may call it; it does nothing.
    pub async fn settle_embeddings(&self) {
        if let Some(e) = &self.state.embeddings {
            let want = e.enqueued();
            tokio::time::timeout(std::time::Duration::from_secs(30), e.wait_for(want))
                .await
                .expect("the embedding worker drained the queue");
        }
    }

    pub async fn req(
        &self,
        method: &str,
        full_path: &str,
        token: Option<&str>,
        body: Option<Value>,
    ) -> Resp {
        self.req_with_headers(method, full_path, token, body, &[])
            .await
    }

    /// `req` with extra request headers: `x-forwarded-for` is how a test is somebody in
    /// particular to the per-IP limiter.
    pub async fn req_with_headers(
        &self,
        method: &str,
        full_path: &str,
        token: Option<&str>,
        body: Option<Value>,
        headers: &[(&str, &str)],
    ) -> Resp {
        let mut builder = Request::builder()
            .method(Method::from_bytes(method.as_bytes()).unwrap())
            .uri(full_path);
        for (name, value) in headers {
            builder = builder.header(*name, *value);
        }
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

    /// A request whose body is bytes, not a document. `req_with_headers` builds only JSON
    /// bodies, and the one route that takes an archive needs its own content type and no
    /// `serde_json` round trip in the middle of a test fixture.
    pub async fn post_bytes(
        &self,
        path: &str,
        token: &str,
        content_type: &str,
        bytes: Vec<u8>,
    ) -> Resp {
        let request = Request::builder()
            .method(Method::POST)
            .uri(format!("/api/v1{path}"))
            .header("authorization", format!("Bearer {token}"))
            .header("content-type", content_type)
            .body(Body::from(bytes))
            .unwrap();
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
    pub async fn post_anon(&self, path: &str, body: Value) -> Resp {
        self.req("POST", &format!("/api/v1{path}"), None, Some(body))
            .await
    }
    /// `post_anon` from a particular client address, for the per-IP limiter.
    pub async fn post_anon_from(&self, ip: &str, path: &str, body: Value) -> Resp {
        self.req_with_headers(
            "POST",
            &format!("/api/v1{path}"),
            None,
            Some(body),
            &[("x-forwarded-for", ip)],
        )
        .await
    }
    /// `post` from a particular client address.
    pub async fn post_from(&self, ip: &str, path: &str, token: &str, body: Value) -> Resp {
        self.req_with_headers(
            "POST",
            &format!("/api/v1{path}"),
            Some(token),
            Some(body),
            &[("x-forwarded-for", ip)],
        )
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

/// The app's own pool against the test database, built the way `main` builds one.
///
/// `#[sqlx::test]`'s pool is for the *test*: it closes a connection one second after it goes idle
/// and gives up on getting one after thirty, so under the app it turns nearly every request into a
/// fresh connect and a thirty-second deadline on a fork on the server. On a CI host where Postgres
/// sat inside a single 48-second checkpoint that deadline is reached, the pool answers
/// `PoolTimedOut`, and the API turns that into the 503 `unavailable` that failed nine tests about
/// the trash, a NUL byte and the OpenAPI document. This pool opens its connection once and keeps
/// it -- there is nothing to reconnect for, and nothing to wait on.
fn app_pool(pool: &PgPool, config: &Config) -> PgPool {
    let app_pool = taldro::db::pool_options(config)
        // No reaper: a connection opened for the first request serves every later one, so no
        // request pays for opening one, whatever the machine is doing at the time.
        .min_connections(1)
        .idle_timeout(None::<std::time::Duration>)
        .max_lifetime(None::<std::time::Duration>)
        .connect_lazy_with(taldro::db::connect_options(
            config,
            (*pool.connect_options()).clone(),
        ));
    // `#[sqlx::test]` drops the test database once it has closed its own pool, and a connection
    // still open on it would fail that `drop database`. Close with it.
    let (source, owned) = (pool.clone(), app_pool.clone());
    tokio::spawn(async move {
        source.close_event().await;
        owned.close().await;
    });
    app_pool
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
    /// The address this session's account registered with.
    pub email: String,
}

/// Registers the first user. The instance must be empty; the user becomes owner of `Home`.
///
/// The account has allowed AI (`users.ai_consent_at`), written straight into the row rather than
/// through `PUT /me/ai-consent` so no test that counts requests, log lines or token use sees one
/// more: the consent rule has its own tests (`ai_consent.rs`), and every other AI test is about
/// what happens once the person has said yes. [`bootstrap_without_ai_consent`] is the account as
/// registration leaves it.
pub async fn bootstrap(app: &App) -> Session {
    let s = bootstrap_without_ai_consent(app).await;
    grant_ai_consent(&app.state.pool, s.user_id).await;
    s
}

/// What `PUT /me/ai-consent` writes, for fixtures.
pub async fn grant_ai_consent(pool: &PgPool, user_id: Uuid) {
    let mut conn = acquire(pool).await;
    sqlx::query("update users set ai_consent_at = now() where id = $1")
        .bind(user_id)
        .execute(&mut *conn)
        .await
        .unwrap();
}

/// [`bootstrap`] as registration leaves the account: AI not allowed yet.
pub async fn bootstrap_without_ai_consent(app: &App) -> Session {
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
        email: "owner@example.com".to_owned(),
    }
}

/// The `token=` value of the one link in a mail.
pub fn link_token(mail: &taldro::mail::Mail) -> String {
    let start = mail.body.find("token=").expect("a link with a token") + "token=".len();
    mail.body[start..]
        .split(char::is_whitespace)
        .next()
        .unwrap()
        .to_owned()
}

/// `bootstrap` on an app built with `App::with_mail`, then its verify link: the verified owner
/// most mail tests start from. Needs `POST /auth/verify` (Task 6).
pub async fn bootstrap_verified(app: &App) -> Session {
    let s = bootstrap(app).await;
    let mail = app
        .mail()
        .last_to("owner@example.com")
        .expect("the registration sent a verify mail");
    app.post_anon(
        "/auth/verify",
        serde_json::json!({ "token": link_token(&mail) }),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    s
}

/// Every test user shares one password, and Argon2 is deliberately slow: hash it once.
static PASSWORD_HASH: LazyLock<String> =
    LazyLock::new(|| taldro::auth::password::hash("correct horse").expect("hashing a constant"));

/// Creates a user, a token and a membership directly in the database. Used until the invite
/// endpoints exist (Task 5) and afterwards wherever a test only needs "a user with role X".
pub async fn direct_member(pool: &PgPool, inventory_id: Uuid, email: &str, role: &str) -> Session {
    let user_id = Uuid::now_v7();
    let hash = PASSWORD_HASH.clone();
    // One connection, taken through `acquire`, for all three inserts. Two things about
    // `#[sqlx::test]`'s pool made this the place a loaded machine broke: its `acquire_timeout` is
    // sqlx's thirty seconds, and its reaper closes a connection a second after it goes idle -- so
    // on `.execute(pool)` each insert could have to open its own connection and die on that
    // deadline, and the first of them is the `.unwrap()` that CI reported as `PoolTimedOut` at
    // `tests/common/mod.rs:276`. Holding one connection also means the two inserts after it
    // cannot pay for a reconnect at all. See [`ACQUIRE_WAIT`].
    let mut conn = acquire(pool).await;
    // A fixture user is an existing account, and existing accounts are trusted (migration 0003).
    sqlx::query(
        // ...and one that has allowed AI, as `bootstrap`'s owner has.
        "insert into users (id, email, password_hash, display_name, email_verified_at,
                            ai_consent_at)
         values ($1, $2, $3, $4, now(), now())",
    )
    .bind(user_id)
    .bind(email)
    .bind(hash)
    .bind(email)
    .execute(&mut *conn)
    .await
    .unwrap();
    sqlx::query("insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)")
        .bind(inventory_id)
        .bind(user_id)
        .bind(role)
        .execute(&mut *conn)
        .await
        .unwrap();
    let t = taldro::auth::token::generate();
    sqlx::query(
        "insert into api_tokens (id, user_id, token_hash, name) values ($1, $2, $3, 'test')",
    )
    .bind(Uuid::now_v7())
    .bind(user_id)
    .bind(t.hash)
    .execute(&mut *conn)
    .await
    .unwrap();
    Session {
        token: t.plain,
        user_id,
        inventory_id,
        email: email.to_owned(),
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
        email: email.to_owned(),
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
/// A second account in the same inventory, for a test that has spent a per-user cooldown.
pub async fn fresh_user(app: &App, s: &Session) -> Session {
    let code = invite(app, s, s.inventory_id, "editor").await;
    let n = uuid::Uuid::now_v7();
    register_with_invite(app, &code, &format!("u{n}@example.com")).await
}

/// A read-only API token for this session's user.
pub async fn read_only_token(app: &App, s: &Session) -> String {
    app.post(
        "/me/tokens",
        &s.token,
        serde_json::json!({ "name": format!("ro-{}", uuid::Uuid::now_v7()), "read_only": true }),
    )
    .await
    .expect(http::StatusCode::CREATED)
    .json()["token"]
        .as_str()
        .expect("a minted token")
        .to_owned()
}

/// A 4x2 red PNG as bytes, the same image `png_base64` encodes.
pub fn png_bytes() -> Vec<u8> {
    use base64::Engine as _;
    base64::engine::general_purpose::STANDARD
        .decode(png_base64())
        .expect("the fixture is valid base64")
}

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
///
/// Thirty seconds until 2026-09-15, which stopped being generous when every CI job moved onto the
/// four runner containers of one 16-core box: at load 30-40 an individual test takes 50-76 s there,
/// so a value below a minute is a calibration against an idle machine after all. It is also the
/// budget the capacity tests hand [`wait_until_connected`], where it bounds *opening* a connection
/// -- a fork on the server, which is exactly what a starved box is slow at. Raised to match
/// [`ACQUIRE_WAIT`]; nothing that passes today fails because it is larger, and a real hang still
/// fails, two minutes later.
pub const LOCK_WAIT: std::time::Duration = std::time::Duration::from_secs(120);

/// How long [`acquire`] waits for a connection from `#[sqlx::test]`'s pool.
///
/// `#[sqlx::test]` builds that pool with sqlx's own defaults -- five connections, `idle_timeout` of
/// one second, and `acquire_timeout` left at sqlx's thirty (sqlx-postgres 0.8.6,
/// `src/testing/mod.rs:175-181`). Both halves bite on a loaded machine, and they compound: the
/// reaper closes a helper's connection a second after it goes idle, so the *next* helper call does
/// not wait for a free connection, it opens one -- and thirty seconds is not a generous budget for
/// a fork on a box running four CI jobs. What comes out is a `PoolTimedOut` from the setup of a
/// test that is not about timeouts at all, which is what `.unwrap()` on the first insert of
/// [`direct_member`] answered with (this file, line 276) on the runs that made every PR on main red.
///
/// Two minutes, not "no deadline": a test that genuinely cannot reach the database must still fail
/// rather than hang until the job's own timeout, and the production defaults this does not touch
/// are five seconds (`taldro::db::ACQUIRE_TIMEOUT`).
pub const ACQUIRE_WAIT: std::time::Duration = std::time::Duration::from_secs(120);

/// Takes a connection from `pool`, retrying past the pool's own `acquire_timeout` until
/// [`ACQUIRE_WAIT`].
///
/// Every harness helper that writes through `#[sqlx::test]`'s pool goes through here, so the
/// setup of a test is bounded by a deadline chosen for the machine CI actually runs on rather than
/// by sqlx's default. Tests that are *about* a pool deadline build their own pool and call
/// `pool.acquire()` directly -- see `tests/capacity.rs`.
pub async fn acquire(pool: &PgPool) -> PoolConnection<Postgres> {
    let deadline = std::time::Instant::now() + ACQUIRE_WAIT;
    loop {
        match pool.acquire().await {
            Ok(conn) => return conn,
            Err(e) => {
                assert!(
                    std::time::Instant::now() < deadline,
                    "no connection from the test pool within {ACQUIRE_WAIT:?}: {e}"
                );
                tokio::time::sleep(std::time::Duration::from_millis(50)).await;
            }
        }
    }
}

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
/// Takes a user's confirmation away. `Config::for_tests` has mail off, and registration marks an
/// account verified when there is no relay that could ever confirm it -- so a test about the
/// unverified case has to make one.
pub async fn unverify(pool: &PgPool, user_id: Uuid) {
    let mut conn = acquire(pool).await;
    sqlx::query("update users set email_verified_at = null where id = $1")
        .bind(user_id)
        .execute(&mut *conn)
        .await
        .unwrap();
}

pub async fn wait_until_lock_blocked(pool: &PgPool, timeout: std::time::Duration) {
    let deadline = std::time::Instant::now() + timeout;
    // One connection for the whole poll, through [`acquire`]: on `.fetch_one(pool)` every
    // iteration was its own pool acquire, so a loaded box could fail this wait with the pool's
    // `PoolTimedOut` rather than with the timeout the caller passed -- the same `#[sqlx::test]`
    // pool deadline that surfaced in [`direct_member`]. The poll still excludes its own backend
    // (`pid <> pg_backend_pid()`), so holding the connection cannot make it see itself.
    let mut conn = acquire(pool).await;
    loop {
        let blocked: bool = sqlx::query_scalar(
            "select exists (select 1 from pg_stat_activity
               where datname = current_database()
                 and wait_event_type = 'Lock'
                 and pid <> pg_backend_pid())",
        )
        .fetch_one(&mut *conn)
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

/// An inventory seeded straight into the tables, with the vectors the test chose.
pub struct SeededInventory {
    pub inventory_id: Uuid,
    pub item_ids: Vec<Uuid>,
}

/// An inventory, some items, and an `item_embeddings` row per item with the vector given.
///
/// Written with the RUNTIME query API and never the macros, so a test helper is never a reason to
/// re-run `cargo sqlx prepare`. No membership and no user: the three tests that use this call
/// `retrieve::meaning_scored` directly, where the only thing that scopes an answer is the
/// statement's own predicates -- which is the point of testing it below the route.
pub async fn seed_inventory_with_embeddings(
    pool: &PgPool,
    name: &str,
    items: &[(&str, [f32; 384])],
) -> SeededInventory {
    let inventory_id = Uuid::now_v7();
    let mut conn = acquire(pool).await;
    sqlx::query("insert into inventories (id, name) values ($1, $2)")
        .bind(inventory_id)
        .bind(name)
        .execute(&mut *conn)
        .await
        .unwrap();
    let mut item_ids = Vec::with_capacity(items.len());
    for (item_name, vector) in items {
        let item_id = Uuid::now_v7();
        sqlx::query("insert into items (id, inventory_id, name) values ($1, $2, $3)")
            .bind(item_id)
            .bind(inventory_id)
            .bind(*item_name)
            .execute(&mut *conn)
            .await
            .unwrap();
        sqlx::query(
            "insert into item_embeddings (item_id, inventory_id, text_vec, model, text_hash)
             values ($1, $2, $3::text::vector, 'test', $4)",
        )
        .bind(item_id)
        .bind(inventory_id)
        .bind(taldro::ai::embed::vector_literal(vector))
        .bind(taldro::ai::embed::text_hash(item_name))
        .execute(&mut *conn)
        .await
        .unwrap();
        item_ids.push(item_id);
    }
    SeededInventory {
        inventory_id,
        item_ids,
    }
}

/// Points an existing embedding row at another inventory, leaving the item where it is: the one
/// state in which the scoped query's two predicates disagree.
pub async fn misfile_embedding(pool: &PgPool, item_id: Uuid, inventory_id: Uuid) {
    sqlx::query("update item_embeddings set inventory_id = $2 where item_id = $1")
        .bind(item_id)
        .bind(inventory_id)
        .execute(pool)
        .await
        .unwrap();
}

/// Trashes an item in the table, the way `DELETE …/items/{id}` leaves one.
pub async fn trash_item(pool: &PgPool, item_id: Uuid) {
    sqlx::query(
        "update items set deleted_at = now(), deletion_id = gen_random_uuid() where id = $1",
    )
    .bind(item_id)
    .execute(pool)
    .await
    .unwrap();
}

/// The body `POST …/ai/draft` and `POST …/ai/find` take: one photograph, as the item routes take
/// one. The 4x2 red PNG of [`png_base64`], because what a find does with the pixels is send them
/// to a provider that is a fake in every test here.
pub fn photo_body() -> Value {
    serde_json::json!({ "image": { "base64": png_base64(), "mime": "image/png" } })
}

/// The household the ask-actions tests (#460) work in: Garage › Shelf A with the drill, the Attic,
/// Box 3 with three things, AA batteries 20, and a Sleeping bag tagged `camping`.
pub struct Household {
    pub s: Session,
    pub inv: Uuid,
    pub garage: Uuid,
    pub shelf_a: Uuid,
    pub drill: Uuid,
    pub attic: Uuid,
    pub box3: Uuid,
    pub things: [Uuid; 3],
    pub batteries: Uuid,
    pub sleeping_bag: Uuid,
}

/// An app with AI on, actions on, and the fake provider.
pub fn app_with_actions(pool: PgPool) -> App {
    let mut config = Config::for_tests_with_ai();
    config.ai.as_mut().expect("AI on").actions = true;
    App::with_ai_config(pool, config)
}

pub async fn household(app: &App) -> Household {
    let s = bootstrap(app).await;
    let inv = s.inventory_id;
    let make = |name: &'static str,
                parent: Option<Uuid>,
                quantity: i32,
                tags: Vec<&'static str>| {
        let mut body = serde_json::json!({ "name": name, "description": "", "quantity": quantity, "tags": tags });
        if let Some(p) = parent {
            body["parent_id"] = serde_json::json!(p);
        }
        body
    };
    let garage = create_item(app, &s, inv, make("Garage", None, 1, vec![])).await;
    let shelf_a = create_item(app, &s, inv, make("Shelf A", Some(garage), 1, vec![])).await;
    let drill = create_item(
        app,
        &s,
        inv,
        make("Cordless drill", Some(shelf_a), 1, vec![]),
    )
    .await;
    let attic = create_item(app, &s, inv, make("Attic", None, 1, vec![])).await;
    let box3 = create_item(app, &s, inv, make("Box 3", None, 1, vec![])).await;
    let mut things = [Uuid::nil(); 3];
    for (i, name) in ["Lantern", "Rope", "Tarp"].into_iter().enumerate() {
        things[i] = create_item(app, &s, inv, make(name, Some(box3), 1, vec![])).await;
    }
    let batteries = create_item(app, &s, inv, make("AA batteries", None, 20, vec![])).await;
    let sleeping_bag =
        create_item(app, &s, inv, make("Sleeping bag", None, 1, vec!["camping"])).await;
    Household {
        s,
        inv,
        garage,
        shelf_a,
        drill,
        attic,
        box3,
        things,
        batteries,
        sleeping_bag,
    }
}

/// The fake answers an editor's ask with these actions (a JSON array) and one sentence.
pub fn fake_proposes(app: &App, actions: Value) {
    app.ai().set_answer(
        &serde_json::json!({ "answer": "I propose that.", "item_ids": [], "actions": actions })
            .to_string(),
    );
}
