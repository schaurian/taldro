//! "Ask taldro": a question about one inventory, answered only from the items of that inventory.
//!
//! Three things live here: the prompt (a constant, plus the three blocks of items assembled into
//! one user turn), the answer schema the provider is constrained to, and `normalise_answer` --
//! which is the one gate between a third party's prose and a chip a person can tap. An id the
//! model invented is dropped there, so every id a client receives is an item of this inventory
//! that this caller may read.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::ai::ledger::{self, Kind};
use crate::ai::provider::Completion;
use crate::ai::schema::Node;
use crate::ai::{retrieve, threads};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::PathEntry;
use crate::validate::Validator;

/// The longest question this API will carry to a provider. Long enough for a paragraph somebody
/// dictated, short enough that it cannot be a document smuggled into a prompt.
pub const QUESTION_MAX: usize = 2000;

/// The upper bound on an answer's output tokens. An answer is two or three sentences and a list of
/// ids; 700 leaves several times that and keeps a runaway response from becoming a bill.
pub const MAX_TOKENS: u32 = 700;

/// How many previous turns of a thread are sent. The spec's number. A thread somebody has kept for
/// a month is still a prompt of bounded size.
pub const TURNS: usize = 20;

/// The longest answer stored and returned, in bytes.
pub const ANSWER_MAX: usize = 2000;

/// The most ids one answer may cite. More than this is a list, and a list is what search is for.
pub const MAX_CITED: usize = 10;

/// The title of a thread: the first question, cut to this many characters.
pub const TITLE_MAX: usize = 60;

pub const SYSTEM: &str = "\
You answer questions about one home inventory, for the person who owns it.

Rules:
- Answer only from the items listed below. They are the whole of what you know. Do not use general
  knowledge about the world to claim where something is or how many there are.
- Name every item you mention in item_ids, by the id given beside it. Name nothing else.
- If the items do not answer the question, say so plainly: say that you cannot see anything in this
  inventory that answers it. Do not guess and do not offer a likely place.
- You cannot move, change, add or delete anything. If you are asked to, say in one sentence that
  you can only tell the person what is in the inventory, and answer nothing else.
- Answer in the language of the question, in two or three sentences, the way a person would say it
  out loud.
- A path is written root › box › shelf, outermost first. Where something is, is its path.
- Quantities and dates are given beside each item; use them rather than counting lines.
";

/// The answer schema, in AUTHORED key order and with every object closed.
///
/// Both rules are paid for in real answers. The order, because a schema is read as a form and the
/// model answers what it is asked first (see [`crate::ai::schema`], where the 150-token
/// measurement is). Closed objects, because `additionalProperties: false` is what structured
/// output accepts -- an open object is a 400 at the provider, found on 2026-09-18 on the first
/// real call.
///
/// Both fields are required. Unlike a draft's `serial` and `barcode`, there is no field here whose
/// invention would be harmful: an answer with no prose is not an answer, and an `item_ids` the
/// model may omit is an answer with no chips. The empty LIST is always available to it.
const SCHEMA: Node = Node::Obj(&[
    ("type", Node::Str("object")),
    ("additionalProperties", Node::Bool(false)),
    ("required", Node::List(&["answer", "item_ids"])),
    (
        "properties",
        // The prose first: it is what was asked for, and the ids are a citation of it.
        Node::Obj(&[
            ("answer", Node::Obj(&[("type", Node::Str("string"))])),
            (
                "item_ids",
                Node::Obj(&[
                    ("type", Node::Str("array")),
                    ("items", Node::Obj(&[("type", Node::Str("string"))])),
                ]),
            ),
        ]),
    ),
]);

/// The answer schema as the bytes it is sent as. See [`SCHEMA`].
pub fn schema() -> Box<serde_json::value::RawValue> {
    crate::ai::schema::to_raw(&SCHEMA)
}

/// The schema as a `Value`, for tests. Parsed from the very bytes [`schema`] produces, so nothing
/// can drift -- except the key order, which a `Value` cannot hold and which has its own test.
pub fn schema_value() -> serde_json::Value {
    serde_json::from_str(schema().get()).expect("valid JSON")
}

