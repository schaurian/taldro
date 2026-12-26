use std::net::SocketAddr;
use std::time::Duration;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

/// Who may create an account: anyone (`open`), or only a person holding an invite code (`invite`).
/// Serialised because `GET /server` reports it.
///
/// The binary's default is `Open`; the chart's is `invite`, so a deployment is private unless it
/// opts out. Either way the very first account of an empty instance is always allowed -- an
/// invite-only instance with nobody in it has nobody who could issue the first invite.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum Registration {
    Open,
    Invite,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SmtpTls {
    /// Plain connection upgraded with STARTTLS, and refused if the server cannot. Port 587.
    StartTls,
    /// TLS from the first byte. Port 465.
    Tls,
    /// No TLS at all: for the local sink and nothing else.
    None,
}

/// `n` mail-triggering requests per client address per `window`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct IpLimit {
    pub count: u32,
    pub window: Duration,
}

impl IpLimit {
    /// What the limiter is built with when mail is off: it is never consulted then, and a limiter
    /// that admits everything is the honest value for "not in use".
    pub const UNLIMITED: IpLimit = IpLimit {
        count: u32::MAX,
        window: Duration::from_secs(1),
    };

    /// `10/1h`, the documented default and what the tests that are not about the limiter run with.
    pub const DEFAULT: IpLimit = IpLimit {
        count: 10,
        window: Duration::from_secs(3600),
    };
    /// Login attempts per network (an IPv6 /64, an IPv4 address), every attempt counted: each one
    /// runs argon2, so this is what keeps one source from draining the hashing budget everybody's
    /// login draws on. Ten a minute is more than a household signing in on every device at once.
    pub const LOGIN_NETWORK: IpLimit = IpLimit {
        count: 10,
        window: Duration::from_secs(60),
    };

    /// Wrong login attempts per email address, known or not (a right one gives its hit back):
    /// what bounds a password guesser who walks across networks. Answered identically for an
    /// address with an account and one without, so it enumerates nothing.
    pub const LOGIN_EMAIL: IpLimit = IpLimit {
        count: 5,
        window: Duration::from_secs(15 * 60),
    };
}

/// Everything about outgoing mail. Present exactly when `TALDRO_SMTP_HOST` is set, which is what
/// "email disabled" means: `GET /server` reports `email: false`, registration sends nothing and
/// marks the account verified, and forgot, resend and email change answer 503 `email_disabled`.
#[derive(Clone, Debug)]
pub struct MailConfig {
    pub smtp_host: String,
    pub smtp_port: u16,
    pub smtp_tls: SmtpTls,
    /// User and password, both or neither.
    pub smtp_credentials: Option<(String, String)>,
    /// `Name <addr>`; validated as one at startup.
    pub from: String,
    /// The base of every link in a mail, without a trailing slash.
    ///
    /// A copy of [`Config::public_ui_url`], not a second setting: one environment variable, read
    /// and validated once, carried here so the mail code cannot be reached with mail on and no
    /// base to build a link from. `Config::public_ui_url` stays `Option`, because a printed
    /// label's QR is happy without one.
    pub public_ui_url: String,
    pub verify_ttl: Duration,
    pub reset_ttl: Duration,
    /// The smallest gap between two mails to one account, any kinds. Measured from the newest
    /// `mail_tokens` row, so it survives a restart.
    pub resend_cooldown: Duration,
    /// Attempts per client address on the four routes that can send a mail.
    pub ip_limit: IpLimit,
}

impl MailConfig {
    /// Mail as the tests run it. The host is one nothing dials: every test that uses this hands
    /// the state a `MailSink` (`App::with_mail`), and the one test that speaks SMTP builds its own
    /// transport from `MAILPIT_SMTP`.
    pub fn for_tests() -> MailConfig {
        MailConfig {
            smtp_host: "mailpit.invalid".to_owned(),
            smtp_port: 1025,
            smtp_tls: SmtpTls::None,
            smtp_credentials: None,
            from: "taldro <noreply@taldro.test>".to_owned(),
            public_ui_url: "https://ui.test".to_owned(),
            verify_ttl: Duration::from_secs(24 * 3600),
            reset_ttl: Duration::from_secs(3600),
            resend_cooldown: Duration::from_secs(60),
            ip_limit: IpLimit::DEFAULT,
        }
    }
}

/// Which provider the API talks to. Never serialised: a client learns from `GET /server` whether
/// AI exists and from `ai.generic` whether it is a generic model, and nothing anywhere tells it
/// which vendor -- that is the operator's business and the privacy copy's sentence.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AiProviderKind {
    Anthropic,
    OpenAiCompatible,
}

impl AiProviderKind {
    /// What every `ai_usage` row records, so a ledger read months later says what produced the
    /// numbers even after the environment has moved on.
    pub fn as_str(self) -> &'static str {
        match self {
            AiProviderKind::Anthropic => "anthropic",
            AiProviderKind::OpenAiCompatible => "openai-compatible",
        }
    }
}

/// The operator's AI cost cap. `All`: the instance pays its own provider bill and counts
/// nothing -- the usual self-hosted case. `Taste`: every account gets a fixed number of AI actions
/// for its lifetime, and the instance has a daily ceiling on them -- for a server open to people
/// the operator does not know, such as the demo. There are no paid plans: nothing else meters AI.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum AiAccess {
    All,
    Taste,
}

/// A provider price, in pico-USD per token.
///
/// Providers publish prices as decimal US dollars per million tokens, and one token at `P` USD
/// per million costs exactly `P` MICRO-USD -- so a price with up to six decimal places is an
/// exact whole number of pico-USD per token. Holding it that way makes the ledger's cost a
/// multiplication and one rounded division of integers, which two people reading the same row a
/// year apart can reproduce; a float would give them each a slightly different answer.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Price(pub u64);

/// Decimal places accepted in a price. Six is one pico-USD per token, which is far below any
/// published figure and is where the integer representation stops being exact.
pub const PRICE_DECIMALS: usize = 6;

/// The largest USD-per-million-tokens figure accepted. Anything above it is a typo, and
/// accepting it would let one draft overflow the ledger's `bigint` cost.
pub const MAX_PRICE_PER_MTOK: u64 = 1_000_000;

/// Anthropic's Messages endpoint, the default when the provider is `anthropic`.
pub const ANTHROPIC_ENDPOINT: &str = "https://api.anthropic.com/v1/messages";

/// The vision model the design names, and the default for `anthropic`.
pub const ANTHROPIC_MODEL: &str = "claude-sonnet-5";

/// `<integer>[.<up to six digits>]` US dollars per million tokens, as `Price`.
pub fn parse_price(raw: &str) -> Result<Price, String> {
    let raw = raw.trim();
    let (whole, fraction) = raw.split_once('.').unwrap_or((raw, ""));
    let digits = |s: &str| s.bytes().all(|b| b.is_ascii_digit());
    if whole.is_empty() || !digits(whole) || !digits(fraction) {
        return Err(format!(
            "expected US dollars per million tokens, got {raw:?}"
        ));
    }
    if fraction.len() > PRICE_DECIMALS {
        return Err(format!(
            "at most {PRICE_DECIMALS} decimal places, got {raw:?}"
        ));
    }
    let whole: u64 = whole
        .parse()
        .map_err(|_| format!("{raw:?} is too large to be a price"))?;
    if whole > MAX_PRICE_PER_MTOK {
        return Err(format!("must be at most {MAX_PRICE_PER_MTOK}"));
    }
    let mut padded = fraction.to_owned();
    while padded.len() < PRICE_DECIMALS {
        padded.push('0');
    }
    let fraction: u64 = padded.parse().expect("six ascii digits");
    Ok(Price(whole * 1_000_000 + fraction))
}

/// `TALDRO_AI_RESPONSE_FORMAT`, `openai-compatible` only: what `response_format` asks the host for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AiResponseFormat {
    /// `{"type":"json_object"}`, the default: the one format every OpenAI-compatible host
    /// understands. It constrains the shape and not the fields; the schema rides in the prompt.
    JsonObject,
    /// `{"type":"json_schema","json_schema":{name, schema, strict}}`: llama.cpp, vLLM and Ollama
    /// turn the schema into a grammar, so a small model cannot leave out a field or invent one.
    /// Opt-in, because a host that does not know the member answers 400 on every call. The schema
    /// stays in the prompt too, so the model is told what the grammar will hold it to.
    JsonSchema,
}

/// Everything about AI. Present exactly when `TALDRO_AI_PROVIDER` is set, which is what "no AI"
/// means: `GET /server` reports `ai.drafts false`, the draft route answers 503 `ai_disabled`, and
/// not one `ai_usage` row is ever written.
#[derive(Clone, Debug)]
pub struct AiConfig {
    pub provider: AiProviderKind,
    /// The FULL URL of the completion endpoint, no trailing slash: Anthropic's messages endpoint,
    /// or for `openai-compatible` the chat-completions URL of the host (Ollama's is
    /// `http://host:11434/v1/chat/completions`). A full URL rather than a base, because the two
    /// providers carry their path differently and deriving one is how a deployment ends up
    /// posting to `/v1/v1/chat/completions` and reading a 404 as "the model is down".
    pub endpoint: String,
    pub api_key: Option<String>,
    pub model: String,
    /// Per provider call, 1 s to [`MAX_AI_TIMEOUT`], [`DEFAULT_AI_TIMEOUT`] when unset. The AI
    /// routes' deadlines are derived from it (`crate::deadline_for`), always above it: were the
    /// outer timeout layer to fire first, a hung provider would become a 408 with no reason and --
    /// worse -- no settled ledger row, because the handler was dropped. The UI proxy reads the
    /// same variable and derives its own, longer, deadline for the same routes (#379).
    pub timeout: Duration,
    /// `TALDRO_AI_EXTRA_BODY`: a JSON object merged into every request body, `openai-compatible`
    /// only. What it is for: `{"chat_template_kwargs":{"enable_thinking":false}}`, the switch
    /// llama.cpp and vLLM read to turn a Qwen-style model's thinking off per request (#379). It
    /// may not name a member taldro writes itself ([`AI_BODY_RESERVED`]).
    pub extra_body: Option<serde_json::Map<String, serde_json::Value>>,
    /// `TALDRO_AI_RESPONSE_FORMAT` (`json_object` or `json_schema`), `openai-compatible` only.
    pub response_format: AiResponseFormat,
    /// `TALDRO_AI_IMAGE_MAX_EDGE`: the longest edge, in pixels, of the photograph a draft or a find
    /// sends. A larger one is oriented, shrunk and re-encoded as JPEG first; one at or under it goes
    /// as uploaded. `None` (`off`) sends every upload as it is. Defaults to
    /// [`DEFAULT_AI_IMAGE_MAX_EDGE`] for `openai-compatible` -- a local model's time per photograph
    /// grows with its pixels -- and to `None` for Anthropic, whose API scales a photograph itself.
    pub image_max_edge: Option<u32>,
    pub generic: bool,
    /// Whether an editor's ask may propose changes (`TALDRO_AI_ACTIONS`, #460). On by default for
    /// Anthropic's own model, which the evaluation set measured; off by default on a generic
    /// model, which nobody has measured, unless the operator turns it on.
    pub actions: bool,
    pub drafts_per_min: u32,
    /// Per user, in memory, per replica, on `POST /inventories/{inv}/ai/ask`. Its own counter and
    /// not the drafts', so a chat window cannot lock the camera button.
    pub asks_per_min: u32,
    /// `TALDRO_AI_ACTIONS_PER_MIN`: confirms, cancels and undos per user per minute, in memory, per
    /// replica. Defaults to [`crate::ai::actions::ACTIONS_PER_MIN`]; a knob only so the fuzz stack
    /// (compose.test.yml) can raise it -- no deployment sets it.
    pub actions_per_min: u32,
    pub access: AiAccess,
    pub taste_actions: u32,
    pub taste_daily_cap: u32,
    pub price_input: Option<Price>,
    pub price_output: Option<Price>,
}

impl AiConfig {
    /// The longest one provider call with the client's own deadline can take: `TALDRO_AI_TIMEOUT`
    /// on Anthropic, twice it on `openai-compatible`, whose first call after idle is retried once
    /// (`ai::openai`). The draft, ask and find routes' deadlines are derived from this and not from
    /// the timeout alone, so the retry is never cut off by the outer layer.
    pub fn provider_budget(&self) -> Duration {
        match self.provider {
            AiProviderKind::Anthropic => self.timeout,
            AiProviderKind::OpenAiCompatible => self.timeout * 2,
        }
    }

