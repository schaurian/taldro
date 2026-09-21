//! Generate, issue and inspect taldro plan keys. The owner's command line, and nothing else's.
//!
//!     cargo run -p taldro --bin plan_key -- keygen --kid 2026b
//!     cargo run -p taldro --bin plan_key -- issue --plan teams --name "Acme GmbH" --seats 8 \
//!         --period year --start 2026-10-01
//!     cargo run -p taldro --bin plan_key -- inspect <key>
//!
//! It shares `taldro::plan::key` with the API by construction, so the tool that issues a key and
//! the server that reads one can never disagree about what it means. It is NOT in the container
//! image: `deploy/Dockerfile` builds `--bin taldro`, exactly as it keeps `ai_eval` out.
//!
//! THE PRIVATE KEY IS NEVER WRITTEN BY THIS TOOL. `keygen` prints it once, for Bitwarden; `issue`
//! reads it from `TALDRO_PLAN_SIGNING_KEY` or `--signing-key-file` and never echoes it; and a path
//! inside a git working tree is refused, because the one place a signing key must never be is this
//! repository.

use std::path::{Path, PathBuf};

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use ring::rand::SystemRandom;
use ring::signature::{Ed25519KeyPair, KeyPair};
use taldro::plan::key::{
    Ai, Claims, Period, Plan, Status, Verified, Verifier, parse_pubkeys, status, verify,
};
use taldro::plan::period::{grant, periods};
use time::OffsetDateTime;

#[derive(clap::Parser)]
#[command(
    name = "plan_key",
    about = "Generate, issue and inspect taldro plan keys"
)]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(clap::Subcommand)]
enum Command {
    /// Generate a signing pair: the public half to paste into the source, the private half for
    /// Bitwarden. Neither is written to disk.
    Keygen {
        /// The key id the pair will be known by, e.g. `2026b`.
        #[arg(long)]
        kid: String,
    },
    /// Issue a key for a customer, record it in the ledger and print a mail body.
    Issue(IssueArgs),
    /// Decode and verify a key and print its claims, its periods and its status. No private key.
    Inspect {
        /// The key, as the customer has it. Whitespace and line wrapping are removed.
        key: String,
        /// Extra public keys, `kid:base64url[,…]`, as `TALDRO_PLAN_PUBKEYS` spells them. Without
        /// it the variable itself is read.
        #[arg(long)]
        pubkeys: Option<String>,
    },
}

/// Everything this tool refuses to do, and why. Each message is written to be read by the owner at
/// their own desk, holding an invoice.
#[derive(Debug, thiserror::Error)]
enum ToolError {
    #[error("no signing key: set TALDRO_PLAN_SIGNING_KEY or pass --signing-key-file")]
    NoSigningKey,
    #[error(
        "{0} is inside the git working tree at {1}. A signing key and an issuing ledger never live \
         in a repository: keep them beside the Bitwarden item, not beside the source."
    )]
    InsideRepository(String, String),
    #[error("that is not a PKCS#8 Ed25519 private key, as base64 or as a PEM block")]
    SigningKey,
    #[error(
        "the signing key's public half is not the key this build trusts under {0:?}: every key it \
         signed would be refused. Check which pair you are holding."
    )]
    WrongKid(String),
    #[error(
        "this build trusts no public key under {0:?}. Add it to BUILTIN in api/src/plan/key.rs and \
         RELEASE before issuing keys with it, or no server will accept them."
    )]
    UnknownSigningKid(String),
    #[error("{0}")]
    Refused(String),
    #[error("the ledger {0} could not be written: {1}")]
    Ledger(String, String),
}

/// A private key, held so that it cannot be printed by accident. `expose` is called in exactly one
/// place -- `keygen`'s output -- and nowhere else in this binary or this crate.
struct Secret(String);

impl std::fmt::Debug for Secret {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Secret([redacted])")
    }
}

impl Secret {
    fn expose(&self) -> &str {
        &self.0
    }
}

fn public_bytes(signer: &Ed25519KeyPair) -> [u8; 32] {
    let mut bytes = [0u8; 32];
    bytes.copy_from_slice(signer.public_key().as_ref());
    bytes
}

fn sign_claims(claims: &Claims, signer: &Ed25519KeyPair) -> String {
    let payload = URL_SAFE_NO_PAD.encode(serde_json::to_string(claims).expect("claims serialise"));
    let signature = URL_SAFE_NO_PAD.encode(signer.sign(payload.as_bytes()).as_ref());
    format!("{}{payload}.{signature}", taldro::plan::key::PREFIX)
}

/// Refuse any path inside a git working tree. The check walks up from the path's absolute form --
/// which is lexical, so it does not need the file to exist and cannot be dodged with `..` -- and
/// looks for a `.git` entry, directory or file (a worktree has a file).
fn guard_outside_repository(path: &Path) -> Result<(), ToolError> {
    let absolute = std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf());
    let mut here = absolute.parent();
    while let Some(dir) = here {
        if dir.join(".git").exists() {
            return Err(ToolError::InsideRepository(
                absolute.display().to_string(),
                dir.display().to_string(),
            ));
        }
        here = dir.parent();
    }
    Ok(())
}

/// A PKCS#8 Ed25519 private key, as this tool's `keygen` prints it (base64) or as `openssl genpkey
/// -algorithm ED25519` writes it (a PEM block). Both PKCS#8 versions are accepted: v2 carries the
/// public half and is checked against the private one, v1 does not and cannot be.
fn read_signing_key(raw: &str) -> Result<Ed25519KeyPair, ToolError> {
    let body: String = raw
        .lines()
        .filter(|line| !line.trim_start().starts_with("-----"))
        .flat_map(|line| line.chars())
        .filter(|c| !c.is_whitespace())
        .collect();
    if body.is_empty() {
        return Err(ToolError::SigningKey);
    }
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(&body)
        .or_else(|_| base64::engine::general_purpose::STANDARD_NO_PAD.decode(&body))
        .or_else(|_| URL_SAFE_NO_PAD.decode(&body))
        .map_err(|_| ToolError::SigningKey)?;
    Ed25519KeyPair::from_pkcs8(&bytes)
        .or_else(|_| Ed25519KeyPair::from_pkcs8_maybe_unchecked(&bytes))
        .map_err(|_| ToolError::SigningKey)
}

/// `--signing-key-file` first, then `TALDRO_PLAN_SIGNING_KEY`. The file goes through the repository
/// guard before it is opened.
fn load_signing_key(env: Option<String>, file: Option<&Path>) -> Result<Ed25519KeyPair, ToolError> {
    match (file, env) {
        (Some(path), _) => {
            guard_outside_repository(path)?;
            let raw = std::fs::read_to_string(path).map_err(|_| ToolError::SigningKey)?;
            read_signing_key(&raw)
        }
        (None, Some(raw)) => read_signing_key(&raw),
        (None, None) => Err(ToolError::NoSigningKey),
    }
}

/// Both halves, once, for a human to move by hand. Nothing here is written to disk on purpose:
/// a file is a thing that gets committed, backed up, synced and forgotten.
fn render_keygen(kid: &str, public: &[u8; 32], private: &Secret) -> String {
    format!(
        "\
A new Ed25519 signing pair for taldro plan keys, key id {kid}.

1. PUBLIC half. Paste it into BUILTIN in api/src/plan/key.rs (comma-separated with the keys already
   there), commit it, and RELEASE before you issue anything with this pair:

  {kid}:{public}

2. PRIVATE half. Store it in Bitwarden, \"AI Access\" collection of the Lobster organisation, as
   \"taldro plan-key signing key ({kid})\". It never goes into a repository, a container image, a
   server or the build host:

  TALDRO_PLAN_SIGNING_KEY={private}

Nothing above was written to disk. Copy both lines now; this pair cannot be recovered.
",
        public = URL_SAFE_NO_PAD.encode(public),
        private = private.expose(),
    )
}

fn rfc3339(t: OffsetDateTime) -> String {
    t.format(&time::format_description::well_known::Rfc3339)
        .unwrap_or_else(|_| t.to_string())
}