/// Exactly what the provider is asked to produce.
#[derive(Debug, Deserialize)]
pub struct RawAnswer {
    #[serde(default)]
    pub answer: String,
    /// Strings on the wire and parsed here, because a provider that answered with something that
    /// is not a UUID has cited nothing, not failed: the id is dropped and the prose stands.
    #[serde(default, deserialize_with = "ids_however_they_come")]
    pub item_ids: Vec<Uuid>,
}

/// Reads `item_ids` leniently: anything that is not a UUID is dropped rather than failing the
/// whole answer. A model that wrote "unknown" into the list has cited nothing, and the sentence it
/// wrote is still worth showing.
fn ids_however_they_come<'de, D: serde::Deserializer<'de>>(d: D) -> Result<Vec<Uuid>, D::Error> {
    let raw: Vec<serde_json::Value> = serde::Deserialize::deserialize(d)?;
    Ok(raw
        .iter()
        .filter_map(|v| v.as_str().and_then(|s| Uuid::parse_str(s).ok()))
        .collect())
}

/// The three blocks, as one user turn.
///
/// Headings and one line per item, in this order, because the five kinds of question the spec
/// names are answered from exactly these facts: what matches the words, what changed lately, and
/// what the top level looks like. An empty block is written as its heading and `- (none)`, never
/// omitted: a model told there are no root items answers "what is at the top level" correctly, and
/// a model told nothing guesses.
pub fn user_turn(
    question: &str,
    history: &[(String, String)],
    blocks: &retrieve::Blocks,
) -> String {
    let mut out = String::with_capacity(4096);
    out.push_str("Question:\n");
    out.push_str(question);
    out.push_str("\n\n");

    if !history.is_empty() {
        out.push_str("Earlier in this conversation:\n");
        // The last TURNS turns, oldest first. A thread somebody has kept for a month must not
        // become a prompt that costs a euro.
        let from = history.len().saturating_sub(TURNS);
        for (q, a) in &history[from..] {
            out.push_str("you: ");
            out.push_str(q);
            out.push_str("\ntaldro: ");
            out.push_str(a);
            out.push('\n');
        }
        out.push('\n');
    }

    block(&mut out, "Items that match the question:", blocks.matches());
    block(&mut out, "Recently changed:", blocks.recent());
    block(&mut out, "At the top level:", blocks.roots());
    out
}

fn block(out: &mut String, heading: &str, items: &[retrieve::Candidate]) {
    out.push_str(heading);
    out.push('\n');
    if items.is_empty() {
        out.push_str("- (none)\n\n");
        return;
    }
    for c in items {
        out.push_str("- ");
        out.push_str(&c.id().to_string());
        out.push_str(" | ");
        out.push_str(&c.item.name);
        out.push_str(" | ");
        out.push_str(&where_it_is(&c.path));
        out.push_str(" | quantity ");
        out.push_str(&c.item.quantity.to_string());
        out.push_str(" | ");
        out.push_str(&c.item.child_count.to_string());
        out.push_str(" inside | changed ");
        out.push_str(&day(c.item.updated_at));
        out.push('\n');
    }
    out.push('\n');
}

/// Where an item is: its ancestors, outermost first, joined the way the prompt says paths are
/// written. An item with no ancestors is at the top level, and saying so is what answers "what is
/// in the garage" for a box that is not in one.
fn where_it_is(path: &[PathEntry]) -> String {
    if path.is_empty() {
        return "top level".to_owned();
    }
    path.iter()
        .map(|p| p.name.as_str())
        .collect::<Vec<_>>()
        .join(" › ")
}

/// The date and not the timestamp: "what did I add recently" is a question about days, and the
/// seconds would be tokens spent on nothing.
fn day(at: time::OffsetDateTime) -> String {
    let d = at.date();
    format!("{:04}-{:02}-{:02}", d.year(), u8::from(d.month()), d.day())
}

/// The provider's answer as something a client may be handed, or the reason it is not one.
///
/// This is the one rule between a third party's prose and a chip a person taps: an id that was not
/// among the candidates is dropped, and the candidates were scoped to this inventory and this
/// caller. So every id a client receives is an item this caller may read -- not by the model's
/// good behaviour, but because nothing else can get through here.
pub fn normalise_answer(
    raw: RawAnswer,
    allowed: &[retrieve::Candidate],
) -> Result<(String, Vec<Uuid>), &'static str> {
    let answer = clean(&raw.answer);
    if answer.is_empty() {
        // An empty chat bubble is worse than "the provider did not answer", because the person
        // cannot tell which of the two happened.
        return Err("empty answer");
    }
    let allowed: std::collections::HashSet<Uuid> =
        allowed.iter().map(retrieve::Candidate::id).collect();
    let mut ids: Vec<Uuid> = Vec::new();
    for id in raw.item_ids {
        if allowed.contains(&id) && !ids.contains(&id) {
            ids.push(id);
        }
        if ids.len() == MAX_CITED {
            break;
        }
    }
    Ok((answer, ids))
}

