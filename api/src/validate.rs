use crate::error::{AppError, AppResult, FieldError};

/// The message for U+0000, stated once because five modules enforce the rule and their tests
/// assert it.
///
/// Postgres cannot store the character. A `text` bind carrying one fails with SQLSTATE 22021
/// (`invalid byte sequence for encoding "UTF8": 0x00`) and a `jsonb` bind with 22P05
/// (`unsupported Unicode escape sequence`), both while the server processes the Bind message —
/// before execution, so a `select` fails as hard as an `insert`. Unrejected, ordinary client
/// input becomes the 500 that spec section 11 promises it can never become.
///
/// Only U+0000. Every other control character is storable, and whether a name may hold one is a
/// product question spec section 10 has not answered; this is a correctness rule of the `text`
/// type, not a limit. (Tags are the exception, and only because section 9 says so.)
pub const NO_NUL: &str = "must not contain the null character (U+0000)";

/// True when `value` carries U+0000. Trimming is no defence: `str::trim` removes White_Space and
/// U+0000 is `Cc`, so a value of a single NUL survives both `trim` and a `min = 1` length bound.
pub fn has_nul(value: &str) -> bool {
    value.contains('\0')
}

/// The message for a control character, stated once because three call sites enforce the rule —
/// [`Validator::text`], `validate_properties` and `validate_tags` — and their tests assert it.
///
/// Spec section 10 divides client text in two. **Short text** is a label — a display name, a token
/// name, an inventory or item name, a property key, a tag — and a label carrying a TAB, a bell or
/// an ESC is a label that renders wrong wherever it is shown; every one of those fields refuses
/// every control character. **Long text** is a description or a property value, where a client
/// pastes what it has out of a PDF or a terminal, and those keep every control character but
/// U+0000. The split is a decision, not an accident: the stricter reading, refusing everything but
/// a newline everywhere, was offered and declined.
pub const NO_CONTROL: &str = "must not contain control characters";

/// True when `value` carries any control character (Unicode `Cc`), U+0000 among them.
///
/// The NUL check stays separate rather than being folded in here: it says the more useful thing to
/// a client, it applies to the lenient fields too, and it is a correctness rule of the `text` type
/// rather than the product limit this one is.
pub fn has_control(value: &str) -> bool {
    value.chars().any(char::is_control)
}

/// The message for an invisible formatting character in short text.
pub const NO_INVISIBLE: &str = "must not contain invisible formatting characters";

/// The message for short text made of nothing a reader can see.
pub const NEEDS_VISIBLE: &str = "must contain at least one visible character";

/// The formatting characters (Unicode `Cf`) short text refuses outright: zero-width spaces and
/// joiners that are not joining anything, and every bidirectional control. A name or a tag that
/// carries one looks like another one -- `box` and `b\u{200B}ox` render alike and are two tags,
/// and a right-to-left override turns `cod.exe` into what reads as something else -- or, made of
/// nothing else, renders as nothing at all.
///
/// Not every `Cf`, on purpose. ZWJ (U+200D) builds emoji such as a family or a rainbow flag, and
/// ZWNJ (U+200C) is ordinary spelling in Persian and in Indic scripts; both are judged by their
/// neighbours in [`has_invisible`]. The tag characters U+E0020-U+E007F spell the subdivision flags
/// (England, Scotland, Wales) after a black flag, and are judged the same way.
fn is_refused_format(c: char) -> bool {
    matches!(c,
        '\u{00AD}'                     // soft hyphen
        | '\u{061C}'                   // Arabic letter mark (bidi)
        | '\u{180E}'                   // Mongolian vowel separator
        | '\u{200B}'                   // zero width space
        | '\u{200E}' | '\u{200F}'      // LRM, RLM
        | '\u{202A}'..='\u{202E}'      // LRE, RLE, PDF, LRO, RLO
        | '\u{2060}'..='\u{2064}'      // word joiner, invisible operators
        | '\u{2066}'..='\u{2069}'      // LRI, RLI, FSI, PDI
        | '\u{206A}'..='\u{206F}'      // deprecated format characters
        | '\u{FEFF}'                   // zero width no-break space (BOM)
        | '\u{FFF9}'..='\u{FFFB}'      // interlinear annotation
        | '\u{E0001}'                  // language tag
    )
}

