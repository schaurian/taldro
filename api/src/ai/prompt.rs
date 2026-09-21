//! The one prompt this slice has. A constant, not a template: nothing about the caller, their
//! inventory or their other items reaches the provider, so what leaves this server is one photo
//! and these words -- which is exactly the sentence the clients' privacy copy makes.

use crate::ai::schema::Node;

/// The upper bound on a draft's output tokens. A draft is a name, a sentence and five short
/// properties; 1024 leaves several times that and keeps a runaway response from becoming a bill.
pub const MAX_TOKENS: u32 = 1024;

pub const SYSTEM: &str = "\
You catalogue household and workshop items from a single photograph for a home inventory.
Answer with the JSON object the schema describes and nothing else.

Every field below is required except serial and barcode. An empty list or an empty string is a
fine answer where the photo gives you nothing; a missing field is not.

Rules:
- name: what the thing IS, short and generic, the way a person would label a shelf: 'Random orbit sander', 'DSLR camera body', 'Moka pot'. Two to four words, no marketing copy. Colour, material and size go in properties, not in the name. The only thing that may go in front is the brand, when it is identifiable and helps tell the thing apart from others of its kind, the way a person with two drills labels them: 'Bosch cordless drill'. The model number goes in properties, never in the name -- unless the thing has no generic name a person would use.
- description: one plain sentence of what is visible: what it is, and its condition if the photo shows it. Always answer; write the obvious sentence rather than nothing.
- properties: a list of pairs, each with a key and a value, at most five, and only what is visible or printed on the thing -- brand, model, colour, material, size. Keys are lowercase single words. No key about where the item is kept. An empty list is the right answer when the photo shows none of these, and is better than a guess.
- brand: whenever the brand is identifiable -- printed, embossed, or a logo on the thing -- one property is brand, spelled as it is on the thing, whether or not the name carries it too. No identifiable brand means no brand property: never guess one from the shape, the colour or the style, and never write unknown or generic.
- tags: at most three lowercase words a person would search for. An empty list is allowed.
- serial, barcode: copy the characters only if it is visible in the image. Never guess, never infer from the model name, never complete a partly hidden one. Leave them out when you cannot read them.
- Never guess where the item is kept: no room, no shelf, no box, no location of any kind, in any field.
- confidence: 0 to 1, how sure you are of the name. Answer it honestly; 0 means you could not tell what this is.
- from_image: the field names whose value you read off the photo rather than inferred. An empty list is allowed.
- If the photo shows several things, describe the one in the foreground.
";

/// The user turn. Separate from the system turn because both providers put them in different
/// places, and because a provider that ignores a system turn still gets the instruction.
pub const USER: &str = "Draft the inventory item in this photograph.";

/// The order the schema's fields are sent in, and the order a draft is judged in. Named so a test
/// can pin it against the bytes that actually leave this process.
///
/// **This order is worth output tokens, measured.** With one identical request -- same image, same
/// prompt, same schema, 5 619 input tokens either way -- Claude Sonnet 5 answered with 42-47 output
/// tokens and NO properties when the schema's keys were serialised alphabetically, and 198-211
/// tokens WITH brand, model and colour when they were in the order below. Reproduced twice each
/// (ai/eval/results/2026-09-19.md). Alphabetical order puts `barcode` and `confidence` first and
/// `name` fifth, which reads as a form about identifiers; this order reads as a description of a
/// thing, and the model answers the question it was asked.
pub const FIELD_ORDER: [&str; 8] = [
    "name",
    "description",
    "properties",
    "tags",
    "serial",
    "barcode",
    "confidence",
    "from_image",
];

/// The fields a draft must always carry. Everything a photograph can honestly answer is required,
/// because a field the schema calls optional is a field the model is entitled to omit -- and it
/// did: the first real draft on staging came back `{"name":"Coffee Mug","tags":[...],
/// "properties":{},"description":"","confidence":0.0}`, which is a name and nothing to review.
///
/// `serial` and `barcode` are deliberately NOT here. They are the two fields whose invention would
/// be harmful rather than merely wrong -- a wrong serial number is worse than no serial number --
/// so the schema keeps them optional and the prompt tells the model to leave them out unless it can
/// read the characters. `properties` and `tags` are required and may be EMPTY, which is the honest
/// answer for a plain object, and the prompt says so.
pub const REQUIRED: &[&str] = &[
    "name",
    "description",
    "properties",
    "tags",
    "confidence",
    "from_image",
];

const STRING: Node = Node::Str("string");

const PROPERTY_PAIR: Node = Node::Obj(&[
    ("type", Node::Str("object")),
    ("additionalProperties", Node::Bool(false)),
    ("required", Node::List(&["key", "value"])),
    (
        "properties",
        Node::Obj(&[
            ("key", Node::Obj(&[("type", STRING)])),
            ("value", Node::Obj(&[("type", STRING)])),
        ]),
    ),
]);

const STRING_ARRAY: Node = Node::Obj(&[
    ("type", Node::Str("array")),
    ("items", Node::Obj(&[("type", STRING)])),
]);