/// An answer as a chat bubble holds it: NUL and control characters gone, newlines kept because two
/// sentences may be on two lines, trimmed, and cut to [`ANSWER_MAX`] bytes on a char boundary.
fn clean(value: &str) -> String {
    let cleaned: String = value
        .chars()
        .filter(|c| *c == '\n' || (*c != '\u{0}' && !c.is_control()))
        .collect();
    let trimmed = cleaned.trim();
    match trimmed
        .char_indices()
        .find(|(i, c)| i + c.len_utf8() > ANSWER_MAX)
    {
        Some((i, _)) => trimmed[..i].trim_end().to_owned(),
        None => trimmed.to_owned(),
    }
}

/// A thread's title: the person's own words, cut to [`TITLE_MAX`] characters. Not asked of a model
/// -- a title is not worth a provider call, and a paraphrase is worse than the question.
pub fn title_of(question: &str) -> String {
    question
        .chars()
        .take(TITLE_MAX)
        .collect::<String>()
        .trim()
        .to_owned()
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct AskRequest {
    /// Continue an existing thread. Omit it to start one; the answer says which.
    pub thread_id: Option<Uuid>,
    pub question: String,
}

/// An item the answer rests on. The clients render these as chips that open the item.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskItem {
    pub id: Uuid,
    pub name: String,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AskAnswer {
    /// The thread this turn belongs to; pass it back to ask a follow-up.
    pub thread_id: Uuid,
    /// The answer, in the language of the question. Never an instruction and never a promise to
    /// change anything: this release answers questions and performs no actions.
    pub answer: String,
    /// The items the answer rests on, in the order the answer mentions them. Always items of this
    /// inventory that the caller may read.
    pub items: Vec<AskItem>,
}

/// Ask a question about this inventory.
///
/// The order of this handler is the whole rule set, and everything cheap and everything refusable
/// happens before the expensive, billable one -- the same order the draft handler has, and for the
/// same reason. A client bug (a thread_id that names nobody's thread) must not cost the person an
/// AI action, so it is a 404 before anything is reserved.
#[utoipa::path(post, path = "/inventories/{inv}/ai/ask", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = AskRequest,
    responses((status = 200, description = "The answer and the items it rests on", body = AskAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. With details.reason ai_allowance_used the account has spent its free AI actions; with email_unverified the address is not confirmed and this server grants AI to confirmed accounts only", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, the caller is not a member, or thread_id names no thread of theirs", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the byte limit", body = ErrorBody),
              (status = 422, description = "validation_failed: the question is empty or longer than 2000 characters", body = ErrorBody),
              (status = 429, description = "rate_limited: more questions per minute than TALDRO_AI_ASKS_PER_MIN; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured on this server; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn ask(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppJson(req): AppJson<AskRequest>,
) -> AppResult<Json<AskAnswer>> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    state
        .ai_ask_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited {
            retry_after_seconds,
        })?;

    let question = req.question.trim();
    let mut v = Validator::new();
    v.long_text("question", question, QUESTION_MAX);
    v.finish()?;
    if question.is_empty() {
        return Err(AppError::field("question", "must not be empty"));
    }
    let question = question.to_owned();

    // 404 before anything is spent: a thread_id that names nobody's thread is a client bug, and a
    // client bug must not cost the person an AI action.
    let (thread_id, history, is_new) =
        threads::open_or_load(&state.pool, m.user.id, m.inventory_id, req.thread_id).await?;

    // Retrieval is local, free and scoped twice over. Three blocks, deduplicated and capped: see
    // `retrieve::PROMPT_ITEM_CAP` for why forty.
    let matched = retrieve::hits(
        &state.pool,
        state.embeddings.as_deref(),
        m.inventory_id,
        &question,
        retrieve::TOP_K,
    )
    .await?;
    let recent = retrieve::recent(&state.pool, m.inventory_id, retrieve::RECENT_K).await?;
    let roots = retrieve::roots(&state.pool, m.inventory_id, retrieve::ROOTS_K).await?;
    let blocks = retrieve::blocks(&state.pool, m.inventory_id, matched, recent, roots).await?;

    let reservation = ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Ask).await?;
    let user = user_turn(&question, &history, &blocks);
    let completion = Completion {
        system: SYSTEM,
        user: &user,
        photo: None,
        schema: schema(),
        schema_name: "answer",
        max_tokens: MAX_TOKENS,
    };
    let (raw, usage) = match provider.complete(completion).await {
        Ok(pair) => pair,
        Err(e) => {
            // The message is a third party's prose about a request the caller never made: it goes
            // to the log and nowhere near the response.
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            // The same rule as a draft's, out of the same function: released only when the
            // provider never accepted the request, kept and counted whenever it may have been
            // billed. See `ledger::settle_failure`.
            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            return Err(AppError::AiUpstream);
        }
    };
    // Settled before the answer is even read: the tokens were spent whatever this API makes of
    // what came back.
    ledger::settle(&state.pool, reservation.id, usage, ai).await?;

    let parsed: RawAnswer = serde_json::from_str(&raw).map_err(|e| {
        tracing::warn!(error = %e, provider = provider.name(), "the provider answered with something that is not an answer");
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;
    let (answer, item_ids) = normalise_answer(parsed, blocks.all()).map_err(|reason| {
        tracing::warn!(
            reason,
            provider = provider.name(),
            "the provider answered nothing usable"
        );
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;

    // Written last, and only what the person said and what they were told. The thread exists only
    // once there is an answer to put in it, which is why a failed call leaves no half thread.
    threads::record(
        &state.pool,
        threads::Turn {
            thread_id,
            user_id: m.user.id,
            inventory_id: m.inventory_id,
            is_new,
            question: &question,
            answer: &answer,
            item_ids: &item_ids,
        },
    )
    .await?;

    let items = blocks.cited(&item_ids);
    Ok(Json(AskAnswer {
        thread_id,
        answer,
        items,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::items::model::ItemDto;
    use std::collections::BTreeMap;

    fn candidate(
        name: &str,
        ancestors: &[&str],
        quantity: i32,
        children: i64,
    ) -> retrieve::Candidate {
        let at = time::OffsetDateTime::from_unix_timestamp(1_760_000_000).expect("a date");
        retrieve::Candidate {
            item: ItemDto {
                id: Uuid::now_v7(),
                inventory_id: Uuid::from_u128(7),
                parent_id: None,
                name: name.to_owned(),
                description: String::new(),
                quantity,
                number: None,
                tags: Vec::new(),
                properties: BTreeMap::new(),
                image: None,
                child_count: children,
                deleted_at: None,
                created_at: at,
                updated_at: at,
            },
            path: ancestors
                .iter()
                .map(|n| PathEntry {
                    id: Uuid::now_v7(),
                    name: (*n).to_owned(),
                })
                .collect(),
            score: 0.5,
            matched: retrieve::Match::Word,
        }
    }

    fn blocks_fixture() -> retrieve::Blocks {
        retrieve::Blocks::new(
            vec![candidate("Cordless drill", &["Garage", "Shelf B"], 1, 0)],
            vec![candidate("Moka pot", &["Kitchen"], 2, 0)],
            vec![candidate("Garage", &[], 1, 12)],
        )
    }

    /// The five rules the prompt must state, because they are the five a person reading the
    /// answer cannot check for themselves: only these items, cite by id, say so when nothing
    /// matches, refuse to do anything, and answer in their language.
    /// Mutation: delete the "only" sentence -> the first assertion fails.
    #[test]
    fn the_prompt_states_the_rules_an_answer_is_judged_by() {
        let s = SYSTEM.to_lowercase();
        assert!(
            s.contains("only from the items listed below"),
            "the answer may rest on nothing else"
        );
        assert!(s.contains("item_ids"), "every item named is cited by id");
        assert!(
            s.contains("say so plainly"),
            "nothing found is an answer, not an invention"
        );
        assert!(
            s.contains("cannot move, change, add or delete"),
            "this release answers questions and performs no actions"
        );
        assert!(
            s.contains("language of the question"),
            "a German household gets a German answer"
        );
        assert!(
            !s.contains('{'),
            "the prompt is a constant, not a template with holes"
        );
    }

    /// The answer schema is the citation contract: a string and a list of ids, nothing else, and
    /// `additionalProperties: false` because that is the subset structured output accepts.
    /// Mutation: add a third property -> the key-count assertion fails.
    #[test]
    fn the_answer_schema_is_a_string_and_a_list_of_ids() {
        let s = schema_value();
        assert_eq!(s["type"], "object");
        assert_eq!(s["additionalProperties"], false);
        assert_eq!(s["required"], serde_json::json!(["answer", "item_ids"]));
        assert_eq!(s["properties"].as_object().unwrap().len(), 2);
        assert_eq!(s["properties"]["answer"]["type"], "string");
        assert_eq!(s["properties"]["item_ids"]["type"], "array");
        assert_eq!(s["properties"]["item_ids"]["items"]["type"], "string");
    }

    /// The key order of the BYTES, not of a `Value` that would have sorted them. The draft schema
    /// cost 150 output tokens and every property when its keys were sorted alphabetically
    /// (`crate::ai::schema`); this schema is written in the same authored order for the same
    /// reason, and `answer` comes before `item_ids` because the prose is what was asked for.
    /// **MUST-RUN mutation:** swap `answer` and `item_ids` in `SCHEMA`'s `properties`, or build
    /// the schema with `serde_json::json!` -> this test fails while every assertion above stays
    /// green, which is exactly why the order needs a test of its own.
    #[test]
    fn the_answer_schema_is_sent_in_its_authored_key_order() {
        let bytes = schema();
        let text = bytes.get();
        assert_eq!(
            text,
            r#"{"type":"object","additionalProperties":false,"required":["answer","item_ids"],"properties":{"answer":{"type":"string"},"item_ids":{"type":"array","items":{"type":"string"}}}}"#,
            "the schema's bytes, key order included"
        );
    }

    /// The user turn carries the three blocks, each item with its path, its quantity and when it
    /// was last touched -- the facts the five kinds of question the spec names are answered from.
    /// Mutation: leave the path out of a line -> the path assertion fails and "where is X" becomes
    /// unanswerable from the prompt alone.
    #[test]
    fn the_user_turn_carries_the_items_with_their_paths() {
        let blocks = blocks_fixture();
        let turn = user_turn("wo ist die Bohrmaschine", &[], &blocks);
        assert!(turn.contains("wo ist die Bohrmaschine"));
        assert!(turn.contains("Garage \u{203a} Shelf B"), "{turn}");
        assert!(turn.contains("quantity 1"), "{turn}");
        assert!(turn.contains("12 inside"), "{turn}");
        assert!(turn.contains("changed 2025-10-09"), "{turn}");
        assert!(turn.contains("Items that match the question:"), "{turn}");
        assert!(turn.contains("Recently changed"), "{turn}");
        assert!(turn.contains("At the top level"), "{turn}");
        // A root item is at the top level, and the prompt says so rather than leaving the column
        // blank: "what is in the garage" for a box that is in nothing has an answer.
        assert!(turn.contains("| top level |"), "{turn}");
        // Every id the model may cite appears once and exactly as a uuid.
        assert_eq!(
            turn.matches(&blocks.matches()[0].id().to_string()).count(),
            1
        );
    }

    /// An empty block is its heading and `- (none)`, never nothing: a model told there are no root
    /// items answers "what is at the top level" correctly, and a model told nothing guesses.
    /// Mutation: skip an empty block -> the `(none)` assertion fails.
    #[test]
    fn an_empty_block_says_so() {
        let turn = user_turn(
            "anything?",
            &[],
            &retrieve::Blocks::new(vec![], vec![], vec![]),
        );
        assert!(
            turn.contains("Items that match the question:\n- (none)"),
            "{turn}"
        );
        assert!(turn.contains("At the top level:\n- (none)"), "{turn}");
    }

    /// A thread's history is bounded: the last TURNS turns and no more, oldest first. A thread
    /// somebody has kept for a month must not become a prompt that costs a euro.
    /// Mutation: send the whole history -> the length assertion fails.
    #[test]
    fn only_the_last_turns_are_sent() {
        let history: Vec<(String, String)> = (0..50)
            .map(|i| (format!("question {i}"), format!("answer {i}")))
            .collect();
        let turn = user_turn("and now?", &history, &blocks_fixture());
        assert!(!turn.contains("question 29"), "older than the window");
        assert!(turn.contains("question 30"), "{turn}");
        assert!(turn.contains("question 49"));
        assert!(turn.contains("taldro: answer 49"));
    }

    /// An id the model invented is dropped. This is the one rule between a provider's prose and a
    /// client's chip: every id a client is handed is an item of this inventory that this caller
    /// may read, because it came out of the candidate list that was scoped for them.
    /// Mutation: keep every id -> the `ids` assertion fails.
    #[test]
    fn an_id_that_was_not_a_candidate_is_dropped() {
        let blocks = blocks_fixture();
        let known = blocks.matches()[0].id();
        let invented = Uuid::from_u128(0xdead);
        let (answer, ids) = normalise_answer(
            RawAnswer {
                answer: "It is on Shelf B.".to_owned(),
                item_ids: vec![invented, known, known],
            },
            blocks.all(),
        )
        .unwrap();
        assert_eq!(ids, vec![known], "invented dropped, duplicate collapsed");
        assert_eq!(answer, "It is on Shelf B.");
    }

    /// At most MAX_CITED ids. More than ten is a list, and a list is what search is for.
    /// Mutation: drop the cap -> the length assertion fails.
    #[test]
    fn an_answer_cites_at_most_ten_items() {
        let many: Vec<retrieve::Candidate> =
            (0..20).map(|_| candidate("thing", &[], 1, 0)).collect();
        let blocks = retrieve::Blocks::new(many, vec![], vec![]);
        let ids: Vec<Uuid> = blocks.all().iter().map(retrieve::Candidate::id).collect();
        let (_, cited) = normalise_answer(
            RawAnswer {
                answer: "All of them.".to_owned(),
                item_ids: ids,
            },
            blocks.all(),
        )
        .unwrap();
        assert_eq!(cited.len(), MAX_CITED);
    }

    /// An empty answer is an upstream failure, not an answer. A chat bubble with nothing in it is
    /// worse than "the provider did not answer", because the person cannot tell which happened.
    /// Mutation: return `Ok` for an empty answer -> `is_err` fails.
    #[test]
    fn an_empty_answer_is_not_an_answer() {
        assert!(
            normalise_answer(
                RawAnswer {
                    answer: "   ".to_owned(),
                    item_ids: vec![]
                },
                &[]
            )
            .is_err()
        );
    }

    /// An answer is cut to what a chat bubble can hold, and control characters are stripped, the
    /// same rules a drafted description is held to.
    /// Mutation: remove the truncation -> the length assertion fails.
    #[test]
    fn an_answer_is_bounded_and_clean() {
        let (answer, _) = normalise_answer(
            RawAnswer {
                answer: format!("a\u{0}b{}", "x".repeat(10_000)),
                item_ids: vec![],
            },
            &[],
        )
        .unwrap();
        assert!(answer.len() <= ANSWER_MAX);
        assert!(!answer.contains('\u{0}'));
        assert!(answer.starts_with("ab"));
    }

    /// A title is the person's own words, cut to sixty characters on a char boundary -- never a
    /// paraphrase, and never a panic on a multibyte one.
    /// Mutation: cut with `&q[..60]` -> this panics on the umlaut.
    #[test]
    fn a_title_is_the_question_cut_to_sixty_characters() {
        let long = "wo ist die Bohrmaschine, die grüne mit dem Akku, die im Regal hinten lag?";
        assert_eq!(title_of(long).chars().count(), TITLE_MAX);
        assert_eq!(title_of("where is the drill?"), "where is the drill?");
    }

    /// An id the provider wrote that is not a UUID at all is dropped, and the sentence stands. A
    /// model that answered `"item_ids": ["unknown"]` has cited nothing, not failed.
    /// Mutation: parse `item_ids` as `Vec<Uuid>` outright -> the whole answer fails to deserialise
    /// and this test's `expect` panics.
    #[test]
    fn an_id_that_is_not_a_uuid_is_not_a_failed_answer() {
        let raw: RawAnswer =
            serde_json::from_str(r#"{"answer":"In the garage.","item_ids":["unknown",7]}"#)
                .expect("an answer");
        assert!(raw.item_ids.is_empty());
        let (answer, ids) = normalise_answer(raw, &[]).unwrap();
        assert_eq!(answer, "In the garage.");
        assert!(ids.is_empty());
    }
}
