//! intfloat/multilingual-e5-small on the CPU, through candle.
//!
//! 12 layers, hidden width 384, 100 languages, 384-dimensional L2-normalised output after mean
//! pooling over the attention mask. German and English are the two this household needs and are
//! both well inside what it was trained on; "Bohrmaschine" and "cordless drill" land near each
//! other, which is the whole point of not using `ilike` alone.
//!
//! The weights are baked into the container image at build time (see deploy/Dockerfile) because
//! the API pod has no general egress: nothing here downloads anything, ever.

use std::path::Path;
use std::sync::Mutex;

use candle_core::{DType, Device, Tensor};
use candle_nn::VarBuilder;
use candle_transformers::models::bert::{BertModel, Config as BertConfig};
use tokenizers::Tokenizer;

use crate::ai::embed::{DIM, Embedder};

/// What goes into `item_embeddings.model`. The repository name and the commit it was pinned at,
/// so a row read a year from now says exactly which weights wrote it.
pub const MODEL_ID: &str = "intfloat/multilingual-e5-small@614241f6";

/// At most this many passages in one forward pass. Large enough that a backfill is not a hundred
/// thousand tiny matmuls, small enough that one batch's activations stay well inside the pod.
pub const BATCH: usize = 32;

pub struct BertEmbedder {
    // One model behind one mutex. Every call already runs on `spawn_blocking`, and the forward
    // pass is what the CPU budget is for: letting two of them in at once on a 1000m slice would
    // make both slower and neither earlier.
    inner: Mutex<Inner>,
}

struct Inner {
    model: BertModel,
    tokenizer: Tokenizer,
    device: Device,
}

impl BertEmbedder {
    /// Loads `config.json`, `tokenizer.json` and `model.safetensors` from `dir`.
    ///
    /// Fallible and called at boot, because a server that starts without its model and answers
    /// every search with word matches only would be a server that silently lost a feature.
    pub fn load(dir: &Path) -> anyhow::Result<BertEmbedder> {
        let device = Device::Cpu;
        let config: BertConfig = serde_json::from_slice(&std::fs::read(dir.join("config.json"))?)?;
        anyhow::ensure!(
            config.hidden_size == DIM,
            "the model at {} is {} wide and the schema holds {DIM}",
            dir.display(),
            config.hidden_size
        );
        let tokenizer = Tokenizer::from_file(dir.join("tokenizer.json"))
            .map_err(|e| anyhow::anyhow!("the tokenizer: {e}"))?;
        // SAFETY: mmap of a file this process owns for its whole life. The same call candle's own
        // examples make.
        let vb = unsafe {
            VarBuilder::from_mmaped_safetensors(
                &[dir.join("model.safetensors")],
                DType::F32,
                &device,
            )?
        };
        let model = BertModel::load(vb, &config)?;
        tracing::info!(model = MODEL_ID, dir = %dir.display(), "embedding model loaded");
        Ok(BertEmbedder {
            inner: Mutex::new(Inner {
                model,
                tokenizer,
                device,
            }),
        })
    }

    fn forward(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        let mut out = Vec::with_capacity(texts.len());
        let inner = self.inner.lock().expect("the embedding model");
        for chunk in texts.chunks(BATCH) {
            let encodings = inner
                .tokenizer
                .encode_batch(chunk.to_vec(), true)
                .map_err(|e| anyhow::anyhow!("tokenising: {e}"))?;
            let max = encodings.iter().map(|e| e.len()).max().unwrap_or(1).max(1);
            let mut ids: Vec<u32> = Vec::with_capacity(chunk.len() * max);
            let mut mask: Vec<u32> = Vec::with_capacity(chunk.len() * max);
            for e in &encodings {
                ids.extend(e.get_ids().iter().copied());
                mask.extend(e.get_attention_mask().iter().copied());
                for _ in e.len()..max {
                    ids.push(0);
                    mask.push(0);
                }
            }
            let shape = (chunk.len(), max);
            let ids = Tensor::from_vec(ids, shape, &inner.device)?;
            let mask = Tensor::from_vec(mask, shape, &inner.device)?;
            let token_type = ids.zeros_like()?;
            let hidden = inner.model.forward(&ids, &token_type, Some(&mask))?;
            // Mean pooling over the attention mask, then L2 normalisation: what the model card
            // specifies, and what makes the cosine distance pgvector computes the right one.
            let mask_f = mask.to_dtype(DType::F32)?.unsqueeze(2)?;
            let summed = (&hidden * &mask_f.broadcast_as(hidden.shape())?)?.sum(1)?;
            let counts = mask_f.sum(1)?.clamp(1e-9f32, f32::INFINITY)?;
            let pooled = summed.broadcast_div(&counts)?;
            let norm = pooled
                .sqr()?
                .sum_keepdim(1)?
                .sqrt()?
                .clamp(1e-12f32, f32::INFINITY)?;
            let normalised = pooled.broadcast_div(&norm)?;
            out.extend(normalised.to_vec2::<f32>()?);
        }
        Ok(out)
    }
}

impl Embedder for BertEmbedder {
    fn model(&self) -> &str {
        MODEL_ID
    }
    fn embed_passages(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        self.forward(texts)
    }
    fn embed_query(&self, text: &str) -> anyhow::Result<Vec<f32>> {
        Ok(self
            .forward(std::slice::from_ref(&text.to_owned()))?
            .pop()
            .expect("one in, one out"))
    }
    /// One forward pass per `BATCH`. Padding does not move a vector: the pooled sum is masked, and
    /// `tests/embed_model.rs::padding_does_not_change_a_vector` holds the real model to that.
    fn embed_queries(&self, texts: &[String]) -> anyhow::Result<Vec<Vec<f32>>> {
        self.forward(texts)
    }
}