    /// AI as the tests run it. The endpoint is one nothing dials: every test that uses this hands
    /// the state a `FakeProvider` (`App::with_ai`), and the tests that speak HTTP build their own
    /// provider against a server they started themselves.
    pub fn for_tests() -> AiConfig {
        AiConfig {
            provider: AiProviderKind::OpenAiCompatible,
            endpoint: "http://ai.invalid/v1/chat/completions".to_owned(),
            api_key: None,
            model: "fake-vision".to_owned(),
            timeout: DEFAULT_AI_TIMEOUT,
            extra_body: None,
            response_format: AiResponseFormat::JsonObject,
            image_max_edge: Some(DEFAULT_AI_IMAGE_MAX_EDGE),
            generic: true,
            // A generic model, so off, as `ai_config` would default it.
            actions: false,
            drafts_per_min: 20,
            asks_per_min: 10,
            actions_per_min: crate::ai::actions::ACTIONS_PER_MIN,
            access: AiAccess::All,
            taste_actions: 25,
            taste_daily_cap: 500,
            price_input: None,
            price_output: None,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Config {
    pub database_url: String,
    pub bind: SocketAddr,
    /// Where `/metrics` is served on a listener of its own (`TALDRO_METRICS_BIND`, default
    /// `0.0.0.0:9090`; `off` for none). A port the ingress does not route, so the metrics never
    /// reach the public host (security audit M2).
    pub metrics_bind: Option<SocketAddr>,
    pub db_max_connections: u32,
    pub max_image_bytes: usize,
    pub trash_retention_days: u32,
    /// At most this many items in one imported archive, or no limit at all.
    ///
    /// [`DEFAULT_IMPORT_ITEM_LIMIT`] unless `TALDRO_IMPORT_ITEM_LIMIT` says otherwise. Read by
    /// `inventories::import::plan::check_items` before an import orders anything and before it
    /// opens a transaction. It bounds one request's work; the demo's item cap is separate.
    pub import_item_limit: Option<u32>,
    /// How many inventories one account may own, or no limit at all. [`DEFAULT_INVENTORY_LIMIT`]
    /// unless `TALDRO_INVENTORY_LIMIT` says otherwise; `0` turns it off. Checked by
    /// `POST /inventories` and by an import, the two ways an account comes to own one: without
    /// it an import a minute of 25 000 items each was an unbounded number of rows per account
    /// (security review 2026-12-25).
    pub inventory_limit: Option<u32>,
    /// How long an import's upload may take ([`crate::inventories::import::UPLOAD_DEADLINE`]).
    /// Not an environment variable: a field so a test can make it short.
    pub import_upload_deadline: std::time::Duration,
    /// The proxies whose `X-Forwarded-For` this server believes (`TALDRO_TRUSTED_PROXIES`, a
    /// comma-separated list of CIDRs; empty by default). With none, every per-address limit keys
    /// on the connection's own peer and the header is ignored: before 2026-12-25 the header was
    /// believed from anybody, and a self-hosted API published on its own port let a client
    /// name any address it liked and walk past the login, signup and reset limits. See
    /// `mail::limit::ClientIp` for how the chain is read.
    pub trusted_proxies: Vec<ipnet::IpNet>,
    /// Whether this server computes and uses text embeddings. `false` leaves ask and search
    /// working on word matches alone -- a narrower retrieval, not a missing feature.
    ///
    /// Top level rather than inside [`AiConfig`], deliberately: embeddings need no provider, no
    /// key and no network, so `GET /inventories/{inv}/search` searches by meaning on a server
    /// that has no AI configured at all.
    pub embeddings: bool,
    /// Where the embedding model's `model.safetensors` and `tokenizer.json` live. A path rather
    /// than a baked-in constant so a developer can point at `api/models/...` and the image can
    /// put it where a read-only root filesystem allows.
    pub embeddings_dir: std::path::PathBuf,
    /// Threads untouched for this many days are swept by the hourly job. `0` keeps them for ever,
    /// the same convention `trash_retention_days` uses.
    pub ai_thread_retention_days: u32,
    /// Warranty and maintenance reminders (`reminders`), or `None` when
    /// `TALDRO_REMINDER_CHANNELS=off`: no loop runs and no channel is offered.
    pub reminders: Option<ReminderConfig>,
    pub docs: bool,
    pub log_format: LogFormat,
    /// How long a request may take before the timeout layer answers 408. Not configurable: it is
    /// a backstop against a handler that never returns, not a knob per deployment.
    pub request_timeout: Duration,
    /// How long a request waits for its share of the memory budget before answering 503. Not
    /// configurable: `capacity::BLOCKING_WAIT` in every real process; a field only so a test can
    /// see the 503 without waiting for it.
    pub blocking_wait: Duration,
    /// `SET LOCAL lock_timeout` wherever an inventory lock is taken. Not configurable.
    pub lock_timeout: Duration,
    /// `statement_timeout` on every pooled connection. Not configurable.
    pub statement_timeout: Duration,
    /// How long a handler waits for a pooled connection before answering 503. Not configurable:
    /// [`crate::db::ACQUIRE_TIMEOUT`] in every real process; a field only so a test can choose
    /// whether it means to meet that 503 or must never meet it.
    pub acquire_timeout: Duration,
    /// Mounts the routes that exist only to drive a layer from a test, such as `/__slow`. Never
    /// true outside the test configuration.
    pub test_routes: bool,
    /// Who may create an account. Reported by `GET /server` so the clients can hide "Register".
    pub registration: Registration,
    /// `TALDRO_BLOCK_DISPOSABLE_EMAIL`, default `true`: an OPEN server refuses a registration at a
    /// disposable email domain (`auth::disposable`) with 403 `email_disposable`. An invite-only
    /// server never consults the list, so this changes nothing there.
    pub block_disposable_email: bool,
    /// `TALDRO_SIGNUP_DAILY_CAP`: how many self-service accounts -- a registration without an
    /// invite code that gets a `Home` of its own -- an OPEN server takes per Europe/Berlin day,
    /// counted in `signup_days`. Unset or `0` is no cap. Invite redemptions and the first account
    /// of an empty instance are neither counted nor refused.
    pub signup_daily_cap: Option<u32>,
    /// `TALDRO_SIGNUP_IP_LIMIT`, `10/1h` by default: registrations per client network on an OPEN
    /// server, mail or no mail. An invite-only server keeps only the mail limit it always had.
    pub signup_ip_limit: IpLimit,
    /// `TALDRO_PUBLIC_UI_URL` (#140): the origin a printed label's QR points at, and the base of
    /// every link in every mail. Absent means labels carry the bare tag, which still scans in the
    /// apps and opens nothing in a phone's camera; it is *required* whenever [`Config::mail`] is
    /// `Some`, because a link nobody can follow is not a link.
    pub public_ui_url: Option<String>,
    /// `TALDRO_PUBLIC_API_URL`: this API's own public address. Print agents must reach the API
    /// directly -- the web UI's proxy replaces every bearer with the session's -- and the Printers
    /// page puts this into the pairing command. Optional; null in the pairing answer when unset.
    pub public_api_url: Option<String>,
    /// Where this instance's privacy policy and help live (`TALDRO_PRIVACY_URL`,
    /// `TALDRO_PRIVACY_AI_URL`, `TALDRO_SUPPORT_EMAIL`), for the clients' links. All absent by
    /// default: a self-hosted server is not taldro.com, and taldro.com's policy does not speak for
    /// it. The Helm chart sets the hosted values.
    pub legal: LegalConfig,
    /// [`PRINT_RECHECK`] in every real process; a field so a test can make it long enough to prove
    /// that the wake, not the re-check, answered.
    pub print_recheck: Duration,
    /// `Some` exactly when `TALDRO_SMTP_HOST` is set. See [`MailConfig`].
    pub mail: Option<MailConfig>,
    /// `Some` exactly when `TALDRO_AI_PROVIDER` is set. See [`AiConfig`].
    pub ai: Option<AiConfig>,
    /// The most items one inventory may hold: `Some(`[`crate::demo::DEMO_ITEMS`]`)` on a demo
    /// instance (demo spec D9), `None` -- no limit -- everywhere else. Not configurable; a field
    /// only so a test can meet the cap without writing sixty rows.
    pub item_limit: Option<u32>,
    /// `TALDRO_MAILBOX_HMAC_KEY` (base64, at least 32 bytes): the key of the mailbox hashes a
    /// removal keeps (`inventories::mailbox`). Unset, the database's own key is used.
    pub mailbox_hmac_key: Option<SecretBytes>,
    /// `TALDRO_DEMO=on`: this is a demo instance (demo spec D2). `None` off demo, which is every
    /// real deployment and `for_tests()`. See [`DemoConfig`] and `demo_config`.
    pub demo: Option<DemoConfig>,
    /// Scheduled backups (`TALDRO_BACKUP_DIR`), off when `None`. See [`BackupConfig`].
    pub backup: Option<BackupConfig>,
}

/// The scheduled backup job (`crate::backup`), on when `TALDRO_BACKUP_DIR` is set.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BackupConfig {
    /// A writable directory, normally a mounted volume. Each run is a subdirectory of it.
    pub dir: std::path::PathBuf,
    /// `TALDRO_BACKUP_INTERVAL`, default 24 h, at least [`MIN_BACKUP_INTERVAL`].
    pub interval: Duration,
    /// `TALDRO_BACKUP_KEEP`, default 7, at least 1: complete backups kept after a successful run.
    pub keep: u32,
    /// Free space a run must leave on the backup disk beyond the size of the last run, or it does
    /// not start: the default volume shares its disk with the database. [`MIN_BACKUP_FREE_BYTES`];
    /// not a variable of its own -- a field so a test can ask for the impossible.
    pub min_free_bytes: u64,
}

/// 256 MiB: what a run leaves free on the backup disk, on top of the last run's size.
pub const MIN_BACKUP_FREE_BYTES: u64 = 256 * 1024 * 1024;

/// Shorter than a minute is a loop, not a schedule: every pod ticks once a minute.
pub const MIN_BACKUP_INTERVAL: Duration = Duration::from_secs(60);

/// The backup block. Empty `TALDRO_BACKUP_DIR` is "off", which is how compose passes an unset one.
fn backup_config(
    get: &impl Fn(&str) -> Option<String>,
) -> Result<Option<BackupConfig>, ConfigError> {
    let Some(dir) = get("TALDRO_BACKUP_DIR").filter(|v| !v.trim().is_empty()) else {
        return Ok(None);
    };
    let interval = match get("TALDRO_BACKUP_INTERVAL") {
        None => Duration::from_secs(24 * 3600),
        Some(raw) => {
            parse_duration(&raw).map_err(|e| ConfigError::Invalid("TALDRO_BACKUP_INTERVAL", e))?
        }
    };
    if interval < MIN_BACKUP_INTERVAL {
        return Err(ConfigError::Invalid(
            "TALDRO_BACKUP_INTERVAL",
            "must be at least 1m".to_owned(),
        ));
    }
    let keep = parse(get, "TALDRO_BACKUP_KEEP", 7u32)?;
    if keep == 0 {
        return Err(ConfigError::Invalid(
            "TALDRO_BACKUP_KEEP",
            "must be at least 1".to_owned(),
        ));
    }
    Ok(Some(BackupConfig {
        dir: std::path::PathBuf::from(dir.trim()),
        interval,
        keep,
        min_free_bytes: MIN_BACKUP_FREE_BYTES,
    }))
}

/// The start limits of a demo instance (demo spec D8), read only with `TALDRO_DEMO=on`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DemoConfig {
    /// TALDRO_DEMO_STARTS_PER_HOUR, default 5: starts per network key per rolling hour.
    pub starts_per_hour: u32,
    /// TALDRO_DEMO_STARTS_PER_DAY, default 200: starts per Europe/Berlin day.
    pub starts_per_day: u32,
    /// TALDRO_DEMO_LIVE_GUESTS, default 25: guests alive at once.
    pub live_guests: u32,
}

/// Key material whose `Debug` never prints it: `Config` is logged at boot.
#[derive(Clone)]
pub struct SecretBytes(pub Vec<u8>);

impl std::fmt::Debug for SecretBytes {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("SecretBytes(redacted)")
    }
}

/// `TALDRO_MAILBOX_HMAC_KEY`: unset or empty is `None`; anything else must be base64 of at least
/// 32 bytes, or the server refuses to start.
fn mailbox_hmac_key(
    get: &impl Fn(&str) -> Option<String>,
) -> Result<Option<SecretBytes>, ConfigError> {
    use base64::Engine as _;
    const KEY: &str = "TALDRO_MAILBOX_HMAC_KEY";
    let Some(raw) = get(KEY).filter(|v| !v.trim().is_empty()) else {
        return Ok(None);
    };
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(raw.trim())
        .map_err(|_| ConfigError::Invalid(KEY, "must be base64".to_owned()))?;
    if bytes.len() < 32 {
        return Err(ConfigError::Invalid(
            KEY,
            "must be at least 32 bytes".to_owned(),
        ));
    }
    Ok(Some(SecretBytes(bytes)))
}

/// The backstop against a handler that never returns: the timeout layer answers 408 after it.
pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

/// `TALDRO_AI_TIMEOUT` when unset: a hosted model answers in a few seconds, and 25 s keeps the
/// draft and ask routes inside the plain [`REQUEST_TIMEOUT`].
pub const DEFAULT_AI_TIMEOUT: Duration = Duration::from_secs(25);

/// What a receipt's provider call gets over `TALDRO_AI_TIMEOUT` (#377): a whole document is read,
/// up to forty lines of it, not one photograph. 60 s at the default 25 s. Derived rather than a
/// variable of its own, so a self-hoster's slow model moves the receipt route with the others.
pub const RECEIPT_EXTRA: Duration = Duration::from_secs(35);

/// The provider timeout of one receipt call.
pub fn receipt_timeout(ai_timeout: Duration) -> Duration {
    ai_timeout + RECEIPT_EXTRA
}

/// The longest `TALDRO_AI_TIMEOUT` accepted. A model on one consumer card with part of it
/// offloaded to the processor takes a minute or two per photograph (2026-09-28); past five
/// minutes nobody is still holding the phone, and the UI proxy's AI deadline stays well inside
/// the 620 s an ingress in front of it allows.
pub const MAX_AI_TIMEOUT: Duration = Duration::from_secs(300);

/// `TALDRO_AI_IMAGE_MAX_EDGE` when unset on `openai-compatible`: what the measured local vision
/// models see well, at a fraction of the image tokens of a phone's 4000-pixel original.
pub const DEFAULT_AI_IMAGE_MAX_EDGE: u32 = 1280;
/// The range `TALDRO_AI_IMAGE_MAX_EDGE` accepts. Under 256 nothing is legible; over 4096 is no
/// shrinking at all for any phone photograph, which is what `off` says plainly.
pub const AI_IMAGE_MAX_EDGE_RANGE: std::ops::RangeInclusive<u32> = 256..=4096;

/// The request-body members the `openai-compatible` provider writes itself, which
/// `TALDRO_AI_EXTRA_BODY` may therefore not name: overriding one would silently change the
/// contract with the model (the schema rides in `messages`, the JSON mode in `response_format`).
pub const AI_BODY_RESERVED: [&str; 4] = ["model", "max_tokens", "response_format", "messages"];

/// How often a waiting `GET /agent/jobs/next` looks for a job by itself, beside the in-process
/// wake (label printers plan, decided question 4): the latency a second replica would add.
pub const PRINT_RECHECK: Duration = Duration::from_secs(2);

/// How long a writer waits for an inventory's lock before giving up with 503. Every handler that
/// takes one holds it for the few statements of one write -- images are decoded before the lock --
/// so a wait of seconds is already a pile-up, not a queue.
pub const LOCK_TIMEOUT: Duration = Duration::from_secs(5);

/// How long any one statement may run, lock waits included. Well under [`REQUEST_TIMEOUT`],
/// because that timeout drops the handler but not its query: Postgres goes on waiting on a lock
/// for a client that has left, and the pooled connection is unusable until it stops. This is what
/// makes it stop. A home inventory's longest statement, a purge cascade, runs in milliseconds.
pub const STATEMENT_TIMEOUT: Duration = Duration::from_secs(10);

/// Upper bound on `TALDRO_TRASH_RETENTION_DAYS`, a century.
///
/// The bound is what Postgres can subtract from `now()`, not what fits in the `i32`
/// `trash::purge_older_than` casts to: `now() - make_interval(days => 2147483647)` is `ERROR:
/// timestamp out of range`, so every value from roughly 2.4 million days upwards makes the hourly
/// sweep fail rather than delete anything. Values that large are configuration mistakes either
/// way, and rejecting them at startup is the only place that can still be loud about it.
pub const MAX_TRASH_RETENTION_DAYS: u32 = 36_500;

/// Reminders (spec 2026-12-25-reminders): which delivery channels this server offers, how often the
/// run looks for something due, and the UTC hour before which it sends nothing.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ReminderConfig {
    pub email: bool,
    pub ntfy: bool,
    pub webhook: bool,
    /// `TALDRO_REMINDER_INTERVAL`, default `1h`.
    pub interval: Duration,
    /// `TALDRO_REMINDER_HOUR`, 0..=23, default 7.
    pub hour: u8,
    /// `TALDRO_REMINDER_ALLOW_PRIVATE=on`: ntfy and webhook requests may go to loopback, private
    /// and link-local addresses (a LAN ntfy). Off by default: the URLs are the users', and the
    /// server's own network is not theirs to reach.
    pub allow_private: bool,
}

