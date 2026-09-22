//! The plan key: `taldro-plan-v1.<base64url payload>.<base64url Ed25519 signature>`.
//!
//! One line, no padding, only the base64url alphabet plus two dots and the literal prefix, so a key
//! survives a mail body, a `.env` file, a Kubernetes Secret and a text field. The version prefix
//! *is* the algorithm and it is compared as a literal, which is why the whole `alg`-confusion
//! family of JWT bugs cannot happen here; the payload is plain JSON a customer can read with
//! `base64 -d` and no tool, which matters while keys are mailed by hand.
//!
//! This module is pure and total. It reads no clock (`status` takes `now`), no environment
//! (`parse_pubkeys` takes the string the caller read), no file and no database; every input is a
//! `Result` and no input can panic it. The result is worth caching by `jti` -- but caching a pure
//! function is the caller's business, and it is `AppState`'s.
//!
//! The numbers a plan grants (`seats`, `items`, `ai`) are CLAIMS, not constants. There is no plan
//! table in this file and there must never be one: a working number that needs a release to change
//! is not a working number.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use time::{Duration, OffsetDateTime};

/// The literal every v1 key starts with. Compared, never parsed.
pub const PREFIX: &str = "taldro-plan-v1.";
/// The `v` claim a v1 key carries. The prefix and this field must agree.
const VERSION: u8 = 1;
/// Longer than any key this format can produce (a Teams key is about 380 characters). The bound is
/// here so that a megabyte of text costs a length check rather than an allocation.
const MAX_KEY_BYTES: usize = 4096;
/// The spec's range check on `grace_days`: a grace is weeks, not years.
const MAX_GRACE_DAYS: u16 = 90;

/// Everything that can be wrong with a key, one variant per answer a client gets.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum KeyError {
    /// A `taldro-plan-v2.` key on a v1 server, or a payload whose `v` is not 1.
    #[error("this key was issued for a newer taldro")]
    UnknownVersion,
    /// The string is not a key at all: the shape, the base64 or the JSON is wrong.
    #[error("the key is malformed: {0}")]
    Malformed(&'static str),
    /// The JSON parsed and the signature held, but a claim is missing, mistyped or out of range.
    #[error("the key's claims are invalid: {0}")]
    Claims(String),
    /// Signed with a key id this build does not trust.
    #[error("no public key is trusted under the id {0:?}")]
    UnknownKid(String),
    /// Signed with a key we trust the id of, by something that is not it.
    #[error("the signature does not match the payload")]
    Signature,
}

impl KeyError {
    /// The `details.reason` the API answers with. An unknown key id and a bad signature answer the
    /// same one on purpose: both mean "we do not trust what signed this", the customer can act on
    /// neither differently, and the spec's error table has no third code.
    pub fn reason(&self) -> &'static str {
        match self {
            KeyError::UnknownVersion => "plan_key_unknown_version",
            KeyError::Malformed(_) | KeyError::Claims(_) => "plan_key_malformed",
            KeyError::UnknownKid(_) | KeyError::Signature => "plan_key_signature",
        }
    }
}

/// The three plans a key can carry. `Free` is not one of them: Free is the absence of a key.
///
/// The derived `Ord` is the spec's plan rank -- Home < Teams < Enterprise -- which is what decides
/// which of several plans covers an inventory. Do not reorder the variants.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, serde::Serialize, serde::Deserialize,
)]
#[serde(rename_all = "lowercase")]
pub enum Plan {
    Home,
    Teams,
    Enterprise,
}

impl Plan {
    pub fn as_str(self) -> &'static str {
        match self {
            Plan::Home => "home",
            Plan::Teams => "teams",
            Plan::Enterprise => "enterprise",
        }
    }
}

/// The billing period that was PAID, which is what decides the AI unlock: a year is one period and
/// grants twelve months of actions on day one.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Period {
    Month,
    Year,
}

impl Period {
    pub fn as_str(self) -> &'static str {
        match self {
            Period::Month => "month",
            Period::Year => "year",
        }
    }
}

/// What the key buys of taldro's AI. `None` on the claim means it buys none at all.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Ai {
    /// Actions per seat per month, even when `period` is `year`; a year grants twelve times it.
    pub per_seat: u32,
    /// One bucket for the plan (Teams), or one bucket per seat-holder (Home).
    pub pooled: bool,
    /// Whether this key may buy AI from taldro's gateway on a self-hosted server.
    pub gateway: bool,
}

/// The v1 claim set, in the order the payload writes it.
///
/// `seats` and `items` of `0` mean unlimited (Enterprise). `sub` is the customer and is stable
/// across renewals -- everything that must survive one is keyed by it -- while `jti` is this key
/// and is new on every issue. Unknown fields are ignored: a v1 key that gains a field a future
/// release adds keeps working on today's binary.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Claims {
    pub v: u8,
    pub iss: String,
    pub kid: String,
    pub jti: String,
    pub sub: String,
    pub name: String,
    pub plan: Plan,
    pub seats: u32,
    pub items: u32,
    #[serde(default)]
    pub ai: Option<Ai>,
    pub period: Period,
    #[serde(with = "time::serde::rfc3339")]
    pub nbf: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub exp: OffsetDateTime,
    pub grace_days: u16,
    #[serde(default)]
    pub prev: Option<String>,
}

/// Where `now` falls in the key's term. The names are the ones `GET /me/plan` answers with.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Status {
    NotYetValid,
    Active,
    Grace,
    Lapsed,
}

impl Status {
    pub fn as_str(self) -> &'static str {
        match self {
            Status::NotYetValid => "not_yet_valid",
            Status::Active => "active",
            Status::Grace => "grace",
            Status::Lapsed => "lapsed",
        }
    }
}

/// The first instant at which the plan is no longer honoured: `exp` plus the key's own grace.
///
/// Fallible, because `+` on an `OffsetDateTime` PANICS on overflow and `exp` is a number somebody
/// else wrote: a key with an `exp` near the end of the calendar plus ninety days of grace is an
/// arithmetic overflow, and a panic in a request path is a 500 where a typed refusal belongs.
/// [`check`] calls this, so `verify` refuses such a key and nothing downstream can meet one.
pub fn grace_until(claims: &Claims) -> Result<OffsetDateTime, KeyError> {
    claims
        .exp
        .checked_add(Duration::days(i64::from(claims.grace_days)))
        .ok_or_else(|| {
            KeyError::Claims("exp plus grace_days is beyond the end of the calendar".to_owned())
        })
}

/// Which of the four states `now` is in. The clock is the caller's -- the server's, in production,
/// with no skew allowance: a server whose clock is badly wrong is the operator's problem and this
/// module does not try to detect it.
///
/// In grace NOTHING changes: seats, items and AI work exactly as they did. The grace is a fortnight
/// in which an invoice is paid, not a degraded mode.
pub fn status(claims: &Claims, now: OffsetDateTime) -> Status {
    if now < claims.nbf {
        Status::NotYetValid
    } else if now < claims.exp {
        Status::Active
    } else {
        // A key whose grace end cannot be represented is not honoured past `exp`. `verify` refuses
        // one, so this arm is unreachable through any key a server accepted; it exists because
        // `status` takes a `Claims` and must be total for every one of them.
        match grace_until(claims) {
            Ok(end) if now < end => Status::Grace,
            _ => Status::Lapsed,
        }
    }
}