const ZWNJ: char = '\u{200C}';
const ZWJ: char = '\u{200D}';
const BLACK_FLAG: char = '\u{1F3F4}';

fn is_tag_character(c: char) -> bool {
    ('\u{E0020}'..='\u{E007F}').contains(&c)
}

/// True when `value` carries a formatting character that short text refuses: one of
/// [`is_refused_format`]'s, a ZWJ or ZWNJ that does not stand between two non-ASCII characters
/// (an emoji sequence, a Persian word) -- so `b\u{200D}ox` is refused and a family emoji is not --
/// or a tag character that does not follow a black flag or another tag character.
pub fn has_invisible(value: &str) -> bool {
    let chars: Vec<char> = value.chars().collect();
    let joinable = |c: Option<&char>| {
        c.is_some_and(|&c| !c.is_ascii() && c != ZWJ && c != ZWNJ && !is_refused_format(c))
    };
    chars.iter().enumerate().any(|(i, &c)| {
        if is_refused_format(c) {
            return true;
        }
        if c == ZWJ || c == ZWNJ {
            let before = i.checked_sub(1).and_then(|j| chars.get(j));
            return !(joinable(before) && joinable(chars.get(i + 1)));
        }
        if is_tag_character(c) {
            let before = i.checked_sub(1).and_then(|j| chars.get(j)).copied();
            return !before.is_some_and(|b| b == BLACK_FLAG || is_tag_character(b));
        }
        false
    })
}

/// True when `c` puts nothing on the screen by itself: whitespace, the joiners, variation
/// selectors, the combining grapheme joiner, the tag characters, the Hangul fillers and the
/// blank Braille pattern -- the characters a name made of "nothing" is usually made of.
fn is_blank(c: char) -> bool {
    c.is_whitespace()
        || c == ZWJ
        || c == ZWNJ
        || is_refused_format(c)
        || is_tag_character(c)
        || matches!(c,
            '\u{034F}'
            | '\u{115F}' | '\u{1160}' | '\u{3164}' | '\u{FFA0}'
            | '\u{2800}'
            | '\u{180B}'..='\u{180F}'
            | '\u{FE00}'..='\u{FE0F}'
            | '\u{E0100}'..='\u{E01EF}')
}

/// True when `value` is not empty and every character of it is [`is_blank`]. Empty is the length
/// bound's to report, not this rule's.
pub fn is_all_blank(value: &str) -> bool {
    !value.is_empty() && value.chars().all(is_blank)
}

/// Which end of a short-text range a value broke.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Bound {
    Low,
    High,
}

/// The bounds of spec section 10's short text, read the way `api/openapi.json` states them.
///
/// **The upper bound is counted on the value as sent** (`raw`), leading and trailing whitespace
/// included; the lower bound on what is left after trimming (`trimmed`), which is what is stored.
/// `maxLength` is a claim about the request, so a request over it is one the document calls
/// illegal, whatever the trim would have left. Counted after the trim, a name of 100 characters
/// behind a leading space was a 201 on `POST /inventories` although its `maxLength` is 100, and the
/// CI fuzz job found exactly that, on `POST /inventories` and `POST /me/tokens` (issue #315).
/// The lower bound stays on the trimmed value because the empty name is the thing it exists to
/// refuse: a value of nothing but spaces would be stored as `""`. That is the half the document
/// cannot say without a lookahead, and why `scripts/fuzz.sh` still leaves
/// `positive_data_acceptance` out.
///
/// Shared, not repeated: [`Validator::text`], the tags (`items::tags::validate_tags`) and the
/// property keys (`items::queries::validate_properties`) all read their bounds through here, so the
/// rule cannot hold for one short-text field and not for another. Characters, not bytes, as the
/// document's `maxLength` counts them.
pub fn bound_broken(raw: &str, trimmed: &str, min: usize, max: usize) -> Option<Bound> {
    if trimmed.chars().count() < min {
        Some(Bound::Low)
    } else if raw.chars().count() > max {
        Some(Bound::High)
    } else {
        None
    }
}

