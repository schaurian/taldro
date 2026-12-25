# Reminders: warranty endings and maintenance

Status: building (2026-12-25). Owner: "Do it improve it with a bunch of subagents." taldro is open
source and self-hosted only; check-out/check-in and lending stay dropped.

## Why, and who presses it

- **Warranty.** taldro already stores `item_purchases.warranty_until` (#377). The receipt is in the
  drawer, the warranty ends in three weeks, the dishwasher has started to rattle: nobody presses
  anything, a message arrives 30 days before the end. Warranty tracking is in nearly every
  home-inventory app; the rival Kept ships reminders over ntfy, Telegram and mail.
- **Maintenance.** Homebox's second most wanted feature (37 reactions) is maintenance schedules.
  Who presses it: the person standing at the extractor hood with a new filter, who opens the item
  (or scans its tag) and taps **Done**. The next due date moves on by the interval.

## Model (migration `0030_reminders.sql`)

- `reminder_settings` -- one row per user, absent = everything off.
  `warranty` (bool), `warranty_days` (1..365, default 30), `maintenance` (bool), `email` (bool),
  `ntfy_server` + `ntfy_topic` (both or neither), `webhook_url`.
- `maintenance_tasks` -- per item: `title` (1..120), `every` (1..1000) + `unit`
  (`day|week|month|year`), `next_due` (date), `last_done` (date, null until the first Done).
  Belongs to `(item_id, inventory_id)` with `on delete cascade`, so purging an item purges its tasks.
- `reminder_sent` -- idempotency: `(user_id, kind, subject_id, due_on)` primary key, one row per
  reminder a user was sent. `reminder_digests (user_id, day)` -- one digest per user per UTC day.

Nothing is `NOT NULL` without a default on an existing table; the migration is additive.

## Due rules (pure, `reminders::due`)

- `advance(date, every, unit)`: add the interval; months and years clamp to the month's last day
  (Jan 31 + 1 month = Feb 28/29). **Done** sets `last_done = today` and `next_due = advance(today)`
  -- from the day it was done, not from the old due date, so a late filter change does not leave the
  next one overdue.
- A warranty is *due* for a user on `today` when `today <= warranty_until <= today + warranty_days`.
- A maintenance task is *due* when `next_due <= today`.
- A reminder already in `reminder_sent` for the same `(kind, subject, due_on)` is not sent again. A
  warranty date edited or a task marked done gives a new `due_on`, so a new reminder.

## Scoping

The digest for user U lists only rows from inventories U is a member of *at send time* (join on
`memberships`), non-trashed items only, and only to the channels U configured. Any role, viewers
included: they can already see the item. Leaving an inventory ends its reminders on the next run.

## The run (`reminders::sweep`)

- Its own loop beside the hourly housekeeping (`tasks::spawn_reminders`), every
  `TALDRO_REMINDER_INTERVAL` (default `1h`; e2e uses seconds). It does nothing before
  `TALDRO_REMINDER_HOUR` UTC (default `7`), so a digest is never a 01:00 push.
- One replica does the work: `pg_try_advisory_lock(REMINDER_LOCK_CLASS, 1)`; a replica that does
  not get it skips the run.
- Per user with anything due and no `reminder_digests` row for today: in one transaction insert the
  digest row (`on conflict do nothing`; a conflict means another run won) and the `reminder_sent`
  rows; commit; then send. If **every** configured channel failed, the claim is deleted again so the
  next run retries; if any channel delivered, it stands. That makes a restart or a second replica
  unable to send a digest twice (at-most-once per channel per day), at the cost that one channel
  failing while another succeeds is not retried.
- One message per user per day at most; it lists every due item, grouped by inventory.

## Channels

| channel | how | operator switch |
|---|---|---|
| email | the existing mailer (`[taldro] Reminders`), verified address only | needs SMTP; listed in `TALDRO_REMINDER_CHANNELS` |
| ntfy | `POST <server>` JSON `{topic, title, message, tags, click?}` | `ntfy` in `TALDRO_REMINDER_CHANNELS` |
| webhook | `POST <url>` JSON (shape below) | `webhook` in `TALDRO_REMINDER_CHANNELS` |

`TALDRO_REMINDER_CHANNELS` defaults to `email,ntfy,webhook`; `off` disables reminders (no loop, the
settings answer with no channel available). URLs: `http`/`https` only, no redirects followed,
10 s timeout, the response body is never read or returned. The test-send endpoint answers only
`delivered: true|false` per channel, limited to 5 a minute per user. A webhook or ntfy server may
be on the LAN (that is the self-hosted point), so private addresses are not refused; an operator
who does not want the server to make outbound requests on a user's behalf drops `ntfy` and
`webhook` from the list.

Webhook body:

```json
{"event":"taldro.reminders","day":"2026-12-25","test":false,
 "warranty":[{"inventory_id":"…","inventory":"Home","item_id":"…","item":"Dishwasher","warranty_until":"2027-01-10"}],
 "maintenance":[{"inventory_id":"…","inventory":"Home","item_id":"…","item":"Extractor hood","task_id":"…","title":"Replace filter","next_due":"2026-12-20"}]}
```

## API

- `GET /me/reminders` → settings + `available_channels`. `PUT /me/reminders` replaces them.
- `POST /me/reminders/test` → `{email?, ntfy?, webhook?: {delivered}}` for the configured channels.
- `GET|POST /inventories/{inv}/items/{id}/maintenance` (viewer reads, editor writes);
  `PATCH|DELETE …/maintenance/{task}`; `POST …/maintenance/{task}/done` (editor).

## Clients

- Web: Account → **Reminders** card (warranty toggle + days, maintenance toggle, channels, **Send a
  test**). Item detail → **Reminders** card: the warranty reminder status (when it will fire, or why
  not) and the maintenance tasks with add / edit / delete / **Done**.
- App (KMP): follow-up -- show due maintenance on item detail read-only, then **Done** from a
  scanned tag. Not in this PR (the generated app client and both platforms' screens are a lane of
  their own).

## Follow-ups (not built)

ntfy access tokens, Telegram, per-user time zone and send hour, a "due soon" list across
inventories, app support.