/// The public keys this build trusts, in the same `kid:base64url[,kid:base64url…]` syntax as
/// `TALDRO_PLAN_PUBKEYS` -- one syntax, one parser, and one line for `keygen` to print.
///
/// `2026a` signs today's keys; `2026b` is the rotation rehearsal -- compiled in and trusted, with
/// nothing issued under it until `2026a` is retired. Both private halves exist only in Bitwarden
/// ("AI Access", Lobster) and have never been in this repository, in CI, in an image or on the
/// build host. No TEST key is ever added here: a key committed here is trusted by every release.
///
/// Rotation, in order: generate the new kid with the tool; add it here and RELEASE; only then issue
/// keys signed with it; keep the old kid here until every key it signed has passed `exp +
/// grace_days`; remove it in a later release.
const BUILTIN: &str = "2026a:8dhJKn6boS3mVQbQLg-2Qp0FRoBHcfaTt10A0SZvpIM,2026b:KOVYqrPHRxWe4N4rN2ZxhtLmMjmfsq6XM_YZQcKbf9Y";

/// One Ed25519 public key and the id keys name it by.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PublicKey {
    pub kid: String,
    pub bytes: [u8; 32],
}

/// Everything that can be wrong with a public key list. The messages are written to read well
/// after `TALDRO_PLAN_PUBKEYS is invalid: `, which is how the API will refuse to start on one.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum PubkeyError {
    #[error("{0:?} is not `kid:base64url-public-key`")]
    Shape(String),
    #[error("the key id {0:?} is not one to sixteen characters of a-z, 0-9 or -")]
    Kid(String),
    #[error("the key for {0:?} is not base64url without padding")]
    Base64(String),
    #[error("the key for {0:?} is {1} bytes, and an Ed25519 public key is 32")]
    Length(String, usize),
    #[error("the key id {0:?} appears twice")]
    Duplicate(String),
}

/// `kid:base64url[,kid:base64url…]` into keys. Pure: the caller read the string, from the
/// environment or from `BUILTIN`, and this function never looks at either.
pub fn parse_pubkeys(raw: &str) -> Result<Vec<PublicKey>, PubkeyError> {
    let mut out: Vec<PublicKey> = Vec::new();
    for entry in raw.split(',') {
        let entry = entry.trim();
        if entry.is_empty() {
            // An unset variable, an empty one and a trailing comma all mean "no more keys".
            continue;
        }
        let (kid, encoded) = entry
            .split_once(':')
            .ok_or_else(|| PubkeyError::Shape(entry.to_owned()))?;
        let (kid, encoded) = (kid.trim(), encoded.trim());
        if kid.is_empty() || encoded.is_empty() {
            return Err(PubkeyError::Shape(entry.to_owned()));
        }
        let kid_is_named_well = kid.len() <= 16
            && kid
                .chars()
                .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-');
        if !kid_is_named_well {
            return Err(PubkeyError::Kid(kid.to_owned()));
        }
        let decoded = URL_SAFE_NO_PAD
            .decode(encoded)
            .map_err(|_| PubkeyError::Base64(kid.to_owned()))?;
        let bytes: [u8; 32] = decoded
            .as_slice()
            .try_into()
            .map_err(|_| PubkeyError::Length(kid.to_owned(), decoded.len()))?;
        if out.iter().any(|k| k.kid == kid) {
            return Err(PubkeyError::Duplicate(kid.to_owned()));
        }
        out.push(PublicKey {
            kid: kid.to_owned(),
            bytes,
        });
    }
    Ok(out)
}

/// The keys a verification trusts, in precedence order.
#[derive(Debug, Clone, Default)]
pub struct Verifier {
    keys: Vec<PublicKey>,
}

impl Verifier {
    pub fn new(keys: Vec<PublicKey>) -> Verifier {
        Verifier { keys }
    }

    /// What this build trusts on its own, with nothing configured. `expect` is safe and is proved
    /// safe by `the_built_in_list_parses_and_its_kids_are_unique`: the argument is a literal in
    /// this file, so a bad paste is a failing test and never a failing boot.
    pub fn builtin() -> Verifier {
        Verifier::new(parse_pubkeys(BUILTIN).expect("the built-in public key list is a literal"))
    }

    /// The built-in list plus the operator's extras. A build ALWAYS trusts its own list first: an
    /// extra key with a built-in kid is ignored, never substituted.
    pub fn extended(&self, extra: Vec<PublicKey>) -> Verifier {
        let mut keys = self.keys.clone();
        for key in extra {
            if !keys.iter().any(|k| k.kid == key.kid) {
                keys.push(key);
            }
        }
        Verifier { keys }
    }

    pub fn get(&self, kid: &str) -> Option<&PublicKey> {
        self.keys.iter().find(|k| k.kid == kid)
    }

    pub fn kids(&self) -> impl Iterator<Item = &str> {
        self.keys.iter().map(|k| k.kid.as_str())
    }

    pub fn is_empty(&self) -> bool {
        self.keys.is_empty()
    }
}

/// A key whose signature held and whose claims are in range.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Verified {
    pub claims: Claims,
    /// The key as it will be stored: the input with every whitespace character removed.
    pub key: String,
}

impl Verified {
    pub fn status(&self, now: OffsetDateTime) -> Status {
        status(&self.claims, now)
    }
}

/// The code points a submitted key may carry that are not part of it and are not
/// `char::is_whitespace`: the byte-order mark and the three zero-width joiners (#328).
///
/// A key travels through mail, a chat window and a clipboard before it reaches
/// `POST /me/plan/redeem`, and every one of those can leave an invisible behind -- a BOM in front
/// of a pasted line, a zero-width space a word-wrapping editor inserted. The alphabet is base64url
/// plus two dots and a literal prefix, so none of these can be part of a good key and removing
/// them cannot damage one. The clients strip too; that is a convenience, and THIS is the rule.
const INVISIBLE: [char; 4] = ['\u{FEFF}', '\u{200B}', '\u{200C}', '\u{200D}'];

/// Whether a code point is dropped before a key is read: every Unicode whitespace code point, and
/// the four of [`INVISIBLE`].
fn strippable(c: char) -> bool {
    c.is_whitespace() || INVISIBLE.contains(&c)
}

