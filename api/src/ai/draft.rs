//! What a provider is asked for, what a client receives, and the one function between them.
//!
//! Everything a provider returns is untrusted text from a third party. `normalise` is where that
//! text becomes something the item form can hold: the owner's rulings about a draft live here and
//! nowhere else, and so does every rule that keeps a drafted field from being one the item
//! endpoints would answer 422 to.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

use crate::ai::prompt;
use crate::ai::provider::{AiError, Completion, Photo, Usage};
use crate::items::queries::{DESCRIPTION_MAX, NAME_MAX, PROPERTY_KEY_MAX, PROPERTY_VALUE_MAX};
use crate::items::tags::TAG_MAX;

/// The draft call, as a completion. Everything about what a draft ASKS FOR lives here, and the
/// handler only decides whether to make the call.
pub fn request(photo: &Photo) -> Completion<'_> {
    Completion {
        system: prompt::SYSTEM,
        user: prompt::USER,
        photo: Some(photo),
        schema: prompt::schema(),
        schema_name: "draft",
        max_tokens: prompt::MAX_TOKENS,
        timeout: None,
    }
}

/// What came back, as a draft. An answer that is not the JSON the schema asked for is an upstream
/// failure and not a validation error: the caller sent a photograph, and what the provider did with
/// it is nothing they can correct. The usage travels with the error because the call was billed
/// whatever the caller got.
pub fn parse(raw: &str, usage: Usage) -> Result<RawDraft, AiError> {
    serde_json::from_str(raw).map_err(|e| AiError::Upstream {
        message: format!(
            "the provider's answer is not a draft ({e}): {}",
            crate::ai::provider::for_the_log(raw)
        ),
        usage: Some(usage),
    })
}

/// Owner ruling, 2026-09-18: at most five properties on a draft. The item endpoints take a
/// hundred; a draft is a form somebody is about to read, and five is what fits on a phone before
/// anyone scrolls.
pub const MAX_DRAFT_PROPERTIES: usize = 5;

/// The spec's number.
pub const MAX_DRAFT_TAGS: usize = 3;

/// The field names a draft may claim to have read off the photo. `location` is deliberately not
/// among them: nothing in this API drafts one.
pub const DRAFTABLE_FIELDS: [&str; 6] = [
    "name",
    "description",
    "properties",
    "tags",
    "serial",
    "barcode",
];

/// Exactly what a provider is asked to produce. Every field but `name` defaults, because a
/// provider that omits one has drafted a thinner item, not a failure.
#[derive(Debug, Default, Deserialize)]
pub struct RawDraft {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default, deserialize_with = "properties_either_shape")]
    pub properties: BTreeMap<String, String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub serial: Option<String>,
    #[serde(default)]
    pub barcode: Option<String>,
    #[serde(default)]
    pub confidence: f64,
    #[serde(default)]
    pub from_image: Vec<String>,
}

/// Reads `properties` whichever of the two shapes a provider used.
///
/// The schema asks for a list of `{"key", "value"}` pairs, because Anthropic's structured output
/// accepts only CLOSED objects -- `additionalProperties` must be `false`, so "an object whose keys
/// I cannot name in advance" cannot be expressed at all. A host that constrains nothing, though,
/// reads the same prompt and usually answers with the plain object a person would write. Both are
/// the same draft, so both are read rather than one of them being a failure.
fn properties_either_shape<'de, D>(d: D) -> Result<BTreeMap<String, String>, D::Error>
where
    D: serde::Deserializer<'de>,
{
    #[derive(Deserialize)]
    struct Pair {
        key: String,
        #[serde(default)]
        value: String,
    }
    #[derive(Deserialize)]
    #[serde(untagged)]
    enum Either {
        Map(BTreeMap<String, String>),
        Pairs(Vec<Pair>),
    }
    Ok(match Either::deserialize(d)? {
        Either::Map(map) => map,
        // Last pair wins on a repeated key, which is the same rule a JSON object follows.
        Either::Pairs(pairs) => pairs.into_iter().map(|p| (p.key, p.value)).collect(),
    })
}

/// The draft a client fills its form from. `model` and `generic` are the server's own answer, not
/// the provider's: a "generic model" label has to say what the operator configured.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AiDraft {
    /// What to call the item. Never empty: a draft without one is refused upstream of here.
    pub name: String,
    pub description: String,
    /// At most five, keys lowercase.
    pub properties: BTreeMap<String, String>,
    /// At most three, lowercase.
    pub tags: Vec<String>,
    /// Only when the characters are visible in the photo.
    pub serial: Option<String>,
    /// Only when the characters are visible in the photo.
    pub barcode: Option<String>,
    /// 0 to 1, the provider's own confidence in the name.
    pub confidence: f64,
    /// The field names read off the photo rather than inferred; a client marks these "drafted".
    pub from_image: Vec<String>,
    /// The model id this came from, as configured.
    pub model: String,
    /// True when the apps should show the "generic model" label.
    pub generic: bool,
}