fn seats_or_unlimited(seats: u32) -> String {
    if seats == 0 {
        "unlimited".to_owned()
    } else {
        seats.to_string()
    }
}

/// What the customer bought, in the words the About line and the invoice use.
fn render_claims(c: &Claims, state: Status, now: OffsetDateTime) -> String {
    let mut out = String::new();
    let ai = match c.ai {
        None => "none (this key sells no taldro AI)".to_owned(),
        Some(ai) => format!(
            "{} actions per seat per month, {}, {}",
            ai.per_seat,
            if ai.pooled {
                "pooled across the plan"
            } else {
                "per seat-holder"
            },
            if ai.gateway {
                "taldro gateway allowed"
            } else {
                "no taldro gateway"
            },
        ),
    };
    out.push_str(&format!("key id       {}\n", c.kid));
    out.push_str(&format!("key          {}\n", c.jti));
    out.push_str(&format!("customer     {}\n", c.sub));
    out.push_str(&format!("licensee     {}\n", c.name));
    out.push_str(&format!("plan         {}\n", c.plan.as_str()));
    out.push_str(&format!("seats        {}\n", seats_or_unlimited(c.seats)));
    out.push_str(&format!("items        {}\n", seats_or_unlimited(c.items)));
    out.push_str(&format!("ai           {ai}\n"));
    out.push_str(&format!(
        "term         {} .. {} ({}), grace {} days\n",
        rfc3339(c.nbf),
        rfc3339(c.exp),
        c.period.as_str(),
        c.grace_days,
    ));
    // `verify` refuses a key whose grace end is not representable, and `inspect` prints verified
    // keys, so this is always `Ok` in practice. Printed rather than unwrapped: a tool that panics
    // on a file somebody handed it is a tool that tells them nothing.
    let grace_until = taldro::plan::key::grace_until(c)
        .map_or_else(|_| "beyond the calendar".to_owned(), rfc3339);
    let detail = match state {
        Status::Active => format!("renews {}", rfc3339(c.exp)),
        Status::Grace => format!(
            "expired {}, grace until {grace_until} — everything works unchanged until then",
            rfc3339(c.exp),
        ),
        Status::Lapsed => format!(
            "expired {}, grace ended {grace_until} — this plan is now Free",
            rfc3339(c.exp),
        ),
        Status::NotYetValid => format!("starts {}", rfc3339(c.nbf)),
    };
    out.push_str(&format!("status       {}  ({detail})\n", state.as_str()));
    out.push_str(&format!(
        "renews       {}\n",
        c.prev
            .as_deref()
            .unwrap_or("— (a new customer, not a renewal)")
    ));
    out.push_str(&format!("checked at   {}\n", rfc3339(now)));
    out
}

/// Each period of the term and what it grants. A yearly key has one row, on purpose.
fn render_periods(c: &Claims) -> String {
    let mut out =
        String::from("\nperiod  from                      to                        grant\n");
    let shape = match c.ai {
        None => "no taldro AI".to_owned(),
        Some(ai) if ai.pooled => {
            format!(
                "pooled, {} seats x {}",
                seats_or_unlimited(c.seats),
                ai.per_seat
            )
        }
        Some(ai) => format!("per seat-holder, {}", ai.per_seat),
    };
    for span in periods(c) {
        out.push_str(&format!(
            "{:>3} {:<25} {:<25} {}\n",
            span.index + 1,
            rfc3339(span.start),
            rfc3339(span.end),
            match span.grant {
                Some(n) => format!("{n} actions ({shape})"),
                None => shape.clone(),
            },
        ));
    }
    if grant(c).is_none() && c.ai.is_some() {
        out.push_str("             (unlimited seats: the pool is not a number)\n");
    }
    out
}

/// Verify a key against the built-in list plus the extras, without any private key.
fn inspect(key: &str, pubkeys: Option<&str>) -> anyhow::Result<Verified> {
    let raw = match pubkeys {
        Some(raw) => Some(raw.to_owned()),
        None => std::env::var("TALDRO_PLAN_PUBKEYS").ok(),
    };
    let extra = match raw {
        Some(raw) => parse_pubkeys(&raw)?,
        None => Vec::new(),
    };
    Ok(verify(key, &Verifier::builtin().extended(extra))?)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, clap::ValueEnum)]
enum PlanArg {
    Home,
    Teams,
    Enterprise,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, clap::ValueEnum)]
enum PeriodArg {
    Month,
    Year,
}

#[derive(clap::Args)]
struct IssueArgs {
    /// home, teams or enterprise.
    #[arg(long, value_enum)]
    plan: PlanArg,
    /// The licensee, exactly as the invoice spells it. It is shown verbatim in About.
    #[arg(long)]
    name: String,
    /// Required for teams. Defaults to 1 for home and to 0 (unlimited) for enterprise.
    #[arg(long)]
    seats: Option<u32>,
    #[arg(long, value_enum, default_value = "year")]
    period: PeriodArg,
    /// The first day of the term, YYYY-MM-DD, taken as midnight UTC.
    #[arg(long)]
    start: String,
    /// How many billing periods were paid for. Monthly only: a yearly plan is exactly one period.
    #[arg(long, default_value_t = 1)]
    terms: u32,
    /// An existing customer id. Omitted, a new one is minted.
    #[arg(long)]
    customer: Option<String>,
    /// The key id this one renews. Requires --customer, so a renewal cannot silently start a new
    /// customer and lose the rollover chain.
    #[arg(long)]
    renews: Option<String>,
    #[arg(long)]
    items: Option<u32>,
    #[arg(long)]
    ai_per_seat: Option<u32>,
    /// One AI bucket for the whole plan instead of one per seat-holder.
    #[arg(long)]
    pooled: bool,
    /// This key may not buy AI from taldro's gateway.
    #[arg(long)]
    no_gateway: bool,
    /// This key sells no taldro AI at all.
    #[arg(long)]
    no_ai: bool,
    #[arg(long, default_value_t = 14)]
    grace_days: u16,
    /// The signing key id. Defaults to TALDRO_PLAN_SIGNING_KID.
    #[arg(long)]
    kid: Option<String>,
    #[arg(long)]
    signing_key_file: Option<PathBuf>,
    /// Defaults to $XDG_DATA_HOME/taldro/plan-keys.jsonl, else
    /// ~/.local/share/taldro/plan-keys.jsonl. Refused inside a git working tree, whoever chose it.
    #[arg(long)]
    ledger: Option<PathBuf>,
}

/// Crockford base32, which is what makes a ULID a ULID: 128 bits in 26 characters, sortable as a
/// string because the bytes are big-endian and the alphabet is in order.
fn crockford(bytes: [u8; 16]) -> String {
    const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    let value = u128::from_be_bytes(bytes);
    (0..26)
        .map(|i| ALPHABET[((value >> (5 * (25 - i))) & 0x1f) as usize] as char)
        .collect()
}

/// A fresh, time-ordered id. UUIDv7's bytes in Crockford base32 IS a ULID -- same 48-bit
/// millisecond prefix, same random tail -- so the ids look like the spec's without a new crate.
fn mint_ulid() -> String {
    crockford(*uuid::Uuid::now_v7().as_bytes())
}

struct Issued {
    key: String,
    claims: Claims,
}