/// Turn a key string into claims, or into a typed refusal. Total: no input panics this function.
///
/// The order is the spec's, and the order is the security: the prefix is compared as a literal, the
/// two segments are decoded, the key id is read from the payload ONLY to choose a public key with,
/// the signature is checked over the payload segment's own bytes, and only then is anything the
/// payload says believed -- which is why the range checks are last.
pub fn verify(raw: &str, keys: &Verifier) -> Result<Verified, KeyError> {
    // FIRST, on the RAW input, before a single byte of it is copied. The whitespace strip below
    // allocates a `String` the size of what it is given, so a megabyte of spaces checked after it
    // would be a megabyte allocated and walked for a caller who sent no key at all. The review
    // moved this check below the strip and all eighteen tests stayed green;
    // `a_megabyte_of_whitespace_is_refused_before_it_is_normalised` is what now goes red.
    if raw.len() > MAX_KEY_BYTES {
        return Err(KeyError::Malformed(
            "the key is longer than any key this format produces",
        ));
    }
    // Mail clients wrap long lines; the alphabet contains no whitespace, so removing all of it
    // cannot damage a good key and saves every caller a trimming rule of its own.
    let key: String = raw.chars().filter(|&c| !strippable(c)).collect();

    let rest = match key.strip_prefix(PREFIX) {
        Some(rest) => rest,
        None if key.starts_with("taldro-plan-v") => return Err(KeyError::UnknownVersion),
        None => return Err(KeyError::Malformed("this is not a taldro plan key")),
    };

    let mut segments = rest.split('.');
    let (payload, signature) = match (segments.next(), segments.next(), segments.next()) {
        (Some(payload), Some(signature), None) if !payload.is_empty() && !signature.is_empty() => {
            (payload, signature)
        }
        _ => {
            return Err(KeyError::Malformed(
                "a key is a prefix, a payload and a signature",
            ));
        }
    };

    let payload_bytes = URL_SAFE_NO_PAD
        .decode(payload)
        .map_err(|_| KeyError::Malformed("the payload is not base64url without padding"))?;
    let signature_bytes = URL_SAFE_NO_PAD
        .decode(signature)
        .map_err(|_| KeyError::Malformed("the signature is not base64url without padding"))?;
    if signature_bytes.len() != 64 {
        return Err(KeyError::Malformed("an Ed25519 signature is 64 bytes"));
    }

    /// Read out of the payload BEFORE anything in it is trusted, and used for nothing but choosing
    /// a public key. A wrong guess here costs a signature check that then fails.
    #[derive(serde::Deserialize)]
    struct Header {
        v: u8,
        kid: String,
    }
    let header: Header = serde_json::from_slice(&payload_bytes)
        .map_err(|_| KeyError::Malformed("the payload is not a v1 claim set"))?;
    if header.v != VERSION {
        return Err(KeyError::UnknownVersion);
    }
    let public = keys
        .get(&header.kid)
        .ok_or_else(|| KeyError::UnknownKid(header.kid.clone()))?;

    ring::signature::UnparsedPublicKey::new(&ring::signature::ED25519, public.bytes.as_slice())
        .verify(payload.as_bytes(), &signature_bytes)
        .map_err(|_| KeyError::Signature)?;

    let claims: Claims =
        serde_json::from_slice(&payload_bytes).map_err(|e| KeyError::Claims(e.to_string()))?;
    check(&claims)?;
    Ok(Verified { claims, key })
}

