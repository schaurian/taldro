use utoipa::openapi::security::{HttpAuthScheme, HttpBuilder, SecurityScheme};
use utoipa::{Modify, OpenApi};

#[derive(OpenApi)]
#[openapi(
    info(
        title = "taldro",
        description = "Home inventory with NFC and QR tags.\n\n\
            Every failure answers the `ErrorBody` shape, and each operation lists the statuses \
            it can produce. Two are exceptions, possible on any operation and not repeated on \
            each: `500 internal`, an unexpected failure, and `503 unavailable`, the database at \
            capacity (no pooled connection free, or a lock or statement past its timeout). \
            Operations that hash a password or decode an image list their 503 because they can \
            also meet the server's memory budget. Every 503 carries `Retry-After`.\n\n\
            The operational routes — `/healthz`, `/readyz`, `/metrics`, `/docs` and \
            `/openapi.json` — are deliberately outside this document.\n\n\
            Short text — a name, a display or token name, an item number, a tag, a property \
            key, an address, a link token — is trimmed of leading and trailing whitespace \
            before it is stored or looked up. Its `maxLength` counts the value as sent, \
            whitespace included, so a value over it is `422 validation_failed` whatever the trim \
            would leave; its `minLength` counts what the trim leaves, so a value of nothing but \
            whitespace is refused as empty.\n\n\
            A query parameter that an operation does not declare is ignored, on every operation, \
            the way an undeclared member of a JSON body is: it is never refused and changes \
            nothing in the answer. A client may add one — a cache key on an image URL, say — and a \
            server older than the client answers as though it were absent.\n\n\
            Two more answers are possible on every operation that takes a bearer, and are \
            stated here rather than on each: `401 unauthorized` with `details.reason` \
            `token_expired` when the token is past its `expires_at` (it is deleted on that \
            request), and `403 forbidden` with `details.reason` `token_read_only` on any method \
            but GET and HEAD when the token is read-only. `GET /api/v1/server` says which of the \
            optional features — invite-only registration, mail, AI — this server has.\n\n\
            AI, when this server has a provider configured (`GET /api/v1/server` says so in \
            `ai.drafts`), answers three failures with a reason in `details`: `503 unavailable` \
            with `ai_disabled` when no provider is configured and `ai_busy` when the server's AI \
            budget for the day is used up; `502 bad_gateway` with `ai_provider` when the provider \
            failed or did not answer, whose cause is logged and never echoed; and `403 forbidden` \
            with `ai_allowance_used` when the account has spent its free AI actions or \
            `email_unverified` when this server grants AI to confirmed addresses only. \
            `GET /api/v1/me/ai` is where a client reads how many actions are left.\n\n\
            An editor's ask may come back with a `proposal` when `ai.actions` is on: nothing \
            changes until `POST /inventories/{inv}/ai/proposals/{id}/confirm`, which answers \
            `409 proposal_stale` (with the proposal as it is now in `details.proposal`) when \
            something changed since, `409 proposal_closed` when it was confirmed, cancelled or \
            expired, and `503 unavailable` with `ai_actions_off` when this server has actions \
            switched off. Confirm, cancel and undo spend no AI action.\n\n\
            An answer from `POST /inventories/{inv}/ai/ask` cites the items it rests on by id, \
            and every id it cites is an item of that inventory that the caller may read; the \
            server drops any other. `GET /inventories/{inv}/search` is not an AI route: it dials \
            no provider, sends nothing anywhere and is billed to nobody.\n\n\
            Plans (`GET /api/v1/me/plan`) add refusals with a reason in `details`. On inventory \
            routes, all `403 forbidden`: `plan_items_exceeded` (with `limit` and `used`, and \
            `adding` on an import) when a write would add an item past the covering plan's item \
            limit, or when any write but a delete, the trash, members, invites and export is \
            made while the inventory is over it; `plan_seats_used` (with `seats` and `used`) \
            when a member who can write, or a person who uses AI, would take a seat the plan \
            does not have; and on the AI routes `plan_allowance_used` (with `resets_at`), \
            `plan_expired` (with `expired_at`) and `plan_no_ai`. Redeeming a key answers \
            `400 bad_request` with `plan_key_malformed`, `403 forbidden` with \
            `plan_key_signature`, `plan_key_unknown_version` or `plan_key_not_yet_valid`, and \
            `409 conflict` with `plan_key_claimed`, `plan_key_superseded` or \
            `plan_instance_key`.\n\n\
            Label printers: an owner makes a pairing code (`POST /inventories/{inv}/printers/pairings`) \
            and a print agent exchanges it for a credential at `POST /api/v1/agent/pair`. The agent \
            credential is accepted on `/api/v1/agent/*` only (security scheme `agent`), and a user's \
            bearer is never accepted there. Printing answers `409 conflict` with `details.reason` \
            `no_printer`, `media_unknown`, `label_too_small`, `print_queue_full` or \
            `job_not_waiting`, and pairing `400 bad_request` with `pairing_invalid`."
    ),
    servers((url = "/", description = "The host this document was served from")),
    modifiers(&BearerScheme),
    components(schemas(crate::error::ErrorBody, crate::error::FieldError))
)]
pub struct ApiDoc;

struct BearerScheme;

impl Modify for BearerScheme {
    fn modify(&self, openapi: &mut utoipa::openapi::OpenApi) {
        // utoipa defaults this to CARGO_PKG_VERSION, which stays 0.0.0 on purpose; the release
        // version reaches the binary through TALDRO_VERSION instead.
        openapi.info.version = crate::version().to_owned();
        // utoipa fills the license from CARGO_PKG_LICENSE, which an unpublished crate leaves
        // empty; a license object whose name is the empty string says less than none at all.
        openapi.info.license = None;
        // No requirement by default: the three public operations declare no security of their
        // own, every other one declares bearer. An empty list states that, and it is what a
        // linter asking for security to be defined somewhere looks for.
        openapi.security = Some(Vec::new());
        let components = openapi.components.get_or_insert_with(Default::default);
        components.add_security_scheme(
            "bearer",
            SecurityScheme::Http(
                HttpBuilder::new()
                    .scheme(HttpAuthScheme::Bearer)
                    .bearer_format("tal_...")
                    .build(),
            ),
        );
        // A print agent's credential (`tpa_…`, from `POST /api/v1/agent/pair`). A scheme of its
        // own so the document says, route by route, which of the two credentials a route takes:
        // the four `/agent/*` routes take this and nothing else, every other route never takes it.
        components.add_security_scheme(
            "agent",
            SecurityScheme::Http(
                HttpBuilder::new()
                    .scheme(HttpAuthScheme::Bearer)
                    .description(Some(
                        "A print agent's credential, `tpa_…`, from `POST /api/v1/agent/pair`. \
                         Accepted on `/api/v1/agent/*` only.",
                    ))
                    .build(),
            ),
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The document has to report the same version as the binary serving it. Both sides read
    /// `crate::version()`, so the two agree trivially unless `TALDRO_VERSION` was set when this
    /// test was compiled -- which is how the released image is built:
    /// `TALDRO_VERSION=v9.9.9 cargo test --lib` fails this assertion against a document that
    /// kept utoipa's default (the crate version, pinned at 0.0.0).
    #[test]
    fn document_version_follows_the_binary() {
        assert_eq!(ApiDoc::openapi().info.version, crate::version());
    }
}