const SCHEMA: Node = Node::Obj(&[
    ("type", Node::Str("object")),
    ("additionalProperties", Node::Bool(false)),
    (
        "required",
        Node::List(&[
            "name",
            "description",
            "properties",
            "tags",
            "confidence",
            "from_image",
        ]),
    ),
    (
        "properties",
        // FIELD_ORDER, and a test holds the two together.
        Node::Obj(&[
            ("name", Node::Obj(&[("type", STRING)])),
            ("description", Node::Obj(&[("type", STRING)])),
            (
                "properties",
                Node::Obj(&[("type", Node::Str("array")), ("items", PROPERTY_PAIR)]),
            ),
            ("tags", STRING_ARRAY),
            ("serial", Node::Obj(&[("type", STRING)])),
            ("barcode", Node::Obj(&[("type", STRING)])),
            ("confidence", Node::Obj(&[("type", Node::Str("number"))])),
            ("from_image", STRING_ARRAY),
        ]),
    ),
]);

/// The JSON schema both providers constrain the answer with: Anthropic through
/// `output_config.format`, an OpenAI-compatible host through the prompt's rules.
///
/// Returned as a [`RawValue`](serde_json::value::RawValue) rather than a `Value` because the KEY
/// ORDER is part of the contract with the model and a `serde_json::Value` would sort it away the
/// moment the request body is serialised. See [`FIELD_ORDER`] for the measurement.
///
/// `additionalProperties: false` on EVERY object and no numeric or string constraints anywhere:
/// that is the subset structured output accepts, and a schema outside it is a 400 at the provider
/// rather than a tighter draft. Found the hard way on 2026-09-18, on the first real call against
/// Anthropic: an open string map -- `{"type": "object", "additionalProperties": {"type": "string"}}`
/// -- is refused with "For 'object' type, 'additionalProperties: object' is not supported. Please
/// set 'additionalProperties' to false". There is therefore no way to say "an object with keys I
/// cannot name in advance", so the item's properties travel as a LIST OF PAIRS, which is a closed
/// object and keeps the keys free. [`crate::ai::draft::RawDraft`] reads either shape, because a
/// local model told only by the prompt usually answers with a map.
pub fn schema() -> Box<serde_json::value::RawValue> {
    crate::ai::schema::to_raw(&SCHEMA)
}