/// The claim ranges, checked after the signature. `seats`, `items`, `grace_days` and `ai.per_seat`
/// cannot be negative because they are unsigned -- serde refuses `-1` before this function is
/// reached -- so what is left is the arithmetic that has to hold and the strings that have to be
/// there.
fn check(c: &Claims) -> Result<(), KeyError> {
    let bad = |message: &str| Err(KeyError::Claims(message.to_owned()));
    if c.v != VERSION {
        return Err(KeyError::UnknownVersion);
    }
    if c.iss != "taldro" {
        return bad("iss is not taldro");
    }
    if c.kid.is_empty() || c.jti.is_empty() || c.sub.is_empty() {
        return bad("kid, jti and sub are required");
    }
    if c.jti.len() > 64 || c.sub.len() > 64 || c.kid.len() > 16 {
        return bad("kid, jti and sub are short identifiers");
    }
    if c.name.trim().is_empty() || c.name.chars().count() > 200 {
        return bad("name is one to two hundred characters");
    }
    if c.nbf >= c.exp {
        return bad("nbf is not before exp");
    }
    if c.grace_days > MAX_GRACE_DAYS {
        return bad("grace_days is at most ninety");
    }
    // Checked here rather than left to the caller: every path that asks when the grace ends goes
    // through a `Verified`, so refusing the key is the one place that makes the answer total.
    grace_until(c)?;
    if let Some(prev) = &c.prev
        && (prev.is_empty() || prev.len() > 64)
    {
        return bad("prev is a key id");
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::datetime;

    /// The Teams key from the spec's claim example, as a value.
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

    /// The payload is plain JSON a customer can read with `base64 -d` and no tool, so its field
    /// names are the spec's and nothing is renamed, abbreviated or skipped -- `ai: null` and
    /// `prev: null` are written out, because a customer reading the payload should see that the
    /// key sells no AI rather than wonder whether the field went missing.
    /// Mutation: add `#[serde(skip_serializing_if = "Option::is_none")]` to `ai` -> the
    /// `"ai":null` assertion fails.
    #[test]
    fn the_payload_is_the_specs_json_with_every_field_written_out() {
        let json = serde_json::to_string(&claims()).expect("claims serialise");
        assert!(
            json.starts_with(r#"{"v":1,"iss":"taldro","kid":"test0000","#),
            "{json}"
        );
        assert!(
            json.contains(r#""plan":"teams","seats":8,"items":20000"#),
            "{json}"
        );
        assert!(
            json.contains(r#""ai":{"per_seat":300,"pooled":true,"gateway":true}"#),
            "{json}"
        );
        assert!(json.contains(r#""period":"year""#), "{json}");
        assert!(json.contains(r#""nbf":"2026-10-01T00:00:00Z""#), "{json}");
        assert!(json.contains(r#""grace_days":14,"prev":null}"#), "{json}");

        let mut sold_without_ai = claims();
        sold_without_ai.ai = None;
        let json = serde_json::to_string(&sold_without_ai).expect("claims serialise");
        assert!(json.contains(r#""ai":null"#), "{json}");

        let back: Claims =
            serde_json::from_str(&serde_json::to_string(&claims()).expect("claims serialise"))
                .expect("a payload we wrote reads back");
        assert_eq!(back, claims());
    }

    /// A v1 key that gains a field a future release adds keeps working on today's binary; a v1
    /// key missing one, or carrying one of the wrong type, is an error and never a default.
    /// Mutation: add `#[serde(deny_unknown_fields)]` to `Claims` -> the first assertion fails.
    #[test]
    fn unknown_fields_are_ignored_and_missing_or_mistyped_ones_are_not() {
        let full = serde_json::to_value(claims()).expect("claims serialise");
        let mut extra = full.clone();
        extra["region"] = serde_json::json!("eu");
        extra["ai"]["burst"] = serde_json::json!(10);
        let back: Claims = serde_json::from_value(extra).expect("a v2 field is ignored, not fatal");
        assert_eq!(back, claims(), "and nothing it carried changed a v1 claim");

        for (field, value) in [
            ("seats", serde_json::json!(-1)),
            ("seats", serde_json::json!("8")),
            ("items", serde_json::json!(1.5)),
            ("plan", serde_json::json!("pro")),
            ("period", serde_json::json!("week")),
            ("nbf", serde_json::json!("2026-10-01")),
            ("grace_days", serde_json::json!(-1)),
            ("ai", serde_json::json!({ "pooled": true, "gateway": true })),
        ] {
            let mut bad = full.clone();
            bad[field] = value.clone();
            assert!(
                serde_json::from_value::<Claims>(bad).is_err(),
                "{field} = {value} is not a v1 claim"
            );
        }
        for field in [
            "v",
            "iss",
            "kid",
            "jti",
            "sub",
            "name",
            "plan",
            "seats",
            "items",
            "period",
            "nbf",
            "exp",
            "grace_days",
        ] {
            let mut missing = full.clone();
            missing.as_object_mut().expect("an object").remove(field);
            assert!(
                serde_json::from_value::<Claims>(missing).is_err(),
                "{field} is required"
            );
        }
        // `ai` and `prev` are the two that may be absent entirely: absent means the same as null.
        for field in ["ai", "prev"] {
            let mut missing = full.clone();
            missing.as_object_mut().expect("an object").remove(field);
            assert!(
                serde_json::from_value::<Claims>(missing).is_ok(),
                "{field} may be absent"
            );
        }
    }

    /// **Finding 10.** `exp + Duration::days(grace_days)` PANICS on overflow, and `exp` is a
    /// number somebody else wrote. A key dated near the end of the calendar with ninety days of
    /// grace is an arithmetic overflow -- a 500 out of a request path whose whole job is to answer
    /// a typed refusal.
    /// Mutation: `claims.exp + Duration::days(...)` instead of `checked_add` -> `grace_until`
    /// panics and this test fails with "attempt to add with overflow" instead of its assertion.
    #[test]
    fn a_grace_end_beyond_the_calendar_is_a_typed_refusal_and_never_a_panic() {
        let mut c = claims();
        c.exp = OffsetDateTime::new_utc(
            time::Date::from_calendar_date(9999, time::Month::December, 31).expect("a date"),
            time::Time::MIDNIGHT,
        );
        c.grace_days = MAX_GRACE_DAYS;
        let err = grace_until(&c).expect_err("the end of the calendar is not representable");
        assert!(
            matches!(&err, KeyError::Claims(m) if m.contains("beyond the end of the calendar")),
            "got {err:?}"
        );
        assert_eq!(err.reason(), "plan_key_malformed");
        // Total, not merely fallible: `status` answers for these claims rather than panicking,
        // and it does not honour a plan whose grace cannot be said to end.
        assert_eq!(status(&c, c.exp), Status::Lapsed);
        // And `check` refuses the key, so no `Verified` can carry such claims at all.
        assert!(check(&c).is_err());
    }

    /// The 4 KiB bound is on the RAW input and runs before anything is copied. It was untested:
    /// the review moved it below the whitespace strip and all eighteen tests stayed green -- with
    /// it there, a megabyte of spaces is a megabyte allocated and walked for a caller who sent no
    /// key at all.
    /// Mutation: move the `raw.len() > MAX_KEY_BYTES` check below the `filter(|c| !c
    /// .is_whitespace())` line -> the stripped string is empty, the answer becomes "this is not a
    /// taldro plan key", and the `is longer than` assertion fails.
    #[test]
    fn a_megabyte_of_whitespace_is_refused_before_it_is_normalised() {
        let keys = Verifier::builtin();
        let err = verify(&" ".repeat(1_000_000), &keys).expect_err("a megabyte is not a key");
        assert!(
            matches!(err, KeyError::Malformed(m) if m.contains("is longer than any key")),
            "the length check has to run first, on the raw input: {err:?}"
        );
        // The boundary, both sides of it: the bound is on `raw`, so a key-shaped string of
        // exactly MAX_KEY_BYTES gets past it and fails on its shape instead.
        let at_the_bound = "x".repeat(MAX_KEY_BYTES);
        assert!(
            !matches!(verify(&at_the_bound, &keys),
                Err(KeyError::Malformed(m)) if m.contains("is longer than any key")),
            "the bound is exclusive: exactly MAX_KEY_BYTES is read"
        );
        assert!(matches!(
            verify(&"x".repeat(MAX_KEY_BYTES + 1), &keys),
            Err(KeyError::Malformed(m)) if m.contains("is longer than any key")
        ));
    }

    /// The four states of the spec's expiry table, and the boundaries between them, which is where
    /// money changes hands: `nbf` is inside the term, `exp` is the first instant of the grace, and
    /// `exp + grace_days` is the first instant of the lapse.
    /// MUST-RUN mutations: (2) `now < claims.exp` -> `true` in `status` -> the `exp` assertion
    /// fails; (3) `now < grace_until(claims)` -> `now <= grace_until(claims)` -> the
    /// "one second past the grace" assertion fails.
    #[test]
    fn the_status_walks_not_yet_valid_active_grace_lapsed() {
        let c = claims();
        assert_eq!(
            grace_until(&c).expect("a representable grace end"),
            datetime!(2027-10-15 0:00 UTC),
            "exp plus fourteen days"
        );

        assert_eq!(
            status(&c, datetime!(2026-09-30 23:59:59 UTC)),
            Status::NotYetValid
        );
        assert_eq!(
            status(&c, c.nbf),
            Status::Active,
            "nbf itself is inside the term"
        );
        assert_eq!(
            status(&c, datetime!(2027-09-30 23:59:59 UTC)),
            Status::Active
        );
        assert_eq!(
            status(&c, c.exp),
            Status::Grace,
            "exp itself is already the grace"
        );
        assert_eq!(
            status(&c, datetime!(2027-10-14 23:59:59 UTC)),
            Status::Grace
        );
        assert_eq!(
            status(&c, grace_until(&c).expect("a representable grace end")),
            Status::Lapsed,
            "the grace ends exactly here"
        );
        assert_eq!(
            status(
                &c,
                grace_until(&c).expect("a representable grace end") + Duration::seconds(1),
            ),
            Status::Lapsed
        );

        // A key sold with no grace at all lapses the instant it expires.
        let mut no_grace = claims();
        no_grace.grace_days = 0;
        assert_eq!(status(&no_grace, no_grace.exp), Status::Lapsed);

        assert_eq!(Status::NotYetValid.as_str(), "not_yet_valid");
        assert_eq!(Status::Active.as_str(), "active");
        assert_eq!(Status::Grace.as_str(), "grace");
        assert_eq!(Status::Lapsed.as_str(), "lapsed");
    }

    /// The plan rank the spec's "the strongest plan covers the inventory" rule reads, derived once
    /// here rather than written a second time where it is used.
    /// Mutation: swap `Teams` and `Home` in the enum -> the ordering assertion fails.
    #[test]
    fn a_plan_orders_by_strength_and_words_itself() {
        assert!(Plan::Home < Plan::Teams && Plan::Teams < Plan::Enterprise);
        assert_eq!(Plan::Home.as_str(), "home");
        assert_eq!(Plan::Teams.as_str(), "teams");
        assert_eq!(Plan::Enterprise.as_str(), "enterprise");
        assert_eq!(Period::Month.as_str(), "month");
        assert_eq!(Period::Year.as_str(), "year");
    }

    /// Every failure a client can provoke has a reason the API answers with, and the two that mean
    /// "we do not trust what signed this" answer the same one: a customer must not be able to tell
    /// an unknown key id from a bad signature, and the spec's error table has no third code.
    /// Mutation: give `UnknownKid` its own reason string -> the last assertion fails.
    #[test]
    fn every_failure_carries_the_reason_the_api_answers_with() {
        assert_eq!(
            KeyError::UnknownVersion.reason(),
            "plan_key_unknown_version"
        );
        assert_eq!(KeyError::Malformed("x").reason(), "plan_key_malformed");
        assert_eq!(
            KeyError::Claims("x".to_owned()).reason(),
            "plan_key_malformed"
        );
        assert_eq!(KeyError::Signature.reason(), "plan_key_signature");
        assert_eq!(
            KeyError::UnknownKid("2026z".to_owned()).reason(),
            "plan_key_signature"
        );
    }

    /// One syntax for the built-in list and for `TALDRO_PLAN_PUBKEYS`, so `keygen` prints one line
    /// that can be pasted into either. Every way of getting it wrong is named, because the operator
    /// reading the error is holding a key they cannot use and needs to know which half is wrong.
    /// Mutation: accept a key of any length -> the `Length` assertion fails.
    #[test]
    fn the_public_key_list_is_kid_colon_base64url() {
        let a = URL_SAFE_NO_PAD.encode([1u8; 32]);
        let b = URL_SAFE_NO_PAD.encode([2u8; 32]);

        let keys = parse_pubkeys(&format!("2026a:{a},2026b:{b}")).expect("two good keys");
        assert_eq!(keys.len(), 2);
        assert_eq!(keys[0].kid, "2026a");
        assert_eq!(keys[0].bytes, [1u8; 32]);
        assert_eq!(keys[1].kid, "2026b");

        // Whitespace around the entries survives a copy out of a mail or a values file.
        let keys = parse_pubkeys(&format!("  2026a:{a} , 2026b:{b}  ")).expect("trimmed");
        assert_eq!(keys.len(), 2);

        // An unset variable and an empty one are the same thing: no extra keys.
        assert_eq!(parse_pubkeys("").expect("empty is no keys"), vec![]);
        assert_eq!(parse_pubkeys("   ").expect("blank is no keys"), vec![]);

        assert!(
            matches!(parse_pubkeys(&a), Err(PubkeyError::Shape(_))),
            "no kid"
        );
        assert!(
            matches!(parse_pubkeys("2026a:"), Err(PubkeyError::Shape(_))),
            "no key"
        );
        assert!(matches!(
            parse_pubkeys(&format!("2026 a:{a}")),
            Err(PubkeyError::Kid(_))
        ));
        assert!(matches!(
            parse_pubkeys(&format!("2026A:{a}")),
            Err(PubkeyError::Kid(_))
        ));
        assert!(matches!(
            parse_pubkeys("2026a:not base64!"),
            Err(PubkeyError::Base64(_))
        ));
        assert!(matches!(
            parse_pubkeys(&format!("2026a:{}", URL_SAFE_NO_PAD.encode([1u8; 31]))),
            Err(PubkeyError::Length(_, 31))
        ));
        assert!(matches!(
            parse_pubkeys(&format!("2026a:{a},2026a:{b}")),
            Err(PubkeyError::Duplicate(_))
        ));
        // A padded key is a paste from the wrong tool and is refused rather than half-read.
        assert!(matches!(
            parse_pubkeys("2026a:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="),
            Err(PubkeyError::Base64(_))
        ));
    }

    /// The built-in list is what a self-hosted server verifies with, offline, with nothing to
    /// configure. This test is the only thing standing between a typo in a pasted key and a
    /// release that trusts nobody -- or, worse, that panics at startup.
    /// Mutation: make `Verifier::builtin` return `Verifier::new(vec![])` regardless -> the kid
    /// count assertion fails once Task 12 has filled the list.
    #[test]
    fn the_built_in_list_parses_and_its_kids_are_unique() {
        let parsed = parse_pubkeys(BUILTIN).expect("the built-in public key list parses");
        let builtin = Verifier::builtin();
        assert_eq!(builtin.kids().count(), parsed.len());
        for key in &parsed {
            assert_eq!(builtin.get(&key.kid).map(|k| k.bytes), Some(key.bytes));
        }
        assert!(builtin.get("nobody").is_none());
    }

    /// The production key ids this build trusts. A release may only ADD one: removing a kid while
    /// keys it signed are still inside `exp + grace_days` would refuse a paying customer's key, and
    /// this assertion is what makes that a deliberate edit rather than a merge accident.
    /// Mutation: empty `BUILTIN` -> this test fails on the kid list.
    #[test]
    fn this_build_trusts_the_production_key_ids() {
        let builtin = Verifier::builtin();
        assert_eq!(builtin.kids().collect::<Vec<_>>(), vec!["2026a", "2026b"]);
        assert!(builtin.get("2026a").is_some_and(|k| k.bytes != [0u8; 32]));
        assert!(builtin.get("2026b").is_some_and(|k| k.bytes != [0u8; 32]));
        assert_ne!(
            builtin.get("2026a").expect("2026a is trusted").bytes,
            builtin.get("2026b").expect("2026b is trusted").bytes,
            "two ids, two pairs"
        );
    }

    /// `TALDRO_PLAN_PUBKEYS` adds keys; it never replaces one. An operator who could swap the
    /// built-in key could sign their own plans -- which, as the spec says plainly, they can do by
    /// patching the binary anyway; what this rule buys is that an emergency setting cannot quietly
    /// turn a released, trusted key id into someone else's.
    /// Mutation: in `extended`, push the extras BEFORE the built-in keys -> the assertion that
    /// the built-in bytes win fails.
    #[test]
    fn an_extra_key_never_replaces_a_built_in_one() {
        let builtin = PublicKey {
            kid: "2026a".to_owned(),
            bytes: [7u8; 32],
        };
        let impostor = PublicKey {
            kid: "2026a".to_owned(),
            bytes: [9u8; 32],
        };
        let extra = PublicKey {
            kid: "2026z".to_owned(),
            bytes: [8u8; 32],
        };

        let v = Verifier::new(vec![builtin.clone()]).extended(vec![impostor, extra]);
        assert_eq!(
            v.get("2026a").expect("the built-in kid").bytes,
            [7u8; 32],
            "the build's own key wins"
        );
        assert_eq!(
            v.get("2026z").expect("the extra kid").bytes,
            [8u8; 32],
            "and the new one is added"
        );
        assert!(Verifier::new(vec![]).is_empty());
    }

    use ring::rand::SystemRandom;
    use ring::signature::{Ed25519KeyPair, KeyPair};

    /// A signing pair made here and dropped when the test ends. No test in this crate ever needs
    /// the real private key, and none is committed: the fixture file in Task 4 carries public
    /// material only.
    pub(super) fn pair(kid: &str) -> (Ed25519KeyPair, Verifier) {
        let doc = Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).expect("ring generates");
        let signer = Ed25519KeyPair::from_pkcs8(doc.as_ref()).expect("its own document parses");
        let mut bytes = [0u8; 32];
        bytes.copy_from_slice(signer.public_key().as_ref());
        (
            signer,
            Verifier::new(vec![PublicKey {
                kid: kid.to_owned(),
                bytes,
            }]),
        )
    }

    /// Sign arbitrary payload BYTES, so a test can sign something that is not a valid claim set.
    pub(super) fn sign_payload(signer: &Ed25519KeyPair, payload_json: &[u8]) -> String {
        let payload = URL_SAFE_NO_PAD.encode(payload_json);
        let signature = URL_SAFE_NO_PAD.encode(signer.sign(payload.as_bytes()).as_ref());
        format!("{PREFIX}{payload}.{signature}")
    }

    pub(super) fn issue_test_key(signer: &Ed25519KeyPair, c: &Claims) -> String {
        sign_payload(
            signer,
            serde_json::to_string(c)
                .expect("claims serialise")
                .as_bytes(),
        )
    }

    /// The whole happy path: a key this build trusts reads back exactly the claims that were
    /// signed, and the normalised key string comes back with it for the claim row to store.
    /// Mutation: return `Claims::default()`-shaped values instead of the parsed ones -> the
    /// `assert_eq!(v.claims, claims())` fails.
    #[test]
    fn a_good_key_verifies_and_reads_back_every_claim() {
        let (signer, keys) = pair("test0000");
        let key = issue_test_key(&signer, &claims());
        assert!(key.starts_with("taldro-plan-v1."), "{key}");
        assert!(
            key.len() < 600,
            "a Teams key is about 380 characters, not {}",
            key.len()
        );

        let v = verify(&key, &keys).expect("a key we just signed verifies");
        assert_eq!(v.claims, claims());
        assert_eq!(v.key, key, "the normalised key, for the claim row");
        assert_eq!(v.status(datetime!(2027-01-01 0:00 UTC)), Status::Active);
    }

    /// The signature is over the payload SEGMENT's bytes exactly as they appear in the key, never
    /// over a re-serialisation of the parsed JSON -- so canonicalisation can never become a forgery
    /// path. The second half of this test is that forgery attempt: the same claims, the same
    /// signature, different bytes.
    /// MUST-RUN mutation (1/5, the signature check removed): replace the `UnparsedPublicKey::new(
    /// ...).verify(...)` call with `Ok::<(), KeyError>(())` -> this test fails on
    /// `assert_eq!(verify(&forged, &keys), Err(KeyError::Signature), "the same claims, different
    /// bytes, the old signature")`.
    #[test]
    fn a_tampered_payload_or_signature_is_refused() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let payload = good
            .strip_prefix(PREFIX)
            .expect("our own prefix")
            .split('.')
            .next()
            .expect("a payload segment")
            .to_owned();
        let signature = good
            .rsplit('.')
            .next()
            .expect("a signature segment")
            .to_owned();

        // A different claim set with the old signature: eight seats becomes eight hundred.
        let mut greedy = claims();
        greedy.seats = 800;
        let tampered = format!(
            "{PREFIX}{}.{signature}",
            URL_SAFE_NO_PAD.encode(serde_json::to_string(&greedy).expect("claims serialise"))
        );
        assert_eq!(verify(&tampered, &keys), Err(KeyError::Signature));

        // The same claims in different bytes: serde_json sorts an object's keys, so a round trip
        // through `Value` re-serialises the identical claim set as a different string.
        let json = String::from_utf8(URL_SAFE_NO_PAD.decode(&payload).expect("our own base64"))
            .expect("our own utf-8");
        let resorted = serde_json::to_string(
            &serde_json::from_str::<serde_json::Value>(&json).expect("our own json"),
        )
        .expect("a value re-serialises");
        assert_ne!(
            resorted, json,
            "the same claims, written in a different order"
        );
        let forged = format!("{PREFIX}{}.{signature}", URL_SAFE_NO_PAD.encode(&resorted));
        assert_eq!(
            verify(&forged, &keys),
            Err(KeyError::Signature),
            "the same claims, different bytes, the old signature"
        );

        // A signature that is the right length and the wrong bytes.
        let mut bytes = URL_SAFE_NO_PAD.decode(&signature).expect("our own base64");
        bytes[0] ^= 0x01;
        let flipped = format!("{PREFIX}{payload}.{}", URL_SAFE_NO_PAD.encode(&bytes));
        assert_eq!(verify(&flipped, &keys), Err(KeyError::Signature));

        // A signature that is not 64 bytes is malformed, not a signature failure.
        let short = format!("{PREFIX}{payload}.{}", URL_SAFE_NO_PAD.encode([0u8; 32]));
        assert!(matches!(verify(&short, &keys), Err(KeyError::Malformed(_))));
    }

    /// A key signed by a pair we do not hold, and a key naming an id we do not know, are two
    /// different mistakes to the owner and the same answer to a customer.
    /// Mutation: fall back to the first key in the list when the kid is unknown -> the
    /// `UnknownKid` assertion fails.
    #[test]
    fn a_key_from_another_pair_or_an_unknown_id_is_refused() {
        let (ours, keys) = pair("test0000");
        let (theirs, _) = pair("test0000");

        assert_eq!(
            verify(&issue_test_key(&theirs, &claims()), &keys),
            Err(KeyError::Signature),
            "the id is one we trust and the pair is not"
        );

        let mut elsewhere = claims();
        elsewhere.kid = "2026z".to_owned();
        assert_eq!(
            verify(&issue_test_key(&ours, &elsewhere), &keys),
            Err(KeyError::UnknownKid("2026z".to_owned()))
        );
        assert_eq!(
            verify(&issue_test_key(&ours, &claims()), &Verifier::new(vec![])),
            Err(KeyError::UnknownKid("test0000".to_owned())),
            "a build with no keys trusts nothing, and says so without panicking"
        );
    }

    /// The version prefix IS the algorithm, compared as a literal. A v2 key on a v1 server answers
    /// "this key was issued for a newer taldro" rather than being read as something it is not, and
    /// the `v` inside the payload must agree with the prefix outside it.
    /// MUST-RUN mutation (4/5, the version prefix not checked): replace the `strip_prefix(PREFIX)`
    /// branch with `key.split_once('.')` and read whatever follows -> this test fails on
    /// `assert_eq!(verify(&v2, &keys), Err(KeyError::UnknownVersion), "a v2 key on a v1 server")`.
    #[test]
    fn only_the_v1_prefix_is_read_and_anything_else_needs_a_newer_taldro() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());

        let v2 = good.replacen("taldro-plan-v1.", "taldro-plan-v2.", 1);
        assert_eq!(
            verify(&v2, &keys),
            Err(KeyError::UnknownVersion),
            "a v2 key on a v1 server"
        );
        assert_eq!(
            verify(
                &good.replacen("taldro-plan-v1.", "taldro-plan-v11.", 1),
                &keys
            ),
            Err(KeyError::UnknownVersion)
        );

        // A v1 envelope whose payload says v2: the same answer, because the payload decides what
        // the claims mean and this build only knows what v1 means.
        let mut future = claims();
        future.v = 2;
        assert_eq!(
            verify(&issue_test_key(&signer, &future), &keys),
            Err(KeyError::UnknownVersion)
        );

        // Anything that is not a taldro plan key at all is malformed, not "a newer taldro".
        for other in [
            "eyJhbGciOiJIUzI1NiJ9.e30.x",
            "taldro-plan.v1.a.b",
            "",
            "Bearer abc",
        ] {
            assert!(
                matches!(verify(other, &keys), Err(KeyError::Malformed(_))),
                "{other:?}"
            );
        }
    }

    /// Verification is total: every malformed input is a typed error and none of them is a panic.
    /// This is the table; Task 4's sweep is the same claim made exhaustively.
    /// Mutation: index the segments with `parts[1]` instead of matching the iterator -> this test
    /// panics with "index out of bounds" instead of failing, which is the point of the rule.
    #[test]
    fn nothing_that_is_not_a_key_can_panic_it() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let payload = good
            .strip_prefix(PREFIX)
            .expect("our own prefix")
            .split('.')
            .next()
            .expect("a payload segment")
            .to_owned();

        let cases: Vec<String> = vec![
            PREFIX.to_owned(),                           // prefix and nothing else
            format!("{PREFIX}."),                        // two empty segments
            format!("{PREFIX}{payload}"),                // one segment
            format!("{PREFIX}{payload}.."),              // three segments
            format!("{PREFIX}{payload}.a.b"),            // three segments, all present
            format!("{PREFIX}.{payload}"),               // empty payload
            format!("{PREFIX}not+base64url/.{payload}"), // the wrong alphabet
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode("not json")),
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode("[]")),
            format!("{PREFIX}{}.{payload}", URL_SAFE_NO_PAD.encode(r#"{"v":1}"#)), // no kid
            format!(
                "{PREFIX}{}.{payload}",
                URL_SAFE_NO_PAD.encode(r#"{"v":"1","kid":"x"}"#)
            ),
            format!("{PREFIX}{}", "A".repeat(MAX_KEY_BYTES)), // too long
            good.replacen('.', "", 1),                        // the prefix's dot removed
            "\u{0}\u{1}\u{2}".to_owned(),                     // control characters
            "taldro-plan-v1".to_owned(),                      // the prefix without its dot
        ];
        for case in cases {
            let answer = verify(&case, &keys);
            assert!(answer.is_err(), "{case:?} verified");
            // And the error is one of ours, with a reason an API answer can carry.
            let reason = answer.expect_err("an error").reason();
            assert!(
                [
                    "plan_key_malformed",
                    "plan_key_unknown_version",
                    "plan_key_signature"
                ]
                .contains(&reason),
                "{case:?} answered {reason}"
            );
        }
    }

    /// A key arrives by mail and mail clients wrap lines, so every whitespace character is removed
    /// before anything else -- the alphabet is base64url plus two dots and a literal prefix, none
    /// of which is whitespace, so stripping cannot destroy a good key.
    /// Mutation: `raw.trim()` instead of stripping throughout -> the wrapped-key assertion fails.
    #[test]
    fn a_key_wrapped_by_a_mail_client_still_verifies() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let wrapped: String = good
            .as_bytes()
            .chunks(76)
            .map(|line| String::from_utf8_lossy(line).into_owned())
            .collect::<Vec<_>>()
            .join("\r\n");
        assert_ne!(wrapped, good);
        let v = verify(&format!("  \n{wrapped}\n\t"), &keys).expect("a wrapped key still verifies");
        assert_eq!(v.key, good, "and the stored form is the unwrapped one");
    }

    /// Every Unicode whitespace code point, and the four invisibles that are NOT whitespace, are
    /// removed before a key is read (#328): a key travels through mail, a chat window and a
    /// clipboard, and each of those can leave a byte-order mark or a zero-width space in it. One
    /// assertion per code point, injected in the middle of a good key where no trim would reach
    /// it, and the stored form is the key itself every time.
    /// MUST-RUN mutation: drop `'\u{FEFF}'` from `INVISIBLE` -> the U+FEFF case fails to verify,
    /// because `char::is_whitespace` is false for it and nothing else would have removed it.
    #[test]
    fn every_invisible_code_point_is_stripped_before_a_key_is_read() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        let middle = good.len() / 2;
        // The White_Space property, written out: a list rather than a range scan, so the day a
        // Unicode release adds one this test says which.
        let whitespace = [
            '\u{0009}', '\u{000A}', '\u{000B}', '\u{000C}', '\u{000D}', '\u{0020}', '\u{0085}',
            '\u{00A0}', '\u{1680}', '\u{2000}', '\u{2001}', '\u{2002}', '\u{2003}', '\u{2004}',
            '\u{2005}', '\u{2006}', '\u{2007}', '\u{2008}', '\u{2009}', '\u{200A}', '\u{2028}',
            '\u{2029}', '\u{202F}', '\u{205F}', '\u{3000}',
        ];
        for c in whitespace {
            assert!(c.is_whitespace(), "{c:?} is not White_Space any more");
        }
        // Written out here and NOT read from `INVISIBLE`: a test that iterates the very list it
        // is checking goes green when somebody shortens the list, which is exactly the mutation
        // below. This caught that when it was run.
        let invisible = ['\u{FEFF}', '\u{200B}', '\u{200C}', '\u{200D}'];
        for c in invisible {
            assert!(
                !c.is_whitespace(),
                "{c:?} is whitespace, so the extra set is doing nothing for it"
            );
        }
        for c in whitespace.iter().chain(invisible.iter()) {
            let dirty = format!("{}{c}{}", &good[..middle], &good[middle..]);
            let v = verify(&dirty, &keys)
                .unwrap_or_else(|e| panic!("{c:?} must be stripped, not {}", e.reason()));
            assert_eq!(v.key, good, "{c:?}: the stored form is the key itself");
        }
        // And nothing else is: U+2060 WORD JOINER is neither whitespace nor one of the four, so a
        // key carrying it is a key with a character in it that no key has.
        let joined = format!("{}{}{}", &good[..middle], '\u{2060}', &good[middle..]);
        assert!(
            verify(&joined, &keys).is_err(),
            "only the named set is dropped"
        );
    }

    /// The range checks run AFTER the signature, never before: a claim set nobody signed must not
    /// be able to tell an attacker which of its fields we would have objected to. Each of these is
    /// signed by a pair we trust, so each answer is about the claims and not about the signature.
    /// Mutation: move `check(&claims)?` above the signature verification -> the last assertion,
    /// which signs the same nonsense with an untrusted pair, gets `Claims` instead of `Signature`.
    #[test]
    fn the_claims_are_range_checked_and_only_after_the_signature() {
        let (ours, keys) = pair("test0000");
        let (theirs, _) = pair("test0000");

        let mut negative_term = claims();
        negative_term.exp = negative_term.nbf;
        let mut long_grace = claims();
        long_grace.grace_days = 400;
        let mut nameless = claims();
        nameless.name = "   ".to_owned();
        let mut not_ours = claims();
        not_ours.iss = "someone-else".to_owned();
        let mut no_customer = claims();
        no_customer.sub = String::new();

        for bad in [
            &negative_term,
            &long_grace,
            &nameless,
            &not_ours,
            &no_customer,
        ] {
            let answer = verify(&issue_test_key(&ours, bad), &keys);
            assert!(
                matches!(answer, Err(KeyError::Claims(_))),
                "{bad:?} answered {answer:?}"
            );
            assert_eq!(answer.expect_err("an error").reason(), "plan_key_malformed");
        }

        // Unlimited is a real claim, not an out-of-range one: Enterprise is seats 0, items 0.
        let mut unlimited = claims();
        unlimited.plan = Plan::Enterprise;
        unlimited.seats = 0;
        unlimited.items = 0;
        unlimited.ai = None;
        verify(&issue_test_key(&ours, &unlimited), &keys).expect("an Enterprise key is valid");

        assert_eq!(
            verify(&issue_test_key(&theirs, &long_grace), &keys),
            Err(KeyError::Signature),
            "nonsense nobody signed is a signature failure and says nothing about the claims"
        );
    }

    /// The committed vectors, so that a refactor which changes what a byte on the wire MEANS
    /// breaks a test -- which a suite that mints a fresh pair every run cannot do. The file holds
    /// public material only: a TEST-ONLY key id, its 32-byte public key, and the answer each
    /// string must produce. Regenerate it with `regenerate_the_committed_vectors` below.
    /// Mutation: decode the payload with the standard alphabet instead of base64url -> the `ok`
    /// row fails, because the vector key carries a `-` or `_` in its payload.
    #[test]
    fn every_committed_vector_answers_exactly_what_the_file_says() {
        #[derive(serde::Deserialize)]
        struct Vectors {
            kid: String,
            public_key: String,
            cases: Vec<Case>,
        }
        #[derive(serde::Deserialize)]
        struct Case {
            name: String,
            key: String,
            expect: String,
            #[serde(default)]
            #[serde(with = "time::serde::rfc3339::option")]
            now: Option<OffsetDateTime>,
            #[serde(default)]
            status: Option<String>,
        }

        let raw = include_str!("../../tests/fixtures/plan-key-v1-vectors.json");
        let vectors: Vectors = serde_json::from_str(raw).expect("the vector file parses");
        let keys = parse_pubkeys(&format!("{}:{}", vectors.kid, vectors.public_key))
            .map(Verifier::new)
            .expect("the vector public key parses");
        assert_eq!(
            vectors.kid, "test0000",
            "the vectors are signed by a TEST pair, never by ours"
        );
        assert!(!vectors.cases.is_empty());

        for case in &vectors.cases {
            let answer = verify(&case.key, &keys);
            let got = match &answer {
                Ok(_) => "ok".to_owned(),
                Err(e) => e.reason().to_owned(),
            };
            assert_eq!(got, case.expect, "{}: {answer:?}", case.name);
            if let (Ok(v), Some(now), Some(expected)) = (&answer, case.now, case.status.as_deref())
            {
                assert_eq!(v.status(now).as_str(), expected, "{}", case.name);
            }
        }
    }

    /// Exhaustively: every one-byte change to a good key, and every truncation of it, is refused
    /// and none of them panics. This is the property test the spec asks for over the rejects, and
    /// it needs no new dependency -- the input space that matters here is one key's own bytes.
    /// Mutation: in `verify`, `payload.is_empty()` -> `false` in the segment match -> the
    /// truncation sweep panics or returns Ok on the empty-payload case and the assertion fails.
    #[test]
    fn every_one_byte_change_and_every_truncation_is_refused() {
        let (signer, keys) = pair("test0000");
        let good = issue_test_key(&signer, &claims());
        verify(&good, &keys).expect("the key we are mutating is a good one");

        let bytes = good.as_bytes();
        // Four representative replacements per position: a different base64url character, a dot,
        // a space (which the normaliser removes, so the key becomes one character shorter), and a
        // byte outside the alphabet entirely.
        for position in 0..bytes.len() {
            for replacement in [b'A', b'.', b' ', b'%'] {
                if bytes[position] == replacement {
                    continue;
                }
                let mut changed = bytes.to_vec();
                changed[position] = replacement;
                let candidate = String::from_utf8(changed).expect("ascii in, ascii out");
                assert!(
                    verify(&candidate, &keys).is_err(),
                    "byte {position} as {:?} still verified",
                    replacement as char
                );
            }
        }
        for length in 0..bytes.len() {
            let candidate = &good[..length];
            assert!(
                verify(candidate, &keys).is_err(),
                "the first {length} bytes verified"
            );
        }
        // And one byte appended, which base64url will usually still decode.
        for suffix in ["A", "=", ".", "\u{0}"] {
            assert!(
                verify(&format!("{good}{suffix}"), &keys).is_err(),
                "{suffix:?}"
            );
        }
    }

    /// How `api/tests/fixtures/plan-key-v1-vectors.json` was made, kept in the repository so it can
    /// be made again. It is `#[ignore]`d: it mints a signing pair, prints the file to stdout and
    /// DISCARDS the private key, which is why the vectors can be regenerated but never re-signed
    /// with the same pair -- and why no signing key is committed anywhere in this repository.
    ///
    ///     cargo test --lib plan::key::tests::regenerate_the_committed_vectors -- --ignored --nocapture
    #[test]
    #[ignore = "writes nothing; prints a new vector file for a human to commit"]
    fn regenerate_the_committed_vectors() {
        let (signer, _) = pair("test0000");
        let mut public = [0u8; 32];
        public.copy_from_slice(signer.public_key().as_ref());

        let good = issue_test_key(&signer, &claims());
        let payload = good
            .strip_prefix(PREFIX)
            .expect("our own prefix")
            .split('.')
            .next()
            .expect("a payload segment")
            .to_owned();
        let signature = good
            .rsplit('.')
            .next()
            .expect("a signature segment")
            .to_owned();
        let mut greedy = claims();
        greedy.seats = 800;
        let mut lapsing = claims();
        lapsing.jti = "01K6M3F0RS5T7V9XZB2D4G6H8K".to_owned();
        let mut future = claims();
        future.v = 2;
        let mut elsewhere = claims();
        elsewhere.kid = "2026z".to_owned();
        let mut long_grace = claims();
        long_grace.grace_days = 400;

        let cases = serde_json::json!([
            { "name": "a good Teams key, active", "key": good, "expect": "ok",
              "now": "2027-01-01T00:00:00Z", "status": "active" },
            { "name": "the same key, in its grace", "key": issue_test_key(&signer, &lapsing),
              "expect": "ok", "now": "2027-10-08T00:00:00Z", "status": "grace" },
            { "name": "the same key, lapsed", "key": issue_test_key(&signer, &lapsing),
              "expect": "ok", "now": "2027-11-01T00:00:00Z", "status": "lapsed" },
            { "name": "the same key, before its term", "key": good, "expect": "ok",
              "now": "2026-01-01T00:00:00Z", "status": "not_yet_valid" },
            { "name": "a tampered payload with the old signature",
              "key": format!("{PREFIX}{}.{signature}",
                             URL_SAFE_NO_PAD.encode(
                                 serde_json::to_string(&greedy).expect("claims serialise"))),
              "expect": "plan_key_signature" },
            { "name": "a v2 prefix", "key": good.replacen("taldro-plan-v1.", "taldro-plan-v2.", 1),
              "expect": "plan_key_unknown_version" },
            { "name": "a v2 payload in a v1 envelope", "key": issue_test_key(&signer, &future),
              "expect": "plan_key_unknown_version" },
            { "name": "an unknown key id", "key": issue_test_key(&signer, &elsewhere),
              "expect": "plan_key_signature" },
            { "name": "a truncated payload segment",
              "key": format!("{PREFIX}{}.{signature}", &payload[..payload.len() - 4]),
              "expect": "plan_key_malformed" },
            { "name": "a payload that is not base64url",
              "key": format!("{PREFIX}not+base64/.{signature}"), "expect": "plan_key_malformed" },
            { "name": "one segment", "key": format!("{PREFIX}{payload}"),
              "expect": "plan_key_malformed" },
            { "name": "valid JSON, invalid claims", "key": issue_test_key(&signer, &long_grace),
              "expect": "plan_key_malformed" },
        ]);

        let file = serde_json::json!({
            "README": concat!(
                "TEST-ONLY vectors for api/src/plan/key.rs. The pair that signed these was ",
                "generated inside `regenerate_the_committed_vectors`, used once and discarded: ",
                "this file holds PUBLIC material only, and `test0000` is never a production key ",
                "id. Regenerate with `cargo test --lib ",
                "plan::key::tests::regenerate_the_committed_vectors -- --ignored --nocapture`."
            ),
            "kid": "test0000",
            "public_key": URL_SAFE_NO_PAD.encode(public),
            "cases": cases,
        });
        println!(
            "{}",
            serde_json::to_string_pretty(&file).expect("the vector file serialises")
        );
    }
}
