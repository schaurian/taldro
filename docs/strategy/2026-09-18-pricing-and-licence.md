# taldro — pricing and licence model

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.** (Owner: "There should be no paid
> plans. It's open source and self hosted only.") Kept as history.

*2026-09-18. Decided by the owner in conversation; this replaces the "How it earns money" section of `2026-09-17-plan.md`; the
licence question is parked (see "Licence"). Every number marked **working** is a placeholder that is easy to change;
the rules around the numbers are the decision.*

## The one rule

**Who you are decides what you pay, never where it runs.** Every plan can be used on taldro.com or on your own
server, at the same price. Home use is free. Business use is paid. AI is never free, because every AI call is an
invoice to us.

## Plans

| | **Free** | **Home** | **Teams** | **Enterprise** |
|---|---|---|---|---|
| For | home use | home use, with AI | any business or organisation | larger organisations |
| Price (**working**) | 0 | 3 € per AI user per month, 30 € per year | 9 € per seat per month, 90 € per year | contact us |
| Who needs a seat | nobody | only the people who use AI | every member except view-only | contract |
| taldro AI | a one-time taste on taldro.com | 100 actions per seat per month | 300 actions per seat per month, pooled | contract |
| Items, every row counts | 2,000 | 2,000 | 20,000, more on request | contract |
| Extras | — | — | audit log, scheduled exports, bulk intake, receipts | SSO, dedicated or offline instance |
| Support | community | email, best effort | email, answer within two working days | contract with response times |
| Hosted or self-hosted | both | both | both | both |

Everything that is not in the table is in every plan: tags, NFC, QR labels, photos, search by name, members and
roles, export, the apps. Roles are never a paywall. Prices shown to consumers include VAT.

- **Free means free.** A household runs taldro on taldro.com or at home and never has to pay. It has no taldro AI.
  On its own server it may plug in its own model or GPU (the "generic model" path), which costs us nothing.
- **Home is the AI for a household.** A few euros per person who wants it. Members who do not use AI stay free in
  the same inventory.
- **Teams is the business plan, and small businesses are the first audience.** Workshops, small shops with a
  stockroom, labs, agencies with equipment. A business pays for Teams whether it self-hosts or not, and whether it
  uses our AI or its own model.
- **Enterprise is "contact us".**

One AI action is one photo autofill or one question to "ask taldro". Voice input and spoken answers run on the
device and cost nothing.

## The money rules for AI

1. **Every AI call is covered by a payment already received.** No AI on unpaid plans, apart from the taste.
2. **The allowance is a formula, not a guess:** at most 40 % of what a seat pays, divided by the measured cost of an
   action. Measured cost replaces the estimate below before any price is published.
3. **Paying yearly unlocks the whole year's allowance at once.** Cataloguing a household is a burst in the first
   weekend, and a yearly payment has already covered it. Monthly allowances roll over for three months.
4. **When the allowance is used up, AI pauses until the next period. Nothing else stops.**
5. **The taste:** every verified taldro.com account gets 25 AI actions, once, never refilled. A global daily cap on
   taste actions and a hard monthly spend limit on the provider workspace bound the worst case to a figure chosen
   in advance.

Estimate behind the working numbers (Claude Sonnet 5 at 2 $ per million input tokens and 10 $ per million output
tokens, list price on 2026-09-18): a photo autofill is about 2,500 input and 300 output tokens, a question about
3,000 and 200. Both come to **about one US cent**. 100 actions cost about 1 €, against 3 € received. The taste
costs at most about 0.25 € per signup.

Why yearly matters for Home: a merchant of record takes about 5 % plus 50 cents per charge and VAT takes another
sixth. Of a 3 € monthly charge about 1.90 € arrives; of a 30 € yearly charge about 23 €. Both billing periods are
offered; yearly is the default on the page.

## Switching

- **Between plans:** up at any time, effective immediately; down at the end of the paid period. Above a plan's
  item limit the inventory becomes read-only; export always works; nothing is deleted.
- **Between hosted and self-hosted:** the plan moves with you, because it belongs to your customer account and not
  to a server. The data moves by export and import. Export exists; **import is still to be built** (issue).

## Licence

**Parked by the owner on 2026-09-18: the code stays AGPL-3.0 for now.** The repository is private, so nothing
is lost by waiting.

- Under AGPL everything in this model holds for taldro.com and for the taldro AI key. One sentence does not:
  *a business that self-hosts with its own model pays.* AGPL cannot require that.
- **The candidate, if that sentence must hold:** Business Source License 1.1 with a grant for personal and other
  non-commercial use, every version becoming AGPL-3.0-or-later four years after its release. "Source-available
  today, open source after four years"; the words "open source" would not be used for the current version.
- The decision must be made **before the repository goes public**: from AGPL to BUSL is only possible while
  nothing has been distributed; from BUSL to AGPL is possible at any time, because contributions are assigned to
  the owner (`CONTRIBUTING.md`).
- Whatever the licence, the name is protected separately: the trademark, the store listings, the signed builds
  and the container images are the owner's; a fork renames itself.

## How it is enforced

- **The plan key.** A paid plan is a signed key issued to a customer account at taldro.com: plan, seats, item
  limit, licensee name, expiry. taldro.com attaches it to a hosted account by itself; a self-hoster sets it as
  `TALDRO_PLAN_KEY`. The server verifies the signature offline. No daily phone-home: the key simply expires and is
  renewed with each paid period, with a grace period.
- **taldro AI is the one real technical gate.** AI calls go to the taldro AI service with the key, and the service
  counts the allowance. It is the same key and the same counter on taldro.com and on a self-hosted server.
- **A Free self-hosted home needs no key at all.** No hurdle on the free path.
- **About shows the truth:** "Licensed to Acme GmbH, Teams, 8 seats" or "Free, for personal use".
- **Everything else is the terms of service and, once decided, the licence.** The source is readable, so a check
  can be patched out. The AI cannot be patched in.

## Selling

- **A merchant of record** (Paddle or similar) sells the plans: it handles EU VAT, invoices and reverse charge for
  a one-person company. The fee is the price of not running a tax department.
- **The first business customers are invoiced by hand** and get their key by mail. Self-serve checkout is built
  when that starts to hurt.
- **Order of work:** plan keys and AI metering come with the AI release, because the taste and the allowances need
  them. Item limits, the About line and the Teams extras follow. Checkout comes last.

## Options that were considered

| Option | Why not |
|---|---|
| Stay AGPL, sell only hosting and AI (Home Assistant) | a self-hosting business with its own model never pays; **the current state while the licence is parked** |
| Internal use free, enterprise features paid (n8n) | a small business never pays, and they are the first audience |
| PolyForm Noncommercial | same rule as ours, but no promise that the code ever becomes open source |
| Open core, paid features in closed code | two code bases, and "source available" would be half true |
| Price per item band, unlimited users | what the owner first wanted; per seat is what buyers compare and what AI cost follows |
| A cheaper self-hosted price | two price lists for one product; hosting costs us cents per customer |
| Free AI allowance every month | unfunded; replaced by the one-time taste |

## Open points, the owner's to decide

1. The **working** prices and limits in the table.
2. Whether a business that brings its own model gets a lower Teams price. The model says no: one price.
3. Whether prepaid top-ups exist for a household that runs out mid-year. They are close to per-photo pricing,
   which the plan excludes; the yearly allowance is meant to make them unnecessary.
4. The legal entity that sells the plans, and the trademark filing (issue #189).
