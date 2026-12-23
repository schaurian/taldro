//! `taldro set-password`, run as the binary an operator runs: the password reset of a server that
//! sends no mail, and a command that can take over any account on the instance.
//!
//! Every run here gets exactly one setting that matters, `DATABASE_URL` (see [`command`]), so a
//! command that came to need more -- or to load the embedding model -- fails every test at once.

use crate::common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use std::process::{Output, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use taldro::auth::set_password::Refusal;
use tokio::io::AsyncWriteExt;

const BIN: &str = env!("CARGO_BIN_EXE_taldro");
const OWNER: &str = "owner@example.com";
const UNKNOWN: &str = "No account has that email address.\n";

/// The test database's URL: the server `DATABASE_URL` names, and the database `#[sqlx::test]` made
/// for this test on it.
pub(crate) fn database_url(pool: &PgPool) -> String {
    let base = std::env::var("DATABASE_URL").expect("the tests run with DATABASE_URL set");
    let db = pool
        .connect_options()
        .get_database()
        .expect("#[sqlx::test] names its database")
        .to_owned();
    let (url, query) = match base.split_once('?') {
        Some((url, query)) => (url, Some(query)),
        None => (base.as_str(), None),
    };
    let (server, _) = url
        .rsplit_once('/')
        .expect("a database URL ends in /<database>");
    match query {
        Some(query) => format!("{server}/{db}?{query}"),
        None => format!("{server}/{db}"),
    }
}

/// The environment of every run: `DATABASE_URL`, and nothing else the command may read.
///
/// The two embedding variables are there to be ignored. They switch the model on and point it at a
/// directory that does not exist, which is harmless only as long as nothing on this path loads it:
/// a `set-password` that built an `AppState` -- and paid half a gigabyte for the weights -- would
/// fail every test in this file on the missing model.
fn environment(url: &str) -> Vec<(&'static str, String)> {
    vec![
        ("DATABASE_URL", url.to_owned()),
        ("TALDRO_EMBEDDINGS", "on".to_owned()),
        (
            "TALDRO_EMBEDDINGS_DIR",
            "/nonexistent/taldro-set-password-test".to_owned(),
        ),
    ]
}

fn command(pool: &PgPool, args: &[&str]) -> tokio::process::Command {
    let mut cmd = tokio::process::Command::new(BIN);
    cmd.args(args)
        .env_clear()
        .envs(environment(&database_url(pool)))
        // Not the crate directory: `main` reads a `.env` from wherever it starts.
        .current_dir(std::env::temp_dir())
        .kill_on_drop(true);
    cmd
}

/// Runs the command with `stdin` piped in -- a pipe, not a terminal, as a script would.
async fn run(pool: &PgPool, args: &[&str], stdin: &str) -> Output {
    let mut child = command(pool, args)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("the taldro binary starts");
    let mut input = child.stdin.take().expect("a piped stdin");
    // A run refused on its arguments exits without reading; the broken pipe is not the test.
    let _ = input.write_all(stdin.as_bytes()).await;
    drop(input);
    child.wait_with_output().await.expect("the run finishes")
}

fn text(bytes: &[u8]) -> String {
    String::from_utf8_lossy(bytes).into_owned()
}

/// Whether `candidate` is the account's password now, read from the row rather than through a
/// login, so a check costs no session.
async fn password_is(pool: &PgPool, email: &str, candidate: &str) -> bool {
    let hash: String = sqlx::query_scalar("select password_hash from users where email = $1")
        .bind(email)
        .fetch_one(pool)
        .await
        .expect("the account exists");
    taldro::auth::password::verify(candidate, &hash)
}

async fn login(app: &App, email: &str, password: &str) -> common::Resp {
    app.post_anon(
        "/auth/login",
        json!({ "email": email, "password": password, "token_name": "after" }),
    )
    .await
}

fn token_of(res: common::Resp) -> String {
    res.json()["token"].as_str().expect("a token").to_owned()
}

fn gone_used(res: &common::Resp, what: &str) {
    assert_eq!(res.status, StatusCode::GONE, "{what}: {}", res.text());
    assert_eq!(
        res.json()["error"]["details"]["reason"],
        "token_used",
        "{what}"
    );
}

/// The rule the issue is about: a stolen session must not survive the reset. So every bearer of the
/// account goes -- the session, a second device, a named API token -- and every open mail link with
/// them, the email-change link a thief with the old password could have parked included. Another
/// account keeps its session. The address is given the way a person types it, and matched as
/// sign-in matches it.
///
/// MUST-RUN mutations:
/// * M1: empty the `Account` arm of `replace_password`'s token `delete` -> "the session from
///   before the reset still works".
/// * A (#312's MEDIUM): spare `read_only` rows in that `delete` -> "a read-only token still
///   works".
/// * M2: `set_password` updates `password_hash` itself instead of calling `replace_password` ->
///   the same assertion, and the parked link answers 204.
/// * M3: drop `link::invalidate_all` from `replace_password` -> the parked email-change link
///   answers 204 and the account moves to the thief's address.
///
/// Mutation (not must-run): bind `email` without `normalize_email` -> exit 1, "No account has that
/// email address."
#[sqlx::test]
async fn set_password_signs_the_account_out_everywhere_and_nobody_else(pool: PgPool) {
    let app = App::with_mail_no_cooldown(pool.clone());
    let s = bootstrap_verified(&app).await;
    let tablet = token_of(
        login(&app, OWNER, "correct horse")
            .await
            .expect(StatusCode::OK),
    );
    let script = token_of(
        app.post("/me/tokens", &s.token, json!({ "name": "script" }))
            .await
            .expect(StatusCode::CREATED),
    );
    let reader = read_only_token(&app, &s).await;
    app.post(
        "/me/email",
        &s.token,
        json!({ "new_email": "thief@example.com", "current_password": "correct horse" }),
    )
    .await
    .expect(StatusCode::ACCEPTED);
    let parked = link_token(&app.mail().last_to("thief@example.com").unwrap());
    app.post_anon("/auth/forgot", json!({ "email": OWNER }))
        .await
        .expect(StatusCode::ACCEPTED);
    app.settle().await;
    let reset_link = link_token(&app.mail().last_to(OWNER).unwrap());
    let bystander = direct_member(&pool, s.inventory_id, "bystander@example.com", "editor").await;

    let out = run(
        &pool,
        &["set-password", "  Owner@Example.COM "],
        "brand new pass\n",
    )
    .await;
    assert!(
        out.status.success(),
        "exit {:?}, stderr: {}",
        out.status.code(),
        text(&out.stderr)
    );
    // A pipe gets no prompt, and nothing else is written: no log line, no warning.
    assert_eq!(text(&out.stderr), "", "standard error of a successful run");
    assert!(
        text(&out.stdout).starts_with("The password is set."),
        "stdout: {}",
        text(&out.stdout)
    );

    for (what, token) in [
        ("the session from before the reset", &s.token),
        ("a second device", &tablet),
        ("an API token", &script),
        ("a read-only token", &reader),
    ] {
        assert_eq!(
            app.get("/me", token).await.status,
            StatusCode::UNAUTHORIZED,
            "{what} still works"
        );
    }
    gone_used(
        &app.post_anon("/auth/verify", json!({ "token": parked }))
            .await,
        "the parked email-change link",
    );
    gone_used(
        &app.post_anon(
            "/auth/reset",
            json!({ "token": reset_link, "new_password": "a thief's pass" }),
        )
        .await,
        "the reset link from before",
    );
    let fresh = token_of(
        login(&app, OWNER, "brand new pass")
            .await
            .expect(StatusCode::OK),
    );
    let me = app.get("/me", &fresh).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], OWNER, "the account did not move");
    login(&app, OWNER, "correct horse")
        .await
        .expect(StatusCode::UNAUTHORIZED);
    app.get("/me", &bystander.token)
        .await
        .expect(StatusCode::OK);
}

