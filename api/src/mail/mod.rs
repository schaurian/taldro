//! Outgoing mail: the link mails of the auth design, what sends them, and what the tests read.

pub mod limit;
pub mod link;
pub mod sink;
pub mod smtp;
pub mod template;

use std::future::Future;
use std::pin::Pin;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use sqlx::PgExecutor;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppResult};
pub use link::Kind;

/// How long one send may take, connect and handshake included, before it is given up on and
/// counted as failed. Bounded well inside the 30 s request timeout, which is what it has to be
/// for the routes that still await a send (`register`, `resend`, `change_email`); `forgot` sends
/// through [`Background`] and is not waiting on it.
pub const SEND_TIMEOUT: Duration = Duration::from_secs(10);

/// The mail a handler started and did not wait for.
///
/// `POST /auth/forgot` sends from here. It is the one mail route an anonymous caller reaches, and
/// awaiting the send on the request path made its answer a clock: an address with no verified
/// account came back after one `select`, a known one after a cooldown query and a whole SMTP
/// conversation. Detached, both branches do the same awaited work and the answer says nothing.
///
/// The list is not a queue and nothing schedules it: it holds the handles of the tasks still in
/// flight, pruned whenever another is started, so it is as large as the sends running at once --
/// which the per-IP limit and the per-account cooldown are what bound. A send that outlives the
/// process is lost, exactly as a send interrupted mid-conversation would be; nothing is stored for
/// it, so **Resend** still recovers it.
#[derive(Clone, Default)]
pub struct Background {
    tasks: Arc<Mutex<Vec<tokio::task::JoinHandle<()>>>>,
}

impl Background {
    /// Starts `task` and forgets about it, beyond keeping its handle so a test can wait for it.
    pub fn spawn(&self, task: impl Future<Output = ()> + Send + 'static) {
        let handle = tokio::spawn(task);
        let mut tasks = self.tasks.lock().expect("the background list");
        tasks.retain(|t| !t.is_finished());
        tasks.push(handle);
    }

    /// Waits for every task started so far.
    ///
    /// For the tests, which must not race a detached send: a test that asserts about a mail calls
    /// `App::settle` and gets the same determinism awaiting the send used to give it, without a
    /// sleep. Nothing in the server calls this.
    pub async fn join(&self) {
        loop {
            let next = self.tasks.lock().expect("the background list").pop();
            match next {
                Some(handle) => {
                    let _ = handle.await;
                }
                None => return,
            }
        }
    }
}

/// One message. `text/plain` only; the design has no HTML.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Mail {
    pub to: String,
    pub subject: String,
    pub body: String,
}

#[derive(Debug, thiserror::Error)]
pub enum MailError {
    #[error("smtp: {0}")]
    Smtp(String),
    #[error("the send did not finish within {} s", SEND_TIMEOUT.as_secs())]
    Timeout,
}

pub type SendFuture<'a> = Pin<Box<dyn Future<Output = Result<(), MailError>> + Send + 'a>>;

/// Something that delivers a `Mail`: SMTP in every real process, the sink in tests. A boxed
/// future rather than `async fn` in the trait so the state can hold it as `dyn Mailer`.
pub trait Mailer: Send + Sync + 'static {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a>;
}

/// What a link mail is about.
pub struct Outgoing<'a> {
    pub user_id: Uuid,
    /// Where it goes: the account's address, or the new one an `email_change` confirms.
    pub to: &'a str,
    pub display_name: &'a str,
    pub kind: Kind,
    /// Stored with the token for an `email_change`, so redeeming it knows what to write.
    pub new_email: Option<&'a str>,
}

/// What must still be true of the account when a link token is stored.
///
/// A link is a credential: a reset link sets a password, an email-change link moves the login
/// address. Every credential change ends every open link of the account in its own transaction
/// (`link::invalidate_all`), and that ends only links already stored. A link whose mail was still
/// in flight -- the send takes up to [`SEND_TIMEOUT`] -- would be stored after the change and
/// outlive it. So the store re-checks what the request read, under a share lock on the account row
/// that every credential change has to wait for (`auth::guard`).
pub enum Still<'a> {
    /// Nothing to re-check: a first-time verification link. It proves the mailbox the account
    /// names and changes no secret, which is also why `invalidate_all`'s rule leaves it out.
    Anything,
    /// The account still has the address `email` and the password hash `password_hash` the
    /// request read, and -- for a request made with one -- the session `session` still exists.
    Unchanged {
        email: &'a str,
        password_hash: &'a str,
        session: Option<Uuid>,
    },
    /// The account still has the address `email` and the count `credential_resets` the request
    /// read: a reset link from `POST /auth/forgot`. Its password hash is not re-checked, because
    /// the change a reset link has to survive is exactly a password change -- a thief's `POST
    /// /me/password` no longer ends one (#319), and one landing while the mail was in flight must
    /// not keep it from being stored either. The address is: an email change still ends every
    /// link, and a link stored after it would sit in the mailbox the account just left. And so is
    /// `credential_resets`, which only a completed reset and `taldro set-password` move: each of
    /// those ends every link, reset links included, and a link stored after one would outlive it.
    Address {
        email: &'a str,
        credential_resets: i64,
    },
}

