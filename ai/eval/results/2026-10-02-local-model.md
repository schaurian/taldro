# Local model evaluation, 2026-10-02: the self-hosted reference (#379)

> **PROVISIONAL.** The draft set's truth is the unreviewed 40-photograph truth of 2026-09-19/21,
> and the ask set (`ai/eval/ask/questions.json`) was written by an AI assistant for this run (the
> #185 convention). Neither was changed after seeing an answer.

The question: is a model on the owner's own GPUs, behind `TALDRO_AI_PROVIDER=openai-compatible`,
good enough to document as the reference for self-hosters who will not send photographs to
Anthropic?

- Evaluator: `ai_eval` built from `e36faba2` (branch `docs-ai-local-model-eval`). It adds, for
  this file: per-call latency and drafted tags in the draft TSV, `--timeout` (measure past the
  API's 30 s ceiling), `--find` (find-by-photo's draft step) and `--ask <set>`. The provider code
  under test (`api/src/ai/`) is main's, unchanged.
- Photographs: the same 40 as 2026-09-21, downscaled to a 2048 px long edge (what the apps send:
  `DraftViewModel.MAX_EDGE`). One at a time, no retries, both providers on the same files.
- Sonnet: `claude-sonnet-5` on Anthropic, $2 / $10 per MTok.
- Local: Huihui-Qwen3.8-27B-abliterated UD-Q6_K_XL + mmproj bf16, llama.cpp `server-vulkan` on
  w0, split across two RX 7800 XT (16 GiB each), `huihui-qwen3.8-27b-q6`. Measured twice: as the
  lab serves it (`--reasoning-effort medium`, thinking on) and with thinking off
  (`--chat-template-kwargs '{"enable_thinking":false}'`). The lab was restored afterwards.
- Raw output: `w0:/mnt/build/taldro-eval/results/2026-10-02-{draft,find,ask}-{sonnet-5,local-think-medium,local-nothink}.{tsv,log}`.

## Draft from a photograph (40 photographs)

| | Sonnet 5 | local, thinking on | **local, thinking off** |
|---|---|---|---|
| name exact, brand ignored | 67.5 % | 62.5 % | **65.0 %** |
| name token F1 | 0.843 | 0.796 | **0.793** |
| brand exact (over 17) | 100 % | 100 % | **100 %** |
| brand where the truth has none (of 23) | 2 | 3 | 3 |
| property recall (over 35) | 49.0 % | 100 % | **99.0 %** |
| property value accuracy | 62.9 % | 81.9 % | **81.4 %** |
| tags | 40 / 40 drafts carry 3 | 40 / 40 | 40 / 40 |
| failed (schema, parse, timeout) | 0 | 0 | **0** |
| latency p50 / p95 | 3.0 / 4.9 s | 24.6 / 35.7 s | **19.2 / 23.2 s** |
| over 25 s (the default timeout) | 0 | 19 | **1** |
| over 29 s (the highest timeout the API accepts) | 0 | 14 | **1** |
| mean input / output tokens | 4 658 / 168 | 3 286 / 297 | 3 288 / 169 |
| cost per draft | $0.0110 | 0 | 0 |

Tags and descriptions are not scored: the truth has neither (`ai/eval/README.md`). Every draft on
every model carried three tags and a description.

What it says:

- **Names are close.** 65.0 % against 67.5 % exact is one photograph, inside the 2.5–5 point noise
  of one run (2026-09-21). Of the 14 local misses with thinking off, 10 are wording: a synonym, an
  extra word, or a model or maker the scorer does not strip ("Bose over-ear headphones", "Leitz
  paper punch", "Nintendo 64 controller", "Hewlett-Packard calculator"). Four are misreadings:
  the trumpet as a "Brass cornet", the pruning shears as a "Grafting pruner", the cassette as a
  "Bicycle rear derailleur", the USB charger as an "ORICO power supply". With thinking on the
  misreadings were different ones (an HDMI cable as "DVI cable", the USB charger as a "drive
  enclosure"). Sonnet's 13 misses are wording too ("Bicycle rear wheel" for the cassette is its
  one misreading).
- **Brands are perfect on both**, and the local model's three "brands the truth has none" are
  printed on the thing (PM on the hammer, Shimano, Advion), as Sonnet's were.
- **Properties look better than Sonnet's, and are not.** Key recall counts the truth's keys the
  draft has; the local model writes many more properties per draft, so it hits nearly all of them.
  Read the 100 % as "verbose", not "better".
- **Thinking buys nothing.** Same quality, 75 % more output tokens, and 14 of 40 drafts past the
  29 s ceiling.
- **JSON held.** 0 of 96 calls per configuration failed to parse, with `response_format: json_object`
  (what taldro sends; llama.cpp turns it into a JSON grammar) and the schema in the system turn.
  No `json_schema` grammar was needed. The `maxItems` padding of 2026-09-17 did not show: the draft
  schema has no free-text array.
- **The one late draft was the first call after a restart** (30.7 s, warm-up). Steady state: p95
  23.2 s, max 23.9 s.

## Find-by-photo's draft step (40 photographs)

The find prompt and schema, with the photograph's true name among a sample of 12 of the set's
names (what `retrieve::recent_names` sends for an inventory that holds the thing).

| | Sonnet 5 | local, thinking on | **local, thinking off** |
|---|---|---|---|
| name exact | 92.5 % | 87.5 % | **87.5 %** |
| name token F1 | 0.960 | 0.900 | **0.917** |
| brand exact (over 17) | 94.1 % | 100 % | **100 %** |
| failed | 0 | 0 | **0** |
| latency p50 / p95 | 4.3 / 9.0 s | 34.1 / 59.1 s | **20.2 / 24.4 s** |
| over 25 s / over 29 s | 0 / 0 | 35 / 27 | **1 / 0** |
| mean output tokens | 195 | 462 | 193 |

## Ask taldro (16 questions)

`ai/eval/ask/questions.json`: a 24-item household, the whole of it in the prompt's three blocks
(an inventory that small is returned whole by the meaning search), 16 questions in English and
German. Right means the answer cites an expected item.

| | Sonnet 5 | local, thinking on | **local, thinking off** |
|---|---|---|---|
| cites an expected item | 16 / 16 | 14 / 16 | **14 / 16** |
| failed | 0 | 0 | **0** |
| latency p50 / p95 | 2.0 / 2.8 s | 21.7 / 43.6 s | **9.6 / 13.3 s** |
| mean input / output tokens | 3 090 / 103 | 2 597 / 331 | 2 589 / 81 |

The local model's two misses are the set's, not the model's: "Which Makita tools do I own?" and
"Where are the Christmas lights?" are answered by a property and a description, and the ask prompt
carries neither (each line is id, name, place, quantity, children, changed). The local model said
so ("no items are explicitly labelled with that brand name"); Sonnet cited the drill, which was
right, along with the hammer and the screwdrivers, which was a guess. On the 14 questions the prompt
can answer, both are 14 / 14.

## The configuration that worked

llama.cpp `server-vulkan`, the w0 lab's `compose.qwen38-dual.yaml` with one change:

| Setting | Value | Why |
|---|---|---|
| Model | Qwen3.8-27B UD-Q6_K_XL + mmproj bf16 | ~14.9 + 14.7 GB across two 16 GiB cards, vision on GPU |
| `--split-mode` | `layer` | two cards |
| Context | 65 536 served; **8 192 is enough** | the largest request was ~3.6 k tokens |
| `n_parallel` | 1 | one draft at a time; a second request queues behind the first |
| batch / ubatch | 2048 / 2048 | ubatch below an image's token count crashes the server (lab gotcha) |
| KV cache | q8_0 / q8_0, flash attention on | |
| **Thinking** | **off**: `--chat-template-kwargs '{"enable_thinking":false}'` | taldro sends no `chat_template_kwargs`, so it must be the server's default |
| Response format | `json_object` as taldro sends it; schema in the prompt | 0 failures; no grammar needed |
| Measured speed | prefill ~330 tok/s, generation ~17.5 tok/s | |

> **Superseded, 2026-12-25.** The 29 s ceiling below was true on 2026-10-02 and is not any more:
> `TALDRO_AI_TIMEOUT` now accepts 1 s to 300 s (`MAX_AI_TIMEOUT` in `api/src/config.rs`), the
> route deadlines follow it, and a local host's first call after idle is retried once. Current
> guidance: `docs/self-hosting.md`, *Local AI*. The measured rows above ("over 29 s") stay as
> measured.

What a self-hoster sets in taldro:

```sh
TALDRO_AI_PROVIDER=openai-compatible
TALDRO_AI_ENDPOINT=http://<host>:8080/v1/chat/completions
TALDRO_AI_MODEL=<the server's model alias>
TALDRO_AI_TIMEOUT=29s
```

`TALDRO_AI_TIMEOUT` cannot go longer: the API refuses 30 s and above at boot, because the request
deadline is 30 s (AI spec, Configuration). So "a longer timeout" is not available to a self-hoster;
29 s is the ceiling, and the default 25 s is enough for this configuration's steady state (p95
23.2 s draft, 24.4 s find) with almost no margin. Anything slower than this pair of cards — one
card with CPU offload (~3 tok/s, 2026-09-28), thinking on, a second concurrent user on one slot —
will time out as a 502.

`TALDRO_AI_GENERIC` defaults to `true` for this provider, which is right: the apps label the drafts
as a generic model's.

## Recommendation

**Yes, as the quality reference; with a caveat as the hardware reference.** On this set a 27B
model on two consumer cards drafts names within noise of Sonnet 5 (65.0 % vs 67.5 %), reads brands
as well, follows the JSON schema without a grammar, and answers the questions the ask prompt can
answer. It is 6x slower (19 s vs 3 s per draft), which a person adding one thing can live with.

The caveat is the timeout: it fits under taldro's 25 s default only with thinking off, one request
at a time, and a warm model. Before documenting it in `docs/self-hosting.md`:

1. Say thinking must be off on the server (or have the openai-compatible provider send
   `chat_template_kwargs: {"enable_thinking": false}` itself — a code change, not made here).
2. Say `TALDRO_AI_TIMEOUT=29s` and why it cannot go higher. *(Superseded 2026-12-25: the
   timeout goes to 300 s; see the note above.)*
3. The issue's planned Ollama layout (vision model on one card, embeddings and speech on the other)
   is not what was measured: this model needs both cards. A model that fits one 16 GiB card
   (Qwen3.5-9B Q8, 4–8 s per photo in the 2026-09-17 lab notes) is the obvious next measurement.
4. Bulk intake is out of reach on this model: its calibration hit 60 s on 5 of 5 (2026-10-01).

## Spent at the provider

$1.04 at list price: Sonnet draft $0.44, find $0.48, ask ~$0.12. The local runs cost nothing but
electricity and about two hours of the lab.

## Addendum: one card, Qwen3.5-9B, thinking off from the client (2026-10-02, later)

The recommendation's third point: a model that fits **one** 16 GiB card. Same 40 photographs at
2048 px, same ask set, same scorer, one call at a time, no retries.

- Evaluator: `ai_eval` built from `7d1d6b23` (PR #528), which adds `TALDRO_AI_EXTRA_BODY`.
- Model: Qwen3.5-9B Q8_0 + mmproj BF16 (`lmstudio-community/Qwen3.5-9B-GGUF:Q8_0`), llama.cpp
  `server-vulkan`, `--device Vulkan0` (one RX 7800 XT, 10.4 GB VRAM used, the other card idle),
  context 16 384, 1 slot, batch/ubatch 2048, the lab's default compose otherwise.
- **Thinking was left on at the server** and turned off by taldro itself:
  `TALDRO_AI_EXTRA_BODY='{"chat_template_kwargs":{"enable_thinking":false}}'`. A probe before the
  run showed the switch working: the same one-word question answered in 222 output tokens (699
  characters of reasoning) without it and 2 with it.
- Raw output: `w0:/mnt/build/taldro-eval/results/2026-10-02-{draft,find,ask}-local9b-nothink-client.{tsv,log}`.
  The lab was restored to `huihui-qwen3.8-27b-q6` (`start-qwen38-dual.sh`) afterwards.

| | Sonnet 5 | 27B, two cards, thinking off | **9B, one card, thinking off** |
|---|---|---|---|
| draft: name exact | 67.5 % | 65.0 % | **57.5 %** |
| draft: name token F1 | 0.843 | 0.793 | **0.801** |
| draft: brand exact (over 17) | 100 % | 100 % | **100 %** |
| draft: property value accuracy | 62.9 % | 81.4 % | **74.3 %** |
| draft: failed | 0 | 0 | **0** |
| draft: latency p50 / p95 | 3.0 / 4.9 s | 19.2 / 23.2 s | **8.3 / 11.4 s** |
| draft: over 25 s | 0 | 1 | **1** (the first call, 25.9 s, warm-up) |
| find: name exact | 92.5 % | 87.5 % | **85.0 %** (34 of 40) |
| find: failed | 0 | 0 | **2** |
| find: latency p50 / p95 | 4.3 / 9.0 s | 20.2 / 24.4 s | **8.7 / 11.5 s** |
| ask: cites an expected item | 16 / 16 | 14 / 16 | **16 / 16** |
| ask: latency p50 / p95 | 2.0 / 2.8 s | 9.6 / 13.3 s | **3.4 / 4.7 s** |
| mean output tokens (draft) | 168 | 169 | 186 |

What it says:

- **Ten points of names for half the latency and half the hardware.** Of the 17 draft misses, 15
  are wording the scorer does not forgive (a maker in the name: "Bosch angle grinder", "Toshiba
  microwave", "Leitz punch"; "Tool box", "Aérosol can", "Hiking backpack with poles"). Two are
  misreadings, and they are the two the 27B made: the cassette as a "Bicycle rear derailleur" and
  the USB charger as an "Orico power supply".
- **Find had two failures the 27B never had**: on 2 of 40 photographs the answer echoed the JSON
  schema instead of filling it, which taldro refuses as "not a draft" (a 502 to the person, the
  action not spent). The other 38 named the thing at 89.5 %.
- **Ask was 16 / 16**, including the two questions the prompt cannot really answer, so it guessed
  the way Sonnet did. One answer quoted an item's id in its text ("mit der ID 01a0fdb8-…"): a
  wart, not a wrong answer.
- **Fast enough for the default timeout.** p95 under 12 s everywhere; only the cold first call
  passed 25 s. `TALDRO_AI_TIMEOUT=60s` covers the warm-up with room.

**Verdict:** the 9B on one card is the practical reference for a self-hoster with one 16 GiB card:
names ten points under Sonnet, brands as good, answers in under 12 s. The 27B on two cards is the
quality reference (names within noise of Sonnet) at about 20 s. Both need thinking off, which
taldro can now send itself.
