# AI, first release: ask taldro and autofill from photo

Design, 2026-09-17. Issues #185 (foundation) and #180 (features). Owner decisions recorded as **Decision**.

## Goals
- **Ask taldro:** a chat you type or talk to that answers "where is X", "what is in Y", "how many X do we have",
  "what did I add recently" with the items and their places. **Decision:** voice in, text out; no spoken answers.
- **Autofill from photo:** every photo drafts the item (name, description, properties, tags, visible serial or
  barcode); the person confirms or corrects; nothing is saved unsaid. **Decision:** automatic, with a switch.
- Everything runs in the API behind a provider switch; the apps never hold a provider key.
- Both clients, same wording; AI is invisible when no provider is configured.

## Non-goals (this release)
Training or fine-tuning any model; collecting training examples (the consent switch is reserved, not built);
bulk intake, receipts, duplicates, "where does this go"; actions from the chat ("move it there"); spoken answers;
a marketplace; the self-hosted taldro AI key (issue #186). Server-side speech of any kind.

## Configuration (environment only)
| Variable | Values | Default | Meaning |
|---|---|---|---|
| `TALDRO_AI_PROVIDER` | `anthropic`, `openai-compatible`, unset | unset | Unset = no AI anywhere. |
| `TALDRO_AI_ENDPOINT` | URL | provider default | Required for `openai-compatible` (Ollama, any host). |
| `TALDRO_AI_API_KEY` | | unset | From the SOPS secret. Optional for a local Ollama. |
| `TALDRO_AI_MODEL` | model id | `claude-sonnet-5` / required for openai-compatible | The vision-capable chat model. |
| `TALDRO_AI_TIMEOUT` | duration | `25s` | Per provider call, `1s` to `300s`. The AI routes' deadlines follow it (#379, below). The UI proxy reads it too. |
| `TALDRO_AI_EXTRA_BODY` | JSON object | unset | `openai-compatible` only: merged into every request body, e.g. `{"chat_template_kwargs":{"enable_thinking":false}}` to turn a Qwen-style model's thinking off. May not name `model`, `max_tokens`, `response_format` or `messages`. |
| `TALDRO_AI_GENERIC` | bool | `false` for anthropic, `true` otherwise | The apps show a "generic model" label when true. |
| `TALDRO_AI_DRAFTS_PER_MIN`, `TALDRO_AI_ASKS_PER_MIN` | int | `20`, `10` | Per user; `429 rate_limited`. |
| `TALDRO_EMBEDDINGS` | `on`, `off` | `on` | In-process embeddings for smart search; needs pgvector. |

Why `TALDRO_AI_TIMEOUT` is `25s` and not the request timeout itself: at 30 s the outer request
deadline fires first, the handler is dropped mid-call, and a hung provider becomes a timeout with
no reason instead of the `502 bad_gateway` this design promises -- and the ledger row is settled
by the hourly sweep rather than by the handler that knows what happened. The provider deadline has
to be strictly inside the request deadline for that 502 to be reachable at all. The chart ships `25s`.

Since #379 (2026-10-02) the AI routes' deadlines are derived from the provider timeout instead of
the provider timeout being capped under a fixed deadline, because a model on a self-hoster's own
card needs ~20 s steady and more on a cold start: `ai/draft` and `ai/ask` get the timeout + 5 s
(never under 30 s), `ai/find` the timeout + 15 s (40 s at the default), and the UI proxy, which
reads the same `TALDRO_AI_TIMEOUT`, the timeout + 20 s on those three routes (never under its
45 s). The nesting -- provider inside the API route inside the proxy -- holds at every value.

`GET /api/v1/server` gains `"ai": { "drafts": bool, "ask": bool, "generic": bool }`.

## Smart search (the foundation of "ask")
- Text embeddings computed **in the API process on CPU** with a small open model bundled at build time (no
  provider needed, identical for self-hosters); image embeddings likewise (a CLIP-class model) when an item has a
  photo. Stored in Postgres with **pgvector** (verify the CNPG image ships it; if not, text-only via `pg_trgm` until
  it does). Table `item_embeddings(item_id, text_vec, image_vec, model, updated_at)`, refreshed by an in-API job on
  item create/update/photo change and by a one-off backfill on upgrade.
- Retrieval = hybrid: vector nearest neighbours plus the existing word match, merged, top 20 with each item's path
  (root › box › …). The web's and app's search boxes gain "by meaning" results beneath the word matches.
- The word half looks a QUESTION up by its longest words as well as whole, because `%where is the Cordless
  drill?%` matches nothing: without that, ask on a server with `TALDRO_EMBEDDINGS=off` had no word matches at all
  and answered from the recency block alone. Words of four characters or more, the four longest, whole-term matches
  ranked above them — a length rule rather than a stop-word list, because the content word is the long one in all
  thirteen languages and a stop-word list per language is thirteen lists to maintain.
- **At most five of those hits are ones only the embedding found.** A nearest-neighbour query returns its k nearest
  whatever the distance, so without a cut a search in a small inventory lists the whole inventory under "by
  meaning". A distance threshold would be the honest fix and cannot be calibrated for this model: unrelated
  same-language items measure 0.71–0.78 and a *relevant* cross-lingual pair 0.75, so no cut-off separates them.
  The prompt behind `ask` is not cut this way — a model reading forty lines is not a person reading a list.
- **A known limit, written down rather than fixed here: an inventory is searched well in the language it was
  written in.** multilingual-e5-small does not put an English "drill" near "wo ist die Bohrmaschine"; ask taldro's
  model may bridge languages in its answer, the retrieval does not. Bridging it would need a translation step,
  which is a second provider call and a second billed row per question — so the honest answer for this release is
  the sentence above, and a follow-up issue if real use asks for more.

## Ask taldro
- `POST /inventories/{inv}/ai/ask { thread_id?, question }` → `{ thread_id, answer, items: [{id, name, path}] }`.
  The API retrieves candidates (above), gives the model the candidates with paths, quantities and dates, and a
  system prompt that answers **only from those items**, names them by id, and says so when nothing matches. The
  clients render the ids as item chips that open the item.
- The prompt carries three lists: what matches the question, what changed most recently (**most recent first**,
  every line stamped to the minute in UTC, the heading saying what time it is now), and the top level. Each item is
  written out once, in the first list it belongs to; a later list it also belongs to names it "listed above", so no
  list is ever falsely empty. In an inventory of twenty items or fewer the meaning search returns every item, and the
  prompt used to say `Recently changed: - (none)` and `At the top level: - (none)` (#289, #290).
- **An answer with no letter or digit in it is never shown** (#290: a `,`). The person gets the same `502` with
  `details.reason = "ai_provider"` a provider failure gets ("No answer this time" on both clients), the thread is not
  written, and the ledger keeps the billed row under the outcome `degenerate` -- the action stays spent, because the
  provider billed it. One letter or digit is enough: a whole answer in Chinese or Korean can be one character.
- Threads are stored server-side (`ai_threads`, `ai_messages`, per user and inventory, last 20 turns sent, kept
  30 days) so follow-ups work on both clients. `GET/DELETE /inventories/{inv}/ai/threads[/{id}]`.
- Questions answered in this release: where is X; what is in Y; how many X; what did I add or change recently;
  what is at the top level. Anything else gets an honest "I can only answer about what is in this inventory."
- Voice in: on-device speech-to-text on Android (SpeechRecognizer), the Web Speech API in the browser; the text
  goes through the same endpoint. No audio leaves the device.
  *2026-10-02 (parity #4):* voice in is **not built on the web**. Chrome's Web Speech recognition sends the audio
  to Google's servers, which breaks the sentence above; the browser keeps typing only until a browser offers
  on-device recognition. Android is unchanged. Recorded as row VO-1 of `web-parity-checklist.md`.
- Voice out (optional): when "Speak answers" is on, the answer text is spoken by the platform's text-to-speech
  (Android TextToSpeech, the browser's speech synthesis); no server dependency, nothing sent anywhere. Item names
  are spoken as written; the chips stay on screen.

## Autofill from photo
- `POST /inventories/{inv}/ai/draft` (the compressed JPEG the app already produces, ≤ the existing image limit) →
  `AiDraft { name, description, properties: {key: value}, tags: [≤3], serial?, barcode?, confidence: 0–1,
  from_image: [field names], model, generic }`. Structured output via the provider's JSON-schema mode; the prompt
  forbids inventing serials or barcodes (only text visible in the image), normalises property keys to lowercase.
- Clients: a photo taken or picked for a new item triggers the draft automatically when the Settings switch
  **"Draft items from photos automatically"** is on (default on when the server has AI); the form fills with each
  drafted field marked "drafted"; editing clears the mark; saving is the confirmation. A "Draft from photo" action
  exists for the manual case. Provider slow or down: the form opens empty with one line "No draft this time"; the
  photo is kept.
- Errors: `503 unavailable` with `details.reason = "ai_disabled"` when no provider; `502 bad_gateway` with
  `details.reason = "ai_provider"` on upstream failure (message logged, not echoed); `429 rate_limited`.

## Privacy copy (both clients, Settings)
"Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is
stored there. Provider: <Anthropic | your own endpoint>." When `generic` is true the label "generic model" appears
next to AI results.

**Correction (2026-10-02):** "Nothing is stored there" was false; Anthropic deletes API data within 30 days. The paragraph now reads "Photos and questions are sent to Anthropic to draft items and answer questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic." (own endpoint: "…sent to your own AI endpoint… What it keeps depends on that endpoint."); `ui/web/src/ai/copy.ts::privacyCopy` is the wording.

## Testing
- API: a **fake provider** in tests (an in-process OpenAI-compatible server returning canned JSON) exercises the
  whole path deterministically; unit tests for retrieval merging, prompt assembly, schema validation of drafts,
  rate limits, disabled/upstream errors; embedding tests with a fixed model and known vectors; migration tests.
  Fuzz: `ask`, `draft` held out of the stateful phase (they call a provider); the fuzz stack runs the fake provider.
- Clients: unit tests with fakes for the draft marks, the switch, the chat rendering; Android e2e `21-ask-taldro`
  and `22-photo-draft` against the fake provider in the e2e stack; screenshots light/dark for every new surface.
- **Evaluation (measurement, not training):** `ai/eval/` with a scoring command that runs the draft prompt over a
  directory of photos with a ground-truth JSON and reports name/property accuracy per model; a private starter set
  from the owner's household (a few dozen photos suffice to compare providers). Numbers go into the docs.

## Rollout
1. API behind configuration (unset provider = no change), migration for embeddings and threads, backfill job.
2. Staging: the Anthropic key from Bitwarden ("taldro Anthropic API key (taldro AI)") into the SOPS secret,
   provider `anthropic`, model `claude-sonnet-5`. Verify a draft and an ask end to end.
3. Clients, then prod, then a release.

## Plans
Three implementation plans from this spec: **API** (config, embeddings, retrieval, ask, draft, threads, tests,
fuzz, eval harness), then **Android** and **web** independently.