/// Sends one link mail and, only if it went out and `still` holds, stores the link token.
///
/// Never an error for the caller's sake. A send that fails is logged -- the request id is a field
/// of the surrounding span -- and counted in `taldro_mail_failures_total`, and then swallowed, so
/// the endpoint answers as if the mail had been sent: the caller learns neither whether the
/// address exists nor whether the relay is up. Nothing is stored for a failed send, which is what
/// lets **Resend** recover a lost mail: the cooldown reads the newest stored token, and there is
/// none. The recipient's address is not in the log line; the kind is.
///
/// The send comes first and the store after it, in a transaction of its own that re-checks
/// `still`: a transaction held open across the SMTP conversation would hold a pooled connection
/// for as long as the relay takes, and storing first would need a delete for every failed send to
/// keep the rule above. What the order costs is one mail in a race: a change that committed while
/// it was on its way leaves it carrying a link that was never stored, which answers 404. The
/// caller learns that too -- `invalid_credentials` when what `still` names moved,
/// `unauthorized` when the session was revoked -- because the answer it was about to give, 202,
/// would say a link is on its way.
pub async fn send_link(state: &AppState, out: Outgoing<'_>, still: Still<'_>) -> AppResult<()> {
    let (config, mailer) = state
        .mail()
        .ok_or_else(|| AppError::Internal(anyhow::anyhow!("send_link with mail disabled")))?;
    let ttl = match out.kind {
        Kind::Reset => config.reset_ttl,
        Kind::Verify | Kind::EmailChange => config.verify_ttl,
    };
    let token = link::generate();
    let url = link::url(&config.public_ui_url, out.kind, &token.plain);
    let (subject, body) = template::render(out.kind, out.display_name, &url, ttl);
    let mail = Mail {
        to: out.to.to_owned(),
        subject,
        body,
    };
    let sent = tokio::time::timeout(SEND_TIMEOUT, mailer.send(mail))
        .await
        .unwrap_or(Err(MailError::Timeout));
    if let Err(e) = sent {
        metrics::counter!("taldro_mail_failures_total").increment(1);
        tracing::error!(error = %e, kind = out.kind.as_str(), "mail send failed; answering as if sent");
        return Ok(());
    }
    let mut tx = state.pool.begin().await?;
    if let Still::Unchanged {
        email,
        password_hash,
        session,
    } = still
    {
        sqlx::query_scalar!(
            "select id from users where id = $1 and email = $2 and password_hash = $3 for share",
            out.user_id,
            email,
            password_hash
        )
        .fetch_optional(&mut *tx)
        .await?
        .ok_or(AppError::InvalidCredentials)?;
        if let Some(session) = session {
            crate::auth::guard::session_live(&mut tx, out.user_id, session).await?;
        }
    }
    if let Still::Address {
        email,
        credential_resets,
    } = still
    {
        sqlx::query_scalar!(
            "select id from users where id = $1 and email = $2 and credential_resets = $3 for share",
            out.user_id,
            email,
            credential_resets
        )
        .fetch_optional(&mut *tx)
        .await?
        .ok_or(AppError::InvalidCredentials)?;
    }
    sqlx::query!(
        "insert into mail_tokens (id, user_id, kind, token_hash, new_email, expires_at)
         values ($1, $2, $3, $4, $5, now() + make_interval(secs => $6))",
        Uuid::now_v7(),
        out.user_id,
        out.kind.as_str(),
        token.hash,
        out.new_email,
        ttl.as_secs_f64()
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(())
}

/// Seconds until the account may be sent another mail, or `None` when it may be sent one now.
///
/// Keyed on the account, over every kind: the newest stored token is the newest mail that went
/// out, because a token is stored only for a mail that did. A failed send therefore starts no
/// cooldown, which is what the design's "a lost mail is recoverable by Resend" needs.
///
/// The database's clock on both sides of the comparison: reading `now()` in the process instead
/// would make the rule depend on how far two machines' clocks have drifted apart.
pub async fn cooldown_remaining(
    exec: impl PgExecutor<'_>,
    user_id: Uuid,
    cooldown: Duration,
) -> AppResult<Option<u64>> {
    let remaining = sqlx::query_scalar!(
        r#"select extract(epoch from (max(created_at) + make_interval(secs => $2) - now()))::float8 as "remaining"
           from mail_tokens where user_id = $1"#,
        user_id,
        cooldown.as_secs_f64()
    )
    .fetch_one(exec)
    .await?;
    Ok(remaining.filter(|r| *r > 0.0).map(|r| r.ceil() as u64))
}

/// [`cooldown_remaining`] over the account's reset links alone: the cooldown `POST /auth/forgot`
/// answers to (#319).
///
/// Its own bucket, because the account-wide one can be started by a session: a thief with the
/// password asks for an email change -- a mail to the thief's own address -- and forgot sent the
/// owner nothing until the cooldown ran out, again and again. Only forgot stores reset links, and
/// forgot is anonymous and mails the account's own address, so this still bounds that mailbox to
/// one reset mail per cooldown.
pub async fn reset_cooldown_remaining(
    exec: impl PgExecutor<'_>,
    user_id: Uuid,
    cooldown: Duration,
) -> AppResult<Option<u64>> {
    let remaining = sqlx::query_scalar!(
        r#"select extract(epoch from (max(created_at) + make_interval(secs => $2) - now()))::float8 as "remaining"
           from mail_tokens where user_id = $1 and kind = 'reset'"#,
        user_id,
        cooldown.as_secs_f64()
    )
    .fetch_one(exec)
    .await?;
    Ok(remaining.filter(|r| *r > 0.0).map(|r| r.ceil() as u64))
}
