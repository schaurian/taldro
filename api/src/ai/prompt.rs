//! The one prompt this slice has. A constant, not a template: nothing about the caller, their
//! inventory or their other items reaches the provider, so what leaves this server is one photo
//! and these words -- which is exactly the sentence the clients' privacy copy makes.

/// The upper bound on a draft's output tokens. A draft is a name, a sentence and five short
/// properties; 1024 leaves several times that and keeps a runaway response from becoming a bill.
pub const MAX_TOKENS: u32 = 1024;

pub const SYSTEM: &str = "\
You catalogue household and workshop items from a single photograph for a home inventory.
Answer with the JSON object the schema describes and nothing else.

Rules:
- name: what a person would call this thing, two to four words, no marketing copy.
- description: one sentence about what it is and its condition. Leave it empty if the photo says nothing worth a sentence.
- properties: a list of pairs, each with a key and a value, at most five, and only facts the photo shows or the object plainly is. Keys are lowercase single words such as brand, colour, material, model, size. No key about where the item is kept.
- tags: at most three lowercase words a person would search for.
- serial, barcode: copy the characters only if it is visible in the image. Never guess, never infer from the model name, never complete a partly hidden one. Leave them out when you cannot read them.
- Never guess where the item is kept: no room, no shelf, no box, no location of any kind, in any field.
- confidence: 0 to 1, how sure you are of the name.
- from_image: the field names whose value you read off the photo rather than inferred.
- If the photo shows several things, describe the one in the foreground.
";

/// The user turn. Separate from the system turn because both providers put them in different
/// places, and because a provider that ignores a system turn still gets the instruction.
pub const USER: &str = "Draft the inventory item in this photograph.";

/// The JSON schema both providers constrain the answer with: Anthropic through
/// `output_config.format`, an OpenAI-compatible host through `response_format` and this text.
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
pub fn schema() -> serde_json::Value {
    serde_json::json!({
        "type": "object",
        "additionalProperties": false,
        "required": ["name"],
        "properties": {
            "name": { "type": "string" },
            "description": { "type": "string" },
            "properties": {
                "type": "array",
                "items": {
                    "type": "object",
                    "additionalProperties": false,
                    "required": ["key", "value"],
                    "properties": {
                        "key": { "type": "string" },
                        "value": { "type": "string" }
                    }
                }
            },
            "tags": { "type": "array", "items": { "type": "string" } },
            "serial": { "type": "string" },
            "barcode": { "type": "string" },
            "confidence": { "type": "number" },
            "from_image": { "type": "array", "items": { "type": "string" } }
        }
    })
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
    }

    /// The schema is what both providers constrain their output with, and structured output
    /// refuses a schema with anything but `additionalProperties: false` on every object.
    /// Mutation: drop the `additionalProperties` line -> the assertion fails.
    #[test]
    fn the_schema_is_one_a_provider_will_accept() {
        let s = schema();
        assert_eq!(s["type"], "object");
        assert_eq!(s["additionalProperties"], false);
        assert_eq!(s["required"], serde_json::json!(["name"]));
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
}