/// The one-shot form of [`Validator::no_nul`], for a handler with no other field errors to
/// accumulate — a path or query parameter. Returns the value so it can be bound directly.
pub fn no_nul_field<'a>(field: &str, value: &'a str) -> AppResult<&'a str> {
    if has_nul(value) {
        return Err(AppError::field(field, NO_NUL));
    }
    Ok(value)
}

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

    /// Reports [`NO_NUL`] on `field` when `value` carries U+0000. Returns false when it fired, so
    /// a caller with further checks can stop. The rule has to be reported for every value that
    /// breaks it: it is the length check that may be skipped, never this one.
    pub fn no_nul(&mut self, field: &str, value: &str) -> bool {
        if has_nul(value) {
            self.fail(field, NO_NUL);
            return false;
        }
        true
    }

    /// Reports [`NO_CONTROL`] on `field` when `value` carries a control character. Returns false
    /// when it fired, so a caller with further checks can stop. Call it after
    /// [`Validator::no_nul`], which owns the one control character no column can store and says so.
    ///
    /// The short-text rule as a whole, so every caller -- [`Validator::text`], the tags and the
    /// property keys -- gets all of it: no control character, no invisible formatting character
    /// ([`has_invisible`], [`NO_INVISIBLE`]), and at least one visible character
    /// ([`is_all_blank`], [`NEEDS_VISIBLE`]). One message per value, in that order.
    pub fn no_control(&mut self, field: &str, value: &str) -> bool {
        if has_control(value) {
            self.fail(field, NO_CONTROL);
            return false;
        }
        if has_invisible(value) {
            self.fail(field, NO_INVISIBLE);
            return false;
        }
        if is_all_blank(value) {
            self.fail(field, NEEDS_VISIBLE);
            return false;
        }
        true
    }

    /// Trims, rejects control characters, then checks the bounds with [`bound_broken`]: `min` on
    /// the trimmed value, `max` on the value as sent. Returns the trimmed value.
    ///
    /// This is the chokepoint for every short text field of spec section 10 — display and token
    /// names, inventory and item names — and section 10 makes all of them strict. A field routed
    /// through here later inherits the rule; a lenient field belongs in [`Validator::long_text`].
    pub fn text(&mut self, field: &str, value: &str, min: usize, max: usize) -> String {
        let trimmed = value.trim().to_owned();
        // Both character rules ahead of the bounds, and in place of them. `trim` removes
        // White_Space only, so a value of a single bell or ESC — or a NUL, which is not
        // White_Space at all — survives the trim and counts as one character, passing `min = 1`.
        // Checked after the bounds it would be a second message behind a wrong first one; checked
        // before them it is the only message, and it is the true one.
        if !self.no_nul(field, &trimmed) || !self.no_control(field, &trimmed) {
            return trimmed;
        }
        match bound_broken(value, &trimmed, min, max) {
            Some(Bound::Low) => self.fail(field, &format!("must be at least {min} characters")),
            Some(Bound::High) => self.fail(field, &format!("must be at most {max} characters")),
            None => {}
        }
        trimmed
    }

    /// No trimming; checks the character count is at most `max`.
    ///
    /// The lenient half of spec section 10, and deliberately so: this validates a description,
    /// which is where a client pastes text out of a PDF or a terminal, so a TAB, a newline or a
    /// stray ESC in it is kept. Only U+0000 is refused, because the column cannot hold it. Do not
    /// add [`Validator::no_control`] here — that is the decision that was declined.
    pub fn long_text(&mut self, field: &str, value: &str, max: usize) -> String {
        if !self.no_nul(field, value) {
            return value.to_owned();
        }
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

/// Spec section 10's address bounds: the low one counted on the trimmed and lowercased value, the
/// high one on that and on the address as sent. Public because the schema in `api/openapi.json`
/// states the same two numbers and a test compares them: the low bound is the one limit no request
/// can isolate, since a three-character address breaks the shape rule as well, so that pair is
/// checked against these rather than against the API's answer.
pub const EMAIL_MIN: usize = 3;
pub const EMAIL_MAX: usize = 254;

/// Trims and lowercases. Accepts `local@domain.tld` shapes only, and refuses an address longer than
/// [`EMAIL_MAX`] as sent, whitespace included.
pub fn normalize_email(raw: &str) -> Result<String, &'static str> {
    let email = raw.trim().to_lowercase();
    // Here rather than at the two call sites: `login` maps every `Err` onto an empty address and
    // a 401, which is the behaviour it should keep, and `register` maps it onto a 422 naming
    // `email`. Fixing the shared function gives each the right answer without touching either.
    // The whitespace test below covers neither: U+0000 is `Cc` rather than White_Space, and so
    // are a bell and an ESC. An address is short text by any reading, so it takes the same
    // strict rule the names take, and `has_control` subsumes the NUL case rather than adding a
    // second check beside it.
    if has_control(&email) {
        return Err(NO_CONTROL);
    }
    // The upper bound on the address as sent as well as on the normalised one, for the reason
    // [`bound_broken`] gives (issue #315). Both, not one: lowercasing can lengthen a string (`İ` is
    // two characters in lower case), so the normalised count is still the one the column holds.
    let n = email.chars().count();
    if !(EMAIL_MIN..=EMAIL_MAX).contains(&n) || raw.chars().count() > EMAIL_MAX {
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

// A calendar date on the wire: `YYYY-MM-DD`, nothing else (receipt plan, Decided question 4).
// `iso_date::option` for an `Option<Date>`.
pub mod iso_date {
    use serde::{Deserialize, Deserializer, Serializer};
    use time::Date;
    use time::format_description::BorrowedFormatItem;

    const FORMAT: &[BorrowedFormatItem<'static>] =
        time::macros::format_description!("[year]-[month]-[day]");

    pub fn serialize<S: Serializer>(d: &Date, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(&d.format(FORMAT).map_err(serde::ser::Error::custom)?)
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(d: D) -> Result<Date, D::Error> {
        let s = String::deserialize(d)?;
        Date::parse(&s, FORMAT).map_err(serde::de::Error::custom)
    }

    pub mod option {
        use super::*;

        pub fn serialize<S: Serializer>(d: &Option<Date>, s: S) -> Result<S::Ok, S::Error> {
            match d {
                Some(d) => super::serialize(d, s),
                None => s.serialize_none(),
            }
        }

        pub fn deserialize<'de, D: Deserializer<'de>>(d: D) -> Result<Option<Date>, D::Error> {
            Option::<String>::deserialize(d)?
                .map(|s| Date::parse(&s, FORMAT).map_err(serde::de::Error::custom))
                .transpose()
        }
    }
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
        let AppError::Validation(fields) = err else {
            panic!()
        };
        assert_eq!(fields.len(), 2);
        assert_eq!(fields[0].field, "empty");
        assert_eq!(fields[1].field, "long");
    }

    /// Issue #315: the upper bound reads the value as sent, the lower bound the trimmed value, and
    /// what comes back is trimmed either way. Leading and trailing padding are both counted, and
    /// U+3000 is there because it is White_Space and not `Cc`: it is trimmed and counted, never
    /// mistaken for a control character.
    /// Mutation (M1): count `trimmed` instead of `raw` against `max` in `bound_broken` -> the three
    /// padded eleven-character values pass and `named` reads `["spaces"]` alone.
    #[test]
    fn the_upper_bound_counts_the_value_as_sent() {
        let mut v = Validator::new();
        let ten = "x".repeat(10);
        let nine = "x".repeat(9);
        assert_eq!(v.text("fits", &format!(" {nine}"), 1, 10), nine);
        assert_eq!(v.text("fits_too", &format!("{nine}\u{3000}"), 1, 10), nine);
        assert_eq!(v.text("leading", &format!(" {ten}"), 1, 10), ten);
        assert_eq!(v.text("trailing", &format!("{ten} "), 1, 10), ten);
        v.text("wide", &format!("\u{3000}{ten}"), 1, 10);
        v.text("spaces", "   ", 1, 10);
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        let named: Vec<(&str, &str)> = fields
            .iter()
            .map(|f| (f.field.as_str(), f.message.as_str()))
            .collect();
        assert_eq!(
            named,
            [
                ("leading", "must be at most 10 characters"),
                ("trailing", "must be at most 10 characters"),
                ("wide", "must be at most 10 characters"),
                ("spaces", "must be at least 1 characters"),
            ]
        );

        assert_eq!(bound_broken(" ab", "ab", 1, 2), Some(Bound::High));
        assert_eq!(bound_broken(" a", "a", 1, 2), None);
        assert_eq!(bound_broken("  ", "", 1, 2), Some(Bound::Low));
    }

    /// The address takes the same reading: 254 characters behind a space is 255 as sent.
    /// Mutation: drop `raw.chars().count() > EMAIL_MAX` from `normalize_email` -> the padded
    /// 254-character address normalises and the first assertion reads `Ok(..)`.
    #[test]
    fn an_address_is_bounded_as_sent() {
        let domain = "@example.com";
        let longest = format!("{}{domain}", "a".repeat(EMAIL_MAX - domain.len()));
        assert_eq!(longest.chars().count(), EMAIL_MAX);
        assert_eq!(
            normalize_email(&format!(" {longest}")),
            Err("must be 3 to 254 characters")
        );
        assert_eq!(normalize_email(&longest), Ok(longest.clone()));
        let fits = &longest[1..];
        assert_eq!(normalize_email(&format!(" {fits}")), Ok(fits.to_owned()));
    }

    #[test]
    fn range_checks_both_ends() {
        let mut v = Validator::new();
        v.range_i32("q", -1, 0, 10);
        v.range_i32("q2", 11, 0, 10);
        v.range_i32("ok", 5, 0, 10);
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(fields.len(), 2);
    }

    #[test]
    fn a_nul_is_reported_on_the_field_that_carries_it() {
        let mut v = Validator::new();
        // A lone NUL passes `min = 1`: `trim` leaves it (it is `Cc`, not White_Space) and it
        // counts as one character, so only the NUL check catches it.
        assert!(!'\u{0}'.is_whitespace());
        v.text("name", "\u{0}", 1, 100);
        v.long_text("description", "a\u{0}b", 10);
        assert!(v.no_nul("clean", "a b"));
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        let named: Vec<&str> = fields.iter().map(|f| f.field.as_str()).collect();
        assert_eq!(named, ["name", "description"]);
        assert!(fields.iter().all(|f| f.message == NO_NUL));
    }

    #[test]
    fn a_control_character_outranks_the_length_bound() {
        let mut v = Validator::new();
        // Breaks both rules at once, which is the only shape that can pin the order: a value that
        // is *nothing* but a bell satisfies `min = 1`, so the bound emits nothing to compete with
        // and either ordering would answer NO_CONTROL. Here the bound has something to say, and
        // must not be the one that says it — a client obeying "at most 10 characters" truncates,
        // resubmits and is refused again for the reason it was never given.
        v.text("long", &format!("{}\u{7}", "x".repeat(11)), 1, 10);
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(
            fields.len(),
            1,
            "the length bound also reported: {fields:?}"
        );
        assert_eq!(fields[0].field, "long");
        assert_eq!(fields[0].message, NO_CONTROL);
    }

    #[test]
    fn control_detection_spans_both_control_ranges() {
        // `Cc` is two ranges, and the spec says both. C0 is the familiar half; C1 (U+0080–U+009F)
        // carries CSI, which introduces an ANSI escape sequence wherever the label is printed —
        // exactly the "renders wrong wherever it is shown" case, and exactly what narrowing this
        // to `char::is_ascii_control` would wave through.
        assert!(!'\u{9b}'.is_ascii_control());
        assert!(has_control("a\u{7}b"));
        assert!(has_control("Gar\u{9b}age"));
        assert!(!has_control("Garage"));

        let mut v = Validator::new();
        v.text("name", "Gar\u{9b}age", 1, 100);
        let AppError::Validation(fields) = v.finish().unwrap_err() else {
            panic!()
        };
        assert_eq!(fields.len(), 1);
        assert_eq!(fields[0].field, "name");
        assert_eq!(fields[0].message, NO_CONTROL);
    }

    /// Issue #6 of the 2026-12-23 sweep: zero-width and bidi characters made invisible names and
    /// look-alike tags. Mutation: drop the `has_invisible` branch of `no_control` -> the first
    /// group is accepted; drop the `is_all_blank` branch -> the second group is accepted.
    #[test]
    fn invisible_formatting_characters_are_refused_in_short_text() {
        for bad in [
            "b\u{200B}ox",
            "\u{202E}exe.doc",
            "a\u{2066}b\u{2069}",
            "\u{FEFF}Box",
            "b\u{200D}ox",
            "box\u{200C}",
            "soft\u{00AD}hyphen",
            "a\u{E0067}",
        ] {
            let mut v = Validator::new();
            v.text("name", bad, 1, 100);
            let AppError::Validation(fields) = v.finish().unwrap_err() else {
                panic!("{bad:?} was accepted")
            };
            assert_eq!(fields[0].message, NO_INVISIBLE, "{bad:?}");
        }
        for blank in [
            "\u{3164}",
            "\u{2800}\u{2800}",
            "\u{FE0F}",
            "\u{115F}\u{1160}",
        ] {
            let mut v = Validator::new();
            v.text("name", blank, 1, 100);
            let AppError::Validation(fields) = v.finish().unwrap_err() else {
                panic!("{blank:?} was accepted")
            };
            assert_eq!(fields[0].message, NEEDS_VISIBLE, "{blank:?}");
        }
    }

    /// The other half: what the rule must keep working. A family, a heart on fire and a rainbow
    /// flag are ZWJ sequences; the England flag is a black flag and tag characters; Persian spells
    /// with ZWNJ; a keycap carries a variation selector.
    #[test]
    fn emoji_sequences_and_scripts_that_need_joiners_are_accepted() {
        for good in [
            "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}",
            "\u{2764}\u{FE0F}\u{200D}\u{1F525}",
            "\u{1F3F3}\u{FE0F}\u{200D}\u{1F308} Pride box",
            "\u{1F3F4}\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}",
            "\u{0645}\u{06CC}\u{200C}\u{062E}\u{0648}\u{0627}\u{0647}\u{0645}",
            "1\u{FE0F}\u{20E3} Box",
            "K\u{00FC}che",
        ] {
            let mut v = Validator::new();
            let out = v.text("name", good, 1, 100);
            assert!(v.finish().is_ok(), "{good:?} was refused");
            assert_eq!(out, good);
        }
    }

    /// A joiner is judged by BOTH neighbours: a non-ASCII character before it does not excuse an
    /// ASCII one after it. Mutation (nightly #203): `i + 1` -> `i - 1` in `has_invisible` -> the
    /// character before is checked twice and `é\u{200D}x` passes.
    #[test]
    fn a_joiner_needs_a_joinable_character_on_both_sides() {
        assert!(has_invisible("\u{00E9}\u{200D}x"));
        assert!(has_invisible("\u{00E9}\u{200C}x"));
        assert!(has_invisible("x\u{200D}\u{00E9}"));
        assert!(!has_invisible("\u{00E9}\u{200D}\u{00E9}"));
    }

    /// `is_all_blank` stands on its own (it is `pub`): a name made only of a zero-width space, or
    /// only of a ZWNJ, is made of nothing a reader can see. Mutation (nightly #203): the `||`
    /// before `is_refused_format` -> `&&` in `is_blank` -> neither counts as blank any more.
    #[test]
    fn refused_formatting_and_lone_joiners_are_blank() {
        assert!(is_all_blank("\u{200B}"));
        assert!(is_all_blank("\u{200C}"));
        assert!(is_all_blank("\u{202E}\u{FEFF}"));
        assert!(!is_all_blank("\u{200B}x"));
    }

    #[test]
    fn no_nul_field_names_the_parameter_it_was_given() {
        assert_eq!(no_nul_field("tag", "shelf").unwrap(), "shelf");
        let AppError::Validation(fields) = no_nul_field("tag", "sh\u{0}elf").unwrap_err() else {
            panic!()
        };
        assert_eq!(fields.len(), 1);
        assert_eq!(fields[0].field, "tag");
        assert_eq!(fields[0].message, NO_NUL);
    }

    #[test]
    fn email_normalisation() {
        assert_eq!(
            normalize_email("  A@Example.COM "),
            Ok("a@example.com".to_owned())
        );
        assert!(normalize_email("nope").is_err());
        assert!(normalize_email("@example.com").is_err());
        assert!(normalize_email("a@localhost").is_err());
        assert!(normalize_email("a b@example.com").is_err());
        assert!(normalize_email("a@.com").is_err());
        // A NUL used to be the only control character an address could not carry. It is now
        // one of a class, and the message says so: `has_control` subsumes `has_nul`.
        assert_eq!(normalize_email(" A\u{0}@Example.com "), Err(NO_CONTROL));
        assert_eq!(normalize_email("a\u{7}b@example.com"), Err(NO_CONTROL));
        assert_eq!(normalize_email("a\u{9b}b@example.com"), Err(NO_CONTROL));
        // A TAB is both, and the control check runs first, so it answers as a control
        // character rather than as whitespace.
        assert_eq!(normalize_email("a\tb@example.com"), Err(NO_CONTROL));
        // A space is whitespace and not `Cc`, so it falls through to the shape check and keeps
        // the message it always had.
        assert_eq!(
            normalize_email("a b@example.com"),
            Err("is not a valid email address")
        );
    }
}
