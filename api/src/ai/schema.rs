//! A JSON object whose keys are serialised in the order they are WRITTEN, for the two schemas this
//! API constrains a provider's answer with.
//!
//! `serde_json::json!` cannot do this. Without the `preserve_order` feature -- which this crate
//! does not enable, because it would change the key order of `api/openapi.json` and of every
//! exported `inventory.json`, and both are compared against committed goldens -- its `Map` is a
//! `BTreeMap`, so every object it builds is serialised ALPHABETICALLY.
//!
//! That is not cosmetic. With one identical request -- same image, same prompt, same schema, 5 619
//! input tokens either way -- Claude Sonnet 5 answered with 42-47 output tokens and NO properties
//! when the draft schema's keys were serialised alphabetically, and 198-211 tokens WITH brand,
//! model and colour when they were in the order a thing is described in. Reproduced twice each
//! (ai/eval/results/2026-09-19.md). A schema is read by the model as a form, and the order of a
//! form's fields is what it is asked first.
//!
//! Shared by [`crate::ai::prompt`] (the draft schema) and [`crate::ai::ask`] (the answer schema),
//! so the second one cannot quietly be built with `json!` and lose the property.

/// One node of a JSON schema. Only the four shapes these two schemas need: structured output
/// accepts a narrow subset -- every object closed with `additionalProperties: false` and no
/// numeric or string constraints anywhere -- and a node type that could express more would invite
/// a schema a provider answers 400 to.
pub enum Node {
    Str(&'static str),
    Bool(bool),
    List(&'static [&'static str]),
    Obj(&'static [(&'static str, Node)]),
}

impl serde::Serialize for Node {
    fn serialize<S: serde::Serializer>(&self, ser: S) -> Result<S::Ok, S::Error> {
        use serde::ser::SerializeMap;
        match self {
            Node::Str(v) => ser.serialize_str(v),
            Node::Bool(v) => ser.serialize_bool(*v),
            Node::List(v) => ser.collect_seq(v.iter()),
            Node::Obj(pairs) => {
                let mut m = ser.serialize_map(Some(pairs.len()))?;
                for (k, v) in pairs.iter() {
                    m.serialize_entry(k, v)?;
                }
                m.end()
            }
        }
    }
}

/// A schema as the BYTES it will be sent as, with its key order intact.
pub fn to_raw(node: &Node) -> Box<serde_json::value::RawValue> {
    serde_json::value::to_raw_value(node).expect("a schema is a constant and serialises")
}
