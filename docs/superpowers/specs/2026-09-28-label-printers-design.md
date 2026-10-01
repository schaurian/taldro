# Label printers: a label comes out when you save

Design, 2026-09-28. Architectural: a new program (the print agent), a new credential kind, four new tables, a PDF
renderer in the API, and a switch and a settings page on both clients. It extends the printable labels of
`2026-09-16-labels-and-codes-design.md` (#144); the A4 sheet stays as it is.

## What it is for

You add an item on your phone and, a few seconds later, its label comes out of the label printer in the room — no
dialog, no PDF, no settings to touch per print. It works with any label printer CUPS can drive (Brother QL, Dymo,
Zebra, IPP Everywhere network printers), connected by USB to a Raspberry Pi or on the network, and it works the
same with the hosted taldro and a self-hosted one.

## Decisions (owner, 2026-09-28)

- **Trigger:** a **Print label** switch on the new-item form, shown **only when the inventory has a printer**.
- **Printers belong to the inventory.** Owners set them up; everyone who can add items prints on them.
- **Path:** a small **print agent** on the printer's network fetches jobs from taldro and hands them to CUPS. taldro
  never connects to a printer. Server-direct IPP printing (the server dialling a printer) is not built.
- **Any printer:** anything CUPS can drive; Dymo is one option among several.
- **CUPS stays on the host**, not in the agent's container.
- **No expiry:** a waiting job prints whenever its agent comes back; waiting jobs can be cancelled.
- **Content:** QR code, the item number, or both; the name optionally.
- **Orientation and size:** horizontal or vertical, small or large.
- **Nothing manual:** the label fits the loaded labels or tape by itself. Settings exist only as overrides.
- The owner's test printer is a **Brother QL-700 on USB on w0** (`04f9:2042`, `/dev/usb/lp1`).

## Non-goals

A label designer; printing from a browser without an agent; the server printing to a printer directly; per-person or
per-device printers; cloud print services; photographs on labels; printing more than one label per item per job.

## The pieces

```
 phone / web ──POST print──▶ taldro API ──renders PDF──▶ print_jobs
                                  ▲   │
               long-poll (HTTPS)  │   ▼ job (PDF + the media it was drawn for)
                             taldro-print (agent, on the printer's network)
                                  │ lp / IPP to localhost:631
                                  ▼
                                CUPS ──USB / LAN──▶ label printer
```

- **The API** owns printers, agents, pairing and jobs, and **draws every label** (a PDF at the exact media size).
  Changing the label design never needs an agent update.
- **The agent, `taldro-print`**, is one Rust binary in `print-agent/` (new top-level directory; its own crate, not a
  workspace member of `api/`). It pairs, reports printers and their loaded media, fetches jobs, hands them to CUPS,
  and reports the outcome. It knows nothing about layouts or items.
- **CUPS** is the printer abstraction. Setting a printer up in CUPS is the one manual step outside taldro, done once
  the normal way and documented per family in `docs/printing.md`.

## Setup and pairing

1. Inventory settings → **Printers** (owners only) → **Add printer** shows a **pairing code** (8 characters from an
   unambiguous alphabet — no 0/O/1/I/L —, single use, valid 10 minutes) and the command to run:
   `taldro-print pair <api url> <code>`.
2. The agent calls `POST /api/v1/agent/pair`; the API marks the code used and returns a **fresh agent credential**
   (shown once, stored hashed like API tokens) and the inventory's name. The agent writes it to its config file
   (`0600`).
3. The agent reports the CUPS queues it can print to (`PUT /api/v1/agent/printers`). They appear under the agent on
   the settings page with **Use this printer**; using one creates a printer with the queue's name (renameable).
4. The first printer of an inventory becomes its **default**. The default is the one the new-item switch prints on.
5. Each printer shows an online dot (the agent's last request within 90 s), the loaded media as last reported, and a
   **Test print** (a sample label: a QR code for the inventory's own page, the text "taldro test").

**Revocation:** removing a printer removes its waiting jobs; removing an agent's last printer, or **Remove agent**,
revokes the credential at once (the next request is `401`). Deleting the inventory deletes its agents, printers,
pairings and jobs (foreign keys, `on delete cascade`).

## Printing

- **The switch.** When the inventory has at least one printer, New item (web and Android) shows **Print label**,
  on by default, the last choice remembered per device. No printer: no switch, the form is unchanged.
- **After a save with it on** the client calls `POST …/items/{id}/print` (a second request; the save itself never
  depends on the printer). The API:
  1. gives the item a taldro QR tag if it has none (the existing `generate`, idempotent per item — an item that
     already has a generated tag reuses it; an NFC or product-barcode tag is not a label tag and does not count);
  2. renders the label for the default printer's **current media** (below) and the printer's content settings;
  3. inserts a `waiting` job and wakes that printer's agent.
- **The agent** takes the job within about a second, prints it through CUPS, and reports `printed` or `failed`
  with CUPS's reason (for example `media-empty`, `offline`).
- **What the person sees** after saving: *"Label sent to Werkstatt"*. If the job has not printed a minute later, the
  item shows *"Waiting for Werkstatt"*; a failed job shows *"Label not printed: <reason>"* with **Print again**.
- **Existing items:** the item menu's **Print label** and pick mode's **Print labels** gain **Send to <printer>**
  beside the A4 sheet. For that one print, "Send to" can change the content, **Show name** and **Large**.
- **Waiting jobs never expire.** The printer's settings list them with **Cancel** (and **Cancel all**). A job
  prints once; a second copy is always an explicit **Print again** (a new job).

## Automatic label fit

The label is drawn for what is loaded, with no setting required.

**What is loaded — the agent reports media per printer on every request**, from the first source that answers:

1. **The printer itself.**
   - **Brother QL** (USB): the raster command set's status request (`ESC i S`) returns a 32-byte status with the
     media width (mm), media type (continuous or die-cut) and, for die-cut, the length (mm). The agent reads it only
     while the queue is idle and only from the device node the CUPS queue's URI names; a busy device keeps the last
     reading. **Confirmed on the owner's QL-700 as the build's first step**, before anything relies on it.
   - **IPP Everywhere / driverless printers and CUPS drivers that expose it:** `media-ready` / `media-col-ready`
     from `Get-Printer-Attributes` on `localhost:631` (Dymo LabelWriter 550 series, Zebra, most network label
     printers).
2. **CUPS's configured default** (`media-default`, the queue's `PageSize`), for printers that cannot sense media
   (Dymo LabelWriter 450/4XL).
3. **Only if both fail**, the printer's settings ask once: a list of common stocks (Brother DK 62 mm continuous,
   DK 29 × 90, DK 12 mm; Dymo 11354 57 × 32, 99012 36 × 89, 99014 54 × 101; 12/19/24 mm tape) or width × length.

Every media report carries its **source** (`printer`, `cups`, `manual`), shown on the settings page.

**Drawing the label** (the API, `api/src/labels/`):

- **Content:** QR code and number (default); QR only; number only. **Show name**: on by default, dropped by itself
  when it cannot be set at a readable size. With item numbering off, "number" means the name.
- **Orientation:** automatic from the label's shape — horizontal (QR left, text right) for labels at least 1.6 times
  as long as high, vertical (QR on top) otherwise. Narrow tape (≤ 24 mm) is always horizontal.
- **Die-cut labels:** fixed size; the QR code and text scale to fill it.
- **Continuous rolls and tape:** the API chooses the length. Default: the QR code at `min(printable width, 24 mm)`,
  horizontal, the length the content needs. **Large:** the QR code at the full printable width.
- **The QR code** encodes the same link as the A4 labels (`<TALDRO_PUBLIC_UI_URL>/t/<tag>`), so every label ever
  printed scans the same way. It is never drawn smaller than **12 mm** with a quiet zone of four modules; a label
  that cannot hold it (content with QR on stock too small) is refused before printing, with the reason on the
  settings page, and never printed unreadable.
- **Text:** DejaVu Sans (already the brand's geometry), shrunk to a floor of 2.5 mm cap height, then shortened with
  "…". A word too wide for its line breaks after a hyphen first (the hyphen ends the first line, so
  "Akku-Bohrschrauber" is "Akku-" / "Bohrschrauber"), and between letters only where a part is still too wide.
  Umlauts and all Latin, Greek and Cyrillic letters render; other scripts fall back to the number.
- **The printable area:** nothing is drawn where the printer cannot print. The agent reports the margins CUPS knows
  for the queue (IPP `media-*-margin`) with the media; without them the API assumes a conservative default for the
  width. **Number only** is a centred number, along a narrow roll when that makes it larger.
- **The PDF** is one page at the exact media size in millimetres (continuous: the chosen length, a whole tenth of a
  millimetre, which is the size the agent names to CUPS), no margins beyond the printer's own. CUPS is told the size (`-o media=Custom.<w>x<h>mm` or the queue's named size).

**A roll swapped mid-way:** a job carries the media it was drawn for. If the agent's current reading differs, it
reports `media_changed` instead of printing; the API redraws the job for the new media and hands it out again.

## Security and limits

- **Pairing codes:** created by inventory owners only; single use; 10 minutes; stored hashed; **5 wrong attempts per
  source address per 10 minutes**, then `429` (an IPv6 address counts by its /64). A used or expired code is the
  same `400` as a wrong one.
- **The agent credential** (`tpa_` + 32 random bytes, base32): hashed at rest; bound to one agent row, which is bound
  to one inventory. Its extractor accepts it **only** on `/api/v1/agent/*`; a user's session or API token is never
  accepted there, and an agent credential is never accepted anywhere else.
- **What an agent can do:** report its queues and their media, take its own printers' jobs, report outcomes. It
  cannot read items, photographs, members or any other inventory. A job gives it only the rendered PDF and its media.
- **What leaves the server:** the PDF (QR link, number, name). It is deleted when the job is `printed` or
  `cancelled`; the job row (state, times, reason, who asked) is kept for the settings page and deleted after 30 days.
- **Who prints:** members who can create items (editors and owners); viewers get `403`.
- **Ceiling:** at most **500 waiting jobs per inventory**; the next is `409 print_queue_full`.
- **The connection:** outgoing HTTPS from the agent (it refuses a plain `http://` API that is not on its own
  machine unless paired with `--insecure`); `GET /api/v1/agent/jobs/next` is held open up to 25 s and
  answered the moment a job arrives (`204` on timeout). No inbound port, no WebSocket. The route's deadline in
  `deadline_for` covers the hold (30 s + the default).
- **Cost:** printing is free on every plan and counts against nothing.
- **Adversary pass before release:** isolation between inventories and agents, the credential's reach, pairing
  brute force and replay, a revoked agent, job-state races (two agents, cancel vs print, media change), PDF content
  (only label fields), the ceiling.

## API

All paths are under `/api/v1`.

User routes (session or API token, the existing role extractors):

| Method and path | Role | Answer |
|---|---|---|
| `POST /inventories/{inv}/printers/pairings` | owner | `201 { code, expires_at }` |
| `GET /inventories/{inv}/printers` | member | `200 { printers: [...], agents: [...] }` — agents with their reported queues |
| `POST /inventories/{inv}/printers` | owner | `201` printer, from `{ agent_id, queue }` |
| `PATCH /inventories/{inv}/printers/{id}` | owner | name, `is_default`, content, `show_name`, manual media |
| `DELETE /inventories/{inv}/printers/{id}` | owner | `204`; revokes the agent when it was its last printer |
| `DELETE /inventories/{inv}/printer-agents/{id}` | owner | `204`, revokes |
| `POST /inventories/{inv}/printers/{id}/test` | owner | `202` job |
| `GET /inventories/{inv}/printers/{id}/jobs` | member | waiting and recent jobs |
| `DELETE /inventories/{inv}/print-jobs/{job}` | editor | `204`, waiting jobs only (`409` otherwise); an owner also cancels a `sent` job without a result for 90 s |
| `POST /inventories/{inv}/items/{id}/print` | editor | `202 { job }`; body `{ printer_id?, content?, show_name?, large? }` |
| `GET /inventories/{inv}/print-jobs/{job}` | member | the job's state, for the client's note |

`GET /server` is unchanged: printers are per inventory, and the client learns of them from `GET …/printers`.

Agent routes (agent credential only):

| Method and path | Answer |
|---|---|
| `POST /agent/pair` `{ code, agent_name, version }` (no credential) | `201 { agent_id, credential, inventory_name }` |
| `PUT /agent/printers` `{ queues: [{ queue, make_model, media, media_source }] }` | `204` |
| `GET /agent/jobs/next?wait=25` | `200 { job_id, queue, media, pdf_base64 }` or `204` |
| `POST /agent/jobs/{id}/result` `{ state: printed | failed | media_changed, reason?, media? }` | `204` |

Errors use the existing `ErrorBody`; new reasons: `print_queue_full`, `no_printer`, `label_too_small`,
`pairing_invalid`.

The agent's reports are never refused for what a printer says (adversary pass, 2026-09-29): in `PUT /agent/printers`
a queue whose media is outside what a label printer takes (6 to 120 mm wide; an office printer's A4) is stored
without media, so its printer asks which labels are loaded, and the rest of the report stands. In a result, a
`failed` reason that is not 1 to 100 characters of a-z, 0-9, `-`, `_` is stored as `unknown`, and `media_changed`
with such media (or none) fails the job with reason `media_unknown`. The agent itself lowercases a CUPS reason and
turns every other character into `-`, and fails a job naming a queue its CUPS does not have with `unknown-queue`.

## Data

The next free migration number, **additive** (the previous release must still read and write during the rolling
deploy — no constraint an old insert cannot satisfy):

- `print_pairings(id, inventory_id → inventories cascade, code_hash, created_by → users set null, expires_at, used_at)`
- `print_agents(id, inventory_id → cascade, name, credential_hash unique, version, created_at, last_seen_at, revoked_at)`
- `printers(id, inventory_id → cascade, agent_id → print_agents cascade, queue, name, is_default, content, show_name,
  media_width_mm, media_length_mm (null = continuous), media_kind, media_source, manual_media jsonb, created_at)`;
  one default per inventory (partial unique index).
- `print_jobs(id, inventory_id → cascade, printer_id → printers cascade, item_id → items cascade, created_by → users
  set null, state, options jsonb, media jsonb, pdf bytea null, reason, created_at, sent_at, finished_at)`;
  index on `(printer_id, state, created_at)`.

Metrics: `taldro_print_jobs_total{state}`, `taldro_print_agents_online` (gauge). No content in labels.

## The agent

- **Distribution:** release assets `taldro-print-<version>-{x86_64,aarch64}-linux` (static, musl) and the image
  `ghcr.io/schaurian/taldro-print:v<version>`, built by the release workflow with the same version as the server. The
  image runs with host networking (CUPS on `localhost:631`) and, for Brother QL media sensing, the printer's device
  node (`--device /dev/usb/lp0`). The documented default is the binary with a systemd unit; Docker is the
  alternative.
- **Config:** `/etc/taldro-print/config.toml` (or `$XDG_CONFIG_HOME`): API URL, agent id, credential. `taldro-print
  pair`, `taldro-print run`, `taldro-print status`.
- **Printing:** `lp -d <queue> -o media=… <pdf>`; the outcome from CUPS's job state (IPP `Get-Job-Attributes`):
  completed → `printed`; aborted, cancelled or stopped with a `printer-state-reasons` entry → `failed` with that
  reason. A job CUPS still holds when the agent restarts is looked up again, never printed twice.
- **Backoff:** on network errors, exponential up to 60 s; the long-poll resumes by itself.

## Clients

- **Copy:** one wording table on the web (`ui/web/src/routes/printers/printCopy.ts`), mapped by Android, like
  `placeCopy.ts`.
- **Web:** the Printers page (pairing code and command, agents and their queues, **Use this printer**, default,
  content and **Show name**, the media and its source, the manual choice when needed, **Test print**, waiting jobs
  with Cancel); the New item switch; **Send to** in the item menu and pick mode; the job notes.
- **Android:** the switch, **Send to**, the notes. The Printers page stays web-only (setup happens at a computer next
  to the Pi); the app links to it. iOS gets the same shared code.

## Testing

- **Renderer:** for each stock in the manual list and both orientations: the PDF's page size equals the media; the
  QR code, rasterised and decoded with zxing, equals the link; its size is at least 12 mm; text never overflows its
  box; stock too small for the content is `label_too_small`.
- **API:** pairing (owner only, single use, expiry, the attempt limit), the credential's reach (agent routes only;
  user credentials refused there), isolation (an agent of A never sees B's jobs; must-run), the ceiling, cancel vs
  print, `media_changed` redraw, revocation, cascade on inventory delete, the print route's roles.
- **Agent:** against a **fake CUPS printer** (`cups-pdf` or a stub backend in a CUPS container in CI): a job arrives
  as a file and reports `printed`; a failing backend reports `failed` with its reason; an agent that was offline
  drains its waiting jobs; a restart does not print twice. The Brother status parser against recorded 32-byte replies.
- **Real printer, once, on w0:** the agent on w0 pairs with staging, the QL-700 is set up in CUPS
  (`printer-driver-ptouch`), New item with the switch prints a label. If w0's webcam (LifeCam HD-3000) faces the
  output, the test photographs the label and decodes its QR code back to the item's link.
- **Clients:** the switch's visibility, the notes, **Send to**, the copy table and its mapping; the e2e flows that
  create items (`04`, `13`) run once with a fake printer present.
- Must-run mutations are named per PR in the plan: isolation, the credential's reach, pairing single use, the
  ceiling, and printing once.

## Rollout

Six PRs, contract first: (1) contract — DTOs, routes answering `501`, both clients' generated code; (2) API — tables,
pairing, credential, jobs, long-poll, renderer; (3) the agent, its CI and its release artifacts; (4) web; (5)
Android; (6) `docs/printing.md` (CUPS per family: Brother QL including the QL-700's **Editor Lite** switch, Dymo 450
and 550, Zebra, IPP Everywhere) and the real print on w0. An adversary pass, then **0.18.0**.