/// The password never comes from the command line, where every process on the machine can read it
/// and the shell writes it into its history. Not as a second argument and not as a flag: both are
/// refused before anything is read or changed, and the account keeps its password and its session.
///
/// MUST-RUN mutation M4: give `SetPassword` a `password: Option<String>` argument and use it when
/// present -> the first run exits 0 and "the argv password became the password".
#[sqlx::test]
async fn a_password_on_the_command_line_is_refused_and_changes_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    for args in [
        &["set-password", OWNER, "argv password"][..],
        &["set-password", "--password", "argv password", OWNER],
        &["set-password", OWNER, "--password=argv password"],
    ] {
        let out = run(&pool, args, "stdin password\n").await;
        assert!(
            !out.status.success(),
            "{args:?} exited 0; stdout: {}",
            text(&out.stdout)
        );
        assert!(
            !password_is(&pool, OWNER, "argv password").await,
            "{args:?}: the argv password became the password"
        );
        assert!(
            password_is(&pool, OWNER, "correct horse").await,
            "{args:?} changed the password"
        );
        app.get("/me", &s.token).await.expect(StatusCode::OK);
    }
}

/// One rule, the API's: every candidate is put to `POST /auth/register` and to `set_password`, and
/// the two must agree on every one, message included. The candidates sit on the edges a second copy
/// of the rule would most likely get wrong -- bytes counted for characters at either end.
///
/// MUST-RUN mutation M5: `set_password` checks `new_password.len() < 8` itself instead of calling
/// `password_rule` -> "seven umlauts, fourteen bytes: the API refuses it and set-password accepts
/// it".
#[sqlx::test]
async fn set_password_holds_a_password_to_exactly_the_apis_rule(pool: PgPool) {
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    let candidates = [
        ("empty", String::new()),
        ("seven ascii", "abcdefg".to_owned()),
        ("eight ascii", "abcdefgh".to_owned()),
        ("seven umlauts, fourteen bytes", "ä".repeat(7)),
        ("128 umlauts, 256 bytes", "ä".repeat(128)),
        ("128 ascii", "a".repeat(128)),
        ("129 ascii", "a".repeat(129)),
    ];
    for (i, (what, candidate)) in candidates.iter().enumerate() {
        let res = app
            .post_anon(
                "/auth/register",
                json!({ "email": format!("rule{i}@example.com"), "password": candidate, "display_name": "Rule" }),
            )
            .await;
        let api: Result<(), String> = match res.status {
            StatusCode::CREATED => Ok(()),
            StatusCode::UNPROCESSABLE_ENTITY => {
                let messages = field_messages(&res);
                assert_eq!(messages.len(), 1, "{what}: {messages:?}");
                assert_eq!(messages[0].0, "password", "{what}");
                Err(messages[0].1.clone())
            }
            other => panic!("{what}: register answered {other}: {}", res.text()),
        };
        let cli = taldro::auth::set_password::set_password(&pool, OWNER, candidate).await;
        match (&api, &cli) {
            (Ok(()), Ok(())) => {}
            (Err(message), Err(refusal @ Refusal::Rule(_))) => assert_eq!(
                refusal.to_string(),
                format!("The password {message}."),
                "{what}: the same rule in the same words"
            ),
            // Empty has a sentence of its own; the rule refuses it too, which is what matters.
            (Err(_), Err(Refusal::Empty)) if candidate.is_empty() => {}
            (Err(_), Ok(())) => panic!("{what}: the API refuses it and set-password accepts it"),
            (Ok(()), Err(e)) => panic!("{what}: the API accepts it and set-password refuses: {e}"),
            (_, Err(e)) => panic!("{what}: {e}"),
        }
    }
}

