//! The embedder the tests use: deterministic, dependency-free, and as wide as the real one.
//!
//! It is a bag of hashed words, not a language model, and it does not pretend otherwise. Every
//! test that reasons about a ranking needs exactly three facts -- the vectors are `DIM` wide, the
//! same text gives the same vector, and the vectors are unit length so a cosine is comparable --
//! and `with_synonyms` supplies the fourth on demand: two words that mean the same thing. That is
//! enough to test the plumbing of a hybrid retrieval without putting 467 MB of weights into
//! `cargo nextest`. The real model is measured once, by `api/tests/embed_model.rs`.

use std::collections::HashMap;
use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering};

use crate::ai::embed::{DIM, Embedder};

pub struct FakeEmbedder {
    synonyms: HashMap<String, String>,
    calls: AtomicUsize,
    queries: Mutex<Vec<String>>,
}

impl Default for FakeEmbedder {
    fn default() -> Self {
        Self::new()
    }
}

impl FakeEmbedder {
    pub fn new() -> FakeEmbedder {
        FakeEmbedder {
            synonyms: HashMap::new(),
            calls: AtomicUsize::new(0),
            queries: Mutex::new(Vec::new()),
        }
    }

    /// Makes the left word embed as the right one. How a test says "Bohrmaschine is a drill"
    /// without a multilingual model.
    pub fn with_synonyms(pairs: &[(&str, &str)]) -> FakeEmbedder {
        FakeEmbedder {
            synonyms: pairs
                .iter()
                .map(|(a, b)| ((*a).to_owned(), (*b).to_owned()))
                .collect(),
            calls: AtomicUsize::new(0),
            queries: Mutex::new(Vec::new()),
        }
    }

    /// How many forward passes a test caused. What proves a write that did not change an item's
    /// text costs nothing.
    pub fn calls(&self) -> usize {
        self.calls.load(Ordering::SeqCst)
    }

    /// Every text passed to `embed_query`, oldest first: what proves which words a route embedded.
    pub fn queries(&self) -> Vec<String> {
        self.queries
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clone()
    }

    fn vector(&self, text: &str) -> Vec<f32> {
        let mut v = vec![0.0f32; DIM];
        // The e5 prefixes are how a passage and a query differ for the real model. Here they must
        // NOT differ, or no test could ever match a question to an item.
        let body = text
            .strip_prefix("passage: ")
            .or_else(|| text.strip_prefix("query: "))
            .unwrap_or(text);
        for raw in body.split_whitespace() {
            let word: String = raw
                .chars()
                .filter(|c| c.is_alphanumeric())
                .flat_map(|c| c.to_lowercase())
                .collect();
            if word.is_empty() {
                continue;
            }
            let word = self.synonyms.get(&word).cloned().unwrap_or(word);
            v[fnv1a(&word) as usize % DIM] += 1.0;
        }
        // L2 normalisation, so a dot product IS the cosine and a test can compare two of them.
        let norm = v.iter().map(|x| x * x).sum::<f32>().sqrt();
        if norm > 0.0 {
            for x in &mut v {
                *x /= norm;
            }
        }
        v
    }
}

/// FNV-1a, so a bucket is stable across processes and across runs. `DefaultHasher` is explicitly
/// not stable between Rust versions, and a test that depends on a ranking depends on this.
fn fnv1a(s: &str) -> u64 {
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    for b in s.as_bytes() {
        h ^= u64::from(*b);
        h = h.wrapping_mul(0x0000_0100_0000_01b3);
    }
    h
}

impl Embedder for FakeEmbedder {
    fn model(&self) -> &str {
        "fake-hash-384"
    }

    fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        Ok(texts.iter().map(|t| self.vector(t)).collect())
    }

    fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        self.queries
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .push(text.to_owned());
        Ok(self.vector(text))
    }

    /// One call however many texts, as the real model's batch is one forward pass: what lets a
    /// test count that a batch was embedded once and not once per text.
    fn embed_queries(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        self.calls.fetch_add(1, Ordering::SeqCst);
        self.queries
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .extend(texts.iter().cloned());
        Ok(texts.iter().map(|t| self.vector(t)).collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ai::embed::{DIM, Embedder};

    fn cosine(a: &[f32], b: &[f32]) -> f32 {
        a.iter().zip(b).map(|(x, y)| x * y).sum()
    }

    /// The fake is deterministic, unit length and DIM wide, because every test that reasons about
    /// a ranking reasons about those three facts. It is not multilingual and does not pretend to
    /// be: `with_synonyms` is how a test makes two words mean the same thing on purpose, which is
    /// the only property of a real embedder the plumbing tests actually need.
    /// Mutation: drop the normalisation -> the unit-length assertion fails and every cosine in
    /// every retrieval test becomes uncomparable.
    #[test]
    fn the_fake_is_deterministic_unit_length_and_as_wide_as_the_real_one() {
        let e = FakeEmbedder::new();
        let a = e.embed_query("cordless drill").unwrap();
        let b = e.embed_query("cordless drill").unwrap();
        assert_eq!(a.len(), DIM);
        assert_eq!(a, b);
        assert!((cosine(&a, &a) - 1.0).abs() < 1e-5);
        let c = e.embed_query("kitchen pot").unwrap();
        assert!(
            cosine(&a, &c) < 0.5,
            "different words, different directions"
        );
    }

    /// A synonym table is how a test says "these two words mean the same thing" without shipping
    /// a 450 MB model into `cargo nextest`.
    /// Mutation: ignore the table in the word rewrite -> the similarity assertion fails.
    #[test]
    fn synonyms_make_two_languages_meet() {
        let e =
            FakeEmbedder::with_synonyms(&[("bohrmaschine", "drill"), ("akkuschrauber", "drill")]);
        let de = e.embed_query("wo ist die Bohrmaschine").unwrap();
        let en = e
            .embed_passages(&["passage: cordless drill".to_owned()])
            .unwrap();
        assert!(cosine(&de, &en[0]) > 0.3, "{}", cosine(&de, &en[0]));
    }
}
