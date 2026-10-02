//! Text embeddings, computed in this process on the CPU.
//!
//! No second service and no provider call: the model is bundled in the container image, so a
//! self-hosted instance searches by meaning with no key, no account and no egress, and a hosted
//! one pays nothing per search. That is the whole reason this is not an API call.
//!
//! Every method here BLOCKS. A forward pass is CPU-bound exactly as an image decode is, and the
//! callers wrap it in `tokio::task::spawn_blocking` for the same reason.

use std::collections::BTreeMap;

pub mod bert;
pub mod fake;
pub mod store;

/// The width of every vector here: the output of intfloat/multilingual-e5-small, and the
/// `vector(384)` the schema declares. A model of another width is a migration.
pub const DIM: usize = 384;

/// The longest passage that is embedded. Several times the model's 512-token window, so the cut
/// removes nothing the model would have read; it stops the tokeniser on a description somebody
/// pasted a page into.
pub const PASSAGE_MAX: usize = 1000;

pub trait Embedder: Send + Sync + 'static {
    /// The model id written into every `item_embeddings` row, so a backfill can tell a row
    /// written by another model from a row that is missing.
    fn model(&self) -> &str;
    fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>>;
    fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>>;
    /// Several queries, one vector each, in order. The default is one `embed_query` per text; a
    /// model that can batch overrides it with one forward pass (#456: a 50-probe duplicate check
    /// spent most of its 2 s budget on 50 single-text passes).
    fn embed_queries(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        texts.iter().map(|t| self.embed_query(t)).collect()
    }
}

/// What an item is, for the purpose of being found: what it is called, what it is, what it is
/// tagged and what is known about it. The `passage: ` prefix is the e5 family's convention and is
/// not decoration -- the model was trained with it, and a passage embedded without it matches its
/// own query measurably worse.
pub fn passage_text(
    name: &str,
    description: &str,
    tags: &[String],
    properties: &BTreeMap<String, String>,
) -> String {
    let mut s = String::with_capacity(PASSAGE_MAX);
    s.push_str("passage: ");
    s.push_str(name.trim());
    if !description.trim().is_empty() {
        s.push('\n');
        s.push_str(description.trim());
    }
    if !tags.is_empty() {
        s.push('\n');
        s.push_str(&tags.join(" "));
    }
    for (k, v) in properties {
        s.push('\n');
        s.push_str(k);
        s.push_str(": ");
        s.push_str(v);
    }
    truncate_on_char_boundary(s, PASSAGE_MAX)
}

/// The question, prefixed the way the e5 family expects. The asymmetry with `passage_text` is the
/// point: the pair was trained together, and a query embedded as a passage matches worse.
pub fn query_text(question: &str) -> String {
    format!("query: {}", question.trim())
}

fn truncate_on_char_boundary(mut s: String, max: usize) -> String {
    if s.len() <= max {
        return s;
    }
    let mut cut = max;
    while !s.is_char_boundary(cut) {
        cut -= 1;
    }
    s.truncate(cut);
    s
}

/// sha256 of the embedded text. `sha2` is already in `api/Cargo.lock` by way of sqlx-postgres, so
/// naming it in Cargo.toml adds a line and no package.
pub fn text_hash(text: &str) -> Vec<u8> {
    use sha2::Digest;
    sha2::Sha256::digest(text.as_bytes()).to_vec()
}

/// A vector as Postgres will read it: `[1,-0.5,0.25]`, no spaces. Bound as `text` and cast with
/// `::vector` at every call site, which is what keeps the `pgvector` crate out of this crate --
/// nothing here ever SELECTs a vector column, so `cargo sqlx prepare` never meets its OID.
pub fn vector_literal(v: &[f32]) -> String {
    let mut s = String::with_capacity(v.len() * 8 + 2);
    s.push('[');
    for (i, x) in v.iter().enumerate() {
        if i > 0 {
            s.push(',');
        }
        s.push_str(&format!("{x}"));
    }
    s.push(']');
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    /// What an item IS, for the purpose of finding it: its name first, then its description, its
    /// tags and its properties. The e5 family wants the `passage: ` prefix on stored text and
    /// `query: ` on the question, and it is the asymmetry that makes the pair work -- a passage
    /// embedded as a query is a measurably worse match.
    /// Mutation: drop the tags line from `passage_text` -> the tag assertion fails.
    #[test]
    fn a_passage_is_the_item_in_the_order_a_person_would_say_it() {
        let text = passage_text(
            "Cordless drill",
            "An 18 V drill with a keyless chuck.",
            &["tool".to_owned(), "power".to_owned()],
            &[("brand".to_owned(), "Bosch".to_owned())]
                .into_iter()
                .collect(),
        );
        assert!(text.starts_with("passage: Cordless drill"), "{text}");
        assert!(text.contains("An 18 V drill"), "{text}");
        assert!(
            text.contains("tool"),
            "a tag is how a person searches: {text}"
        );
        assert!(text.contains("power"), "{text}");
        assert!(text.contains("brand: Bosch"), "{text}");
        assert!(!text.contains("query:"));
        assert_eq!(
            query_text("where is the drill?"),
            "query: where is the drill?"
        );
    }

    /// A passage is bounded, because an item's description is free text and a forward pass over a
    /// thousand words to find a drill is a thousand words of CPU nobody asked for. 1000 bytes is
    /// several times the model's 512-token window, so the cut never removes a token that would
    /// have been read anyway; it stops the tokeniser, not the model.
    /// Mutation: remove the truncation -> the length assertion fails.
    #[test]
    fn a_passage_is_bounded() {
        let long = "x".repeat(10_000);
        let text = passage_text("n", &long, &[], &Default::default());
        assert!(text.len() <= 1000, "{}", text.len());
        assert!(text.starts_with("passage: n"));
    }

    /// The hash is what makes a write that did not change the text free. Same text, same bytes;
    /// one character different, different bytes.
    /// Mutation: return a constant -> the second assertion fails and every item keeps its first
    /// embedding for ever.
    #[test]
    fn the_hash_is_of_the_text_and_nothing_else() {
        assert_eq!(text_hash("passage: a"), text_hash("passage: a"));
        assert_ne!(text_hash("passage: a"), text_hash("passage: b"));
        assert_eq!(text_hash("").len(), 32);
    }

    /// A vector reaches Postgres as a text literal that `::vector` accepts, which is what keeps
    /// the `pgvector` crate out of the dependency list. The format is exact: pgvector parses
    /// `[1,2,3]` and nothing with spaces after the brackets.
    /// Mutation: join with ", " -> pgvector still parses it, so assert the exact string here
    /// rather than a round trip, and this assertion fails.
    #[test]
    fn a_vector_is_a_literal_postgres_will_cast() {
        assert_eq!(vector_literal(&[1.0, -0.5, 0.25]), "[1,-0.5,0.25]");
        assert_eq!(vector_literal(&[]), "[]");
    }
}