/// `TALDRO_REMINDER_CHANNELS`: a comma list of `email`, `ntfy`, `webhook` (default all three), or
/// `off`. An unknown name is a startup error rather than a channel silently missing.
fn reminder_config(
    get: &impl Fn(&str) -> Option<String>,
) -> Result<Option<ReminderConfig>, ConfigError> {
    let raw = get("TALDRO_REMINDER_CHANNELS").unwrap_or_else(|| "email,ntfy,webhook".to_owned());
    let raw = raw.trim();
    if raw.eq_ignore_ascii_case("off") || raw.is_empty() {
        return Ok(None);
    }
    let (mut email, mut ntfy, mut webhook) = (false, false, false);
    for name in raw.split(',').map(str::trim).filter(|n| !n.is_empty()) {
        match name {
            "email" => email = true,
            "ntfy" => ntfy = true,
            "webhook" => webhook = true,
            other => {
                return Err(ConfigError::Invalid(
                    "TALDRO_REMINDER_CHANNELS",
                    format!("unknown channel {other:?}; use email, ntfy, webhook or off"),
                ));
            }
        }
    }
    let interval = match get("TALDRO_REMINDER_INTERVAL") {
        None => Duration::from_secs(3600),
        Some(raw) => {
            parse_duration(&raw).map_err(|e| ConfigError::Invalid("TALDRO_REMINDER_INTERVAL", e))?
        }
    };
    if interval.is_zero() {
        return Err(ConfigError::Invalid(
            "TALDRO_REMINDER_INTERVAL",
            "must be at least 1s".to_owned(),
        ));
    }
    let hour: u8 = parse(get, "TALDRO_REMINDER_HOUR", 7u8)?;
    if hour > 23 {
        return Err(ConfigError::Invalid(
            "TALDRO_REMINDER_HOUR",
            format!("expected 0 to 23, got {hour}"),
        ));
    }
    let allow_private = match get("TALDRO_REMINDER_ALLOW_PRIVATE")
        .as_deref()
        .map(str::trim)
    {
        None | Some("off") | Some("") => false,
        Some("on") => true,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_REMINDER_ALLOW_PRIVATE",
                format!("expected `on` or `off`, got `{other}`"),
            ));
        }
    };
    Ok(Some(ReminderConfig {
        email,
        ntfy,
        webhook,
        interval,
        hour,
        allow_private,
    }))
}

/// `<integer><unit>`: `45s`, `15m`, `24h`, `7d`. Whole numbers, one unit, nothing else.
///
/// Its own parser rather than a crate: those four units are every unit the design's configuration
/// table uses, the values are read once at startup, and a hand-written parser is what lets the
/// error name the units this API actually takes instead of a general grammar's.
pub fn parse_duration(raw: &str) -> Result<Duration, String> {
    let raw = raw.trim();
    let split = raw
        .find(|c: char| !c.is_ascii_digit())
        .ok_or_else(|| format!("expected a number with a unit (s, m, h, d), got {raw:?}"))?;
    let (digits, unit) = raw.split_at(split);
    let n: u64 = digits
        .parse()
        .map_err(|_| format!("expected a number before the unit, got {raw:?}"))?;
    let per_unit = match unit {
        "s" => 1,
        "m" => 60,
        "h" => 3600,
        "d" => 86_400,
        other => return Err(format!("unknown unit {other:?}; use s, m, h or d")),
    };
    n.checked_mul(per_unit)
        .map(Duration::from_secs)
        .ok_or_else(|| format!("{raw:?} is too long to represent"))
}

/// `n/duration`: `10/1h`. Both halves have to be at least one.
pub fn parse_ip_limit(raw: &str) -> Result<IpLimit, String> {
    let (count, window) = raw
        .trim()
        .split_once('/')
        .ok_or_else(|| format!("expected n/duration such as 10/1h, got {raw:?}"))?;
    let count: u32 = count
        .trim()
        .parse()
        .map_err(|_| format!("expected a count before the slash, got {raw:?}"))?;
    if count == 0 {
        // Zero would refuse the first attempt with a `Retry-After` of the whole window, which is
        // not "no limit" and not a setting anyone means. Switching mail off is how mail is off.
        return Err("the count must be at least 1".to_owned());
    }
    let window = parse_duration(window)?;
    if window.is_zero() {
        return Err("the window must be longer than zero".to_owned());
    }
    Ok(IpLimit { count, window })
}

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{0} is invalid: {1}")]
    Invalid(&'static str, String),
}

/// One environment value parsed into `T`, or the default when it is unset. Module-level rather
/// than nested in `from_lookup`, because `mail_config` below needs it too.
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

/// An origin a person or a program will be sent to: trimmed, without a trailing slash (so
/// `{base}/verify` never becomes `//verify`), http or https, and absent when empty.
fn public_url(
    get: &impl Fn(&str) -> Option<String>,
    name: &'static str,
) -> Result<Option<String>, ConfigError> {
    match get(name).map(|v| v.trim().trim_end_matches('/').to_owned()) {
        None => Ok(None),
        Some(v) if v.is_empty() => Ok(None),
        Some(v) if v.starts_with("http://") || v.starts_with("https://") => Ok(Some(v)),
        Some(v) => Err(ConfigError::Invalid(
            name,
            format!("expected an http(s) URL, got {v}"),
        )),
    }
}

/// The operator's own privacy policy and help address, which the clients link instead of
/// taldro.com's. See [`Config::legal`].
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct LegalConfig {
    /// `TALDRO_PRIVACY_URL`: this instance's privacy policy, an http(s) URL.
    pub privacy_url: Option<String>,
    /// `TALDRO_PRIVACY_AI_URL`: the part of it about the AI provider. Falls back to
    /// `privacy_url`, so an operator with one page sets one variable.
    pub ai_privacy_url: Option<String>,
    /// `TALDRO_SUPPORT_EMAIL`: where "Help & feedback" mails go. Absent, the clients mail the
    /// taldro project, which is who can fix the software.
    pub support_email: Option<String>,
}

fn legal_config(get: &impl Fn(&str) -> Option<String>) -> Result<LegalConfig, ConfigError> {
    let privacy_url = public_url(get, "TALDRO_PRIVACY_URL")?;
    let ai_privacy_url = public_url(get, "TALDRO_PRIVACY_AI_URL")?.or_else(|| privacy_url.clone());
    let support_email = match get("TALDRO_SUPPORT_EMAIL").map(|v| v.trim().to_owned()) {
        None => None,
        Some(v) if v.is_empty() => None,
        // It becomes `mailto:{v}?subject=…` in two clients: one address, nothing that could end
        // the address or start a header early.
        Some(v)
            if v.matches('@').count() == 1
                && !v.starts_with('@')
                && !v.ends_with('@')
                && !v
                    .chars()
                    .any(|c| c.is_whitespace() || "?&#<>:/,;\"\\".contains(c)) =>
        {
            Some(v)
        }
        Some(v) => {
            return Err(ConfigError::Invalid(
                "TALDRO_SUPPORT_EMAIL",
                format!("expected one email address, got {v}"),
            ));
        }
    };
    Ok(LegalConfig {
        privacy_url,
        ai_privacy_url,
        support_email,
    })
}

/// The `TALDRO_SMTP_*` and `TALDRO_MAIL_*` block. Every value is parsed whether or not the host is
/// set -- the design says the API refuses to start on a malformed value, and a value nobody reads
/// today is read the day the host is set -- but the two that have no default are only required
/// once there is a host to send through.
///
/// `public_ui_url` arrives already trimmed and scheme-checked from `from_lookup`: it is one
/// setting with two readers (a printed label's QR, and these links), so it is read and validated
/// in one place and copied here.
fn mail_config(
    get: &impl Fn(&str) -> Option<String>,
    public_ui_url: Option<&str>,
) -> Result<Option<MailConfig>, ConfigError> {
    fn duration(
        get: &impl Fn(&str) -> Option<String>,
        key: &'static str,
        default: &str,
        min_one_second: bool,
    ) -> Result<Duration, ConfigError> {
        let raw = get(key).unwrap_or_else(|| default.to_owned());
        let d = parse_duration(&raw).map_err(|e| ConfigError::Invalid(key, e))?;
        if min_one_second && d.is_zero() {
            return Err(ConfigError::Invalid(key, "must be at least 1s".to_owned()));
        }
        Ok(d)
    }
    let non_empty = |key: &str| {
        get(key)
            .map(|v| v.trim().to_owned())
            .filter(|v| !v.is_empty())
    };

    let smtp_port: u16 = parse(get, "TALDRO_SMTP_PORT", 587)?;
    if smtp_port == 0 {
        return Err(ConfigError::Invalid(
            "TALDRO_SMTP_PORT",
            "must be 1 to 65535".to_owned(),
        ));
    }
    let smtp_tls = match get("TALDRO_SMTP_TLS").as_deref().map(str::trim) {
        None | Some("starttls") => SmtpTls::StartTls,
        Some("tls") => SmtpTls::Tls,
        Some("none") => SmtpTls::None,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_TLS",
                format!("expected starttls, tls or none, got {other}"),
            ));
        }
    };
    let smtp_credentials = match (
        non_empty("TALDRO_SMTP_USER"),
        non_empty("TALDRO_SMTP_PASSWORD"),
    ) {
        (Some(user), Some(password)) => Some((user, password)),
        (None, None) => None,
        // A user with no password is a relay that refuses the connection at the first send rather
        // than at boot, which is the wrong place to find out.
        _ => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_USER",
                "TALDRO_SMTP_USER and TALDRO_SMTP_PASSWORD must be set together".to_owned(),
            ));
        }
    };
    let verify_ttl = duration(get, "TALDRO_MAIL_VERIFY_TTL", "24h", true)?;
    let reset_ttl = duration(get, "TALDRO_MAIL_RESET_TTL", "1h", true)?;
    let resend_cooldown = duration(get, "TALDRO_MAIL_RESEND_COOLDOWN", "60s", false)?;
    let ip_limit = match get("TALDRO_MAIL_IP_LIMIT") {
        None => IpLimit::DEFAULT,
        Some(raw) => {
            parse_ip_limit(&raw).map_err(|e| ConfigError::Invalid("TALDRO_MAIL_IP_LIMIT", e))?
        }
    };
    // Parsed on the way in, whether or not a host makes it matter: `lettre` is what will read it,
    // so it is parsed by the same code that will put it on an envelope.
    if let Some(from) = non_empty("TALDRO_SMTP_FROM") {
        from.parse::<lettre::message::Mailbox>().map_err(|e| {
            ConfigError::Invalid("TALDRO_SMTP_FROM", format!("expected `Name <addr>`: {e}"))
        })?;
    }

    let Some(smtp_host) = non_empty("TALDRO_SMTP_HOST") else {
        return Ok(None);
    };
    let from = non_empty("TALDRO_SMTP_FROM").ok_or(ConfigError::Missing("TALDRO_SMTP_FROM"))?;
    // A relay with no base URL would send mail whose every link points nowhere; refusing to start
    // is the only place that can still be loud about it.
    let public_ui_url = public_ui_url
        .map(str::to_owned)
        .ok_or(ConfigError::Missing("TALDRO_PUBLIC_UI_URL"))?;
    Ok(Some(MailConfig {
        smtp_host,
        smtp_port,
        smtp_tls,
        smtp_credentials,
        from,
        public_ui_url,
        verify_ttl,
        reset_ttl,
        resend_cooldown,
        ip_limit,
    }))
}

