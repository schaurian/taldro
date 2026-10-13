package com.taldro.app.fake

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The `GET /api/v1/server` body, with all five AI booleans. There is one of these in the suite and not one per
 * test file: `ai.smart_search` was added by slice 2's contract and `ai.find` by the find-by-photo contract
 * (#342), and a test that spelled the object by hand would go on asserting against a server the API no longer
 * has. Every one of them is `@Required` on the generated `AiInfo`, so an omitted key is not a default -- it is
 * a body that fails to deserialise.
 */
fun serverBody(
    drafts: Boolean = false,
    ask: Boolean = false,
    generic: Boolean = false,
    smartSearch: Boolean = false,
    find: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("version", JsonPrimitive("0.9.0"))
        put("registration", JsonPrimitive("open"))
        put("email", JsonPrimitive(true))
        putJsonObject("ai") {
            put("drafts", JsonPrimitive(drafts))
            put("ask", JsonPrimitive(ask))
            put("generic", JsonPrimitive(generic))
            put("smart_search", JsonPrimitive(smartSearch))
            put("find", JsonPrimitive(find))
            // `ai.actions` (#460): off; required by the generated `AiInfo`. Not a parameter, because
            // detekt caps this function at six and no test here reads it yet.
            put("actions", JsonPrimitive(false))
        }
    }

/** One `AskItem`: the shape an answer cites and, since the coordinator's change, the shape a stored turn does. */
fun askItemBody(
    id: String,
    name: String,
    path: List<Pair<String, String>> = emptyList(),
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("name", JsonPrimitive(name))
        putJsonArray("path") {
            path.forEach { (pid, pname) ->
                add(
                    buildJsonObject {
                        put("id", JsonPrimitive(pid))
                        put("name", JsonPrimitive(pname))
                    },
                )
            }
        }
    }

fun askAnswerBody(
    threadId: String,
    answer: String,
    items: List<JsonObject> = emptyList(),
): JsonObject =
    buildJsonObject {
        put("thread_id", JsonPrimitive(threadId))
        put("answer", JsonPrimitive(answer))
        putJsonArray("items") { items.forEach { add(it) } }
    }

fun threadsBody(vararg rows: JsonObject): JsonObject =
    buildJsonObject { putJsonArray("threads") { rows.forEach { add(it) } } }

fun threadSummaryBody(
    id: String,
    title: String,
    messageCount: Int = 2,
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("title", JsonPrimitive(title))
        put("message_count", JsonPrimitive(messageCount))
        put("created_at", JsonPrimitive(at))
        put("updated_at", JsonPrimitive(at))
    }

/** [messages] are `messageBody` values, in the order the conversation happened. */
fun threadBody(
    id: String,
    title: String,
    messages: List<JsonObject>,
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("title", JsonPrimitive(title))
        put("created_at", JsonPrimitive(at))
        put("updated_at", JsonPrimitive(at))
        putJsonArray("messages") { messages.forEach { add(it) } }
    }

/**
 * `role` is the wire string the API stores: `user` for what somebody typed, `assistant` for what came back.
 * The `items` key is the coordinator's change, and it is the key the generated `ThreadMessage` on this branch
 * reads -- a body without it fails to deserialise, because the field is `@Required`.
 */
fun messageBody(
    id: String,
    role: String,
    body: String,
    items: List<JsonObject> = emptyList(),
    at: String = "2026-09-18T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("id", JsonPrimitive(id))
        put("role", JsonPrimitive(role))
        put("body", JsonPrimitive(body))
        putJsonArray("items") { items.forEach { add(it) } }
        put("created_at", JsonPrimitive(at))
    }

/** When the fixture account allowed AI. */
const val CONSENTED_AT: String = "2026-10-01T09:00:00Z"

/**
 * `GET /me/ai`. `taste_remaining` absent is "no counter applies to you", never "none left". The plan fields
 * (#186) are optional in the contract and absent unless a test names them, so every older caller is unchanged.
 */
@Suppress("LongParameterList") // One named parameter per optional field of the document; splitting it would hide it.
fun myAiBody(
    access: String = "taste",
    tasteRemaining: Int? = null,
    plan: String? = null,
    planStatus: String? = null,
    allowance: JsonObject? = null,
    seat: JsonObject? = null,
    /** Set unless a test is about the permission (App Store 5.1.2(i)): every other AI test has said yes. */
    aiConsentAt: String? = CONSENTED_AT,
): JsonObject =
    buildJsonObject {
        put("access", JsonPrimitive(access))
        put("ai_consent_at", aiConsentAt?.let { JsonPrimitive(it) } ?: JsonNull)
        tasteRemaining?.let { put("taste_remaining", JsonPrimitive(it)) }
        plan?.let { put("plan", JsonPrimitive(it)) }
        planStatus?.let { put("plan_status", JsonPrimitive(it)) }
        allowance?.let { put("allowance", it) }
        seat?.let { put("seat", it) }
    }

/** `MyAi.allowance`: the spec's month, with [remaining] null meaning an unbounded pool. */
fun allowanceBody(
    remaining: Long?,
    resetsAt: String? = null,
    pooled: Boolean = true,
): JsonObject =
    buildJsonObject {
        put("remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        put("granted", JsonPrimitive(2400))
        put("rolled_over", JsonPrimitive(300))
        put("pooled", JsonPrimitive(pooled))
        put("period_start", JsonPrimitive("2026-10-14T12:00:00Z"))
        put("period_end", JsonPrimitive("2026-11-14T12:00:00Z"))
        put("resets_at", resetsAt?.let { JsonPrimitive(it) } ?: JsonNull)
    }

// --- find by photo (#342) ---

/**
 * `AiDraft`, the object a find comes back carrying. Only [name] and [description] are ever asserted by the
 * find tests -- what "Create it from this photo" has to arrive with -- so everything else is the empty shape
 * a nameless answer would have, and a test that wants more says so.
 */
fun aiDraftBody(
    name: String,
    description: String = "",
): JsonObject =
    buildJsonObject {
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(description))
        putJsonObject("properties") {}
        putJsonArray("tags") {}
        putJsonArray("from_image") {}
        put("confidence", JsonPrimitive(0.8))
        put("model", JsonPrimitive("claude-sonnet-5"))
        put("generic", JsonPrimitive(false))
    }

/**
 * One `FindCandidate`: a whole `ItemDto` flattened, plus `path` and `score`. Every field the generated model
 * marks `@Required` is here, because an omitted one is not a default but a body that fails to deserialise --
 * which is exactly the drift these tests exist to catch.
 */
@Suppress("LongParameterList") // One named parameter per field a find test ever varies.
fun findCandidateBody(
    id: String,
    name: String,
    score: Double,
    path: List<Pair<String, String>> = emptyList(),
    number: String? = null,
    inventoryId: String = "inv_1",
    at: String = "2026-09-22T10:00:00Z",
): JsonObject =
    buildJsonObject {
        put("child_count", JsonPrimitive(0))
        put("created_at", JsonPrimitive(at))
        put("description", JsonPrimitive(""))
        put("id", JsonPrimitive(id))
        put("inventory_id", JsonPrimitive(inventoryId))
        put("name", JsonPrimitive(name))
        putJsonObject("properties") {}
        put("quantity", JsonPrimitive(1))
        putJsonArray("tags") {}
        put("updated_at", JsonPrimitive(at))
        putJsonArray("path") {
            path.forEach { (pid, pname) ->
                add(
                    buildJsonObject {
                        put("id", JsonPrimitive(pid))
                        put("name", JsonPrimitive(pname))
                    },
                )
            }
        }
        put("score", JsonPrimitive(score))
        number?.let { put("number", JsonPrimitive(it)) }
    }

/** `POST /inventories/{inv}/ai/find`'s answer: what it is, what of yours it could be, and whether one is sure. */
fun findAnswerBody(
    draftName: String,
    candidates: List<JsonObject> = emptyList(),
    sure: Boolean = false,
    matched: String = "meaning",
): JsonObject =
    buildJsonObject {
        putJsonArray("candidates") { candidates.forEach { add(it) } }
        put("draft", aiDraftBody(draftName))
        put("matched", JsonPrimitive(matched))
        put("sure", JsonPrimitive(sure))
    }