/// An address with no account is one plain sentence on standard error and exit status 1, the same
/// sentence for a stranger, a near miss and something that is not an address at all -- and nothing
/// changes.
///
/// Mutation: `return Ok(())` where the lookup finds no row -> exit 0 on "nobody@example.com".
#[sqlx::test]
async fn an_address_without_an_account_is_one_sentence_and_changes_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    for email in ["nobody@example.com", "owner@example.co", "not an address"] {
        let out = run(&pool, &["set-password", email], "brand new pass\n").await;
        assert_eq!(out.status.code(), Some(1), "{email}");
        assert_eq!(text(&out.stderr), UNKNOWN, "{email}");
        assert_eq!(text(&out.stdout), "", "{email}");
    }
    assert!(password_is(&pool, OWNER, "correct horse").await);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}

/// A pipe is read as its first line, the line ending off and nothing else; an empty one is refused
/// before anything is looked up.
///
/// Mutation: drop the `new_password.is_empty()` check and let the rule refuse it -> stderr reads
/// "The password must be 8 to 128 characters." rather than "The password is empty."
#[sqlx::test]
async fn a_pipe_gives_one_line_and_an_empty_one_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    for (stdin, sentence) in [
        ("\n", "The password is empty.\n"),
        ("", "No password came in on standard input.\n"),
    ] {
        let out = run(&pool, &["set-password", OWNER], stdin).await;
        assert_eq!(out.status.code(), Some(1), "{stdin:?}");
        assert_eq!(text(&out.stderr), sentence, "{stdin:?}");
    }
    assert!(password_is(&pool, OWNER, "correct horse").await);

    let out = run(
        &pool,
        &["set-password", OWNER],
        "  spaced pass  \r\nthe second line is not read\n",
    )
    .await;
    assert!(out.status.success(), "stderr: {}", text(&out.stderr));
    assert!(password_is(&pool, OWNER, "  spaced pass  ").await);
}