/// The `TALDRO_AI_*` block. Every value is parsed whether or not a provider is set -- the same
/// rule the mail block follows, and for the same reason: a malformed value nobody reads today is
/// read the day somebody sets a provider, and by then the person who mistyped it has gone.
fn ai_config(get: &impl Fn(&str) -> Option<String>) -> Result<Option<AiConfig>, ConfigError> {
    let non_empty = |key: &str| {
        get(key)
            .map(|v| v.trim().to_owned())
            .filter(|v| !v.is_empty())
    };
    let positive = |key: &'static str, default: u32| -> Result<u32, ConfigError> {
        let n: u32 = parse(get, key, default)?;
        if n == 0 {
            return Err(ConfigError::Invalid(key, "must be at least 1".to_owned()));
        }
        Ok(n)
    };

    // Retired (#186). A variable silently ignored would be a trap in a codebase whose
    // configuration story is "refuse to start on anything you do not understand"; blank grants
    // nothing, so blank passes.
    if non_empty("TALDRO_AI_UNLIMITED_EMAILS").is_some() {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_UNLIMITED_EMAILS",
            "was removed: there are no per-account exemptions -- unset it, and set TALDRO_AI_ACCESS=all for AI without a cap".to_owned(),
        ));
    }

    let timeout = match get("TALDRO_AI_TIMEOUT") {
        None => DEFAULT_AI_TIMEOUT,
        Some(raw) => {
            let d =
                parse_duration(&raw).map_err(|e| ConfigError::Invalid("TALDRO_AI_TIMEOUT", e))?;
            if d.is_zero() || d > MAX_AI_TIMEOUT {
                return Err(ConfigError::Invalid(
                    "TALDRO_AI_TIMEOUT",
                    format!("must be 1s to {}s, got {raw}", MAX_AI_TIMEOUT.as_secs()),
                ));
            }
            d
        }
    };
    let extra_body = match non_empty("TALDRO_AI_EXTRA_BODY") {
        None => None,
        Some(raw) => Some(
            parse_extra_body(&raw).map_err(|e| ConfigError::Invalid("TALDRO_AI_EXTRA_BODY", e))?,
        ),
    };
    let response_format_set = match non_empty("TALDRO_AI_RESPONSE_FORMAT").as_deref() {
        None => None,
        Some("json_object") => Some(AiResponseFormat::JsonObject),
        Some("json_schema") => Some(AiResponseFormat::JsonSchema),
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_RESPONSE_FORMAT",
                format!("expected json_object or json_schema, got {other}"),
            ));
        }
    };
    // `Some(None)` is an explicit `off`; `None` is unset, which the provider decides below.
    let image_max_edge_set: Option<Option<u32>> = match non_empty("TALDRO_AI_IMAGE_MAX_EDGE") {
        None => None,
        Some(raw) if raw == "off" => Some(None),
        Some(raw) => match raw.parse::<u32>() {
            Ok(n) if AI_IMAGE_MAX_EDGE_RANGE.contains(&n) => Some(Some(n)),
            _ => {
                return Err(ConfigError::Invalid(
                    "TALDRO_AI_IMAGE_MAX_EDGE",
                    format!(
                        "expected off or pixels from {} to {}, got {raw}",
                        AI_IMAGE_MAX_EDGE_RANGE.start(),
                        AI_IMAGE_MAX_EDGE_RANGE.end()
                    ),
                ));
            }
        },
    };
    let drafts_per_min = positive("TALDRO_AI_DRAFTS_PER_MIN", 20)?;
    let asks_per_min = positive("TALDRO_AI_ASKS_PER_MIN", 10)?;
    let actions_per_min = positive(
        "TALDRO_AI_ACTIONS_PER_MIN",
        crate::ai::actions::ACTIONS_PER_MIN,
    )?;
    let taste_actions = positive("TALDRO_AI_TASTE_ACTIONS", 25)?;
    let taste_daily_cap = positive("TALDRO_AI_TASTE_DAILY_CAP", 500)?;
    let access = match get("TALDRO_AI_ACCESS").as_deref().map(str::trim) {
        None | Some("all") => AiAccess::All,
        Some("taste") => AiAccess::Taste,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_ACCESS",
                format!("expected all or taste, got {other}"),
            ));
        }
    };
    let price = |key: &'static str| -> Result<Option<Price>, ConfigError> {
        match non_empty(key) {
            None => Ok(None),
            Some(raw) => parse_price(&raw)
                .map(Some)
                .map_err(|e| ConfigError::Invalid(key, e)),
        }
    };
    let price_input = price("TALDRO_AI_PRICE_INPUT_PER_MTOK")?;
    let price_output = price("TALDRO_AI_PRICE_OUTPUT_PER_MTOK")?;
    // Half a price list is worse than none: the ledger would carry a cost wrong by exactly the
    // half nobody configured, and nothing downstream could tell it from a real one.
    if price_input.is_some() != price_output.is_some() {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_PRICE_INPUT_PER_MTOK",
            "TALDRO_AI_PRICE_INPUT_PER_MTOK and TALDRO_AI_PRICE_OUTPUT_PER_MTOK must be set together"
                .to_owned(),
        ));
    }
    let endpoint = match non_empty("TALDRO_AI_ENDPOINT") {
        None => None,
        Some(v) if v.starts_with("http://") || v.starts_with("https://") => {
            Some(v.trim_end_matches('/').to_owned())
        }
        Some(v) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_ENDPOINT",
                format!("expected an http(s) URL of the completion endpoint, got {v}"),
            ));
        }
    };
    let generic_set: Option<bool> = match non_empty("TALDRO_AI_GENERIC") {
        None => None,
        Some(raw) => Some(raw.parse().map_err(|_| {
            ConfigError::Invalid(
                "TALDRO_AI_GENERIC",
                format!("expected true or false, got {raw}"),
            )
        })?),
    };

    // Read before the provider, like every other value here, so a mistyped switch refuses to
    // start whether or not a provider is set.
    let actions_set: Option<bool> = match non_empty("TALDRO_AI_ACTIONS").as_deref() {
        None => None,
        Some("on") => Some(true),
        Some("off") => Some(false),
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_ACTIONS",
                format!("must be on or off, got {other}"),
            ));
        }
    };

    let provider = match get("TALDRO_AI_PROVIDER").as_deref().map(str::trim) {
        None | Some("") => return Ok(None),
        Some("anthropic") => AiProviderKind::Anthropic,
        Some("openai-compatible") => AiProviderKind::OpenAiCompatible,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_AI_PROVIDER",
                format!("expected anthropic or openai-compatible, got {other}"),
            ));
        }
    };
    let api_key = non_empty("TALDRO_AI_API_KEY");
    // The Messages API refuses a member it does not know with a 400 on every draft; the variable
    // exists for the local hosts, so on Anthropic it is a mistake to say out loud at boot.
    if provider == AiProviderKind::Anthropic && extra_body.is_some() {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_EXTRA_BODY",
            "is for TALDRO_AI_PROVIDER=openai-compatible only".to_owned(),
        ));
    }
    // The Messages API has no `response_format`; the schema is always a tool there.
    if provider == AiProviderKind::Anthropic && response_format_set.is_some() {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_RESPONSE_FORMAT",
            "is for TALDRO_AI_PROVIDER=openai-compatible only".to_owned(),
        ));
    }
    let response_format = response_format_set.unwrap_or(AiResponseFormat::JsonObject);
    let image_max_edge = image_max_edge_set.unwrap_or(match provider {
        AiProviderKind::Anthropic => None,
        AiProviderKind::OpenAiCompatible => Some(DEFAULT_AI_IMAGE_MAX_EDGE),
    });
    let (endpoint, model) = match provider {
        AiProviderKind::Anthropic => {
            // A Messages call with no key is a 401 on every draft, discovered by the first person
            // who takes a photo rather than by the pod that will not start.
            if api_key.is_none() {
                return Err(ConfigError::Missing("TALDRO_AI_API_KEY"));
            }
            (
                endpoint.unwrap_or_else(|| ANTHROPIC_ENDPOINT.to_owned()),
                non_empty("TALDRO_AI_MODEL").unwrap_or_else(|| ANTHROPIC_MODEL.to_owned()),
            )
        }
        AiProviderKind::OpenAiCompatible => (
            endpoint.ok_or(ConfigError::Missing("TALDRO_AI_ENDPOINT"))?,
            non_empty("TALDRO_AI_MODEL").ok_or(ConfigError::Missing("TALDRO_AI_MODEL"))?,
        ),
    };
    // A frontier vision model is not what the apps label "generic"; anything else is, unless the
    // operator says otherwise, because only they know what their endpoint runs.
    let generic = generic_set.unwrap_or(provider != AiProviderKind::Anthropic);
    Ok(Some(AiConfig {
        provider,
        endpoint,
        api_key,
        model,
        timeout,
        extra_body,
        response_format,
        image_max_edge,
        generic,
        // Off on a generic model unless the operator says on: proposals were measured on
        // Anthropic's model only (ai/eval/results, the ask-actions set), and a model nobody
        // measured does not get to propose changes to somebody's inventory by default.
        actions: actions_set.unwrap_or(provider == AiProviderKind::Anthropic && !generic),
        drafts_per_min,
        asks_per_min,
        actions_per_min,
        access,
        taste_actions,
        taste_daily_cap,
        price_input,
        price_output,
    }))
}

/// `TALDRO_AI_EXTRA_BODY`: one JSON object, none of whose members is one taldro writes.
fn parse_extra_body(raw: &str) -> Result<serde_json::Map<String, serde_json::Value>, String> {
    let value: serde_json::Value =
        serde_json::from_str(raw).map_err(|e| format!("expected a JSON object: {e}"))?;
    let serde_json::Value::Object(map) = value else {
        return Err(format!("expected a JSON object, got {raw}"));
    };
    if let Some(key) = map.keys().find(|k| AI_BODY_RESERVED.contains(&k.as_str())) {
        return Err(format!(
            "may not set {key:?}, which taldro writes itself ({})",
            AI_BODY_RESERVED.join(", ")
        ));
    }
    Ok(map)
}

/// The `TALDRO_PLAN_*` block was removed with paid plans (2026-12-22): taldro is open source and
/// self-hosted only. Set, any of them refuses the start rather than being ignored in silence, for
/// the reason `TALDRO_AI_UNLIMITED_EMAILS` does; blank passes.
pub const RETIRED_PLAN_VARS: [&str; 3] = [
    "TALDRO_PLAN_KEY",
    "TALDRO_PLAN_PUBKEYS",
    "TALDRO_PLAN_REDEEM_LIMIT",
];

fn refuse_retired_plan_vars(get: &impl Fn(&str) -> Option<String>) -> Result<(), ConfigError> {
    for key in RETIRED_PLAN_VARS {
        if get(key).is_some_and(|v| !v.trim().is_empty()) {
            return Err(ConfigError::Invalid(
                key,
                "was removed: taldro has no paid plans -- unset it".to_owned(),
            ));
        }
    }
    Ok(())
}

/// `TALDRO_DEMO` and its three limits (demo spec D2, D8). Read after mail and AI, because a demo
/// refuses to boot beside either setting that would let an anonymous guest send mail
/// (`TALDRO_SMTP_HOST`) or spend AI without a per-account cap (any `TALDRO_AI_ACCESS` but
/// `taste`). Unset or `off` is no demo.
fn demo_config(
    get: &impl Fn(&str) -> Option<String>,
    smtp_set: bool,
    ai: Option<&AiConfig>,
) -> Result<Option<DemoConfig>, ConfigError> {
    match get("TALDRO_DEMO").as_deref().map(str::trim) {
        None | Some("off") => return Ok(None),
        Some("on") => {}
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_DEMO",
                format!("expected on or off, got {other}"),
            ));
        }
    }
    let positive = |key: &'static str, default: u32| -> Result<u32, ConfigError> {
        let n: u32 = parse(get, key, default)?;
        if n == 0 {
            return Err(ConfigError::Invalid(key, "must be at least 1".to_owned()));
        }
        Ok(n)
    };
    let demo = DemoConfig {
        starts_per_hour: positive("TALDRO_DEMO_STARTS_PER_HOUR", 5)?,
        starts_per_day: positive("TALDRO_DEMO_STARTS_PER_DAY", 200)?,
        live_guests: positive("TALDRO_DEMO_LIVE_GUESTS", 25)?,
    };
    if smtp_set {
        return Err(ConfigError::Invalid(
            "TALDRO_DEMO",
            "a demo instance sends no mail: unset TALDRO_SMTP_HOST".into(),
        ));
    }
    if let Some(ai) = ai
        && ai.access != AiAccess::Taste
    {
        return Err(ConfigError::Invalid(
            "TALDRO_AI_ACCESS",
            "a demo instance needs taste, or no AI at all".into(),
        ));
    }
    Ok(Some(demo))
}

/// The AI block alone, read from the process environment: what `api/src/bin/ai_eval.rs` boots
/// from, which has no database and needs no `DATABASE_URL` to measure a model.
pub fn ai_from_env() -> Result<Option<AiConfig>, ConfigError> {
    ai_config(&|key| std::env::var(key).ok())
}

impl Config {
    pub fn from_env() -> Result<Config, ConfigError> {
        Self::from_lookup(|key| std::env::var(key).ok())
    }