/// Trims, strips what the item rules refuse, and cuts to `max` characters.
///
/// NUL is refused by every `text` column and by `jsonb` with a different SQLSTATE; control
/// characters are refused in short text by spec section 10. A provider that emits either has not
/// failed -- it has emitted text a person would not notice and the save would.
fn short(value: &str, max: usize) -> String {
    let cleaned: String = value
        .chars()
        .filter(|c| *c != '\u{0}' && !c.is_control())
        .collect();
    cleaned.trim().chars().take(max).collect()
}

/// As [`short`], keeping every control character but NUL: a description is as likely to be a
/// pasted paragraph as an item's is, and the item rules treat it the same way.
fn long(value: &str, max: usize) -> String {
    let cleaned: String = value.chars().filter(|c| *c != '\u{0}').collect();
    cleaned.trim().chars().take(max).collect()
}

/// Property keys a draft may not carry, lowercase, in the two languages this data is in.
///
/// Not a prefix or substring match: `location` is dropped and `dishwasher` is not, and a property
/// called `raumgewicht` is a fact about the thing rather than a claim about where it is. The
/// German half is here because the owner's own inventory is German and a model answering in
/// German would otherwise walk straight past an English-only list.
const LOCATION_KEYS: &[&str] = &[
    "location",
    "place",
    "room",
    "shelf",
    "box",
    "container",
    "where", // and the German ones
    "ort",
    "raum",
    "regal",
    "kiste",
];

/// The key an identifiable brand travels under -- lowercase and English, like every key the
/// prompt names and like the evaluation set's ground truth.
pub const BRAND_KEY: &str = "brand";

/// Values that say "there is no brand" while sitting in the brand property, lowercase, in the two
/// languages this data is in. Owner ruling (#185, 2026-09-21): no identifiable brand means no
/// brand property, so a model that answers `brand: unknown` has told us there is none and the
/// property goes. Matched against the WHOLE value, like [`LOCATION_KEYS`]: `Nonesuch` is a brand,
/// not a `none`.
const NO_BRAND: &[&str] = &[
    "unknown",
    "unbranded",
    "generic",
    "no brand",
    "none",
    "n/a",
    "not visible", // and the German ones
    "unbekannt",
    "keine",
    "keine marke",
    "ohne marke",
];