/// Every omitted flag filled from the plan's defaults, and every piece of nonsense refused.
fn build_claims(
    args: &IssueArgs,
    kid: &str,
    jti: String,
    sub: String,
) -> Result<Claims, ToolError> {
    let refuse = |why: &str| ToolError::Refused(why.to_owned());
    let plan = match args.plan {
        PlanArg::Home => Plan::Home,
        PlanArg::Teams => Plan::Teams,
        PlanArg::Enterprise => Plan::Enterprise,
    };
    let period = match args.period {
        PeriodArg::Month => Period::Month,
        PeriodArg::Year => Period::Year,
    };
    if args.name.trim().is_empty() {
        return Err(refuse("--name is the licensee and cannot be blank"));
    }
    if args.terms == 0 {
        return Err(refuse("--terms is at least 1"));
    }
    if period == Period::Year && args.terms != 1 {
        return Err(refuse(
            "a yearly plan is exactly one period, so --terms must be 1; sell two years as two keys",
        ));
    }
    if args.grace_days > 90 {
        return Err(refuse("--grace-days is at most 90"));
    }
    if args.renews.is_some() && args.customer.is_none() {
        return Err(refuse(
            "--renews needs --customer: a renewal keeps the customer it renews",
        ));
    }
    if args.no_ai && (args.ai_per_seat.is_some() || args.pooled || args.no_gateway) {
        return Err(refuse(
            "--no-ai sells no AI, so --ai-per-seat, --pooled and --no-gateway mean nothing with it",
        ));
    }

    let seats = match (args.seats, plan) {
        (Some(n), _) => n,
        (None, Plan::Home) => 1,
        (None, Plan::Enterprise) => 0,
        (None, Plan::Teams) => {
            return Err(refuse(
                "--seats is required for a Teams key: it is sold by the seat",
            ));
        }
    };
    let items = match (args.items, plan) {
        (Some(n), _) => n,
        (None, Plan::Home) => 2_000,
        (None, Plan::Teams) => 20_000,
        (None, Plan::Enterprise) => 0,
    };
    if plan != Plan::Enterprise && seats == 0 {
        return Err(refuse(
            "only an Enterprise key may have 0 seats, where 0 means unlimited",
        ));
    }
    if plan != Plan::Enterprise && items == 0 {
        return Err(refuse(
            "only an Enterprise key may have 0 items, where 0 means unlimited",
        ));
    }

    let ai = if args.no_ai {
        None
    } else {
        let per_seat = match (args.ai_per_seat, plan) {
            (Some(n), _) => Some(n),
            (None, Plan::Home) => Some(100),
            (None, Plan::Teams) => Some(300),
            // An Enterprise contract sells AI explicitly or not at all.
            (None, Plan::Enterprise) => None,
        };
        match per_seat {
            None => None,
            Some(0) => {
                return Err(refuse(
                    "--ai-per-seat 0 grants nothing; pass --no-ai instead",
                ));
            }
            Some(per_seat) => Some(Ai {
                per_seat,
                pooled: args.pooled || plan == Plan::Teams,
                gateway: !args.no_gateway,
            }),
        }
    };

    let start = time::Date::parse(
        args.start.trim(),
        time::macros::format_description!("[year]-[month]-[day]"),
    )
    .map_err(|_| refuse("--start is a date, YYYY-MM-DD"))?;
    let nbf = start.midnight().assume_utc();
    let exp = match period {
        Period::Year => taldro::plan::period::add_months(nbf, 12),
        Period::Month => taldro::plan::period::add_months(nbf, args.terms),
    };
    if exp <= nbf {
        return Err(refuse("the term ends before it starts"));
    }
    if let Some(customer) = &args.customer
        && (customer.trim().is_empty()
            || customer.len() > 64
            || customer.split_whitespace().count() != 1)
    {
        return Err(refuse("--customer is a customer id, not a name"));
    }

    Ok(Claims {
        v: 1,
        iss: "taldro".to_owned(),
        kid: kid.to_owned(),
        jti,
        sub,
        name: args.name.trim().to_owned(),
        plan,
        seats,
        items,
        ai,
        period,
        nbf,
        exp,
        grace_days: args.grace_days,
        prev: args.renews.clone(),
    })
}

/// Build, sign, and READ BACK with the API's own code before anything leaves this function.
fn issue(
    args: &IssueArgs,
    kid: &str,
    signer: &Ed25519KeyPair,
    trusted: &Verifier,
) -> Result<Issued, ToolError> {
    let public = trusted
        .get(kid)
        .ok_or_else(|| ToolError::UnknownSigningKid(kid.to_owned()))?;
    if public.bytes != public_bytes(signer) {
        return Err(ToolError::WrongKid(kid.to_owned()));
    }
    let sub = args
        .customer
        .clone()
        .unwrap_or_else(|| format!("cus_{}", mint_ulid()));
    let claims = build_claims(args, kid, mint_ulid(), sub)?;
    let key = sign_claims(&claims, signer);
    let verified = verify(&key, trusted)
        .map_err(|e| ToolError::Refused(format!("the key we just signed does not verify: {e}")))?;
    if verified.claims != claims {
        return Err(ToolError::Refused(
            "the key we just signed reads back differently".to_owned(),
        ));
    }
    Ok(Issued { key, claims })
}

/// The mail the owner sends, ready to paste. It says what the customer bought, what to do on
/// taldro.com, what to do on their own server, and what the key is not.
fn render_mail(c: &Claims, key: &str) -> String {
    let plan = match c.plan {
        Plan::Home => "Home",
        Plan::Teams => "Teams",
        Plan::Enterprise => "Enterprise",
    };
    let seats = if c.seats == 0 {
        "unlimited seats".to_owned()
    } else {
        format!("{} seats", c.seats)
    };
    let items = if c.items == 0 {
        "unlimited items".to_owned()
    } else {
        format!("{} items", c.items)
    };
    let ai = match c.ai {
        None => String::new(),
        Some(ai) => format!(
            "It includes {} AI actions per seat per month, {}.\n",
            ai.per_seat,
            if ai.pooled {
                "shared across the plan"
            } else {
                "for each person who uses AI"
            }
        ),
    };
    format!(
        "\
Subject: Your taldro plan key — {plan}, {seats}

Hello,

here is the plan key for {name}. It is a {plan} plan with {seats} and {items}, valid from {from}
to {to}.
{ai}
Your key:

{key}

On taldro.com: Settings → Plan → Enter plan key, and paste the line above.
On your own server: set TALDRO_PLAN_KEY=<the line above> in taldro's environment and restart it.

The key is not a password — it grants a plan, not access to anything — so it is safe in a
configuration file or a Kubernetes Secret. Keep it anyway: it is what proves what you bought, and
you can paste it wherever you run taldro.

We will send a new key with each renewal.
",
        name = c.name,
        from = c.nbf.date(),
        to = c.exp.date(),
    )
}

/// One issued key, as one line of the ledger. The claims are the ones that were signed, and the
/// key is the string that was mailed: a plan key is not a secret (it grants a plan, not access),
/// and being able to re-send one without reissuing it is why this file exists.
#[derive(serde::Serialize, serde::Deserialize)]
struct LedgerEntry {
    #[serde(with = "time::serde::rfc3339")]
    issued_at: OffsetDateTime,
    key: String,
    claims: Claims,
}

/// `--ledger`, else `$XDG_DATA_HOME/taldro/plan-keys.jsonl`, else
/// `~/.local/share/taldro/plan-keys.jsonl`. The environment comes in as a lookup -- `main` passes
/// `std::env::var` -- so a test can hand it any environment, the names of the variables included,
/// and so that "where does the ledger live" has exactly one answer that does not depend on the
/// working directory.
///
/// The DATA directory, not the config directory. The ledger is a record the tool writes, not a
/// setting anybody edits -- and `~/.config` is exactly the directory people keep in git, which is
/// where `guard_outside_repository` rightly refused the old default on the owner's own machine.
/// That refusal stays, for the default and for `--ledger` alike: a relocated default is not a
/// reason to let a ledger of customer names into a repository.
///
/// A relative `XDG_DATA_HOME` is ignored, as the XDG base directory specification says it must
/// be: it would put the ledger wherever the tool happened to be run from.
fn ledger_path(
    explicit: Option<PathBuf>,
    env: impl Fn(&str) -> Option<String>,
) -> Result<PathBuf, ToolError> {
    if let Some(path) = explicit {
        return Ok(path);
    }
    if let Some(dir) = env("XDG_DATA_HOME").filter(|s| Path::new(s).is_absolute()) {
        return Ok(PathBuf::from(dir).join("taldro").join("plan-keys.jsonl"));
    }
    let home = env("HOME")
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| {
            ToolError::Refused("no HOME and no absolute XDG_DATA_HOME: pass --ledger".to_owned())
        })?;
    Ok(PathBuf::from(home)
        .join(".local")
        .join("share")
        .join("taldro")
        .join("plan-keys.jsonl"))
}