    pub fn from_lookup(get: impl Fn(&str) -> Option<String>) -> Result<Config, ConfigError> {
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
        let max_image_bytes = parse(&get, "TALDRO_MAX_IMAGE_BYTES", 10 * 1024 * 1024)?;
        let max_decode_mib = crate::images::decode::max_cost_mib(max_image_bytes);
        if max_decode_mib > crate::capacity::BLOCKING_BUDGET_MIB {
            // The decode of the largest image this would admit could never get its permits, so
            // every such upload would wait out the budget and answer 503 forever.
            return Err(ConfigError::Invalid(
                "TALDRO_MAX_IMAGE_BYTES",
                format!(
                    "the largest image decode would need {max_decode_mib} MiB of the {} MiB memory budget",
                    crate::capacity::BLOCKING_BUDGET_MIB
                ),
            ));
        }
        let trash_retention_days = parse(&get, "TALDRO_TRASH_RETENTION_DAYS", 30u32)?;
        if trash_retention_days > MAX_TRASH_RETENTION_DAYS {
            return Err(ConfigError::Invalid(
                "TALDRO_TRASH_RETENTION_DAYS",
                format!("must be at most {MAX_TRASH_RETENTION_DAYS}"),
            ));
        }
        let import_item_limit = match get("TALDRO_IMPORT_ITEM_LIMIT") {
            // The DEFAULT, not "no limit": an unconfigured server has to be safe, and an import
            // is the one request that can ask for unbounded work in one body. `0` is how an
            // operator who means it says "no limit" -- see `DEFAULT_IMPORT_ITEM_LIMIT`.
            None => Some(DEFAULT_IMPORT_ITEM_LIMIT),
            Some(raw) => match raw.trim().parse::<u32>().map_err(|_| {
                ConfigError::Invalid(
                    "TALDRO_IMPORT_ITEM_LIMIT",
                    format!("{raw:?} is not a count"),
                )
            })? {
                0 => None,
                n => Some(n),
            },
        };
        let inventory_limit = match get("TALDRO_INVENTORY_LIMIT") {
            None => Some(DEFAULT_INVENTORY_LIMIT),
            Some(raw) => match raw.trim().parse::<u32>().map_err(|_| {
                ConfigError::Invalid("TALDRO_INVENTORY_LIMIT", format!("{raw:?} is not a count"))
            })? {
                0 => None,
                n => Some(n),
            },
        };
        let trusted_proxies = parse_trusted_proxies(get("TALDRO_TRUSTED_PROXIES").as_deref())?;
        let embeddings = match get("TALDRO_EMBEDDINGS").as_deref().map(str::trim) {
            None | Some("on") => true,
            Some("off") => false,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_EMBEDDINGS",
                    format!("expected `on` or `off`, got `{other}`"),
                ));
            }
        };
        let embeddings_dir = get("TALDRO_EMBEDDINGS_DIR")
            .map(|v| std::path::PathBuf::from(v.trim()))
            .unwrap_or_else(|| {
                std::path::PathBuf::from("/usr/share/taldro/models/multilingual-e5-small")
            });
        let ai_thread_retention_days = parse(&get, "TALDRO_AI_THREAD_RETENTION_DAYS", 30u32)?;
        let registration = match get("TALDRO_REGISTRATION").as_deref().map(str::trim) {
            None | Some("open") => Registration::Open,
            Some("invite") => Registration::Invite,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_REGISTRATION",
                    format!("expected open or invite, got {other}"),
                ));
            }
        };
        let block_disposable_email = parse(&get, "TALDRO_BLOCK_DISPOSABLE_EMAIL", true)?;
        let signup_daily_cap = match get("TALDRO_SIGNUP_DAILY_CAP") {
            None => None,
            Some(raw) if raw.trim().is_empty() => None,
            // `0` is "no cap", as `TALDRO_IMPORT_ITEM_LIMIT=0` is "no limit": pausing sign-ups
            // altogether is what `TALDRO_REGISTRATION=invite` is for.
            Some(raw) => match raw.trim().parse::<u32>().map_err(|_| {
                ConfigError::Invalid("TALDRO_SIGNUP_DAILY_CAP", format!("{raw:?} is not a count"))
            })? {
                0 => None,
                n => Some(n),
            },
        };
        let signup_ip_limit = match get("TALDRO_SIGNUP_IP_LIMIT") {
            None => IpLimit::DEFAULT,
            Some(raw) => parse_ip_limit(&raw)
                .map_err(|e| ConfigError::Invalid("TALDRO_SIGNUP_IP_LIMIT", e))?,
        };
        // One field, two readers: the QR on a printed label and the links in the mails. The
        // trailing slash comes off here rather than at each of them, so `{base}/verify?token=…`
        // never becomes `//verify`.
        let public_ui_url = public_url(&get, "TALDRO_PUBLIC_UI_URL")?;
        let public_api_url = public_url(&get, "TALDRO_PUBLIC_API_URL")?;
        let legal = legal_config(&get)?;
        let mail = mail_config(&get, public_ui_url.as_deref())?;
        let ai = ai_config(&get)?;
        refuse_retired_plan_vars(&get)?;
        let mailbox_hmac_key = mailbox_hmac_key(&get)?;
        let demo = demo_config(&get, mail.is_some(), ai.as_ref())?;
        let backup = backup_config(&get)?;
        Ok(Config {
            database_url,
            bind: parse(
                &get,
                "TALDRO_BIND",
                "0.0.0.0:8080".parse().expect("valid default"),
            )?,
            metrics_bind: match get("TALDRO_METRICS_BIND").as_deref().map(str::trim) {
                Some("off") => None,
                _ => Some(parse(
                    &get,
                    "TALDRO_METRICS_BIND",
                    "0.0.0.0:9090".parse().expect("valid default"),
                )?),
            },
            db_max_connections: parse(&get, "TALDRO_DB_MAX_CONNECTIONS", 10)?,
            max_image_bytes,
            trash_retention_days,
            import_item_limit,
            inventory_limit,
            import_upload_deadline: crate::inventories::import::UPLOAD_DEADLINE,
            trusted_proxies,
            embeddings,
            embeddings_dir,
            ai_thread_retention_days,
            reminders: reminder_config(&get)?,
            docs: parse(&get, "TALDRO_DOCS", true)?,
            log_format,
            request_timeout: REQUEST_TIMEOUT,
            blocking_wait: crate::capacity::BLOCKING_WAIT,
            lock_timeout: LOCK_TIMEOUT,
            statement_timeout: STATEMENT_TIMEOUT,
            acquire_timeout: crate::db::ACQUIRE_TIMEOUT,
            test_routes: false,
            registration,
            block_disposable_email,
            signup_daily_cap,
            signup_ip_limit,
            public_ui_url,
            public_api_url,
            legal,
            print_recheck: PRINT_RECHECK,
            mail,
            ai,
            // A guest's inventory holds at most sixty items (demo spec D9); nothing else has a cap.
            item_limit: demo.is_some().then_some(crate::demo::DEMO_ITEMS),
            mailbox_hmac_key,
            demo,
            backup,
        })
    }

    /// Configuration used by integration tests. The database is the one `#[sqlx::test]` made for
    /// the test -- the harness hands its connection details over, and `database_url` is never
    /// dialled. The image limit is small so a 413 is cheap to trigger.
    ///
    /// Every deadline this API answers 503 on is put where no honest test can reach it, for the
    /// reason spelled out on `request_timeout` below: a test that is not about capacity must not
    /// be able to read one back. They are wall-clock deadlines on a machine the suite does not
    /// own -- 188 tests, many at a time, one Postgres between them, and a CI node that also
    /// builds other things -- and when that machine stalls, the API refusing work it cannot do in
    /// time is correct behaviour and a test asserting `201` still fails. Measured on the CI host
    /// while this was written: 16 tests starting together, each dropping and creating a database,
    /// left Postgres inside a single checkpoint for 48 s, one `fsync` of it taking 32.6 s. The
    /// tests that want to see a 503 set the one deadline they are about, short, themselves.
    pub fn for_tests() -> Config {
        Config {
            database_url: "postgres://unused@localhost/unused".to_owned(),
            bind: "127.0.0.1:0".parse().expect("valid"),
            metrics_bind: None,
            // What `#[sqlx::test]`'s own pool allows, so a test that fires several requests at
            // once behaves as it always has.
            db_max_connections: 5,
            max_image_bytes: 1024 * 1024,
            trash_retention_days: 30,
            import_item_limit: None,
            // Off: a test that is not about the limit must not meet it. `for_tests_with_
            // inventory_limit` is how one that is sets it.
            inventory_limit: None,
            import_upload_deadline: crate::inventories::import::UPLOAD_DEADLINE,
            // None, as on a server nobody configured: the tests that send `x-forwarded-for`
            // set the list they are about.
            trusted_proxies: Vec::new(),
            // OFF, although the production default is `on`. `AppState::new` loads the real model
            // at boot and refuses to start without it -- which is the right behaviour for a server
            // and the wrong one for 459 tests, none of which should mmap 449 MiB of weights. A test
            // that wants embeddings injects `FakeEmbedder` through `AppState::with_parts`, which is
            // what `App::with_ai_and_embeddings` does; a test that does not care gets no store and
            // no model, exactly as `TALDRO_EMBEDDINGS=off` gives a self-hoster.
            embeddings: false,
            embeddings_dir: std::path::PathBuf::from("api/models/multilingual-e5-small"),
            ai_thread_retention_days: 30,
            // Every channel offered, sending from 00:00 UTC: the reminder tests drive the run
            // themselves (`reminders::sweep::run_once`) and choose their own `today`.
            reminders: Some(ReminderConfig {
                email: true,
                ntfy: true,
                webhook: true,
                interval: Duration::from_secs(3600),
                hour: 0,
                // The tests' ntfy and webhook stand-ins listen on 127.0.0.1; the refusal has its
                // own test, which turns this off.
                allow_private: true,
            }),
            docs: true,
            log_format: LogFormat::Text,
            // An hour, and absurd on purpose: under tests this layer must never fire by
            // accident, so the default is put where no honest request can reach it. The design
            // asked for 1 s and that timed out nine auth tests -- one argon2id hash costs
            // ~0.4 s in an unoptimized build, and a registration under a parallel run costs
            // several times that. Any finite replacement is a calibration against one machine:
            // the slowest test observed here took 3.7 s, in a debug build, at 12-way
            // parallelism, on a shared CI runner, and a number a small multiple above that
            // turns a loaded runner into a confusing 408 in a test that is about something
            // else. Nothing needs the default to fire. A test that wants to *see* the layer
            // fire sets its own: `tests/middleware.rs` builds an app with a 100 ms timeout.
            request_timeout: Duration::from_secs(3600),
            // Minutes, for the same reason and by the same argument. These used to be the
            // production values -- two seconds on the budget, five on a lock, ten on a statement,
            // five on getting a pooled connection -- on the reasoning that no test waits on any of
            // them unless it means to. That reasoning holds only while the machine is healthy: on
            // a stalled one the wait happens anyway, and nine tests that are about the trash, a
            // NUL byte and the OpenAPI document read back `503 unavailable` from a `create item`
            // and a `lookup` that were doing nothing wrong. Nothing honest reaches these, and the
            // ordering the production values keep -- a lock wait gives up before the statement it
            // is part of, and that before the request -- is kept here too.
            blocking_wait: Duration::from_secs(600),
            lock_timeout: Duration::from_secs(600),
            statement_timeout: Duration::from_secs(1200),
            acquire_timeout: Duration::from_secs(600),
            test_routes: true,
            // The binary's own default, so a test that is not about the registration mode meets
            // the behaviour the API ships with.
            registration: Registration::Open,
            // The shipped default: on. No test address is on the list (`@example.com` and the
            // like), and the tests about the list use one that is.
            block_disposable_email: true,
            signup_daily_cap: None,
            // UNLIMITED, unlike the shipped 10/1h: a test registers its cast from one address
            // ("unknown", no header), and many register more than ten. The tests about the limit
            // set their own (`tests/open_signup.rs`).
            signup_ip_limit: IpLimit::UNLIMITED,
            public_ui_url: None,
            public_api_url: None,
            legal: LegalConfig::default(),
            print_recheck: PRINT_RECHECK,
            // No relay: `App::new` is a server with mail switched off, which is what most of the
            // suite is about. `Config::for_tests_with_mail` is the other half.
            mail: None,
            // No provider: `App::new` is a server with AI switched off, which is what most of the
            // suite is about. `Config::for_tests_with_ai` is the other half.
            ai: None,
            // No cap, as on every server but the demo.
            item_limit: None,
            // The database's own key, as on a server that never set one.
            mailbox_hmac_key: None,
            // Not a demo: `tests/common/demo.rs` builds the demo configuration.
            demo: None,
            // No scheduled backups: `tests/backup.rs` runs them by hand.
            backup: None,
        }
    }

    /// `for_tests` with mail on. See [`MailConfig::for_tests`] for what "on" means here.
    pub fn for_tests_with_mail() -> Config {
        Config {
            public_ui_url: Some(MailConfig::for_tests().public_ui_url),
            mail: Some(MailConfig::for_tests()),
            ..Config::for_tests()
        }
    }

    /// `for_tests` with the import item limit set, so a test can drive the whole handler through
    /// the import hook rather than calling the pure check and hoping the handler calls it.
    pub fn for_tests_with_import_limit(limit: u32) -> Config {
        Config {
            import_item_limit: Some(limit),
            ..Config::for_tests()
        }
    }

    /// `for_tests` with the per-account inventory limit set.
    pub fn for_tests_with_inventory_limit(limit: u32) -> Config {
        Config {
            inventory_limit: Some(limit),
            ..Config::for_tests()
        }
    }

    /// `for_tests` with AI on. See [`AiConfig::for_tests`] for what "on" means here.
    pub fn for_tests_with_ai() -> Config {
        Config {
            ai: Some(AiConfig::for_tests()),
            ..Config::for_tests()
        }
    }

    /// The link a label's QR carries: `<TALDRO_PUBLIC_UI_URL>/t/<tag>`. A generated tag is `[a-z2-7-]`, so
    /// there is nothing here to percent-encode.
    pub fn tag_link(&self, tag: &str) -> Option<String> {
        self.public_ui_url
            .as_ref()
            .map(|base| format!("{base}/t/{tag}"))
    }

    /// The link an invite is handed out as: `<TALDRO_PUBLIC_UI_URL>/invite/<code>`, the same
    /// string the web's `inviteUrl` builds from its own origin. A code is drawn from
    /// [`crate::inventories::invites`]'s unambiguous upper-case alphabet, so there is nothing here
    /// to percent-encode.
    pub fn invite_link(&self, code: &str) -> Option<String> {
        self.public_ui_url
            .as_ref()
            .map(|base| format!("{base}/invite/{code}"))
    }

    /// JSON body limit for the two routes that carry an image: the largest image as base64 plus
    /// room for the rest of the document. Every other route gets [`SMALL_BODY_LIMIT`].
    pub fn body_limit(&self) -> usize {
        self.max_image_bytes * 4 / 3 + 65_536
    }
}

/// The JSON body limit for every route that does not carry an image. Login, registration, a
/// password change, an account deletion, an inventory or member or invite write: the largest of
/// them sends a few hundred bytes, so 16 KiB is generous and anything past it is a client bug or
/// an attempt to spend memory. Applying [`Config::body_limit`] -- the 13.4 MiB an image needs --
/// to these routes let a handful of concurrent large-body requests buffer past the pod's 256 MiB
/// limit and OOM the single replica before any handler, validation, or the memory budget ran, and
/// on the anonymous auth routes no credentials were needed to do it. Only item create and update
/// carry the large limit now; see `items::routes`.
pub const SMALL_BODY_LIMIT: usize = 16 * 1024;

/// The item limit an import respects when nobody configured one: twenty-five thousand.
///
/// Not a price and not a quota on what anyone may own. It is the number that
/// keeps the server upright. An import holds the single import slot, a database transaction and a
/// worker for as long as it takes, and before the hardening review of 0.12.0 nothing bounded it at
/// all: a legal 1.36 MiB body declaring 239 000 items was hours of one pegged core. Twenty-five
/// thousand items is more than any household has and a few seconds of replay, and
/// [`crate::inventories::import::
/// MAX_MANIFEST_BYTES`] is sized from it.
///
/// `TALDRO_IMPORT_ITEM_LIMIT=0` means no limit, for the operator who has read this and wants
/// their fifty-thousand-item archive back. Their server, their core.
pub const DEFAULT_IMPORT_ITEM_LIMIT: u32 = 25_000;

/// How many inventories one account may own when nobody configured a number. Fifty: a household
/// with a house, a cellar, a garage, a holiday flat and a dozen moving boxes is nowhere near it,
/// and it bounds what one account can make the database hold at 50 times the import limit.
pub const DEFAULT_INVENTORY_LIMIT: u32 = 50;

