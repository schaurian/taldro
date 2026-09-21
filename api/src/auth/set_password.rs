//! `taldro set-password <email>`: the password reset of an instance that sends no mail.
//!
//! With `TALDRO_SMTP_HOST` unset there is no reset link, and somebody who forgets their password is
//! locked out of their own inventory. The repair is run by whoever runs the server:
//!
//! ```sh
//! docker compose exec api taldro set-password someone@example.test
//! ```
//!
//! It can take over any account on the instance. That is what it is for, and it is why it is a
//! subcommand of the binary and not a route: reaching it takes a shell in the container, or the
//! database URL, and whoever has either can already rewrite the `users` table by hand.
//!
//! What it holds to, each pinned by a test in `tests/set_password_cli.rs`:
//!
//! * The password never comes from the command line. Arguments are readable by every process on the
//!   machine (`ps`, `/proc/<pid>/cmdline`) and land in shell history. On a terminal it is asked for
//!   twice with echo off; otherwise it is the first line of standard input, for a script.
//! * The rule is the API's own [`password_rule`], not a copy of it.
//! * The change is [`replace_password`], the function `POST /me/password` and `POST /auth/reset`
//!   end in: every session and API token of the account goes, and every open mail link with them.
//!   There is no "current" token to keep, so nothing is kept.
//! * The address is matched the way sign-in matches it.
//! * Nothing else runs. No server, no migration, no logger -- and no embedding model, which is half a
//!   gigabyte: nothing on this path builds an `AppState`.

use std::io::{self, BufRead, IsTerminal, Read, Write};
use std::os::fd::{AsRawFd, RawFd};

use sqlx::PgPool;

use crate::auth::handlers::{Authority, password_rule, replace_password};
use crate::auth::password;
use crate::validate::normalize_email;