fn append_ledger(path: &Path, entry: &LedgerEntry) -> Result<(), ToolError> {
    guard_outside_repository(path)?;
    let fail = |e: std::io::Error| ToolError::Ledger(path.display().to_string(), e.to_string());
    if let Some(parent) = path.parent().filter(|p| !p.as_os_str().is_empty()) {
        let mut dir = std::fs::DirBuilder::new();
        dir.recursive(true);
        #[cfg(unix)]
        std::os::unix::fs::DirBuilderExt::mode(&mut dir, 0o700);
        dir.create(parent).map_err(fail)?;
    }
    let mut options = std::fs::OpenOptions::new();
    options.create(true).append(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o600);
    let mut file = options.open(path).map_err(fail)?;
    let line = serde_json::to_string(entry)
        .map_err(|e| ToolError::Ledger(path.display().to_string(), e.to_string()))?;
    std::io::Write::write_all(&mut file, format!("{line}\n").as_bytes()).map_err(fail)
}

/// Issue, RECORD, and only then produce what to print. The order is the rule: a key that could not
/// be written down must not be mailed, because a year later the ledger is the only record of what
/// a customer was sold.
fn run_issue(
    args: &IssueArgs,
    kid: &str,
    signer: &Ed25519KeyPair,
    trusted: &Verifier,
    ledger: &Path,
    now: OffsetDateTime,
) -> Result<String, ToolError> {
    let issued = issue(args, kid, signer, trusted)?;
    append_ledger(
        ledger,
        &LedgerEntry {
            issued_at: now,
            key: issued.key.clone(),
            claims: issued.claims.clone(),
        },
    )?;
    let mut out = String::new();
    out.push_str(&issued.key);
    out.push_str("\n\n");
    out.push_str(&render_claims(
        &issued.claims,
        status(&issued.claims, now),
        now,
    ));
    out.push_str(&render_periods(&issued.claims));
    out.push_str(&format!("\nrecorded in {}\n", ledger.display()));
    out.push_str("\n----- mail below this line -----\n\n");
    out.push_str(&render_mail(&issued.claims, &issued.key));
    Ok(out)
}