/// What a person at a terminal sees, and what the terminal is left as.
struct TerminalRun {
    code: Option<i32>,
    stderr: String,
    stdout: String,
    /// Everything the terminal displayed: what its line discipline echoed back to the keyboard.
    screen: String,
    echo_before: bool,
    echo_after: bool,
}

fn echo_is_on(fd: std::os::fd::RawFd) -> bool {
    // SAFETY: plain old data, filled in whole by `tcgetattr` on an open terminal.
    let mut t: libc::termios = unsafe { std::mem::zeroed() };
    // SAFETY: `fd` is an open pty and `t` is writable.
    assert_eq!(unsafe { libc::tcgetattr(fd, &mut t) }, 0, "tcgetattr");
    t.c_lflag & libc::ECHO != 0
}

/// Runs the command with a pseudo-terminal as standard input and types `answers` into it, each one
/// only after its prompt has appeared -- by then echo is off, if it is ever going to be.
fn on_terminal(url: String, answers: Vec<&'static str>) -> TerminalRun {
    use std::io::{Read, Write};
    use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};

    let (mut master, slave) = {
        let (mut m, mut s) = (0, 0);
        // SAFETY: two out-parameters; the name, the settings and the size are optional and null.
        let rc = unsafe {
            libc::openpty(
                &mut m,
                &mut s,
                std::ptr::null_mut(),
                std::ptr::null(),
                std::ptr::null(),
            )
        };
        assert_eq!(rc, 0, "openpty: {}", std::io::Error::last_os_error());
        for fd in [m, s] {
            // `openpty` does not set close-on-exec, and a stray copy of either end inherited by the
            // command would keep the terminal alive past it. Its standard input is a dup, which
            // does not inherit the flag.
            // SAFETY: `fd` was just opened by `openpty`.
            assert_eq!(
                unsafe { libc::fcntl(fd, libc::F_SETFD, libc::FD_CLOEXEC) },
                0,
                "fcntl"
            );
        }
        // SAFETY: both descriptors were just opened by `openpty` and are owned by nothing else.
        unsafe { (std::fs::File::from_raw_fd(m), OwnedFd::from_raw_fd(s)) }
    };
    // Kept open to read the terminal's settings after the command is gone. Closing it is what lets
    // the reader of the screen below see the end.
    let watch = slave.try_clone().expect("dup the pty");
    let echo_before = echo_is_on(watch.as_raw_fd());

    let mut child = std::process::Command::new(BIN)
        .args(["set-password", OWNER])
        .env_clear()
        .envs(environment(&url))
        .current_dir(std::env::temp_dir())
        .stdin(Stdio::from(slave))
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("the taldro binary starts");

    let mut screen_reader = master.try_clone().expect("dup the pty master");
    let screen = std::thread::spawn(move || {
        let mut seen = Vec::new();
        let mut chunk = [0u8; 1024];
        // EIO once no descriptor of the terminal is left open anywhere: the end, on Linux.
        while let Ok(n) = screen_reader.read(&mut chunk) {
            if n == 0 {
                break;
            }
            seen.extend_from_slice(&chunk[..n]);
        }
        seen
    });
    let stderr = Arc::new(Mutex::new(Vec::new()));
    let stderr_thread = {
        let stderr = stderr.clone();
        let mut pipe = child.stderr.take().expect("piped stderr");
        std::thread::spawn(move || {
            let mut chunk = [0u8; 256];
            while let Ok(n) = pipe.read(&mut chunk) {
                if n == 0 {
                    break;
                }
                stderr.lock().unwrap().extend_from_slice(&chunk[..n]);
            }
        })
    };

    let prompts = ["New password: ", "The same again: "];
    for (answer, prompt) in answers.iter().zip(prompts) {
        // Generous: the command reaches the database before it asks, and this host's disk has
        // stalled for half a minute at a time.
        let deadline = Instant::now() + Duration::from_secs(180);
        loop {
            if text(&stderr.lock().unwrap()).contains(prompt) {
                break;
            }
            if let Some(status) = child.try_wait().expect("try_wait") {
                panic!(
                    "exited {status} before asking {prompt:?}: {}",
                    text(&stderr.lock().unwrap())
                );
            }
            assert!(Instant::now() < deadline, "no prompt {prompt:?}");
            std::thread::sleep(Duration::from_millis(20));
        }
        master
            .write_all(format!("{answer}\n").as_bytes())
            .expect("type into the terminal");
    }
    let status = child.wait().expect("the run finishes");
    let mut stdout = String::new();
    child
        .stdout
        .take()
        .expect("piped stdout")
        .read_to_string(&mut stdout)
        .expect("read stdout");
    stderr_thread.join().expect("stderr reader");
    let echo_after = echo_is_on(watch.as_raw_fd());
    drop(watch);
    let screen = screen.join().expect("screen reader");
    let stderr = text(&stderr.lock().unwrap());
    TerminalRun {
        code: status.code(),
        stderr,
        stdout,
        screen: text(&screen),
        echo_before,
        echo_after,
    }
}