/// `TALDRO_TRUSTED_PROXIES`: CIDRs (or bare addresses), comma-separated, blank for none.
pub fn parse_trusted_proxies(raw: Option<&str>) -> Result<Vec<ipnet::IpNet>, ConfigError> {
    let Some(raw) = raw else {
        return Ok(Vec::new());
    };
    raw.split(',')
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| {
            s.parse::<ipnet::IpNet>()
                .or_else(|_| s.parse::<std::net::IpAddr>().map(ipnet::IpNet::from))
                .map_err(|_| {
                    ConfigError::Invalid(
                        "TALDRO_TRUSTED_PROXIES",
                        format!("{s:?} is not an address or a CIDR"),
                    )
                })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    #[test]
    fn the_mailbox_hmac_key_is_base64_of_32_bytes_and_never_printed() {
        let base = [("DATABASE_URL", "postgres://x")];
        assert!(
            Config::from_lookup(lookup(&base))
                .unwrap()
                .mailbox_hmac_key
                .is_none()
        );
        let key = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWY="; // 32 bytes
        let c = Config::from_lookup(lookup(&[base[0], ("TALDRO_MAILBOX_HMAC_KEY", key)])).unwrap();
        assert_eq!(
            c.mailbox_hmac_key.as_ref().unwrap().0,
            b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdef"
        );
        assert!(
            !format!("{c:?}").contains("ABCDEF"),
            "Debug redacts the key"
        );
        for bad in ["not base64!", "c2hvcnQ="] {
            assert!(
                Config::from_lookup(lookup(&[base[0], ("TALDRO_MAILBOX_HMAC_KEY", bad)])).is_err(),
                "{bad}"
            );
        }
    }

    fn lookup(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let map: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect();
        move |key| map.get(key).cloned()
    }

    /// Reminders spec, "Channels": the operator chooses which channels exist.
    /// Mutation: drop the `ntfy` arm's assignment -> `ntfy` stays false for `email,ntfy`.
    #[test]
    fn reminder_channels_default_on_and_the_operator_can_narrow_or_disable_them() {
        let base = ("DATABASE_URL", "postgres://x");
        let all = Config::from_lookup(lookup(&[base]))
            .unwrap()
            .reminders
            .unwrap();
        assert!(all.email && all.ntfy && all.webhook);
        assert_eq!(all.interval, Duration::from_secs(3600));
        assert_eq!(all.hour, 7);
        assert!(
            !all.allow_private,
            "private addresses are refused by default"
        );
        let some = Config::from_lookup(lookup(&[
            base,
            ("TALDRO_REMINDER_CHANNELS", "email, ntfy"),
            ("TALDRO_REMINDER_INTERVAL", "30s"),
            ("TALDRO_REMINDER_HOUR", "0"),
        ]))
        .unwrap()
        .reminders
        .unwrap();
        assert!(some.email && some.ntfy && !some.webhook);
        assert_eq!(some.interval, Duration::from_secs(30));
        assert_eq!(some.hour, 0);
        let lan = Config::from_lookup(lookup(&[base, ("TALDRO_REMINDER_ALLOW_PRIVATE", "on")]))
            .unwrap()
            .reminders
            .unwrap();
        assert!(lan.allow_private);
        let off =
            Config::from_lookup(lookup(&[base, ("TALDRO_REMINDER_CHANNELS", "off")])).unwrap();
        assert!(off.reminders.is_none());
        for (k, v) in [
            ("TALDRO_REMINDER_CHANNELS", "email,telegram"),
            ("TALDRO_REMINDER_HOUR", "24"),
            ("TALDRO_REMINDER_INTERVAL", "0s"),
            ("TALDRO_REMINDER_ALLOW_PRIVATE", "yes"),
        ] {
            assert!(
                Config::from_lookup(lookup(&[base, (k, v)])).is_err(),
                "{k}={v}"
            );
        }
    }

    /// Label printers, decided question 2: the address print agents reach.
    #[test]
    fn the_public_api_url_is_optional_and_loses_its_trailing_slash() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PUBLIC_API_URL", " https://api.taldro.com/ "),
        ]))
        .unwrap();
        assert_eq!(c.public_api_url.as_deref(), Some("https://api.taldro.com"));
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(bare.public_api_url.is_none());
        assert_eq!(bare.print_recheck, std::time::Duration::from_secs(2));
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_PUBLIC_API_URL", "api.taldro.com"),
            ]))
            .is_err(),
            "a bare host is not an address an agent can dial"
        );
    }

    /// Mutation: drop `.or_else(|| privacy_url.clone())` and the AI link of a one-page operator is
    /// null, failing the second assertion; drop the scheme check and `javascript:` boots.
    #[test]
    fn the_legal_links_are_optional_validated_and_the_ai_one_falls_back() {
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(bare.legal, LegalConfig::default());
        let one = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PRIVACY_URL", "https://example.org/privacy"),
            ("TALDRO_SUPPORT_EMAIL", " help@example.org "),
        ]))
        .unwrap();
        assert_eq!(
            one.legal,
            LegalConfig {
                privacy_url: Some("https://example.org/privacy".into()),
                ai_privacy_url: Some("https://example.org/privacy".into()),
                support_email: Some("help@example.org".into()),
            }
        );
        let both = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PRIVACY_URL", "https://taldro.com/privacy"),
            ("TALDRO_PRIVACY_AI_URL", "https://taldro.com/privacy#en-9"),
        ]))
        .unwrap();
        assert_eq!(
            both.legal.ai_privacy_url.as_deref(),
            Some("https://taldro.com/privacy#en-9")
        );
        for (key, bad) in [
            ("TALDRO_PRIVACY_URL", "javascript:alert(1)"),
            ("TALDRO_PRIVACY_AI_URL", "example.org/privacy"),
            ("TALDRO_SUPPORT_EMAIL", "not-an-address"),
            ("TALDRO_SUPPORT_EMAIL", "a@b.org?bcc=c@d.org"),
            ("TALDRO_SUPPORT_EMAIL", "a@b.org, c@d.org"),
        ] {
            assert!(
                Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x"), (key, bad)]))
                    .is_err(),
                "{key}={bad} booted"
            );
        }
    }

    /// Mutation: drop `trim_end_matches('/')` and the link gains a double slash, failing the first
    /// assertion.
    #[test]
    fn the_public_ui_url_loses_its_trailing_slash_and_builds_a_tag_link() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.taldro.com/"),
        ]))
        .unwrap();
        assert_eq!(
            c.tag_link("tt-abcdefghijklmn23").as_deref(),
            Some("https://ui.taldro.com/t/tt-abcdefghijklmn23")
        );
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(bare.tag_link("tt-abcdefghijklmn23").is_none());
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_PUBLIC_UI_URL", "ui.taldro.com"),
            ]))
            .is_err(),
            "an origin with no scheme is a configuration mistake, not a link"
        );
    }

    /// Mutation: `None => None` in the `TALDRO_INVENTORY_LIMIT` arm -> the first assertion fails.
    #[test]
    fn the_inventory_limit_and_trusted_proxies_parse() {
        let base = [("DATABASE_URL", "postgres://x")];
        let c = Config::from_lookup(lookup(&base)).unwrap();
        assert_eq!(c.inventory_limit, Some(DEFAULT_INVENTORY_LIMIT));
        assert!(c.trusted_proxies.is_empty(), "nobody is trusted by default");
        let set = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_INVENTORY_LIMIT", "0"),
            ("TALDRO_TRUSTED_PROXIES", " 10.0.0.0/8, fc00::/7,192.0.2.1 "),
        ]))
        .unwrap();
        assert_eq!(set.inventory_limit, None);
        assert_eq!(set.trusted_proxies.len(), 3);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_TRUSTED_PROXIES", "10.0.0.0/33"),
            ]))
            .is_err()
        );
    }

    /// The import item limit defaults to a NUMBER, not to "no limit": an unconfigured server has
    /// to be safe, because an import is the one request that can ask for unbounded work in one
    /// body. `0` is the operator's way of saying they mean it.
    /// Mutation: `None => None` in the `TALDRO_IMPORT_ITEM_LIMIT` arm -> the first assertion
    /// reads `None`.
    #[test]
    fn the_import_item_limit_defaults_to_the_floor_and_zero_turns_it_off() {
        let base = [("DATABASE_URL", "postgres://x")];
        let c = Config::from_lookup(lookup(&base)).unwrap();
        assert_eq!(c.import_item_limit, Some(DEFAULT_IMPORT_ITEM_LIMIT));
        assert_eq!(DEFAULT_IMPORT_ITEM_LIMIT, 25_000);

        let set = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_IMPORT_ITEM_LIMIT", "40000"),
        ]))
        .unwrap();
        assert_eq!(set.import_item_limit, Some(40_000));

        let off = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_IMPORT_ITEM_LIMIT", "0"),
        ]))
        .unwrap();
        assert_eq!(off.import_item_limit, None, "0 is no limit, deliberately");

        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_IMPORT_ITEM_LIMIT", "lots"),
            ]))
            .is_err()
        );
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
        assert_eq!(c.request_timeout, Duration::from_secs(30));
        assert_eq!(c.blocking_wait, crate::capacity::BLOCKING_WAIT);
        assert_eq!(c.lock_timeout, LOCK_TIMEOUT);
        assert_eq!(c.statement_timeout, STATEMENT_TIMEOUT);
        assert_eq!(c.acquire_timeout, crate::db::ACQUIRE_TIMEOUT);
        assert!(
            !c.test_routes,
            "the test-only routes never exist in a real process"
        );
    }

    /// A lock wait is one statement, so it has to give up before the statement does, and the
    /// statement before the request: each bound answers for the one outside it. Waiting on the
    /// memory budget and on a pooled connection comes before any of them and is shorter still.
    ///
    /// The test configuration keeps the same ordering with every value pushed out of reach, so
    /// this asserts it for both: the relation is what makes each 503 mean what it says, and a
    /// test configuration that inverted it would answer the wrong one.
    #[test]
    fn every_wait_is_bounded_inside_the_request_timeout() {
        for c in [
            Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap(),
            Config::for_tests(),
        ] {
            assert!(c.lock_timeout < c.statement_timeout);
            assert!(c.statement_timeout < c.request_timeout);
            assert!(c.blocking_wait < c.request_timeout);
            assert!(c.acquire_timeout < c.request_timeout);
        }
    }

    /// Nothing an honest test does can reach a capacity deadline, so no test that is not about
    /// capacity can read back a 503 because the machine it runs on was busy. Five minutes is two
    /// orders of magnitude past the slowest request this suite has been seen to make on a loaded
    /// runner, and six times the longest stall the CI host's Postgres has been caught in.
    #[test]
    fn the_test_configuration_puts_every_capacity_deadline_out_of_reach() {
        let c = Config::for_tests();
        for (what, wait) in [
            ("the memory budget", c.blocking_wait),
            ("a lock", c.lock_timeout),
            ("a statement", c.statement_timeout),
            ("a pooled connection", c.acquire_timeout),
            ("the request", c.request_timeout),
        ] {
            assert!(
                wait >= Duration::from_secs(300),
                "waiting for {what} gives up after {wait:?}, which a busy machine can reach"
            );
        }
    }

    /// The largest image the limit admits has to be decodable inside the memory budget; a limit
    /// past that would turn every large upload into a 503 that no retry can fix.
    #[test]
    fn an_image_limit_the_memory_budget_cannot_decode_is_rejected() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "104857600"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
        // The documented ceiling, spec section 12: 12 780 544 bytes is accepted, one more is not.
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "12780544"),
        ]))
        .unwrap();
        assert_eq!(c.max_image_bytes, 12_780_544);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_MAX_IMAGE_BYTES", "12780545"),
            ]))
            .is_err()
        );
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
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
    }

    #[test]
    fn retention_past_the_interval_range_is_rejected() {
        let over = (u64::from(MAX_TRASH_RETENTION_DAYS) + 1).to_string();
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &over),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_TRASH_RETENTION_DAYS", _)
        ));

        let at_limit = MAX_TRASH_RETENTION_DAYS.to_string();
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &at_limit),
        ]))
        .unwrap();
        assert_eq!(c.trash_retention_days, MAX_TRASH_RETENTION_DAYS);
        // The accepted maximum has to be one the sweep can actually hand to Postgres; that it is
        // subtractable from `now()` is asserted against a real server in
        // `tests/trash.rs::the_largest_accepted_retention_is_one_postgres_can_subtract`.
        assert!(
            c.trash_retention_days < 2_400_000,
            "past roughly 2.4 million days `now() - make_interval(days => …)` is out of range"
        );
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

    /// The three open-sign-up knobs: blocklist on, no cap, 10/1h by default; `0` is no cap.
    /// Mutation: default `TALDRO_BLOCK_DISPOSABLE_EMAIL` to `false` -> the first assertion fails.
    #[test]
    fn open_signup_settings_default_and_parse() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.block_disposable_email);
        assert_eq!(c.signup_daily_cap, None);
        assert_eq!(c.signup_ip_limit, IpLimit::DEFAULT);
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_BLOCK_DISPOSABLE_EMAIL", "false"),
            ("TALDRO_SIGNUP_DAILY_CAP", " 50 "),
            ("TALDRO_SIGNUP_IP_LIMIT", "3/10m"),
        ]))
        .unwrap();
        assert!(!c.block_disposable_email);
        assert_eq!(c.signup_daily_cap, Some(50));
        assert_eq!(
            c.signup_ip_limit,
            IpLimit {
                count: 3,
                window: Duration::from_secs(600)
            }
        );
        for (k, v, want) in [
            ("TALDRO_SIGNUP_DAILY_CAP", "0", None),
            ("TALDRO_SIGNUP_DAILY_CAP", "", None),
        ] {
            let c =
                Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x"), (k, v)])).unwrap();
            assert_eq!(c.signup_daily_cap, want, "{v:?}");
        }
        for (k, v) in [
            ("TALDRO_SIGNUP_DAILY_CAP", "-1"),
            ("TALDRO_SIGNUP_DAILY_CAP", "lots"),
            ("TALDRO_SIGNUP_IP_LIMIT", "10"),
            ("TALDRO_BLOCK_DISPOSABLE_EMAIL", "yes please"),
        ] {
            assert!(
                Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x"), (k, v)])).is_err(),
                "{k}={v:?} accepted"
            );
        }
    }

    #[test]
    fn registration_defaults_to_open_and_takes_only_the_two_modes() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.registration, Registration::Open);
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", " invite "),
        ]))
        .unwrap();
        assert_eq!(c.registration, Registration::Invite);
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", "closed"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_REGISTRATION", _)
        ));
    }

    /// No host, no mail -- and the other mail values still have to parse, because a malformed one
    /// is a mistake whether or not it is in use today.
    ///
    /// Mutation: return `Ok(None)` at the top of `mail_config` when the host is unset -> the
    /// second half reads `Ok`.
    #[test]
    fn mail_is_off_without_a_host_and_its_values_are_still_checked() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.mail.is_none());
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAIL_VERIFY_TTL", "soon"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAIL_VERIFY_TTL", _)
        ));
    }

    /// Mutation: default the cooldown to `600s` -> the `resend_cooldown` assertion fails.
    #[test]
    fn a_host_needs_a_sender_and_a_public_ui_url_and_takes_the_defaults_for_the_rest() {
        let base = [
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
        ];
        let err = Config::from_lookup(lookup(&base)).unwrap_err();
        assert!(
            matches!(err, ConfigError::Missing("TALDRO_SMTP_FROM")),
            "{err}"
        );
        let mut with_from = base.to_vec();
        with_from.push(("TALDRO_SMTP_FROM", "taldro <noreply@example.com>"));
        let err = Config::from_lookup(lookup(&with_from)).unwrap_err();
        assert!(
            matches!(err, ConfigError::Missing("TALDRO_PUBLIC_UI_URL")),
            "{err}"
        );
        let mut full = with_from.clone();
        full.push(("TALDRO_PUBLIC_UI_URL", "https://ui.example.com/"));
        let c = Config::from_lookup(lookup(&full)).unwrap();
        let mail = c.mail.unwrap();
        assert_eq!(mail.smtp_host, "smtp.example.com");
        assert_eq!(mail.smtp_port, 587);
        assert_eq!(mail.smtp_tls, SmtpTls::StartTls);
        assert!(mail.smtp_credentials.is_none());
        assert_eq!(mail.from, "taldro <noreply@example.com>");
        assert_eq!(
            mail.public_ui_url, "https://ui.example.com",
            "the trailing slash is dropped"
        );
        // One setting, two readers: the label QR reads it off `Config`, the links off `MailConfig`.
        assert_eq!(
            c.public_ui_url.as_deref(),
            Some(mail.public_ui_url.as_str())
        );
        assert_eq!(mail.verify_ttl, Duration::from_secs(24 * 3600));
        assert_eq!(mail.reset_ttl, Duration::from_secs(3600));
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(
            mail.ip_limit,
            IpLimit {
                count: 10,
                window: Duration::from_secs(3600)
            }
        );
    }

    #[test]
    fn smtp_credentials_come_in_pairs() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_USER", "u"),
        ]))
        .unwrap_err();
        assert!(
            matches!(err, ConfigError::Invalid("TALDRO_SMTP_USER", _)),
            "{err}"
        );
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
            ("TALDRO_SMTP_FROM", "noreply@example.com"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
            ("TALDRO_SMTP_USER", "u"),
            ("TALDRO_SMTP_PASSWORD", "p"),
            ("TALDRO_SMTP_TLS", "tls"),
            ("TALDRO_SMTP_PORT", "465"),
        ]))
        .unwrap();
        let mail = c.mail.unwrap();
        assert_eq!(
            mail.smtp_credentials,
            Some(("u".to_owned(), "p".to_owned()))
        );
        assert_eq!(mail.smtp_tls, SmtpTls::Tls);
        assert_eq!(mail.smtp_port, 465);
    }

    /// The design says the API refuses to start on a malformed value, and the message has to name
    /// the variable -- a process that dies saying "invalid" and nothing else is a deployment
    /// somebody bisects by hand.
    ///
    /// Mutation: drop the `TALDRO_SMTP_FROM` parse -> that row reads `Ok`.
    #[test]
    fn malformed_mail_values_are_named() {
        for (key, value) in [
            ("TALDRO_SMTP_PORT", "0"),
            ("TALDRO_SMTP_PORT", "70000"),
            ("TALDRO_SMTP_TLS", "ssl"),
            ("TALDRO_SMTP_FROM", "not an address"),
            ("TALDRO_PUBLIC_UI_URL", "ui.example.com"),
            ("TALDRO_MAIL_RESET_TTL", "0s"),
            ("TALDRO_MAIL_IP_LIMIT", "10"),
            ("TALDRO_MAIL_IP_LIMIT", "0/1h"),
        ] {
            let err = Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_SMTP_HOST", "smtp.example.com"),
                ("TALDRO_SMTP_FROM", "noreply@example.com"),
                ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
                (key, value),
            ]))
            .unwrap_err();
            assert!(
                matches!(&err, ConfigError::Invalid(k, _) if *k == key),
                "{key}={value}: {err}"
            );
        }
    }

    /// Mutation: read `m` as hours -> `15m` parses to 54 000 s.
    #[test]
    fn durations_and_ip_limits_parse_their_units() {
        assert_eq!(parse_duration("45s"), Ok(Duration::from_secs(45)));
        assert_eq!(parse_duration("15m"), Ok(Duration::from_secs(900)));
        assert_eq!(parse_duration(" 24h "), Ok(Duration::from_secs(86_400)));
        assert_eq!(parse_duration("7d"), Ok(Duration::from_secs(604_800)));
        for bad in ["", "h", "1x", "1.5h", "-1h", "1 h", "99999999999999999999h"] {
            assert!(parse_duration(bad).is_err(), "{bad:?} parsed");
        }
        assert_eq!(
            parse_ip_limit("10/1h"),
            Ok(IpLimit {
                count: 10,
                window: Duration::from_secs(3600)
            })
        );
        for bad in ["10", "0/1h", "10/0s", "ten/1h", "/1h"] {
            assert!(parse_ip_limit(bad).is_err(), "{bad:?} parsed");
        }
    }

    #[test]
    fn the_test_configurations_differ_only_in_mail() {
        assert!(Config::for_tests().mail.is_none());
        assert_eq!(Config::for_tests().registration, Registration::Open);
        let with = Config::for_tests_with_mail();
        let mail = with.mail.as_ref().expect("mail on");
        assert_eq!(mail.public_ui_url, "https://ui.test");
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(with.request_timeout, Config::for_tests().request_timeout);
        assert!(
            mail.from.parse::<lettre::message::Mailbox>().is_ok(),
            "the test sender is one the mailer could put on an envelope"
        );
    }

    /// The price is decimal USD per million tokens, which is how providers publish it, and is
    /// held as pico-USD per token, which is what makes the ledger's cost integer arithmetic.
    /// One token at $2 per million costs exactly 2 micro-USD, so `Price` is the price times 1e6.
    /// Mutation: multiply by 100_000 instead of 1_000_000 -> `parse_price("2")` is 200_000 and
    /// the first assertion fails.
    #[test]
    fn a_price_is_pico_usd_per_token() {
        assert_eq!(parse_price("2").unwrap(), Price(2_000_000));
        assert_eq!(parse_price("10").unwrap(), Price(10_000_000));
        assert_eq!(parse_price("2.5").unwrap(), Price(2_500_000));
        assert_eq!(parse_price("0.25").unwrap(), Price(250_000));
        assert_eq!(parse_price(" 0.000001 ").unwrap(), Price(1));
        assert!(
            parse_price("0.0000001").is_err(),
            "seven decimals is below a pico-USD a token"
        );
        assert!(parse_price("-1").is_err());
        assert!(parse_price("").is_err());
        assert!(parse_price("2,5").is_err());
        assert!(parse_price("two").is_err());
        assert!(
            parse_price("2000000").is_err(),
            "a price that large would overflow the ledger"
        );
    }

    /// Unset provider: no AI anywhere, and every other value is still parsed -- a deployment that
    /// sets a malformed price and no provider must be told now, not the day it sets one.
    /// Mutation: return `Ok(None)` before the values are parsed -> the second assertion fails.
    #[test]
    fn no_provider_means_no_ai_but_the_values_are_still_read() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.ai.is_none());
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_TASTE_ACTIONS", "nought"),
            ]))
            .is_err(),
            "a malformed value refuses to start whether or not a provider reads it"
        );
    }

    /// `TALDRO_AI_ACTIONS_PER_MIN` is read, so the fuzz stack's raised value reaches the limiter;
    /// unset, it is the 30 the defaults test pins.
    /// Mutation: parse a different variable name -> 500 reads back as 30.
    #[test]
    fn the_actions_per_minute_limit_is_read_from_its_variable() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
            ("TALDRO_AI_ACTIONS_PER_MIN", "500"),
        ]))
        .unwrap();
        assert_eq!(c.ai.expect("a provider").actions_per_min, 500);
    }

    /// Anthropic's defaults are the spec's: its own endpoint, `claude-sonnet-5`, not generic.
    /// A key is required, because a Messages call without one is a 401 nobody can act on.
    /// Mutation: drop the `api_key` requirement -> the last assertion fails.
    #[test]
    fn the_anthropic_provider_defaults_to_sonnet_and_needs_a_key() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "sk-ant-test"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.provider, AiProviderKind::Anthropic);
        assert_eq!(ai.endpoint, ANTHROPIC_ENDPOINT);
        assert_eq!(ai.model, ANTHROPIC_MODEL);
        assert_eq!(ai.api_key.as_deref(), Some("sk-ant-test"));
        assert!(
            !ai.generic,
            "a frontier vision model is not the generic label"
        );
        assert_eq!(ai.timeout, Duration::from_secs(25));
        assert_eq!(ai.drafts_per_min, 20);
        assert_eq!(ai.asks_per_min, 10);
        assert_eq!(
            ai.actions_per_min, 30,
            "TALDRO_AI_ACTIONS_PER_MIN defaults to 30"
        );
        assert_eq!(ai.access, AiAccess::All);
        assert_eq!(ai.taste_actions, 25);
        assert_eq!(ai.taste_daily_cap, 500);
        assert!(
            ai.price_input.is_none() && ai.price_output.is_none(),
            "no price means no cost"
        );
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
            ]))
            .is_err(),
            "anthropic with no key would 401 on every draft"
        );
    }

    /// An OpenAI-compatible host is somebody else's: it has no default endpoint and no default
    /// model, and whatever it runs is labelled a generic model unless the operator says otherwise.
    /// Mutation: default `generic` to false for every provider -> the `assert!(ai.generic)` fails.
    #[test]
    fn an_openai_compatible_host_needs_its_endpoint_and_model_and_is_generic() {
        for missing in ["TALDRO_AI_ENDPOINT", "TALDRO_AI_MODEL"] {
            let mut pairs = vec![
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "openai-compatible"),
                (
                    "TALDRO_AI_ENDPOINT",
                    "http://ollama:11434/v1/chat/completions",
                ),
                ("TALDRO_AI_MODEL", "llava"),
            ];
            pairs.retain(|(k, _)| *k != missing);
            assert!(
                Config::from_lookup(lookup(&pairs)).is_err(),
                "{missing} is required"
            );
        }
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            (
                "TALDRO_AI_ENDPOINT",
                "http://ollama:11434/v1/chat/completions/",
            ),
            ("TALDRO_AI_MODEL", "llava"),
            ("TALDRO_AI_GENERIC", "false"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(
            ai.endpoint, "http://ollama:11434/v1/chat/completions",
            "no trailing slash"
        );
        assert!(ai.api_key.is_none(), "a local model takes no key");
        assert!(
            !ai.generic,
            "the operator said otherwise, and the operator wins"
        );
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            (
                "TALDRO_AI_ENDPOINT",
                "http://ollama:11434/v1/chat/completions",
            ),
            ("TALDRO_AI_MODEL", "llava"),
        ]))
        .unwrap();
        assert!(c.ai.expect("a provider").generic);
    }

    /// Actions from Ask taldro (#460) are on by default only where they were measured: Anthropic's
    /// own model. A generic model -- any OpenAI-compatible host unless the operator says otherwise
    /// -- has them off until `TALDRO_AI_ACTIONS=on`, and the operator wins either way. A value
    /// that is neither `on` nor `off` refuses to start.
    /// Mutation (MC1, MUST-RUN): default `actions` to `true` whatever `generic` -> the first
    /// assertion fails, since no switch is set there and only the default decides it.
    #[test]
    fn a_generic_model_has_actions_off_unless_taldro_ai_actions_says_on() {
        let actions = |extra: &[(&str, &str)]| {
            let mut pairs = vec![("DATABASE_URL", "postgres://x")];
            pairs.extend_from_slice(extra);
            Config::from_lookup(lookup(&pairs)).map(|c| c.ai.expect("a provider").actions)
        };
        let generic = [
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            (
                "TALDRO_AI_ENDPOINT",
                "http://ollama:11434/v1/chat/completions",
            ),
            ("TALDRO_AI_MODEL", "llava"),
        ];
        assert!(
            !actions(&generic).unwrap(),
            "a generic model nobody measured proposes nothing by default"
        );
        let on = [&generic[..], &[("TALDRO_AI_ACTIONS", "on")]].concat();
        assert!(actions(&on).unwrap(), "the operator turns it on");
        let anthropic = [
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "sk-ant-test"),
        ];
        assert!(
            actions(&anthropic).unwrap(),
            "the measured model has actions on by default"
        );
        let off = [&anthropic[..], &[("TALDRO_AI_ACTIONS", "off")]].concat();
        assert!(!actions(&off).unwrap(), "the operator turns it off");
        let bad = [&anthropic[..], &[("TALDRO_AI_ACTIONS", "sometimes")]].concat();
        assert!(
            actions(&bad).is_err(),
            "neither on nor off refuses to start"
        );
    }

    /// A slow local model needs longer than the request timeout (#379): anything from 1 s to
    /// [`MAX_AI_TIMEOUT`] is accepted, and the AI routes' deadlines follow it (`deadline_for`).
    /// Unset is the hosted default, unchanged.
    /// Mutation: keep the old `d >= REQUEST_TIMEOUT` bound -> `60s` is refused and the second
    /// assertion fails. Mutation: drop the upper bound -> `301s` parses and the last one fails.
    #[test]
    fn the_provider_timeout_runs_from_one_second_to_five_minutes() {
        let ok = |v: &str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                ("TALDRO_AI_TIMEOUT", v),
            ]))
        };
        assert_eq!(
            ok("29s").unwrap().ai.unwrap().timeout,
            Duration::from_secs(29)
        );
        assert_eq!(
            ok("60s").unwrap().ai.unwrap().timeout,
            Duration::from_secs(60),
            "a slow local model may take longer than the plain request timeout"
        );
        assert_eq!(ok("5m").unwrap().ai.unwrap().timeout, MAX_AI_TIMEOUT);
        let unset = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
        ]))
        .unwrap();
        assert_eq!(unset.ai.unwrap().timeout, Duration::from_secs(25));
        assert!(ok("0s").is_err());
        assert!(ok("1h").is_err());
        assert!(ok("301s").is_err(), "past MAX_AI_TIMEOUT");
    }

    /// `TALDRO_AI_EXTRA_BODY` is one JSON object that names nothing taldro writes itself, and it
    /// is refused on Anthropic, whose API answers an unknown member with a 400 on every draft.
    /// Mutation: drop the `AI_BODY_RESERVED` check -> `{"model":"x"}` parses and the
    /// `reserved` assertion fails. Mutation: drop the Anthropic refusal -> the last one fails.
    #[test]
    fn the_extra_body_is_one_object_of_members_taldro_does_not_write() {
        let with = |provider: &'static str, v: &'static str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", provider),
                ("TALDRO_AI_API_KEY", "k"),
                (
                    "TALDRO_AI_ENDPOINT",
                    "http://llama:8080/v1/chat/completions",
                ),
                ("TALDRO_AI_MODEL", "qwen"),
                ("TALDRO_AI_EXTRA_BODY", v),
            ]))
        };
        let ok = with(
            "openai-compatible",
            r#"{"chat_template_kwargs":{"enable_thinking":false}}"#,
        )
        .unwrap();
        assert_eq!(
            serde_json::Value::Object(ok.ai.unwrap().extra_body.expect("parsed")),
            serde_json::json!({"chat_template_kwargs":{"enable_thinking":false}})
        );
        assert!(
            with("openai-compatible", "  ")
                .unwrap()
                .ai
                .unwrap()
                .extra_body
                .is_none(),
            "blank is unset"
        );
        let refused = |provider: &'static str, v: &'static str| {
            let err = with(provider, v).expect_err(&format!("{v} must be refused"));
            assert!(
                matches!(err, ConfigError::Invalid("TALDRO_AI_EXTRA_BODY", _)),
                "{err}"
            );
        };
        refused("openai-compatible", "enable_thinking=false");
        refused("openai-compatible", r#"["chat_template_kwargs"]"#);
        refused("openai-compatible", r#"{"model":"x"}"#); // reserved
        refused("openai-compatible", r#"{"messages":[]}"#);
        refused(
            "anthropic",
            r#"{"chat_template_kwargs":{"enable_thinking":false}}"#,
        );
    }

    /// The money settings. Half a price list would put a cost in the ledger that is wrong by the
    /// half nobody configured, which is worse than no cost at all.
    /// Mutation: allow one price alone -> the two `is_err` assertions fail.
    #[test]
    fn the_money_settings_are_read_whole() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
            ("TALDRO_AI_ACCESS", "taste"),
            ("TALDRO_AI_TASTE_ACTIONS", "12"),
            ("TALDRO_AI_TASTE_DAILY_CAP", "300"),
            ("TALDRO_AI_PRICE_INPUT_PER_MTOK", "2"),
            ("TALDRO_AI_PRICE_OUTPUT_PER_MTOK", "10"),
        ]))
        .unwrap();
        let ai = c.ai.expect("a provider");
        assert_eq!(ai.access, AiAccess::Taste);
        assert_eq!(ai.taste_actions, 12);
        assert_eq!(ai.taste_daily_cap, 300);
        assert_eq!(ai.price_input, Some(Price(2_000_000)));
        assert_eq!(ai.price_output, Some(Price(10_000_000)));
        let half = |k: &'static str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                (k, "2"),
            ]))
        };
        assert!(half("TALDRO_AI_PRICE_INPUT_PER_MTOK").is_err());
        assert!(half("TALDRO_AI_PRICE_OUTPUT_PER_MTOK").is_err());
    }

    /// `TALDRO_AI_UNLIMITED_EMAILS` is retired: set, it refuses the start with a sentence naming
    /// what to do instead, whether or not a provider is configured -- a variable
    /// silently ignored would be a trap in a codebase that refuses anything it does not
    /// understand. Blank grants nothing and is ignored.
    /// MUST-RUN mutation: delete the refusal in `ai_config` -> the first `unwrap_err` panics. With
    /// the field gone nothing else reads the variable, so the exemption would vanish in silence.
    #[test]
    fn the_unlimited_list_is_retired_and_refuses_the_boot() {
        let variants: [&[(&str, &str)]; 2] = [
            &[],
            &[
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
            ],
        ];
        for extra in variants {
            let mut pairs = vec![
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_UNLIMITED_EMAILS", "owner@example.com"),
            ];
            pairs.extend_from_slice(extra);
            let err = Config::from_lookup(lookup(&pairs)).unwrap_err();
            assert!(
                matches!(err, ConfigError::Invalid("TALDRO_AI_UNLIMITED_EMAILS", _)),
                "{err}"
            );
            assert!(err.to_string().contains("TALDRO_AI_ACCESS=all"), "{err}");
        }
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_UNLIMITED_EMAILS", "  "),
            ]))
            .is_ok(),
            "blank grants nothing and is ignored"
        );
    }

    /// Every value that has a shape is refused by name when it does not have it. The message
    /// names the variable, because a pod that will not start says only what this error says.
    /// Mutation: drop the `count == 0` guard on `TALDRO_AI_DRAFTS_PER_MIN` -> `"0"` parses and
    /// `assert!(bad("TALDRO_AI_DRAFTS_PER_MIN", "0"))` fails.
    #[test]
    fn malformed_ai_values_are_named() {
        let bad = |key: &'static str, value: &'static str| {
            let err = Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_PROVIDER", "anthropic"),
                ("TALDRO_AI_API_KEY", "k"),
                (key, value),
            ]))
            .expect_err(&format!("{key}={value} must be refused"));
            format!("{err}").contains(key)
        };
        assert!(bad("TALDRO_AI_PROVIDER", "openai"));
        assert!(bad("TALDRO_AI_ENDPOINT", "ollama:11434"));
        assert!(bad("TALDRO_AI_TIMEOUT", "soon"));
        assert!(bad("TALDRO_AI_EXTRA_BODY", "{"));
        assert!(bad("TALDRO_AI_GENERIC", "sometimes"));
        assert!(bad("TALDRO_AI_DRAFTS_PER_MIN", "0"));
        assert!(bad("TALDRO_AI_ASKS_PER_MIN", "0"));
        assert!(bad("TALDRO_AI_ACTIONS_PER_MIN", "0"));
        assert!(bad("TALDRO_AI_ACCESS", "free"));
        assert!(bad("TALDRO_AI_TASTE_ACTIONS", "0"));
        assert!(bad("TALDRO_AI_TASTE_DAILY_CAP", "0"));
        assert!(bad("TALDRO_AI_UNLIMITED_EMAILS", "owner@localhost"));
    }

    /// `TALDRO_AI_IMAGE_MAX_EDGE`: 1280 on a local host unless set, untouched on Anthropic unless
    /// set, `off` sends uploads as they are, and anything else is refused by name. And
    /// `TALDRO_AI_RESPONSE_FORMAT`: `json_object` unless set, `json_schema` on request, anything
    /// else -- and any value on Anthropic -- refused.
    /// Mutation: default Anthropic to 1280 too -> the `anthropic` assertion fails. Mutation: drop
    /// the range check -> `bad("TALDRO_AI_IMAGE_MAX_EDGE", "64")` fails. Mutation: accept any
    /// response format -> `bad("TALDRO_AI_RESPONSE_FORMAT", "json")` fails.
    #[test]
    fn the_image_edge_and_the_response_format_are_read_by_provider() {
        let with = |pairs: &[(&'static str, &'static str)]| {
            let mut all = vec![
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_API_KEY", "k"),
                (
                    "TALDRO_AI_ENDPOINT",
                    "http://llama:8080/v1/chat/completions",
                ),
                ("TALDRO_AI_MODEL", "qwen"),
            ];
            all.extend_from_slice(pairs);
            Config::from_lookup(lookup(&all)).map(|c| c.ai.expect("AI on"))
        };
        let local = with(&[("TALDRO_AI_PROVIDER", "openai-compatible")]).unwrap();
        assert_eq!(local.image_max_edge, Some(DEFAULT_AI_IMAGE_MAX_EDGE));
        assert_eq!(local.response_format, AiResponseFormat::JsonObject);
        let anthropic = with(&[("TALDRO_AI_PROVIDER", "anthropic")]).unwrap();
        assert_eq!(
            anthropic.image_max_edge, None,
            "Anthropic's behaviour is unchanged unless the operator asks"
        );
        let set = with(&[
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_IMAGE_MAX_EDGE", "1568"),
        ])
        .unwrap();
        assert_eq!(set.image_max_edge, Some(1568));
        let off = with(&[
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            ("TALDRO_AI_IMAGE_MAX_EDGE", "off"),
        ])
        .unwrap();
        assert_eq!(off.image_max_edge, None);
        let schema = with(&[
            ("TALDRO_AI_PROVIDER", "openai-compatible"),
            ("TALDRO_AI_RESPONSE_FORMAT", "json_schema"),
        ])
        .unwrap();
        assert_eq!(schema.response_format, AiResponseFormat::JsonSchema);

        let bad = |provider: &'static str, key: &'static str, value: &'static str| {
            let err = with(&[("TALDRO_AI_PROVIDER", provider), (key, value)])
                .expect_err(&format!("{key}={value} must be refused on {provider}"));
            matches!(err, ConfigError::Invalid(k, _) if k == key)
        };
        assert!(bad("openai-compatible", "TALDRO_AI_IMAGE_MAX_EDGE", "64"));
        assert!(bad("openai-compatible", "TALDRO_AI_IMAGE_MAX_EDGE", "8000"));
        assert!(bad("openai-compatible", "TALDRO_AI_IMAGE_MAX_EDGE", "big"));
        assert!(bad(
            "openai-compatible",
            "TALDRO_AI_RESPONSE_FORMAT",
            "json"
        ));
        assert!(bad("anthropic", "TALDRO_AI_RESPONSE_FORMAT", "json_schema"));
    }

    /// Embeddings are a local feature and are ON by default: a server that has items can search
    /// them by meaning whether or not anybody configured a provider. The switch is top level and
    /// not part of the AI block for exactly that reason -- see the plan's decided question 4.
    /// Mutation: read `TALDRO_EMBEDDINGS` inside `ai_config` -> the third assertion fails,
    /// because a config with no provider has no AI block to read it from.
    #[test]
    fn embeddings_are_on_by_default_and_are_not_part_of_the_ai_block() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.embeddings, "on unless the operator says otherwise");
        assert_eq!(
            c.embeddings_dir,
            std::path::PathBuf::from("/usr/share/taldro/models/multilingual-e5-small")
        );
        assert!(c.ai.is_none(), "and none of this needed a provider");

        let off = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_EMBEDDINGS", "off"),
        ]))
        .unwrap();
        assert!(!off.embeddings);

        let moved = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_EMBEDDINGS_DIR", "/srv/model"),
        ]))
        .unwrap();
        assert_eq!(moved.embeddings_dir, std::path::PathBuf::from("/srv/model"));

        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_EMBEDDINGS", "yes"),
            ]))
            .is_err(),
            "`on` or `off`, and nothing that looks like either"
        );
    }

    /// Threads are the person's words kept on this server, so how long they are kept is the
    /// operator's to set, and `0` means for ever -- the same shape `TALDRO_TRASH_RETENTION_DAYS`
    /// already has, so an operator learns the convention once.
    /// Mutation: default to `0` -> the first assertion reads 0 and fails.
    #[test]
    fn thread_retention_is_thirty_days_and_zero_means_for_ever() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.ai_thread_retention_days, 30);
        let forever = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_AI_THREAD_RETENTION_DAYS", "0"),
        ]))
        .unwrap();
        assert_eq!(forever.ai_thread_retention_days, 0);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_AI_THREAD_RETENTION_DAYS", "a month"),
            ]))
            .is_err()
        );
    }

    /// Paid plans are gone (2026-12-22): each retired `TALDRO_PLAN_*` variable, set, refuses the
    /// start and names itself, so an operator upgrading with a plan key learns it does nothing
    /// rather than believing it still grants something. Blank is unset and boots. Off demo there
    /// is no item cap at all -- the old Free limit of 2 000 is gone with the plans.
    /// MUST-RUN mutation: make `refuse_retired_plan_vars` return `Ok(())` at once -> the first
    /// `unwrap_err` panics.
    #[test]
    fn the_plan_variables_are_retired_and_nothing_caps_items() {
        for key in RETIRED_PLAN_VARS {
            let err = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x"), (key, "x")]))
                .unwrap_err();
            assert!(
                matches!(err, ConfigError::Invalid(k, _) if k == key),
                "{err}"
            );
            assert!(err.to_string().contains("no paid plans"), "{err}");
            let blank =
                Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x"), (key, "  ")]))
                    .expect("blank is unset");
            assert_eq!(blank.item_limit, None);
        }
    }

    // ---- Demo mode (docs/superpowers/specs/2026-10-13-demo-instance-design.md, D2) ----

    const DB: (&str, &str) = ("DATABASE_URL", "postgres://x");

    #[test]
    fn demo_is_off_by_default() {
        let c = Config::from_lookup(lookup(&[DB])).unwrap();
        assert_eq!(c.demo, None);
        assert_eq!(c.item_limit, None);
        let off = Config::from_lookup(lookup(&[DB, ("TALDRO_DEMO", "off")])).unwrap();
        assert_eq!(off.demo, None);
    }

    #[test]
    fn demo_on_reads_the_three_numbers() {
        let c = Config::from_lookup(lookup(&[
            DB,
            ("TALDRO_DEMO", "on"),
            ("TALDRO_DEMO_STARTS_PER_HOUR", "7"),
        ]))
        .unwrap();
        assert_eq!(
            c.demo,
            Some(DemoConfig {
                starts_per_hour: 7,
                starts_per_day: 200,
                live_guests: 25,
            })
        );
        let zero = Config::from_lookup(lookup(&[
            DB,
            ("TALDRO_DEMO", "on"),
            ("TALDRO_DEMO_LIVE_GUESTS", "0"),
        ]))
        .unwrap_err();
        assert!(
            matches!(zero, ConfigError::Invalid("TALDRO_DEMO_LIVE_GUESTS", _)),
            "{zero}"
        );
    }

    /// MC3. Mutation: delete the SMTP refusal in `demo_config` -> the config parses and the
    /// `Err` match fails.
    #[test]
    fn demo_refuses_smtp() {
        let err = Config::from_lookup(lookup(&[
            DB,
            ("TALDRO_DEMO", "on"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
            ("TALDRO_SMTP_FROM", "taldro <noreply@example.com>"),
            ("TALDRO_PUBLIC_UI_URL", "https://demo.example.com"),
        ]))
        .unwrap_err();
        assert!(
            matches!(err, ConfigError::Invalid("TALDRO_DEMO", _)),
            "{err}"
        );
    }

    /// MC1 (must-run). Mutation: delete the `access != Taste` refusal in `demo_config` -> the
    /// config parses with `TALDRO_AI_ACCESS` unset (= `all`) and the `Err` match fails.
    #[test]
    fn demo_refuses_ai_access_all() {
        let err = Config::from_lookup(lookup(&[
            DB,
            ("TALDRO_DEMO", "on"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
        ]))
        .unwrap_err();
        assert!(
            matches!(err, ConfigError::Invalid("TALDRO_AI_ACCESS", _)),
            "{err}"
        );
    }

    #[test]
    fn demo_allows_taste() {
        let c = Config::from_lookup(lookup(&[
            DB,
            ("TALDRO_DEMO", "on"),
            ("TALDRO_AI_PROVIDER", "anthropic"),
            ("TALDRO_AI_API_KEY", "k"),
            ("TALDRO_AI_ACCESS", "taste"),
            ("TALDRO_AI_TASTE_ACTIONS", "3"),
        ]))
        .unwrap();
        assert!(c.demo.is_some());
        assert_eq!(c.ai.as_ref().map(|a| a.access), Some(AiAccess::Taste));
    }

    #[test]
    fn demo_allows_no_ai() {
        let c = Config::from_lookup(lookup(&[DB, ("TALDRO_DEMO", "on")])).unwrap();
        assert!(c.demo.is_some());
        assert!(c.ai.is_none());
    }

    #[test]
    fn demo_rejects_yes() {
        let err = Config::from_lookup(lookup(&[DB, ("TALDRO_DEMO", "yes")])).unwrap_err();
        assert!(
            matches!(err, ConfigError::Invalid("TALDRO_DEMO", _)),
            "{err}"
        );
    }

    /// MC4. Mutation: `item_limit: None` in the demo branch -> no cap, not 60.
    #[test]
    fn demo_sets_the_item_limit() {
        let c = Config::from_lookup(lookup(&[DB, ("TALDRO_DEMO", "on")])).unwrap();
        assert_eq!(c.item_limit, Some(60));
        assert_eq!(c.item_limit, Some(crate::demo::DEMO_ITEMS));
    }

    #[test]
    fn backups_are_off_unless_a_directory_is_set_and_default_to_daily_keeping_seven() {
        let off = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(off.backup, None);
        let empty = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_BACKUP_DIR", " "),
        ]))
        .unwrap();
        assert_eq!(
            empty.backup, None,
            "empty is how compose passes an unset value"
        );
        let on = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_BACKUP_DIR", "/var/lib/taldro/backups"),
        ]))
        .unwrap();
        assert_eq!(
            on.backup,
            Some(BackupConfig {
                dir: "/var/lib/taldro/backups".into(),
                interval: Duration::from_secs(86_400),
                keep: 7,
                min_free_bytes: MIN_BACKUP_FREE_BYTES,
            })
        );
    }

    #[test]
    fn a_backup_interval_under_a_minute_or_a_keep_of_zero_refuses_to_start() {
        let with = |k: &'static str, v: &'static str| {
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_BACKUP_DIR", "/b"),
                (k, v),
            ]))
        };
        assert!(with("TALDRO_BACKUP_INTERVAL", "59s").is_err());
        assert_eq!(
            with("TALDRO_BACKUP_INTERVAL", "1m")
                .unwrap()
                .backup
                .unwrap()
                .interval,
            Duration::from_secs(60)
        );
        assert!(with("TALDRO_BACKUP_INTERVAL", "daily").is_err());
        assert!(with("TALDRO_BACKUP_KEEP", "0").is_err());
        assert_eq!(
            with("TALDRO_BACKUP_KEEP", "3")
                .unwrap()
                .backup
                .unwrap()
                .keep,
            3
        );
    }
}