fn main() -> anyhow::Result<()> {
    let cli = <Cli as clap::Parser>::parse();
    match cli.command {
        Command::Inspect { key, pubkeys } => {
            let verified = inspect(&key, pubkeys.as_deref())?;
            let now = OffsetDateTime::now_utc();
            print!(
                "{}",
                render_claims(&verified.claims, status(&verified.claims, now), now)
            );
            print!("{}", render_periods(&verified.claims));
        }
        Command::Keygen { kid } => {
            if kid.is_empty()
                || parse_pubkeys(&format!("{kid}:{}", URL_SAFE_NO_PAD.encode([0u8; 32]))).is_err()
            {
                anyhow::bail!(ToolError::Refused(format!(
                    "{kid:?} is not a key id: one to sixteen characters of a-z, 0-9 or -"
                )));
            }
            let document = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new())
                .map_err(|_| ToolError::SigningKey)?;
            let signer =
                Ed25519KeyPair::from_pkcs8(document.as_ref()).map_err(|_| ToolError::SigningKey)?;
            let private =
                Secret(base64::engine::general_purpose::STANDARD.encode(document.as_ref()));
            print!("{}", render_keygen(&kid, &public_bytes(&signer), &private));
        }
        Command::Issue(args) => {
            let kid = args
                .kid
                .clone()
                .or_else(|| std::env::var("TALDRO_PLAN_SIGNING_KID").ok())
                .ok_or_else(|| {
                    ToolError::Refused(
                        "--kid, or TALDRO_PLAN_SIGNING_KID, names the signing key".to_owned(),
                    )
                })?;
            let signer = load_signing_key(
                std::env::var("TALDRO_PLAN_SIGNING_KEY").ok(),
                args.signing_key_file.as_deref(),
            )?;
            let ledger = ledger_path(args.ledger.clone(), |name| std::env::var(name).ok())?;
            print!(
                "{}",
                run_issue(
                    &args,
                    &kid,
                    &signer,
                    &Verifier::builtin(),
                    &ledger,
                    OffsetDateTime::now_utc()
                )?
            );
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use clap::Parser;
    use ring::rand::SystemRandom;
    use ring::signature::{Ed25519KeyPair, KeyPair};
    use taldro::plan::key::PublicKey;
    use time::macros::datetime;

    /// A directory of our own under the system temp directory, named so that two tests running in
    /// parallel cannot collide. Removed by the test that made it.
    pub(super) fn scratch_dir(what: &str) -> PathBuf {
        let path =
            std::env::temp_dir().join(format!("taldro-plan-key-{what}-{}", uuid::Uuid::now_v7()));
        std::fs::create_dir_all(&path).expect("a scratch directory");
        path
    }

    pub(super) fn pair() -> (Ed25519KeyPair, Verifier) {
        let doc = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).expect("ring generates");
        let signer = Ed25519KeyPair::from_pkcs8(doc.as_ref()).expect("its own document parses");
        let mut bytes = [0u8; 32];
        bytes.copy_from_slice(signer.public_key().as_ref());
        (
            signer,
            Verifier::new(vec![PublicKey {
                kid: "test0000".to_owned(),
                bytes,
            }]),
        )
    }

    pub(super) fn claims() -> Claims {
        Claims {
            v: 1,
            iss: "taldro".to_owned(),
            kid: "test0000".to_owned(),
            jti: "01K6M3F0RS5T7V9XZB2D4G6H8J".to_owned(),
            sub: "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8".to_owned(),
            name: "Acme GmbH".to_owned(),
            plan: Plan::Teams,
            seats: 8,
            items: 20_000,
            ai: Some(Ai {
                per_seat: 300,
                pooled: true,
                gateway: true,
            }),
            period: Period::Year,
            nbf: datetime!(2026-10-01 0:00 UTC),
            exp: datetime!(2027-10-01 0:00 UTC),
            grace_days: 14,
            prev: None,
        }
    }

    fn issue_args(plan: PlanArg, seats: Option<u32>) -> IssueArgs {
        IssueArgs {
            plan,
            name: "Acme GmbH".to_owned(),
            seats,
            period: PeriodArg::Year,
            start: "2026-10-01".to_owned(),
            terms: 1,
            customer: None,
            renews: None,
            items: None,
            ai_per_seat: None,
            pooled: false,
            no_gateway: false,
            no_ai: false,
            grace_days: 14,
            kid: Some("test0000".to_owned()),
            signing_key_file: None,
            ledger: None,
        }
    }

    /// What support reads out to a customer who asks what they bought. Every claim is on it,
    /// spelled the way the About line and the invoice spell it, and the status carries the dates
    /// that matter -- in grace, the day the grace ends; lapsed, the day it lapsed.
    /// Mutation: print `status.as_str()` without the grace date -> the grace assertion fails.
    #[test]
    fn inspect_prints_every_claim_and_a_status_with_its_dates() {
        let c = claims();
        let text = render_claims(&c, Status::Active, datetime!(2027-01-01 0:00 UTC));
        for expected in [
            "key id       test0000",
            "key          01K6M3F0RS5T7V9XZB2D4G6H8J",
            "customer     cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8",
            "licensee     Acme GmbH",
            "plan         teams",
            "seats        8",
            "items        20000",
            "300 actions per seat per month",
            "pooled",
            "taldro gateway allowed",
            "2026-10-01T00:00:00Z",
            "2027-10-01T00:00:00Z",
            "grace 14 days",
            "status       active",
        ] {
            assert!(
                text.contains(expected),
                "{expected:?} missing from:\n{text}"
            );
        }

        let grace = render_claims(&c, Status::Grace, datetime!(2027-10-08 0:00 UTC));
        assert!(grace.contains("status       grace"), "{grace}");
        assert!(grace.contains("expired 2027-10-01T00:00:00Z"), "{grace}");
        assert!(
            grace.contains("grace until 2027-10-15T00:00:00Z"),
            "{grace}"
        );

        let lapsed = render_claims(&c, Status::Lapsed, datetime!(2027-11-01 0:00 UTC));
        assert!(lapsed.contains("status       lapsed"), "{lapsed}");
        assert!(lapsed.contains("this plan is now Free"), "{lapsed}");

        let mut unlimited = claims();
        unlimited.plan = Plan::Enterprise;
        unlimited.seats = 0;
        unlimited.items = 0;
        unlimited.ai = None;
        let text = render_claims(&unlimited, Status::Active, datetime!(2027-01-01 0:00 UTC));
        assert!(text.contains("seats        unlimited"), "{text}");
        assert!(text.contains("items        unlimited"), "{text}");
        assert!(text.contains("ai           none"), "{text}");

        let mut renewal = claims();
        renewal.prev = Some("01K5AAAAAAAAAAAAAAAAAAAAAA".to_owned());
        assert!(
            render_claims(&renewal, Status::Active, renewal.nbf)
                .contains("renews       01K5AAAAAAAAAAAAAAAAAAAAAA")
        );
    }

    /// The one branch of `render_claims` that nothing reached: a key whose grace end is not
    /// representable. `verify` refuses such a key and `inspect` prints verified keys, so the tool
    /// never meets one in practice -- but `render_claims` takes a `Claims`, not a `Verified`, and
    /// a tool that panics on a file somebody handed it tells them nothing at all.
    /// Mutation: `taldro::plan::key::grace_until(c).map(rfc3339).expect("a representable grace
    /// end")` instead of the `map_or_else` -> this test panics instead of asserting.
    #[test]
    fn a_grace_end_beyond_the_calendar_is_printed_rather_than_panicked_on() {
        let mut c = claims();
        c.exp = datetime!(9999-12-31 0:00 UTC);
        c.grace_days = 90;
        let lapsed = render_claims(&c, Status::Lapsed, c.exp);
        assert!(
            lapsed.contains("grace ended beyond the calendar"),
            "{lapsed}"
        );
        // The fallback replaces one date, not the answer: the rest of the line is still the line.
        assert!(lapsed.contains("this plan is now Free"), "{lapsed}");
        assert!(
            render_claims(&c, Status::Grace, c.exp).contains("grace until beyond the calendar"),
            "and the grace line too"
        );
    }

    /// The period table is what the owner reads before mailing a key: when each period starts and
    /// how many actions it grants. A yearly key has one row with the whole year's grant on it,
    /// which is the single most surprising thing about the pricing and so is the thing to print.
    /// Mutation: print the periods of a yearly key as twelve rows -> the row-count assertion fails.
    #[test]
    fn the_period_table_shows_each_period_and_its_grant() {
        let yearly = render_periods(&claims());
        assert_eq!(yearly.lines().filter(|l| l.starts_with("  1 ")).count(), 1);
        assert_eq!(
            yearly.lines().filter(|l| l.starts_with("  2 ")).count(),
            0,
            "a year is one period"
        );
        assert!(
            yearly.contains("28800"),
            "twelve times 8 x 300, on day one:\n{yearly}"
        );
        assert!(yearly.contains("pooled"), "{yearly}");

        let mut home = claims();
        home.plan = Plan::Home;
        home.period = Period::Month;
        home.exp = datetime!(2027-01-01 0:00 UTC);
        home.seats = 2;
        home.ai = Some(Ai {
            per_seat: 100,
            pooled: false,
            gateway: true,
        });
        let monthly = render_periods(&home);
        assert_eq!(
            monthly
                .lines()
                .filter(|l| l.trim_start().starts_with(char::is_numeric))
                .count(),
            3
        );
        assert!(monthly.contains("100"), "{monthly}");
        assert!(monthly.contains("per seat-holder"), "{monthly}");

        let mut no_ai = claims();
        no_ai.ai = None;
        assert!(
            render_periods(&no_ai).contains("no taldro AI"),
            "{}",
            render_periods(&no_ai)
        );
    }

    /// `inspect` needs no private key: it verifies against what the binary was built to trust, plus
    /// whatever `--pubkeys` or `TALDRO_PLAN_PUBKEYS` adds -- which is how a key can be read before
    /// the release that trusts its id has shipped.
    /// Mutation: ignore the `--pubkeys` list -> the first assertion fails with `UnknownKid`.
    #[test]
    fn inspect_verifies_against_the_built_in_list_plus_the_extras() {
        let (signer, keys) = pair();
        let key = sign_claims(&claims(), &signer);
        let printed = URL_SAFE_NO_PAD.encode(keys.get("test0000").expect("our test kid").bytes);

        let verified = inspect(&key, Some(&format!("test0000:{printed}")))
            .expect("an extra public key is enough to read a key");
        assert_eq!(verified.claims, claims());

        assert!(
            matches!(inspect(&key, None), Err(e) if e.to_string().contains("test0000")),
            "without the extra key this build trusts nobody who signed it"
        );
        assert!(
            inspect(&key, Some("nonsense")).is_err(),
            "and a broken list is refused, not ignored"
        );
    }

    /// Three commands, and the flags the spec's command lines use, parse.
    /// Mutation: make `--plan` a free string -> the `pro` assertion fails.
    #[test]
    fn the_command_line_is_the_specs_command_line() {
        let cli = Cli::try_parse_from([
            "plan_key",
            "issue",
            "--plan",
            "teams",
            "--name",
            "Acme GmbH",
            "--seats",
            "8",
            "--period",
            "year",
            "--start",
            "2026-10-01",
        ])
        .expect("the spec's issue line parses");
        assert!(matches!(cli.command, Command::Issue(_)));

        Cli::try_parse_from(["plan_key", "keygen", "--kid", "2026b"]).expect("keygen");
        Cli::try_parse_from(["plan_key", "inspect", "taldro-plan-v1.a.b"]).expect("inspect");

        assert!(
            Cli::try_parse_from([
                "plan_key",
                "issue",
                "--plan",
                "pro",
                "--name",
                "x",
                "--start",
                "2026-10-01",
            ])
            .is_err(),
            "there are three plans and `pro` is not one of them"
        );
        assert!(
            Cli::try_parse_from(["plan_key", "issue", "--name", "x"]).is_err(),
            "--plan is required"
        );
    }

    /// `keygen` prints both halves once and writes neither. The public line is exactly what goes
    /// into `BUILTIN` and into `TALDRO_PLAN_PUBKEYS`, and the private line is exactly what goes
    /// into Bitwarden -- so the owner pastes, never edits.
    /// Mutation: print the public key with the standard alphabet -> `parse_pubkeys` on the printed
    /// line fails and the round-trip assertion fails with it.
    #[test]
    fn keygen_prints_a_pasteable_pair_and_writes_nothing() {
        let (signer, _) = pair();
        let public = public_bytes(&signer);
        let private = Secret("MC4CAQAwBQYDK2VwBCIEIExample".to_owned());
        let text = render_keygen("2026b", &public, &private);

        assert!(text.contains("2026b:"), "{text}");
        let line = text
            .lines()
            .find(|l| l.trim().starts_with("2026b:"))
            .expect("the paste line is there");
        let parsed = parse_pubkeys(line.trim()).expect("the printed line parses as a public key");
        assert_eq!(
            parsed[0].bytes, public,
            "and it is the key that was generated"
        );

        assert!(
            text.contains("TALDRO_PLAN_SIGNING_KEY=MC4CAQAwBQYDK2VwBCIEIExample"),
            "{text}"
        );
        assert!(text.contains("Bitwarden"), "{text}");
        assert!(text.contains("AI Access"), "{text}");
        assert!(
            text.contains("taldro plan-key signing key (2026b)"),
            "{text}"
        );
        assert!(
            text.contains("BUILTIN"),
            "it says where the public half goes:\n{text}"
        );
        assert!(
            text.contains("Nothing above was written to disk"),
            "and that nothing was saved:\n{text}"
        );

        // A pair generated here signs a key this tool then verifies with the printed public half.
        // The claims name the kid that was generated, because a key is only trusted under its own.
        let keys = Verifier::new(parse_pubkeys(line.trim()).expect("the printed line parses"));
        let mut signed_by_the_new_pair = claims();
        signed_by_the_new_pair.kid = "2026b".to_owned();
        let key = sign_claims(&signed_by_the_new_pair, &signer);
        assert!(verify(&key, &keys).is_ok());
    }

    /// The signing key is never printed by anything but `keygen`, so the type that holds it says
    /// nothing when it is formatted -- including inside an `anyhow` chain, a `dbg!` or a panic
    /// message, which is where a secret usually escapes.
    /// Mutation: `#[derive(Debug)]` on `Secret` -> the `{:?}` assertion fails.
    #[test]
    fn a_secret_says_nothing_when_it_is_printed() {
        let secret = Secret("MC4CAQAwBQYDK2VwBCIEINotTheRealKey".to_owned());
        assert_eq!(format!("{secret:?}"), "Secret([redacted])");
        assert!(!format!("{secret:?}").contains("NotTheRealKey"));
        assert_eq!(secret.expose(), "MC4CAQAwBQYDK2VwBCIEINotTheRealKey");
    }

    /// THE RULE THIS TOOL EXISTS TO KEEP: the production signing key is never in the repository.
    /// A `--signing-key-file` or a `--ledger` under any git working tree is refused before it is
    /// read, because "it was only there for a minute" is how a private key gets committed.
    /// MUST-RUN mutation (5/5, a production-looking private key accepted from inside the repo
    /// tree): make `guard_outside_repository` return `Ok(())` unconditionally -> this test fails on
    /// `assert!(matches!(guard_outside_repository(&inside), Err(ToolError::InsideRepository(..))))`.
    #[test]
    fn a_signing_key_or_a_ledger_inside_a_repository_is_refused() {
        let root = scratch_dir("guard");
        std::fs::create_dir_all(root.join("worktree/.git")).expect("a fake worktree");
        std::fs::create_dir_all(root.join("worktree/api/src")).expect("a fake source tree");
        std::fs::create_dir_all(root.join("elsewhere")).expect("somewhere else");

        let inside = root.join("worktree/api/src/signing-key.b64");
        std::fs::write(&inside, "MC4CAQAwBQYDK2VwBCIEIExample").expect("a decoy file");
        assert!(
            matches!(
                guard_outside_repository(&inside),
                Err(ToolError::InsideRepository(..))
            ),
            "a key file under a .git tree must be refused"
        );
        // Also when it does not exist yet, which is the ledger's case on its first write.
        assert!(matches!(
            guard_outside_repository(&root.join("worktree/plan-keys.jsonl")),
            Err(ToolError::InsideRepository(..))
        ));
        // And when the path reaches it the long way round.
        assert!(matches!(
            guard_outside_repository(&root.join("elsewhere/../worktree/api/key.b64")),
            Err(ToolError::InsideRepository(..))
        ));
        // A `.git` FILE, which is what a git worktree has instead of a directory.
        std::fs::create_dir_all(root.join("wt2")).expect("a second fake worktree");
        std::fs::write(root.join("wt2/.git"), "gitdir: /somewhere/else\n").expect("a gitdir file");
        assert!(matches!(
            guard_outside_repository(&root.join("wt2/keys/signing.b64")),
            Err(ToolError::InsideRepository(..))
        ));

        let outside = root.join("elsewhere/signing-key.b64");
        std::fs::write(&outside, "MC4CAQAwBQYDK2VwBCIEIExample").expect("a decoy file");
        guard_outside_repository(&outside).expect("a path outside every repository is fine");

        // And the guard is what `--signing-key-file` goes through, not a separate check.
        assert!(matches!(
            load_signing_key(None, Some(&inside)),
            Err(ToolError::InsideRepository(..))
        ));
        assert!(matches!(
            load_signing_key(None, None),
            Err(ToolError::NoSigningKey)
        ));
        std::fs::remove_dir_all(&root).ok();
    }

    /// The owner may have generated the pair with this tool (base64) or with `openssl genpkey
    /// -algorithm ED25519` (a PEM block). Both are read, and anything else is one clear error
    /// rather than a panic out of `ring`.
    /// Mutation: drop the PEM branch -> the PEM assertion fails.
    #[test]
    fn a_signing_key_is_read_as_base64_or_as_pem() {
        let doc = ring::signature::Ed25519KeyPair::generate_pkcs8(&SystemRandom::new())
            .expect("ring generates");
        let base64_standard = base64::engine::general_purpose::STANDARD.encode(doc.as_ref());
        let expected =
            public_bytes(&Ed25519KeyPair::from_pkcs8(doc.as_ref()).expect("its own document"));

        assert_eq!(
            public_bytes(&read_signing_key(&base64_standard).expect("base64 reads")),
            expected
        );
        assert_eq!(
            public_bytes(&read_signing_key(&format!("  {base64_standard}\n")).expect("trimmed")),
            expected,
            "a copied line brings whitespace with it"
        );
        let pem = format!(
            "-----BEGIN PRIVATE KEY-----\n{}\n-----END PRIVATE KEY-----\n",
            base64_standard
                .as_bytes()
                .chunks(64)
                .map(|c| String::from_utf8_lossy(c).into_owned())
                .collect::<Vec<_>>()
                .join("\n")
        );
        assert_eq!(
            public_bytes(&read_signing_key(&pem).expect("pem reads")),
            expected,
            "openssl's own output"
        );

        for rubbish in [
            "",
            "not base64 at all !",
            "aGVsbG8=",
            "-----BEGIN PRIVATE KEY-----\n-----END PRIVATE KEY-----",
        ] {
            assert!(
                matches!(read_signing_key(rubbish), Err(ToolError::SigningKey)),
                "{rubbish:?}"
            );
        }
    }

    /// The per-plan defaults, which are the strategy's working numbers and live in the KEY, not in
    /// the API: changing them is a flag on the next issue, never a release.
    /// Mutation: give Teams 2 000 items -> the Teams assertion fails.
    #[test]
    fn issue_fills_each_plans_defaults() {
        let home = build_claims(
            &issue_args(PlanArg::Home, None),
            "test0000",
            "j".into(),
            "s".into(),
        )
        .expect("a Home key needs nothing but a name and a start");
        assert_eq!(home.plan, Plan::Home);
        assert_eq!(home.seats, 1);
        assert_eq!(home.items, 2_000);
        assert_eq!(
            home.ai,
            Some(Ai {
                per_seat: 100,
                pooled: false,
                gateway: true
            })
        );
        assert_eq!(home.nbf, datetime!(2026-10-01 0:00 UTC));
        assert_eq!(home.exp, datetime!(2027-10-01 0:00 UTC), "a year is a year");
        assert_eq!(home.grace_days, 14);

        let teams = build_claims(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            "j".into(),
            "s".into(),
        )
        .expect("a Teams key needs its seat count");
        assert_eq!(teams.seats, 8);
        assert_eq!(teams.items, 20_000);
        assert_eq!(
            teams.ai,
            Some(Ai {
                per_seat: 300,
                pooled: true,
                gateway: true
            })
        );

        let mut args = issue_args(PlanArg::Enterprise, None);
        args.ai_per_seat = Some(1_000);
        args.pooled = true;
        let enterprise =
            build_claims(&args, "test0000", "j".into(), "s".into()).expect("enterprise");
        assert_eq!(enterprise.seats, 0, "unlimited");
        assert_eq!(enterprise.items, 0, "unlimited");
        assert_eq!(
            enterprise.ai,
            Some(Ai {
                per_seat: 1_000,
                pooled: true,
                gateway: true
            })
        );

        // An Enterprise contract with its own model buys no taldro AI, and says so.
        let bare = build_claims(
            &issue_args(PlanArg::Enterprise, None),
            "test0000",
            "j".into(),
            "s".into(),
        )
        .expect("enterprise without AI");
        assert_eq!(bare.ai, None);

        // Every flag overrides its default.
        let mut args = issue_args(PlanArg::Teams, Some(3));
        args.items = Some(50_000);
        args.ai_per_seat = Some(500);
        args.no_gateway = true;
        args.grace_days = 30;
        args.period = PeriodArg::Month;
        args.terms = 6;
        let custom = build_claims(&args, "test0000", "j".into(), "s".into()).expect("custom");
        assert_eq!(custom.items, 50_000);
        assert_eq!(
            custom.ai,
            Some(Ai {
                per_seat: 500,
                pooled: true,
                gateway: false
            })
        );
        assert_eq!(custom.grace_days, 30);
        assert_eq!(custom.period, Period::Month);
        assert_eq!(
            custom.exp,
            datetime!(2027-04-01 0:00 UTC),
            "six monthly periods"
        );
    }

    /// Issuing refuses nonsense at the owner's desk rather than at the customer's. Every one of
    /// these would otherwise become a key that verifies and means something nobody sold.
    /// Mutation: drop the `seats == 0` check -> the zero-seats row fails.
    #[test]
    fn issue_refuses_nonsense() {
        let zero_seats = issue_args(PlanArg::Teams, Some(0));
        let teams_without_seats = issue_args(PlanArg::Teams, None);
        let mut zero_items = issue_args(PlanArg::Home, None);
        zero_items.items = Some(0);
        let mut renewal_without_customer = issue_args(PlanArg::Teams, Some(8));
        renewal_without_customer.renews = Some("01K5AAAAAAAAAAAAAAAAAAAAAA".to_owned());
        let mut long_grace = issue_args(PlanArg::Teams, Some(8));
        long_grace.grace_days = 400;
        let mut no_terms = issue_args(PlanArg::Teams, Some(8));
        no_terms.terms = 0;
        let mut two_years = issue_args(PlanArg::Teams, Some(8));
        two_years.terms = 2;
        let mut nameless = issue_args(PlanArg::Teams, Some(8));
        nameless.name = "   ".to_owned();
        let mut bad_start = issue_args(PlanArg::Teams, Some(8));
        bad_start.start = "1 October 2026".to_owned();
        let mut free_ai = issue_args(PlanArg::Teams, Some(8));
        free_ai.ai_per_seat = Some(0);
        let mut contradiction = issue_args(PlanArg::Teams, Some(8));
        contradiction.no_ai = true;
        contradiction.pooled = true;

        for (why, args) in [
            ("a plan with no seats is not a plan", &zero_seats),
            ("a Teams key is sold by the seat", &teams_without_seats),
            ("an inventory with no room is not a plan", &zero_items),
            (
                "a renewal must name the customer it renews",
                &renewal_without_customer,
            ),
            ("a grace is weeks, not a year", &long_grace),
            ("a term of no periods", &no_terms),
            ("a yearly plan is exactly one period", &two_years),
            ("a licensee has a name", &nameless),
            ("the start is a date", &bad_start),
            ("AI that grants nothing", &free_ai),
            ("--no-ai and --pooled contradict each other", &contradiction),
        ] {
            let answer = build_claims(args, "test0000", "j".into(), "s".into());
            assert!(
                matches!(answer, Err(ToolError::Refused(_))),
                "{why}: {answer:?}"
            );
        }

        // Zero seats and zero items ARE valid for Enterprise: there they mean unlimited.
        let mut unlimited = issue_args(PlanArg::Enterprise, Some(0));
        unlimited.items = Some(0);
        build_claims(&unlimited, "test0000", "j".into(), "s".into())
            .expect("enterprise is unlimited");
    }

    /// Nothing is printed or recorded before the key has been read back with the very code the API
    /// uses, against the public key the API is built with. A key this build would not accept must
    /// never reach a customer.
    /// Mutation: return the signed key without the `verify` round trip -> the `WrongKid` assertion
    /// fails, because the mismatched pair is only caught by that check.
    #[test]
    fn an_issued_key_is_verified_before_it_leaves_the_tool() {
        let (signer, keys) = pair();
        let issued = issue(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            &signer,
            &keys,
        )
        .expect("a key signed by the pair the build trusts");
        assert_eq!(
            verify(&issued.key, &keys).expect("it verifies").claims,
            issued.claims
        );
        assert!(
            issued.claims.jti.len() == 26,
            "a fresh key id: {}",
            issued.claims.jti
        );
        assert!(
            issued.claims.sub.starts_with("cus_"),
            "a fresh customer: {}",
            issued.claims.sub
        );

        let (other, _) = pair();
        assert!(
            matches!(
                issue(
                    &issue_args(PlanArg::Teams, Some(8)),
                    "test0000",
                    &other,
                    &keys
                ),
                Err(ToolError::WrongKid(_))
            ),
            "signing with a pair the build does not trust is caught here, not by the customer"
        );
        assert!(
            matches!(
                issue(
                    &issue_args(PlanArg::Teams, Some(8)),
                    "2026z",
                    &signer,
                    &keys
                ),
                Err(ToolError::UnknownSigningKid(_))
            ),
            "and so is a key id no release has shipped"
        );
    }

    /// `sub` is the customer and survives renewals; `jti` is this key and never repeats. A renewal
    /// carries both: the same customer, a new key, and `prev` naming the one it replaces -- which
    /// is what keeps the AI rollover chain and the ledger's audit trail intact.
    /// Mutation: mint a new `sub` when `--customer` is given -> the renewal assertion fails.
    #[test]
    fn a_renewal_keeps_the_customer_and_names_the_key_it_replaces() {
        let (signer, keys) = pair();
        let first = issue(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            &signer,
            &keys,
        )
        .expect("the first key");

        let mut renewal = issue_args(PlanArg::Teams, Some(8));
        renewal.customer = Some(first.claims.sub.clone());
        renewal.renews = Some(first.claims.jti.clone());
        renewal.start = "2027-10-01".to_owned();
        let second = issue(&renewal, "test0000", &signer, &keys).expect("the renewal");

        assert_eq!(second.claims.sub, first.claims.sub, "the same customer");
        assert_ne!(second.claims.jti, first.claims.jti, "a new key");
        assert_eq!(
            second.claims.prev.as_deref(),
            Some(first.claims.jti.as_str())
        );
        assert_eq!(second.claims.nbf, datetime!(2027-10-01 0:00 UTC));

        // The id is a ULID: twenty-six Crockford characters, and time-ordered by construction.
        assert_eq!(crockford([0u8; 16]), "0".repeat(26));
        assert_eq!(crockford([0xffu8; 16]), format!("7{}", "Z".repeat(25)));
        assert!(
            mint_ulid()
                .chars()
                .all(|c| "0123456789ABCDEFGHJKMNPQRSTVWXYZ".contains(c))
        );
    }

    /// The mail body is what the owner sends. It names the plan and the term, and it says what to
    /// do in BOTH places -- the hosted setting and the environment variable -- because the same key
    /// works in both and the customer may not know which they are.
    /// Mutation: drop the self-hosted line -> the TALDRO_PLAN_KEY assertion fails.
    #[test]
    fn the_mail_body_says_what_to_do_in_both_places() {
        let key = "taldro-plan-v1.payload.signature";
        let mail = render_mail(&claims(), key);
        assert!(mail.contains("Acme GmbH"), "{mail}");
        assert!(mail.contains("Teams"), "{mail}");
        assert!(mail.contains("8 seats"), "{mail}");
        assert!(
            mail.contains("20000 items") || mail.contains("20 000 items"),
            "{mail}"
        );
        assert!(mail.contains(key), "{mail}");
        assert!(mail.contains("2026-10-01"), "{mail}");
        assert!(mail.contains("2027-10-01"), "{mail}");
        assert!(mail.contains("Settings → Plan → Enter plan key"), "{mail}");
        assert!(mail.contains("TALDRO_PLAN_KEY="), "{mail}");
        assert!(
            mail.contains("not a password"),
            "the key grants a plan, not access:\n{mail}"
        );

        let mut free_of_ai = claims();
        free_of_ai.ai = None;
        assert!(
            !render_mail(&free_of_ai, key).contains("AI actions"),
            "no AI, no AI sentence"
        );
    }

    /// One JSON line per key, holding the claims as signed and the key itself -- the key is not a
    /// secret and being able to re-send one without reissuing it is the point of a ledger kept by
    /// hand. It lives OUTSIDE the repository, because it holds customer names and terms and the
    /// repository is the one place those must not be.
    /// Mutation: write the file with `create(true).truncate(true)` -> the two-line assertion fails.
    #[test]
    fn the_ledger_is_one_json_line_per_key_outside_the_repository() {
        let root = scratch_dir("ledger");
        let ledger = root.join("config/taldro/plan-keys.jsonl");
        let (signer, keys) = pair();
        let now = datetime!(2026-09-18 10:00 UTC);

        let first = run_issue(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            &signer,
            &keys,
            &ledger,
            now,
        )
        .expect("the first key");
        let second = run_issue(
            &issue_args(PlanArg::Home, None),
            "test0000",
            &signer,
            &keys,
            &ledger,
            now,
        )
        .expect("the second key");
        assert!(first.contains("taldro-plan-v1."), "{first}");
        assert!(first.contains("mail below this line"), "{first}");
        assert!(
            first.contains(&ledger.display().to_string()),
            "it says where it was recorded"
        );

        let written = std::fs::read_to_string(&ledger).expect("the ledger exists");
        let lines: Vec<&str> = written.lines().collect();
        assert_eq!(lines.len(), 2, "appended, never rewritten");
        let entries: Vec<LedgerEntry> = lines
            .iter()
            .map(|l| serde_json::from_str(l).expect("each line is one entry"))
            .collect();
        assert_eq!(entries[0].claims.plan, Plan::Teams);
        assert_eq!(entries[0].claims.name, "Acme GmbH");
        assert_eq!(entries[0].issued_at, now);
        assert_eq!(entries[1].claims.plan, Plan::Home);
        assert_ne!(entries[0].claims.jti, entries[1].claims.jti);
        assert!(
            second.contains(&entries[1].key),
            "what was printed is what was recorded"
        );
        verify(&entries[0].key, &keys).expect("a recorded key still verifies");

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(&ledger)
                .expect("the ledger")
                .permissions()
                .mode()
                & 0o777;
            assert_eq!(mode, 0o600, "customer names are not world-readable");
        }
        std::fs::remove_dir_all(&root).ok();
    }

    /// A key that could not be written down is a key nobody can account for a year later, so it is
    /// never printed and never mailed: the ledger append comes first and its failure ends the
    /// command.
    /// Mutation: append to the ledger AFTER building the output -> the "nothing was printed"
    /// assertion still passes, but move the append after the `Ok(out)` and the test fails to
    /// compile; move it into a `let _ = append_ledger(...)` and the `is_err()` assertion fails.
    #[test]
    fn a_key_that_could_not_be_recorded_is_never_printed() {
        let root = scratch_dir("ledger-refused");
        std::fs::create_dir_all(root.join("repo/.git")).expect("a fake repository");
        let (signer, keys) = pair();
        let now = datetime!(2026-09-18 10:00 UTC);

        let inside = root.join("repo/plan-keys.jsonl");
        let answer = run_issue(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            &signer,
            &keys,
            &inside,
            now,
        );
        assert!(
            matches!(answer, Err(ToolError::InsideRepository(..))),
            "{answer:?}"
        );
        assert!(!inside.exists(), "and nothing was written");

        // A path that cannot be created at all is the same refusal, not a panic.
        std::fs::write(root.join("a-file"), "not a directory").expect("a plain file");
        let impossible = root.join("a-file/plan-keys.jsonl");
        assert!(matches!(
            run_issue(
                &issue_args(PlanArg::Teams, Some(8)),
                "test0000",
                &signer,
                &keys,
                &impossible,
                now
            ),
            Err(ToolError::Ledger(..))
        ));
        std::fs::remove_dir_all(&root).ok();
    }

    /// An environment of exactly these variables, as `ledger_path` reads one.
    fn env_of(vars: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let vars: Vec<(String, String)> = vars
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect();
        move |name: &str| vars.iter().find(|(k, _)| k == name).map(|(_, v)| v.clone())
    }

    /// Where the ledger lives by default -- the XDG data directory, not the config one -- and that
    /// the answer never depends on where the tool was run from, least of all on a checkout. Every
    /// environment here sets `XDG_CONFIG_HOME` too, to a directory the answer must not be under.
    /// Mutations: default to `plan-keys.jsonl` in the working directory, or to `~/.config` again ->
    /// the first assertion fails; read `XDG_CONFIG_HOME` where `XDG_DATA_HOME` is read -> the
    /// second reads `/cfg/owner/taldro/plan-keys.jsonl`; drop the `is_absolute` filter -> the third
    /// reads `relative/data/taldro/plan-keys.jsonl`.
    #[test]
    fn the_default_ledger_is_in_the_data_directory() {
        assert_eq!(
            ledger_path(
                None,
                env_of(&[("HOME", "/home/owner"), ("XDG_CONFIG_HOME", "/cfg/owner")])
            )
            .expect("home is enough"),
            PathBuf::from("/home/owner/.local/share/taldro/plan-keys.jsonl")
        );
        assert_eq!(
            ledger_path(
                None,
                env_of(&[
                    ("HOME", "/home/owner"),
                    ("XDG_CONFIG_HOME", "/cfg/owner"),
                    ("XDG_DATA_HOME", "/data/owner"),
                ])
            )
            .expect("xdg wins over home"),
            PathBuf::from("/data/owner/taldro/plan-keys.jsonl")
        );
        assert_eq!(
            ledger_path(
                None,
                env_of(&[
                    ("HOME", "/home/owner"),
                    ("XDG_CONFIG_HOME", "/cfg/owner"),
                    ("XDG_DATA_HOME", "relative/data"),
                ])
            )
            .expect("a relative XDG_DATA_HOME is ignored"),
            PathBuf::from("/home/owner/.local/share/taldro/plan-keys.jsonl")
        );
        assert_eq!(
            ledger_path(
                Some(PathBuf::from("/tmp/other.jsonl")),
                env_of(&[("HOME", "/home/owner"), ("XDG_DATA_HOME", "/data/owner")])
            )
            .expect("explicit wins"),
            PathBuf::from("/tmp/other.jsonl"),
            "--ledger wins"
        );
        assert!(
            ledger_path(None, env_of(&[("XDG_CONFIG_HOME", "/cfg/owner")])).is_err(),
            "no HOME is an error, not a guess"
        );
        assert!(ledger_path(None, env_of(&[("XDG_DATA_HOME", "  ")])).is_err());
    }

    /// The owner's machine, as it was when the old default was refused: `~/.config` is a git
    /// working tree. The default ledger has to be writable there with no flag at all, and the
    /// guard has to be what still stops a `--ledger` that points into that tree.
    /// Mutation: default to `~/.config/taldro/plan-keys.jsonl` again -> the default run answers
    /// `InsideRepository` and "the default ledger is refused" fails.
    /// MUST-RUN mutation: make `guard_outside_repository` return `Ok(())` -> the `--ledger` into
    /// `.config` is written, and "a --ledger inside the config repository" fails.
    #[test]
    fn a_config_directory_kept_in_git_does_not_block_the_default_ledger() {
        let home = scratch_dir("config-in-git");
        std::fs::create_dir_all(home.join(".config/.git")).expect("~/.config is a repository");
        let (signer, keys) = pair();
        let now = datetime!(2026-09-18 10:00 UTC);

        let home_var = home.display().to_string();
        let default = ledger_path(None, env_of(&[("HOME", &home_var)])).expect("home is enough");
        assert!(
            run_issue(
                &issue_args(PlanArg::Teams, Some(8)),
                "test0000",
                &signer,
                &keys,
                &default,
                now
            )
            .is_ok(),
            "the default ledger is refused: {}",
            default.display()
        );
        assert!(default.starts_with(home.join(".local/share")));
        assert_eq!(
            std::fs::read_to_string(&default)
                .expect("the ledger exists")
                .lines()
                .count(),
            1
        );

        let into_config = ledger_path(
            Some(home.join(".config/taldro/plan-keys.jsonl")),
            env_of(&[("HOME", &home_var)]),
        )
        .expect("an explicit path is taken as given");
        let answer = run_issue(
            &issue_args(PlanArg::Teams, Some(8)),
            "test0000",
            &signer,
            &keys,
            &into_config,
            now,
        );
        assert!(
            matches!(answer, Err(ToolError::InsideRepository(..))),
            "a --ledger inside the config repository: {answer:?}"
        );
        assert!(!into_config.exists(), "and nothing was written there");
        std::fs::remove_dir_all(&home).ok();
    }
}