/// At a terminal the password is asked for twice, nothing typed appears on the screen, and the
/// terminal gets its echo back afterwards.
///
/// Mutations: drop `quiet.c_lflag &= !libc::ECHO` -> "the password appeared on the screen"; empty
/// `EchoOff::drop` -> "the terminal was left without echo".
#[sqlx::test]
async fn a_terminal_is_asked_twice_and_shows_nothing_that_was_typed(pool: PgPool) {
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    let url = database_url(&pool);
    let run = tokio::task::spawn_blocking(move || {
        on_terminal(url, vec!["typed at a terminal", "typed at a terminal"])
    })
    .await
    .expect("the terminal run");
    assert_eq!(run.code, Some(0), "stderr: {}", run.stderr);
    assert!(
        run.echo_before,
        "a fresh pty echoes, or this test proves nothing"
    );
    assert!(
        !run.screen.contains("typed at a terminal"),
        "the password appeared on the screen: {:?}",
        run.screen
    );
    assert!(run.echo_after, "the terminal was left without echo");
    assert_eq!(run.stderr, "New password: The same again: ");
    assert!(run.stdout.starts_with("The password is set."));
    assert!(password_is(&pool, OWNER, "typed at a terminal").await);
}

/// Two different answers at a terminal are a refusal, and change nothing.
///
/// Mutation: return `first` without reading or comparing `second` -> exit 0.
#[sqlx::test]
async fn two_different_answers_at_a_terminal_change_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let url = database_url(&pool);
    let run = tokio::task::spawn_blocking(move || {
        on_terminal(url, vec!["the first answer", "the second answer"])
    })
    .await
    .expect("the terminal run");
    assert_eq!(run.code, Some(1), "stdout: {}", run.stdout);
    assert!(
        run.stderr
            .ends_with("The same again: The two passwords do not match.\n"),
        "stderr: {:?}",
        run.stderr
    );
    assert!(run.echo_after, "the terminal was left without echo");
    assert!(password_is(&pool, OWNER, "correct horse").await);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
}
