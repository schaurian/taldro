# Plans, plan keys, item limits and AI allowances

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.**

Design, 2026-09-18. Issue #186 ("AI slice 3"). The rules this serves are
`docs/strategy/2026-09-18-pricing-and-licence.md` in full; where this document and the strategy disagree, the
strategy wins and this document is wrong. Owner decisions recorded inline as **Decision**; what only the owner can
settle is at the end, each with the default this design proceeds on.

## Goals

- **Who you are decides what you pay, never where it runs.** One plan representation, one verification path, one
  set of numbers on taldro.com and on a self-hosted server.
- A paid customer receives **one thing by mail** — a signed plan key — whether they are hosted or self-hosted, and
  gets their plan by pasting it in the app or into `TALDRO_PLAN_KEY`.
- The server verifies the key **offline**. No daily phone-home, no licence server in the request path.
- Item limits and seats are enforced humanely: above the limit an inventory is read-only, export always works,
  nothing is deleted.
- AI allowances are computed from the existing `ai_usage` ledger: the yearly unlock, the three-month rollover,
  pooled for Teams, per person for Home, and a pause — never a lockout — when the allowance is spent.
- The owner can issue, inspect and renew a key from the command line, and the first business customers can be
  invoiced by hand.
- About tells the truth: "Licensed to Acme GmbH, Teams, 8 seats" or "Free, for personal use".

## Non-goals

- Self-serve checkout, a merchant of record, invoices, proration, refunds. The strategy puts checkout last; this
  design is the by-hand phase and the mechanism checkout will later drive.
- An admin UI, an instance admin, or any server setting stored in the database. **Decision:** environment only,
  the owner's standing rule. The issuing tool is a command line on the owner's machine, not a page.
- Anything that depends on the licence question, which is parked. Nothing here changes if the code stays AGPL or
  becomes BUSL; the key, the gateway and the trademark are the same either way.
- The taldro AI gateway's own build. Its shape and its claims are designed here because the key format must serve
  it from v1 on, but it ships as a later plan.
- Import (the "switch to self-hosted" data path). Its own issue; the plan half of switching is designed here.
- Prepaid top-ups, per-action pricing, and a free monthly AI allowance. All three are excluded by the strategy.
- Teams extras (audit log, scheduled exports, bulk intake, receipts). They are gated by `plan == teams`, which
  this design makes available; the features themselves are other issues.

## Configuration

Environment variables on the API, delivered by the Helm chart. Absent means disabled or default; the API refuses
to start on a malformed value, as it already does everywhere else.

| Variable | Values | Default | Meaning |
|---|---|---|---|
| `TALDRO_PLAN_KEY` | a plan key string | unset | **Instance mode**: this server has one customer and this key covers every account and every inventory on it. Unset = **account mode**: plans belong to accounts and are redeemed in the app. taldro.com sets nothing. A Free self-hosted home sets nothing. |
| `TALDRO_PLAN_PUBKEYS` | `kid:base64url[,kid:base64url…]` | unset | Verification keys **in addition to** the ones built into the binary. For tests, and for an emergency rotation before a release can ship. Never a replacement: a build always trusts its own list. |
| `TALDRO_PLAN_REDEEM_LIMIT` | `n/duration` | `10/1h` | Redemption attempts per client IP, account mode only. Same parser and same shape as `TALDRO_MAIL_IP_LIMIT`. |
| `TALDRO_AI_GATEWAY` | URL | `https://ai.taldro.com` | Where `TALDRO_AI_PROVIDER=taldro` sends provider calls. |
| `TALDRO_AI_PROVIDER` | gains `taldro` | unset | New third value beside `anthropic` and `openai-compatible`: taldro's own gateway, paid for by the plan key. Requires `TALDRO_PLAN_KEY` (instance mode) — it is the credential. |
| `TALDRO_AI_ACCESS` | `all`, `taste` | `all` | Unchanged spelling, restated meaning — see *The taste and the unlimited list*. |
| `TALDRO_AI_UNLIMITED_EMAILS` | — | — | **Removed.** See below. |

**Decision — `TALDRO_AI_UNLIMITED_EMAILS` is removed, and the API refuses to start while it is set,** with an error
naming `TALDRO_PLAN_KEY` and the redemption flow as its replacement. It was documented as a stopgap "until plan
keys exist"; plan keys now exist. A variable that is silently ignored is a trap in a codebase whose whole
configuration story is "refuse to start on anything you do not understand", and the operator fix is one line. The
people it served — the owner and early testers — get a real plan key from the issuing tool instead.

Chart: `config.planKey` reads `TALDRO_PLAN_KEY` from the key `plan-key` of `existingSecret`, and
`config.ai.gateway` sets `TALDRO_AI_GATEWAY`. The key is not a secret in the API's threat model (see *Security
notes*) but it names a customer, so it rides in the Secret rather than in values. Staging and prod set nothing
today: both are account mode.

## The shape of the problem, and the answer

A self-hosted server is one customer, so a key in an environment variable fits exactly. taldro.com is one server
with many customers, so a plan there cannot belong to the instance. Two mechanisms were weighed for the hosted
side in the by-hand phase:

| | **An operator tool writes the plan into taldro.com's database** | **The same signed key, mailed to the customer, redeemed in the app** |
|---|---|---|
| What the customer receives | nothing; the plan appears | the same key a self-hoster receives |
| Representations of a plan | two (a key, and rows) | one (a key) |
| Verification code paths | two | one |
| Operator needs | a production database connection per customer | a mail client |
| Switching hosted ↔ self-hosted | reissue, or a second mechanism | paste the same key elsewhere |
| Risk | none new | a key can be pasted by the wrong account |

**Decision: the key is redeemed in the client.** One artefact, one issuing tool, one verification path, one set of
tests, and the strategy's "the plan moves with you, because it belongs to your customer account and not to a
server" becomes literally true — the customer keeps the key and pastes it wherever they run taldro. The risk is
answered by a claim: on a multi-tenant server a key is claimed by the first account that redeems it, recorded by
the key's id, and a second account redeeming the same key is refused.