/// The provider's answer as a draft, or the reason it is not one.
///
/// `Err` has exactly one cause: no name. Everything else is repaired rather than refused, because
/// a thin draft still saves the person most of the typing and a refusal spends an AI action on an
/// empty form.
pub fn normalise(raw: RawDraft, model: &str, generic: bool) -> Result<AiDraft, String> {
    let name = short(&raw.name, NAME_MAX);
    if name.is_empty() {
        return Err("the draft has no name".to_owned());
    }
    let mut properties = BTreeMap::new();
    for (key, value) in raw.properties {
        let key = short(&key, PROPERTY_KEY_MAX + 1).to_lowercase();
        let value = long(&value, PROPERTY_VALUE_MAX + 1);
        // A draft never proposes a location. A photograph cannot show where a thing belongs, so
        // any answer here is the model inventing one, and an invented location is the single most
        // expensive wrong field in an inventory: a person who trusts it looks in the wrong place.
        // The prompt says so too; the prompt is a request and this is the rule.
        if LOCATION_KEYS.contains(&key.as_str()) {
            continue;
        }
        // A brand property that names no brand is not a brand property. The prompt forbids it;
        // this is the rule.
        if key == BRAND_KEY && NO_BRAND.contains(&value.to_lowercase().as_str()) {
            continue;
        }
        // Dropped, not truncated: a key cut to 64 characters is a different key, and a value cut
        // at 4096 is half a sentence nobody asked for. Either is the provider ignoring the schema.
        if key.is_empty()
            || key.chars().count() > PROPERTY_KEY_MAX
            || value.is_empty()
            || value.chars().count() > PROPERTY_VALUE_MAX
        {
            continue;
        }
        properties.insert(key, value);
    }
    // Five, by key order. Any five of six is a judgement nobody here can make for the person who
    // is about to read the form, so the rule is deterministic instead of clever.
    while properties.len() > MAX_DRAFT_PROPERTIES {
        let last = properties
            .keys()
            .next_back()
            .cloned()
            .expect("non-empty while over the limit");
        properties.remove(&last);
    }
    let mut tags: Vec<String> = Vec::new();
    for tag in raw.tags {
        let tag = short(&tag, TAG_MAX).to_lowercase();
        if tag.is_empty() || tags.contains(&tag) {
            continue;
        }
        tags.push(tag);
        if tags.len() == MAX_DRAFT_TAGS {
            break;
        }
    }
    let identifier = |v: Option<String>| {
        v.map(|s| short(&s, PROPERTY_VALUE_MAX))
            .filter(|s| !s.is_empty())
    };
    let mut from_image: Vec<String> = Vec::new();
    for field in raw.from_image {
        let field = field.trim().to_lowercase();
        if DRAFTABLE_FIELDS.contains(&field.as_str()) && !from_image.contains(&field) {
            from_image.push(field);
        }
    }
    Ok(AiDraft {
        name,
        description: long(&raw.description, DESCRIPTION_MAX),
        properties,
        tags,
        serial: identifier(raw.serial),
        barcode: identifier(raw.barcode),
        // A number outside 0..=1 is one no client can draw, and a provider that produced it has
        // told us nothing about its confidence either way.
        confidence: raw.confidence.clamp(0.0, 1.0),
        from_image,
        model: model.to_owned(),
        generic,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn raw(json: serde_json::Value) -> RawDraft {
        serde_json::from_value(json).expect("the fixture parses")
    }

    /// U+009B, a C1 control character. Built rather than written, so no invisible byte lives in
    /// this file and no editor can quietly repair the fixture.
    fn csi() -> char {
        char::from_u32(0x9b).expect("a control character")
    }

    fn nul() -> char {
        char::from_u32(0).expect("nul")
    }

    /// Anthropic's structured output accepts only closed objects: every `"type": "object"` in the
    /// schema must carry `additionalProperties: false`. An open string map is a 400 at the
    /// provider -- found on the first real staging call, 2026-09-18 -- so the schema cannot have
    /// one anywhere, at any depth.
    /// Mutation: give `properties` back its `additionalProperties: {"type":"string"}` -> the walk
    /// finds an object whose `additionalProperties` is not `false` and this fails.
    #[test]
    fn every_object_in_the_provider_schema_is_closed() {
        fn walk(node: &serde_json::Value, path: &str, found: &mut Vec<String>) {
            if node.get("type").and_then(|t| t.as_str()) == Some("object")
                && node.get("additionalProperties") != Some(&serde_json::Value::Bool(false))
            {
                found.push(format!(
                    "{path}: additionalProperties is {:?}, must be false",
                    node.get("additionalProperties")
                ));
            }
            if let Some(map) = node.as_object() {
                for (k, v) in map {
                    walk(v, &format!("{path}/{k}"), found);
                }
            }
            if let Some(items) = node.as_array() {
                for (i, v) in items.iter().enumerate() {
                    walk(v, &format!("{path}/{i}"), found);
                }
            }
        }
        let mut open = Vec::new();
        walk(&crate::ai::prompt::schema_value(), "", &mut open);
        assert!(open.is_empty(), "the provider would answer 400: {open:?}");
    }

    /// Both wire shapes are the same draft: the list of pairs the schema asks for, and the plain
    /// object a host that constrains nothing answers with.
    /// Mutation: drop the `Pairs` arm -> the list fixture fails to deserialise and `raw` panics.
    #[test]
    fn properties_arrive_as_a_map_or_as_a_list_of_pairs() {
        let from_pairs = raw(json!({
            "name": "Drill",
            "properties": [
                { "key": "Brand", "value": "Bosch" },
                { "key": "colour", "value": "blue" }
            ]
        }));
        let d = normalise(from_pairs, "m", false).expect("a draft");
        assert_eq!(d.properties.get("brand").map(String::as_str), Some("Bosch"));
        assert_eq!(d.properties.get("colour").map(String::as_str), Some("blue"));
        let from_map = raw(json!({
            "name": "Drill",
            "properties": { "Brand": "Bosch", "colour": "blue" }
        }));
        assert_eq!(
            normalise(from_map, "m", false).expect("a draft").properties,
            d.properties,
            "the two shapes normalise to the same draft"
        );
    }

    /// The owner's ruling: at most five properties, and six in means five out. A draft with one
    /// property too many is still a good name, a good description and five good properties, and
    /// throwing all of that away would spend an AI action on nothing and make the person type the
    /// item from scratch. Which five is decided by key order rather than by cleverness, because
    /// no rule here can know which of six a person wanted.
    /// Mutation: raise MAX_DRAFT_PROPERTIES to 6 -> the length assertion fails.
    #[test]
    fn six_properties_in_are_the_five_first_by_key_out() {
        let d = normalise(
            raw(json!({
                "name": "Drill",
                "properties": {
                    "Weight": "1.2 kg",
                    "brand": "Bosch",
                    "colour": "blue",
                    "material": "plastic",
                    "size": "18V",
                    "model": "GSB 18"
                }
            })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.properties.len(), MAX_DRAFT_PROPERTIES);
        assert_eq!(
            d.properties.keys().cloned().collect::<Vec<_>>(),
            ["brand", "colour", "material", "model", "size"],
            "the five first by key, with `weight` -- lowercased -- the sixth and dropped"
        );
    }

    /// Keys are lowercased and trimmed, and a property the item rules would refuse is dropped
    /// rather than carried into a form that cannot be saved. A control character inside a key is
    /// repaired rather than fatal: `normalise` refuses only a draft with no name.
    /// Mutation: drop `.to_lowercase()` on the key -> the `brand` assertion fails.
    #[test]
    fn property_keys_are_lowercased_and_the_unsavable_ones_dropped() {
        let long_key = "k".repeat(PROPERTY_KEY_MAX + 1);
        let long_value = "v".repeat(PROPERTY_VALUE_MAX + 1);
        let d = normalise(
            raw(json!({
                "name": "Drill",
                "properties": {
                    " Brand ": " Bosch ",
                    "": "x",
                    long_key: "y",
                    "weight": long_value,
                    format!("ok{}", csi()): "z"
                }
            })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.properties.get("brand").map(String::as_str), Some("Bosch"));
        assert!(
            !d.properties.contains_key(""),
            "an empty key is not a property"
        );
        assert_eq!(
            d.properties.get("ok").map(String::as_str),
            Some("z"),
            "a control character in a key is stripped, not a reason to lose the property"
        );
        assert_eq!(
            d.properties.len(),
            2,
            "the empty key, the over-long key and the over-long value all break an item rule: {:?}",
            d.properties
        );
    }

    /// Owner ruling (#185, 2026-09-21): an identifiable brand is always a `brand` property, and
    /// no identifiable brand means no brand property. A model that fills the slot with "Unknown"
    /// has said there is none; the form must not show a person a brand field to delete. The match
    /// is on the whole value, case aside, so a real brand that merely contains one of the words
    /// survives.
    /// **MUST-RUN mutation:** drop the `NO_BRAND` skip in `normalise` -> `brand: Unknown` reaches
    /// the draft and the first assertion fails.
    /// Mutation: match by substring (`NO_BRAND.iter().any(|n| value.contains(n))`) -> `Nonesuch`
    /// is eaten with `none` and the last assertion fails.
    #[test]
    fn a_brand_that_names_no_brand_is_no_brand_property() {
        for placeholder in ["Unknown", " n/a ", "GENERIC", "Keine Marke", "none"] {
            let d = normalise(
                raw(json!({
                    "name": "Extension cord",
                    "properties": { "Brand": placeholder, "colour": "brown" }
                })),
                "m",
                false,
            )
            .expect("a draft");
            assert!(
                !d.properties.contains_key(BRAND_KEY),
                "{placeholder:?} is no brand: {:?}",
                d.properties
            );
            assert_eq!(
                d.properties.get("colour").map(String::as_str),
                Some("brown"),
                "only the brand goes, not the draft's other properties"
            );
        }
        let d = normalise(
            raw(json!({ "name": "Cordless drill", "properties": { "Brand": "Bosch" } })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(
            d.properties.get(BRAND_KEY).map(String::as_str),
            Some("Bosch")
        );
        // The same word under another key is a fact about the thing, not a missing brand.
        let d = normalise(
            raw(json!({ "name": "Record", "properties": { "brand": "Nonesuch", "model": "unknown" } })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(
            d.properties.get("model").map(String::as_str),
            Some("unknown"),
            "only the brand property is judged by this list"
        );
        assert_eq!(
            d.properties.get(BRAND_KEY).map(String::as_str),
            Some("Nonesuch"),
            "a brand that contains `none` is still a brand"
        );
    }

    /// Tags: lowercased, deduplicated, at most three -- the spec's number.
    /// Mutation: raise MAX_DRAFT_TAGS to 4 -> the length assertion fails.
    #[test]
    fn tags_are_lowercased_deduplicated_and_capped_at_three() {
        let d = normalise(
            raw(json!({
                "name": "Drill",
                "tags": ["Tool", "tool", " power ", "cordless", "blue"]
            })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.tags, ["tool", "power", "cordless"]);
        assert_eq!(d.tags.len(), MAX_DRAFT_TAGS);
    }

    /// A name is the one field a draft cannot be without: the form has nothing to show and the
    /// person has nothing to correct, so this is the provider having failed, not a thin draft.
    /// Mutation: return `Ok` with an empty name -> the `is_err` assertion fails.
    /// The schema now REQUIRES description, properties, tags, confidence and from_image, and a
    /// hosted model honours that. A local model told only by the prompt does not, reliably, so
    /// `normalise` keeps REPAIRING rather than refusing: a field the provider left out becomes its
    /// empty value and the draft is still a draft. The only field whose absence is fatal is `name`,
    /// because there is nothing to repair it to and nothing useful to show a person.
    ///
    /// The choice, stated plainly: **required in the schema, defaulted in the reader.** The schema
    /// is how we ask a capable model for a full answer; the reader is how we stay usable with an
    /// incapable one. Making the reader strict would turn a sloppy local model from "a thin draft
    /// the person can finish" into "a 502 they can do nothing about".
    /// Mutation: remove `#[serde(default)]` from `RawDraft::description` -> this test fails at the
    /// `from_str` with `missing field `description``.
    #[test]
    fn a_provider_that_omits_a_required_field_still_produces_a_draft() {
        // Every required field but `name` left out, the way a small local model answers.
        let raw: RawDraft = serde_json::from_str(r#"{"name":"Moka pot"}"#)
            .expect("a sloppy answer is repaired, not refused");
        let d = normalise(raw, "local-vision", true).expect("still a draft");
        assert_eq!(d.name, "Moka pot");
        assert_eq!(d.description, "");
        assert!(d.properties.is_empty());
        assert!(d.tags.is_empty());
        assert_eq!(d.confidence, 0.0);
        assert!(d.from_image.is_empty());
        assert_eq!(d.serial, None);
        assert_eq!(d.barcode, None);
    }

    #[test]
    fn a_draft_without_a_name_is_not_a_draft() {
        assert!(normalise(raw(json!({ "name": "   " })), "m", false).is_err());
        assert!(
            normalise(raw(json!({ "name": nul().to_string() })), "m", false).is_err(),
            "a name of one NUL is a name of nothing"
        );
        assert!(normalise(raw(json!({ "name": "Drill" })), "m", false).is_ok());
    }

    /// Everything from a provider is untrusted text. The item rules refuse NUL anywhere and
    /// control characters in short text, so a draft carrying either would be a form that answers
    /// 422 the moment it is saved.
    /// Mutation: drop the control-character strip from `short` -> the name assertion fails.
    #[test]
    fn control_characters_are_stripped_and_long_text_is_cut_to_the_item_limits() {
        let d = normalise(
            raw(json!({
                "name": format!("Dr{}ill", csi()),
                "description": format!("line{}one", nul())
            })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.name, "Drill");
        assert_eq!(d.description, "lineone");
        let long = "n".repeat(NAME_MAX + 50);
        let d = normalise(raw(json!({ "name": long })), "m", false).expect("a draft");
        assert_eq!(d.name.chars().count(), NAME_MAX);
    }

    /// A serial or barcode of nothing is not a serial, and a confidence outside 0..=1 is a number
    /// no client can draw. `from_image` names only fields this API has.
    /// Mutation: drop the `clamp` -> the confidence assertion fails.
    #[test]
    fn empty_identifiers_vanish_and_confidence_is_a_fraction() {
        let d = normalise(
            raw(json!({
                "name": "Drill",
                "serial": "  ",
                "barcode": " 4006381333931 ",
                "confidence": 7.5,
                "from_image": ["name", "name", "location", "barcode"]
            })),
            "m",
            false,
        )
        .expect("a draft");
        assert_eq!(d.serial, None);
        assert_eq!(d.barcode.as_deref(), Some("4006381333931"));
        assert_eq!(d.confidence, 1.0);
        assert_eq!(
            d.from_image,
            ["name", "barcode"],
            "`location` is not a field of this API"
        );
    }

    /// The model and the generic flag come from the server, never from the provider's own words:
    /// a client's "generic model" label must say what the operator configured.
    /// Mutation: read `model` out of `RawDraft` instead -> the assertion fails.
    #[test]
    fn the_model_and_the_generic_label_come_from_the_server() {
        let d =
            normalise(raw(json!({ "name": "Drill" })), "claude-sonnet-5", true).expect("a draft");
        assert_eq!(d.model, "claude-sonnet-5");
        assert!(d.generic);
    }
}