/// Why the command did not set a password. Each is one sentence for standard error; the process
/// exits non-zero after printing it.
#[derive(Debug, thiserror::Error)]
pub enum Refusal {
    /// The same sentence for an address that has no account, one that is not an address at all and
    /// one a letter away from an account: nothing here says which accounts exist, or suggests one.
    #[error("No account has that email address.")]
    UnknownEmail,
    #[error("The password is empty.")]
    Empty,
    /// The API's message, from [`password_rule`].
    #[error("The password {0}.")]
    Rule(String),
    #[error("The two passwords do not match.")]
    Mismatch,
    #[error("No password came in on standard input.")]
    NoInput,
    #[error("The password could not be read: {0}")]
    Read(#[source] io::Error),
    #[error("{0:#}")]
    Failed(#[from] anyhow::Error),
}

impl From<sqlx::Error> for Refusal {
    fn from(e: sqlx::Error) -> Self {
        Refusal::Failed(anyhow::Error::from(e).context("the database"))
    }
}

impl From<crate::error::AppError> for Refusal {
    fn from(e: crate::error::AppError) -> Self {
        Refusal::Failed(anyhow::Error::from(e).context("the database"))
    }
}

/// Sets `new_password` on the account `email` names, and ends every session, API token and open
/// mail link it has.
///
/// The hash is computed before the account is looked up, so an address with no account costs what
/// one with an account costs: the answer's timing says nothing the answer does not.
pub async fn set_password(pool: &PgPool, email: &str, new_password: &str) -> Result<(), Refusal> {
    if new_password.is_empty() {
        return Err(Refusal::Empty);
    }
    password_rule(new_password).map_err(Refusal::Rule)?;
    let owned = new_password.to_owned();
    let hash = tokio::task::spawn_blocking(move || password::hash(&owned))
        .await
        .map_err(|e| Refusal::Failed(e.into()))??;
    // As `login` does it: an address that does not normalise matches no row, so it is refused in
    // exactly the words an unknown one is.
    let email = normalize_email(email).unwrap_or_default();
    let mut tx = pool.begin().await?;
    let Some(user_id) =
        sqlx::query_scalar!("select id from users where email = $1 for update", email)
            .fetch_optional(&mut *tx)
            .await?
    else {
        return Err(Refusal::UnknownEmail);
    };
    replace_password(&mut tx, user_id, &hash, Authority::Account).await?;
    tx.commit().await?;
    Ok(())
}

/// The new password: asked for twice with echo off when standard input is a terminal, otherwise the
/// first line of standard input. Never an argument -- see the module comment.
pub fn read_new_password() -> Result<String, Refusal> {
    let stdin = io::stdin();
    if stdin.is_terminal() {
        from_terminal(stdin.as_raw_fd(), &mut stdin.lock())
    } else {
        from_pipe(&mut stdin.lock())
    }
}

/// The most of one line that is read. A password is at most 128 characters, 512 bytes of UTF-8,
/// so a line longer than this is refused by the rule whatever the rest of it holds; reading on
/// would only spend memory on a mistake -- a file piped in by accident, or `/dev/zero`, which has
/// no line ending at all.
const LINE_MAX: u64 = 4096;

/// One line, the line ending taken off and nothing else: a password may begin or end with a space,
/// and the API keeps those, so this does too. Whatever follows the first line is not read, and
/// neither is anything past [`LINE_MAX`].
pub fn from_pipe(input: &mut impl BufRead) -> Result<String, Refusal> {
    let mut line = String::new();
    if read_line(input, &mut line)? == 0 {
        return Err(Refusal::NoInput);
    }
    strip_line_ending(&mut line);
    if line.is_empty() {
        return Err(Refusal::Empty);
    }
    Ok(line)
}

fn read_line(input: &mut impl BufRead, line: &mut String) -> Result<usize, Refusal> {
    input.take(LINE_MAX).read_line(line).map_err(Refusal::Read)
}

/// `\n`, `\r\n`, or a `\r` on its own at the very end: a file saved by a Windows editor with no
/// final newline ends in one, and a password ending in a carriage return is one no sign-in form
/// can type.
fn strip_line_ending(line: &mut String) {
    if line.ends_with('\n') {
        line.pop();
    }
    if line.ends_with('\r') {
        line.pop();
    }
}

/// Twice, with echo off for both, and the prompts on standard error so standard output carries only
/// the result. Echo is off before the first prompt is written, so nothing typed after the prompt
/// appears can reach the screen.
fn from_terminal(fd: RawFd, input: &mut impl BufRead) -> Result<String, Refusal> {
    let _quiet = EchoOff::on(fd).map_err(Refusal::Read)?;
    let first = prompt("New password: ", input)?;
    if first.is_empty() {
        return Err(Refusal::Empty);
    }
    let second = prompt("The same again: ", input)?;
    if first != second {
        return Err(Refusal::Mismatch);
    }
    Ok(first)
}

fn prompt(text: &str, input: &mut impl BufRead) -> Result<String, Refusal> {
    let mut err = io::stderr().lock();
    err.write_all(text.as_bytes()).map_err(Refusal::Read)?;
    err.flush().map_err(Refusal::Read)?;
    let mut line = String::new();
    // End of input on a terminal is Ctrl-D: the person chose not to answer.
    if read_line(input, &mut line)? == 0 {
        return Err(Refusal::NoInput);
    }
    strip_line_ending(&mut line);
    Ok(line)
}

/// The terminal's echo, off for as long as this lives and restored when it is dropped -- on an
/// early return and on a panic alike.
///
/// `ECHONL` goes on with it, so the Enter that ends a line still moves the cursor down and the next
/// prompt starts on a line of its own. `TCSAFLUSH` discards anything typed before echo went off: it
/// was echoed, and a password that was on the screen is not taken as the answer.
///
/// A SIGINT at the prompt ends the process with echo still off on that terminal. Under
/// `docker compose exec` and `kubectl exec` -- the documented ways in -- the terminal is made for
/// the one command and goes with it; a person running the binary in their own shell types `reset`.
struct EchoOff {
    fd: RawFd,
    saved: libc::termios,
}

impl EchoOff {
    fn on(fd: RawFd) -> io::Result<EchoOff> {
        // SAFETY: `termios` is plain old data that `tcgetattr` fills in whole; zeroed is only its
        // starting value.
        let mut saved: libc::termios = unsafe { std::mem::zeroed() };
        // SAFETY: `fd` is open for the life of the process (it is standard input) and `saved` is a
        // valid, writable `termios`.
        if unsafe { libc::tcgetattr(fd, &mut saved) } != 0 {
            return Err(io::Error::last_os_error());
        }
        let mut quiet = saved;
        quiet.c_lflag &= !libc::ECHO;
        quiet.c_lflag |= libc::ECHONL;
        // SAFETY: as above; `quiet` is a valid `termios` read back from this terminal.
        if unsafe { libc::tcsetattr(fd, libc::TCSAFLUSH, &quiet) } != 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(EchoOff { fd, saved })
    }
}

impl Drop for EchoOff {
    fn drop(&mut self) {
        // SAFETY: the same terminal and the settings it had before `on`. Nothing is left to do if
        // this fails, so its result is not read.
        unsafe { libc::tcsetattr(self.fd, libc::TCSANOW, &self.saved) };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn piped(input: &str) -> Result<String, Refusal> {
        from_pipe(&mut io::Cursor::new(input.as_bytes()))
    }

    /// Mutation: `line.trim().to_owned()` in place of `strip_line_ending` -> the spaces are lost and
    /// the first assertion reads "spaced out". Nest the `\r` check inside the `\n` one again -> the
    /// lone carriage return stays: "windows, no final newline\r".
    #[test]
    fn a_pipe_gives_its_first_line_with_only_the_line_ending_taken_off() {
        assert_eq!(piped("  spaced out  \n").unwrap(), "  spaced out  ");
        assert_eq!(piped("windows line\r\n").unwrap(), "windows line");
        assert_eq!(
            piped("windows, no final newline\r").unwrap(),
            "windows, no final newline"
        );
        assert_eq!(piped("no line ending").unwrap(), "no line ending");
        assert_eq!(
            piped("the first line\nand not the second\n").unwrap(),
            "the first line"
        );
    }

    /// Mutation: read without `take(LINE_MAX)` -> all 10 001 bytes are read: "read past the cap".
    #[test]
    fn a_pipe_is_read_no_further_than_a_password_could_reach() {
        let mut input = io::Cursor::new(format!("{}\n", "a".repeat(10_000)).into_bytes());
        let line = from_pipe(&mut input).unwrap();
        assert!(
            input.position() <= LINE_MAX,
            "read past the cap: {} bytes",
            input.position()
        );
        assert!(
            password_rule(&line).is_err(),
            "and what was read is refused"
        );
    }

    /// Mutation: drop the `line.is_empty()` check -> `piped("\n")` is `Ok("")`.
    #[test]
    fn a_pipe_with_nothing_on_its_first_line_is_refused() {
        assert!(matches!(piped("\n"), Err(Refusal::Empty)));
        assert!(matches!(piped("\r\n"), Err(Refusal::Empty)));
        assert!(matches!(piped(""), Err(Refusal::NoInput)));
    }
}
