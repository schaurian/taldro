# Hosted signup and billing: anyone can sign up, and paying gives you a plan key

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.**

Design, 2026-10-02. Issue #187. Architectural: open registration on taldro.com with its abuse controls, a new
service (`taldro-billing`, the only holder of an online signing key), a merchant of record behind a hosted
checkout, plan keys issued and delivered automatically, two new databases' worth of tables, and billing pages on the
web. It drives the mechanism of `2026-09-18-plans-and-keys-design.md` (#186) rather than replacing it: a payment
ends in the same signed key the owner issues by hand today. Where this document and
`docs/strategy/2026-09-18-pricing-and-licence.md` disagree, the strategy wins.

## What it is for

Someone finds taldro.com, creates an account without an invite, catalogues a few things with the AI taste, and buys
Home or Teams in two minutes — card or PayPal on a page that is not ours, a VAT-correct invoice in their mailbox, the
plan active in their account before the return page has finished loading. A self-hoster buys the same plan the same
way and gets the same key to paste into `TALDRO_PLAN_KEY`. The owner does no invoicing, no VAT return per country,
and no key minting by hand; a lost webhook, a failed card or a refund resolves itself.

## Decisions

Technical decisions are made here and marked **Decision**. Four choices are the owner's, because they are money,
liability or timing; each has a recommendation, and the design works with any answer (see *Owner decisions*).

## Non-goals

Enterprise checkout (it stays "contact us", a `mailto:` to `taldro@schauer.to`, no form); prepaid top-ups, per-action
pricing and coupons beyond the provider's own; currencies other than EUR; in-app purchases on Android or iOS; the taldro
AI gateway itself (#186 plan 11; this design states what it must do with sold keys); a licence change; revoking a
self-hosted key before it expires; a CAPTCHA at launch (the lever if the controls below are not enough).

## The pieces

```
 browser ──/api──▶ ui/server ──▶ taldro API ──internal :8081──▶ taldro-billing ──HTTPS──▶ Paddle API
    │                              ▲     │ mail (Proton)          ▲   │ signs keys (kid 2026s)
    │ top-level redirect           │     ▼                        │   ▼
    └──────▶ Paddle hosted checkout│   plan_claims          webhooks  billing DB (own CNPG)
                                   └── deliver key ◀───────────────┘
 self-hosted taldro ── GET billing.taldro.com/v1/keys/latest (opt-in, bearer = its current key)
```

- **The API** owns accounts, registration and its abuse controls, `plan_claims`, mail, and every page's data. It never
  holds a signing key, never talks to the payment provider, never sees a card.
- **`taldro-billing`** owns the provider: creating checkouts, receiving webhooks, the subscription mirror, issuing and
  delivering keys, reconciliation and the accounting export. It holds the online signing key and the provider's API
  key, and nothing else in the cluster does.
- **The provider** (Paddle, recommended) is the seller of record: it takes the card, charges VAT, issues the invoice,
  runs dunning and refunds, and pays out monthly.

## Open registration

Prod runs `TALDRO_REGISTRATION=invite` today and the owner said "Don't offer signup yet". This section is what has to
be true before that changes; switching it is the owner's call at launch (*Rollout*).

**Decision: email verification gates everything that costs money or stores bytes, not sign-in.** Login stays allowed
while unverified (as today). On a server with mail enabled, an unverified account cannot: spend the AI taste (already
true: `email_unverified`), upload an image (new: `403`, `details.reason = "email_unverified"`), start a checkout, or
create more than one inventory. Photos are stored in the database and backed up hourly; an unverified flood must not
grow either. **Decision:** an account never verified is deleted 7 days after creation by the existing retention job,
unless it is a member of an inventory someone else owns (an invitee who has not clicked yet loses nothing).

**Rate limits.** New `TALDRO_REGISTER_IP_LIMIT` (`n/duration`, default `5/1h`), same parser and the same client-IP
derivation as `TALDRO_MAIL_IP_LIMIT`, applied before the password hash. `429 rate_limited` with
`details.retry_after_seconds`. The existing per-IP mail limit and per-address resend cooldown keep registration from
being a mail cannon aimed at a stranger's inbox.

**The circuit breaker. Decision:** `TALDRO_SIGNUP_DAILY_CAP` (default unset = no cap; prod starts at `200`) counts
accounts created since 00:00 UTC. At the cap, `POST /auth/register` answers `503 unavailable`,
`details.reason = "registration_paused"`, `details.retry_after_seconds` to midnight, and increments
`taldro_signup_paused_total` (alerted). It trips by itself at 3 a.m. without a human, which a configuration change
cannot. The kill switch stays configuration: `TALDRO_REGISTRATION=invite` through a k8s MR, live within ArgoCD's poll.
**Decision: no runtime switch and no admin page** — the owner's standing rule; the breaker is what makes that safe.

**Disposable addresses. Decision: refused at registration and at email change**, `422 validation_failed`,
`details.reason = "email_disposable"`, against the community `disposable-email-domains` blocklist vendored into
`api/src/auth/disposable.txt` (≈ 4 000 domains, matched on the registrable domain and its subdomains) and refreshed by
a monthly Renovate-style scripted PR. Not an allowlist: a household on a small provider must be able to sign up. The
list is the cheap filter; the per-mailbox taste below is what actually protects money.

**The taste, under open signup. Decision: one taste per mailbox, not per account.** The taste stays 25 actions, once,
verified accounts only, inside the instance-wide `TALDRO_AI_TASTE_DAILY_CAP` (500 on prod, about 5 € a day worst
case) and the provider workspace's monthly spend limit. New: the taste is granted to a **canonical mailbox** —
lower-cased, `+tag` stripped on every domain, dots stripped on `gmail.com`/`googlemail.com` — recorded as an HMAC
(`TALDRO_MAILBOX_HMAC_KEY`, SOPS) in `taste_mailboxes`. A second account on `k+2@gmail.com`, or the same address after
deleting the account, finds the mailbox already tasted and gets `403 ai_allowance_used`. Registration itself still
accepts plus-addresses; people use them honestly. The HMAC row outlives the account on purpose, holds no address, and
is named in the privacy notice (kept two years).

**The daily cap under load.** When signups spike the cap runs out and the taste pauses for everyone until midnight
(`403`, `details.reason = "ai_taste_paused"`, `details.resets_at`; the clients say "The AI taste is busy today, back
tomorrow" instead of an error). That is the intended failure: it bounds the bill to a number chosen in advance.
Raising the cap is a values change once measured cost and conversion say it pays.

## The merchant of record

**Why a merchant of record, for a sole trader in Germany.** Selling digital services to EU consumers makes VAT due at
the *customer's* country's rate from the first euro (the 10 000 € OSS threshold covers only intra-EU cross-border sales
of a business whose total stays below it, and goes the moment a year is good). Done directly, the owner registers for
OSS, files quarterly OSS returns, validates VAT IDs for reverse charge, issues compliant invoices (§ 14 UStG) for every
charge, keeps evidence of each customer's country, handles UK, Swiss, Norwegian and US sales-tax rules separately, and
runs chargebacks. A merchant of record buys the service from taldro and resells it: the customer's contract for the
payment, the invoice and the tax are with the provider; taldro has **one customer, the provider**, and one payout a
month. The pricing doc's figure — about 5 % plus 50 cents — is the price of not running a tax department.

| | **Paddle Billing** | **Lemon Squeezy** | **Stripe + Stripe Tax** |
|---|---|---|---|
| Merchant of record | yes | yes | **no**: taldro is the seller; Tax only computes |
| Fee (list, check on signup) | 5 % + 0.50 $ | 5 % + 0.50 $ | ≈ 1.5–2.9 % + 0.25 € + 0.5 % Tax, plus the owner's tax work |
| Subscriptions with quantity (seats), proration | yes | yes, simpler | yes |
| Hosted checkout, customer portal | yes, both | yes, both | yes, both |
| Sandbox with simulated webhooks | separate sandbox account, webhook simulator | test mode | test mode, CLI |
| Webhook signing | HMAC-SHA256 over `ts:body`, header `Paddle-Signature` | HMAC-SHA256 | HMAC-SHA256 |
| Risk | approval review of the site and terms | owned by Stripe since 2024, product direction moving to Stripe's own MoR | VAT compliance is taldro's |

**Recommendation: Paddle Billing.** It is the mature merchant of record for one-person software companies, it takes
sole traders, it models per-seat subscriptions as a quantity with proration rules we choose per change, and its
sandbox is a full separate account whose webhooks we can simulate. Lemon Squeezy is the same deal in fees but its
future is Stripe's to decide; Stripe Tax is not a merchant of record and puts every obligation above back on the
owner. **Decision: one provider, no abstraction layer.** The provider code lives in one module of `taldro-billing`
(`provider/paddle.rs`); a second provider would be a rewrite of that module and the mapping table below, which is
cheaper than carrying an interface nobody implements twice.

**Decision: hosted checkout, never an embedded one.** The browser leaves taldro by a top-level navigation to the
provider's checkout page and comes back to `/billing/return`. No provider script runs on `ui.taldro.com`, so the web
CSP is untouched and no card field, iframe or token ever exists on a taldro origin. (If the provider requires its
checkout script on a page of ours as the "default payment link", that page is a one-file static page at
`pay.taldro.com` with its own CSP and nothing else on the origin — never the SPA.)

## Catalogue

Four provider prices: `home_month`, `home_year`, `teams_month`, `teams_year`, EUR, per unit (one unit = one seat). The
mapping from a price to plan-key claims lives in `taldro-billing`'s configuration, not in code:

```toml
[plans.home]   key_plan = "home"   items = 2000   ai_per_seat = 100  pooled = false  gateway = true
[plans.teams]  key_plan = "teams"  items = 20000  ai_per_seat = 300  pooled = true   gateway = true
[prices]       home_month = "pri_…"  home_year = "pri_…"  teams_month = "pri_…"  teams_year = "pri_…"
```

At startup billing fetches the four prices from the provider and **refuses to boot** if one is missing, archived, not
EUR, or not the billing cycle its name says — the same rule as every malformed setting. `GET /api/v1/billing/prices`
serves the catalogue (amounts from the provider, cached 10 minutes) so the pricing page can never show a number the
checkout will not charge. The static site's `#prices` section is copy and is changed in the same change as a price.

## Checkout

1. **The pricing page** (`/pricing` on the web app; the site links to it) shows Home and Teams, a seat count, and a
   monthly/yearly switch with **yearly preselected**. Enterprise is the `mailto:`. Not signed in: "Create an account
   or sign in to continue", and the choice survives the round trip in the URL (`/pricing?plan=teams&period=year&seats=5`),
   never in storage.
2. **Signed in and verified**, `POST /api/v1/billing/checkout { plan, period, seats, use }` — `use` is `hosted` or
   `self_hosted` (below). The API checks the account and forwards to billing's internal
   `POST /internal/v1/checkouts` with the account id and verified email.
3. **Billing creates the provider transaction** with the price, the quantity, the provider customer for this account
   (created once, reused), and `custom_data = { account, checkout }`. Everything that decides what is bought is fixed
   server-side before the buyer sees the page; the buyer can change only payment details, address and VAT ID. It
   stores a `checkouts` row and returns the hosted checkout URL, which the API returns to the browser.
4. **The browser navigates** to the checkout. Paying there is entirely the provider's: card, PayPal, SEPA, Apple/Google
   Pay as it offers them, 3-D Secure, the VAT ID field and the receipt.
5. **Return.** The provider redirects to `/billing/return?checkout=<id>`. The page polls `GET /api/v1/me/billing`
   every 2 s for up to 60 s: "Payment received — setting up your plan" → "Teams is active" with a link to the
   inventory. After 60 s: "Your payment went through; the plan will appear within a few minutes and we will mail you."
   **Decision: the return URL grants nothing.** Only a verified webhook (or the reconciliation below) issues a key; a
   forged return URL shows a spinner.

**`use = self_hosted`** changes only delivery: the key is mailed and listed under Settings → Billing → *Your keys*, and
is **not** redeemed into the buying account. **Decision: a taldro.com account is required to buy, even for a
self-hoster**, because the strategy says the plan belongs to a customer account, and that account is where the keys,
invoices and cancel button live. The account may never own an inventory. Until the AI gateway ships, the pricing page
says so plainly: on your own server a key brings the plan's seats, item limit, extras and About line; taldro AI on your
own server comes with the gateway.

**Who the licensee is.** The key's `name` is the business name the buyer entered at checkout, else their name at the
provider, else the account's display name. A change of name takes effect with the next period's key.

## From payment to key

```
 webhook ──verify sig + ts──▶ webhook_events (insert, event_id unique) ──200──▶ provider
                                     │ worker: select … for update skip locked
                                     ▼
                     GET subscription/transaction from the provider (the truth)
                                     ▼
                     subscriptions mirror ── issue key (idempotent) ── deliver ── mail
```

**Decision: an event is a trigger, the provider's API is the truth.** The worker never applies a webhook payload's
fields directly; it re-fetches the subscription or transaction the event names and applies *that* state. Out-of-order,
duplicated and delayed events therefore converge on the same answer, and a missed event is healed by the next one or by
reconciliation.

**Events handled:** `transaction.completed` (a paid period: initial, renewal, proration charge),
`subscription.created`, `subscription.updated` (seats, price, scheduled change, status), `subscription.past_due`,
`subscription.canceled`, `adjustment.created`/`adjustment.updated` (refunds, chargebacks), `customer.updated`. Every
other type is stored and marked processed with no action.

**Issuing.** For every paid billing period of a subscription there is exactly one **period key**:

- `sub` — the billing *subject*, `cus_<ULID>`, one per (subscription, plan). Stable across renewals and seat changes,
  so the allowance chain of the plans design (`allowance::timeline`, keyed by `sub`) carries over every join.
- `nbf` — the provider's `billing_period.starts_at`. `exp` — **`add_months(nbf, 1)` or `add_months(nbf, 12)`, computed
  by the shared key crate, never the provider's `ends_at`.** A provider month that ends a day later than ours would
  otherwise give the key a second, one-day period with a full grant. The day of difference falls into the grace, where
  "nothing changes" (`slot_of` past the end).
- `period`, `seats` (= quantity), `items`, `ai`, `plan` from the catalogue; `grace_days = 14`; `prev` = the previous
  key's `jti`; `kid = 2026s` (below).
- **Idempotency:** `issued_keys` is unique on `(subject, reason, provider_ref)` — the transaction id for a period key,
  the subscription's change id for a change key. A second event for the same transaction finds the key and only
  re-delivers it.

**Delivery.** `use = hosted`: billing calls the API's internal `POST /internal/v1/plan/deliver { account, key }`, which
runs the existing `claims::redeem` for that account (renewal replacement included) without the redemption rate limit,
and records `plan_claims.delivered_by = 'billing'`. Re-delivering the same key is a `200` by the existing idempotency.
**Mail:** the API's mail module sends "Your taldro plan key" (plain text, the key, the term, both ways to use it) on the
first purchase, on every change key, on every yearly renewal and on every key of a `self_hosted` subscription. Monthly
hosted renewals are silent; the provider's receipt is the notice. **Decision: one mail stack** — billing has no SMTP.

**Self-hosted renewals without pasting every month. Decision:** `GET https://billing.taldro.com/v1/keys/latest` with
`Authorization: Bearer <a key of that subject>` answers the newest key of the same `sub` (`200`, `text/plain`) or `204`.
It verifies the presented key exactly as the API does and accepts it up to `exp + grace_days`; a revoked subject
answers `403`. Rate-limited to 30 per hour per subject. The API never calls it — a self-hoster opts in with the
documented cron line or Helm hook that refreshes the Secret — so "no phone-home" stays true. The pricing page still
steers self-hosters to yearly.

**Reconciliation. Decision: webhooks are not the only path.** Every hour billing lists the provider's active and
past-due subscriptions and their latest completed transactions, and issues and delivers any period key that is missing.
`taldro_billing_reconciled_total` counts what it healed; any non-zero value is logged with the subscription id, because
it means an event was lost.

## The signing key, and where it lives

**Decision: a separate small service holds an online signing key; the API never does.** The API is the large,
internet-facing surface — uploads, imports, AI, PDF rendering. A key in its environment would turn any memory
disclosure or RCE there into minting keys, and keys buy AI on the gateway, which is real money. `taldro-billing`
exposes two public routes (the webhook and `keys/latest`) and an internal listener, has no file handling and no user
content, and can be reviewed in one sitting.

- **Its own `kid`, `2026s`**, generated with `plan_key keygen`, public half compiled into the binary list like `2026a`
  and released **before** billing issues anything. The owner's offline `2026a` (Bitwarden) stays for hand-issued keys.
  A compromise of the online key is retired alone.
- **Private half:** Bitwarden ("AI Access", `taldro plan-key signing key (2026s, billing)`) and the SOPS secret of the
  `taldro-billing-prod` namespace only. Staging billing uses its own `2026t`, trusted only through staging's
  `TALDRO_PLAN_PUBKEYS`, so a staging key never verifies on prod or on any self-hosted binary.
- **Own namespaces**, `taldro-billing-staging` and `taldro-billing-prod`: a Secret is readable only from its namespace,
  so the API's namespace cannot mount it by a chart mistake. NetworkPolicy: billing's internal port accepts only the
  API's namespace; the API's internal port accepts only billing's.
- **Blast radius if it leaks anyway:** forged keys verify on self-hosted binaries until a release drops `2026s` — no
  worse than the patched fork the plans design already concedes. On taldro.com we ship that release the same day; on
  the gateway the `kid` goes on the revocation list at once. Every key billing ever signed is in `issued_keys`, so
  legitimate customers are reissued under `2026u` by a script.

**Decision: the key module becomes a crate.** `api/src/plan/key.rs` (format, claims, Ed25519 with `ring`, the period
arithmetic it needs for `exp`) moves to `plan-key/` at the top level, a library used by the API, the `plan_key` tool
and `taldro-billing` by path. `taldro-billing` is its own crate in `billing/` (like `print-agent/`), its own image
`taldro-billing` built with the same `sha-*`/`vX.Y.Z` tags, and its own chart `deploy/helm/taldro-billing` released
with the same version. The `taldro` chart and its goldens do not change.

## Changes, renewals and endings

| Event | At the provider | Key |
|---|---|---|
| Renewal paid | `transaction.completed` | period key for the new period, chained by `sub` |
| More seats | quantity up, `prorated_immediately` | **change key** at once (below) |
| Fewer seats | quantity down, `full_next_billing_period` (no credit) | next period key has fewer; until then the current key stands |
| Home → Teams | price replaced, `prorated_immediately` | new subject, Teams period key at once; the Home claim is released |
| Teams → Home | scheduled to the period end | at the renewal: new subject, Home key; the Teams claim lapses with its key |
| Monthly ↔ yearly | scheduled to the period end | the next period key carries the new `period` |
| Payment fails | `past_due`, provider dunning | nothing new; the current key runs to `exp + 14 days` |
| Dunning succeeds | `transaction.completed` | the period key, `nbf` in the past — the timeline absorbs it |
| Dunning gives up | `canceled` | nothing; the key lapses to Free after grace |
| Cancel | scheduled at period end; undo until then | nothing; runs to `exp + grace`, then Free |
| Refund or chargeback, full | `adjustment` approved | hosted claim released at once; subject on the gateway revocation list |
| Refund, partial | `adjustment` approved | nothing (a goodwill credit, not an ending) |

Per the strategy: up at any time, effective immediately; down at the end of the paid period; above the item limit
read-only, export always, nothing deleted. **Decision: dunning is configured to end within the grace** (the provider's
retry schedule ≤ 14 days), so "past due" in the provider and "grace" in taldro describe the same days.

**Seats up mid-term: the change key.** A key's grant is `seats × per_seat` for every period of its term; reissuing a
key with more seats and the same term would grant the added seats for periods nobody paid for (a whole year on a yearly
plan, or four rolled-over months on a monthly one). **Decision: a new optional v1 claim, `seat_steps`**, carried by
change keys only:

```json
"seats": 8,
"seat_steps": [ { "from": "2026-10-14T00:00:00Z", "seats": 5 }, { "from": "2027-02-03T09:12:44Z", "seats": 8 } ]
```

The change key has the **same `nbf` and `exp`** as the key it replaces (the timeline's same-`nbf` rule orders by `jti`,
and issued ULIDs are time-ordered, so the later key wins whole) and the full step history. A period's grant becomes
`Σ steps' seats × per_seat × (overlap of the step with the period ÷ the period's length)`, floored; the yearly cap is
the same sum times twelve. `seats` remains the current count, so the Teams membership gate and the Home seat gate use
it unchanged. It is exactly what the prorated charge paid for. Old binaries ignore the unknown field (the plans
design's rule) and over-count only their local mirror; taldro.com runs the new code and the gateway is authoritative.
Downgrades never need steps, because they wait for the period end.

**Refunds.** **Decision on mechanics (policy is the owner's):** a full refund or chargeback releases the hosted claim
through `POST /internal/v1/plan/release` and revokes the subject on the gateway; a self-hosted key cannot be revoked
offline and runs to its `exp` — the plans design's accepted trade, now with money attached: at most one paid period's
seats and items, never AI. Refunds are issued from the provider's dashboard by the owner; billing only reacts.

**Invoices and taxes.** The provider issues every invoice and credit note in its own name, with reverse charge for a
valid VAT ID, and they live in its customer portal. taldro issues none. Prices are set **tax-inclusive** in the
provider (`tax_mode: internal`), so a consumer anywhere in the EU pays the shown price and taldro's net varies by
country; a business with a VAT ID pays the net. If the owner chooses tax-exclusive Teams prices (*Owner decisions*),
the two Teams prices switch to `external` and nothing else changes.

## Accounting export

The owner's books see one sale: the monthly payout from the provider. The export is the evidence behind it.
`taldro-billing export --month 2026-11 > 2026-11.csv` reads **only the provider's API** (never the local mirror), so
the owner runs it on his own machine with the provider API key from Bitwarden and needs no cluster access. It lists,
per transaction and adjustment:

`date, provider transaction id, invoice number, kind (charge|refund|chargeback), plan, period, seats, customer country,
currency, gross, tax, provider fee, earnings, payout id`.

A second section sums per payout, so each payout in the bank statement matches one total. No customer names or emails
in the file. How the payout is booked (and whether the owner's small-business status survives) is the tax adviser's;
the CSV is shaped for an EÜR, one line per payout plus the detail.

## Data model

**API, migration `0018_signup_billing.sql`**, additive:

```sql
create table taste_mailboxes (
  mailbox_hmac bytea primary key,                        -- HMAC of the canonical mailbox, never the address
  user_id      uuid references users (id) on delete set null,
  tasted_at    timestamptz not null default now()        -- retention job deletes rows older than two years
);
alter table plan_claims
  add column delivered_by text not null default 'user' check (delivered_by in ('user', 'billing'));
create index users_unverified_idx on users (created_at) where email_verified_at is null;
```

The taste's existing check gains one insert: the first taste action of a verified account inserts its mailbox row
inside the reservation's transaction; a conflict on a row whose `user_id` is not this account refuses.

**Billing, its own CNPG `Cluster`** in each billing namespace (one instance, hourly `pg_dump` like prod's), migrations
in `billing/migrations/`, its own `.sqlx/`:

```sql
create table subjects (
  subject                 text primary key,              -- cus_<ULID>, the plan key's sub
  account_id              uuid,                          -- taldro.com account; null after deletion
  provider_customer_id    text not null,
  provider_subscription_id text not null,
  plan                    text not null check (plan in ('home','teams')),
  use_                    text not null check (use_ in ('hosted','self_hosted')),
  revoked_at              timestamptz,
  created_at              timestamptz not null default now(),
  ended_at                timestamptz
);
create unique index subjects_live_idx on subjects (provider_subscription_id) where ended_at is null;

create table subscriptions (                              -- mirror; the provider is the truth
  provider_subscription_id text primary key,
  status       text not null,                            -- active, past_due, paused, canceled
  price_id     text not null,
  seats        integer not null check (seats > 0),
  period_start timestamptz not null,
  period_end   timestamptz not null,
  scheduled    jsonb,                                    -- the provider's scheduled_change, verbatim
  fetched_at   timestamptz not null
);

create table checkouts (
  id                     uuid primary key,
  account_id             uuid not null,
  provider_transaction_id text unique,
  plan text not null, period text not null, seats integer not null, use_ text not null,
  created_at timestamptz not null default now(), completed_at timestamptz
);

create table webhook_events (
  event_id     text primary key,                         -- the provider's id: the replay guard
  event_type   text not null,
  occurred_at  timestamptz not null,
  received_at  timestamptz not null default now(),
  payload      jsonb not null,
  processed_at timestamptz,
  attempts     integer not null default 0,
  last_error   text
);
create index webhook_events_pending_idx on webhook_events (received_at) where processed_at is null;

create table issued_keys (
  jti          text primary key,
  subject      text not null references subjects,
  reason       text not null check (reason in ('period','change','reissue')),
  provider_ref text not null,                            -- transaction id or change id
  prev         text,
  nbf timestamptz not null, exp timestamptz not null,
  key          text not null,
  issued_at    timestamptz not null default now(),
  delivered_at timestamptz, mailed_at timestamptz,
  unique (subject, reason, provider_ref)
);
```

`account_id` is deliberately not a foreign key across databases; account deletion calls billing (below) and billing
nulls it. Payload retention: `webhook_events.payload` is cut to `{}` after 90 days; ids, types and times stay.

**Account deletion. Decision:** deleting an account with a live subscription schedules its cancellation at period end
through billing, then deletes as today. The customer is never charged for an account that no longer exists; a
self-hosted key already delivered keeps working to its `exp`.

## API

All new public routes are under `/api/v1`, documented in `openapi.json`, and exist only when
`TALDRO_BILLING_INTERNAL_URL` is set; otherwise they answer `404` and `GET /server` says `billing: false`. Every
self-hosted server, and every server today, is therefore unchanged.

| Route | Auth | Answer |
|---|---|---|
| `GET /server` | anon | gains `"billing": bool` |
| `POST /auth/register` | anon | new refusals: `422 email_disposable`, `429 rate_limited`, `503 registration_paused` |
| `GET /billing/prices` | anon | `{ currency, prices: [{ plan, period, unit_amount, tax_inclusive }] }` |
| `POST /billing/checkout` | verified | `{ url }`; `403 email_unverified`; `409 billing_subscription_exists` (same plan live: change it instead); `503 billing_unavailable` |
| `GET /me/billing` | session | `{ subscriptions: [{ id, plan, period, seats, use, status, period_end, next_charge, scheduled, key_id }], pending_checkouts }` |
| `POST /me/billing/subscriptions/{id}/preview` | session | `{ charge_now, next_charge }` from the provider's preview for `{ seats?, plan?, period? }` |
| `POST /me/billing/subscriptions/{id}/change` | session | `200` with the subscription; effective per the table above |
| `POST /me/billing/subscriptions/{id}/cancel` / `…/resume` | session | `200`; cancel is always at period end |
| `POST /me/billing/portal` | session | `{ url }`: a short-lived provider portal session (payment method, invoices, address, VAT ID) |
| `GET /me/billing/keys` | session, re-auth within 10 min | `[{ key_id, plan, nbf, exp, key }]` — the account's own keys, for copying |

`GET /me/billing/keys` is the one route that returns key text. A key grants a plan, not data access (plans design,
*Security notes*); the re-authentication keeps a borrowed unlocked browser from walking off with a year's licence.
Session cookies only: API tokens get `403` on `/me/billing/*`, so a script token cannot cancel a subscription.

**Internal listener.** `TALDRO_INTERNAL_BIND` (default unset = off) opens a second listener for `/internal/v1/*`,
never routed by the Ingress or the UI proxy, requiring `Authorization: Bearer $TALDRO_INTERNAL_TOKEN` (32 random bytes,
SOPS in both namespaces, compared in constant time). Routes: `plan/deliver`, `plan/release`, `mail/plan-key`,
`accounts/{id}` (email, verified, display name). Billing's internal listener mirrors it: `checkouts`,
`accounts/{id}/billing`, `subscriptions/{id}/{preview,change,cancel,resume}`, `portal`, `accounts/{id}/deleted`.
**Decision: versioned and additive only**, because the two charts are separate ArgoCD Applications and sync seconds
apart.

**Billing's public routes** (`billing.taldro.com`, `staging.billing.taldro.com`): `POST /webhooks/paddle`,
`GET /v1/keys/latest`, `GET /healthz`. Nothing else is routed.

## Web

The web is written first and owns the wording table, as in the plans design.

- **`/pricing`** — two cards (Home, Teams), the monthly/yearly switch (yearly preselected, with the yearly saving
  stated as an amount), a seat stepper ("people who use the AI" for Home, "members who can edit" for Teams, viewers
  free), "Use on taldro.com / on my own server", the honest self-hosting line (your server, your hosting bill, the same
  plan price), Enterprise `mailto:`. Prices from `/billing/prices`; "incl. VAT" or "plus VAT" from `tax_inclusive`.
- **`/billing/return`** — the polling states above, and a plain failure state if the provider returned `cancel`:
  "No payment was taken."
- **Settings → Plan** gains a **Billing** card when `server.billing`: plan, seats, period, next charge and date, the
  scheduled change or cancellation with **Undo**, **Change** (opens a dialog that shows `preview` — "You pay 13.50 €
  now, then 90 € per seat per year" — before confirming), **Payment and invoices** (portal), **Cancel** (states the date
  it ends and that nothing is deleted), and **Your keys** behind re-authentication with a copy button and the
  `TALDRO_PLAN_KEY=` line.
- **Signup** — the register page shows when `registration: open`; the disposable, rate-limit and paused refusals each
  get their own sentence; after registering, the verification banner says verifying unlocks photos and the AI taste.
- Navigation away to the provider is a plain `window.location.assign(url)` of a URL the API returned; the CSP needs no
  change. The return page and Settings never read anything from the query string but the checkout id.

## Android and iOS

**Decision: the apps are consumption-only for paid plans.** Google Play's payments policy requires Play Billing for
digital subscriptions bought in the app and restricts steering users to another way of paying; Apple's guideline 3.1.1
is the same. A 15–30 % store cut would also eat most of a 3 € Home seat. So the apps: show the plan, seats, allowance
and keys exactly as today; accept a pasted key; register free accounts (registration is not a purchase); and show **no
price, no buy button, no link or instruction to buy**. Where the web says "Upgrade", the app says nothing more than the
plans design already says ("No AI actions left until 14 November"). An account that buys on the web sees the plan in the
app on the next refresh. The EEA external-offers programmes are a later option with their own fees and reporting, not
this design.

## Security

- **Webhook signature.** `Paddle-Signature: ts=<unix>;h1=<hex>`; billing computes HMAC-SHA256 with the endpoint
  secret over `ts + ":" + raw body bytes` — the bytes as received, before any JSON parsing — and compares in constant
  time. Missing, malformed or wrong: `401`, nothing stored. Two secrets may be configured at once
  (`BILLING_WEBHOOK_SECRETS=a,b`) for rotation without a gap.
- **Replay.** `ts` older than 5 minutes or more than 1 minute in the future: `401`. Within the window, `event_id` is the
  primary key of `webhook_events`: a replayed event inserts nothing and answers `200`. And because the worker applies
  the provider's current state, not the payload, even an accepted stale event cannot roll a subscription back.
- **Idempotency** end to end: event id (storage), `(subject, reason, provider_ref)` (issuing), `jti` claimed once with
  same-account re-redeem `200` (delivery), `mailed_at` (mail). Every step can be retried blindly; the worker does.
- **Webhook availability.** The handler only verifies and inserts, then `200` — under 50 ms, no provider call, no
  signing on the request path. The provider retries non-2xx for days; reconciliation covers the rest.
- **What the buyer controls.** Nothing that decides the key: plan, period, seats and account are fixed on the
  provider transaction by billing before the checkout opens, and the worker reads them back from the provider, not from
  the browser. A purchase arriving without our `custom_data` (a payment link used outside the flow) is matched to an
  account only by a **verified** email equal to the customer's; otherwise it becomes a `self_hosted` subject whose key
  is mailed to the customer email, and `taldro_billing_orphans_total` alerts.
- **Secrets**, all SOPS in the billing namespace plus Bitwarden ("AI Access"): the signing key, the provider API key,
  the webhook secrets, `TALDRO_INTERNAL_TOKEN` (also in the API namespace). The API namespace additionally holds
  `TALDRO_MAILBOX_HMAC_KEY`. None is in an image or a values file.
- **Logs** carry event ids, subject, `jti`, provider ids; never a key, a signature header, a customer email or an
  address.
- **Must-run mutations** (money and a security boundary): (1) skip the HMAC comparison → the forged-signature test
  fails; (2) drop the timestamp window → the stale-replay test fails; (3) apply the payload instead of the re-fetched
  state → the out-of-order test fails; (4) take `exp` from the provider's `ends_at` → the one-day-period test fails;
  (5) ignore `seat_steps` in the grant → the mid-year upgrade allowance test fails; (6) key the taste by account
  instead of mailbox → the plus-address test fails. One adversary pass before billing goes live on prod, per the
  standing rule for security-relevant features.

## Testing

- **Unit (billing):** signature verification against vectors from the provider's documentation; the event-to-action
  table; the change-key step arithmetic against hand-computed proration; `exp` derivation across month ends (31 Jan,
  29 Feb); orphan matching.
- **Unit (API):** `seat_steps` grants for monthly and yearly, pooled and per seat-holder, and the yearly cap; the
  canonical mailbox for each rule; the disposable matcher on subdomains; the signup breaker at the cap and its reset.
- **Integration:** billing against a **fake provider** (an `axum` stub serving recorded sandbox responses) and a real
  API on its internal listener: checkout → signed webhook → key claimed → `/me/plan` says Teams; the same event twice;
  events out of order; a lost event healed by reconciliation; a full refund releasing the claim; deletion scheduling a
  cancel. Fixtures are real sandbox payloads with ids rewritten, re-signed at test time with a test secret.
- **Provider sandbox, scripted:** `billing/scripts/sandbox-smoke.sh` drives the sandbox through its API and webhook
  simulator against staging: create, upgrade, downgrade, past due, cancel, refund — asserting the key and claim after
  each. It runs on every billing release candidate.
- **Provider sandbox, by hand, once per release candidate:** one real hosted checkout in a browser with the sandbox
  test card and a sandbox VAT ID, the return page, the portal, the invoice PDF. Done by the agent through the browser
  tools, screenshots attached to the PR.
- **Web:** component tests for every pricing, return and billing state; screenshots light and dark. **Android:** a
  check that no string in the app contains a price, "buy", "upgrade" or a billing URL.

## Rollout

0. **Sandbox spike** (half a day, before any plan): confirm on a Paddle sandbox account the behaviours this design
   relies on — hosted checkout from a pre-created transaction, the two proration modes, a billing-cycle change
   scheduled to the period end, portal sessions, the simulator. Anything that differs is corrected here, in this
   document, before code.
1. **Contract first:** the public and internal routes answering `501`, `openapi.json`, both clients' generated code,
   the `seat_steps` claim in the `plan-key` crate.
2. **Signup controls** on the API (rate limit, breaker, disposable list, mailbox taste, verified uploads, purge).
   Shippable alone and needed alone: they go to prod with `registration: invite` unchanged.
3. **`taldro-billing`** with the fake provider, then **staging** against the Paddle sandbox (`2026t` key, sandbox
   webhooks to `staging.billing.taldro.com`), the scripted and the by-hand sandbox runs green.
4. **Prod, dark:** the owner's live Paddle account approved (site, terms, refund policy, Impressum live), live prices
   created, `2026s` already in a released binary, billing deployed, `TALDRO_BILLING_INTERNAL_URL` set — **registration
   still `invite`, no link to `/pricing` anywhere**. The owner buys Home for himself with a real card and refunds it; the
   whole loop, refund included, is checked on prod.
5. **Signup on:** `TALDRO_REGISTRATION=open` with `TALDRO_SIGNUP_DAILY_CAP=200`, at the launch (#188) or when the owner
   says. Watch a week: signups, breaker trips, taste spend, mail failures.
6. **Billing on:** the site's prices link to `/pricing`. The first hand-invoiced customers move at their next renewal:
   the owner sends them a checkout link; their `sub` changes, which is fine — their old key runs out by itself.

Rollback at any step is the existing one (chart version in the ArgoCD Application); billing keeps processing webhooks
when checkout is hidden (`BILLING_CHECKOUT=off` refuses new checkouts only), because renewals of existing customers
must never stop.

## Owner decisions

| Decision | Options | Recommendation |
|---|---|---|
| **Payment provider** | Paddle Billing · Lemon Squeezy · Stripe + Stripe Tax (not MoR) | **Paddle Billing**: mature MoR for a one-person seller, seats with proration, full sandbox; Stripe Tax leaves EU VAT, OSS and invoices with you |
| **Legal entity that sells** | sole trader (Einzelunternehmen) · UG / GmbH | **Sole trader now**, with the MoR as the only customer; a UG when revenue or business-customer liability justifies it (with professional liability insurance either way). The tax adviser confirms how payouts are booked and the small-business (§ 19 UStG) status |
| **Prices** | keep the working numbers · change them | **Keep**: Home 3 €/month or 30 €/year per AI user incl. VAT; Teams 9 €/month or 90 €/year per seat, **shown plus VAT** (buyers are businesses); EUR only; yearly preselected. Before publishing, replace the per-action cost estimate with the measured one (money rule 2) |
| **Refund policy** | statutory only · 14 days, no questions | **14 days from the first purchase, full, no questions**; no pro-rata refunds afterwards; cancellation always at period end |
| **Launch timing** | signup and billing together · signup at launch, billing after | **Signup on at the launch (#188); billing live dark on prod right after, switched on when the first unsolicited "can I pay?" arrives** — the issue's "do not build before the launch shows demand", with steps 0–4 done so switching on is a values change |