/// The schema as a `Value`, for tests and for `draft.rs`'s closed-object walk. Parsed from the
/// very bytes `schema()` produces, so nothing can drift between what is asserted and what is sent
/// -- except the key order, which a `Value` cannot hold and which has its own test.
pub fn schema_value() -> serde_json::Value {
    serde_json::from_str(schema().get()).expect("valid JSON")
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Three rules the prompt must state, because they are the three the model gets wrong and
    /// they are the three a person cannot check from a photo they did not take.
    /// Mutation: delete the serial sentence from SYSTEM -> the first assertion fails.
    #[test]
    fn the_prompt_states_the_rules_a_draft_is_judged_by() {
        let system = SYSTEM.to_lowercase();
        assert!(
            system.contains("only if it is visible in the image"),
            "the prompt must forbid inventing a serial or a barcode"
        );
        assert!(
            system.contains("never guess where the item is kept"),
            "a location is the one thing the photo cannot know and the person already knows"
        );
        assert!(
            system.contains("lowercase"),
            "property keys are normalised to lowercase"
        );
        assert!(
            system.contains("at most five"),
            "the owner's ruling is in the prompt, not only in the code"
        );
        assert!(
            !system.contains("{"),
            "the prompt is a constant, not a template with holes"
        );
        assert!(
            system.contains("the model number goes in properties, never in the name"),
            "a name says what the thing IS; the owner's naming ruling belongs in the prompt"
        );
        assert!(
            system.contains("an empty list is the right answer"),
            "properties are required, so the prompt must say what an honest empty answer looks like"
        );
    }

    /// The owner's brand convention (#185, 2026-09-21): the brand goes in the name when it helps
    /// tell things apart, AND always as a `brand` property when one is identifiable -- never an
    /// invented one. A brand is the field a model is likeliest to "know" from a shape: a green
    /// sander looks like a Bosch, and a person who trusts that draft files somebody else's sander
    /// under the wrong maker. So the prompt says in as many words that no identifiable brand means
    /// no brand property, the same principle that keeps `serial` and `barcode` optional (#269).
    /// **MUST-RUN mutation:** delete the "no identifiable brand means no brand property" sentence
    /// from SYSTEM -> the first assertion fails with `the prompt must forbid inventing a brand`.
    /// Mutation: restore the old "the brand and the model go in properties, never in the name"
    /// ruling -> the last assertion fails.
    #[test]
    fn the_prompt_states_the_brand_convention_and_forbids_an_invented_brand() {
        let system = SYSTEM.to_lowercase();
        assert!(
            system.contains("no identifiable brand means no brand property"),
            "the prompt must forbid inventing a brand"
        );
        assert!(
            system.contains("never guess one"),
            "a brand read off a shape or a colour is a guess, and the prompt must say so"
        );
        assert!(
            system.contains("one property is brand"),
            "an identifiable brand is always a property, under the key the eval and the items use"
        );
        assert!(
            system.contains("'bosch cordless drill'"),
            "the owner's own example of a brand in the name"
        );
        assert!(
            system.contains("the only thing that may go in front is the brand, when it is"),
            "the brand goes in the name only when it helps, and only an identifiable one"
        );
        // Measured (ai/eval/results/2026-09-21.md): "helps tell the thing apart" on its own was
        // read as licence for any distinguishing word -- "Pink stapler", "Brass trumpet" -- and
        // cost Sonnet 5 four exact names that had nothing to do with a brand.
        assert!(
            system.contains("colour, material and size go in properties, not in the name"),
            "the brand is the one word the convention lets into a name"
        );
        assert!(
            !system.contains("the brand and the model go in properties, never in the name"),
            "the ruling of 2026-09-19 kept the brand out of the name; the owner reversed it on 2026-09-21"
        );
    }

    /// The schema is what both providers constrain their output with, and structured output
    /// refuses a schema with anything but `additionalProperties: false` on every object.
    /// Mutation: drop the `additionalProperties` line -> the assertion fails.
    #[test]
    fn the_schema_is_one_a_provider_will_accept() {
        let s = schema_value();
        assert_eq!(s["type"], "object");
        assert_eq!(s["additionalProperties"], false);
        for field in [
            "name",
            "description",
            "properties",
            "tags",
            "serial",
            "barcode",
            "confidence",
            "from_image",
        ] {
            assert!(
                s["properties"][field].is_object(),
                "{field} is missing from the schema"
            );
        }
        // The item's properties travel as a list of closed pairs, not as an open string map:
        // Anthropic's structured output refuses `additionalProperties: {...}` outright.
        let props = &s["properties"]["properties"];
        assert_eq!(props["type"], "array");
        assert_eq!(props["items"]["type"], "object");
        assert_eq!(props["items"]["additionalProperties"], false);
        assert_eq!(
            props["items"]["required"],
            serde_json::json!(["key", "value"])
        );
        assert_eq!(props["items"]["properties"]["key"]["type"], "string");
        assert_eq!(props["items"]["properties"]["value"]["type"], "string");
    }

    /// Everything a photograph can honestly answer is REQUIRED, because a field the schema calls
    /// optional is a field the model is entitled to omit -- and it did. `serial` and `barcode` stay
    /// optional on purpose: they are the two whose invention would be harmful rather than merely
    /// wrong, and requiring them would invite exactly what the prompt forbids.
    /// **MUST-RUN mutation:** drop `"properties"` from `REQUIRED` -> the first assertion fails with
    /// `properties must be required, or the model omits it and a draft is a name and nothing else`.
    #[test]
    fn every_field_a_photo_can_answer_is_required() {
        let s = schema_value();
        let required: Vec<&str> = s["required"]
            .as_array()
            .expect("required is a list")
            .iter()
            .map(|v| v.as_str().expect("a field name"))
            .collect();
        for field in [
            "name",
            "description",
            "properties",
            "tags",
            "confidence",
            "from_image",
        ] {
            assert!(
                required.contains(&field),
                "{field} must be required, or the model omits it and a draft is a name and nothing else"
            );
        }
        for field in ["serial", "barcode"] {
            assert!(
                !required.contains(&field),
                "{field} must stay optional: requiring it invites the invention the prompt forbids"
            );
        }
        assert_eq!(required, REQUIRED, "REQUIRED is the schema's own list");
    }

    /// The key order of the bytes that actually leave this process, not of a `Value` that would
    /// have sorted them. Worth 150 output tokens and every property of a draft -- see the
    /// measurement on [`FIELD_ORDER`].
    /// **MUST-RUN mutation:** swap `name` and `description` in `SCHEMA`'s `properties` -> this test
    /// fails naming both positions, while every structural assertion above stays green, which is
    /// exactly why the order needs a test of its own.
    #[test]
    fn the_schema_is_sent_in_the_order_a_thing_is_described_in() {
        let bytes = schema();
        let text = bytes.get();
        // The positions of the eight field names inside the serialised `properties` object.
        let props_at = text
            .find("\"properties\":{\"name\"")
            .expect("the properties object opens with name");
        let tail = &text[props_at..];
        let mut last = 0usize;
        for field in FIELD_ORDER {
            let needle = format!("\"{field}\":");
            let at = tail[last..]
                .find(&needle)
                .map(|i| last + i)
                .unwrap_or_else(|| panic!("{field} is out of order or missing in {tail}"));
            assert!(at >= last, "{field} came before its predecessor");
            last = at + needle.len();
        }
        // And the pair inside a property is key-then-value, for the same reason.
        let pair_at = text.find("\"key\":{\"type\":\"string\"},\"value\":");
        assert!(
            pair_at.is_some(),
            "a property pair must serialise key before value: {text}"
        );
    }
}