**Decision: the two modes are derived, not configured.** A server with `TALDRO_PLAN_KEY` set is in **instance
mode**: one customer, the key covers everything, and per-account redemption is refused. A server without it is in
**account mode**: plans are redeemed by accounts. There is no `TALDRO_PLAN_MODE`, because a second switch could
disagree with the first one. A Free self-hosted home is account mode with nothing redeemed, which is exactly
Free — and the day that household buys Home, they paste the key, with no configuration and no restart.

## The plan key

### Format

```
taldro-plan-v1.<base64url(payload JSON, no padding)>.<base64url(Ed25519 signature, no padding)>
```

One line, no padding, only the base64url alphabet plus two dots and the literal prefix: safe in a mail body, in a
`.env` file, in a Kubernetes Secret and in a text field. A Teams key is about 380 characters.

**Decision: a bespoke versioned format, not a JWT and not PASETO.** Three reasons. The version prefix *is* the
algorithm and it is compared as a literal, so the entire `alg`-confusion family of bugs cannot occur. The payload
is plain JSON that a customer can read with `base64 -d` and no tool, which matters when the owner is mailing keys
by hand and the customer wants to see what they bought. And nothing in JWT's generality is wanted here — no
audiences, no nested tokens, no encryption.

**Decision: Ed25519, verified with `ring`.** `ring` is already in `Cargo.lock` as the rustls crypto provider, so
the signature adds no new dependency, no new audit surface and nothing for `cargo deny` to rule on.
`ring::signature::ED25519` verifies; `ring::signature::Ed25519KeyPair` (PKCS#8) signs in the issuing tool;
`ring::rand::SystemRandom` generates. Signature 64 bytes, public key 32.

### Claims (v1)

```json
{
  "v": 1,
  "iss": "taldro",
  "kid": "2026a",
  "jti": "01K6M3F0RS5T7V9XZB2D4G6H8J",
  "sub": "cus_01K6M3EYQ2W4R6T8Y0A2C4E6G8",
  "name": "Acme GmbH",
  "plan": "home" | "teams" | "enterprise",
  "seats": 8,
  "items": 20000,
  "ai": { "per_seat": 300, "pooled": true, "gateway": true },
  "period": "month" | "year",
  "nbf": "2026-10-01T00:00:00Z",
  "exp": "2027-10-01T00:00:00Z",
  "grace_days": 14,
  "prev": "01K5..."
}
```

- `jti` — this key. New on every issue, including every renewal. Claimed at most once on a multi-tenant server.
- `sub` — **the customer**, stable across renewals. Everything that must survive a renewal is keyed by `sub`: the
  claim, the AI ledger attribution, the rollover chain.
- `name` — the licensee, shown verbatim in About. The owner types it from the invoice.
- `seats`, `items` — `0` means unlimited (Enterprise). `items` is a row count; see *Item limits*.
- `ai` — `null` means this key buys no taldro AI at all (an Enterprise contract with its own model, or a plan sold
  without AI). `per_seat` is actions per seat per month even when `period` is `year`; the year's grant is twelve
  times it. `pooled` says whether the allowance is one bucket for the plan (Teams) or one bucket per seat-holder
  (Home). `gateway` says whether this key may buy AI from taldro's gateway on a self-hosted server.
- `period` — the billing period that was **paid**, which is what decides the unlock; see *Allowances*.
- `nbf` / `exp` — the paid term. Period boundaries derive from `nbf`, never from the calendar month.
- `grace_days` — how long after `exp` the plan keeps working unchanged.
- `prev` — the `jti` this key renews, for the audit trail in the issuing tool's ledger. Not used in verification.

**Decision: the numbers live in the key, never in the API.** The API hardcodes no plan table: it reads `seats`,
`items` and `ai` from the key and enforces what it finds. The strategy's numbers are marked **working**, and a
working number that requires a release to change is not working. The plan *names* exist in the API only to gate
Teams extras and to word the About line.

**Decision: unknown versions are refused, unknown fields inside a known version are ignored.** A
`taldro-plan-v2.` key on a v1 server answers "this key needs a newer taldro" rather than being silently
misread; a v1 key that gains a field a future release adds keeps working on today's binary.

### Verification

1. The prefix is compared to the literal `taldro-plan-v1.`. Anything else: unknown version.
2. The two base64url segments are decoded. The signature is verified over **the payload segment's bytes exactly as
   they appear in the key** — never over a re-serialisation of the parsed JSON, so canonicalisation can never
   become a forgery path.
3. `kid` is looked up in the built-in list, then in `TALDRO_PLAN_PUBKEYS`. Unknown `kid`: refused.
4. The JSON is parsed and the claims are range-checked (`seats`, `items`, `ai.per_seat` non-negative; `nbf < exp`;
   `plan` one of the three; `grace_days` ≤ 90).
5. `now < nbf`: refused, `plan_key_not_yet_valid`. `now ≥ exp + grace_days`: the plan has **lapsed** (see
   *Expiry and grace*) — the key still verifies, and is still accepted for redemption so a customer can paste a
   key that arrived late, but the plan it grants is Free.

Verification is pure and synchronous: no clock skew allowance, no network, no database. The result is cached in
memory by `jti` so a hot path never re-verifies a signature.

### Public keys and rotation

**Decision: the public keys are compiled into the binary**, as a list of `kid → 32 bytes`. A self-hosted server
must verify offline with nothing to configure; and an operator who could configure the verification key could
configure their own, which — as *What a fork can get around* says — they can do by patching anyway. Compiling them
in costs nothing and saves every honest deployment a setting.

Rotation, in order: generate `2026b` with the tool; add it to the built-in list and release; only then issue keys
signed with `2026b`; keep `2026a` in the list until every key it signed has passed `exp + grace_days`; remove it
in a later release. `TALDRO_PLAN_PUBKEYS` exists so a key can be trusted before that release ships — an emergency
lever, not the normal path.

**Decision: no revocation in the offline check.** Offline verification cannot consult a list, and the strategy
already names the mechanism: "the key simply expires and is renewed with each paid period". A key lives one paid
period plus the grace. The one place a stolen key can still cost money is the AI gateway, which is online by
definition — so the revocation list lives there and only there.

### The private key

The Ed25519 private key (PKCS#8, base64) lives in **Bitwarden**, "AI Access" collection of the Lobster
organisation, as `taldro plan-key signing key (2026a)`. It is never in the repository, never in a container image,
never on a server, and never on the build host. Only the issuing tool reads it, on the owner's machine, from
`TALDRO_PLAN_SIGNING_KEY` or `--signing-key-file`, and it is never echoed.

## The issuing tool

**Decision: a third binary in the `taldro` package**, `plan_key`, beside `taldro` and `ai_eval` — not a new crate
and not a new workspace. It shares the key module with the API by construction, so the tool and the server can
never drift on what a key means, and the existing `default-run = "taldro"` already keeps every script unambiguous.
The container image builds `--bin taldro` and does not ship it.

```
cargo run -p taldro --bin plan_key -- keygen --kid 2026b
cargo run -p taldro --bin plan_key -- issue --plan teams --name "Acme GmbH" --seats 8 \
    --period year --start 2026-10-01 [--customer cus_…] [--renews 01K5…] \
    [--items 20000] [--ai-per-seat 300] [--pooled] [--no-gateway] [--grace-days 14]
cargo run -p taldro --bin plan_key -- inspect <key>
```

- `keygen` prints the public key in the exact form to paste into the built-in list, and the private key in the
  exact form to store in Bitwarden. Neither is written to disk.
- `issue` fills every omitted flag from the plan's defaults (Home: 1 seat, 2 000 items, 100 actions per seat, not
  pooled. Teams: 20 000 items, 300 actions per seat, pooled. Enterprise: seats 0, items 0, and `--ai-per-seat`
  required if AI is sold). `--customer` omitted mints a new `sub`; `--renews` carries the previous `jti` and
  **requires** `--customer`, so a renewal cannot silently start a new customer and lose the rollover chain. It
  prints the key, the decoded claims, the period table with each period's grant, and a ready-to-send mail body
  that names the plan, the term, what to do on taldro.com ("Settings → Plan → Enter plan key") and what to do
  self-hosted (`TALDRO_PLAN_KEY=…`).
- `inspect` decodes and verifies against the built-in list without the private key, and prints the same claims,
  period table and status (`active`, `grace`, `lapsed`, `not yet valid`). This is what support runs when a
  customer asks what they bought.
- Every `issue` appends one JSON line to the issuing ledger at `--ledger`, default
  `~/.config/taldro/plan-keys.jsonl`. **Decision: the ledger is never in the repository** — it holds customer
  names and terms, and the repository is the one place they must not be. The owner keeps it with the signing key.

## How a plan reaches a server

**Instance mode** (`TALDRO_PLAN_KEY` set). The key is verified at startup. A malformed key, an unknown version or
a bad signature **refuses the boot**, like every other malformed setting. An *expired* key does **not** refuse the
boot: a server must still come up after a lapse, so it boots into the lapsed state and logs a warning every hour.
`POST /me/plan/redeem` answers `409 conflict` with `details.reason = "plan_instance_key"`.

**Account mode** (no `TALDRO_PLAN_KEY`). `POST /me/plan/redeem { key }` verifies the key, then claims it:

- The full key string is stored in `plan_claims` against the redeeming account, with its `jti` as the primary key.
  **Decision: the claim row stores the key, not the plan.** Nothing derived is persisted; the server re-verifies
  and re-reads the claims from the key on every use (behind the in-memory cache). A bug in the redemption path
  therefore cannot grant more than the key says, and a claim row can never disagree with the key it came from.
- A `jti` already claimed by a different account: `409 conflict`, `details.reason = "plan_key_claimed"`. Re-
  redeeming your own key is idempotent and answers `200`.
- A key whose `sub` already has a live claim held by **this** account with `nbf` not earlier than the live one is
  a **renewal**: the old claim is released and the new one takes its place in the same transaction. That is the
  whole renewal flow in the by-hand phase — the owner mails a new key, the customer pastes it.
- A key whose `sub` has a live claim held by a **different** account: `409`, `plan_key_claimed`. The owner
  resolves it by hand; the old holder can `DELETE /me/plan` first.
- `DELETE /me/plan` releases the caller's claim (`204`) — for a mis-redemption, or for a customer moving to a
  self-hosted server. Releasing does not reset anything: periods derive from `nbf`, and the AI ledger is keyed by
  `sub`, so re-redeeming the same key resumes exactly where it left off.

## Which inventories a plan covers

- **Instance mode:** every inventory on the server.
- **Account mode:** an inventory is covered by the plans held by its **owners** (`memberships.role = 'owner'`).

**Decision: when several plans could cover one inventory, the strongest covers it** — by plan rank (Enterprise >
Teams > Home > Free), then by the later `exp`. Two people who both bought Home must not be punished for sharing an
inventory, and a Teams customer who invites a Free friend as a co-owner must not lose Teams. The same rule makes
"members who do not use AI stay free in the same inventory" fall out with no extra machinery.

An AI action is charged to the plan covering **the inventory the action happens in**. A person who is a Home
member in one inventory and a Teams member in another spends from the right bucket without choosing.

The effective plan for an inventory is resolved once per request and cached in memory for 60 seconds by inventory
id, invalidated on redemption, release and membership change. In instance mode there is one plan and no lookup.

## Item limits

**Decision: the count is every non-trashed row in `items` across the covered inventories.** Containers count —
that is what "every row counts" says, and a box is a row we store. Trashed rows do not count: the retention job
removes them, and counting them would make the trash a trap for a customer who is trying to get back under the
limit. The clinching argument is that `count(*) from items where inventory_id = … and deleted_at is null` is
already what `GET /inventories` reports as `item_count`, so the number the person sees in the UI and the number
the limit uses are the same number. A customer who is over the limit gets back under it by deleting and then
emptying the trash, both of which stay allowed.

**Enforcement.** One guard, in one place, applied to the inventory-scoped router after the member extractor —
the same argument the read-only-token rule already rests on: *a new write route cannot forget it.* The guard:

- Lets every `GET` and `HEAD` through, always.
- Lets **deletes, trash operations and restore-if-still-under** through, always. Read-only with the exit door
  bolted is a trap; the strategy's "nothing is deleted" is about *us* not deleting, not about the customer being
  unable to.
- Lets **member and role changes, invites, export and account routes** through, always. A Teams customer over
  their seat count must be able to fix it, and "export always works" is in the strategy.
- Refuses every other mutating request with `403 forbidden`, `details.reason = "plan_items_exceeded"`, and
  `details.limit` / `details.used` so the client can word it exactly.

The count is a **bounded** query — `select count(*) from (select 1 from items where inventory_id = any($1) and
deleted_at is null limit $2) t` with `$2 = limit + 1` — so it never scans more than the limit plus one index
entry. At 20 000 rows that is an index-only scan of a few hundred microseconds on a write path that is already
doing a round trip. Exactness beats cleverness here; if it ever shows up in a profile, a cached counter is the
next step, and not before.

**You can only land exactly on the limit, never past it** by normal use, because creation is refused at the
boundary. Being *over* is reachable only by a downgrade, an expiry, a limit change or (later) an import. When it
happens the inventories go read-only and recover by themselves the moment the count is back under — no operator
action, no support ticket.

## Seats

The two plans count seats differently because the strategy sells them differently.

**Home — a seat is a person who uses AI.** **Decision: the seat is occupied by spending**, not by being assigned:
a person occupies a Home seat in a period the moment they spend their first AI action in that period. When a new
person would push the number of distinct spenders in the current period past `seats`, their action is refused with
`403 forbidden`, `details.reason = "plan_seats_used"`. Seats reset at the period boundary, and **a Home seat's
period is a month on every key, a yearly one included** (#349's adversary, MEDIUM-1): a seat taken by spending is
held to the end of the key's month it was taken in — `[nbf + k months, nbf + (k+1) months)` — and then frees. Held
for a yearly period, the seat of a person who left, or of an account that was deleted, would stay taken for the rest
of the year. The row records that month as its `plan_period_start`; the allowance still reads it as the yearly
period (see *Allowances*). With no admin UI there
is nothing to assign seats with, and first-come is the only rule a household can understand without one. The
accepted wrinkle: a seat cannot be taken back mid-period. In the by-hand phase the owner reissues the key with
more seats, which starts a new term; that is cheap and it is a phone call. A viewer spends the plan's AI allowance
like any member, by design (security audit L3, ruled intended 2026-10-02): a viewer who uses AI is a spender and
takes a seat, so the seat count bounds what viewers can spend.

**Teams — a seat is a member who can write.** Every member of a covered inventory holding `owner` or `editor`
counts, once, however many inventories they are in; `viewer` is free, exactly as the strategy says. **Decision:
the seat count gates growth, not existing state.** Creating a membership or promoting a viewer while the count is
at `seats` is refused with `403`, `plan_seats_used`, and `details.seats` / `details.used`. Members already there
keep working; nobody is demoted, nobody is locked out. Removing a member or demoting them to viewer frees a seat
immediately. Going over is reachable only by a downgrade or a reissue with fewer seats, and it is reported, not
punished.

**Teams AI is pooled and needs no AI-seat rule at all** — the bucket is `seats × ai.per_seat` for the whole plan
and any member may spend from it. That is the only difference in the AI path between the two plans, and it is one
boolean in the key.

`seats = 0` (Enterprise) means unlimited and skips both checks.

## Allowances

Everything here is computed from `ai_usage`. Nothing is stored as a balance, because a stored balance is a number
that can be wrong and cannot be recomputed.

**Periods.** For `period = "month"`, period *k* is `[nbf + k months, nbf + (k+1) months)` — derived from the term
start, never from the calendar, so a term that starts on the 14th has periods that start on the 14th. For
`period = "year"`, **there is exactly one period: the whole term.** That is the strategy's "paying yearly unlocks
the whole year's allowance at once", expressed as a boundary rather than as a special case: a yearly plan's grant
is `12 × per_seat × seats` (pooled) or `12 × per_seat` (per seat-holder), available on day one, and a plan with
one period has no rollover question to answer.

**The yearly cap (per seat-holder, yearly).** Because a Home seat frees every month (*Seats*), a yearly per-person
key would otherwise hand a fresh `12 × per_seat` to every person who ever took a seat: churn through one seat would
mint a year per person. So on such a key **everything all spenders spend in the yearly period together is at most
`seats × 12 × per_seat`**, and a person's remaining is `min(their own remaining, the key's remaining for the year)`.
A person who replaces a deleted account, or takes a freed seat, spends what is left of the key's year, never a fresh
one: one seat, A spends 300 of 1 200 and leaves, and B, next month, has 900. One person alone on the key still has the
whole year on day one, which is what keeps the strategy's point 3 true. Reaching the cap is the ordinary
`plan_allowance_used`; `GET /me/plan` and `GET /me/ai` show the capped number. Monthly keys and pools have no such cap
and need none: a monthly Home seat and its grant share one month, and a pool is one bucket already.

**Grants.** For a pooled plan there is one grant series for the plan: `grant(k) = seats × ai.per_seat`. For a
non-pooled plan there is one grant series **per seat-holder**, `grant(k) = ai.per_seat`, and a seat-holder's
series begins at the period of their first action under this plan — a person who joins in month three was not a
user in month one and is not owed month one.

**Rollover.** **Decision: a grant is valid in its own period and the three after it, and spending consumes the
oldest still-valid grant first.** "Monthly allowances roll over for three months" means January's unused actions
are usable in February, March and April — a validity of four periods — and oldest-first consumption is what makes
allowance expire rather than sit. The arithmetic is one pass:

```
spend(j)      = rows in ai_usage for this plan (and, non-pooled, this user) with plan_period_start = start(j)
valid(k)      = { j : k-3 ≤ j ≤ k }
remaining(k)  = Σ_{j ∈ valid(k)} grant(j) − consumed_from(j)   after walking spend(0..k) oldest-grant-first
```

At most twelve periods exist in a term, so the walk is twelve counts from an indexed query and a loop. It is
deterministic, it can be recomputed after any correction, and two people reading the ledger get the same number.

**Attribution.** `ai_usage` gains `plan_subject`, `plan_key_id` and `plan_period_start`, written at reservation
time — before the provider is dialled, like everything else on that row, so a period boundary crossed mid-request
cannot double-count. Attribution is by `sub`, not by `jti`, so the rollover chain survives a renewal; `jti` is
recorded beside it for the audit trail. A taste row carries all three as null.

**Reservation.** `ledger::reserve` gains the allowance check, inside the advisory lock it already takes. One
change to that lock: `ADVISORY_KEY` becomes a hash of the plan subject for plan-covered reservations, and stays
the fixed `0` for taste reservations. The existing comment explains why taste uses one instance-wide lock — the
daily cap is a count over the whole instance and a per-user lock would leave it racing — and that reasoning is
still right for taste and wrong for plans: a plan's allowance is a count over one plan, so per-plan serialisation
is exact and taldro.com does not funnel every AI call in the world through one lock.

**When the allowance is spent:** `403 forbidden`, `details.reason = "plan_allowance_used"`, with
`details.resets_at` = the next period start (or the term end for a yearly plan). **AI pauses. Nothing else
stops** — writes, reads, export, members, labels, search are untouched. The clients say "No AI actions left until
14 October" where they would otherwise show a counter, rather than raising an error toast.

## The taste and the unlimited list

**Decision: the taste stays, and becomes the Free tier's AI.** `TALDRO_AI_ACCESS=taste` now reads: *accounts with
no plan on this server get the one-time taste*. taldro.com sets it; a self-hosted server does not, and so has no
taste at all — which is right, because there is nobody there to pay the bill for it. The implementation is
unchanged: 25 lifetime actions per confirmed account, the instance-wide daily cap, `taste = true` on the row, no
plan attribution.

`TALDRO_AI_ACCESS=all` keeps its spelling and is restated as **the bring-your-own-provider mode**: this instance
pays its own provider bill, so there is no allowance to count and the plan key governs only seats, items and the
About line. That is the strategy's Free-self-hosted-with-its-own-model path — "which costs us nothing" — and it
must stay untouched by every allowance rule in this document. An instance in `all` mode with a plan key shows
"Licensed to …", enforces its item limit and its seats, and counts no AI.

`TALDRO_AI_UNLIMITED_EMAILS` is retired as described under *Configuration*.

The precedence on any one action, in order: a covering plan's allowance → the taste (if `taste` and the account
has no plan) → refused. `all` short-circuits all of it.

## Expiry and grace

| State | When | What happens |
|---|---|---|
| `active` | `nbf ≤ now < exp` | everything as sold |
| `grace` | `exp ≤ now < exp + grace_days` | **nothing changes.** Seats, items and AI work exactly as before. The clients show "Your plan expired on 1 October. Nothing changes until 15 October." (no invoice or payment wording: nothing in the apps may invite buying, 2026-10-13) About says "Licensed to Acme GmbH, Teams, 8 seats — expired, grace until 15 October." |
| `lapsed` | `now ≥ exp + grace_days` | the plan becomes **Free** |

**Decision: a lapse falls back to Free, not to nothing.** Concretely: AI stops (`403`,
`details.reason = "plan_expired"`); the item limit becomes the Free limit, so an inventory above it becomes
read-only by the ordinary rule; export keeps working; members, roles and data are untouched; nothing is deleted.
About says "Free, for personal use" with a second line "Acme GmbH's plan expired on 1 October." The strategy says
"nothing else stops" and "nothing is deleted", and falling back to the tier the product is free at is the only
reading of that which does not invent a punishment.

Verification uses the server's clock. A server whose clock is badly wrong is the operator's problem and this
design does not try to detect it. A key with `nbf` in the future is refused at redemption and, in instance mode,
boots into a "not yet valid" state that behaves as Free and logs it hourly.

## The taldro AI gateway

A later plan, designed here because the key must serve it from v1.

**What it is.** A small service at `ai.taldro.com` that lets a **self-hosted** customer use taldro's AI with the
key they already have. `TALDRO_AI_PROVIDER=taldro` makes the API send its provider calls there instead of to
Anthropic, with the plan key as the bearer: `Authorization: Bearer taldro-plan-v1.…`. Nothing else is configured;
the customer never sees a provider key.

**What it verifies.** The same signature with the same built-in public keys, `ai.gateway == true`, `nbf ≤ now <
exp + grace_days`, and its own **revocation list** by `jti` and by `sub` — the one place revocation exists,
because it is the one place that is online by definition.

**What it meters.** Its own ledger, the same shape as `ai_usage`, keyed by `sub`, with the same period arithmetic
from the same claims — which is why `sub`, `seats`, `ai.per_seat`, `ai.pooled`, `period`, `nbf` and `exp` are all
v1 claims and not something a v2 would have to add. **The gateway's count is authoritative** for everything it
serves; a self-hosted server's local ledger is a mirror for the About line and may drift. It also exposes
`GET /v1/allowance` so a self-hosted API can show the authoritative number: `/me/ai` prefers it when the provider
is `taldro`, caches it for 60 seconds, and falls back to the local mirror when the gateway is unreachable. This is
not a phone-home for the plan check — the plan check stays offline — it is a cache on a path that is already
online because it is proxying AI.

**Where it runs.** Its own namespace in main-ha, its own provider key, its own spend limit, behind the same
ingress pattern as the API. It is the only component that holds taldro's Anthropic key for self-hosted customers.

## What a fork or a patched server can and cannot get around

Said plainly, because a design that pretends otherwise is dishonest.

- **It can get around all of it locally.** The item limit, the seat counts, the expiry, the About line — three
  files and a rebuild. The source is readable and that is intended.
- **It can forge keys for itself**, by compiling in its own public key. There is no defence and none is attempted.
- **It cannot get taldro AI.** The gateway holds the owner's provider key, verifies signatures itself against a
  private key that lives in Bitwarden, checks its revocation list and counts the allowance on its own ledger. A
  forged key does not verify there; an expired or revoked one is refused there; a real one spends only what it
  bought. **The AI is the one real gate**, and the strategy says so first.
- **It cannot call itself taldro.** The trademark, the store listings, the signed builds and the container images
  are the owner's; a fork renames itself.
- **Why that is enough.** An honest customer is never blocked by a licence server, never phoned home about, and
  never locked out of their own data. A dishonest one gets a product without AI that they may not call taldro. The
  paying audience is businesses, and businesses do not run a patched binary to save 9 € a seat.

## API

### `GET /api/v1/me/plan` (new, authenticated)

```json
{
  "plan": "teams",
  "source": "account",
  "status": "active",
  "licensee": "Acme GmbH",
  "expires_at": "2027-10-01T00:00:00Z",
  "grace_until": "2027-10-15T00:00:00Z",
  "key_id": "01K6M3F0RS5T7V9XZB2D4G6H8J",
  "redeemable": true,
  "seats": { "of": 8, "used": 6, "counts": "members" },
  "items": { "limit": 20000, "used": 18432, "read_only": false },
  "ai": {
    "pooled": true, "per_seat": 300, "period": "month",
    "period_start": "2026-10-14T00:00:00Z", "period_end": "2026-11-14T00:00:00Z",
    "granted": 2400, "rolled_over": 300, "remaining": 1741
  }
}
```

- `source`: `instance` (from `TALDRO_PLAN_KEY`), `account` (a claim), `none` (Free).
- `status`: `active`, `grace`, `lapsed`, `not_yet_valid`, `none`.
- `redeemable`: whether this server accepts `POST /me/plan/redeem` — false in instance mode. It is what the
  clients draw the "Enter plan key" field from.
- `seats.counts`: `members` for Teams and Enterprise, `ai_users` for Home; the clients word the line from it.
- `ai` is `null` when the key sells no AI, or when `TALDRO_AI_ACCESS=all` (the instance pays its own bill).
- On Free: `plan: "free"`, `licensee: null`, `items.limit` the Free limit, `ai: null`, and the taste is reported
  by `/me/ai` as it is today.
- `key_id`, never the key itself.

### `POST /api/v1/me/plan/redeem { key }` (new, authenticated)

`200` with the `GET /me/plan` body. Errors, all with `details.reason`:

| Status | reason |
|---|---|
| `400 bad_request` | `plan_key_malformed` |
| `403 forbidden` | `plan_key_signature`, `plan_key_unknown_version`, `plan_key_not_yet_valid` |
| `409 conflict` | `plan_key_claimed`, `plan_instance_key` |
| `429 rate_limited` | per `TALDRO_PLAN_REDEEM_LIMIT`, with `details.retry_after_seconds` |

A lapsed key is accepted (`200`, `status: "lapsed"`) — a customer pasting a key that arrived late should be told
what it is, not refused. Whitespace and newlines are trimmed from the submitted string before anything else,
because a key arrives by mail and mail clients wrap lines.

### `DELETE /api/v1/me/plan` (new, authenticated)

`204`. Releases the caller's claim. `409 conflict`, `plan_instance_key` in instance mode.

### `GET /api/v1/me/ai` (extended, backwards compatible)

The existing `access` and `taste_remaining` are unchanged. New beside them:

```json
{
  "access": "taste",
  "taste_remaining": null,
  "plan": "home",
  "allowance": {
    "remaining": 173, "granted": 100, "rolled_over": 80, "pooled": false,
    "period_start": "2026-10-14T00:00:00Z", "period_end": "2026-11-14T00:00:00Z"
  },
  "seat": { "held": true, "of": 2, "used": 2 }
}
```

`allowance` and `seat` are null when no plan applies. **`?inventory=<uuid>`** narrows the answer to the plan
covering that inventory, which is what a client inside an inventory asks; without it the answer is the caller's
strongest covering plan, which is what a Settings screen asks.

### `GET /api/v1/server` (extended)

Gains `"plans": { "mode": "instance" | "account" }`, anonymous. It is what a client knows before login, and the
only plan fact that is not the caller's business to keep private.

### New refusals on existing routes

| Route family | Status | `details.reason` | extra `details` |
|---|---|---|---|
| item/tag/image writes | `403` | `plan_items_exceeded` | `limit`, `used` |
| member create, role promote | `403` | `plan_seats_used` | `seats`, `used` |
| `ai/draft`, later `ai/ask` | `403` | `plan_allowance_used` | `resets_at` |
| `ai/draft`, later `ai/ask` | `403` | `plan_seats_used` | `seats`, `used` |
| `ai/draft`, later `ai/ask` | `403` | `plan_expired` | `expired_at` |

All five follow the codebase's existing shape: `forbidden` with a reason, never a new top-level code.

## Data model

Migration `0007_plans.sql`, additive like every migration here:

```sql
create table plan_claims (
  key_id      text primary key,                      -- the key's jti
  subject     text not null,                         -- the key's sub, stable across renewals
  user_id     uuid not null references users (id) on delete cascade,
  -- The key itself, not the plan it grants: every read re-verifies and re-reads the claims, so a
  -- claim row can never disagree with the key it came from.
  key         text not null,
  plan        text not null check (plan in ('home','teams','enterprise')),
  expires_at  timestamptz not null,                  -- denormalised for the expiry sweep only
  redeemed_at timestamptz not null default now(),
  released_at timestamptz
);
-- One live claim per customer: a renewal for the same subject replaces its predecessor.
create unique index plan_claims_subject_idx on plan_claims (subject) where released_at is null;
create index plan_claims_user_idx on plan_claims (user_id) where released_at is null;

alter table ai_usage
  add column plan_subject      text,
  add column plan_key_id       text,
  add column plan_period_start timestamptz;
-- The period counts the allowance is computed from.
create index ai_usage_plan_period_idx on ai_usage (plan_subject, plan_period_start)
  where plan_subject is not null;
```

`ai_usage.user_id` is already `on delete set null`, and `plan_subject` is deliberately not a foreign key: a
deleted account must not take the cost of its calls out of the ledger, and an invoice must still be
reconstructable a year later.

`ai_usage.spender` (migration 0015, #349) is the acting account's id copied at reservation, also without a
foreign key: the per-person bucket and the Home seat are counted by it, not by `user_id`. A deleted account
therefore behaves like a removed member -- what it spent stays spent and the seat it sat in stays held until the
period ends -- so deleting an account and redeeming the key again does not refill a Home allowance. The seat's period
is the month it was taken in, on a yearly key as on a monthly one (*Seats*), so the next account on the key waits for
the month to turn, not the year; and on a yearly key what the deleted account spent stays counted against the key's
year (*The yearly cap*), so the next account inherits the rest of that year rather than a new one.

## Clients

Both clients show the same things with the same words. **The web is written first and owns the one wording
table; the Android plan maps onto it rather than writing its own** — the project's standing rule for a feature
that lands on two clients.

**Settings → Plan** (new page on both):

- The About line: "Licensed to Acme GmbH — Teams, 8 seats" or "Free, for personal use".
- Status: active with the renewal date; in grace, the expiry date and one line that it renews when the invoice is
  paid; lapsed, the date it lapsed and what changed.
- Seats: "6 of 8 members" (Teams) or "2 of 2 people using AI this month" (Home), from `seats.counts`.
- Items: "18 432 of 20 000", a bar, and when over the limit a plain warning that new items cannot be added until
  the count is back under, that nothing has been deleted, and that export still works.
- AI: "1 741 actions left until 14 November", or "No AI actions left until 14 November", or nothing at all when
  `ai` is null.
- Account mode only (`redeemable`): an **Enter plan key** field that trims whitespace and newlines on paste, with
  each refusal reason worded specifically (a wrong signature and an already-claimed key must not read the same),
  and **Remove plan key** behind a confirmation that says the plan can be pasted back.

**About** on both clients gains the one line, from the same values.

**Everywhere else:** the item-limit refusal is shown where the create action is, as an explanation and a link to
Settings → Plan, not as an error toast. The AI surfaces show the remaining count where they show the taste
counter today, and the "no actions left until …" line instead of an error when the allowance is spent.

## Security notes

- The signature is verified over the key's own payload bytes, never over a re-serialisation. `kid` selects the
  public key and is not secret. Range checks run after verification, never before.
- **A plan key is not a credential for the API.** It grants no access to any data; it grants a plan. A leaked key
  costs the owner AI actions, bounded by the allowance the key already bought, and nothing else. That is why it
  can be mailed in plain text and why it may sit in a Kubernetes Secret next to real secrets without being one.
- **On the gateway the key is a credential**, because it buys AI. Hence the revocation list there, and hence
  `ai.gateway` being a claim the owner can withhold.
- The key never appears in a log line. `jti` and `sub` do. `GET /me/plan` returns `key_id`, never `key`.
- **`plan_claims.key` holds the redeemable key verbatim**, so anyone who can read the database or a
  backup of it holds every customer's key: the row stores the key rather than the plan because every read
  re-verifies it, which is what keeps a claim from ever disagreeing with what was sold. Accepted for the
  by-hand phase -- a key grants a plan and no access to any data (above), and the keys in force are counted
  in tens -- and the thing to revisit when keys are issued at volume, where a hash of the key beside an
  encrypted copy, or no copy at all, buys more than it costs.
- Redemption is rate-limited per IP. Brute-forcing an Ed25519 signature is hopeless; the limit is there because
  each attempt is a database write.
- The claim's uniqueness is enforced by the partial unique index, not by a read-then-write, so two concurrent
  redemptions of one key cannot both succeed.
- Nothing in this design lets one account learn about another's plan. `plans.mode` on `GET /server` is the only
  anonymous plan fact and it is a property of the deployment.

## Testing

- **A test signing pair, generated at test time** and injected through `TALDRO_PLAN_PUBKEYS`. No test ever needs
  the real private key, and no fixture key is committed.
- **Key unit tests:** a good key verifies; a tampered payload, a tampered signature, a swapped `kid`, a truncated
  segment, a non-base64 segment and a `taldro-plan-v2.` prefix each fail with their own reason; unknown fields in
  a v1 payload are ignored; `nbf` in the future, in-term, in grace and past grace each produce their status;
  range checks reject a negative `seats` and a `grace_days` of 400.
- **Allowance unit tests over a table of periods:** a monthly plan with spending in each period, checked against
  hand-computed remainders; a grant expiring exactly four periods on; oldest-first consumption proved by a case
  where newest-first would give a different answer; pooled vs per-seat from the same ledger; a yearly plan's
  single period granting twelve times the monthly figure on day one; a seat-holder joining in period three.
- **Integration:** redemption happy path, re-redeem idempotent, claimed by another account, renewal replacing a
  claim, release and re-redeem resuming the same periods, instance mode refusing redemption, a startup refusal on
  `TALDRO_AI_UNLIMITED_EMAILS`, a startup refusal on a malformed `TALDRO_PLAN_KEY` and a *successful* boot on an
  expired one.
- **Limits and seats:** creating at the limit succeeds and the next one is refused; over the limit every write is
  refused and delete, empty-trash, export, members and roles still work; getting back under restores writes with
  no restart; the Teams seat gate on membership create and on promotion; the Home AI-seat rule including the
  second person in a one-seat plan.
- **Must-run mutations** (money and a security boundary — about five for the API PR set):
  1. make the signature check always succeed → the tampered-payload test's assertion fails;
  2. drop the `exp + grace` comparison → the past-grace status test fails;
  3. make a grant valid forever instead of four periods → the grant-expiry assertion fails;
  4. take the pooled branch always → the per-seat Home remainder assertion fails;
  5. compare the item count with `>` instead of `>=` → the "creating at the limit is refused" assertion fails.
  Every other rule in this document gets a mutation named in its plan and listed as not run.
- **Fuzz:** `POST /me/plan/redeem` in the stateless phase with random strings; held out of the stateful phase
  (it is rate-limited and it writes claims).
- **Clients:** component tests for each plan-page state (free, active, grace, lapsed, over-limit, no allowance,
  not redeemable) and for the paste-and-trim; screenshots light and dark on both clients for every new surface.
- **Android e2e `23-plan-key`:** redeem a key the test fixture issues, see the About line change, see the AI
  counter, hit the item limit in a seeded inventory and see the read-only explanation.
- **Gateway (its own plan):** a contract test asserting that the gateway and the API compute the same remaining
  figure from the same key and the same ledger rows.

## Rollout

1. **Contract first.** DTOs, the three new routes answering `501`, the extended `/me/ai` and `/server`,
   regenerated `api/openapi.json`, both generated clients and `ui/web/src/api/schema.d.ts`. Client lanes start
   here, in parallel with the API lanes.
2. The API lands behind configuration. With no key anywhere, the only visible change is the Free item limit and
   the retired `TALDRO_AI_UNLIMITED_EMAILS`; everything else is `plan: "free"`.
3. Staging stays account mode. The owner issues a Teams key to their own staging account and verifies the About
   line, the counters and a redemption refusal end to end.
4. Prod, same way. The first invoiced customer gets their key by mail from the issuing tool.
5. The gateway follows as its own slice; `TALDRO_AI_PROVIDER=taldro` ships with it.
6. Release once the API and both clients are in.

## Implementation plans

Smallest useful first; contract before the clients.

1. **The key** — `api/src/plan/key.rs`: format, Ed25519 verification with `ring`, the claims, versioning, the
   built-in public key list, `TALDRO_PLAN_PUBKEYS`, the status computation. Pure functions and unit tests, no API
   surface, no migration. Everything else depends on it.
2. **The contract** — `PlanDto`, `RedeemRequest`, `GET/POST/DELETE /me/plan[/redeem]` answering `501`, the
   `/me/ai` and `/server` additions, regenerated `openapi.json`, both generated clients, the web schema. One PR,
   so the two client lanes can start immediately.
3. **Plan resolution and instance mode** — `TALDRO_PLAN_KEY`, startup verification and its two failure modes, the
   covered-inventory rule with the strongest-plan tiebreak, the per-inventory cache, and `GET /me/plan` answering
   for real. No enforcement yet; a self-hosted instance-mode server gets its About line out of this alone.
4. **Redemption** — the `plan_claims` migration, redeem, release, claim uniqueness, the renewal replacement, the
   rate limit, and `plans.mode` on `GET /server`.
5. **Item limits** — the bounded count across covered inventories, the one write guard on the inventory router,
   the carve-outs for delete, trash, members, roles and export, and `plan_items_exceeded`.
6. **Seats** — the Teams gate on membership create and promotion, the Home spend-a-seat rule in the AI path, and
   `plan_seats_used`. Independent of plan 5 and can run beside it.
7. **Allowances** — the three `ai_usage` columns, the period arithmetic with the yearly unlock and the four-period
   rollover, pooled and per-seat, the advisory-lock key change, `plan_allowance_used` and `plan_expired`, the taste
   folded in as the no-plan allowance, `TALDRO_AI_UNLIMITED_EMAILS` retired, and real numbers in `/me/ai`.
8. **The issuing tool** — the `plan_key` binary: `keygen`, `issue` with the per-plan defaults and the mail body,
   `inspect`, the local issuing ledger. Depends only on plan 1, so it can run any time after it.
9. **Web** — Settings → Plan, the About line, the over-limit and no-allowance states, key entry and removal, and
   **the wording table** the Android plan will map onto.
10. **Android** — the same screens against the same wording table, plus the `23-plan-key` e2e flow.
11. **The taldro AI gateway** — the service, its ledger and revocation list, `TALDRO_AI_PROVIDER=taldro`,
    `GET /v1/allowance` and the `/me/ai` preference for it, and the contract test. A later slice; nothing above
    waits for it.

## Open items for the owner

Each has a default this design proceeds on, so no plan is blocked.

1. **The working numbers**, as the tool's per-plan defaults: Home 1 seat / 2 000 items / 100 actions per seat, not
   pooled; Teams 20 000 items / 300 actions per seat, pooled. *Default: ship the table as it stands today; the
   numbers live in the key, so changing them is a flag on the next issue, not a release.*
2. **Does the Free item limit apply to a self-hosted home?** The table says 2 000 for Free, hosted or self-hosted,
   and enforcing it only on taldro.com would be "where it runs decides what you pay" — the one thing the strategy
   forbids. It is also the one place a self-hoster feels a leash on data on their own disk, and it is trivially
   patched out. *Default: enforce it as the table says, with no environment override — an override would be a
   self-serve bypass.*
3. **The grace period.** *Default: 14 days, carried in the key so it can differ per customer.*
4. **Does the taste survive on taldro.com once Home exists?** *Default: yes, unchanged, and only on taldro.com.*
5. **May one person hold several plans** — Home for the household and Teams for their business? *Default: yes.
   One live claim per `sub`, several `sub`s per account, and the strongest plan covers each inventory.*
6. **The gateway's home**: hostname, cluster, its own Anthropic key and spend limit. *Default: `ai.taldro.com` in
   main-ha, its own namespace, its own provider key with a hard monthly cap.*
7. **The Bitwarden item for the signing key**, and whether to generate a second `kid` now to rehearse rotation.
   *Default: `taldro plan-key signing key (2026a)` in the "AI Access" collection; generate `2026b` now, add it to
   the built-in list, issue nothing with it.*
8. **Enterprise beyond `seats: 0` / `items: 0`.** SSO and an offline instance are named in the table and are their
   own issues. *Default: nothing else in the key; an Enterprise contract is words, and the key carries only what
   the server enforces.*
