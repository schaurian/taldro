# Label printers — a label comes out when you save — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Issue #420. An inventory owner pairs a small program, `taldro-print`, running next to a label printer; the printer appears on the inventory's Printers page; from then on a **Print label** switch on New item (web and Android) makes a label come out of that printer a few seconds after the save, drawn by the API for exactly the roll or die-cut labels that are loaded, through CUPS, with no dialog. Existing items get **Send to <printer>** beside the A4 sheet. Waiting jobs never expire and can be cancelled; a job prints once.

**Architecture:** API — `api/src/labels/` draws a label: `fit.rs` chooses orientation, QR size and text sizes for a `Media` (normative constants in Decided question 9), `font.rs` measures and outlines embedded DejaVu Sans 2.37 with `ttf-parser`, `pdf.rs` writes one uncompressed PDF page at the exact media size with `pdf-writer` (text as glyph outlines, the QR code from `qrcode` as filled rectangles). `api/src/printing/` owns pairings, agents, printers and jobs: `dto.rs` (the wire), `agent_auth.rs` (the `Agent` extractor, `tpa_` credentials, accepted on `/api/v1/agent/*` only), `pairing.rs`, `printers.rs`, `jobs.rs`, `agent.rs` (the four agent routes), `wake.rs` (an in-process notifier per agent plus a two-second re-check, Decided question 4), `sweep.rs` (30-day clean-up). Migration `0016_label_printers.sql` adds four tables and nothing else. Agent — `print-agent/`, its own crate `taldro-print`: `config.rs` (0600 TOML), `api.rs` (reqwest, rustls, never follows a redirect), `ipp.rs` (a minimal IPP/1.1 codec), `cups.rs` (queues, media, Print-Job, job state, cancel, all over IPP to `localhost:631`), `brother.rs` (the QL `ESC i S` 32-byte status), `sysfs.rs` (CUPS `usb://` URI to `/dev/usb/lpN`), `media.rs`, `run.rs` (long-poll loop, heartbeat, media check, print-once via the CUPS job name `taldro-<job id>`). Web — `ui/web/src/routes/printers/printCopy.ts` is THE wording table; `usePrinters.ts`, `PrintersPage.tsx`, `PrintSwitch.tsx`, `printNotes.ts` (in-memory notes), `SendToPanel.tsx` on the Labels page. Android — `PrintCopy` maps the web table one to one; `PrinterRepository`, `PrintPreference`, `AutoPrint` (switch state, the print after a create, the notes), a `PrintLabelSwitch` composable in the three create forms, **Send to** on `LabelsScreen`, the note on `ItemScreen`.

**Tech Stack:** API — Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`), `cargo-nextest`; new: `pdf-writer` 0.13, `ttf-parser` 0.25, `qrcode` 0.14 (no default features); dev: `rqrr` 0.9. Agent — Rust 2024, tokio, reqwest 0.12 (rustls, webpki roots), clap 4, serde + `toml` 0.8, tracing; dev: axum 0.8, tempfile 3; release via `cargo-zigbuild` for `x86_64-unknown-linux-musl` and `aarch64-unknown-linux-musl`. Web — TypeScript 5.9 strict, React 19.2, `@mantine/core` 8.3.18, TanStack Query/Router, Vitest 3.2.4 + Testing Library + MSW 2.12.4. Android — Kotlin Multiplatform, Compose Multiplatform, the generated ktor client, `:shared:testDebugUnitTest`, Maestro 1.41. Helm 3. CUPS 2.4 (Debian trixie) with `printer-driver-ptouch` on w0.

**Spec:** `docs/superpowers/specs/2026-09-28-label-printers-design.md` (merged 7037edb3, agreed by the owner 2026-09-28) — every section. It extends `docs/superpowers/specs/2026-09-16-labels-and-codes-design.md` (the A4 sheet and `tags/generate`, unchanged). Lane rules: `CLAUDE.md` *How lanes work*. Format: `docs/superpowers/plans/2026-09-28-ai-gateway-client.md`.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Contract first.** **PR P1** is the contract and nothing else: the DTOs, every route of the spec's two tables (plus the one route Decided question 16 adds) with its role or credential check and then `501 not_implemented`, the new error reasons, the `agent` security scheme, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`), `ui/web/src/api/schema.d.ts`. **PR P2** (API), **PR P3** (agent), **PR P4** (web) and **PR P5** (Android) start from P1 on `main`; the client lanes build against fakes (MSW handlers, `FakeTaldroServer.respond`), the agent lane against its own in-test fake API. No client task regenerates or hand-edits a generated file. On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client, take `main`'s version and rerun the generator.
- **The migration is additive** (CLAUDE.md *Deploy*: "the previous release's binary can still read and write during the rolling deploy: no new `NOT NULL` or `CHECK` that its inserts cannot satisfy"). `0016_label_printers.sql` creates four NEW tables and touches no existing one, so the previous binary never writes a row that a new constraint judges. **The number is the next free one when the P2 lane starts**: at planning time `0015_ai_usage_spender.sql` is the highest on `main` and `fix/api-home-seat-monthly-window` (the seat-window work) carries no migration, so it is `0016`; Task 5 Step 1 checks `ls api/migrations` on `origin/main` first and renames the file (and every mention in this plan's tasks it executes) to the next free number if `0016` was taken meanwhile.
- **One wording table, and it is the web's.** Every user-visible sentence of this feature is in `ui/web/src/routes/printers/printCopy.ts` (Task 22 writes it; Decided question 32 holds the exact strings). Android's `PrintCopy` (`app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`) copies each one verbatim, and `PrintCopyMappingTest` pins every literal character for character, as `PlaceCopyMappingTest` does for `placeCopy.ts`. Android writes no wording of its own. The two server-drawn strings on a label (`taldro test`, the `…`) are not client copy.
- **Nothing heavy runs on the workstation.** Every cargo, npm, Gradle, helm, docker, emulator and script gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`. Read the `w0-build: <ref> = <sha>` line — it must be the commit you pushed — and the `EXIT=` line. **Never pipe a gate into `tail`, `head`, `grep` or `jq`.** Formatting is `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api): format`, `style(print-agent): format`, `style(ui): prettier` or `style(app): ktlint format`. Only `git`, `gh`, `scp`, `ssh` (for the w0 hardware tasks 15 and 33 only), `base64` and editors run locally. A queued `w0-build` is waited for in the **foreground**, in bounded chunks; never background a gate.
- **Three w0 gotchas.** (1) `$…` inside a gate is evaluated on the build host; anything longer than two lines goes into a committed script. (2) An interrupted `w0-build` leaves its transient unit: `ssh w0 'systemctl list-units "taldro-build-*" --no-legend'`, then `ssh w0 'sudo systemctl stop <unit>'`. (3) `_sqlx_test_` databases collide between lanes: **every API command in this plan uses this plan's own database**, created once per lane:

  ```bash
  w0-build <branch> 'createdb -h localhost -U taldro taldro_printing 2>/dev/null; echo "EXIT=$?"'
  # every cargo command that touches the database:
  w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_jobs; echo "EXIT=$?"'
  ```
- **w0 is also the hardware.** The owner's Brother QL-700 is on w0 (`<build-host>`, USB `04f9:2042`, `/dev/usb/lp1`), and so is CUPS. Only Task 15 (read the status, never print) and Task 33 (set up the queue, print) touch them, over `ssh w0`. Every change on w0 is reversible and its undo command is written next to it; Task 33 lists what it leaves behind. No other task installs anything on w0 or talks to its CUPS: the agent's CUPS tests run in their own container (Decided question 20).
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` lists only the paths that PR's tasks name. **Merge gate:** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and the assertion it breaks; every **MUST-RUN** one says why nothing else keeps that assertion true. Per PR the lane RUNS the must-run ones — batched into ONE committed script and ONE `w0-build` call — and lists the rest in the PR body as "not run". A substitution whose anchor no longer matches is a failure of the batch (`swap` exits non-zero), never a silent pass.

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MC1** | The print route checks the role before it answers anything | 2 | P1 | `m: Member<Viewer>` in `print_item` | `printing_contract::a_viewer_cannot_print_and_an_editor_reaches_the_stub` |
  | **MC2** | Agent routes refuse every credential until pairing exists | 2 | P1 | `return Ok(Agent { id: Uuid::nil(), inventory_id: Uuid::nil() });` as the first line of `Agent::from_request_parts` | `printing_contract::agent_routes_refuse_every_credential_until_pairing_ships` |
  | MC3 | Only an owner sets printers up | 2 | P1 | `_m: Member<Editor>` in `create_pairing` | `printing_contract::only_an_owner_sets_up_printers` |
  | MC4 | The printing refusals are 409s and a 400 with reasons | 1 | P1 | `PrintQueueFull => StatusCode::BAD_REQUEST` in `AppError::status` | `error::printing_tests::printing_refusals_carry_their_reasons` |
  | **MP1** | An agent takes only its own printers' jobs | 12 | P2 | `where p.agent_id = $1` → `where $1::uuid is not null` in `jobs::take` | `printing_jobs::an_agent_never_sees_another_inventorys_jobs` |
  | **MP2** | A revoked credential is refused at once | 9 | P2 | drop `and revoked_at is null` from the `Agent` extractor's update | `printing_printers::removing_the_last_printer_revokes_its_agent_at_once` |
  | **MP3** | A pairing code pairs once | 9 | P2 | drop `and used_at is null` from `pairing::claim` | `printing_pairing::a_pairing_code_pairs_once` |
  | **MP4** | Five wrong codes per address per ten minutes | 9 | P2 | `state.pairing_limiter.refund(&ip.0);` moved above the `match` so every attempt is refunded | `printing_pairing::the_sixth_wrong_code_from_one_address_is_429` |
  | **MP5** | At most 500 waiting jobs per inventory | 11 | P2 | `if waiting >= MAX_WAITING` → `if waiting < 0` in `jobs::check_ceiling` | `printing_jobs::the_501st_waiting_job_is_print_queue_full` |
  | **MP6** | A job an agent is working on is not handed out again | 12 | P2 | `interval '90 seconds'` → `interval '0 seconds'` in `jobs::take` | `printing_jobs::a_sent_job_is_not_handed_out_again_while_its_agent_works_on_it` |
  | MP7 | A code expires after ten minutes | 9 | P2 | drop `and expires_at > now()` from `pairing::claim` | `printing_pairing::an_expired_or_wrong_code_is_the_same_400` |
  | MP8 | A new job wakes the waiting agent | 12 | P2 | drop `state.print_wake.notify(printer.agent_id);` in `jobs::enqueue` | `printing_jobs::a_waiting_agent_is_woken_by_a_new_job` |
  | MP9 | An agent reports only its own jobs | 12 | P2 | `and p.agent_id = $2` → `and $2::uuid is not null` in `jobs::finish` | `printing_jobs::an_agent_cannot_report_another_agents_job` |
  | MP10 | Only a waiting job can be cancelled | 12 | P2 | drop `and state = 'waiting'` from `jobs::cancel` | `printing_jobs::a_sent_job_cannot_be_cancelled` |
  | MP11 | A swapped roll redraws the job | 12 | P2 | `labels::render(&media,` → `labels::render(&old.media,` in `jobs::redraw` | `printing_jobs::a_swapped_roll_redraws_the_job_for_the_new_media` |
  | MP12 | A finished job keeps no label | 12 | P2 | drop `pdf = null,` from `jobs::finish` | `printing_jobs::a_printed_job_keeps_no_label` |
  | MP13 | Removing the last printer revokes its agent | 10 | P2 | drop the `revoke_if_idle` call in `printers::delete_printer` | `printing_printers::removing_the_last_printer_revokes_its_agent_at_once` |
  | MP14 | A printer is made only from this inventory's agent | 10 | P2 | drop `and inventory_id = $2` in `printers::use_printer` | `printing_printers::a_printer_is_made_only_from_this_inventorys_agent` |
  | MP15 | The QR code is never under 12 mm | 7 | P2 | `QR_MIN_SYMBOL_MM: f32 = 12.0` → `6.0` | `labels::fit::tests::twelve_millimetre_stock_cannot_carry_a_qr_code` |
  | MP16 | Orientation follows the label's shape | 7 | P2 | `HORIZONTAL_RATIO: f32 = 1.6` → `3.5` | `labels::fit::tests::orientation_follows_the_shape` |
  | MP17 | Text is shortened, never overflows | 7 | P2 | `force_ellipsis` returns its input unchanged | `labels::fit::tests::a_long_name_is_shortened_with_an_ellipsis_and_stays_in_its_box` |
  | MP18 | The page is the media | 8 | P2 | `Rect::new(0.0, 0.0, l.page_h * PT, l.page_w * PT)` | `labels::pdf::tests::the_page_is_the_media` |
  | MP19 | Every stock's QR decodes to its link | 8 | P2 | `if !q.dark[..] { continue }` → `if q.dark[..] { continue }` | `labels::pdf::tests::every_stock_decodes_to_its_link` |
  | MP20 | Other scripts fall back to the number | 6 | P2 | `script_ok` returns `true` | `labels::font::tests::other_scripts_fall_back_to_the_number` |
  | MP21 | The long-poll outlives the request timeout | 12 | P2 | drop the `NEXT_JOB_PATH` arm of `deadline_for` | `deadline_tests::the_long_poll_outlives_the_request_timeout` |
  | MP22 | The label PDF carries no metadata | 8 | P2 | none needed — structural (`pdf-writer` writes no `/Info` unless asked); the test is a regression net | `labels::pdf::tests::the_pdf_carries_nothing_but_the_page` |
  | **MT1** | A restarted agent never prints a job twice | 19 | P3 | `if let Some(existing) = cups.find_job(..)` → `if let Some(existing) = None::<i32>` in `run::handle` | `cups_run::a_restart_does_not_print_a_job_twice` |
  | **MT2** | A swapped roll is reported, not printed | 19 | P3 | `&& !current.same_as(&job.media)` → `&& false` in `run::handle` | `run_loop::a_roll_swapped_mid_way_reports_media_changed_and_prints_nothing` |
  | **MT3** | The credential file is 0600 | 16 | P3 | `.mode(0o600)` → `.mode(0o644)` in `Config::save` | `config::tests::the_credential_file_is_readable_by_its_owner_only` |
  | **MT4** | The credential never follows a redirect | 19 | P3 | `redirect(Policy::none())` → `redirect(Policy::limited(10))` in `Api::new` | `run_loop::the_credential_never_follows_a_redirect` |
  | MT5 | The QL status reads width, kind and length | 17 | P3 | swap `raw[10]` and `raw[17]` in `brother::parse` | `brother::tests::the_recorded_ql700_status_reads_as_its_roll` |
  | MT6 | The device node is the one the URI's serial names | 17 | P3 | `serial_matches` returns `true` | `sysfs::tests::the_node_is_the_one_whose_serial_the_uri_names` |
  | MT7 | A multi-valued IPP attribute keeps every value | 18 | P3 | `name_len == 0` arm starts a new attribute | `ipp::tests::a_multi_valued_attribute_keeps_every_value` |
  | MT8 | A CUPS reason loses its severity suffix | 18 | P3 | `normalize_reason` returns its input | `cups::tests::a_reason_loses_its_severity_suffix` |
  | MT9 | A failing backend reports `failed` with its reason | 19 | P3 | `Outcome::Failed(r)` → `Outcome::Printed` in `cups::judge` | `cups_run::a_failing_backend_reports_failed_with_its_reason` |
  | MT10 | A PWG keyword names its size | 18 | P3 | drop the `in` unit branch of `media::from_keyword` | `media::tests::a_pwg_keyword_names_its_size` |
  | MT11 | A revoked agent stops | 19 | P3 | `Err(ApiError::Unauthorized) => continue` in `run::run` | `run_loop::a_revoked_agent_stops_and_says_so` |
  | MT12 | Backoff doubles up to a minute | 19 | P3 | `.min(MAX_BACKOFF)` dropped in `Backoff::next` | `run::tests::backoff_doubles_to_a_minute` |
  | **MW1** | Web: no printer, no switch | 25 | P4 | `printers.length > 0` → `true` in `PrintSwitch` | `NewPage.print.test.tsx`: `shows no switch when the inventory has no printer` |
  | **MW2** | Web: the switch off sends no print | 25 | P4 | `if (printOn)` → `if (true)` in `NewPage`'s `onSuccess` | `NewPage.print.test.tsx`: `prints nothing when the switch is off` |
  | **MW3** | Web: only owners see the pairing controls | 24 | P4 | `caps.admin` → `caps.write` in `PrintersPage` | `PrintersPage.test.tsx`: `an editor sees the printers but cannot add one` |
  | MW4 | Web: the table's words | 22 | P4 | change one word of `PRINT_SWITCH` | `printCopy.test.ts`: `says exactly what the spec says` |
  | MW5 | Web: a job still waiting after a minute says so | 25 | P4 | `WAITING_AFTER_MS = 60_000` → `Infinity` | `printNotes.test.ts`: `says Waiting for after a minute` |
  | MW6 | Web: Print again is a new job | 25 | P4 | `onPrintAgain` calls nothing | `DetailPage.print.test.tsx`: `Print again sends a new job` |
  | MW7 | Web: Send to carries the overrides | 26 | P4 | drop `show_name: showName` from the body | `SendToPanel.test.tsx`: `sends the one-off choices` |
  | MW8 | Web: the switch remembers this browser's choice | 25 | P4 | `writePrintOnSave` does not write | `printPrefs.test.ts`: `remembers off across mounts` |
  | **MA1** | Android: no printer, no switch | 29 | P5 | `showSwitch … = printerName != null` → `= true` in `AutoPrintState` | `AutoPrintTest.no_printer_no_switch` |
  | **MA2** | Android: the switch off sends no print | 29 | P5 | `if (!state.value.on) return` dropped in `AutoPrint.afterCreate` | `AutoPrintTest.switch_off_sends_nothing` |
  | **MA3** | Android: the note after a save | 29 | P5 | `notes.update { … }` dropped in `AutoPrint.afterCreate` | `AutoPrintTest.a_save_with_the_switch_on_says_label_sent` |
  | **MA4** | Android says exactly what the web says | 28 | P5 | change one word of `PrintCopy.SWITCH` | `PrintCopyMappingTest.every_word_of_printing_is_the_web_s_word` |
  | **MA5** | Android remembers the choice per device | 29 | P5 | `preference.write(on)` dropped in `AutoPrint.setOn` | `AutoPrintTest.the_choice_survives_a_new_graph` |
  | MA6 | Android: Send to carries the overrides | 30 | P5 | `showName = st.sendShowName` dropped in `LabelsViewModel.sendTo` | `LabelsSendToTest.send_to_carries_the_one_off_choices` |
  | MA7 | Android: a failed job offers Print again | 30 | P5 | `PrintNote.Failed` rendered without the button | `ItemPrintNoteTest.a_failed_job_offers_print_again` |

  **Must-run per PR:** P1 — MC1, MC2 (the two boundaries a stub could get wrong). P2 — MP1, MP2, MP3, MP4, MP5, MP6 (six, one over the usual five: isolation, a revoked credential, pairing single use, the attempt limit, the ceiling and printing once — the six the spec names). P3 — MT1, MT2, MT3, MT4 (printing once, media, the credential at rest and in flight). P4 — MW1, MW2, MW3. P5 — MA1, MA2, MA3, MA4, MA5 (generous: the app has no mutation net). P6 — none (documentation and a hardware check).
- **The emulator runs once per PR**, at the end, for the flows the PR can affect, through `w0-build`. **PR P5** → flows `04` and `13`, once with a fake printer present (`app/e2e/run.sh --flows 04,13 --fake-printer`) and once without (`--flows 04,13`). P1 changes `app/` only in generated code and runs no flow; P2, P3 and P4 change nothing under `app/`.
- **Builders dispatch no subagents.** Lanes count against the cap of **three build lanes at once** (see the order below).
- **An adversary pass is REQUIRED before 0.18.0** (a new credential kind, a new program on customers' networks, and cross-inventory isolation — the standing rule since the reset × email-change takeover). Task 34 hands the coordinator its scope. It blocks the release, not the merges: nothing in P2–P5 is reachable before an owner pairs an agent.
- **Printing is free.** No route of this plan passes through `ai::ledger`, `plan::charge` or the AI limiters; the only plan rule that applies is the item-limit guard, and Decided question 25 classes every new route in `plan::guard::ROUTES`.

---

## PRs, lanes and the order they merge

```
   ┌────────────────────────────────────┐
   │ PR P1  contract                    │  1 lane   feat/printers-contract
   │ Tasks 1–3                          │  DTOs, 16 routes → 501 after role/credential,
   └──────┬─────────────────────────────┘  errors, openapi, both clients, web schema
          │ merged
    ┌─────┴───────────────┬───────────────────────┐
    ▼                     ▼                       ▼
┌──────────────────┐ ┌──────────────────┐ ┌──────────────────┐   3 lanes (the cap)
│ PR P2  API       │ │ PR P3  agent     │ │ PR P4  web       │
│ Tasks 4–14       │ │ Tasks 15–21      │ │ Tasks 22–27      │
│ tables, renderer,│ │ QL-700 spike on  │ │ THE copy table,  │
│ pairing, jobs,   │ │ w0 FIRST, crate, │ │ Printers page,   │
│ long-poll, chart │ │ CUPS test image, │ │ switch, notes,   │
│                  │ │ CI job, release  │ │ Send to          │
└────────┬─────────┘ └────────┬─────────┘ └────────┬─────────┘
         │                    │                    │
         │   the first of the three to merge frees the slot for ▼
         │                                  ┌──────────────────┐
         │                                  │ PR P5  Android   │
         │                                  │ Tasks 28–31      │
         │                                  │ emulator 04 + 13 │
         │                                  │ needs P2 on      │
         │                                  │ staging (Task 31)│
         │                                  └────────┬─────────┘
         └──────────────┬───────────────────────────┘
                        ▼
   ┌────────────────────────────────────┐
   │ PR P6  docs/printing.md + the real │  1 lane, after P2, P3 and P4
   │ print on w0 — Tasks 32–33          │
   └──────┬─────────────────────────────┘
          ▼
   ┌────────────────────────────────────┐
   │ Task 34  whole gate on main,       │  coordinator's session, no PR
   │ adversary scope, issue, checklist  │
   └────────────────────────────────────┘
```

| PR | Branch | Needs merged first | Must-run | Emulator |
|---|---|---|---|---|
| P1 | `feat/printers-contract` | — | MC1, MC2 | — |
| P2 | `feat/printers-api` | P1 | MP1–MP6 | — |
| P3 | `feat/print-agent` | P1 (reads its DTO shapes; builds against its own fake) | MT1–MT4 | — |
| P4 | `feat/ui-printers` | P1 | MW1–MW3 | — |
| P5 | `feat/app-printers` | P1 to start; **P2 deployed to staging** before its Task 31 emulator run | MA1–MA5 | 04, 13 (with and without `--fake-printer`) |
| P6 | `docs/printing` | P2, P3, P4 (P5 optional) | — | — |

**Order within the cap of three.** After P1: start P2, P3, P4 together. P5 takes the first slot that frees. If P3 finishes first, P5 still waits for P2 on staging only at Task 31, so it can start and run Tasks 28–30 at once. P6 starts when P2, P3 and P4 are merged; it needs no slot of its own beyond the one P5 does not hold (it is mostly documentation and w0 work).

**Task count:** 34 — Tasks 1–3 (P1), 4–14 (P2), 15–21 (P3), 22–27 (P4), 28–31 (P5), 32–33 (P6), 34 (after all six).

---

## File structure

**Created**

- `api/migrations/0016_label_printers.sql` — four tables (5).
- `api/assets/fonts/DejaVuSans.ttf`, `api/assets/fonts/LICENSE-DejaVu.txt`, `api/assets/fonts/SHA256SUMS` (6).
- `api/src/labels/mod.rs` — `LabelText`, `Options`, `Rendered`, `render` (6–8); `api/src/labels/font.rs` — `DEJAVU`, `face`, `cap_ratio`, `ascent_ratio`, `descent_ratio`, `width_em`, `settable`, `outline`, `Path`, `Seg` (6); `api/src/labels/fit.rs` — the constants, `TooSmall`, `Qr`, `Line`, `Area`, `Layout`, `layout`, `fit_text`, `wrap`, `ellipsize`, `force_ellipsis` (7); `api/src/labels/pdf.rs` — `PT`, `write` (8).
- `api/src/printing/mod.rs` — `routes`, `PrinterPath`, `JobPath` (1, 2); `dto.rs` (1); `agent_auth.rs` (2: shape check and 401; 9: the lookup); `pairing.rs`, `printers.rs`, `jobs.rs`, `agent.rs` (2: 501 stubs after their checks; 9–12: the bodies); `wake.rs` (11); `sweep.rs` (12).
- `api/tests/printing_contract.rs` (2), `api/tests/common/printing.rs` (9), `api/tests/printing_schema.rs` (5), `api/tests/printing_pairing.rs` (9), `api/tests/printing_printers.rs` (10), `api/tests/printing_jobs.rs` (11, 12).
- `print-agent/` — `Cargo.toml`, `Cargo.lock`, `rustfmt.toml`, `src/main.rs`, `src/lib.rs`, `src/config.rs`, `src/api.rs`, `src/ipp.rs`, `src/cups.rs`, `src/brother.rs`, `src/sysfs.rs`, `src/media.rs`, `src/run.rs`, `tests/fixtures/{probe-ql-status.py,ql700-status-*.hex,README.md}`, `tests/common/{mod,fake_api}.rs`, `tests/run_loop.rs`, `tests/cups_run.rs`, `dist/build-release.sh`, `tests/cups/Dockerfile`, `tests/cups/entrypoint.sh`, `tests/cups/backend/taldro-ok`, `tests/cups/backend/taldro-fail`, `tests/cups/run.sh`, `dist/taldro-print.service`, `dist/config.example.toml` (15–20).
- `deploy/Dockerfile.print` (20), `.github/workflows/print-agent.yml` (20).
- `scripts/mut-printers-contract.sh` (3), `scripts/mut-printers-api.sh` (14), `scripts/mut-print-agent.sh` (21), `scripts/mut-ui-printers.sh` (27), `scripts/mut-app-printers.sh` (31).
- `ui/web/src/routes/printers/printCopy.ts`, `printCopy.test.ts` (22); `usePrinters.ts`, `printPrefs.ts`, `printPrefs.test.ts`, `printNotes.ts`, `printNotes.test.ts` (23, 25); `PrintersPage.tsx`, `PrintersPage.test.tsx`, `routes.tsx` (24); `PrintSwitch.tsx`, `PrintNote.tsx` (25); `SendToPanel.tsx`, `SendToPanel.test.tsx` (26); `ui/web/src/styles/printers.css` (24); `ui/web/src/routes/items/NewPage.print.test.tsx`, `ui/web/src/routes/items/DetailPage.print.test.tsx` (25).
- `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`, `PrinterRepository.kt`, `AutoPrint.kt`, `PrintLabelSwitch.kt` (28–30); `app/shared/src/commonMain/kotlin/com/taldro/app/platform/PrintPreference.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/PrintPreference.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/PrintPreference.ios.kt` (28); tests `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PrintCopyMappingTest.kt`, `AutoPrintTest.kt`, `LabelsSendToTest.kt`, `ItemPrintNoteTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PrinterBodies.kt` (28–30); `app/e2e/fake-printer.sh` (31).
- `docs/printing.md` (32).

**Changed**

- `api/Cargo.toml`, `api/Cargo.lock` — `pdf-writer`, `ttf-parser`, `qrcode`; dev `rqrr` (6–8).
- `api/src/lib.rs` — `pub mod labels; pub mod printing;`, the routes (2), `AppState.print_wake` and `.pairing_limiter` (9, 12), `deadline_for` + `deadline_tests` (12).
- `api/src/error.rs` — six variants, their statuses, codes and reasons, the `ErrorDetail` doc list, a unit test (1).
- `api/src/openapi.rs` — the `agent` security scheme and one paragraph (2).
- `api/src/plan/guard.rs` — nine `ROUTES` rows (2).
- `api/src/mail/limit.rs` — `IpLimiter::refund` (4).
- `api/src/config.rs` — `public_api_url`, `print_recheck`, `public_url` (4).
- `api/src/items/handlers.rs` — `ensure_generated_tag` extracted from `generate_tag` (11).
- `api/src/metrics.rs` — the `taldro_print_agents_online` gauge (12). `api/src/tasks.rs` — `printing::sweep::run` in the hourly loop (12).
- `api/openapi.json`, `api/.sqlx/**`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated (3, 5, 9–13).
- `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml` — `config.publicApiUrl` (13).
- `.github/workflows/ci.yml` — the `print-agent` area and job (16); `.github/workflows/release.yml` — calls `print-agent.yml` (20); `.dockerignore` (20); `.mise.toml` — `agent:*` tasks and `cargo:cargo-zigbuild`, `zig` (16, 20).
- `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts` (23); `ui/web/src/router.tsx` (24); `ui/web/src/routes/inventories/SettingsPage.tsx` (24); `ui/web/src/routes/items/NewPage.tsx`, `ui/web/src/routes/items/DetailPage.tsx` (25); `ui/web/src/routes/labels/LabelsPage.tsx` (26).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, `di/AppGraph.kt`, `vm/HomeViewModel.kt`, `vm/BrowseViewModel.kt`, `vm/DraftViewModel.kt`, `vm/ItemViewModel.kt`, `vm/LabelsViewModel.kt`, `vm/SettingsViewModel.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/HomeScreen.kt`, `ui/screens/BrowseScreen.kt`, `ui/screens/DraftScreen.kt`, `ui/screens/ItemScreen.kt`, `ui/screens/LabelsScreen.kt`, `ui/TestTags.kt`, `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` (28–30); `app/e2e/seed.sh`, `app/e2e/run.sh`, `app/e2e/flows/13-create-and-tag.yaml` (31).
- `selfhost/compose.yml`, `.env.example`, `docs/self-hosting.md` (one line each, 32).

---

## Conventions for every task

- **The failing test comes first**, with its code, then the command and the failure it must print, then the implementation with its code, then the passing run, then the named mutation, then the commit with explicit paths.
- **Unit tests on the build host:**
  - API: `w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run <filter>; echo "EXIT=$?"'` — `<filter>` is `--lib <path>` for a unit test, `--test <name>` for an integration file.
  - Agent: `w0-build <branch> 'cd print-agent && cargo nextest run <filter>; echo "EXIT=$?"'`; the CUPS tests: `w0-build <branch> 'print-agent/tests/cups/run.sh <filter>; echo "EXIT=$?"'`.
  - Web: `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`
  - Android units: `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`
- **Gates**, per platform. API: `mise run api:lint`, `cargo sqlx prepare --check -- --all-targets`, `mise run api:openapi:check`, `cargo nextest run`, `mise run chart:lint`. Agent: `mise run agent:lint && mise run agent:test && print-agent/tests/cups/run.sh`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. Android: `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64`.
- **Commit titles** are conventional: `feat(api)`, `feat(print-agent)`, `feat(ui)`, `feat(app)`, `feat(chart)`, `ci`, `test(…)`, `style(…)`, `docs`.
- **Every step is one action.**

---

## Decided questions

### 1. The agent credential is `tpa_` + base64url, not base32

The spec says "`tpa_` + 32 random bytes, base32". It is never typed — `taldro-print pair` receives it and writes it to the config file — so base32's only advantage (readable aloud) buys nothing, and `auth::token` already generates, hashes and tests 32-byte base64url secrets. `printing::agent_auth::generate` is `auth::token`'s shape with the `tpa_` prefix: 47 characters, SHA-256 at rest, compared by hash. *If wrong:* one function and its test change; stored hashes do not depend on the encoding of anything already issued, because there is nothing issued before P2.

### 2. The agent's API address comes from `TALDRO_PUBLIC_API_URL`, and the UI proxy stays closed to agents

The pairing command is `taldro-print pair <api url> <code>`, and the web page must print it. The web UI's proxy (`ui/server/src/proxy.rs`) removes the caller's `Authorization` and injects the sealed session's bearer, so an agent cannot talk through the UI origin; it must reach the API origin (`https://api.taldro.com`, `https://staging.api.taldro.com`, a self-hoster's `TALDRO_API_HOST`). The API does not know its own public address today. New optional configuration `TALDRO_PUBLIC_API_URL`, parsed exactly like `TALDRO_PUBLIC_UI_URL` (trimmed, trailing slash removed, http or https); `POST …/printers/pairings` answers `api_url` from it (null when unset), and the web shows `<api url>` in the command with one sentence when it is null. The chart gains `config.publicApiUrl` (rendered only when set, so the goldens do not move); Task 13 sets it for staging and prod in the k8s repo; Task 32 adds it to `selfhost/compose.yml`. Opening the proxy to `/api/v1/agent/*` was rejected: it is the component that holds every browser session, and a pass-through path is exactly the kind of exception an adversary looks for. *If wrong:* one optional variable.

### 3. In P1 every agent route answers 401 and `pair` answers 501

"Routes answering 501 after their role or credential checks": the user routes pass `Member<R>` and answer 501. An agent credential can only come from `POST /agent/pair`, which answers 501 in P1, so no credential exists yet; the P1 `Agent` extractor checks the header's shape and refuses everything with 401 — the credential check, correctly answered. P2 replaces its body with the lookup. The agent lane builds against its own fake API (Task 19), not against P1.

### 4. A new job wakes its agent through an in-process notifier, with a two-second re-check

`printing::wake::Wake` is a map from agent id to a `tokio::sync::Notify`. `GET /agent/jobs/next?wait=25` registers interest (`Notified::enable`) **before** it looks for a job, so a job committed between the look and the wait is never missed; every enqueue, redraw and test print calls `notify(agent_id)` after its commit. The handler never holds a database connection while it waits: each look is one short query, and between looks it sleeps on the notifier or `Config::print_recheck` (2 s), whichever comes first. **One replica (today):** a job reaches its agent within milliseconds. **Two replicas:** the notifier is per process, so a job created on replica A while its agent waits on replica B is found by B's re-check — at most 2 s later; nothing is lost, only latency. Postgres `LISTEN/NOTIFY` is the upgrade if that ever matters: one `PgListener` per process on channel `taldro_print`, whose messages call the same `notify`; it was not built because it costs a permanently held connection per replica for a gain nobody can see at one replica. *If wrong:* `wake.rs` gains a listener task; no route changes.

### 5. Printing once: the agent's journal is CUPS itself

Delivery is at-least-once, printing is exactly-once. (a) `jobs::take` moves a job from `waiting` to `sent` atomically (`for update skip locked`), so two long-polls of one agent never take the same job. (b) A `sent` job is handed out again only to its own agent and only after 90 s without a result — the agent crashed between taking it and reporting. (c) The agent submits every job to CUPS with the job name `taldro-<job id>`; before printing a job it asks CUPS (`Get-Jobs`, `which-jobs=all`, `requested-attributes=job-name`) whether a job of that name exists, and if it does, it waits for that job's outcome and reports it instead of printing again. So a crash anywhere — before the submit, after it, after the print — ends in one label. The cost: a CUPS whose job history was purged between a crash and the restart (default `PreserveJobHistory Yes`, 500 jobs) could print twice; that is the one window, and it needs a crash and a history purge in the same 90 s. (d) A result is accepted only for a `sent` job of the reporting agent's printers; `printed`, `failed` and `cancelled` are final. (e) Cancel acts only on `waiting` (409 `job_not_waiting` otherwise), so cancel and print never both win.

### 6. What a finished job keeps

On `printed`, `failed` and `cancelled` the job's `pdf` is set to null and `options.label` (the link, the number, the name) is removed; the row keeps state, times, reason, printer, item and who asked, and is deleted 30 days after it finished (the hourly sweep). The spec deletes the PDF on printed and cancelled; `failed` is added because **Print again** is always a new job drawn afresh, so a failed job's PDF is never used again. Waiting and sent jobs keep both, because a redraw (`media_changed`) needs the label's words. *If wrong:* one arm of `jobs::finish`.

### 7. The renderer's crates: `pdf-writer`, `ttf-parser`, `qrcode`; `rqrr` to test

- **`pdf-writer` 0.13** (MIT OR Apache-2.0, typst's low-level writer, no dependencies of note). Chosen over `printpdf` (a much larger surface and an API that changed wholesale in 0.8) and `krilla` (text shaping and font subsetting we do not need). A label is one page of rectangles and filled paths.
- **`ttf-parser` 0.25** (MIT OR Apache-2.0, zero dependencies, `no_std`-capable). It measures advances and hands out glyph outlines. **The text is drawn as glyph outlines, not as embedded text**: no font object, no subsetting, no `ToUnicode`, and the PDF stays a few tens of kilobytes (an embedded DejaVu Sans would be 750 KB per job, times 500 waiting jobs). The label is printed, not copied from, so selectable text is worth nothing.
- **`qrcode` 0.14** with `default-features = false` (MIT OR Apache-2.0; without the `image`/`svg` features it depends on nothing). Error correction level M.
- **`rqrr` 0.9**, dev only (MIT OR Apache-2.0, a pure-Rust QR decoder). The spec says "decoded with zxing"; `rqrr` is the same check without a JVM or a C++ build, and `rxing` (the zxing port) pulls a much larger tree.
- Every one of these licences is on `deny.toml`'s allow list (`MIT`, `Apache-2.0`); none brings a C build. `cargo deny --config ../deny.toml check` runs in the gate and is the proof. *If wrong:* `rxing` replaces `rqrr` in one test helper.

### 8. DejaVu Sans 2.37 is embedded from its release, with its licence

The repository has no copy of DejaVu Sans (the logo uses its geometry, not the file). Task 6 downloads `dejavu-fonts-ttf-2.37.tar.bz2` from the project's GitHub release, extracts `ttf/DejaVuSans.ttf` and `LICENSE`, records the SHA-256 of both in `api/assets/fonts/SHA256SUMS`, and `include_bytes!`s the font. The licence is the Bitstream Vera licence with DejaVu's public-domain changes: redistribution and embedding in software are permitted, the only restriction is not selling the font file by itself and not naming a modified font "Bitstream" or "DejaVu" — neither applies. It is a data file, not a crate, so `cargo deny` never sees it; `LICENSE-DejaVu.txt` beside it is the notice. It adds 757 KB to the API binary (the image already carries 467 MB of embedding weights). The API's `deploy/Dockerfile` copies `api/` whole, so `api/assets/` reaches the build without a Dockerfile change.

### 9. The fitting algorithm (normative; `api/src/labels/fit.rs` implements exactly this)

All sizes in millimetres. `W` is the width across the feed, `L` the length along it; die-cut labels have both, continuous rolls and tape have `W` only and the renderer chooses `L`.

| Constant | Value | Meaning |
|---|---|---|
| `PAD` | 1.0 | blank border inside the label on every side |
| `GAP` | 1.5 | between the QR box and the text |
| `QR_MIN_SYMBOL_MM` | 12.0 | the QR **symbol** (data modules, without the quiet zone) is never smaller |
| `QUIET` | 4 | quiet-zone modules on each side, inside the QR box |
| `QR_DEFAULT_BOX` | 24.0 | the QR box (symbol + quiet zone) on a wide continuous roll unless **Large** |
| `NARROW` | 24.0 | continuous media at most this wide is tape: always horizontal along the feed |
| `HORIZONTAL_RATIO` | 1.6 | a die-cut label at least this many times as long as high is horizontal |
| `VERTICAL_QR_SHARE` | 0.7 | in a vertical die-cut layout the QR box takes at most this share of the height left after `GAP` |
| `MIN_TEXT_W` | 10.0 | a horizontal layout needs at least this much text width |
| `CAP_MIN` | 2.5 | cap height floor for any line |
| `CAP_MAX` / `CAP_MAX_LARGE` | 8.0 / 12.0 | cap height ceiling of the first line |
| `NAME_SCALE` | 0.8 | the name starts at this share of the first line's cap height |
| `NAME_STEP` | 0.25 | the name shrinks in these steps |
| `MAX_NAME_LINES` | 2 | |
| `LINE` | 1.2 | line advance in ems |
| `CONT_MIN` / `CONT_MAX` | 20.0 / 120.0 | bounds of a chosen continuous length |

- **The QR code** encodes `LabelText.link` at level M; with `n` modules the box needs `box ≥ 12 × (n + 8) / n` (the link `https://ui.taldro.com/t/tt-` + 16 characters is version 4, `n = 33`, so `box ≥ 14.91`). A layout whose QR box is under that is `TooSmall`, which the API answers `409 label_too_small` before anything is stored. **12 mm media therefore never carries a QR code**; with **Number only** it prints.
- **The text** is one first line (`primary`: the item number, or the name when the inventory's numbering is off or the item has none) and, when **Show name** is on and the first line is a number, the name in up to two lines. A line's em is `cap / cap_ratio` (DejaVu Sans: `1493 / 2048`). `fit_text(w, h)`:
  1. The first line's cap is `min(cap_max, h' × cap_ratio / LINE, w × cap_ratio / width_em(primary))`, where `h' = 0.55 × h` when a name will follow and `h` otherwise. Under `CAP_MIN`: a number is `TooSmall` (a number is never shortened — a truncated number is a wrong number); a name as first line is set at `CAP_MIN` and shortened with `…` (`TooSmall` if not even one character and `…` fit, or the line does not fit the height).
  2. The name: from `min(0.8 × first cap, cap_max)` down to `CAP_MIN` in steps of 0.25, the first cap at which a greedy word wrap into width `w` needs no more lines than `min(2, ⌊rest / line_h(cap)⌋)`, where `rest = h − line_h(first)`. None: at `CAP_MIN`, keep that many lines and end the last with `…` (`force_ellipsis`). Zero lines fit at `CAP_MIN`: the name is dropped.
  3. A word wider than `w` breaks after a hyphen between two letters first — the longest prefix ending in that hyphen that fits, the hyphen kept at the end of the line (`Akku-Bohrschrauber` → `Akku-` / `Bohrschrauber`, never `Akku-Bohrschraube` / `r`); only a part still wider than `w` is broken between characters (coordinator ruling, 2026-09-29, PR P6). A string with a character outside Latin, Greek and Cyrillic (and their punctuation), or one DejaVu Sans has no glyph for, is not settable: a name is dropped; a first line that is a name and not settable leaves the label without text (QR only), and **Number only** with no settable text is `TooSmall`.
  4. The block of lines is centred vertically in its area; lines are left-aligned in horizontal layouts and centred in vertical ones.
- **Die-cut `W × L`:** `long = max(W, L)`, `high = min(W, L)`; horizontal iff `long / high ≥ 1.6`. The canvas is `long × high` when horizontal (rotated onto the page when `W < L`), else `W × L`. Available `aw × ah` = canvas minus `2 × PAD`. QR only: `box = min(aw, ah)`, centred. Number only: the text in the whole area. QR and text, horizontal: `box = min(ah, aw − GAP − MIN_TEXT_W)`, QR left and vertically centred, text in the rest. QR and text, vertical: `box = min(aw, VERTICAL_QR_SHARE × (ah − GAP))`, QR at the top, centred, text below. **Large** does not apply to die-cut labels (they are filled already).
- **Tape and narrow rolls (`W ≤ 24`):** always horizontal along the feed (the canvas is `L × W`, rotated onto the `W × L` page). `box = W − 2 × PAD` (Large changes nothing). Text is fitted into height `W − 2 × PAD` and width `CONT_MAX − 2 × PAD − box − GAP`; then `L = PAD + box + GAP + widest line + PAD`, clamped to `[CONT_MIN, CONT_MAX]`. QR only: `L = max(CONT_MIN, box + 2 × PAD)`, QR centred along the length.
- **Wide continuous rolls (`W > 24`):** the canvas is the page, `W × L`, text across the roll. QR and text, not Large, when `W − 2·PAD − min(W − 2·PAD, 24) − GAP ≥ MIN_TEXT_W`: `box = min(W − 2·PAD, 24)`, QR left, text right in a `(W − 2·PAD − box − GAP) × box` area, `L = max(CONT_MIN, box + 2·PAD)`. Otherwise (Large, or too narrow for text beside the code): vertical, `box = W − 2·PAD` when Large else `min(W − 2·PAD, 24)`, QR on top centred, text fitted into width `W − 2·PAD` and height `line_h(cap_max) + 2 × line_h(0.8 × cap_max)`, then `L = PAD + box + GAP + block height + PAD` clamped to `[CONT_MIN, CONT_MAX]`. QR only: `box` as for vertical, `L = max(CONT_MIN, box + 2·PAD)`. Number only: the text across the roll, `L = max(CONT_MIN, block + 2·PAD)`.
- **The page** is `W × L` (die-cut) or `W × chosen L`, one PDF page with that `MediaBox` in points (`mm × 72 / 25.4`), no margins beyond `PAD`. A rotated canvas point `(x, y)` lands on the page at `(y, canvas_w − x)` — a rotation, never a mirror.

- **The printable area (coordinator ruling, 2026-09-29, PR P6, after the first real label lost its last digit and its last line on a 29 mm roll).** Every `PAD` above is, per side, the larger of `PAD` and the printer's margin on that side — `Media.margins` (`top_mm`, `bottom_mm` along the feed, `left_mm`, `right_mm` across it), which the agent reports from CUPS's `media-col-ready`/`media-col-default` `media-*-margin` (the QL-700's PPD: 1.52 mm across, 2.96 mm along). A rotated canvas takes the page's top/bottom as its left/right. An agent that reports none gets `default_margins(W)`: a Brother QL's side margin on a DK width (never under 1.5 mm; 1.545 on 29 mm), 2.0 mm across on any other width, 3.0 mm at each end. A chosen continuous length is rounded up to 0.1 mm, so the PDF page is exactly the `Custom.<w>x<l>mm` the agent names. **Number only** is centred, and on a wide continuous roll it runs along the feed (the tape layout) when that sets its first line larger than across the roll — on 29 mm, an 8 mm number and a label as long as the number.

*If wrong:* every number is a constant in one file, and the renderer tests are tables over the stock list.

### 10. The test label

**Test print** draws `LabelText { link: <TALDRO_PUBLIC_UI_URL>/inv/<inventory id> (or the inventory id alone without a public UI URL), primary: "taldro test", primary_is_number: false, name: None }` with the printer's content setting; a **Number only** printer prints the words alone. The job has no item (`item_id` null).

### 11. Media equality and the redraw limit

Two media are the same when both are continuous or both die-cut, and each dimension differs by at most 0.5 mm (IPP reports hundredths of a millimetre, the Brother status whole millimetres). A job whose media is `manual` is never checked by the agent (it has nothing to compare with). A `media_changed` report redraws the job for the reported media at most **3** times; the fourth report fails it with reason `media_changed` — a sensor that disagrees with itself must not loop a job for ever.

### 12. Media sources and what the printer row stores

The agent's report carries per queue `media` and `media_source` (`printer` or `cups`) or neither. `printers.media_*` columns mirror the latest report for that queue; `manual_media` is the owner's choice and is used only while the report has no media. The DTO's `media_source` is `printer`, `cups` or `manual` accordingly, or null with `media` null — then every print is `409 media_unknown` and the settings page asks the manual question.

### 13. The pairing code

8 characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789` (31 characters: no 0, O, 1, I, L), about 8.5 × 10¹¹ codes. The agent's input is upper-cased and stripped of spaces and dashes before hashing, so `abcd-2345` pairs as `ABCD2345`. Stored as SHA-256; a used, expired and wrong code all answer the same `400 bad_request` with reason `pairing_invalid`.

### 14. The attempt limit counts wrong codes only

`IpLimiter::hit` counts every attempt atomically (so ten concurrent guesses cannot all pass a check-then-count); a successful pairing then calls the new `IpLimiter::refund`, which removes that one hit. Five wrong attempts from one address in ten minutes, then `429 rate_limited` with `retry_after_seconds` — also for a right code, until the window slides. The limiter is per process (the existing `IpLimiter` note: one replica today; per replica with two — a nuisance limit, and the code space is 10¹¹).

### 15. Error reasons beyond the spec's four

The spec names `print_queue_full`, `no_printer`, `label_too_small`, `pairing_invalid`. Two more are needed and added: `media_unknown` (409: the printer has neither a reported nor a chosen media, so there is nothing to draw for) and `job_not_waiting` (409: cancel of a job that is sent or finished). Statuses: `pairing_invalid` is `400 bad_request`; the other five are `409 conflict`, each with `details.reason`, following `PlanConflict`'s shape.

### 16. Cancel all has its own route

The spec's settings list has **Cancel all** but its route table has no route for it, and 500 single `DELETE`s is not an answer. Added: `DELETE /inventories/{inv}/printers/{id}/jobs`, owner, `204`, cancels that printer's waiting jobs in one statement. It is in P1's contract like every other route.

### 17. The app finds the web Printers page through `GET …/printers`

The Printers page stays web-only and the app links to it. The app talks to the API origin and does not know the web UI's; `GET /server` stays unchanged (spec). `PrintersView` carries `setup_url: <TALDRO_PUBLIC_UI_URL>/inv/<inv>/printers` (null without a public UI URL, and then the app shows the sentence without a link).

### 18. The agent speaks IPP itself; no `lp` binary

The spec writes `lp -d <queue> -o media=… <pdf>` and reads the outcome over IPP. `lp -o media=X` is exactly the IPP job attribute `media = X` on a `Print-Job` (`cupsEncodeOptions`), so the agent sends that request itself over HTTP to `localhost:631`, with `job-name = taldro-<job id>` (Decided question 5) and `document-format = application/pdf`. One protocol for everything, no dependency on `cups-client` in the image or on the host, and the whole conversation testable against recorded bytes. `print-agent/src/ipp.rs` is a minimal IPP/1.1 codec (the five operations the agent uses; collections and ranges decoded, everything else kept as bytes). The `ipp` crate was considered and not taken: its client features pin a reqwest of their own and it would still need the same parsing of `media-col-ready`.

The `media` value: the queue's own `media-supported` keyword whose self-describing size matches the job's media within 0.5 mm, else `Custom.<w>x<l>mm` (`w`, `l` with at most one decimal, trailing `.0` dropped).

### 19. The Brother status: which device, and access

CUPS names a USB printer by URI (`usb://Brother/QL-700?serial=000G0Z123456`), never by device node. The agent reads the queue's `device-uri` (IPP `Get-Printer-Attributes`; CUPS returns it to local clients — Task 33 Step 2 confirms it on w0, where the first queue is made) and finds the `/dev/usb/lpN` whose sysfs parent carries that serial (`/sys/class/usbmisc/lpN/device/../serial`); a URI without a serial matches only when exactly one Brother QL node exists. It reads the status only while the queue is idle (`printer-state = 3`, no jobs), and a busy or unreadable device keeps the last reading. `/dev/usb/lp*` is `root:lp 0660` on Debian: the systemd unit runs as user `taldro-print` with `SupplementaryGroups=lp`; the container gets `--device /dev/usb/lp0 --group-add lp` (documented in `docs/printing.md`). Task 15 reads the status as root through `sudo`, once, never printing.

### 20. The agent's CUPS tests: a container with two stub backends

`print-agent/tests/cups/` builds a Debian trixie image with `cups` and two backends: `taldro-ok` copies the job's file to a bind-mounted directory, `taldro-fail` writes `STATE: +media-empty-error` and exits 4 (`CUPS_BACKEND_STOP`) on a queue whose error policy is `stop-printer`. Two queues, `ok` and `fail`, raw (CUPS 2.4 still accepts raw queues; a label PDF needs no filter here). `tests/cups/run.sh` picks a free port, runs the container with `--network host` listening on `127.0.0.1:<port>` only, exports `TALDRO_TEST_CUPS=http://127.0.0.1:<port>` and `TALDRO_TEST_PRINTED=<dir>`, runs `cargo nextest run --features cups-tests --test cups_run`, and always removes the container. Stub backends rather than `cups-pdf`: a stub is deterministic, fails on demand, and needs no PDF-to-PS filter chain. Host networking and a random port so four concurrent w0 runners never collide, and the same script runs in CI and through `w0-build` without touching w0's own CUPS.

### 21. The agent's CI job, artifacts and image

A `print-agent` area in `ci.yml`'s `changes` job (`^print-agent/|^deploy/Dockerfile\.print$`) and a `print-agent` job on `[self-hosted, w0]` like every taldro job: fmt, clippy, `cargo deny --config ../deny.toml check`, `cargo nextest run`, `tests/cups/run.sh`. Releases: `.github/workflows/print-agent.yml` (called by `release.yml` beside `apk`, and runnable by hand for a tag like `apk.yml`) builds `taldro-print-<version>-x86_64-linux` and `taldro-print-<version>-aarch64-linux` with `cargo zigbuild --release --target {x86_64,aarch64}-unknown-linux-musl` (zig supplies the cross C compiler `ring` needs), attaches both to the release through the REST API as `apk.yml` does (the runners have no `gh`), and pushes `ghcr.io/schaurian/taldro-print:v<version>` built from `deploy/Dockerfile.print` (`FROM scratch` + the static x86_64 binary; rustls with webpki roots needs no CA bundle). Same version as the server, from the same tag. **For the coordinator:** the repository is private, so release assets and a ghcr package are visible only to its members until they are made public — a self-hoster cannot download either today.

### 22. Where the switch appears on Android

"New item (web and Android) shows **Print label**". The app has three create forms: Home's **New item** panel (`browse.create` → `HomeViewModel.create`), Browse's **New item here** panel (`BrowseViewModel.create`) and the photo form (`DraftScreen`, `DraftViewModel`). All three show the switch. Two creates do not: the scan sheet's create for an unknown tag (`CreateController`: the thing already carries the tag in the person's hand) and stow's rapid add (`StowController`: a burst of items into a box). Flow 04 creates through the scan sheet, so it runs with a printer present to prove nothing changed there; flow 13 creates through Home and asserts the note.

### 23. Send to lives on the Labels page

"The item menu's **Print label** and pick mode's **Print labels** gain **Send to <printer>** beside the A4 sheet". Both already lead to the Labels page (`/inv/$inv/labels?items=…` on the web, `LabelsScreen` on Android). The Send to panel sits at the top of that page, above the sheet: one place, both entry points, and the tags it prints on are the ones the sheet already minted. It posts one `POST …/items/{id}/print` per item with the one-off `content`, `show_name` and `large`, and reports how many were sent.

### 24. Notes live in memory, and "a minute later" is the client's minute

After the save, the client holds `{ job, printer name, sent at }` for the new item in memory only (web: `printNotes.ts`, a module-level store with `useSyncExternalStore`; Android: `AutoPrint.notes`), never in page storage (CLAUDE.md). The item page polls `GET …/print-jobs/{job}` every 5 s while the job is `waiting` or `sent`. Note text: `Label sent to <printer>` until 60 s after the answer arrived, then `Waiting for <printer>`; `failed` → `Label not printed: <reason words>` with **Print again**; `printed` or `cancelled` → the note goes away. A reload forgets the note; the printer's settings still show the job.

### 25. Printing and the item limit

Every new inventory-scoped write is placed in `plan::guard::ROUTES`: `POST …/items/{id}/print` is `Write` (it may mint a tag, as `tags/generate` is `Write`); pairing, printer and job management (`pairings`, `printers` POST/PATCH/DELETE, `printer-agents` DELETE, `test`, `print-jobs` DELETE, `printers/{id}/jobs` DELETE) are `Exit` — they add no item, and an inventory over its limit must still be able to cancel jobs and remove a printer. Agent routes are not inventory-scoped and pass no guard.

### 26. Roles on the web

The Printers page is linked from inventory settings for owners; editors and viewers who open its URL see the printers and waiting jobs (the route is `member`) without any management control. The switch appears for editors and owners (creating needs `caps.write` already).

### 27. Defaults

The first printer an inventory gets is its default. `PATCH … { is_default: true }` moves the default (the old default is cleared first in the same transaction, so the partial unique index never sees two). `is_default: false` is `422` ("make another printer the default instead"). Removing the default printer, or the agent that owned it, promotes the oldest remaining printer.

### 28. Continuous length bounds

A chosen length is at least 20 mm (the QL series refuses shorter feeds; below it a label is hard to peel) and at most 120 mm (a runaway name must not print a ribbon).

### 29. The PDF is uncompressed

Rectangles and outlines in plain operators, no `FlateDecode`: the tests parse the content stream without a PDF library, and a label PDF is 20–80 KB. 500 waiting jobs of an inventory are at most about 40 MB of `bytea`, deleted as they print.

### 30. The e2e fake printer

`app/e2e/fake-printer.sh` plays an agent with `curl`: as the seed owner it creates a pairing in the run's inventory, pairs as `e2e agent`, reports queue `e2e` with media 62 mm continuous (source `printer`) and uses it as printer **E2E printer**. It is called by `seed.sh pass1` only when `run.sh --fake-printer` exports `E2E_FAKE_PRINTER=1`, and it writes `E2E_FAKE_PRINTER=true` into `env.pass1` for the flows. Nothing drains the jobs; they are deleted with the run's inventory at teardown. Flow 13 asserts `item.printNote` reads `Label sent to E2E printer` when `E2E_FAKE_PRINTER` is true; flow 04 is unchanged and must stay green with the printer present.

### 31. The agent on w0 stays paired with staging

Task 33 installs the agent the documented way (binary, system user, systemd unit) and pairs it with **staging**, where it stays as the owner's test rig. Pointing it at prod is one `taldro-print pair` by the owner. Every piece has its undo command in Task 33.

### 32. The wording (normative; `printCopy.ts` holds exactly these)

| Id | String |
|---|---|
| `PRINT_SWITCH` | `Print label` |
| `labelSent(p)` | `Label sent to ${p}` |
| `waitingFor(p)` | `Waiting for ${p}` |
| `notPrinted(r)` | `Label not printed: ${r}` |
| `PRINT_AGAIN` | `Print again` |
| `sendTo(p)` | `Send to ${p}` |
| `sentCount(n, p)` | `1 label sent to ${p}` / `${n} labels sent to ${p}` |
| `PRINTERS_TITLE` | `Printers` |
| `PRINTERS_EMPTY` | `No printers yet. taldro-print, a small program on a computer next to the printer, fetches the labels and hands them to CUPS.` |
| `ADD_PRINTER` | `Add printer` |
| `PAIRING_TITLE` | `Pairing code` |
| `PAIRING_HELP` | `Run this on the computer the printer is connected to. The code works once, for 10 minutes.` |
| `pairCommand(u, c)` | `taldro-print pair ${u ?? '<api url>'} ${c}` |
| `PAIRING_NO_URL` | `Replace <api url> with the address the taldro app uses.` |
| `USE_PRINTER` | `Use this printer` |
| `REMOVE_PRINTER` | `Remove printer` |
| `REMOVE_AGENT` | `Remove agent` |
| `DEFAULT_BADGE` | `Default` |
| `MAKE_DEFAULT` | `Make default` |
| `ONLINE` / `OFFLINE` | `Online` / `Offline` |
| `TEST_PRINT` | `Test print` |
| `CONTENT_LABEL` | `On the label` |
| `CONTENT_QR_AND_NUMBER` / `CONTENT_QR_ONLY` / `CONTENT_NUMBER_ONLY` | `QR code and number` / `QR code only` / `Number only` |
| `SHOW_NAME` | `Show name` |
| `LARGE` | `Large` |
| `MEDIA_LABEL` | `Loaded labels` |
| `MEDIA_QUESTION` | `Which labels are loaded?` |
| `MEDIA_OTHER` | `Other size` |
| `SOURCE_PRINTER` / `SOURCE_CUPS` / `SOURCE_MANUAL` | `read from the printer` / `set in CUPS` / `chosen here` |
| `mediaLine(m, s)` | `${w} mm continuous, ${s}` / `${w} × ${l} mm, ${s}` |
| `TOO_SMALL` | `These labels are too small for a readable QR code. Choose Number only, or load larger labels.` |
| `WAITING_JOBS` | `Waiting labels` |
| `CANCEL` / `CANCEL_ALL` | `Cancel` / `Cancel all` |
| `QUEUE_FULL` | `500 labels are already waiting for this printer. Cancel some, or bring the printer back online.` |
| `SETUP_ON_WEB` | `Printers are set up in taldro on the web.` |
| `OPEN_ON_WEB` | `Open printer settings` |
| `reasonWords(r)` | `media-empty` → `out of labels`; `media-jam` → `labels jammed`; `cover-open` → `the cover is open`; `offline` → `the printer is offline`; `media_changed` → `the labels kept changing`; `label_too_small` → `the labels are too small`; anything else → itself |
| `STOCKS` | `Brother DK 62 mm continuous` (62, continuous); `Brother DK 29 × 90 mm` (29 × 90); `Brother DK 12 mm continuous` (12, continuous); `Dymo 11354, 57 × 32 mm` (57 × 32); `Dymo 99012, 36 × 89 mm` (36 × 89); `Dymo 99014, 54 × 101 mm` (54 × 101); `12 mm tape` / `19 mm tape` / `24 mm tape` (continuous) |

The spec's own sentences are kept word for word (`Print label`, `Label sent to …`, `Waiting for …`, `Label not printed: …`, `Print again`, `Send to …`, `Use this printer`, `Test print`, `Cancel`, `Cancel all`, `Remove agent`, `Show name`, `Large`, `Add printer`, `Printers`); the rest are new and need the owner's eye only if he dislikes them.

### 33. What the adversary gets

Task 34 Step 3. It is the spec's list plus two things this plan adds: the redirect rule of the agent's client, and the `TALDRO_PUBLIC_API_URL` value reaching a page (it is configuration, not input).

### 34. The QL-700 status is confirmed before anything relies on it

Task 15 is the first task of the agent lane and blocks Tasks 17 and 19: it sends only the invalidate, initialize and status-request bytes to `/dev/usb/lp1` and reads 32 bytes, never a print command. If the reply is not the documented 32-byte status (`0x80 0x20 0x42 …`), the lane stops and reports the bytes; the Brother path in `brother.rs` is then dropped from P3 and the QL falls back to `cups` media (Decided question 12), which the spec already allows.

---

## Task 1: The wire — `printing::dto` and the six refusals

**Files:**
- Create: `api/src/printing/mod.rs`, `api/src/printing/dto.rs`
- Modify: `api/src/lib.rs`, `api/src/error.rs`
- Branch: `feat/printers-contract` from `origin/main`: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/printers-contract -b feat/printers-contract origin/main`

**Interfaces:**

```rust
// api/src/printing/dto.rs
pub enum LabelContent { QrAndNumber, QrOnly, NumberOnly }            // "qr_and_number" | "qr_only" | "number_only"
pub enum MediaKind { Continuous, DieCut }                              // "continuous" | "die_cut"
pub enum MediaSource { Printer, Cups, Manual }                         // "printer" | "cups" | "manual"
pub enum JobState { Waiting, Sent, Printed, Failed, Cancelled }
pub enum AgentOutcome { Printed, Failed, MediaChanged }
pub struct Media { pub width_mm: f32, pub length_mm: Option<f32>, pub kind: MediaKind }
impl Media { pub fn validate(&self, v: &mut Validator, field: &str); pub fn same_as(&self, other: &Media) -> bool }
pub struct Pairing { pub code: String, pub expires_at: OffsetDateTime, pub api_url: Option<String> }
pub struct AgentQueue { pub queue: String, pub make_model: Option<String>, pub media: Option<Media>,
                        pub media_source: Option<MediaSource>, pub printer_id: Option<Uuid> }
pub struct PrinterAgent { pub id: Uuid, pub name: String, pub version: String, pub online: bool,
                          pub last_seen_at: Option<OffsetDateTime>, pub queues: Vec<AgentQueue> }
pub struct Printer { pub id: Uuid, pub agent_id: Uuid, pub queue: String, pub name: String, pub is_default: bool,
                     pub content: LabelContent, pub show_name: bool, pub media: Option<Media>,
                     pub media_source: Option<MediaSource>, pub manual_media: Option<Media>, pub online: bool,
                     pub fits: bool, pub waiting: i64 }
pub struct PrintersView { pub printers: Vec<Printer>, pub agents: Vec<PrinterAgent>, pub setup_url: Option<String> }
pub struct NewPrinter { pub agent_id: Uuid, pub queue: String }
pub struct PrinterPatch { pub name: Patch<String>, pub is_default: Patch<bool>, pub content: Patch<LabelContent>,
                          pub show_name: Patch<bool>, pub manual_media: Patch<Media> }
pub struct PrintJob { pub id: Uuid, pub printer_id: Uuid, pub printer_name: String, pub item_id: Option<Uuid>,
                      pub item_name: Option<String>, pub state: JobState, pub reason: Option<String>,
                      pub created_at: OffsetDateTime, pub sent_at: Option<OffsetDateTime>,
                      pub finished_at: Option<OffsetDateTime> }
pub struct PrintJobs { pub jobs: Vec<PrintJob> }
pub struct PrintRequest { pub printer_id: Option<Uuid>, pub content: Option<LabelContent>,
                          pub show_name: Option<bool>, pub large: Option<bool> }
pub struct PrintQueued { pub job: PrintJob }
pub struct PairRequest { pub code: String, pub agent_name: String, pub version: String }
pub struct PairResponse { pub agent_id: Uuid, pub credential: String, pub inventory_name: String }
pub struct QueueReport { pub queue: String, pub make_model: Option<String>, pub media: Option<Media>,
                         pub media_source: Option<MediaSource> }
pub struct QueuesReport { pub queues: Vec<QueueReport> }
pub struct AgentJob { pub job_id: Uuid, pub queue: String, pub media: Media, pub media_source: MediaSource,
                      pub page_length_mm: f32, pub pdf_base64: String }
pub struct JobResult { pub state: AgentOutcome, pub reason: Option<String>, pub media: Option<Media> }
// api/src/error.rs
AppError::{PairingInvalid, NoPrinter, LabelTooSmall, PrinterMediaUnknown, PrintQueueFull, PrintJobNotWaiting}
```

- [ ] **Step 1: The failing test — the six refusals and their reasons**

At the end of `api/src/error.rs`:

```rust
#[cfg(test)]
mod printing_tests {
    use super::AppError;
    use axum::http::StatusCode;

    /// Label printers (docs/superpowers/plans/2026-09-28-label-printers.md, decided question 15).
    /// Mutation (MC4): `PrintQueueFull => StatusCode::BAD_REQUEST` -> the status assertion fails.
    #[test]
    fn printing_refusals_carry_their_reasons() {
        let cases = [
            (AppError::PairingInvalid, StatusCode::BAD_REQUEST, "bad_request", "pairing_invalid"),
            (AppError::NoPrinter, StatusCode::CONFLICT, "conflict", "no_printer"),
            (AppError::LabelTooSmall, StatusCode::CONFLICT, "conflict", "label_too_small"),
            (AppError::PrinterMediaUnknown, StatusCode::CONFLICT, "conflict", "media_unknown"),
            (AppError::PrintQueueFull, StatusCode::CONFLICT, "conflict", "print_queue_full"),
            (AppError::PrintJobNotWaiting, StatusCode::CONFLICT, "conflict", "job_not_waiting"),
        ];
        for (error, status, code, reason) in cases {
            assert_eq!(error.status(), status, "{reason}");
            assert_eq!(error.code(), code, "{reason}");
            assert_eq!(error.details()["reason"], reason);
        }
    }
}
```

- [ ] **Step 2: Run it and see it fail**

```bash
git add api/src/error.rs && git commit -m "test(api): the printing refusals and their reasons" && git push -u origin feat/printers-contract
w0-build feat/printers-contract 'createdb -h localhost -U taldro taldro_printing 2>/dev/null; cd api && cargo nextest run --lib printing_tests; echo "EXIT=$?"'
```

Expected: a compile error, `no variant or associated item named 'PairingInvalid' found for enum 'AppError'`, `EXIT=101`.

- [ ] **Step 3: The six variants**

In `api/src/error.rs`, before `/// A route this server's document publishes and whose implementation has not landed yet.`, add:

```rust
    /// `POST /agent/pair` with a code that is wrong, already used or expired. One answer for all
    /// three, so a guesser learns nothing about which codes exist.
    #[error("the pairing code is not valid")]
    PairingInvalid,
    /// A print with no printer to print on: the inventory has none.
    #[error("this inventory has no printer")]
    NoPrinter,
    /// The loaded labels cannot hold what was asked at a readable size -- a QR code under 12 mm or
    /// a number under 2.5 mm. Refused before anything is stored or printed.
    #[error("the loaded labels are too small for this label")]
    LabelTooSmall,
    /// The printer reported no media and nobody chose one for it, so there is nothing to draw for.
    #[error("the printer's loaded labels are unknown")]
    PrinterMediaUnknown,
    /// 500 labels are already waiting in this inventory.
    #[error("too many labels are waiting to be printed")]
    PrintQueueFull,
    /// A cancel of a job that is being printed or is finished.
    #[error("the job is no longer waiting")]
    PrintJobNotWaiting,
```

In `status()`, before `NotImplemented => StatusCode::NOT_IMPLEMENTED,`:

```rust
            PairingInvalid => StatusCode::BAD_REQUEST,
            NoPrinter | LabelTooSmall | PrinterMediaUnknown | PrintQueueFull | PrintJobNotWaiting => {
                StatusCode::CONFLICT
            }
```

In `code()`, before `NotImplemented => "not_implemented",`:

```rust
            PairingInvalid => "bad_request",
            NoPrinter | LabelTooSmall | PrinterMediaUnknown | PrintQueueFull | PrintJobNotWaiting => {
                "conflict"
            }
```

In `details()`, before `AppError::Validation(errors) => json!(errors),`:

```rust
            AppError::PairingInvalid => json!({ "reason": "pairing_invalid" }),
            AppError::NoPrinter => json!({ "reason": "no_printer" }),
            AppError::LabelTooSmall => json!({ "reason": "label_too_small" }),
            AppError::PrinterMediaUnknown => json!({ "reason": "media_unknown" }),
            AppError::PrintQueueFull => json!({ "reason": "print_queue_full" }),
            AppError::PrintJobNotWaiting => json!({ "reason": "job_not_waiting" }),
```

In the doc comment of `ErrorDetail::details`, replace `a \`bad_request\` (\`plan_key_malformed\`), a \`conflict\`
/// (\`plan_key_claimed\`, \`plan_key_superseded\`, \`plan_instance_key\`)` with:

```rust
/// `plan_key_not_yet_valid`), a `bad_request` (`plan_key_malformed`, `pairing_invalid`), a
/// `conflict` (`plan_key_claimed`, `plan_key_superseded`, `plan_instance_key`, `no_printer`,
/// `label_too_small`, `media_unknown`, `print_queue_full`, `job_not_waiting`)
```

(keeping the surrounding sentence intact: the line before it ends `plan_key_unknown_version`,).

- [ ] **Step 4: The wire types**

Create `api/src/printing/mod.rs`:

```rust
//! Label printers: pairing, agents, printers and jobs (docs/superpowers/specs/2026-09-28-label-printers-design.md).
//!
//! taldro never connects to a printer. A print agent (`print-agent/`, `taldro-print`) on the
//! printer's network pairs with an inventory, reports the CUPS queues it can print to, long-polls
//! `GET /api/v1/agent/jobs/next` and hands each job's PDF to CUPS. The API draws every label
//! (`crate::labels`), so the design of a label never needs an agent update.

pub mod dto;
```

In `api/src/lib.rs`, after `pub mod plan;` add `pub mod printing;`.

Create `api/src/printing/dto.rs`:

```rust
//! The wire of label printing: the user routes and the agent routes. Every type here is in the
//! published document; nothing here reads the database.

use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use utoipa::ToSchema;
use uuid::Uuid;

use crate::items::model::Patch;
use crate::validate::Validator;

/// What goes on a label. With item numbering off, "number" means the name.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum LabelContent {
    QrAndNumber,
    QrOnly,
    NumberOnly,
}

impl LabelContent {
    pub fn as_str(self) -> &'static str {
        match self {
            LabelContent::QrAndNumber => "qr_and_number",
            LabelContent::QrOnly => "qr_only",
            LabelContent::NumberOnly => "number_only",
        }
    }

    pub fn parse(s: &str) -> Option<LabelContent> {
        match s {
            "qr_and_number" => Some(LabelContent::QrAndNumber),
            "qr_only" => Some(LabelContent::QrOnly),
            "number_only" => Some(LabelContent::NumberOnly),
            _ => None,
        }
    }
}

/// A continuous roll or tape (the API chooses the length) or die-cut labels of a fixed size.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum MediaKind {
    Continuous,
    DieCut,
}

impl MediaKind {
    pub fn as_str(self) -> &'static str {
        match self {
            MediaKind::Continuous => "continuous",
            MediaKind::DieCut => "die_cut",
        }
    }

    pub fn parse(s: &str) -> Option<MediaKind> {
        match s {
            "continuous" => Some(MediaKind::Continuous),
            "die_cut" => Some(MediaKind::DieCut),
            _ => None,
        }
    }
}

/// Where a printer's media came from: the printer's own sensor, the CUPS queue's configured
/// default, or the owner's choice on the settings page.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum MediaSource {
    Printer,
    Cups,
    Manual,
}

impl MediaSource {
    pub fn as_str(self) -> &'static str {
        match self {
            MediaSource::Printer => "printer",
            MediaSource::Cups => "cups",
            MediaSource::Manual => "manual",
        }
    }

    pub fn parse(s: &str) -> Option<MediaSource> {
        match s {
            "printer" => Some(MediaSource::Printer),
            "cups" => Some(MediaSource::Cups),
            "manual" => Some(MediaSource::Manual),
            _ => None,
        }
    }
}

/// `waiting` until its agent takes it, `sent` while the agent prints it, then `printed`,
/// `failed` or `cancelled`, which are final.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum JobState {
    Waiting,
    Sent,
    Printed,
    Failed,
    Cancelled,
}

impl JobState {
    pub fn parse(s: &str) -> Option<JobState> {
        match s {
            "waiting" => Some(JobState::Waiting),
            "sent" => Some(JobState::Sent),
            "printed" => Some(JobState::Printed),
            "failed" => Some(JobState::Failed),
            "cancelled" => Some(JobState::Cancelled),
            _ => None,
        }
    }
}

/// What an agent reports about a job it took.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum AgentOutcome {
    Printed,
    Failed,
    /// The loaded labels differ from the ones the job was drawn for; `media` is what is loaded.
    MediaChanged,
}

/// The labels loaded in a printer.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize, ToSchema)]
pub struct Media {
    /// Across the feed, in millimetres, 6 to 120.
    #[schema(minimum = 6, maximum = 120)]
    pub width_mm: f32,
    /// Along the feed, in millimetres, 6 to 300, for die-cut labels; null for a continuous roll
    /// or tape.
    #[schema(minimum = 6, maximum = 300)]
    pub length_mm: Option<f32>,
    pub kind: MediaKind,
}

impl Media {
    /// Within bounds, and a length exactly when die-cut.
    pub fn validate(&self, v: &mut Validator, field: &str) {
        if !(6.0..=120.0).contains(&self.width_mm) {
            v.fail(&format!("{field}.width_mm"), "must be 6 to 120");
        }
        match (self.kind, self.length_mm) {
            (MediaKind::DieCut, Some(l)) if (6.0..=300.0).contains(&l) => {}
            (MediaKind::DieCut, _) => v.fail(&format!("{field}.length_mm"), "must be 6 to 300 for die-cut labels"),
            (MediaKind::Continuous, None) => {}
            (MediaKind::Continuous, Some(_)) => {
                v.fail(&format!("{field}.length_mm"), "must be null for a continuous roll")
            }
        }
    }

    /// The same labels, within half a millimetre (decided question 11).
    pub fn same_as(&self, other: &Media) -> bool {
        const TOLERANCE: f32 = 0.5;
        self.kind == other.kind
            && (self.width_mm - other.width_mm).abs() <= TOLERANCE
            && match (self.length_mm, other.length_mm) {
                (None, None) => true,
                (Some(a), Some(b)) => (a - b).abs() <= TOLERANCE,
                _ => false,
            }
    }
}

/// A pairing code for `taldro-print pair <api url> <code>`.
#[derive(Debug, Serialize, ToSchema)]
pub struct Pairing {
    /// 8 characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`. Single use.
    pub code: String,
    /// Ten minutes after it was made.
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
    /// `TALDRO_PUBLIC_API_URL`, the address the agent must reach; null when the server does not
    /// know its own public address.
    pub api_url: Option<String>,
}

/// A CUPS queue an agent reported.
#[derive(Debug, Clone, Serialize, Deserialize, ToSchema)]
pub struct AgentQueue {
    pub queue: String,
    pub make_model: Option<String>,
    pub media: Option<Media>,
    pub media_source: Option<MediaSource>,
    /// The printer made from this queue, or null while nobody chose **Use this printer**.
    pub printer_id: Option<Uuid>,
}

/// A paired agent and what it last reported.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrinterAgent {
    pub id: Uuid,
    pub name: String,
    pub version: String,
    /// Its last request was less than 90 seconds ago.
    pub online: bool,
    #[serde(with = "time::serde::rfc3339::option")]
    pub last_seen_at: Option<OffsetDateTime>,
    pub queues: Vec<AgentQueue>,
}

/// A printer of the inventory: one CUPS queue of one agent.
#[derive(Debug, Serialize, ToSchema)]
pub struct Printer {
    pub id: Uuid,
    pub agent_id: Uuid,
    pub queue: String,
    pub name: String,
    /// The one the New item switch prints on. Exactly one printer of an inventory is the default.
    pub is_default: bool,
    pub content: LabelContent,
    pub show_name: bool,
    /// What is loaded: the agent's latest report, else the owner's choice, else null.
    pub media: Option<Media>,
    pub media_source: Option<MediaSource>,
    /// The owner's choice, used only while the agent reports no media.
    pub manual_media: Option<Media>,
    /// Its agent's last request was less than 90 seconds ago.
    pub online: bool,
    /// Whether the printer's content fits the loaded labels. False means every print answers
    /// `409 label_too_small`; the settings page says why.
    pub fits: bool,
    /// Jobs waiting for this printer.
    pub waiting: i64,
}

/// `GET /inventories/{inv}/printers`.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintersView {
    pub printers: Vec<Printer>,
    /// Agents that are paired and not revoked, with their reported queues.
    pub agents: Vec<PrinterAgent>,
    /// The web page where printers are set up, `<TALDRO_PUBLIC_UI_URL>/inv/<inv>/printers`; null
    /// without a public UI URL.
    pub setup_url: Option<String>,
}

/// **Use this printer**: a printer from an agent's reported queue.
#[derive(Debug, Deserialize, ToSchema)]
pub struct NewPrinter {
    pub agent_id: Uuid,
    /// One of the agent's reported queues.
    #[schema(min_length = 1, max_length = 127)]
    pub queue: String,
}

/// Any subset; absent fields stay as they are.
#[derive(Debug, Default, Deserialize, ToSchema)]
pub struct PrinterPatch {
    /// 1 to 100 characters.
    #[serde(default)]
    #[schema(value_type = String, required = false, min_length = 1, max_length = 100)]
    pub name: Patch<String>,
    /// Only `true`: make this the inventory's default. `false` is refused.
    #[serde(default)]
    #[schema(value_type = bool, required = false)]
    pub is_default: Patch<bool>,
    #[serde(default)]
    #[schema(value_type = LabelContent, required = false)]
    pub content: Patch<LabelContent>,
    #[serde(default)]
    #[schema(value_type = bool, required = false)]
    pub show_name: Patch<bool>,
    /// The labels loaded, for a printer whose agent reports none; `null` clears the choice.
    #[serde(default)]
    #[schema(value_type = Option<Media>, nullable, required = false)]
    pub manual_media: Patch<Media>,
}

/// One print job, as the clients and the settings page see it.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintJob {
    pub id: Uuid,
    pub printer_id: Uuid,
    pub printer_name: String,
    /// Null for a test print.
    pub item_id: Option<Uuid>,
    pub item_name: Option<String>,
    pub state: JobState,
    /// Why a job failed: CUPS's reason without its severity (`media-empty`, `offline`), or
    /// `media_changed`, `label_too_small`.
    pub reason: Option<String>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub sent_at: Option<OffsetDateTime>,
    #[serde(with = "time::serde::rfc3339::option")]
    pub finished_at: Option<OffsetDateTime>,
}

/// A printer's waiting and recent jobs, newest first.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintJobs {
    pub jobs: Vec<PrintJob>,
}

/// `POST …/items/{id}/print`. Every field is optional: the default printer and its settings.
#[derive(Debug, Default, Deserialize, ToSchema)]
pub struct PrintRequest {
    pub printer_id: Option<Uuid>,
    pub content: Option<LabelContent>,
    pub show_name: Option<bool>,
    /// On a continuous roll, the QR code at the full printable width.
    pub large: Option<bool>,
}

/// The job a print created.
#[derive(Debug, Serialize, ToSchema)]
pub struct PrintQueued {
    pub job: PrintJob,
}

/// `POST /agent/pair`.
#[derive(Debug, Deserialize, ToSchema)]
pub struct PairRequest {
    /// Case and dashes do not matter.
    #[schema(min_length = 1, max_length = 32)]
    pub code: String,
    /// The agent's host name, shown on the settings page.
    #[schema(min_length = 1, max_length = 100)]
    pub agent_name: String,
    #[schema(min_length = 1, max_length = 40)]
    pub version: String,
}

/// The agent's credential, shown once.
#[derive(Debug, Serialize, ToSchema)]
pub struct PairResponse {
    pub agent_id: Uuid,
    /// `tpa_` and 43 characters. Accepted on `/api/v1/agent/*` only.
    pub credential: String,
    pub inventory_name: String,
}

/// One CUPS queue and what is loaded in it.
#[derive(Debug, Clone, Serialize, Deserialize, ToSchema)]
pub struct QueueReport {
    #[schema(min_length = 1, max_length = 127)]
    pub queue: String,
    #[schema(max_length = 200)]
    pub make_model: Option<String>,
    pub media: Option<Media>,
    /// `printer` or `cups`; required with `media`.
    pub media_source: Option<MediaSource>,
}

/// `PUT /agent/printers`: every queue the agent can print to, replacing the last report.
#[derive(Debug, Deserialize, ToSchema)]
pub struct QueuesReport {
    /// At most 50.
    pub queues: Vec<QueueReport>,
}

/// A job for the agent: the PDF and the media it was drawn for, nothing else.
#[derive(Debug, Serialize, ToSchema)]
pub struct AgentJob {
    pub job_id: Uuid,
    pub queue: String,
    pub media: Media,
    /// `manual` media cannot be checked by the agent; `printer` and `cups` can.
    pub media_source: MediaSource,
    /// The PDF page's length along the feed, in millimetres: the die-cut length, or the length the
    /// API chose on a roll. The agent names the CUPS media from it (`Custom.62x26mm`).
    pub page_length_mm: f32,
    /// One PDF page at the media's size.
    pub pdf_base64: String,
}

/// `POST /agent/jobs/{id}/result`.
#[derive(Debug, Deserialize, ToSchema)]
pub struct JobResult {
    pub state: AgentOutcome,
    /// With `failed`: 1 to 100 characters of `a-z`, `0-9`, `-`, `_`.
    pub reason: Option<String>,
    /// With `media_changed`: what is loaded now.
    pub media: Option<Media>,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn roll(w: f32) -> Media {
        Media { width_mm: w, length_mm: None, kind: MediaKind::Continuous }
    }

    #[test]
    fn media_is_the_same_within_half_a_millimetre_and_of_the_same_kind() {
        assert!(roll(62.0).same_as(&roll(62.4)));
        assert!(!roll(62.0).same_as(&roll(62.6)));
        let die = Media { width_mm: 29.0, length_mm: Some(90.0), kind: MediaKind::DieCut };
        assert!(!roll(29.0).same_as(&die));
        assert!(die.same_as(&Media { length_mm: Some(90.3), ..die }));
    }

    #[test]
    fn a_length_is_there_exactly_for_die_cut_labels() {
        let mut v = Validator::new();
        Media { width_mm: 62.0, length_mm: Some(30.0), kind: MediaKind::Continuous }.validate(&mut v, "media");
        Media { width_mm: 29.0, length_mm: None, kind: MediaKind::DieCut }.validate(&mut v, "media");
        Media { width_mm: 3.0, length_mm: None, kind: MediaKind::Continuous }.validate(&mut v, "media");
        assert!(v.finish().is_err());
        let mut ok = Validator::new();
        roll(62.0).validate(&mut ok, "media");
        assert!(ok.finish().is_ok());
    }
}
```

- [ ] **Step 5: Run them and see them pass**

```bash
git add api/src/error.rs api/src/printing/mod.rs api/src/printing/dto.rs api/src/lib.rs
git commit -m "feat(api): the label printing wire types and its six refusals" && git push
w0-build feat/printers-contract 'cd api && cargo nextest run --lib printing_tests printing::dto; echo "EXIT=$?"'
```

Expected `EXIT=0`, three tests passed.

- [ ] **Step 6: The mutation**

MC4 (not must-run): `PrintQueueFull => StatusCode::BAD_REQUEST` breaks `error::printing_tests::printing_refusals_carry_their_reasons` at the status assertion; the variant has no other status arm.

---

## Task 2: Every route, answering 501 after its check

**Files:**
- Create: `api/src/printing/agent_auth.rs`, `api/src/printing/agent.rs`, `api/src/printing/pairing.rs`, `api/src/printing/printers.rs`, `api/src/printing/jobs.rs`, `api/tests/printing_contract.rs`
- Modify: `api/src/printing/mod.rs`, `api/src/lib.rs`, `api/src/openapi.rs`, `api/src/plan/guard.rs`
- Branch: `feat/printers-contract` (continues Task 1)

**Interfaces:**

```rust
// api/src/printing/agent_auth.rs
pub const PREFIX: &str = "tpa_";
pub struct Agent { pub id: Uuid, pub inventory_id: Uuid }        // FromRequestParts<AppState>, Rejection = AppError
pub(crate) fn bearer(parts: &Parts) -> Option<&str>
// api/src/printing/mod.rs
pub fn routes() -> OpenApiRouter<AppState>
pub struct PrinterPath { pub inv: Uuid, pub id: Uuid }
pub struct JobPath { pub inv: Uuid, pub job: Uuid }
// handlers (P1 bodies: `Err(AppError::NotImplemented)`)
pairing::create_pairing(State, Member<Owner>) -> AppResult<(StatusCode, Json<Pairing>)>
printers::list_printers(State, Member<Viewer>) -> AppResult<Json<PrintersView>>
printers::use_printer(State, Member<Owner>, AppJson<NewPrinter>) -> AppResult<(StatusCode, Json<Printer>)>
printers::update_printer(State, Member<Owner>, AppPath<PrinterPath>, AppJson<PrinterPatch>) -> AppResult<Json<Printer>>
printers::delete_printer(State, Member<Owner>, AppPath<PrinterPath>) -> AppResult<StatusCode>
printers::delete_agent(State, Member<Owner>, AppPath<PrinterPath>) -> AppResult<StatusCode>
jobs::test_print(State, Member<Owner>, AppPath<PrinterPath>) -> AppResult<(StatusCode, Json<PrintJob>)>
jobs::list_printer_jobs(State, Member<Viewer>, AppPath<PrinterPath>) -> AppResult<Json<PrintJobs>>
jobs::cancel_all_jobs(State, Member<Owner>, AppPath<PrinterPath>) -> AppResult<StatusCode>
jobs::get_print_job(State, Member<Viewer>, AppPath<JobPath>) -> AppResult<Json<PrintJob>>
jobs::cancel_job(State, Member<Editor>, AppPath<JobPath>) -> AppResult<StatusCode>
jobs::print_item(State, Member<Editor>, AppPath<ItemPath>, AppJson<PrintRequest>) -> AppResult<(StatusCode, Json<PrintQueued>)>
agent::pair_agent(State, ClientIp, AppJson<PairRequest>) -> AppResult<(StatusCode, Json<PairResponse>)>
agent::report_queues(State, Agent, AppJson<QueuesReport>) -> AppResult<StatusCode>
agent::next_job(State, Agent, Query<NextQuery>) -> AppResult<Response>      // NextQuery { wait: Option<u32> }
agent::report_result(State, Agent, AppPath<AgentJobPath>, AppJson<JobResult>) -> AppResult<StatusCode>
```

- [ ] **Step 1: The failing tests — roles and credentials before the stub**

Create `api/tests/printing_contract.rs`:

```rust
//! PR P1 of docs/superpowers/plans/2026-09-28-label-printers.md: every printing route is in the
//! document and answers its role or credential check before it answers 501.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

/// Mutation (MC1): `m: Member<Viewer>` in `print_item` -> the viewer reaches the stub and gets
/// 501, so the first assertion fails. Nothing else refuses a viewer on this route.
#[sqlx::test]
async fn a_viewer_cannot_print_and_an_editor_reaches_the_stub(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let viewer = direct_member(&pool, inv, "viewer@example.com", "viewer").await;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let path = format!("/inventories/{inv}/items/{item}/print");

    let res = app.post(&path, &viewer.token, json!({})).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "a viewer never prints: {}", res.text());
    let res = app.post(&path, &editor.token, json!({})).await;
    assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "{}", res.text());
    assert_eq!(res.code(), "not_implemented");
    let job = Uuid::now_v7();
    let res = app.delete(&format!("/inventories/{inv}/print-jobs/{job}"), &viewer.token).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN, "cancelling is an editor's: {}", res.text());
    let res = app.get(&format!("/inventories/{inv}/print-jobs/{job}"), &viewer.token).await;
    assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "a member reads a job: {}", res.text());
}

/// Mutation (MC3): `_m: Member<Editor>` in `create_pairing` -> the editor gets 501.
#[sqlx::test]
async fn only_an_owner_sets_up_printers(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let id = Uuid::now_v7();
    let owner_only: [(&str, String, Option<serde_json::Value>); 7] = [
        ("POST", format!("/inventories/{inv}/printers/pairings"), Some(json!({}))),
        ("POST", format!("/inventories/{inv}/printers"), Some(json!({ "agent_id": id, "queue": "QL700" }))),
        ("PATCH", format!("/inventories/{inv}/printers/{id}"), Some(json!({ "show_name": false }))),
        ("DELETE", format!("/inventories/{inv}/printers/{id}"), None),
        ("DELETE", format!("/inventories/{inv}/printer-agents/{id}"), None),
        ("POST", format!("/inventories/{inv}/printers/{id}/test"), Some(json!({}))),
        ("DELETE", format!("/inventories/{inv}/printers/{id}/jobs"), None),
    ];
    for (method, path, body) in owner_only {
        let full = format!("/api/v1{path}");
        let res = app.req(method, &full, Some(&editor.token), body.clone()).await;
        assert_eq!(res.status, StatusCode::FORBIDDEN, "{method} {path}: {}", res.text());
        let res = app.req(method, &full, Some(&owner.token), body).await;
        assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "{method} {path}: {}", res.text());
    }
    let res = app.get(&format!("/inventories/{inv}/printers"), &editor.token).await;
    assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "a member lists printers: {}", res.text());
    let res = app.get(&format!("/inventories/{inv}/printers/{id}/jobs"), &editor.token).await;
    assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "a member lists jobs: {}", res.text());
}

/// Mutation (MC2): `return Ok(Agent { id: Uuid::nil(), inventory_id: Uuid::nil() });` first in
/// `Agent::from_request_parts` -> every agent route reaches its stub and answers 501, not 401.
/// No other layer guards these routes: they take no `CurrentUser`.
#[sqlx::test]
async fn agent_routes_refuse_every_credential_until_pairing_ships(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let forged = format!("tpa_{}", "A".repeat(43));
    let job = Uuid::now_v7();
    let routes: [(&str, String, Option<serde_json::Value>); 3] = [
        ("PUT", "/api/v1/agent/printers".to_owned(), Some(json!({ "queues": [] }))),
        ("GET", "/api/v1/agent/jobs/next?wait=0".to_owned(), None),
        ("POST", format!("/api/v1/agent/jobs/{job}/result"), Some(json!({ "state": "printed" }))),
    ];
    for (method, path, body) in routes {
        for token in [None, Some(owner.token.as_str()), Some(forged.as_str()), Some("tpa_")] {
            let res = app.req(method, &path, token, body.clone()).await;
            assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{method} {path} with {token:?}: {}", res.text());
        }
    }
    let res = app
        .post_anon("/agent/pair", json!({ "code": "ABCD2345", "agent_name": "pi", "version": "0.18.0" }))
        .await;
    assert_eq!(res.status, StatusCode::NOT_IMPLEMENTED, "{}", res.text());
}

/// A print agent's credential is never a user's: `CurrentUser` takes `tal_` tokens only.
#[sqlx::test]
async fn an_agent_credential_opens_no_user_route(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let forged = format!("tpa_{}", "A".repeat(43));
    let res = app.get(&format!("/inventories/{}/printers", owner.inventory_id), &forged).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "{}", res.text());
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/printing_contract.rs && git commit -m "test(api): printing routes check roles and credentials before anything" && git push
w0-build feat/printers-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_contract; echo "EXIT=$?"'
```

Expected: four tests FAIL with `404` where `403`/`501`/`401` was expected (the routes do not exist; the fallback answers `404 not_found`), except `an_agent_credential_opens_no_user_route`, which fails with 404 too. `EXIT=100`.

- [ ] **Step 3: The agent extractor**

Create `api/src/printing/agent_auth.rs`:

```rust
//! The print agent's credential (spec *Security and limits*): `tpa_` and 32 random bytes,
//! base64url (decided question 1), SHA-256 at rest, bound to one agent row and through it to one
//! inventory. This extractor is taken by the four `/api/v1/agent/*` routes and by nothing else;
//! `CurrentUser` accepts `tal_` tokens only, so neither credential opens the other's routes.

use axum::extract::FromRequestParts;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::error::AppError;

pub const PREFIX: &str = "tpa_";

/// A paired, unrevoked agent.
#[derive(Clone, Debug)]
pub struct Agent {
    pub id: Uuid,
    pub inventory_id: Uuid,
}

/// The bearer of an `Authorization` header, scheme case-insensitive (RFC 9110 section 11.1), as
/// `CurrentUser` reads it.
pub(crate) fn bearer(parts: &Parts) -> Option<&str> {
    parts
        .headers
        .get(AUTHORIZATION)
        .and_then(|v| v.to_str().ok())?
        .split_once(' ')
        .filter(|(scheme, _)| scheme.eq_ignore_ascii_case("Bearer"))
        .map(|(_, token)| token.trim())
}

impl FromRequestParts<AppState> for Agent {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, _state: &AppState) -> Result<Self, AppError> {
        let plain = bearer(parts).filter(|t| t.len() > PREFIX.len() && t.starts_with(PREFIX));
        if plain.is_none() {
            return Err(AppError::Unauthorized);
        }
        // PR P1 of docs/superpowers/plans/2026-09-28-label-printers.md: `POST /agent/pair`
        // answers 501, so no credential exists yet and every one is refused. PR P2 looks it up.
        Err(AppError::Unauthorized)
    }
}
```

- [ ] **Step 4: The user routes' stubs**

Create `api/src/printing/pairing.rs`:

```rust
//! Pairing codes (spec *Setup and pairing*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner};
use crate::printing::dto::Pairing;

/// A single-use pairing code for a new print agent, valid ten minutes.
#[utoipa::path(post, path = "/inventories/{inv}/printers/pairings", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 201, description = "The code and where the agent must reach this server", body = Pairing),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn create_pairing(
    State(_state): State<AppState>,
    _m: Member<Owner>,
) -> AppResult<(StatusCode, Json<Pairing>)> {
    Err(AppError::NotImplemented)
}
```

Create `api/src/printing/printers.rs`:

```rust
//! Printers and agents of an inventory (spec *Setup and pairing*, *Revocation*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::printing::PrinterPath;
use crate::printing::dto::{NewPrinter, Printer, PrinterPatch, PrintersView};

/// The inventory's printers, and its agents with the queues they reported.
#[utoipa::path(get, path = "/inventories/{inv}/printers", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "Printers and agents", body = PrintersView),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn list_printers(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
) -> AppResult<Json<PrintersView>> {
    Err(AppError::NotImplemented)
}

/// **Use this printer**: a printer from one of an agent's reported queues. The inventory's first
/// printer becomes its default.
#[utoipa::path(post, path = "/inventories/{inv}/printers", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    request_body = NewPrinter,
    responses((status = 201, description = "The printer", body = Printer),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or agent, or the agent did not report that queue", body = ErrorBody),
              (status = 409, description = "conflict: that queue is already a printer", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn use_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppJson(_req): AppJson<NewPrinter>,
) -> AppResult<(StatusCode, Json<Printer>)> {
    Err(AppError::NotImplemented)
}

/// Rename, make default, choose what goes on the label, or choose the loaded labels by hand.
#[utoipa::path(patch, path = "/inventories/{inv}/printers/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    request_body = PrinterPatch,
    responses((status = 200, description = "The printer", body = Printer),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 422, description = "validation_failed: a name out of bounds, `is_default: false`, or media out of bounds", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn update_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
    AppJson(_req): AppJson<PrinterPatch>,
) -> AppResult<Json<Printer>> {
    Err(AppError::NotImplemented)
}

/// Remove a printer and its jobs. When it was its agent's last printer, the agent's credential is
/// revoked at once.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn delete_printer(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// **Remove agent**: revoke its credential at once and remove its printers and their jobs.
#[utoipa::path(delete, path = "/inventories/{inv}/printer-agents/{id}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Revoked and removed"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or agent", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn delete_agent(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
```

Create `api/src/printing/jobs.rs`:

```rust
//! Print jobs (spec *Printing*).

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Owner, Viewer};
use crate::items::model::ItemPath;
use crate::printing::dto::{PrintJob, PrintJobs, PrintQueued, PrintRequest};
use crate::printing::{JobPath, PrinterPath};

/// Print the item's label on the default printer, or on `printer_id`. Gives the item a taldro QR
/// tag if it has none (as `tags/generate` does), draws the label for the printer's loaded labels
/// and queues it.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/print", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    request_body = PrintRequest,
    responses((status = 202, description = "The job, waiting for its agent", body = PrintQueued),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the inventory is over its plan's item limit", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason no_printer, media_unknown, label_too_small or print_queue_full", body = ErrorBody),
              (status = 422, description = "validation_failed: the item already holds the maximum number of tags", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn print_item(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<ItemPath>,
    AppJson(_req): AppJson<PrintRequest>,
) -> AppResult<(StatusCode, Json<PrintQueued>)> {
    Err(AppError::NotImplemented)
}

/// **Test print**: a sample label (a QR code for the inventory's page and the words "taldro test").
#[utoipa::path(post, path = "/inventories/{inv}/printers/{id}/test", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 202, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 409, description = "conflict: details.reason media_unknown, label_too_small or print_queue_full", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn test_print(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<(StatusCode, Json<PrintJob>)> {
    Err(AppError::NotImplemented)
}

/// A printer's waiting jobs and those that finished in the last 30 days, newest first, at most 200.
#[utoipa::path(get, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The jobs", body = PrintJobs),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn list_printer_jobs(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<Json<PrintJobs>> {
    Err(AppError::NotImplemented)
}

/// **Cancel all**: every waiting job of this printer.
#[utoipa::path(delete, path = "/inventories/{inv}/printers/{id}/jobs", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or printer", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn cancel_all_jobs(
    State(_state): State<AppState>,
    _m: Member<Owner>,
    AppPath(_p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// One job's state, for the note after a save.
#[utoipa::path(get, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 200, description = "The job", body = PrintJob),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn get_print_job(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppPath(_p): AppPath<JobPath>,
) -> AppResult<Json<PrintJob>> {
    Err(AppError::NotImplemented)
}

/// Cancel a waiting job.
#[utoipa::path(delete, path = "/inventories/{inv}/print-jobs/{job}", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("job" = Uuid, Path)),
    responses((status = 204, description = "Cancelled"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or job", body = ErrorBody),
              (status = 409, description = "conflict: details.reason job_not_waiting", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn cancel_job(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<JobPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
```

- [ ] **Step 5: The agent routes' stubs**

Create `api/src/printing/agent.rs`:

```rust
//! The four routes a print agent calls (spec *API*, agent routes). Only `pair` is anonymous; the
//! others take the `Agent` extractor and nothing else.

use axum::Json;
use axum::extract::{Query, State};
use axum::http::StatusCode;
use axum::response::Response;
use serde::Deserialize;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::mail::limit::ClientIp;
use crate::printing::agent_auth::Agent;
use crate::printing::dto::{AgentJob, JobResult, PairRequest, PairResponse, QueuesReport};

#[derive(Debug, Deserialize, utoipa::IntoParams)]
pub struct NextQuery {
    /// Seconds to hold the request open when no job is waiting, 0 to 25; default 25.
    pub wait: Option<u32>,
}

#[derive(Debug, Deserialize)]
pub struct AgentJobPath {
    pub id: Uuid,
}

/// Pair an agent with the inventory a pairing code belongs to. Five wrong codes per address per
/// ten minutes, then 429.
#[utoipa::path(post, path = "/agent/pair", tag = "agent",
    request_body = PairRequest,
    responses((status = 201, description = "The agent's credential, shown once", body = PairResponse),
              (status = 400, description = "bad_request: details.reason pairing_invalid -- the code is wrong, used or expired", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 429, description = "rate_limited: too many wrong codes from this address", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn pair_agent(
    State(_state): State<AppState>,
    _ip: ClientIp,
    AppJson(_req): AppJson<PairRequest>,
) -> AppResult<(StatusCode, Json<PairResponse>)> {
    Err(AppError::NotImplemented)
}

/// Every CUPS queue the agent can print to and what is loaded, replacing the last report.
#[utoipa::path(put, path = "/agent/printers", tag = "agent", security(("agent" = [])),
    request_body = QueuesReport,
    responses((status = 204, description = "Recorded"),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn report_queues(
    State(_state): State<AppState>,
    _agent: Agent,
    AppJson(_req): AppJson<QueuesReport>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}

/// The next job for this agent's printers, held open up to `wait` seconds and answered the
/// moment one arrives.
#[utoipa::path(get, path = "/agent/jobs/next", tag = "agent", security(("agent" = [])),
    params(NextQuery),
    responses((status = 200, description = "A job", body = AgentJob),
              (status = 204, description = "No job within `wait` seconds"),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn next_job(
    State(_state): State<AppState>,
    _agent: Agent,
    Query(_q): Query<NextQuery>,
) -> AppResult<Response> {
    Err(AppError::NotImplemented)
}

/// What became of a job this agent took.
#[utoipa::path(post, path = "/agent/jobs/{id}/result", tag = "agent", security(("agent" = [])),
    params(("id" = Uuid, Path)),
    request_body = JobResult,
    responses((status = 204, description = "Recorded"),
              (status = 401, description = "unauthorized: no agent credential, or a revoked one", body = ErrorBody),
              (status = 404, description = "not_found: no such job being printed by this agent", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 501, description = "not_implemented: until PR P2 of the label printers plan", body = ErrorBody)))]
pub async fn report_result(
    State(_state): State<AppState>,
    _agent: Agent,
    AppPath(_p): AppPath<AgentJobPath>,
    AppJson(_req): AppJson<JobResult>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
```

- [ ] **Step 6: The routes, the scheme, the guard**

Replace `api/src/printing/mod.rs`'s `pub mod dto;` with:

```rust
pub mod agent;
pub mod agent_auth;
pub mod dto;
pub mod jobs;
pub mod pairing;
pub mod printers;

use serde::Deserialize;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::AppState;

/// `/inventories/{inv}/printers/{id}` and `/inventories/{inv}/printer-agents/{id}`.
#[derive(Debug, Deserialize)]
pub struct PrinterPath {
    pub inv: Uuid,
    pub id: Uuid,
}

/// `/inventories/{inv}/print-jobs/{job}`.
#[derive(Debug, Deserialize)]
pub struct JobPath {
    pub inv: Uuid,
    pub job: Uuid,
}

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(pairing::create_pairing))
        .routes(routes!(printers::list_printers, printers::use_printer))
        .routes(routes!(printers::update_printer, printers::delete_printer))
        .routes(routes!(printers::delete_agent))
        .routes(routes!(jobs::test_print))
        .routes(routes!(jobs::list_printer_jobs, jobs::cancel_all_jobs))
        .routes(routes!(jobs::get_print_job, jobs::cancel_job))
        .routes(routes!(jobs::print_item))
        .routes(routes!(agent::pair_agent))
        .routes(routes!(agent::report_queues))
        .routes(routes!(agent::next_job))
        .routes(routes!(agent::report_result))
}
```

In `api/src/lib.rs` `api_routes`, after `.merge(plan::handlers::routes())` add `.merge(printing::routes())`.

In `api/src/openapi.rs` `BearerScheme::modify`, after the `components.add_security_scheme("bearer", …)` call, add:

```rust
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
```

and at the end of the `description` string in `#[openapi(info(…))]` (after `` `plan_instance_key`." ``, turning its closing `."` into `.\n\n\` and continuing):

```text
            Label printers: an owner makes a pairing code (`POST /inventories/{inv}/printers/pairings`) \
            and a print agent exchanges it for a credential at `POST /api/v1/agent/pair`. The agent \
            credential is accepted on `/api/v1/agent/*` only (security scheme `agent`), and a user's \
            bearer is never accepted there. Printing answers `409 conflict` with `details.reason` \
            `no_printer`, `media_unknown`, `label_too_small`, `print_queue_full` or \
            `job_not_waiting`, and pairing `400 bad_request` with `pairing_invalid`."
```

In `api/src/plan/guard.rs` `ROUTES`, before the `("POST", "/api/v1/inventories/{inv}/items", Class::Create)` row, add (decided question 25):

```rust
    // Label printers (docs/superpowers/plans/2026-09-28-label-printers.md, decided question 25).
    // Setting printers up and cancelling jobs add no item: exits, so an inventory over its limit
    // can still clear its queue. Printing may mint a tag, as `tags/generate` does: a write.
    ("POST", "/api/v1/inventories/{inv}/printers/pairings", Class::Exit),
    ("POST", "/api/v1/inventories/{inv}/printers", Class::Exit),
    ("PATCH", "/api/v1/inventories/{inv}/printers/{id}", Class::Exit),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}", Class::Exit),
    ("POST", "/api/v1/inventories/{inv}/printers/{id}/test", Class::Exit),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}/jobs", Class::Exit),
    ("DELETE", "/api/v1/inventories/{inv}/printer-agents/{id}", Class::Exit),
    ("DELETE", "/api/v1/inventories/{inv}/print-jobs/{job}", Class::Exit),
    ("POST", "/api/v1/inventories/{inv}/items/{id}/print", Class::Write),
```

- [ ] **Step 7: Run them and see them pass**

```bash
git add api/src/printing/mod.rs api/src/printing/agent_auth.rs api/src/printing/agent.rs api/src/printing/pairing.rs api/src/printing/printers.rs api/src/printing/jobs.rs api/src/lib.rs api/src/openapi.rs api/src/plan/guard.rs
git commit -m "feat(api): every label printing route, answering 501 after its role or credential check" && git push
w0-build feat/printers-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_contract --test plans --lib plan::guard; echo "EXIT=$?"'
```

Expected `EXIT=0`. `plan::guard`'s route-table test (`every_inventory_write_in_the_document_is_in_the_route_table`) passes because every new inventory-scoped write is in `ROUTES`; if it names a route, the row above for it is misspelt.

- [ ] **Step 8: The mutations**

MC1 and MC2 are must-run (Task 3 runs them). MC1: `m: Member<Viewer>` in `print_item` — the viewer then reaches the stub and gets 501, so `assert_eq!(res.status, StatusCode::FORBIDDEN, "a viewer never prints…")` fails; nothing but the extractor's role check refuses a viewer on this route. MC2: an `Agent` extractor that returns an agent for any request lets every agent route reach its 501 stub, so the `UNAUTHORIZED` assertion fails for the first `None` token already; the agent routes take no `CurrentUser` and no other layer checks their bearer. MC3 (not must-run): `_m: Member<Editor>` in `create_pairing` — the editor gets 501 at the first `FORBIDDEN` assertion.

---

## Task 3: PR P1 — regenerate, the batch, the whole gate, the merge

**Files:**
- Create: `scripts/mut-printers-contract.sh`
- Regenerate: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/printers-contract`

- [ ] **Step 1: Regenerate on the build host and bring the text back**

```bash
w0-build feat/printers-contract 'mise run api:openapi && mise run ui:client && mise run app:client && git diff > /tmp/printers-contract.diff; git status --short; echo "EXIT=$?"'
scp w0:/tmp/printers-contract.diff /tmp/printers-contract.diff && git apply /tmp/printers-contract.diff && rm /tmp/printers-contract.diff
```

Expected `EXIT=0`; the status lists `api/openapi.json`, `ui/web/src/api/schema.d.ts` and, under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`, two new API classes (`apis/PrintersApi.kt`, `apis/AgentApi.kt`) and the new models (`Media.kt`, `MediaKind.kt`, `MediaSource.kt`, `LabelContent.kt`, `JobState.kt`, `AgentOutcome.kt`, `Pairing.kt`, `Printer.kt`, `PrinterAgent.kt`, `AgentQueue.kt`, `PrintersView.kt`, `NewPrinter.kt`, `PrinterPatch.kt`, `PrintJob.kt`, `PrintJobs.kt`, `PrintRequest.kt`, `PrintQueued.kt`, `PairRequest.kt`, `PairResponse.kt`, `QueueReport.kt`, `QueuesReport.kt`, `AgentJob.kt`, `JobResult.kt`). New untracked files do not travel in `git diff`: bring them with `w0-build feat/printers-contract 'git add -N app/shared/src/commonMain/kotlin/com/taldro/app/api/generated && git diff > /tmp/printers-contract.diff; echo "EXIT=$?"'` if the first diff lacks them. **Never edit them by hand.**

- [ ] **Step 2: Commit and check both clients compile**

```bash
git add api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): publish the label printing contract -- openapi, both clients, the web schema" && git push
w0-build feat/printers-contract 'mise run api:openapi:check && mise run ui:client:check && mise run app:client:check && cd ui/web && npm ci && npm run typecheck && cd ../../app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileDebugKotlinAndroid; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 3: The batch script**

Create `scripts/mut-printers-contract.sh` (mode 755):

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- label printers, the contract (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 3).
#
#   w0-build feat/printers-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing; bash scripts/mut-printers-contract.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(api/src/printing/jobs.rs api/src/printing/agent_auth.rs)
for f in "${FILES[@]}"; do mkdir -p "$BAK/$(dirname "$f")"; cp "$f" "$BAK/$f"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$f" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_api() {
  if ! (cd api && cargo nextest run --no-run --test "$1" >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test "$1" -E "test($2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MC1 a viewer prints" api/src/printing/jobs.rs \
'    _m: Member<Editor>,
    AppPath(_p): AppPath<ItemPath>,' \
'    _m: Member<Viewer>,
    AppPath(_p): AppPath<ItemPath>,' \
  printing_contract a_viewer_cannot_print_and_an_editor_reaches_the_stub

mutate "MC2 any bearer is an agent" api/src/printing/agent_auth.rs \
'        let plain = bearer(parts)' \
'        return Ok(Agent { id: Uuid::nil(), inventory_id: Uuid::nil() });
        #[allow(unreachable_code)]
        let plain = bearer(parts)' \
  printing_contract agent_routes_refuse_every_credential_until_pairing_ships

exit $fail
```

- [ ] **Step 4: Run the batch**

```bash
git add scripts/mut-printers-contract.sh && git commit -m "test(api): the P1 must-run mutations, batched" && git push
w0-build feat/printers-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing; bash scripts/mut-printers-contract.sh; echo "EXIT=$?"'
```

Expected: `MC1 a viewer prints: RED (good)`, `MC2 any bearer is an agent: RED (good)`, `EXIT=0`.

- [ ] **Step 5: The whole gate**

```bash
w0-fmt feat/printers-contract api/src/printing api/src/error.rs api/src/openapi.rs api/src/plan/guard.rs api/tests/printing_contract.rs | git apply
git diff --quiet || { git add api/src/printing api/src/error.rs api/src/openapi.rs api/src/plan/guard.rs api/tests/printing_contract.rs && git commit -m "style(api): format" && git push; }
w0-build feat/printers-contract 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run && cd .. && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`. The stubs' unused `State` is named `_state`; if clippy still objects to an unused import, remove the import rather than adding an `allow`.

- [ ] **Step 6: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/printers-contract \
  --title "feat(api): the label printers contract -- every route, answering 501 after its check" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P1. The wire types, 16 routes (the spec's 15 and Cancel all, decided question 16) answering 501 after their role check, agent routes answering 401 to every credential until pairing ships (decided question 3), six new error reasons, the agent security scheme, the item-limit classes, openapi.json, both generated clients and the web schema. Must-run: MC1 MC2 (both RED). Not run: MC3 MC4. P2 (API), P3 (agent) and P4 (web) may start; P5 (Android) takes the first free slot.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/error.rs`, `api/src/lib.rs`, `api/src/openapi.rs`, `api/src/plan/guard.rs`, `api/src/printing/{mod,dto,agent_auth,agent,pairing,printers,jobs}.rs`, `api/tests/printing_contract.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `scripts/mut-printers-contract.sh`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/printers-contract && git branch -D feat/printers-contract
```

The final message names the merged sha and says: P2, P3 and P4 may start now.

---

## Task 4: The configuration — `TALDRO_PUBLIC_API_URL`, the re-check, and a limiter refund

**Files:**
- Modify: `api/src/config.rs`, `api/src/mail/limit.rs`
- Branch: `feat/printers-api` from `origin/main` with P1 merged: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/printers-api -b feat/printers-api origin/main`

**Interfaces:**

```rust
// api/src/config.rs
pub struct Config { …, pub public_api_url: Option<String>, pub print_recheck: Duration }
pub const PRINT_RECHECK: Duration = Duration::from_secs(2);
fn public_url(get: &impl Fn(&str) -> Option<String>, name: &'static str) -> Result<Option<String>, ConfigError>
// api/src/mail/limit.rs
impl IpLimiter { pub fn refund(&self, key: &str) }
```

- [ ] **Step 1: The failing tests**

In `api/src/config.rs`'s `mod tests`, after `the_public_ui_url_loses_its_trailing_slash_and_builds_a_tag_link`:

```rust
    /// Label printers, decided question 2: the address print agents reach.
    #[test]
    fn the_public_api_url_is_optional_and_loses_its_trailing_slash() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PUBLIC_API_URL", " https://api.taldro.com/ "),
        ]))
        .unwrap();
        assert_eq!(c.public_api_url.as_deref(), Some("https://api.taldro.com"));
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(bare.public_api_url.is_none());
        assert_eq!(bare.print_recheck, std::time::Duration::from_secs(2));
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_PUBLIC_API_URL", "api.taldro.com"),
            ]))
            .is_err(),
            "a bare host is not an address an agent can dial"
        );
    }
```

In `api/src/mail/limit.rs`'s `mod tests`, after `keys_are_independent`:

```rust
    /// Label printers, decided question 14: a right pairing code gives its hit back.
    #[test]
    fn a_refund_gives_back_the_last_hit() {
        let l = limiter(2, 600);
        let now = Instant::now();
        l.hit_at("a", now).unwrap();
        l.refund("a");
        l.hit_at("a", now).unwrap();
        l.hit_at("a", now).unwrap();
        assert!(l.hit_at("a", now).is_err(), "two hits stand after the refund");
        l.refund("nobody");
    }
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/src/config.rs api/src/mail/limit.rs && git commit -m "test(api): the public API address and a limiter refund" && git push -u origin feat/printers-api
w0-build feat/printers-api 'createdb -h localhost -U taldro taldro_printing 2>/dev/null; cd api && cargo nextest run --lib config::tests::the_public_api_url mail::limit::tests::a_refund; echo "EXIT=$?"'
```

Expected: compile errors — `no field 'public_api_url' on type 'Config'`, `no method named 'refund'` — `EXIT=101`.

- [ ] **Step 3: The configuration**

In `api/src/config.rs`, beside `REQUEST_TIMEOUT`:

```rust
/// How often a waiting `GET /agent/jobs/next` looks for a job by itself, beside the in-process
/// wake (label printers plan, decided question 4): the latency a second replica would add.
pub const PRINT_RECHECK: Duration = Duration::from_secs(2);
```

In `struct Config`, after `public_ui_url`:

```rust
    /// `TALDRO_PUBLIC_API_URL`: this API's own public address. Print agents must reach the API
    /// directly -- the web UI's proxy replaces every bearer with the session's -- and the Printers
    /// page puts this into the pairing command. Optional; null in the pairing answer when unset.
    pub public_api_url: Option<String>,
    /// [`PRINT_RECHECK`] in every real process; a field so a test can make it long enough to prove
    /// that the wake, not the re-check, answered.
    pub print_recheck: Duration,
```

Replace the `let public_ui_url = match get("TALDRO_PUBLIC_UI_URL")… ;` statement in `from_lookup` with:

```rust
        let public_ui_url = public_url(&get, "TALDRO_PUBLIC_UI_URL")?;
        let public_api_url = public_url(&get, "TALDRO_PUBLIC_API_URL")?;
```

and add, next to the other free functions of the module:

```rust
/// An origin a person or a program will be sent to: trimmed, without a trailing slash (so
/// `{base}/verify` never becomes `//verify`), http or https, and absent when empty.
fn public_url(
    get: &impl Fn(&str) -> Option<String>,
    name: &'static str,
) -> Result<Option<String>, ConfigError> {
    match get(name).map(|v| v.trim().trim_end_matches('/').to_owned()) {
        None => Ok(None),
        Some(v) if v.is_empty() => Ok(None),
        Some(v) if v.starts_with("http://") || v.starts_with("https://") => Ok(Some(v)),
        Some(v) => Err(ConfigError::Invalid(name, format!("expected an http(s) URL, got {v}"))),
    }
}
```

(If `get` in `from_lookup` is not `Fn(&str) -> Option<String>`, give `public_url` the same parameter type `from_lookup` hands its other helpers — `mail_config(&get, …)` is the model.) Add `public_api_url,` and `print_recheck: PRINT_RECHECK,` to the `Config { … }` literal in `from_lookup`, and `public_api_url: None,` and `print_recheck: PRINT_RECHECK,` to the literal in `Config::for_tests`.

- [ ] **Step 4: The refund**

In `api/src/mail/limit.rs`, `impl IpLimiter`, after `hit_at`:

```rust
    /// Gives back `key`'s most recent hit. For a limit on WRONG attempts that must still count
    /// every attempt atomically: count first with [`IpLimiter::hit`], refund when it was right.
    pub fn refund(&self, key: &str) {
        let mut map = self.hits.lock().expect("the limiter map");
        if let Some(hits) = map.get_mut(key) {
            hits.pop_back();
        }
    }
```

- [ ] **Step 5: Run them and see them pass**

```bash
git add api/src/config.rs api/src/mail/limit.rs && git commit -m "feat(api): TALDRO_PUBLIC_API_URL, the print re-check, IpLimiter::refund" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib config::tests mail::limit::tests; echo "EXIT=$?"'
```

Expected `EXIT=0` (the whole `config::tests` module, so the refactor of `TALDRO_PUBLIC_UI_URL` is covered by its existing tests).

- [ ] **Step 6: The mutations**

Not must-run. `public_url` returning `Ok(None)` for every value breaks `the_public_api_url_is_optional_and_loses_its_trailing_slash` at the first `assert_eq!`; `refund` doing nothing breaks `a_refund_gives_back_the_last_hit` at the third `hit_at(…).unwrap()`.

---

## Task 5: The tables — `0016_label_printers.sql`

**Files:**
- Create: `api/migrations/0016_label_printers.sql`, `api/tests/printing_schema.rs`
- Branch: `feat/printers-api`

- [ ] **Step 1: Check the number is free**

```bash
git fetch origin && git ls-tree --name-only origin/main api/migrations/ | tail -3
```

Expected: the last line is `api/migrations/0015_ai_usage_spender.sql`. If a `0016_*` exists, use the next free number for the file below and in every command of this task.

- [ ] **Step 2: The failing test — cascade and one default**

Create `api/tests/printing_schema.rs`:

```rust
//! The four printing tables (label printers plan, task 5): an inventory takes all of its printing
//! with it, and an inventory has at most one default printer.

mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use uuid::Uuid;

async fn one_of_each(pool: &PgPool, inv: Uuid, user: Uuid) -> (Uuid, Uuid) {
    let agent = Uuid::now_v7();
    let printer = Uuid::now_v7();
    sqlx::query(
        "insert into print_pairings (id, inventory_id, code_hash, created_by, expires_at)
         values ($1, $2, $3, $4, now() + interval '10 minutes')",
    )
    .bind(Uuid::now_v7())
    .bind(inv)
    .bind(Uuid::now_v7().as_bytes().to_vec())
    .bind(user)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into print_agents (id, inventory_id, name, credential_hash, version)
         values ($1, $2, 'pi', $3, '0.18.0')",
    )
    .bind(agent)
    .bind(inv)
    .bind(Uuid::now_v7().as_bytes().to_vec())
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default)
         values ($1, $2, $3, 'QL700', 'QL700', true)",
    )
    .bind(printer)
    .bind(inv)
    .bind(agent)
    .execute(pool)
    .await
    .unwrap();
    sqlx::query(
        "insert into print_jobs (id, inventory_id, printer_id, created_by, options, media, pdf)
         values ($1, $2, $3, $4, '{}', '{}', '\\x25504446')",
    )
    .bind(Uuid::now_v7())
    .bind(inv)
    .bind(printer)
    .bind(user)
    .execute(pool)
    .await
    .unwrap();
    (agent, printer)
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(&format!("select count(*) from {table}"))
        .fetch_one(pool)
        .await
        .unwrap()
}

#[sqlx::test]
async fn deleting_an_inventory_deletes_its_printing(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Workshop").await;
    one_of_each(&pool, other, owner.user_id).await;
    one_of_each(&pool, owner.inventory_id, owner.user_id).await;
    app.delete(&format!("/inventories/{other}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    for table in ["print_pairings", "print_agents", "printers", "print_jobs"] {
        assert_eq!(count(&pool, table).await, 1, "{table}: the other inventory's row is gone, this one's stays");
    }
}

#[sqlx::test]
async fn an_inventory_has_one_default_printer_at_most(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let (agent, _) = one_of_each(&pool, owner.inventory_id, owner.user_id).await;
    let second = sqlx::query(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default)
         values ($1, $2, $3, 'Dymo', 'Dymo', true)",
    )
    .bind(Uuid::now_v7())
    .bind(owner.inventory_id)
    .bind(agent)
    .execute(&pool)
    .await;
    assert!(second.is_err(), "two defaults in one inventory");
}
```

- [ ] **Step 3: Run it and see it fail**

```bash
git add api/tests/printing_schema.rs && git commit -m "test(api): the printing tables cascade and hold one default" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_schema; echo "EXIT=$?"'
```

Expected: both tests FAIL at the first insert with `relation "print_pairings" does not exist`, `EXIT=100`.

- [ ] **Step 4: The migration**

Create `api/migrations/0016_label_printers.sql`:

```sql
-- Label printers (docs/superpowers/specs/2026-09-28-label-printers-design.md, *Data*).
--
-- Additive: four new tables and nothing else. The previous release never reads or writes them, so
-- it keeps working through the rolling deploy; no existing table gains a column or a constraint.
-- `0015_ai_usage_spender.sql` is the highest on main; 0004 stays reserved.
--
-- Every row belongs to one inventory and goes with it (`on delete cascade`). The ids are uuid v7,
-- made by the API.

-- A pairing code, single use, ten minutes. Only its SHA-256 is stored.
create table print_pairings (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    code_hash bytea not null unique,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    used_at timestamptz
);

-- A paired print agent. `credential_hash` is the SHA-256 of its `tpa_` credential; a revoked
-- agent is refused at once and deleted by the sweep 30 days later. `queues` is its last report.
create table print_agents (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    name text not null,
    credential_hash bytea not null unique,
    version text not null,
    queues jsonb not null default '[]',
    created_at timestamptz not null default now(),
    last_seen_at timestamptz,
    revoked_at timestamptz
);
create index print_agents_inventory on print_agents (inventory_id);

-- A printer: one queue of one agent. `media_*` mirror the agent's latest report (source `printer`
-- or `cups`); `manual_media` is the owner's choice, used only while the report has none.
-- `media_length_mm` is null for a continuous roll.
create table printers (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    agent_id uuid not null references print_agents (id) on delete cascade,
    queue text not null,
    name text not null,
    is_default boolean not null default false,
    content text not null default 'qr_and_number'
        check (content in ('qr_and_number', 'qr_only', 'number_only')),
    show_name boolean not null default true,
    media_width_mm real,
    media_length_mm real,
    media_kind text check (media_kind in ('continuous', 'die_cut')),
    media_source text check (media_source in ('printer', 'cups')),
    manual_media jsonb,
    created_at timestamptz not null default now(),
    unique (agent_id, queue)
);
create unique index printers_one_default on printers (inventory_id) where is_default;

-- A print job. `pdf` and `options.label` are dropped when it is printed, failed or cancelled; the
-- row is deleted 30 days after it finished. `item_id` is null for a test print.
create table print_jobs (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    printer_id uuid not null references printers (id) on delete cascade,
    item_id uuid references items (id) on delete cascade,
    created_by uuid references users (id) on delete set null,
    state text not null default 'waiting'
        check (state in ('waiting', 'sent', 'printed', 'failed', 'cancelled')),
    options jsonb not null,
    media jsonb not null,
    pdf bytea,
    reason text,
    created_at timestamptz not null default now(),
    sent_at timestamptz,
    finished_at timestamptz
);
create index print_jobs_queue on print_jobs (printer_id, state, created_at);
create index print_jobs_waiting on print_jobs (inventory_id) where state = 'waiting';
```

- [ ] **Step 5: Run it and see it pass**

```bash
git add api/migrations/0016_label_printers.sql && git commit -m "feat(api): the label printing tables" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_schema --test db; echo "EXIT=$?"'
```

Expected `EXIT=0`. (`tests/db.rs` applies every migration to a fresh database; if it pins the migration count, it gains one.)

- [ ] **Step 6: The mutation**

Not must-run (a schema mutation): `on delete cascade` → `on delete restrict` on `print_jobs.inventory_id` makes the inventory delete fail with a foreign-key violation, so `app.delete(…).expect(StatusCode::NO_CONTENT)` panics in `deleting_an_inventory_deletes_its_printing`.

---

## Task 6: The font — DejaVu Sans 2.37, measured and outlined

**Files:**
- Create: `api/assets/fonts/DejaVuSans.ttf`, `api/assets/fonts/LICENSE-DejaVu.txt`, `api/assets/fonts/SHA256SUMS`, `api/src/labels/mod.rs`, `api/src/labels/font.rs`
- Modify: `api/Cargo.toml`, `api/Cargo.lock`, `api/src/lib.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/labels/font.rs
pub static DEJAVU: &[u8];
pub fn face() -> &'static ttf_parser::Face<'static>
pub fn cap_ratio() -> f32        // cap height / em
pub fn ascent_ratio() -> f32     // ascender / em
pub fn descent_ratio() -> f32    // |descender| / em
pub fn width_em(s: &str) -> Option<f32>
pub fn settable(s: &str) -> bool
pub enum Seg { Move(f32, f32), Line(f32, f32), Cubic(f32, f32, f32, f32, f32, f32), Close }
pub struct Path(pub Vec<Seg>);
pub fn outline(s: &str) -> Path  // em units, origin on the baseline at the left
```

- [ ] **Step 1: Fetch the font on the build host and bring it back**

```bash
w0-build feat/printers-api 'rm -rf /tmp/dejavu && mkdir -p /tmp/dejavu && cd /tmp/dejavu && curl -fsSLO https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.tar.bz2 && tar xjf dejavu-fonts-ttf-2.37.tar.bz2 && sha256sum dejavu-fonts-ttf-2.37.tar.bz2 dejavu-fonts-ttf-2.37/ttf/DejaVuSans.ttf dejavu-fonts-ttf-2.37/LICENSE && sha256sum /usr/share/fonts/truetype/dejavu/DejaVuSans.ttf; echo "EXIT=$?"'
mkdir -p api/assets/fonts
scp w0:/tmp/dejavu/dejavu-fonts-ttf-2.37/ttf/DejaVuSans.ttf api/assets/fonts/DejaVuSans.ttf
scp w0:/tmp/dejavu/dejavu-fonts-ttf-2.37/LICENSE api/assets/fonts/LICENSE-DejaVu.txt
```

Expected `EXIT=0` (the last `sha256sum` may fail if w0 has no `fonts-dejavu-core`; then `EXIT` is non-zero only for that line — rerun without it). When Debian's copy exists, its hash equals the release's (Debian ships 2.37 unmodified); a difference is reported and the release's file is kept.

- [ ] **Step 2: Record the hashes**

Create `api/assets/fonts/SHA256SUMS` with the three lines `sha256sum` printed, rewritten to the committed names:

```text
<hash of the tarball>  dejavu-fonts-ttf-2.37.tar.bz2 (https://github.com/dejavu-fonts/dejavu-fonts/releases/tag/version_2_37)
<hash of DejaVuSans.ttf>  DejaVuSans.ttf
<hash of LICENSE>  LICENSE-DejaVu.txt
```

- [ ] **Step 3: The dependencies**

In `api/Cargo.toml` `[dependencies]`, in alphabetical place:

```toml
# One PDF page per label (label printers plan, decided question 7): rectangles and filled paths,
# nothing else. typst's low-level writer; MIT OR Apache-2.0, no dependencies of note.
pdf-writer = "0.13"
# The label's QR code. No default features: without `image` and `svg` it depends on nothing.
# MIT OR Apache-2.0.
qrcode = { version = "0.14", default-features = false }
# Advances and glyph outlines of the embedded DejaVu Sans: the label's text is drawn as paths, so
# no font is embedded in any PDF. Zero dependencies; MIT OR Apache-2.0.
ttf-parser = "0.25"
```

and in `[dev-dependencies]`:

```toml
# Decodes the QR code of every rendered label back to its link (label printers plan, decided
# question 7): a pure-Rust decoder, so the check needs no JVM and no C++ build. MIT OR Apache-2.0.
rqrr = "0.9"
```

- [ ] **Step 4: The failing tests**

Create `api/src/labels/mod.rs`:

```rust
//! Labels for label printers (spec *Automatic label fit*): one PDF page at the exact size of what
//! is loaded. `fit` decides where everything goes, `font` measures and outlines the text, `pdf`
//! writes the page. Nothing here reads the database.

pub mod font;
```

In `api/src/lib.rs`, after `pub mod items;` add `pub mod labels;`.

Create `api/src/labels/font.rs` with only the tests first:

```rust
//! DejaVu Sans 2.37, embedded (label printers plan, decided question 8).

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_embedded_font_is_dejavu_sans_2_37() {
        let family = face()
            .names()
            .into_iter()
            .find(|n| n.name_id == ttf_parser::name_id::FAMILY && n.is_unicode())
            .and_then(|n| n.to_string());
        assert_eq!(family.as_deref(), Some("DejaVu Sans"));
        let version = face()
            .names()
            .into_iter()
            .find(|n| n.name_id == ttf_parser::name_id::VERSION && n.is_unicode())
            .and_then(|n| n.to_string())
            .unwrap_or_default();
        assert!(version.contains("2.37"), "{version}");
        assert!((cap_ratio() - 1493.0 / 2048.0).abs() < 1e-3, "{}", cap_ratio());
        assert!(ascent_ratio() + descent_ratio() < 1.2, "a line of 1.2 em holds the ink");
    }

    #[test]
    fn umlauts_greek_and_cyrillic_are_settable() {
        for s in ["Bohrmaschine, Größe 3", "Κατσαβίδι", "Отвёртка", "Café – «ça»", "000-042"] {
            assert!(settable(s), "{s}");
        }
    }

    /// Mutation (MP20): `script_ok` returning `true` -> Arabic and Hebrew, which DejaVu Sans DOES
    /// have glyphs for, become settable and the second and third assertions fail. (CJK and emoji
    /// have no glyph here and stay unsettable either way, so they alone would not catch it.)
    #[test]
    fn other_scripts_fall_back_to_the_number() {
        assert!(!settable("電動ドリル"));
        assert!(!settable("مثقاب كهربائي"));
        assert!(!settable("מקדחה"));
        assert!(!settable("Drill 🔧"));
    }

    #[test]
    fn widths_are_proportional_and_empty_is_zero() {
        assert_eq!(width_em(""), Some(0.0));
        assert!(width_em("iiii").unwrap() < width_em("WWWW").unwrap());
        assert!(width_em("電").is_none(), "no glyph, no width");
    }

    #[test]
    fn an_outline_has_ink_for_letters_and_none_for_a_space() {
        assert!(outline(" ").0.is_empty(), "a space has no ink");
        let a = outline("A");
        assert!(a.0.iter().any(|s| matches!(s, Seg::Move(..))));
        assert!(a.0.iter().any(|s| matches!(s, Seg::Close)));
        let two = outline("AA");
        let max_x = |p: &Path| {
            p.0.iter()
                .filter_map(|s| match s {
                    Seg::Move(x, _) | Seg::Line(x, _) | Seg::Cubic(_, _, _, _, x, _) => Some(*x),
                    Seg::Close => None,
                })
                .fold(f32::MIN, f32::max)
        };
        assert!(max_x(&two) > max_x(&a) + 0.5, "the second glyph is advanced");
    }
}
```

```bash
git add api/assets/fonts api/Cargo.toml api/src/labels/mod.rs api/src/labels/font.rs api/src/lib.rs
git commit -m "test(api): the embedded label font" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels::font; echo "EXIT=$?"'
```

Expected: compile errors (`cannot find function 'face'`, `'settable'`, …), `EXIT=101`. The build updates `api/Cargo.lock` on the build host; Step 6 brings it back.

- [ ] **Step 5: The font module**

Replace `api/src/labels/font.rs`'s first line with the module, keeping the tests at the bottom:

```rust
//! DejaVu Sans 2.37, embedded (label printers plan, decided question 8). Measures text and hands
//! out glyph outlines; the PDF draws them as filled paths, so no font object is ever embedded.

use std::sync::LazyLock;

use ttf_parser::{Face, OutlineBuilder};

pub static DEJAVU: &[u8] = include_bytes!("../../assets/fonts/DejaVuSans.ttf");

static FACE: LazyLock<Face<'static>> =
    LazyLock::new(|| Face::parse(DEJAVU, 0).expect("the embedded DejaVu Sans parses"));

pub fn face() -> &'static Face<'static> {
    &FACE
}

fn per_em(units: f32) -> f32 {
    units / f32::from(face().units_per_em())
}

/// Cap height over the em: `1493 / 2048` for DejaVu Sans.
pub fn cap_ratio() -> f32 {
    per_em(f32::from(face().capital_height().unwrap_or(1493)))
}

pub fn ascent_ratio() -> f32 {
    per_em(f32::from(face().ascender()))
}

pub fn descent_ratio() -> f32 {
    per_em(f32::from(face().descender()).abs())
}

/// The width of `s` in ems, or `None` when a character has no glyph.
pub fn width_em(s: &str) -> Option<f32> {
    let f = face();
    let mut w = 0.0;
    for c in s.chars() {
        let g = f.glyph_index(c)?;
        w += per_em(f32::from(f.glyph_hor_advance(g).unwrap_or(0)));
    }
    Some(w)
}

/// Whether `s` can be set: every character is Latin, Greek or Cyrillic (or their punctuation,
/// digits and currency signs) and has a glyph. Anything else falls back to the number.
pub fn settable(s: &str) -> bool {
    s.chars().all(|c| script_ok(c) && face().glyph_index(c).is_some())
}

fn script_ok(c: char) -> bool {
    matches!(c as u32,
        0x0020..=0x007E            // Basic Latin
        | 0x00A0..=0x024F          // Latin-1 Supplement, Latin Extended-A and -B
        | 0x1E00..=0x1EFF          // Latin Extended Additional
        | 0x0370..=0x03FF          // Greek and Coptic
        | 0x1F00..=0x1FFF          // Greek Extended
        | 0x0400..=0x052F          // Cyrillic, Cyrillic Supplement
        | 0x2010..=0x2027          // dashes, quotation marks, the ellipsis
        | 0x2030..=0x205E          // per mille, guillemets and other punctuation
        | 0x20A0..=0x20C0)         // currency signs
}

/// One path segment, in ems, origin on the baseline at the start of the run.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Seg {
    Move(f32, f32),
    Line(f32, f32),
    Cubic(f32, f32, f32, f32, f32, f32),
    Close,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Path(pub Vec<Seg>);

struct Builder {
    path: Vec<Seg>,
    x0: f32,
    last: (f32, f32),
}

impl Builder {
    fn at(&self, x: f32, y: f32) -> (f32, f32) {
        (self.x0 + per_em(x), per_em(y))
    }
}

impl OutlineBuilder for Builder {
    fn move_to(&mut self, x: f32, y: f32) {
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Move(p.0, p.1));
    }
    fn line_to(&mut self, x: f32, y: f32) {
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Line(p.0, p.1));
    }
    /// TrueType outlines are quadratic; PDF has cubics only. The exact elevation:
    /// c1 = p0 + 2/3 (q - p0), c2 = p + 2/3 (q - p).
    fn quad_to(&mut self, x1: f32, y1: f32, x: f32, y: f32) {
        let q = self.at(x1, y1);
        let p = self.at(x, y);
        let p0 = self.last;
        let c1 = (p0.0 + 2.0 / 3.0 * (q.0 - p0.0), p0.1 + 2.0 / 3.0 * (q.1 - p0.1));
        let c2 = (p.0 + 2.0 / 3.0 * (q.0 - p.0), p.1 + 2.0 / 3.0 * (q.1 - p.1));
        self.last = p;
        self.path.push(Seg::Cubic(c1.0, c1.1, c2.0, c2.1, p.0, p.1));
    }
    fn curve_to(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, x: f32, y: f32) {
        let c1 = self.at(x1, y1);
        let c2 = self.at(x2, y2);
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Cubic(c1.0, c1.1, c2.0, c2.1, p.0, p.1));
    }
    fn close(&mut self) {
        self.path.push(Seg::Close);
    }
}

/// The outlines of `s`, one glyph after another by their advances. Characters without a glyph
/// are skipped (a caller checks [`settable`] first).
pub fn outline(s: &str) -> Path {
    let f = face();
    let mut b = Builder { path: Vec::new(), x0: 0.0, last: (0.0, 0.0) };
    for c in s.chars() {
        let Some(g) = f.glyph_index(c) else { continue };
        f.outline_glyph(g, &mut b);
        b.x0 += per_em(f32::from(f.glyph_hor_advance(g).unwrap_or(0)));
    }
    Path(b.path)
}
```

- [ ] **Step 6: Run them and see them pass, and bring the lock file back**

```bash
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels::font && git diff Cargo.lock > /tmp/printers-lock.diff; echo "EXIT=$?"'
scp w0:/tmp/printers-lock.diff /tmp/printers-lock.diff && git apply /tmp/printers-lock.diff && rm /tmp/printers-lock.diff
git add api/Cargo.lock api/src/labels/font.rs && git commit -m "feat(api): DejaVu Sans for labels -- widths, coverage, outlines" && git push
w0-build feat/printers-api 'cd api && cargo deny --config ../deny.toml check licenses bans sources && cargo nextest run --lib labels::font; echo "EXIT=$?"'
```

Expected `EXIT=0`, five tests passed; `cargo deny` reports no licence outside the allow list for `pdf-writer`, `qrcode`, `ttf-parser`, `rqrr` and whatever they pull.

- [ ] **Step 7: The mutation**

MP20 (not must-run): `fn script_ok(c: char) -> bool { let _ = c; true }` breaks `other_scripts_fall_back_to_the_number` at the Arabic assertion — DejaVu Sans has Arabic and Hebrew glyphs, so only `script_ok` keeps them out.

---

## Task 7: The fit — orientation, the QR floor, text shrink and ellipsis

**Files:**
- Create: `api/src/labels/fit.rs`
- Modify: `api/src/labels/mod.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/labels/mod.rs
pub struct LabelText { pub link: String, pub primary: String, pub primary_is_number: bool, pub name: Option<String> }
pub struct Options { pub content: LabelContent, pub show_name: bool, pub large: bool }
// api/src/labels/fit.rs — the constants of decided question 9, and
pub struct TooSmall;
pub struct Qr { pub x: f32, pub y: f32, pub box_mm: f32, pub modules: usize, pub dark: Vec<bool> }   // module_mm(), symbol_mm()
pub struct Line { pub text: String, pub x: f32, pub baseline: f32, pub cap: f32, pub width: f32 }     // top(), bottom()
pub struct Area { pub x: f32, pub y: f32, pub w: f32, pub h: f32 }
pub struct Layout { pub page_w: f32, pub page_h: f32, pub canvas_w: f32, pub canvas_h: f32, pub rotated: bool,
                    pub qr: Option<Qr>, pub lines: Vec<Line>, pub text_area: Option<Area> }
pub fn layout(media: &Media, opts: &Options, text: &LabelText) -> Result<Layout, TooSmall>
pub fn fit_text(w: f32, h: f32, text: &LabelText, show_name: bool, cap_max: f32) -> Result<Vec<(String, f32)>, TooSmall>
pub fn wrap(s: &str, w: f32, cap: f32) -> Vec<String>
pub fn ellipsize(s: &str, w: f32, cap: f32) -> Option<String>
pub fn force_ellipsis(s: &str, w: f32, cap: f32) -> Option<String>
pub fn em(cap: f32) -> f32; pub fn line_h(cap: f32) -> f32; pub fn box_min(modules: usize) -> f32
```

- [ ] **Step 1: The failing tests**

In `api/src/labels/mod.rs`, add after `pub mod font;`:

```rust
pub mod fit;

use serde::{Deserialize, Serialize};

use crate::printing::dto::LabelContent;

/// The words and the link of one label, decided by the caller (the printing module): `primary` is
/// the item's number, or its name when it has none; `name` is shown under a number only.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct LabelText {
    pub link: String,
    pub primary: String,
    pub primary_is_number: bool,
    pub name: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Options {
    pub content: LabelContent,
    pub show_name: bool,
    pub large: bool,
}
```

Create `api/src/labels/fit.rs` with the tests first (the module body follows in Step 3):

```rust
#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::printing::dto::{LabelContent, Media, MediaKind};

    /// `https://ui.taldro.com/t/` and a generated tag: 43 bytes, QR version 4 at level M.
    pub(crate) const LINK: &str = "https://ui.taldro.com/t/tt-abcdefghijklmn23";

    pub(crate) fn roll(w: f32) -> Media {
        Media { width_mm: w, length_mm: None, kind: MediaKind::Continuous }
    }

    pub(crate) fn die(w: f32, l: f32) -> Media {
        Media { width_mm: w, length_mm: Some(l), kind: MediaKind::DieCut }
    }

    /// The manual list of the spec (*Automatic label fit*, 3).
    pub(crate) fn stocks() -> Vec<(&'static str, Media)> {
        vec![
            ("Brother DK 62 mm continuous", roll(62.0)),
            ("Brother DK 29 × 90 mm", die(29.0, 90.0)),
            ("Brother DK 12 mm continuous", roll(12.0)),
            ("Dymo 11354, 57 × 32 mm", die(57.0, 32.0)),
            ("Dymo 99012, 36 × 89 mm", die(36.0, 89.0)),
            ("Dymo 99014, 54 × 101 mm", die(54.0, 101.0)),
            ("12 mm tape", roll(12.0)),
            ("19 mm tape", roll(19.0)),
            ("24 mm tape", roll(24.0)),
        ]
    }

    pub(crate) fn text(name: &str) -> LabelText {
        LabelText {
            link: LINK.to_owned(),
            primary: "000-042".to_owned(),
            primary_is_number: true,
            name: Some(name.to_owned()),
        }
    }

    pub(crate) fn every_option() -> Vec<Options> {
        let mut all = Vec::new();
        for content in [LabelContent::QrAndNumber, LabelContent::QrOnly, LabelContent::NumberOnly] {
            for large in [false, true] {
                for show_name in [true, false] {
                    all.push(Options { content, show_name, large });
                }
            }
        }
        all
    }

    pub(crate) fn assert_inside(l: &Layout, what: &str) {
        let eps = 1e-3;
        if let Some(q) = &l.qr {
            assert!(
                q.x >= -eps && q.y >= -eps && q.x + q.box_mm <= l.canvas_w + eps && q.y + q.box_mm <= l.canvas_h + eps,
                "{what}: the QR code leaves the label"
            );
            assert!(q.symbol_mm() + eps >= QR_MIN_SYMBOL_MM, "{what}: a {} mm QR code", q.symbol_mm());
        }
        if let Some(a) = l.text_area {
            assert!(
                a.x >= -eps && a.y >= -eps && a.x + a.w <= l.canvas_w + eps && a.y + a.h <= l.canvas_h + eps,
                "{what}: the text area leaves the label"
            );
            if let Some(q) = &l.qr {
                let apart = a.x >= q.x + q.box_mm - eps
                    || a.x + a.w <= q.x + eps
                    || a.y >= q.y + q.box_mm - eps
                    || a.y + a.h <= q.y + eps;
                assert!(apart, "{what}: text over the QR code");
            }
            for line in &l.lines {
                assert!(line.x >= a.x - eps && line.x + line.width <= a.x + a.w + eps, "{what}: {:?} overflows across", line.text);
                assert!(line.bottom() >= a.y - eps && line.top() <= a.y + a.h + eps, "{what}: {:?} overflows up or down", line.text);
                assert!(line.cap + eps >= CAP_MIN, "{what}: {:?} at {} mm", line.text, line.cap);
            }
        } else {
            assert!(l.lines.is_empty(), "{what}: lines without an area");
        }
    }

    #[test]
    fn every_stock_fits_or_is_refused_only_for_a_qr_code_on_12_mm() {
        for (name, media) in stocks() {
            for opts in every_option() {
                let what = format!("{name} {opts:?}");
                match layout(&media, &opts, &text("Akkuschrauber")) {
                    Ok(l) => {
                        assert!(media.width_mm > 12.5 || opts.content == LabelContent::NumberOnly, "{what}: a QR code on 12 mm");
                        assert!((l.page_w - media.width_mm).abs() < 1e-3, "{what}: page width {}", l.page_w);
                        match media.length_mm {
                            Some(len) => assert!((l.page_h - len).abs() < 1e-3, "{what}: page length {}", l.page_h),
                            None => assert!((CONT_MIN..=CONT_MAX).contains(&l.page_h), "{what}: chosen length {}", l.page_h),
                        }
                        assert_inside(&l, &what);
                        if opts.content != LabelContent::QrOnly {
                            assert_eq!(l.lines.first().map(|x| x.text.as_str()), Some("000-042"), "{what}");
                        }
                        assert_eq!(l.qr.is_some(), opts.content != LabelContent::NumberOnly, "{what}");
                    }
                    Err(TooSmall) => assert!(
                        media.width_mm < 12.5 && opts.content != LabelContent::NumberOnly,
                        "{what}: refused"
                    ),
                }
            }
        }
    }

    /// Mutation (MP15): `QR_MIN_SYMBOL_MM = 6.0` -> 12 mm tape holds a 7.5 mm box and the first
    /// assertion gets a layout instead of `TooSmall`.
    #[test]
    fn twelve_millimetre_stock_cannot_carry_a_qr_code() {
        let o = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        assert_eq!(layout(&roll(12.0), &o, &text("Drill")), Err(TooSmall));
        assert_eq!(layout(&roll(12.0), &Options { content: LabelContent::QrOnly, ..o }, &text("Drill")), Err(TooSmall));
        assert!(layout(&roll(12.0), &Options { content: LabelContent::NumberOnly, ..o }, &text("Drill")).is_ok());
        let tape = layout(&roll(19.0), &o, &text("Drill")).unwrap();
        assert!(tape.qr.unwrap().symbol_mm() >= 12.0);
    }

    /// Mutation (MP16): `HORIZONTAL_RATIO = 3.5` -> 29 × 90 (3.1) and 57 × 32 (1.78) become
    /// vertical and the first assertion fails.
    #[test]
    fn orientation_follows_the_shape() {
        let o = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        let t = text("Drill");
        let dk = layout(&die(29.0, 90.0), &o, &t).unwrap();
        assert!(dk.rotated, "29 × 90 is horizontal, drawn along its length");
        assert_eq!((dk.canvas_w, dk.canvas_h), (90.0, 29.0));
        let dymo = layout(&die(57.0, 32.0), &o, &t).unwrap();
        assert!(!dymo.rotated, "57 across the head is already the long side");
        let q = dymo.qr.clone().unwrap();
        assert!(dymo.lines[0].x >= q.x + q.box_mm, "QR left, text right");
        let near = layout(&die(40.0, 62.0), &o, &t).unwrap();
        let nq = near.qr.clone().unwrap();
        assert!(!near.rotated && near.lines[0].top() <= nq.y, "1.55: vertical, QR on top");
        let tape = layout(&roll(19.0), &o, &t).unwrap();
        assert!(tape.rotated, "tape is always along the feed");
        let wide = layout(&roll(62.0), &o, &t).unwrap();
        assert!(!wide.rotated);
        assert!((wide.page_h - 26.0).abs() < 1e-3, "a 24 mm code and a millimetre each side: {}", wide.page_h);
        let large = layout(&roll(62.0), &Options { large: true, ..o }, &t).unwrap();
        assert!((large.qr.unwrap().box_mm - 60.0).abs() < 1e-3, "Large: the full printable width");
    }

    /// Mutation (MP17): `force_ellipsis` returning `Some(s.to_owned())` -> the last line keeps its
    /// word without `…` and `ends_with('…')` fails; the wrapped lines themselves still fit.
    #[test]
    fn a_long_name_is_shortened_with_an_ellipsis_and_stays_in_its_box() {
        let o = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        let long = "Akku-Bohrschrauber mit zwei Ladegeräten, Koffer und einem vollständigen Satz Bits für jede Gelegenheit";
        let l = layout(&die(57.0, 32.0), &o, &text(long)).unwrap();
        assert_inside(&l, "57 × 32, a long name");
        assert!(l.lines.len() <= 1 + MAX_NAME_LINES);
        assert!(l.lines.last().unwrap().text.ends_with('…'), "{:?}", l.lines);
        assert!(l.lines[1..].iter().all(|x| (x.cap - CAP_MIN).abs() < 1e-3), "shrunk to the floor first");
    }

    #[test]
    fn a_short_name_keeps_its_size() {
        let o = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        let l = layout(&die(29.0, 90.0), &o, &text("Drill")).unwrap();
        assert_eq!(l.lines.len(), 2);
        assert!((l.lines[1].cap - NAME_SCALE * l.lines[0].cap).abs() < 1e-3, "{:?}", l.lines);
    }

    #[test]
    fn a_number_is_never_shortened() {
        let o = Options { content: LabelContent::NumberOnly, show_name: false, large: false };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "SHELF-0000000000000000000042".to_owned(),
            primary_is_number: true,
            name: None,
        };
        assert_eq!(layout(&die(29.0, 20.0), &o, &t), Err(TooSmall));
    }

    #[test]
    fn a_name_that_cannot_be_set_is_dropped_and_leaves_the_code() {
        let o = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        let l = layout(&roll(62.0), &o, &text("電動ドリル")).unwrap();
        assert_eq!(l.lines.iter().map(|x| x.text.as_str()).collect::<Vec<_>>(), ["000-042"]);
        let unnumbered = LabelText { link: LINK.to_owned(), primary: "電動ドリル".to_owned(), primary_is_number: false, name: None };
        let l = layout(&roll(62.0), &o, &unnumbered).unwrap();
        assert!(l.lines.is_empty() && l.qr.is_some());
        assert_eq!(layout(&roll(62.0), &Options { content: LabelContent::NumberOnly, ..o }, &unnumbered), Err(TooSmall));
    }

    #[test]
    fn a_name_as_first_line_is_shortened_not_refused() {
        let o = Options { content: LabelContent::NumberOnly, show_name: true, large: false };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "Werkzeugkoffer mit Schraubendrehern und Bits".to_owned(),
            primary_is_number: false,
            name: None,
        };
        let l = layout(&die(29.0, 20.0), &o, &t).unwrap();
        assert!(l.lines[0].text.ends_with('…'));
        assert_inside(&l, "29 × 20, a long name as first line");
    }
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/src/labels/mod.rs api/src/labels/fit.rs && git commit -m "test(api): the label fit -- stocks, orientation, the QR floor, shrink and ellipsis" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels::fit; echo "EXIT=$?"'
```

Expected: compile errors (`cannot find function 'layout'`, `cannot find type 'Layout'`, the constants), `EXIT=101`.

- [ ] **Step 3: The fit**

Add `pub mod fit;` is already in `mod.rs`. Put the module body above the tests in `api/src/labels/fit.rs`:

```rust
//! Where everything goes on a label. Decided question 9 of
//! docs/superpowers/plans/2026-09-28-label-printers.md is normative for every number here; the
//! tests below are tables over the spec's stock list.
//!
//! Coordinates are millimetres with the origin at the bottom left of the CANVAS: the label as it
//! is read. A horizontal layout on a label that is fed long edge first is drawn on a canvas turned
//! a quarter against the page, and `pdf::write` rotates it back (`rotated`).

use super::{LabelText, Options, font};
use crate::printing::dto::{LabelContent, Media, MediaKind};

pub const PAD: f32 = 1.0;
pub const GAP: f32 = 1.5;
pub const QR_MIN_SYMBOL_MM: f32 = 12.0;
pub const QUIET: usize = 4;
pub const QR_DEFAULT_BOX: f32 = 24.0;
pub const NARROW: f32 = 24.0;
pub const HORIZONTAL_RATIO: f32 = 1.6;
pub const VERTICAL_QR_SHARE: f32 = 0.7;
pub const MIN_TEXT_W: f32 = 10.0;
pub const CAP_MIN: f32 = 2.5;
pub const CAP_MAX: f32 = 8.0;
pub const CAP_MAX_LARGE: f32 = 12.0;
pub const NAME_SCALE: f32 = 0.8;
pub const NAME_STEP: f32 = 0.25;
pub const MAX_NAME_LINES: usize = 2;
pub const LINE: f32 = 1.2;
pub const CONT_MIN: f32 = 20.0;
pub const CONT_MAX: f32 = 120.0;
/// The first line's share of the height when a name follows it.
const FIRST_SHARE: f32 = 0.55;
const EPS: f32 = 1e-4;

/// The loaded labels cannot hold what was asked at a readable size.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TooSmall;

#[derive(Debug, Clone, PartialEq)]
pub struct Qr {
    /// The bottom left of the QR box (symbol and quiet zone).
    pub x: f32,
    pub y: f32,
    pub box_mm: f32,
    pub modules: usize,
    /// Row-major, row 0 at the top.
    pub dark: Vec<bool>,
}

impl Qr {
    pub fn module_mm(&self) -> f32 {
        self.box_mm / (self.modules + 2 * QUIET) as f32
    }

    pub fn symbol_mm(&self) -> f32 {
        self.module_mm() * self.modules as f32
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    pub text: String,
    pub x: f32,
    pub baseline: f32,
    pub cap: f32,
    pub width: f32,
}

impl Line {
    pub fn top(&self) -> f32 {
        self.baseline + font::ascent_ratio() * em(self.cap)
    }

    pub fn bottom(&self) -> f32 {
        self.baseline - font::descent_ratio() * em(self.cap)
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Area {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Layout {
    /// The PDF page: across the feed, and along it.
    pub page_w: f32,
    pub page_h: f32,
    pub canvas_w: f32,
    pub canvas_h: f32,
    pub rotated: bool,
    pub qr: Option<Qr>,
    pub lines: Vec<Line>,
    pub text_area: Option<Area>,
}

impl Layout {
    fn blank(page_w: f32, page_h: f32, canvas_w: f32, canvas_h: f32, rotated: bool) -> Layout {
        Layout { page_w, page_h, canvas_w, canvas_h, rotated, qr: None, lines: Vec::new(), text_area: None }
    }

    /// The lines as a block centred vertically in `area`; left-aligned, or centred.
    fn set_text(&mut self, area: Area, lines: Vec<(String, f32)>, centred: bool) {
        if lines.is_empty() {
            return;
        }
        let total: f32 = lines.iter().map(|(_, c)| line_h(*c)).sum();
        let mut top = area.y + area.h - (area.h - total).max(0.0) / 2.0;
        let inked = font::ascent_ratio() + font::descent_ratio();
        self.lines = lines
            .into_iter()
            .map(|(text, cap)| {
                let e = em(cap);
                let baseline = top - (line_h(cap) - inked * e) / 2.0 - font::ascent_ratio() * e;
                top -= line_h(cap);
                let width = text_w(&text, cap);
                let x = if centred { area.x + (area.w - width) / 2.0 } else { area.x };
                Line { text, x, baseline, cap, width }
            })
            .collect();
        self.text_area = Some(area);
    }
}

pub fn em(cap: f32) -> f32 {
    cap / font::cap_ratio()
}

pub fn line_h(cap: f32) -> f32 {
    LINE * em(cap)
}

fn text_w(s: &str, cap: f32) -> f32 {
    font::width_em(s).map_or(f32::INFINITY, |w| w * em(cap))
}

fn block_h(lines: &[(String, f32)]) -> f32 {
    lines.iter().map(|(_, c)| line_h(*c)).sum()
}

/// The smallest QR box whose symbol is `QR_MIN_SYMBOL_MM`.
pub fn box_min(modules: usize) -> f32 {
    QR_MIN_SYMBOL_MM * (modules + 2 * QUIET) as f32 / modules as f32
}

fn qr_code(link: &str) -> (usize, Vec<bool>) {
    let code = qrcode::QrCode::with_error_correction_level(link.as_bytes(), qrcode::EcLevel::M)
        .expect("a link of a few dozen bytes fits a QR code");
    let n = code.width();
    let dark = code.to_colors().into_iter().map(|c| c == qrcode::Color::Dark).collect();
    (n, dark)
}

/// Greedy word wrap into width `w`; a word wider than `w` is broken between characters.
pub fn wrap(s: &str, w: f32, cap: f32) -> Vec<String> {
    let mut lines = Vec::new();
    let mut cur = String::new();
    for word in s.split_whitespace() {
        let candidate = if cur.is_empty() { word.to_owned() } else { format!("{cur} {word}") };
        if text_w(&candidate, cap) <= w {
            cur = candidate;
            continue;
        }
        if !cur.is_empty() {
            lines.push(std::mem::take(&mut cur));
        }
        if text_w(word, cap) <= w {
            cur = word.to_owned();
            continue;
        }
        for ch in word.chars() {
            let mut next = cur.clone();
            next.push(ch);
            if cur.is_empty() || text_w(&next, cap) <= w {
                cur = next;
            } else {
                lines.push(std::mem::replace(&mut cur, ch.to_string()));
            }
        }
    }
    if !cur.is_empty() {
        lines.push(cur);
    }
    lines
}

/// `s` if it fits, else [`force_ellipsis`].
pub fn ellipsize(s: &str, w: f32, cap: f32) -> Option<String> {
    if text_w(s, cap) <= w { Some(s.to_owned()) } else { force_ellipsis(s, w, cap) }
}

/// `s` shortened until it and `…` fit, or `None` when not even one character does.
pub fn force_ellipsis(s: &str, w: f32, cap: f32) -> Option<String> {
    let mut chars: Vec<char> = s.trim_end().chars().collect();
    while !chars.is_empty() {
        let candidate = format!("{}…", chars.iter().collect::<String>().trim_end());
        if text_w(&candidate, cap) <= w {
            return Some(candidate);
        }
        chars.pop();
    }
    None
}

/// The lines of a `w × h` text area, as `(text, cap height)`: the first line, then the name.
pub fn fit_text(
    w: f32,
    h: f32,
    text: &LabelText,
    show_name: bool,
    cap_max: f32,
) -> Result<Vec<(String, f32)>, TooSmall> {
    if !font::settable(&text.primary) {
        return Ok(Vec::new());
    }
    let cr = font::cap_ratio();
    let name = if show_name && text.primary_is_number {
        text.name.as_deref().filter(|n| font::settable(n))
    } else {
        None
    };
    let share = if name.is_some() { FIRST_SHARE * h } else { h };
    let mut cap = cap_max.min(share * cr / LINE);
    let wem = font::width_em(&text.primary).unwrap_or(f32::INFINITY);
    if wem > 0.0 {
        cap = cap.min(w * cr / wem);
    }
    let mut lines = Vec::new();
    if cap + EPS < CAP_MIN {
        if text.primary_is_number || line_h(CAP_MIN) > h + EPS {
            return Err(TooSmall);
        }
        lines.push((ellipsize(&text.primary, w, CAP_MIN).ok_or(TooSmall)?, CAP_MIN));
    } else {
        lines.push((text.primary.clone(), cap));
    }
    let Some(name) = name else { return Ok(lines) };
    let rest = h - line_h(lines[0].1);
    let fits = |c: f32| ((rest / line_h(c) + EPS).floor() as usize).min(MAX_NAME_LINES);
    let mut c = (NAME_SCALE * lines[0].1).min(cap_max);
    while c + EPS >= CAP_MIN {
        let max = fits(c);
        if max > 0 {
            let wrapped = wrap(name, w, c);
            if wrapped.len() <= max {
                lines.extend(wrapped.into_iter().map(|l| (l, c)));
                return Ok(lines);
            }
        }
        c -= NAME_STEP;
    }
    let max = fits(CAP_MIN);
    if max == 0 {
        return Ok(lines);
    }
    let mut wrapped = wrap(name, w, CAP_MIN);
    if wrapped.len() > max {
        wrapped.truncate(max);
        let last = wrapped.pop().expect("max is at least 1");
        match force_ellipsis(&last, w, CAP_MIN) {
            Some(end) => wrapped.push(end),
            None if wrapped.is_empty() => return Ok(lines),
            None => {}
        }
    }
    lines.extend(wrapped.into_iter().map(|l| (l, CAP_MIN)));
    Ok(lines)
}

struct Ctx<'a> {
    opts: Options,
    text: &'a LabelText,
    modules: usize,
    dark: Vec<bool>,
    min_box: f32,
    cap_max: f32,
}

impl Ctx<'_> {
    fn wants_qr(&self) -> bool {
        self.opts.content != LabelContent::NumberOnly
    }

    fn wants_text(&self) -> bool {
        self.opts.content != LabelContent::QrOnly
    }

    fn qr(&self, x: f32, y: f32, b: f32) -> Result<Qr, TooSmall> {
        if b + EPS < self.min_box {
            return Err(TooSmall);
        }
        Ok(Qr { x, y, box_mm: b, modules: self.modules, dark: self.dark.clone() })
    }

    fn text(&self, w: f32, h: f32) -> Result<Vec<(String, f32)>, TooSmall> {
        if w <= 0.0 || h <= 0.0 {
            return Err(TooSmall);
        }
        let lines = fit_text(w, h, self.text, self.opts.show_name, self.cap_max)?;
        if lines.is_empty() && self.opts.content == LabelContent::NumberOnly {
            return Err(TooSmall);
        }
        Ok(lines)
    }

    /// Room for a first line at `cap_max` and two name lines under it.
    fn block_room(&self) -> f32 {
        line_h(self.cap_max) + MAX_NAME_LINES as f32 * line_h(NAME_SCALE * self.cap_max)
    }

    fn die_cut(&self, w: f32, l: f32) -> Result<Layout, TooSmall> {
        let (long, high) = (w.max(l), w.min(l));
        let horizontal = long / high >= HORIZONTAL_RATIO;
        let (cw, ch) = if horizontal { (long, high) } else { (w, l) };
        let (aw, ah) = (cw - 2.0 * PAD, ch - 2.0 * PAD);
        let mut out = Layout::blank(w, l, cw, ch, horizontal && w < l);
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let b = aw.min(ah);
                out.qr = Some(self.qr(PAD + (aw - b) / 2.0, PAD + (ah - b) / 2.0, b)?);
            }
            (false, _) => {
                let area = Area { x: PAD, y: PAD, w: aw, h: ah };
                out.set_text(area, self.text(aw, ah)?, !horizontal);
            }
            (true, true) if horizontal => {
                let b = ah.min(aw - GAP - MIN_TEXT_W);
                out.qr = Some(self.qr(PAD, PAD + (ah - b) / 2.0, b)?);
                let area = Area { x: PAD + b + GAP, y: PAD, w: aw - b - GAP, h: ah };
                out.set_text(area, self.text(area.w, area.h)?, false);
            }
            (true, true) => {
                let b = aw.min(VERTICAL_QR_SHARE * (ah - GAP));
                out.qr = Some(self.qr(PAD + (aw - b) / 2.0, ch - PAD - b, b)?);
                let area = Area { x: PAD, y: PAD, w: aw, h: ah - b - GAP };
                out.set_text(area, self.text(area.w, area.h)?, true);
            }
        }
        Ok(out)
    }

    /// Tape and rolls up to `NARROW`: always along the feed, the canvas `L × W`.
    fn narrow(&self, w: f32) -> Result<Layout, TooSmall> {
        let ah = w - 2.0 * PAD;
        let b = if self.wants_qr() { ah } else { 0.0 };
        let lead = if self.wants_qr() && self.wants_text() { b + GAP } else { b };
        let lines = if self.wants_text() { self.text(CONT_MAX - 2.0 * PAD - lead, ah)? } else { Vec::new() };
        let widest = lines.iter().map(|(t, c)| text_w(t, *c)).fold(0.0, f32::max);
        let len = if lines.is_empty() {
            (b + 2.0 * PAD).max(CONT_MIN)
        } else {
            (PAD + lead + widest + PAD).clamp(CONT_MIN, CONT_MAX)
        };
        let mut out = Layout::blank(w, len, len, w, true);
        if self.wants_qr() {
            let x = if lines.is_empty() { (len - b) / 2.0 } else { PAD };
            out.qr = Some(self.qr(x, PAD, b)?);
        }
        let area = Area { x: PAD + lead, y: PAD, w: len - 2.0 * PAD - lead, h: ah };
        out.set_text(area, lines, false);
        Ok(out)
    }

    /// Continuous rolls wider than `NARROW`: the canvas is the page, text across the roll.
    fn wide(&self, w: f32) -> Result<Layout, TooSmall> {
        let aw = w - 2.0 * PAD;
        let small = aw.min(QR_DEFAULT_BOX);
        let big = if self.opts.large { aw } else { small };
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let len = (big + 2.0 * PAD).max(CONT_MIN);
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD + (aw - big) / 2.0, (len - big) / 2.0, big)?);
                Ok(out)
            }
            (false, _) => {
                let lines = self.text(aw, self.block_room())?;
                let len = (block_h(&lines) + 2.0 * PAD).clamp(CONT_MIN, CONT_MAX);
                let mut out = Layout::blank(w, len, w, len, false);
                out.set_text(Area { x: PAD, y: PAD, w: aw, h: len - 2.0 * PAD }, lines, false);
                Ok(out)
            }
            (true, true) if !self.opts.large && aw - small - GAP >= MIN_TEXT_W => {
                let len = (small + 2.0 * PAD).max(CONT_MIN);
                let y = (len - small) / 2.0;
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD, y, small)?);
                let area = Area { x: PAD + small + GAP, y, w: aw - small - GAP, h: small };
                out.set_text(area, self.text(area.w, area.h)?, false);
                Ok(out)
            }
            (true, true) => {
                let room = self.block_room().min(CONT_MAX - 2.0 * PAD - big - GAP);
                let lines = self.text(aw, room)?;
                let len = (PAD + big + GAP + block_h(&lines) + PAD).clamp(CONT_MIN, CONT_MAX);
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD + (aw - big) / 2.0, len - PAD - big, big)?);
                out.set_text(Area { x: PAD, y: PAD, w: aw, h: len - 2.0 * PAD - big - GAP }, lines, true);
                Ok(out)
            }
        }
    }
}

/// The layout of one label for `media`.
pub fn layout(media: &Media, opts: &Options, text: &LabelText) -> Result<Layout, TooSmall> {
    let (modules, dark) = qr_code(&text.link);
    let ctx = Ctx {
        opts: *opts,
        text,
        modules,
        dark,
        min_box: box_min(modules),
        cap_max: if opts.large { CAP_MAX_LARGE } else { CAP_MAX },
    };
    match (media.kind, media.length_mm) {
        (MediaKind::DieCut, Some(len)) => ctx.die_cut(media.width_mm, len),
        _ if media.width_mm <= NARROW => ctx.narrow(media.width_mm),
        _ => ctx.wide(media.width_mm),
    }
}
```

- [ ] **Step 4: Run them and see them pass**

```bash
git add api/src/labels/fit.rs && git commit -m "feat(api): the label fit -- orientation, the 12 mm floor, shrink, wrap and ellipsis" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels::fit; echo "EXIT=$?"'
```

Expected `EXIT=0`, eight tests passed. A failure of `every_stock_fits…` names the stock and the options; the fix is in the arithmetic, never in the table of decided question 9 without a note in the PR body.

- [ ] **Step 5: The mutations**

Not must-run: MP15, MP16, MP17 as named on their tests. Each constant or function is the only place its rule lives: `box_min` reads `QR_MIN_SYMBOL_MM` and nothing else refuses a small box; `die_cut` reads `HORIZONTAL_RATIO` and nothing else chooses the orientation; `fit_text`'s last branch is the only caller that must add `…`.

---

## Task 8: The page — `pdf::write`, decoded back

**Files:**
- Create: `api/src/labels/pdf.rs`
- Modify: `api/src/labels/mod.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/labels/pdf.rs
pub const PT: f32 = 72.0 / 25.4;
pub fn write(l: &Layout) -> Vec<u8>
// api/src/labels/mod.rs
pub struct Rendered { pub pdf: Vec<u8>, pub layout: fit::Layout }
pub fn render(media: &Media, opts: &Options, text: &LabelText) -> Result<Rendered, fit::TooSmall>
```

- [ ] **Step 1: The failing tests**

Create `api/src/labels/pdf.rs` with the tests first:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::labels::fit::tests::{LINK, every_option, stocks, text};
    use crate::labels::{Options, render};
    use crate::printing::dto::LabelContent;

    /// The page's size in points, from `/MediaBox [0 0 w h]`.
    fn media_box(pdf: &[u8]) -> (f32, f32) {
        let s = String::from_utf8_lossy(pdf);
        let at = s.find("/MediaBox [").expect("a MediaBox") + "/MediaBox [".len();
        let n: Vec<f32> = s[at..].split(']').next().unwrap().split_whitespace().map(|v| v.parse().unwrap()).collect();
        (n[2], n[3])
    }

    /// The one content stream, as text (it is never compressed: decided question 29).
    fn content(pdf: &[u8]) -> String {
        let s = String::from_utf8_lossy(pdf).into_owned();
        let start = s.find("stream").expect("a stream") + "stream".len();
        let body = s[start..].trim_start_matches(['\r', '\n']);
        body[..body.find("endstream").expect("its end")].to_owned()
    }

    /// Every `x y w h re` of the page, in points.
    fn rects(pdf: &[u8]) -> Vec<[f32; 4]> {
        let mut stack: Vec<f32> = Vec::new();
        let mut out = Vec::new();
        for token in content(pdf).split_whitespace() {
            if let Ok(v) = token.parse::<f32>() {
                stack.push(v);
                continue;
            }
            if token == "re" && stack.len() >= 4 {
                let n = stack.len();
                out.push([stack[n - 4], stack[n - 3], stack[n - 2], stack[n - 1]]);
            }
            stack.clear();
        }
        out
    }

    /// The page's rectangles, filled black on white at 12 pixels per millimetre, decoded.
    fn decode(pdf: &[u8]) -> String {
        const PX: f32 = 12.0;
        let (wp, hp) = media_box(pdf);
        let (w, h) = ((wp / PT * PX).ceil() as usize, (hp / PT * PX).ceil() as usize);
        let mut px = vec![255u8; w * h];
        for [x, y, rw, rh] in rects(pdf) {
            let (x0, x1) = ((x / PT * PX).round() as usize, ((x + rw) / PT * PX).round() as usize);
            let (y0, y1) = ((y / PT * PX).round() as usize, ((y + rh) / PT * PX).round() as usize);
            for row in y0..y1.min(h) {
                for col in x0..x1.min(w) {
                    px[(h - 1 - row) * w + col] = 0;
                }
            }
        }
        let mut img = rqrr::PreparedImage::prepare_from_greyscale(w, h, |x, y| px[y * w + x]);
        let grids = img.detect_grids();
        assert_eq!(grids.len(), 1, "one QR code on the page");
        grids[0].decode().expect("the QR code decodes").1
    }

    /// Mutation (MP18): the MediaBox written as `page_h × page_w` -> every die-cut stock's width
    /// and length swap and the first `assert!` fails (29 × 90 reads 90 × 29).
    #[test]
    fn the_page_is_the_media() {
        for (name, media) in stocks() {
            let opts = Options { content: LabelContent::NumberOnly, show_name: true, large: false };
            let r = render(&media, &opts, &text("Drill")).unwrap();
            let (w, h) = media_box(&r.pdf);
            assert!((w - media.width_mm * PT).abs() < 0.01, "{name}: width {w} pt");
            let expected = media.length_mm.unwrap_or(r.layout.page_h);
            assert!((h - expected * PT).abs() < 0.01, "{name}: length {h} pt");
        }
    }

    /// Mutation (MP19): the modules inverted (`if q.dark[..] { continue }`) -> the rectangles are
    /// the light modules and no decoder finds a code; `assert_eq!(grids.len(), 1)` fails.
    #[test]
    fn every_stock_decodes_to_its_link() {
        for (name, media) in stocks() {
            for opts in every_option().into_iter().filter(|o| o.content != LabelContent::NumberOnly) {
                let Ok(r) = render(&media, &opts, &text("Akkuschrauber")) else { continue };
                assert_eq!(decode(&r.pdf), LINK, "{name} {opts:?}");
            }
        }
    }

    /// Regression net (MP22): a label PDF says nothing but the page -- no document information, no
    /// text a copy could lift: the number and the name are outlines.
    #[test]
    fn the_pdf_carries_nothing_but_the_page() {
        let opts = Options { content: LabelContent::QrAndNumber, show_name: true, large: false };
        let r = render(&crate::labels::fit::tests::roll(62.0), &opts, &text("Akkuschrauber")).unwrap();
        let s = String::from_utf8_lossy(&r.pdf);
        assert!(s.starts_with("%PDF-"));
        for absent in ["/Info", "/Producer", "/Font", "Akkuschrauber", "000-042", LINK] {
            assert!(!s.contains(absent), "{absent} in the PDF");
        }
        assert!(r.pdf.len() < 200_000, "{} bytes", r.pdf.len());
    }
}
```

Add to `api/src/labels/mod.rs` after `pub mod fit;`: `pub mod pdf;`.

```bash
git add api/src/labels/pdf.rs api/src/labels/mod.rs && git commit -m "test(api): a label PDF is its media and decodes to its link" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels::pdf; echo "EXIT=$?"'
```

Expected: compile errors (`cannot find function 'render'`, `cannot find value 'PT'`), `EXIT=101`.

- [ ] **Step 2: The writer and `render`**

Put above the tests in `api/src/labels/pdf.rs`:

```rust
//! One PDF page at the media's exact size: the QR code as filled rectangles, the text as filled
//! glyph outlines. Uncompressed (decided question 29); no document information.

use pdf_writer::{Content, Finish, Pdf, Rect, Ref};

use super::fit::{Layout, QUIET, em};
use super::font::{self, Seg};

/// Points per millimetre.
pub const PT: f32 = 72.0 / 25.4;

pub fn write(l: &Layout) -> Vec<u8> {
    let (catalog, tree, page, body) = (Ref::new(1), Ref::new(2), Ref::new(3), Ref::new(4));
    let mut pdf = Pdf::new();
    pdf.catalog(catalog).pages(tree);
    pdf.pages(tree).kids([page]).count(1);
    let mut p = pdf.page(page);
    p.media_box(Rect::new(0.0, 0.0, l.page_w * PT, l.page_h * PT));
    p.parent(tree);
    p.contents(body);
    p.finish();

    // A canvas point on the page: turned a quarter when the canvas is, never mirrored.
    let at = |x: f32, y: f32| -> (f32, f32) {
        let (px, py) = if l.rotated { (y, l.canvas_w - x) } else { (x, y) };
        (px * PT, py * PT)
    };
    let mut c = Content::new();
    c.set_fill_gray(0.0);
    if let Some(q) = &l.qr {
        let m = q.module_mm();
        for row in 0..q.modules {
            for col in 0..q.modules {
                if !q.dark[row * q.modules + col] {
                    continue;
                }
                let x0 = q.x + (QUIET + col) as f32 * m;
                let y0 = q.y + q.box_mm - (QUIET + row + 1) as f32 * m;
                let (ax, ay) = at(x0, y0);
                let (bx, by) = at(x0 + m, y0 + m);
                c.rect(ax.min(bx), ay.min(by), (bx - ax).abs(), (by - ay).abs());
            }
        }
        c.fill_nonzero();
    }
    for line in &l.lines {
        let e = em(line.cap);
        let pt = |x: f32, y: f32| at(line.x + x * e, line.baseline + y * e);
        for seg in font::outline(&line.text).0 {
            match seg {
                Seg::Move(x, y) => {
                    let (a, b) = pt(x, y);
                    c.move_to(a, b);
                }
                Seg::Line(x, y) => {
                    let (a, b) = pt(x, y);
                    c.line_to(a, b);
                }
                Seg::Cubic(x1, y1, x2, y2, x, y) => {
                    let (a1, b1) = pt(x1, y1);
                    let (a2, b2) = pt(x2, y2);
                    let (a, b) = pt(x, y);
                    c.cubic_to(a1, b1, a2, b2, a, b);
                }
                Seg::Close => {
                    c.close_path();
                }
            }
        }
        c.fill_nonzero();
    }
    pdf.stream(body, &c.finish());
    pdf.finish()
}
```

In `api/src/labels/mod.rs`, after the `Options` struct:

```rust
use crate::printing::dto::Media;

/// A drawn label: the PDF and the layout it was written from.
#[derive(Debug, Clone)]
pub struct Rendered {
    pub pdf: Vec<u8>,
    pub layout: fit::Layout,
}

/// The label for `media`, or `TooSmall` before anything is drawn.
pub fn render(media: &Media, opts: &Options, text: &LabelText) -> Result<Rendered, fit::TooSmall> {
    let layout = fit::layout(media, opts, text)?;
    let pdf = pdf::write(&layout);
    Ok(Rendered { pdf, layout })
}
```

- [ ] **Step 3: Run them and see them pass**

```bash
git add api/src/labels/pdf.rs api/src/labels/mod.rs && git commit -m "feat(api): the label PDF -- the media's page, the code as rectangles, the text as outlines" && git push
w0-build feat/printers-api 'cd api && cargo nextest run --lib labels; echo "EXIT=$?"'
```

Expected `EXIT=0`. If `media_box` fails to parse because `pdf-writer` writes the array differently (for example without spaces inside the brackets), the helper is fixed, not the writer; if `content` finds the catalog's text before the stream, anchor it on `/Length` first.

- [ ] **Step 4: The mutations**

Not must-run: MP18, MP19, MP22 as named on their tests. MP19 is decisive because the rectangles ARE the code: inverted, the page holds the light modules and a finder pattern becomes its negative, which no decoder reads as a symbol.

---

## Task 9: Pairing and the agent credential

**Files:**
- Modify: `api/src/printing/pairing.rs`, `api/src/printing/agent_auth.rs`, `api/src/printing/agent.rs`, `api/src/lib.rs`, `api/tests/common/mod.rs`
- Create: `api/tests/common/printing.rs`, `api/tests/printing_pairing.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/printing/pairing.rs
pub const ALPHABET: &[u8; 31] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 8;
pub const ATTEMPTS: u32 = 5;
pub const ATTEMPT_WINDOW: Duration = Duration::from_secs(600);
pub fn mint<R: Rng + ?Sized>(rng: &mut R) -> String
pub fn normalize(input: &str) -> String
pub fn hash(code: &str) -> Vec<u8>
pub async fn claim(conn: &mut PgConnection, code: &str) -> AppResult<Option<Uuid>>
// api/src/printing/agent_auth.rs
pub fn generate() -> (String, Vec<u8>)          // (tpa_… credential, its SHA-256)
// api/src/lib.rs
pub struct AppState { …, pub pairing_limiter: mail::limit::IpLimiter }
// api/tests/common/printing.rs
pub const QUEUE: &str; pub fn roll62() -> Value; pub fn die(w: f32, l: f32) -> Value
pub struct Rig { pub agent_id: Uuid, pub credential: String, pub printer_id: Uuid }
pub async fn pairing_code(app, owner, inv) -> String
pub async fn pair(app, owner, inv, agent_name) -> (Uuid, String)
pub async fn report(app, credential, queues: Value) -> Resp
pub async fn use_queue(app, owner, inv, agent_id, queue) -> Uuid
pub async fn rig(app, owner, inv) -> Rig
pub async fn next(app, credential, wait: u32) -> Resp
pub async fn result(app, credential, job: &str, body: Value) -> Resp
```

- [ ] **Step 1: The test helpers**

Create `api/tests/common/printing.rs`:

```rust
//! Label printers: pairing an agent, reporting its queues and making a printer, the way an owner
//! and a real `taldro-print` do it (label printers plan, task 9).

use http::StatusCode;
use serde_json::{Value, json};
use uuid::Uuid;

use super::{App, Resp, Session};

pub const QUEUE: &str = "QL700";

pub fn roll62() -> Value {
    json!({ "width_mm": 62.0, "length_mm": null, "kind": "continuous" })
}

pub fn die(w: f32, l: f32) -> Value {
    json!({ "width_mm": w, "length_mm": l, "kind": "die_cut" })
}

pub struct Rig {
    pub agent_id: Uuid,
    pub credential: String,
    pub printer_id: Uuid,
}

pub async fn pairing_code(app: &App, owner: &Session, inv: Uuid) -> String {
    app.post(&format!("/inventories/{inv}/printers/pairings"), &owner.token, json!({}))
        .await
        .expect(StatusCode::CREATED)
        .json()["code"]
        .as_str()
        .unwrap()
        .to_owned()
}

pub async fn pair(app: &App, owner: &Session, inv: Uuid, agent_name: &str) -> (Uuid, String) {
    let code = pairing_code(app, owner, inv).await;
    let body = app
        .post_anon("/agent/pair", json!({ "code": code, "agent_name": agent_name, "version": "0.18.0" }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    (
        body["agent_id"].as_str().unwrap().parse().unwrap(),
        body["credential"].as_str().unwrap().to_owned(),
    )
}

pub async fn report(app: &App, credential: &str, queues: Value) -> Resp {
    app.req("PUT", "/api/v1/agent/printers", Some(credential), Some(json!({ "queues": queues })))
        .await
}

pub async fn use_queue(app: &App, owner: &Session, inv: Uuid, agent_id: Uuid, queue: &str) -> Uuid {
    app.post(
        &format!("/inventories/{inv}/printers"),
        &owner.token,
        json!({ "agent_id": agent_id, "queue": queue }),
    )
    .await
    .expect(StatusCode::CREATED)
    .id()
}

/// An agent paired to `inv` with one queue, `QL700`, 62 mm continuous read from the printer, and
/// a printer made from it -- the inventory's default if it is its first.
pub async fn rig(app: &App, owner: &Session, inv: Uuid) -> Rig {
    let (agent_id, credential) = pair(app, owner, inv, "pi").await;
    report(
        app,
        &credential,
        json!([{ "queue": QUEUE, "make_model": "Brother QL-700", "media": roll62(), "media_source": "printer" }]),
    )
    .await
    .expect(StatusCode::NO_CONTENT);
    let printer_id = use_queue(app, owner, inv, agent_id, QUEUE).await;
    Rig { agent_id, credential, printer_id }
}

pub async fn next(app: &App, credential: &str, wait: u32) -> Resp {
    app.req("GET", &format!("/api/v1/agent/jobs/next?wait={wait}"), Some(credential), None)
        .await
}

pub async fn result(app: &App, credential: &str, job: &str, body: Value) -> Resp {
    app.req("POST", &format!("/api/v1/agent/jobs/{job}/result"), Some(credential), Some(body))
        .await
}
```

In `api/tests/common/mod.rs`, beside `pub mod plan;`, add `pub mod printing;`.

- [ ] **Step 2: The failing tests**

Create `api/tests/printing_pairing.rs`:

```rust
//! Pairing (spec *Setup and pairing*, *Security and limits*; label printers plan, task 9).

mod common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;

const ALPHABET: &str = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

fn pair_body(code: &str) -> serde_json::Value {
    json!({ "code": code, "agent_name": "pi", "version": "0.18.0" })
}

#[sqlx::test]
async fn an_owner_gets_an_eight_character_code_for_ten_minutes(pool: PgPool) {
    let mut config = Config::for_tests();
    config.public_api_url = Some("https://api.example.com".to_owned());
    let app = App::with_config(pool.clone(), config);
    let owner = bootstrap(&app).await;
    let res = app
        .post(&format!("/inventories/{}/printers/pairings", owner.inventory_id), &owner.token, json!({}))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let code = res["code"].as_str().unwrap();
    assert_eq!(code.len(), 8);
    assert!(code.chars().all(|c| ALPHABET.contains(c)), "{code}");
    assert_eq!(res["api_url"], "https://api.example.com");
    let expires = time::OffsetDateTime::parse(res["expires_at"].as_str().unwrap(), &time::format_description::well_known::Rfc3339).unwrap();
    let left = expires - time::OffsetDateTime::now_utc();
    assert!(left > time::Duration::minutes(9) && left <= time::Duration::minutes(10), "{left}");
}

/// Mutation (MP3, must-run): drop `and used_at is null` from `pairing::claim` -> the second pair
/// with the same code gets a second credential (201) and the `BAD_REQUEST` assertion fails. The
/// claim is the only statement that reads `used_at`.
#[sqlx::test]
async fn a_pairing_code_pairs_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    let first = app.post_anon("/agent/pair", pair_body(&code)).await.expect(StatusCode::CREATED).json();
    let credential = first["credential"].as_str().unwrap();
    assert!(credential.starts_with("tpa_") && credential.len() == 47, "{credential}");
    assert_eq!(first["inventory_name"], "Home");
    let again = app.post_anon("/agent/pair", pair_body(&code)).await;
    assert_eq!(again.status, StatusCode::BAD_REQUEST, "{}", again.text());
    assert_eq!(again.json()["error"]["details"]["reason"], "pairing_invalid");
    let stored: Vec<u8> = sqlx::query_scalar("select credential_hash from print_agents")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_ne!(stored, credential.as_bytes(), "the credential is stored hashed");
}

/// Mutation (MP7): drop `and expires_at > now()` from `pairing::claim` -> the expired code pairs.
#[sqlx::test]
async fn an_expired_or_wrong_code_is_the_same_400(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    sqlx::query("update print_pairings set expires_at = now() - interval '1 second'")
        .execute(&pool)
        .await
        .unwrap();
    let expired = app.post_anon("/agent/pair", pair_body(&code)).await;
    let wrong = app.post_anon("/agent/pair", pair_body("ZZZZZZZZ")).await;
    for res in [&expired, &wrong] {
        assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
        assert_eq!(res.json()["error"]["details"]["reason"], "pairing_invalid");
    }
    assert_eq!(expired.json()["error"]["message"], wrong.json()["error"]["message"]);
}

#[sqlx::test]
async fn a_code_is_read_without_case_spaces_or_dashes(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    let typed = format!("{}-{} ", code[..4].to_lowercase(), &code[4..]);
    app.post_anon("/agent/pair", pair_body(&typed)).await.expect(StatusCode::CREATED);
}

/// Mutation (MP4, must-run): `state.pairing_limiter.refund(&ip.0);` right after the `hit` -> every
/// attempt is given back, the sixth wrong code is another 400, and the `TOO_MANY_REQUESTS`
/// assertion fails. The limiter is the only thing between a guesser and the code space.
#[sqlx::test]
async fn the_sixth_wrong_code_from_one_address_is_429(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    for _ in 0..4 {
        let res = app.post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ")).await;
        assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
    }
    // A right code does not count against the address.
    app.post_anon_from("198.51.100.7", "/agent/pair", pair_body(&code)).await.expect(StatusCode::CREATED);
    let fifth = app.post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ")).await;
    assert_eq!(fifth.status, StatusCode::BAD_REQUEST, "{}", fifth.text());
    let sixth = app.post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ")).await;
    assert_eq!(sixth.status, StatusCode::TOO_MANY_REQUESTS, "{}", sixth.text());
    let elsewhere = app.post_anon_from("198.51.100.8", "/agent/pair", pair_body("ZZZZZZZZ")).await;
    assert_eq!(elsewhere.status, StatusCode::BAD_REQUEST, "another address has its own five");
}

#[sqlx::test]
async fn a_paired_agent_reaches_the_agent_routes_and_nothing_else(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let (_, credential) = pair(&app, &owner, owner.inventory_id, "pi").await;
    next(&app, &credential, 0).await.expect(StatusCode::NO_CONTENT);
    let user_route = app.get(&format!("/inventories/{}/printers", owner.inventory_id), &credential).await;
    assert_eq!(user_route.status, StatusCode::UNAUTHORIZED, "{}", user_route.text());
    let items = app.get(&format!("/inventories/{}/items", owner.inventory_id), &credential).await;
    assert_eq!(items.status, StatusCode::UNAUTHORIZED, "an agent reads no item");
    let user_on_agent = next(&app, &owner.token, 0).await;
    assert_eq!(user_on_agent.status, StatusCode::UNAUTHORIZED, "a user's token is never an agent's");
}
```

- [ ] **Step 3: Run them and see them fail**

```bash
git add api/tests/common/printing.rs api/tests/common/mod.rs api/tests/printing_pairing.rs
git commit -m "test(api): pairing -- single use, expiry, the attempt limit, the credential's reach" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_pairing; echo "EXIT=$?"'
```

Expected: every test FAILS at the first pairing call with `501`, `EXIT=100`.

- [ ] **Step 4: Codes and the claim**

Replace the body of `api/src/printing/pairing.rs` below its imports with (and extend the imports to `rand::Rng`, `sha2::{Digest, Sha256}`, `sqlx::PgConnection`, `std::time::Duration`, `uuid::Uuid`):

```rust
/// No 0, O, 1, I or L (decided question 13).
pub const ALPHABET: &[u8; 31] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 8;
/// Wrong codes per address per window (decided question 14).
pub const ATTEMPTS: u32 = 5;
pub const ATTEMPT_WINDOW: Duration = Duration::from_secs(600);

pub fn mint<R: Rng + ?Sized>(rng: &mut R) -> String {
    (0..CODE_LEN).map(|_| ALPHABET[rng.gen_range(0..ALPHABET.len())] as char).collect()
}

/// What a person typed, as the code it was: upper case, no spaces, no dashes.
pub fn normalize(input: &str) -> String {
    input
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .flat_map(char::to_uppercase)
        .collect()
}

pub fn hash(code: &str) -> Vec<u8> {
    Sha256::digest(normalize(code).as_bytes()).to_vec()
}

/// The one statement that makes a code single use: whoever's update matches first gets the
/// inventory, and a used, expired or unknown code matches nothing.
pub async fn claim(conn: &mut PgConnection, code: &str) -> AppResult<Option<Uuid>> {
    Ok(sqlx::query_scalar!(
        r#"update print_pairings set used_at = now()
           where code_hash = $1 and used_at is null and expires_at > now()
           returning inventory_id"#,
        hash(code)
    )
    .fetch_optional(conn)
    .await?)
}

/// A single-use pairing code for a new print agent, valid ten minutes.
#[utoipa::path(post, path = "/inventories/{inv}/printers/pairings", tag = "printers", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 201, description = "The code and where the agent must reach this server", body = Pairing),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn create_pairing(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<(StatusCode, Json<Pairing>)> {
    let code = mint(&mut rand::thread_rng());
    let expires_at = sqlx::query_scalar!(
        r#"insert into print_pairings (id, inventory_id, code_hash, created_by, expires_at)
           values ($1, $2, $3, $4, now() + interval '10 minutes')
           returning expires_at"#,
        Uuid::now_v7(),
        m.inventory_id,
        hash(&code),
        m.user.id
    )
    .fetch_one(&state.pool)
    .await?;
    Ok((
        StatusCode::CREATED,
        Json(Pairing { code, expires_at, api_url: state.config.public_api_url.clone() }),
    ))
}
```

(`AppError` is no longer used in this file; drop it from the imports.)

- [ ] **Step 5: The credential and its lookup**

In `api/src/printing/agent_auth.rs`, add after `PREFIX`:

```rust
/// A new credential and its SHA-256: `tpa_` and 32 random bytes, base64url (decided question 1).
pub fn generate() -> (String, Vec<u8>) {
    use base64::Engine;
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    use rand::RngCore;
    let mut bytes = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut bytes);
    let plain = format!("{PREFIX}{}", URL_SAFE_NO_PAD.encode(bytes));
    let hash = crate::auth::token::hash_of(&plain);
    (plain, hash)
}
```

and replace `from_request_parts`' body with:

```rust
        let plain = bearer(parts)
            .filter(|t| t.len() > PREFIX.len() && t.starts_with(PREFIX))
            .ok_or(AppError::Unauthorized)?;
        let hash = crate::auth::token::hash_of(plain);
        // One round trip: find the agent and stamp it seen. A revoked agent matches nothing, so
        // its very next request is a 401 (spec *Revocation*).
        let row = sqlx::query!(
            r#"update print_agents set last_seen_at = now()
               where credential_hash = $1 and revoked_at is null
               returning id, inventory_id"#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        Ok(Agent { id: row.id, inventory_id: row.inventory_id })
```

(the parameter is `state`, no longer `_state`), plus a unit test at the end of the file:

```rust
#[cfg(test)]
mod tests {
    #[test]
    fn a_credential_is_tpa_and_43_characters_and_hashes_to_32_bytes() {
        let (a, ha) = super::generate();
        let (b, _) = super::generate();
        assert!(a.starts_with(super::PREFIX) && a.len() == 47, "{a}");
        assert_ne!(a, b);
        assert_eq!(ha, crate::auth::token::hash_of(&a));
        assert_eq!(ha.len(), 32);
    }
}
```

- [ ] **Step 6: The limiter and the pair route**

In `api/src/lib.rs`, `AppState` gains after `plan_redeem_limiter`:

```rust
    /// Wrong pairing codes per address (label printers plan, decided question 14): its own
    /// limiter, so a person pasting a plan key twice never costs a printer its pairing.
    pub pairing_limiter: mail::limit::IpLimiter,
```

and `with_parts` builds it beside `plan_redeem_limiter`:

```rust
        let pairing_limiter = mail::limit::IpLimiter::new(config::IpLimit {
            count: printing::pairing::ATTEMPTS,
            window: printing::pairing::ATTEMPT_WINDOW,
        });
```

adding `pairing_limiter,` to the `AppState { … }` literal.

In `api/src/printing/agent.rs`, replace `pair_agent` (remove its `501` response row; add `use crate::printing::{agent_auth, pairing};` and `use crate::validate::Validator;`):

```rust
pub async fn pair_agent(
    State(state): State<AppState>,
    ip: ClientIp,
    AppJson(req): AppJson<PairRequest>,
) -> AppResult<(StatusCode, Json<PairResponse>)> {
    let mut v = Validator::new();
    let agent_name = v.text("agent_name", &req.agent_name, 1, 100);
    let version = v.text("version", &req.version, 1, 40);
    if req.code.chars().count() > 32 {
        v.fail("code", "must be at most 32 characters");
    }
    v.finish()?;
    // Every attempt counts, atomically; a right code gives its hit back below.
    state.pairing_limiter.hit(&ip.0)?;
    let mut tx = state.pool.begin().await?;
    let Some(inventory_id) = pairing::claim(&mut tx, &req.code).await? else {
        return Err(AppError::PairingInvalid);
    };
    let (credential, hash) = agent_auth::generate();
    let agent_id = Uuid::now_v7();
    sqlx::query!(
        "insert into print_agents (id, inventory_id, name, credential_hash, version)
         values ($1, $2, $3, $4, $5)",
        agent_id,
        inventory_id,
        agent_name,
        hash,
        version
    )
    .execute(&mut *tx)
    .await?;
    let inventory_name = sqlx::query_scalar!("select name from inventories where id = $1", inventory_id)
        .fetch_one(&mut *tx)
        .await?;
    tx.commit().await?;
    state.pairing_limiter.refund(&ip.0);
    tracing::info!(%agent_id, %inventory_id, "a print agent was paired");
    Ok((StatusCode::CREATED, Json(PairResponse { agent_id, credential, inventory_name })))
}
```

- [ ] **Step 7: Run them and see them pass**

```bash
git add api/src/printing/pairing.rs api/src/printing/agent_auth.rs api/src/printing/agent.rs api/src/lib.rs
git commit -m "feat(api): pairing codes, the agent credential, five wrong codes per address" && git push
w0-build feat/printers-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing && sqlx migrate run && cargo nextest run --test printing_pairing --test printing_contract --lib printing::agent_auth; echo "EXIT=$?"'
```

Expected: `printing_pairing` passes; `printing_contract::agent_routes_refuse_every_credential_until_pairing_ships` now FAILS (pair answers 400, not 501) — that P1 test described P1's stub and is retired here: delete its last three statements (the `pair` request and its assertion) and rename it `agent_routes_refuse_every_credential_but_a_paired_one`; its loop over forged and user tokens stays and stays green. Rerun; expected `EXIT=0`.

- [ ] **Step 8: The mutations**

MP3 and MP4 are must-run (Task 14). MP7 (not must-run) as named on its test.

---

## Task 10: Queues and printers — report, use, default, media, remove, revoke

**Files:**
- Modify: `api/src/printing/printers.rs`, `api/src/printing/agent.rs`
- Create: `api/tests/printing_printers.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/printing/printers.rs
pub(crate) struct PrinterRow { pub id: Uuid, pub agent_id: Uuid, pub queue: String, pub name: String, pub is_default: bool,
    pub content: String, pub show_name: bool, pub media_width_mm: Option<f32>, pub media_length_mm: Option<f32>,
    pub media_kind: Option<String>, pub media_source: Option<String>, pub manual_media: Option<serde_json::Value>,
    pub online: bool, pub waiting: i64 }
impl PrinterRow { pub fn content(&self) -> LabelContent; pub fn reported(&self) -> Option<(Media, MediaSource)>;
                  pub fn manual(&self) -> Option<Media>; pub fn media(&self) -> Option<(Media, MediaSource)> }
pub(crate) async fn rows(conn: &mut PgConnection, inv: Uuid) -> AppResult<Vec<PrinterRow>>
pub(crate) async fn pick(conn: &mut PgConnection, inv: Uuid, id: Option<Uuid>) -> AppResult<PrinterRow>
pub(crate) fn sample(config: &Config) -> LabelText
pub(crate) fn dto(row: &PrinterRow, config: &Config) -> Printer
async fn promote_default(conn: &mut PgConnection, inv: Uuid) -> AppResult<()>
async fn revoke_if_idle(conn: &mut PgConnection, agent: Uuid) -> AppResult<()>
```

- [ ] **Step 1: The failing tests**

Create `api/tests/printing_printers.rs`:

```rust
//! Printers and agents (spec *Setup and pairing*, *Revocation*; label printers plan, task 10).

mod common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn an_agent_reports_its_queues_and_the_owner_uses_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "werkstatt-pi").await;
    report(&app, &credential, json!([
        { "queue": "QL700", "make_model": "Brother QL-700", "media": roll62(), "media_source": "printer" },
        { "queue": "Dymo", "make_model": "DYMO LabelWriter 450", "media": null, "media_source": null },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.expect(StatusCode::OK).json();
    assert_eq!(view["printers"], json!([]));
    let agent = &view["agents"][0];
    assert_eq!(agent["name"], "werkstatt-pi");
    assert_eq!(agent["online"], true);
    assert_eq!(agent["queues"].as_array().unwrap().len(), 2);
    assert!(agent["queues"][0]["printer_id"].is_null());

    let ql = use_queue(&app, &owner, inv, agent_id, "QL700").await;
    let dymo = use_queue(&app, &owner, inv, agent_id, "Dymo").await;
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.expect(StatusCode::OK).json();
    let printers = view["printers"].as_array().unwrap();
    assert_eq!(printers[0]["id"], ql.to_string());
    assert_eq!(printers[0]["is_default"], true, "the first printer is the default");
    assert_eq!(printers[0]["media"], roll62());
    assert_eq!(printers[0]["media_source"], "printer");
    assert_eq!(printers[0]["fits"], true);
    assert_eq!(printers[1]["id"], dymo.to_string());
    assert_eq!(printers[1]["is_default"], false);
    assert!(printers[1]["media"].is_null());
    assert_eq!(printers[1]["fits"], false, "no media, nothing fits");
    assert_eq!(view["agents"][0]["queues"][0]["printer_id"], ql.to_string());
    let again = app
        .post(&format!("/inventories/{inv}/printers"), &owner.token, json!({ "agent_id": agent_id, "queue": "QL700" }))
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(again.id(), ql, "Use this printer twice is the same printer");
    let unknown = app
        .post(&format!("/inventories/{inv}/printers"), &owner.token, json!({ "agent_id": agent_id, "queue": "Zebra" }))
        .await;
    assert_eq!(unknown.status, StatusCode::NOT_FOUND, "a queue the agent never reported");
}

/// Mutation (MP14): drop `and inventory_id = $2` from `use_printer`'s agent lookup -> the other
/// inventory's agent is accepted and the `NOT_FOUND` assertion gets a 201.
#[sqlx::test]
async fn a_printer_is_made_only_from_this_inventorys_agent(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let home = rig(&app, &owner, owner.inventory_id).await;
    let res = app
        .post(&format!("/inventories/{workshop}/printers"), &owner.token, json!({ "agent_id": home.agent_id, "queue": QUEUE }))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
}

#[sqlx::test]
async fn the_default_moves_and_there_is_never_a_second(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let first = rig(&app, &owner, inv).await;
    let second = rig(&app, &owner, inv).await;
    let moved = app
        .patch(&format!("/inventories/{inv}/printers/{}", second.printer_id), &owner.token, json!({ "is_default": true, "name": "Werkstatt" }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(moved["is_default"], true);
    assert_eq!(moved["name"], "Werkstatt");
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    let defaults: Vec<_> = view["printers"].as_array().unwrap().iter().filter(|p| p["is_default"] == true).collect();
    assert_eq!(defaults.len(), 1);
    assert_eq!(defaults[0]["id"], second.printer_id.to_string());
    let off = app
        .patch(&format!("/inventories/{inv}/printers/{}", first.printer_id), &owner.token, json!({ "is_default": false }))
        .await;
    assert_eq!(off.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn a_chosen_media_is_used_until_the_printer_reports_one(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent_id, credential) = pair(&app, &owner, inv, "pi").await;
    report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": null, "media_source": null }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    let dymo = use_queue(&app, &owner, inv, agent_id, "Dymo").await;
    let chosen = app
        .patch(&format!("/inventories/{inv}/printers/{dymo}"), &owner.token, json!({ "manual_media": die(57.0, 32.0) }))
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(chosen["media"], die(57.0, 32.0));
    assert_eq!(chosen["media_source"], "manual");
    assert_eq!(chosen["fits"], true);
    report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": die(36.0, 89.0), "media_source": "cups" }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    assert_eq!(view["printers"][0]["media"], die(36.0, 89.0));
    assert_eq!(view["printers"][0]["media_source"], "cups");
    assert_eq!(view["printers"][0]["manual_media"], die(57.0, 32.0), "the choice is kept for later");
    let bad = report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": die(36.0, 89.0), "media_source": "manual" }])).await;
    assert_eq!(bad.status, StatusCode::UNPROCESSABLE_ENTITY, "an agent cannot claim a manual choice");
}

/// Mutation (MP2, must-run): drop `and revoked_at is null` from the `Agent` extractor -> the
/// revoked agent keeps answering 204 and the `UNAUTHORIZED` assertion fails.
/// Mutation (MP13): drop the `revoke_if_idle` call in `delete_printer` -> the agent is never
/// revoked and the same assertion fails.
#[sqlx::test]
async fn removing_the_last_printer_revokes_its_agent_at_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let lonely = rig(&app, &owner, inv).await;
    let busy = rig(&app, &owner, inv).await;
    report(&app, &busy.credential, json!([
        { "queue": QUEUE, "make_model": null, "media": roll62(), "media_source": "printer" },
        { "queue": "Spare", "make_model": null, "media": roll62(), "media_source": "printer" },
    ]))
    .await
    .expect(StatusCode::NO_CONTENT);
    let spare = use_queue(&app, &owner, inv, busy.agent_id, "Spare").await;

    app.delete(&format!("/inventories/{inv}/printers/{}", lonely.printer_id), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    let res = next(&app, &lonely.credential, 0).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED, "its last printer gone, the agent is revoked: {}", res.text());

    app.delete(&format!("/inventories/{inv}/printers/{spare}"), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    next(&app, &busy.credential, 0).await.expect(StatusCode::NO_CONTENT);
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    assert_eq!(view["printers"][0]["id"], busy.printer_id.to_string());
    assert_eq!(view["printers"][0]["is_default"], true, "the default moved to the one left");
    assert_eq!(view["agents"].as_array().unwrap().len(), 1, "a revoked agent is not listed");
}

#[sqlx::test]
async fn remove_agent_revokes_it_and_removes_its_printers(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let gone = rig(&app, &owner, inv).await;
    let kept = rig(&app, &owner, inv).await;
    app.delete(&format!("/inventories/{inv}/printer-agents/{}", gone.agent_id), &owner.token)
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(next(&app, &gone.credential, 0).await.status, StatusCode::UNAUTHORIZED);
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    assert_eq!(view["printers"].as_array().unwrap().len(), 1);
    assert_eq!(view["printers"][0]["id"], kept.printer_id.to_string());
    assert_eq!(view["printers"][0]["is_default"], true);
    let again = app.delete(&format!("/inventories/{inv}/printer-agents/{}", gone.agent_id), &owner.token).await;
    assert_eq!(again.status, StatusCode::NOT_FOUND);
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/printing_printers.rs && git commit -m "test(api): queues, printers, the default, media, revocation" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_printers; echo "EXIT=$?"'
```

Expected: every test FAILS with `501` at `report` or `use_queue`, `EXIT=100`.

- [ ] **Step 3: The queue report**

Replace `report_queues` in `api/src/printing/agent.rs` (remove its 501 row; imports gain `crate::printing::dto::MediaSource`):

```rust
pub async fn report_queues(
    State(state): State<AppState>,
    agent: Agent,
    AppJson(req): AppJson<QueuesReport>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    if req.queues.len() > 50 {
        v.fail("queues", "must be at most 50");
    }
    for (i, q) in req.queues.iter().enumerate() {
        v.text(&format!("queues[{i}].queue"), &q.queue, 1, 127);
        if let Some(mm) = &q.make_model {
            v.text(&format!("queues[{i}].make_model"), mm, 0, 200);
        }
        match (&q.media, q.media_source) {
            (Some(m), Some(MediaSource::Printer | MediaSource::Cups)) => m.validate(&mut v, &format!("queues[{i}].media")),
            (None, None) => {}
            _ => v.fail(&format!("queues[{i}].media_source"), "must be printer or cups, together with media"),
        }
    }
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let queues = serde_json::to_value(&req.queues).map_err(anyhow::Error::from)?;
    sqlx::query!("update print_agents set queues = $2 where id = $1", agent.id, queues)
        .execute(&mut *tx)
        .await?;
    for q in &req.queues {
        let (w, l, kind, source) = match (&q.media, q.media_source) {
            (Some(m), Some(s)) => (Some(m.width_mm), m.length_mm, Some(m.kind.as_str()), Some(s.as_str())),
            _ => (None, None, None, None),
        };
        sqlx::query!(
            "update printers set media_width_mm = $3, media_length_mm = $4, media_kind = $5, media_source = $6
             where agent_id = $1 and queue = $2",
            agent.id,
            q.queue,
            w,
            l,
            kind,
            source
        )
        .execute(&mut *tx)
        .await?;
    }
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
```

- [ ] **Step 4: Printers**

Replace the handlers of `api/src/printing/printers.rs` (keep the doc comments and `utoipa::path` attributes, remove each `501` row, and in `use_printer`'s replace the `409` row by nothing — **Use this printer** is idempotent: a second call answers the existing printer). Imports: `sqlx::PgConnection`, `uuid::Uuid`, `crate::config::Config`, `crate::items::model::Patch`, `crate::labels::{LabelText, Options, fit}`, `crate::printing::dto::{LabelContent, Media, MediaKind, MediaSource, AgentQueue, PrinterAgent, QueueReport}`, `crate::validate::Validator`.

```rust
/// One printer as stored, with its agent's liveness and its waiting count.
#[derive(Debug, Clone)]
pub(crate) struct PrinterRow {
    pub id: Uuid,
    pub agent_id: Uuid,
    pub queue: String,
    pub name: String,
    pub is_default: bool,
    pub content: String,
    pub show_name: bool,
    pub media_width_mm: Option<f32>,
    pub media_length_mm: Option<f32>,
    pub media_kind: Option<String>,
    pub media_source: Option<String>,
    pub manual_media: Option<serde_json::Value>,
    pub online: bool,
    pub waiting: i64,
}

impl PrinterRow {
    pub fn content(&self) -> LabelContent {
        LabelContent::parse(&self.content).unwrap_or(LabelContent::QrAndNumber)
    }

    pub fn reported(&self) -> Option<(Media, MediaSource)> {
        let media = Media {
            width_mm: self.media_width_mm?,
            length_mm: self.media_length_mm,
            kind: MediaKind::parse(self.media_kind.as_deref()?)?,
        };
        Some((media, MediaSource::parse(self.media_source.as_deref()?)?))
    }

    pub fn manual(&self) -> Option<Media> {
        self.manual_media.clone().and_then(|v| serde_json::from_value(v).ok())
    }

    /// What is loaded: the report, else the owner's choice (decided question 12).
    pub fn media(&self) -> Option<(Media, MediaSource)> {
        self.reported().or_else(|| self.manual().map(|m| (m, MediaSource::Manual)))
    }
}

pub(crate) async fn rows(conn: &mut PgConnection, inv: Uuid) -> AppResult<Vec<PrinterRow>> {
    Ok(sqlx::query_as!(
        PrinterRow,
        r#"select p.id, p.agent_id, p.queue, p.name, p.is_default, p.content, p.show_name,
                  p.media_width_mm, p.media_length_mm, p.media_kind, p.media_source, p.manual_media,
                  coalesce(a.last_seen_at > now() - interval '90 seconds', false) as "online!",
                  (select count(*) from print_jobs j where j.printer_id = p.id and j.state = 'waiting') as "waiting!"
           from printers p join print_agents a on a.id = p.agent_id
           where p.inventory_id = $1
           order by p.created_at, p.id"#,
        inv
    )
    .fetch_all(conn)
    .await?)
}

/// The printer a print goes to: the one asked for, else the default.
pub(crate) async fn pick(conn: &mut PgConnection, inv: Uuid, id: Option<Uuid>) -> AppResult<PrinterRow> {
    let all = rows(conn, inv).await?;
    match id {
        Some(id) => all.into_iter().find(|p| p.id == id).ok_or(AppError::NotFound("printer")),
        None => all.into_iter().find(|p| p.is_default).ok_or(AppError::NoPrinter),
    }
}

/// The words a real label of this server would carry, for `fits`.
pub(crate) fn sample(config: &Config) -> LabelText {
    let tag = "tt-aaaaaaaaaaaaaaaa";
    LabelText {
        link: config.tag_link(tag).unwrap_or_else(|| tag.to_owned()),
        primary: "000-000".to_owned(),
        primary_is_number: true,
        name: Some("Sample".to_owned()),
    }
}

pub(crate) fn dto(row: &PrinterRow, config: &Config) -> Printer {
    let media = row.media();
    let opts = Options { content: row.content(), show_name: row.show_name, large: false };
    let fits = media.is_some_and(|(m, _)| fit::layout(&m, &opts, &sample(config)).is_ok());
    Printer {
        id: row.id,
        agent_id: row.agent_id,
        queue: row.queue.clone(),
        name: row.name.clone(),
        is_default: row.is_default,
        content: row.content(),
        show_name: row.show_name,
        media: media.map(|(m, _)| m),
        media_source: media.map(|(_, s)| s),
        manual_media: row.manual(),
        online: row.online,
        fits,
        waiting: row.waiting,
    }
}

async fn one(conn: &mut PgConnection, config: &Config, inv: Uuid, id: Uuid) -> AppResult<Printer> {
    let all = rows(conn, inv).await?;
    let row = all.iter().find(|p| p.id == id).ok_or(AppError::NotFound("printer"))?;
    Ok(dto(row, config))
}

/// The oldest printer becomes the default when the inventory has none left.
async fn promote_default(conn: &mut PgConnection, inv: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update printers set is_default = true
         where id = (select id from printers where inventory_id = $1 order by created_at, id limit 1)
           and not exists (select 1 from printers where inventory_id = $1 and is_default)",
        inv
    )
    .execute(conn)
    .await?;
    Ok(())
}

/// An agent without printers has nothing to print: its credential ends (spec *Revocation*).
async fn revoke_if_idle(conn: &mut PgConnection, agent: Uuid) -> AppResult<()> {
    sqlx::query!(
        "update print_agents set revoked_at = now()
         where id = $1 and revoked_at is null
           and not exists (select 1 from printers where agent_id = $1)",
        agent
    )
    .execute(conn)
    .await?;
    Ok(())
}

pub async fn list_printers(State(state): State<AppState>, m: Member<Viewer>) -> AppResult<Json<PrintersView>> {
    let mut conn = state.pool.acquire().await?;
    let all = rows(&mut conn, m.inventory_id).await?;
    let agents = sqlx::query!(
        r#"select id, name, version, last_seen_at, queues,
                  coalesce(last_seen_at > now() - interval '90 seconds', false) as "online!"
           from print_agents where inventory_id = $1 and revoked_at is null
           order by created_at, id"#,
        m.inventory_id
    )
    .fetch_all(&mut *conn)
    .await?;
    let agents = agents
        .into_iter()
        .map(|a| {
            let reported: Vec<QueueReport> = serde_json::from_value(a.queues).unwrap_or_default();
            PrinterAgent {
                id: a.id,
                name: a.name,
                version: a.version,
                online: a.online,
                last_seen_at: a.last_seen_at,
                queues: reported
                    .into_iter()
                    .map(|q| AgentQueue {
                        printer_id: all.iter().find(|p| p.agent_id == a.id && p.queue == q.queue).map(|p| p.id),
                        queue: q.queue,
                        make_model: q.make_model,
                        media: q.media,
                        media_source: q.media_source,
                    })
                    .collect(),
            }
        })
        .collect();
    Ok(Json(PrintersView {
        printers: all.iter().map(|r| dto(r, &state.config)).collect(),
        agents,
        setup_url: state.config.public_ui_url.as_ref().map(|u| format!("{u}/inv/{}/printers", m.inventory_id)),
    }))
}

pub async fn use_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<NewPrinter>,
) -> AppResult<(StatusCode, Json<Printer>)> {
    let mut v = Validator::new();
    let queue = v.text("queue", &req.queue, 1, 127);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let reported = sqlx::query_scalar!(
        "select queues from print_agents where id = $1 and inventory_id = $2 and revoked_at is null for update",
        req.agent_id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer_agent"))?;
    let reported: Vec<QueueReport> = serde_json::from_value(reported).unwrap_or_default();
    let q = reported.iter().find(|r| r.queue == queue).ok_or(AppError::NotFound("queue"))?;
    let (w, l, kind, source) = match (&q.media, q.media_source) {
        (Some(m), Some(s)) => (Some(m.width_mm), m.length_mm, Some(m.kind.as_str()), Some(s.as_str())),
        _ => (None, None, None, None),
    };
    let name: String = queue.chars().take(100).collect();
    let made = sqlx::query_scalar!(
        "insert into printers (id, inventory_id, agent_id, queue, name, is_default,
                               media_width_mm, media_length_mm, media_kind, media_source)
         values ($1, $2, $3, $4, $5,
                 not exists (select 1 from printers where inventory_id = $2 and is_default),
                 $6, $7, $8, $9)
         on conflict (agent_id, queue) do nothing
         returning id",
        Uuid::now_v7(),
        m.inventory_id,
        req.agent_id,
        queue,
        name,
        w,
        l,
        kind,
        source
    )
    .fetch_optional(&mut *tx)
    .await?;
    let id = match made {
        Some(id) => id,
        None => sqlx::query_scalar!("select id from printers where agent_id = $1 and queue = $2", req.agent_id, queue)
            .fetch_one(&mut *tx)
            .await?,
    };
    let printer = one(&mut tx, &state.config, m.inventory_id, id).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(printer)))
}

pub async fn update_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
    AppJson(req): AppJson<PrinterPatch>,
) -> AppResult<Json<Printer>> {
    let mut v = Validator::new();
    let name = match req.name {
        Patch::Absent => None,
        Patch::Null => { v.fail("name", "must not be null"); None }
        Patch::Value(n) => Some(v.text("name", &n, 1, 100)),
    };
    let make_default = match req.is_default {
        Patch::Absent => false,
        Patch::Value(true) => true,
        _ => { v.fail("is_default", "make another printer the default instead"); false }
    };
    let content = match req.content {
        Patch::Absent => None,
        Patch::Null => { v.fail("content", "must not be null"); None }
        Patch::Value(c) => Some(c),
    };
    let show_name = match req.show_name {
        Patch::Absent => None,
        Patch::Null => { v.fail("show_name", "must not be null"); None }
        Patch::Value(s) => Some(s),
    };
    let manual: Option<Option<Media>> = match req.manual_media {
        Patch::Absent => None,
        Patch::Null => Some(None),
        Patch::Value(media) => { media.validate(&mut v, "manual_media"); Some(Some(media)) }
    };
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    sqlx::query_scalar!("select id from printers where id = $1 and inventory_id = $2 for update", p.id, m.inventory_id)
        .fetch_optional(&mut *tx)
        .await?
        .ok_or(AppError::NotFound("printer"))?;
    if make_default {
        // The old default first, so the partial unique index never sees two.
        sqlx::query!("update printers set is_default = false where inventory_id = $1 and is_default and id <> $2", m.inventory_id, p.id)
            .execute(&mut *tx)
            .await?;
        sqlx::query!("update printers set is_default = true where id = $1", p.id).execute(&mut *tx).await?;
    }
    if let Some(n) = name {
        sqlx::query!("update printers set name = $2 where id = $1", p.id, n).execute(&mut *tx).await?;
    }
    if let Some(c) = content {
        sqlx::query!("update printers set content = $2 where id = $1", p.id, c.as_str()).execute(&mut *tx).await?;
    }
    if let Some(s) = show_name {
        sqlx::query!("update printers set show_name = $2 where id = $1", p.id, s).execute(&mut *tx).await?;
    }
    if let Some(mm) = manual {
        let value = mm.map(|x| serde_json::to_value(x)).transpose().map_err(anyhow::Error::from)?;
        sqlx::query!("update printers set manual_media = $2 where id = $1", p.id, value).execute(&mut *tx).await?;
    }
    let printer = one(&mut tx, &state.config, m.inventory_id, p.id).await?;
    tx.commit().await?;
    Ok(Json(printer))
}

pub async fn delete_printer(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    let gone = sqlx::query!(
        "delete from printers where id = $1 and inventory_id = $2 returning agent_id",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer"))?;
    promote_default(&mut tx, m.inventory_id).await?;
    revoke_if_idle(&mut tx, gone.agent_id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

pub async fn delete_agent(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    // The row goes, and with it its printers and their jobs: its credential matches nothing.
    sqlx::query_scalar!(
        "delete from print_agents where id = $1 and inventory_id = $2 and revoked_at is null returning id",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("printer_agent"))?;
    promote_default(&mut tx, m.inventory_id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
```

(`rustfmt` rewrites the one-line `Patch::Null => { …; None }` arms; that is fine.)

- [ ] **Step 5: Run them and see them pass**

```bash
git add api/src/printing/printers.rs api/src/printing/agent.rs
git commit -m "feat(api): queues, printers, the default, chosen media, revocation" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_printers --test printing_pairing --test printing_schema; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: The mutations**

MP2 is must-run (Task 14). MP13 and MP14 as named on their tests. MP14 is decisive because `use_printer`'s lookup is the only place the pair (agent, inventory) is checked on this route; the insert takes `m.inventory_id` for the printer, so without the check a printer of the Workshop would be driven by the Home agent — and that agent could then take Workshop jobs through `jobs::take`, which trusts the printer row.

---

## Task 11: Jobs — print, test print, the ceiling, cancel

**Files:**
- Create: `api/src/printing/wake.rs`, `api/tests/printing_jobs.rs`
- Modify: `api/src/printing/jobs.rs`, `api/src/printing/mod.rs`, `api/src/items/handlers.rs`, `api/src/lib.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/printing/wake.rs
#[derive(Clone, Default)] pub struct Wake
impl Wake { pub fn handle(&self, agent: Uuid) -> Arc<Notify>; pub fn notify(&self, agent: Uuid) }
// api/src/lib.rs
pub struct AppState { …, pub print_wake: printing::wake::Wake }
// api/src/items/handlers.rs
pub(crate) async fn ensure_generated_tag(tx: &mut Transaction<'_, Postgres>, inventory_id: Uuid, item_id: Uuid) -> AppResult<String>
// api/src/printing/jobs.rs
pub const MAX_WAITING: i64 = 500;
pub const MAX_REDRAWS: u32 = 3;
pub(crate) struct JobOptions { pub content: LabelContent, pub show_name: bool, pub large: bool, pub redraws: u32, pub label: Option<LabelText> }
pub(crate) struct JobMedia { pub media: Media, pub source: MediaSource, pub page_length_mm: f32 }   // serde: the Media fields flattened + "source", "page_length_mm"
pub(crate) async fn check_ceiling(conn: &mut PgConnection, inv: Uuid) -> AppResult<()>
pub(crate) async fn enqueue(state: &AppState, tx: Transaction<'_, Postgres>, inv: Uuid, printer: &PrinterRow,
                            media: (Media, MediaSource), item_id: Option<Uuid>, user: Uuid, opts: Options, text: LabelText) -> AppResult<PrintJob>
pub(crate) async fn get(conn: &mut PgConnection, inv: Uuid, id: Uuid) -> AppResult<PrintJob>
```

- [ ] **Step 1: The failing tests**

Create `api/tests/printing_jobs.rs`:

```rust
//! Print jobs (spec *Printing*, *Security and limits*; label printers plan, tasks 11 and 12).

mod common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

fn print_path(inv: Uuid, item: Uuid) -> String {
    format!("/inventories/{inv}/items/{item}/print")
}

/// The width of a PDF's page in millimetres, from its MediaBox.
fn page_mm(pdf: &[u8]) -> (f32, f32) {
    let s = String::from_utf8_lossy(pdf);
    let at = s.find("/MediaBox [").unwrap() + "/MediaBox [".len();
    let n: Vec<f32> = s[at..].split(']').next().unwrap().split_whitespace().map(|v| v.parse().unwrap()).collect();
    (n[2] * 25.4 / 72.0, n[3] * 25.4 / 72.0)
}

async fn pdf_of(pool: &PgPool, job: &str) -> Option<Vec<u8>> {
    sqlx::query_scalar("select pdf from print_jobs where id = $1::uuid")
        .bind(job)
        .fetch_one(pool)
        .await
        .unwrap()
}

#[sqlx::test]
async fn an_editor_prints_on_the_default_printer_and_the_item_gets_one_tag(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Akkuschrauber" })).await;
    let editor = direct_member(&pool, inv, "editor@example.com", "editor").await;
    let job = app.post(&print_path(inv, item), &editor.token, json!({})).await.expect(StatusCode::ACCEPTED).json()["job"].clone();
    assert_eq!(job["state"], "waiting");
    assert_eq!(job["printer_name"], QUEUE);
    assert_eq!(job["item_id"], item.to_string());
    assert_eq!(job["item_name"], "Akkuschrauber");
    let (w, h) = page_mm(&pdf_of(&pool, job["id"].as_str().unwrap()).await.unwrap());
    assert!((w - 62.0).abs() < 0.01 && (20.0..=120.0).contains(&h), "{w} × {h}");
    app.post(&print_path(inv, item), &editor.token, json!({})).await.expect(StatusCode::ACCEPTED);
    let detail = app.get(&format!("/inventories/{inv}/items/{item}"), &owner.token).await.json();
    let tags: Vec<&str> = detail["tags"].as_array().unwrap().iter().map(|t| t.as_str().unwrap()).collect();
    assert_eq!(tags.len(), 1, "one generated tag however often it prints: {tags:?}");
    assert!(tags[0].starts_with("tt-"));
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    assert_eq!(view["printers"][0]["waiting"], 2);
}

#[sqlx::test]
async fn no_printer_unknown_printer_and_unknown_media_are_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let none = app.post(&print_path(inv, item), &owner.token, json!({})).await;
    assert_eq!(none.status, StatusCode::CONFLICT);
    assert_eq!(none.json()["error"]["details"]["reason"], "no_printer");
    let (agent, credential) = pair(&app, &owner, inv, "pi").await;
    report(&app, &credential, json!([{ "queue": "Dymo", "make_model": null, "media": null, "media_source": null }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    use_queue(&app, &owner, inv, agent, "Dymo").await;
    let unknown = app.post(&print_path(inv, item), &owner.token, json!({})).await;
    assert_eq!(unknown.status, StatusCode::CONFLICT);
    assert_eq!(unknown.json()["error"]["details"]["reason"], "media_unknown");
    let elsewhere = app.post(&print_path(inv, item), &owner.token, json!({ "printer_id": Uuid::now_v7() })).await;
    assert_eq!(elsewhere.status, StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn a_label_too_small_is_refused_before_anything_is_stored(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let (agent, credential) = pair(&app, &owner, inv, "pi").await;
    report(&app, &credential, json!([{ "queue": "PT", "make_model": null,
        "media": { "width_mm": 12.0, "length_mm": null, "kind": "continuous" }, "media_source": "printer" }]))
        .await
        .expect(StatusCode::NO_CONTENT);
    use_queue(&app, &owner, inv, agent, "PT").await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let refused = app.post(&print_path(inv, item), &owner.token, json!({})).await;
    assert_eq!(refused.status, StatusCode::CONFLICT);
    assert_eq!(refused.json()["error"]["details"]["reason"], "label_too_small");
    let detail = app.get(&format!("/inventories/{inv}/items/{item}"), &owner.token).await.json();
    assert_eq!(detail["tags"], json!([]), "a refused label mints no tag");
    let jobs: i64 = sqlx::query_scalar("select count(*) from print_jobs").fetch_one(&pool).await.unwrap();
    assert_eq!(jobs, 0);
    app.post(&print_path(inv, item), &owner.token, json!({ "content": "number_only" }))
        .await
        .expect(StatusCode::ACCEPTED);
}

/// Mutation (MP5, must-run): `if waiting >= MAX_WAITING` -> `if false` in `check_ceiling` -> the
/// 501st job is accepted and the `CONFLICT` assertion fails; `check_ceiling` is the only count.
#[sqlx::test]
async fn the_501st_waiting_job_is_print_queue_full(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    sqlx::query(
        "insert into print_jobs (id, inventory_id, printer_id, options, media, pdf)
         select gen_random_uuid(), $1, $2, '{}', '{}', '\\x25504446' from generate_series(1, 500)",
    )
    .bind(inv)
    .bind(r.printer_id)
    .execute(&pool)
    .await
    .unwrap();
    let full = app.post(&print_path(inv, item), &owner.token, json!({})).await;
    assert_eq!(full.status, StatusCode::CONFLICT, "{}", full.text());
    assert_eq!(full.json()["error"]["details"]["reason"], "print_queue_full");
    let test = app.post(&format!("/inventories/{inv}/printers/{}/test", r.printer_id), &owner.token, json!({})).await;
    assert_eq!(test.status, StatusCode::CONFLICT, "a test print counts too");
    let one: Uuid = sqlx::query_scalar("select id from print_jobs limit 1").fetch_one(&pool).await.unwrap();
    app.delete(&format!("/inventories/{inv}/print-jobs/{one}"), &owner.token).await.expect(StatusCode::NO_CONTENT);
    app.post(&print_path(inv, item), &owner.token, json!({})).await.expect(StatusCode::ACCEPTED);
}

#[sqlx::test]
async fn a_waiting_job_is_cancelled_once_and_cancel_all_clears_the_printer(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let item = create_item(&app, &owner, inv, json!({ "name": "Drill" })).await;
    let mut ids = Vec::new();
    for _ in 0..3 {
        let job = app.post(&print_path(inv, item), &owner.token, json!({})).await.expect(StatusCode::ACCEPTED).json();
        ids.push(job["job"]["id"].as_str().unwrap().to_owned());
    }
    app.delete(&format!("/inventories/{inv}/print-jobs/{}", ids[0]), &owner.token).await.expect(StatusCode::NO_CONTENT);
    let again = app.delete(&format!("/inventories/{inv}/print-jobs/{}", ids[0]), &owner.token).await;
    assert_eq!(again.status, StatusCode::CONFLICT);
    assert_eq!(again.json()["error"]["details"]["reason"], "job_not_waiting");
    assert!(pdf_of(&pool, &ids[0]).await.is_none(), "a cancelled job keeps no PDF");
    app.delete(&format!("/inventories/{inv}/printers/{}/jobs", r.printer_id), &owner.token).await.expect(StatusCode::NO_CONTENT);
    let list = app.get(&format!("/inventories/{inv}/printers/{}/jobs", r.printer_id), &owner.token).await.expect(StatusCode::OK).json();
    let states: Vec<&str> = list["jobs"].as_array().unwrap().iter().map(|j| j["state"].as_str().unwrap()).collect();
    assert_eq!(states, ["cancelled", "cancelled", "cancelled"]);
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let foreign = app.get(&format!("/inventories/{workshop}/print-jobs/{}", ids[1]), &owner.token).await;
    assert_eq!(foreign.status, StatusCode::NOT_FOUND, "a job is read through its own inventory only");
}

#[sqlx::test]
async fn a_test_print_is_a_job_without_an_item(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let job = app
        .post(&format!("/inventories/{inv}/printers/{}/test", r.printer_id), &owner.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED)
        .json();
    assert!(job["item_id"].is_null());
    let primary: String = sqlx::query_scalar("select options->'label'->>'primary' from print_jobs")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(primary, "taldro test");
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/printing_jobs.rs && git commit -m "test(api): printing -- the default printer, one tag, refusals, the ceiling, cancel" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_jobs; echo "EXIT=$?"'
```

Expected: every test FAILS with `501` from the print, test or cancel route, `EXIT=100`.

- [ ] **Step 3: One generated tag, shared**

In `api/src/items/handlers.rs`, extract the body of `generate_tag` after `ensure_live_item` into:

```rust
/// The item's generated `tt-` tag, minted when it has none (spec "Fresh tags for printing"). In the
/// caller's transaction, under `lock_inventory`: `generate_tag` and the label printers' print route
/// share it, so a label printed on a printer and a sheet printed on paper carry the same code.
pub(crate) async fn ensure_generated_tag(
    tx: &mut sqlx::Transaction<'_, sqlx::Postgres>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<String> {
    let held: Vec<String> = sqlx::query_scalar!(
        "select tag from item_tags where item_id = $1 and kind = 'tag' order by tag",
        item_id
    )
    .fetch_all(&mut **tx)
    .await?;
    if let Some(existing) = held.iter().find(|t| generate::is_generated(t)) {
        return Ok(existing.clone());
    }
    if held.len() >= tags::MAX_TAGS {
        return Err(AppError::field("tags", &format!("must have at most {} tags", tags::MAX_TAGS)));
    }
    for attempt in 1..=GENERATE_ATTEMPTS {
        let candidate = generate::mint(&mut rand::thread_rng());
        match tags::claim(&mut *tx, inventory_id, item_id, std::slice::from_ref(&candidate), tags::Kind::Tag).await {
            Ok(()) => return Ok(candidate),
            // Somebody already holds the string; `claim` left the transaction usable.
            Err(AppError::TagTaken { .. }) | Err(AppError::NumberRetired { .. }) if attempt < GENERATE_ATTEMPTS => {}
            Err(e) => return Err(e),
        }
    }
    Err(AppError::Internal(anyhow::anyhow!("{GENERATE_ATTEMPTS} minted tags were all taken")))
}
```

and `generate_tag`'s body becomes:

```rust
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    let tag = ensure_generated_tag(&mut tx, m.inventory_id, p.id).await?;
    let url = state.config.tag_link(&tag);
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(GeneratedTag { tag, url })))
```

(If `tags::claim` takes `&mut Transaction`, `&mut *tx` is that; if it takes `&mut PgConnection`, the same expression coerces.) `tests/tags_generate.rs` is the proof that nothing changed for the sheet.

- [ ] **Step 4: The wake**

Create `api/src/printing/wake.rs`:

```rust
//! How a new job reaches a waiting agent (label printers plan, decided question 4): one
//! `tokio::sync::Notify` per agent, in this process. A long-poll registers interest before it looks
//! for a job and re-checks every `Config::print_recheck`, so a job made on another replica is found
//! within that interval and nothing is ever lost.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use tokio::sync::Notify;
use uuid::Uuid;

#[derive(Clone, Default)]
pub struct Wake {
    waiters: Arc<Mutex<HashMap<Uuid, Arc<Notify>>>>,
}

impl Wake {
    /// The agent's notifier, made on first use. One entry per agent that ever long-polled here:
    /// bounded by the number of agents.
    pub fn handle(&self, agent: Uuid) -> Arc<Notify> {
        self.waiters.lock().expect("the wake map").entry(agent).or_default().clone()
    }

    /// Wakes every request of `agent` that is waiting now (or has enabled its `Notified`).
    pub fn notify(&self, agent: Uuid) {
        if let Some(n) = self.waiters.lock().expect("the wake map").get(&agent) {
            n.notify_waiters();
        }
    }
}
```

In `api/src/printing/mod.rs` add `pub mod wake;`. In `api/src/lib.rs`, `AppState` gains after `pairing_limiter`:

```rust
    /// Wakes a print agent's long-poll when a job for it is made (label printers plan, decided
    /// question 4). Shared by every clone of the state.
    pub print_wake: printing::wake::Wake,
```

and the `AppState { … }` literal in `with_parts` gains `print_wake: printing::wake::Wake::default(),`.

- [ ] **Step 5: The job routes**

Replace the handler bodies of `api/src/printing/jobs.rs` (keep the `utoipa::path` attributes, remove every `501` row). Imports: `serde::{Deserialize, Serialize}`, `sqlx::{PgConnection, Postgres, Transaction}`, `uuid::Uuid`, `crate::items::queries`, `crate::labels::{self, LabelText, Options}`, `crate::printing::dto::{JobState, LabelContent, Media, MediaSource}`, `crate::printing::printers::{self, PrinterRow}`.

```rust
/// At most this many waiting jobs per inventory (spec *Security and limits*).
pub const MAX_WAITING: i64 = 500;
/// A job is redrawn for a swapped roll at most this often (decided question 11).
pub const MAX_REDRAWS: u32 = 3;

/// What a job was asked for, and -- until it finishes -- its words, for a redraw.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub(crate) struct JobOptions {
    pub content: LabelContent,
    pub show_name: bool,
    pub large: bool,
    #[serde(default)]
    pub redraws: u32,
    #[serde(default)]
    pub label: Option<LabelText>,
}

/// The media a job was drawn for, and where that reading came from.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub(crate) struct JobMedia {
    #[serde(flatten)]
    pub media: Media,
    pub source: MediaSource,
    /// The drawn page's length (`Layout::page_h`).
    pub page_length_mm: f32,
}

pub(crate) async fn check_ceiling(conn: &mut PgConnection, inv: Uuid) -> AppResult<()> {
    let waiting = sqlx::query_scalar!(
        r#"select count(*) as "n!" from print_jobs where inventory_id = $1 and state = 'waiting'"#,
        inv
    )
    .fetch_one(conn)
    .await?;
    if waiting >= MAX_WAITING {
        return Err(AppError::PrintQueueFull);
    }
    Ok(())
}

/// Draws the label, stores the job, commits, wakes the agent. A label that does not fit is
/// refused here, before anything is stored (the caller's transaction rolls back with it).
#[allow(clippy::too_many_arguments)]
pub(crate) async fn enqueue(
    state: &AppState,
    mut tx: Transaction<'_, Postgres>,
    inv: Uuid,
    printer: &PrinterRow,
    media: (Media, MediaSource),
    item_id: Option<Uuid>,
    user: Uuid,
    opts: Options,
    text: LabelText,
) -> AppResult<PrintJob> {
    let drawn = labels::render(&media.0, &opts, &text).map_err(|_| AppError::LabelTooSmall)?;
    let id = Uuid::now_v7();
    let options = serde_json::to_value(JobOptions {
        content: opts.content,
        show_name: opts.show_name,
        large: opts.large,
        redraws: 0,
        label: Some(text),
    })
    .map_err(anyhow::Error::from)?;
    let media_json = serde_json::to_value(JobMedia { media: media.0, source: media.1, page_length_mm: drawn.layout.page_h })
        .map_err(anyhow::Error::from)?;
    sqlx::query!(
        "insert into print_jobs (id, inventory_id, printer_id, item_id, created_by, options, media, pdf)
         values ($1, $2, $3, $4, $5, $6, $7, $8)",
        id,
        inv,
        printer.id,
        item_id,
        user,
        options,
        media_json,
        drawn.pdf
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    state.print_wake.notify(printer.agent_id);
    metrics::counter!("taldro_print_jobs_total", "state" => "waiting").increment(1);
    let mut conn = state.pool.acquire().await?;
    get(&mut conn, inv, id).await
}

struct JobRow {
    id: Uuid,
    printer_id: Uuid,
    printer_name: String,
    item_id: Option<Uuid>,
    item_name: Option<String>,
    state: String,
    reason: Option<String>,
    created_at: time::OffsetDateTime,
    sent_at: Option<time::OffsetDateTime>,
    finished_at: Option<time::OffsetDateTime>,
}

impl From<JobRow> for PrintJob {
    fn from(r: JobRow) -> PrintJob {
        PrintJob {
            id: r.id,
            printer_id: r.printer_id,
            printer_name: r.printer_name,
            item_id: r.item_id,
            item_name: r.item_name,
            state: JobState::parse(&r.state).unwrap_or(JobState::Failed),
            reason: r.reason,
            created_at: r.created_at,
            sent_at: r.sent_at,
            finished_at: r.finished_at,
        }
    }
}

pub(crate) async fn get(conn: &mut PgConnection, inv: Uuid, id: Uuid) -> AppResult<PrintJob> {
    let row = sqlx::query_as!(
        JobRow,
        r#"select j.id, j.printer_id, p.name as printer_name, j.item_id, i.name as "item_name?",
                  j.state, j.reason, j.created_at, j.sent_at, j.finished_at
           from print_jobs j join printers p on p.id = j.printer_id left join items i on i.id = j.item_id
           where j.id = $1 and j.inventory_id = $2"#,
        id,
        inv
    )
    .fetch_optional(conn)
    .await?
    .ok_or(AppError::NotFound("print_job"))?;
    Ok(row.into())
}

pub async fn print_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
    AppJson(req): AppJson<PrintRequest>,
) -> AppResult<(StatusCode, Json<PrintQueued>)> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    let printer = printers::pick(&mut tx, m.inventory_id, req.printer_id).await?;
    let media = printer.media().ok_or(AppError::PrinterMediaUnknown)?;
    check_ceiling(&mut tx, m.inventory_id).await?;
    let tag = crate::items::handlers::ensure_generated_tag(&mut tx, m.inventory_id, p.id).await?;
    let item = sqlx::query!("select name, number from items where id = $1", p.id)
        .fetch_one(&mut *tx)
        .await?;
    // A number when the item has one; its name otherwise ("with item numbering off, number
    // means the name").
    let text = LabelText {
        link: state.config.tag_link(&tag).unwrap_or(tag),
        primary: item.number.clone().unwrap_or_else(|| item.name.clone()),
        primary_is_number: item.number.is_some(),
        name: item.number.is_some().then(|| item.name.clone()),
    };
    let opts = Options {
        content: req.content.unwrap_or_else(|| printer.content()),
        show_name: req.show_name.unwrap_or(printer.show_name),
        large: req.large.unwrap_or(false),
    };
    let job = enqueue(&state, tx, m.inventory_id, &printer, media, Some(p.id), m.user.id, opts, text).await?;
    Ok((StatusCode::ACCEPTED, Json(PrintQueued { job })))
}

pub async fn test_print(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<(StatusCode, Json<PrintJob>)> {
    let mut tx = state.pool.begin().await?;
    let printer = printers::pick(&mut tx, m.inventory_id, Some(p.id)).await?;
    let media = printer.media().ok_or(AppError::PrinterMediaUnknown)?;
    check_ceiling(&mut tx, m.inventory_id).await?;
    let link = state
        .config
        .public_ui_url
        .as_ref()
        .map_or_else(|| m.inventory_id.to_string(), |u| format!("{u}/inv/{}", m.inventory_id));
    let text = LabelText { link, primary: "taldro test".to_owned(), primary_is_number: false, name: None };
    let opts = Options { content: printer.content(), show_name: false, large: false };
    let job = enqueue(&state, tx, m.inventory_id, &printer, media, None, m.user.id, opts, text).await?;
    Ok((StatusCode::ACCEPTED, Json(job)))
}

pub async fn list_printer_jobs(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<Json<PrintJobs>> {
    let mut conn = state.pool.acquire().await?;
    printers::pick(&mut conn, m.inventory_id, Some(p.id)).await?;
    let rows = sqlx::query_as!(
        JobRow,
        r#"select j.id, j.printer_id, pr.name as printer_name, j.item_id, i.name as "item_name?",
                  j.state, j.reason, j.created_at, j.sent_at, j.finished_at
           from print_jobs j join printers pr on pr.id = j.printer_id left join items i on i.id = j.item_id
           where j.printer_id = $1
             and (j.state in ('waiting', 'sent') or j.finished_at > now() - interval '30 days')
           order by j.created_at desc, j.id desc
           limit 200"#,
        p.id
    )
    .fetch_all(&mut *conn)
    .await?;
    Ok(Json(PrintJobs { jobs: rows.into_iter().map(Into::into).collect() }))
}

pub async fn cancel_all_jobs(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<PrinterPath>,
) -> AppResult<StatusCode> {
    let mut conn = state.pool.acquire().await?;
    printers::pick(&mut conn, m.inventory_id, Some(p.id)).await?;
    let done = sqlx::query!(
        "update print_jobs set state = 'cancelled', finished_at = now(), pdf = null, options = options - 'label'
         where printer_id = $1 and state = 'waiting'",
        p.id
    )
    .execute(&mut *conn)
    .await?
    .rows_affected();
    metrics::counter!("taldro_print_jobs_total", "state" => "cancelled").increment(done);
    Ok(StatusCode::NO_CONTENT)
}

pub async fn get_print_job(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(j): AppPath<JobPath>,
) -> AppResult<Json<PrintJob>> {
    let mut conn = state.pool.acquire().await?;
    Ok(Json(get(&mut conn, m.inventory_id, j.job).await?))
}

pub async fn cancel_job(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(j): AppPath<JobPath>,
) -> AppResult<StatusCode> {
    let done = sqlx::query!(
        "update print_jobs set state = 'cancelled', finished_at = now(), pdf = null, options = options - 'label'
         where id = $1 and inventory_id = $2 and state = 'waiting'",
        j.job,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?
    .rows_affected();
    if done == 0 {
        let exists = sqlx::query_scalar!(
            r#"select exists (select 1 from print_jobs where id = $1 and inventory_id = $2) as "e!""#,
            j.job,
            m.inventory_id
        )
        .fetch_one(&state.pool)
        .await?;
        return Err(if exists { AppError::PrintJobNotWaiting } else { AppError::NotFound("print_job") });
    }
    metrics::counter!("taldro_print_jobs_total", "state" => "cancelled").increment(1);
    Ok(StatusCode::NO_CONTENT)
}
```

- [ ] **Step 6: Run them and see them pass**

```bash
git add api/src/printing/wake.rs api/src/printing/mod.rs api/src/printing/jobs.rs api/src/items/handlers.rs api/src/lib.rs
git commit -m "feat(api): printing -- one tag, the label drawn for the loaded media, the ceiling, cancel" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_jobs --test tags_generate --test printing_printers; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 7: The mutations**

MP5 is must-run (Task 14): `check_ceiling` is the only count of waiting jobs, and `print_item` and `test_print` both call it under the inventory lock (`print_item`) or before the insert (`test_print`), so nothing else refuses the 501st. MP10 is Task 12's (it needs a sent job).

---

## Task 12: The long-poll, results, redraws, the deadline, the gauge and the sweep

**Files:**
- Create: `api/src/printing/sweep.rs`
- Modify: `api/src/printing/agent.rs`, `api/src/printing/jobs.rs`, `api/src/printing/mod.rs`, `api/src/lib.rs`, `api/src/metrics.rs`, `api/src/tasks.rs`, `api/tests/printing_jobs.rs`
- Branch: `feat/printers-api`

**Interfaces:**

```rust
// api/src/printing/agent.rs
pub const NEXT_JOB_PATH: &str = "/api/v1/agent/jobs/next";
pub const MAX_WAIT: u32 = 25;
pub const LONG_POLL_EXTRA: Duration = Duration::from_secs(30);
// api/src/printing/jobs.rs
pub(crate) async fn take(pool: &PgPool, agent: Uuid) -> AppResult<Option<AgentJob>>
pub(crate) async fn finish(pool: &PgPool, job: Uuid, agent: Uuid, state: &str, reason: Option<&str>) -> AppResult<()>
pub(crate) async fn redraw(state: &AppState, job: Uuid, agent: Uuid, media: Media) -> AppResult<()>
pub(crate) fn valid_reason(r: &str) -> bool
// api/src/printing/sweep.rs
pub async fn run(pool: &PgPool) -> AppResult<u64>
```

- [ ] **Step 1: The failing tests**

Append to `api/tests/printing_jobs.rs`:

```rust
async fn printed_job(app: &App, owner: &Session, r: &Rig) -> String {
    let item = create_item(app, owner, owner.inventory_id, json!({ "name": "Drill" })).await;
    app.post(&print_path(owner.inventory_id, item), &owner.token, json!({}))
        .await
        .expect(StatusCode::ACCEPTED)
        .json()["job"]["id"]
        .as_str()
        .unwrap()
        .to_owned()
}

#[sqlx::test]
async fn an_agent_takes_the_job_prints_it_and_reports(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    let job = next(&app, &r.credential, 0).await.expect(StatusCode::OK).json();
    assert_eq!(job["job_id"], id.as_str());
    assert_eq!(job["queue"], QUEUE);
    assert_eq!(job["media"], roll62());
    assert_eq!(job["media_source"], "printer");
    use base64::Engine;
    let pdf = base64::engine::general_purpose::STANDARD.decode(job["pdf_base64"].as_str().unwrap()).unwrap();
    assert!(pdf.starts_with(b"%PDF-"));
    assert_eq!(job.as_object().unwrap().len(), 6, "the PDF and its media, nothing else: {job}");
    assert!((20.0..=120.0).contains(&job["page_length_mm"].as_f64().unwrap()));
    let sent = app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token).await.json();
    assert_eq!(sent["state"], "sent");
    result(&app, &r.credential, &id, json!({ "state": "printed" })).await.expect(StatusCode::NO_CONTENT);
    let done = app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token).await.json();
    assert_eq!(done["state"], "printed");
    assert!(!done["finished_at"].is_null());
    let again = result(&app, &r.credential, &id, json!({ "state": "failed", "reason": "offline" })).await;
    assert_eq!(again.status, StatusCode::NOT_FOUND, "a printed job is final");
}

/// Mutation (MP12): drop `pdf = null,` from `jobs::finish` -> the PDF survives and the first
/// assertion fails.
#[sqlx::test]
async fn a_printed_job_keeps_no_label(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    result(&app, &r.credential, &id, json!({ "state": "printed" })).await.expect(StatusCode::NO_CONTENT);
    assert!(pdf_of(&pool, &id).await.is_none(), "the PDF is gone once printed");
    let label: Option<serde_json::Value> = sqlx::query_scalar("select options->'label' from print_jobs where id = $1::uuid")
        .bind(&id)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert!(label.is_none(), "and so are its words");
}

/// Mutation (MP1, must-run): `where p.agent_id = $1` -> `where $1::uuid is not null` in
/// `jobs::take` -> Home's agent takes the Workshop's job and the first `NO_CONTENT` fails. The
/// take query is the only filter between an agent and every job in the database.
#[sqlx::test]
async fn an_agent_never_sees_another_inventorys_jobs(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let workshop = create_inventory(&app, &owner, "Workshop").await;
    let home = rig(&app, &owner, owner.inventory_id).await;
    let other = rig(&app, &owner, workshop).await;
    let item = create_item(&app, &owner, workshop, json!({ "name": "Saw" })).await;
    app.post(&print_path(workshop, item), &owner.token, json!({})).await.expect(StatusCode::ACCEPTED);
    let res = next(&app, &home.credential, 0).await;
    assert_eq!(res.status, StatusCode::NO_CONTENT, "Home's agent got {}", res.text());
    next(&app, &other.credential, 0).await.expect(StatusCode::OK);
}

/// Mutation (MP6, must-run): `interval '90 seconds'` -> `interval '0 seconds'` in `jobs::take` ->
/// the second `next` hands the same job out again and the `NO_CONTENT` assertion fails. Nothing
/// else keeps a sent job from a second print while its agent is still printing it.
#[sqlx::test]
async fn a_sent_job_is_not_handed_out_again_while_its_agent_works_on_it(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let res = next(&app, &r.credential, 0).await;
    assert_eq!(res.status, StatusCode::NO_CONTENT, "{}", res.text());
    sqlx::query("update print_jobs set sent_at = now() - interval '91 seconds'").execute(&pool).await.unwrap();
    let again = next(&app, &r.credential, 0).await.expect(StatusCode::OK).json();
    assert_eq!(again["job_id"], id.as_str(), "a crashed agent gets its job back after 90 s");
}

/// Mutation (MP9): `and p.agent_id = $2` -> `and $2::uuid is not null` in `jobs::finish` -> the
/// other agent's report lands and the `NOT_FOUND` assertion fails.
#[sqlx::test]
async fn an_agent_cannot_report_another_agents_job(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let mine = rig(&app, &owner, inv).await;
    let other = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &mine).await;
    next(&app, &mine.credential, 0).await.expect(StatusCode::OK);
    let res = result(&app, &other.credential, &id, json!({ "state": "printed" })).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND, "{}", res.text());
    let job = app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token).await.json();
    assert_eq!(job["state"], "sent");
}

/// Mutation (MP10): drop `and state = 'waiting'` from `cancel_job` -> the sent job is cancelled
/// (204) while its agent prints it, and the `CONFLICT` assertion fails.
#[sqlx::test]
async fn a_sent_job_cannot_be_cancelled(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let res = app.delete(&format!("/inventories/{}/print-jobs/{id}", owner.inventory_id), &owner.token).await;
    assert_eq!(res.status, StatusCode::CONFLICT, "{}", res.text());
    assert_eq!(res.json()["error"]["details"]["reason"], "job_not_waiting");
}

/// Mutation (MP11): `labels::render(&media,` -> `labels::render(&old.media,` in `jobs::redraw` ->
/// the job is handed out again drawn for the old roll and the page-width assertion fails.
#[sqlx::test]
async fn a_swapped_roll_redraws_the_job_for_the_new_media(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    result(&app, &r.credential, &id, json!({ "state": "media_changed", "media": die(29.0, 90.0) }))
        .await
        .expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token).await.json()["state"], "waiting");
    let job = next(&app, &r.credential, 0).await.expect(StatusCode::OK).json();
    assert_eq!(job["media"], die(29.0, 90.0));
    use base64::Engine;
    let pdf = base64::engine::general_purpose::STANDARD.decode(job["pdf_base64"].as_str().unwrap()).unwrap();
    let (w, h) = page_mm(&pdf);
    assert!((w - 29.0).abs() < 0.01 && (h - 90.0).abs() < 0.01, "redrawn for 29 × 90: {w} × {h}");
    let view = app.get(&format!("/inventories/{inv}/printers"), &owner.token).await.json();
    assert_eq!(view["printers"][0]["media"], die(29.0, 90.0), "the printer knows what is loaded now");
}

#[sqlx::test]
async fn the_fourth_swap_fails_the_job(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let inv = owner.inventory_id;
    let r = rig(&app, &owner, inv).await;
    let id = printed_job(&app, &owner, &r).await;
    for round in 0..4 {
        next(&app, &r.credential, 0).await.expect(StatusCode::OK);
        let media = if round % 2 == 0 { die(29.0, 90.0) } else { roll62() };
        result(&app, &r.credential, &id, json!({ "state": "media_changed", "media": media }))
            .await
            .expect(StatusCode::NO_CONTENT);
    }
    let job = app.get(&format!("/inventories/{inv}/print-jobs/{id}"), &owner.token).await.json();
    assert_eq!(job["state"], "failed");
    assert_eq!(job["reason"], "media_changed");
}

#[sqlx::test]
async fn a_failed_job_says_why_and_a_bad_reason_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let id = printed_job(&app, &owner, &r).await;
    next(&app, &r.credential, 0).await.expect(StatusCode::OK);
    let bad = result(&app, &r.credential, &id, json!({ "state": "failed", "reason": "<script>" })).await;
    assert_eq!(bad.status, StatusCode::UNPROCESSABLE_ENTITY);
    result(&app, &r.credential, &id, json!({ "state": "failed", "reason": "media-empty" }))
        .await
        .expect(StatusCode::NO_CONTENT);
    let job = app.get(&format!("/inventories/{}/print-jobs/{id}", owner.inventory_id), &owner.token).await.json();
    assert_eq!((job["state"].as_str(), job["reason"].as_str()), (Some("failed"), Some("media-empty")));
}

/// Mutation (MP8): drop `state.print_wake.notify(printer.agent_id);` in `jobs::enqueue` -> with a
/// one-hour re-check the long-poll sleeps through the new job and answers 204 after 25 s; the
/// `OK` assertion fails.
#[sqlx::test]
async fn a_waiting_agent_is_woken_by_a_new_job(pool: PgPool) {
    let mut config = taldro::config::Config::for_tests();
    config.print_recheck = std::time::Duration::from_secs(3600);
    let app = App::with_config(pool.clone(), config);
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let item = create_item(&app, &owner, owner.inventory_id, json!({ "name": "Drill" })).await;
    let (polled, printed) = tokio::join!(next(&app, &r.credential, 25), async {
        tokio::time::sleep(std::time::Duration::from_millis(300)).await;
        app.post(&print_path(owner.inventory_id, item), &owner.token, json!({})).await
    });
    assert_eq!(printed.status, StatusCode::ACCEPTED);
    assert_eq!(polled.status, StatusCode::OK, "the new job woke the waiting agent: {}", polled.text());
}

#[sqlx::test]
async fn the_long_poll_answers_204_when_nothing_comes(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let started = std::time::Instant::now();
    next(&app, &r.credential, 1).await.expect(StatusCode::NO_CONTENT);
    assert!(started.elapsed() >= std::time::Duration::from_millis(900), "it held the request");
}

#[sqlx::test]
async fn the_sweep_forgets_finished_jobs_after_30_days(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let r = rig(&app, &owner, owner.inventory_id).await;
    let old = printed_job(&app, &owner, &r).await;
    let fresh = printed_job(&app, &owner, &r).await;
    sqlx::query("update print_jobs set state = 'printed', finished_at = now() - interval '31 days', pdf = null where id = $1::uuid")
        .bind(&old)
        .execute(&pool)
        .await
        .unwrap();
    taldro::printing::sweep::run(&pool).await.unwrap();
    let left: Vec<Uuid> = sqlx::query_scalar("select id from print_jobs").fetch_all(&pool).await.unwrap();
    assert_eq!(left, [fresh.parse::<Uuid>().unwrap()], "a waiting job never expires");
}
```

In `api/src/lib.rs`, at the end:

```rust
#[cfg(test)]
mod deadline_tests {
    use super::*;

    /// Mutation (MP21): drop the `NEXT_JOB_PATH` arm of `deadline_for` -> the long-poll gets the
    /// plain 30 s and the first assertion fails.
    #[test]
    fn the_long_poll_outlives_the_request_timeout() {
        let configured = Duration::from_secs(30);
        assert_eq!(deadline_for(&Method::GET, "/api/v1/agent/jobs/next", configured), Duration::from_secs(60));
        assert_eq!(deadline_for(&Method::GET, "/api/v1/agent/printers", configured), configured);
        assert_eq!(deadline_for(&Method::POST, "/api/v1/agent/jobs/next", configured), configured);
    }
}
```

- [ ] **Step 2: Run them and see them fail**

```bash
git add api/tests/printing_jobs.rs api/src/lib.rs && git commit -m "test(api): the long-poll, results, redraws, the wake, the sweep" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_jobs --lib deadline_tests; echo "EXIT=$?"'
```

Expected: the Task 12 tests FAIL with `401`/`501` from `next` (the extractor passes now; the handler answers 501) and a compile error for `taldro::printing::sweep`, `EXIT=101`.

- [ ] **Step 3: Take, finish, redraw**

Append to `api/src/printing/jobs.rs` (imports gain `sqlx::PgPool`, `base64::Engine`, `crate::printing::dto::AgentJob`):

```rust
/// The next job for `agent`: its own printers' waiting jobs, oldest first -- and first of all a
/// job it took more than 90 s ago without a result, which only a crashed agent leaves behind
/// (decided question 5). `for update skip locked` so two long-polls never take the same job.
pub(crate) async fn take(pool: &PgPool, agent: Uuid) -> AppResult<Option<AgentJob>> {
    let row = sqlx::query!(
        r#"with next as (
               select j.id from print_jobs j join printers p on p.id = j.printer_id
               where p.agent_id = $1
                 and (j.state = 'waiting' or (j.state = 'sent' and j.sent_at < now() - interval '90 seconds'))
               order by (j.state = 'sent') desc, j.created_at, j.id
               limit 1
               for update of j skip locked
           )
           update print_jobs j set state = 'sent', sent_at = now()
           from next, printers p
           where j.id = next.id and p.id = j.printer_id
           returning j.id, p.queue, j.media, j.pdf as "pdf!""#,
        agent
    )
    .fetch_optional(pool)
    .await?;
    let Some(row) = row else { return Ok(None) };
    let media: JobMedia = serde_json::from_value(row.media).map_err(anyhow::Error::from)?;
    Ok(Some(AgentJob {
        job_id: row.id,
        queue: row.queue,
        media: media.media,
        media_source: media.source,
        page_length_mm: media.page_length_mm,
        pdf_base64: base64::engine::general_purpose::STANDARD.encode(row.pdf),
    }))
}

/// `a-z`, `0-9`, `-`, `_`, 1 to 100: a CUPS reason keyword, never prose from anywhere.
pub(crate) fn valid_reason(r: &str) -> bool {
    (1..=100).contains(&r.len()) && r.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_')
}

/// `printed` or `failed`, for a job this agent is printing. Final: the PDF and the words go.
pub(crate) async fn finish(pool: &PgPool, job: Uuid, agent: Uuid, state: &str, reason: Option<&str>) -> AppResult<()> {
    let done = sqlx::query!(
        r#"update print_jobs j
           set state = $3, reason = $4, finished_at = now(), pdf = null, options = j.options - 'label'
           from printers p
           where j.id = $1 and p.id = j.printer_id and p.agent_id = $2 and j.state = 'sent'"#,
        job,
        agent,
        state,
        reason
    )
    .execute(pool)
    .await?
    .rows_affected();
    if done == 0 {
        return Err(AppError::NotFound("print_job"));
    }
    metrics::counter!("taldro_print_jobs_total", "state" => state.to_owned()).increment(1);
    Ok(())
}

/// A swapped roll: the printer learns what is loaded, and the job is drawn again for it and
/// handed out again -- or fails, after `MAX_REDRAWS`, or when the new labels are too small.
pub(crate) async fn redraw(state: &AppState, job: Uuid, agent: Uuid, media: Media) -> AppResult<()> {
    let mut tx = state.pool.begin().await?;
    let row = sqlx::query!(
        r#"select j.options, j.media, p.id as printer_id
           from print_jobs j join printers p on p.id = j.printer_id
           where j.id = $1 and p.agent_id = $2 and j.state = 'sent'
           for update of j"#,
        job,
        agent
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("print_job"))?;
    let mut opts: JobOptions = serde_json::from_value(row.options).map_err(anyhow::Error::from)?;
    let old: JobMedia = serde_json::from_value(row.media).map_err(anyhow::Error::from)?;
    let source = if old.source == MediaSource::Manual { MediaSource::Printer } else { old.source };
    sqlx::query!(
        "update printers set media_width_mm = $2, media_length_mm = $3, media_kind = $4, media_source = $5 where id = $1",
        row.printer_id,
        media.width_mm,
        media.length_mm,
        media.kind.as_str(),
        source.as_str()
    )
    .execute(&mut *tx)
    .await?;
    opts.redraws += 1;
    let label = opts.label.clone().ok_or_else(|| anyhow::anyhow!("a sent job keeps its words"))?;
    let drawn = if opts.redraws > MAX_REDRAWS {
        Err("media_changed")
    } else {
        labels::render(&media, &Options { content: opts.content, show_name: opts.show_name, large: opts.large }, &label)
            .map_err(|_| "label_too_small")
    };
    let options = serde_json::to_value(&opts).map_err(anyhow::Error::from)?;
    match drawn {
        Ok(r) => {
            let media_json = serde_json::to_value(JobMedia { media, source, page_length_mm: r.layout.page_h })
                .map_err(anyhow::Error::from)?;
            sqlx::query!(
                "update print_jobs set state = 'waiting', sent_at = null, pdf = $2, media = $3, options = $4 where id = $1",
                job,
                r.pdf,
                media_json,
                options
            )
            .execute(&mut *tx)
            .await?;
            metrics::counter!("taldro_print_jobs_total", "state" => "media_changed").increment(1);
        }
        Err(reason) => {
            sqlx::query!(
                "update print_jobs set state = 'failed', reason = $2, finished_at = now(), pdf = null,
                        options = $3::jsonb - 'label'
                 where id = $1",
                job,
                reason,
                options
            )
            .execute(&mut *tx)
            .await?;
            metrics::counter!("taldro_print_jobs_total", "state" => "failed").increment(1);
        }
    }
    tx.commit().await?;
    state.print_wake.notify(agent);
    Ok(())
}
```

- [ ] **Step 4: The two agent routes**

In `api/src/printing/agent.rs` (remove both `501` rows; imports gain `std::time::Duration`, `axum::response::IntoResponse`, `crate::printing::jobs`, `crate::printing::dto::AgentOutcome`):

```rust
/// The long-poll's route, for `deadline_for`.
pub const NEXT_JOB_PATH: &str = "/api/v1/agent/jobs/next";
/// The longest a `next` request is held.
pub const MAX_WAIT: u32 = 25;
/// What the long-poll adds to the request deadline: the hold plus the usual budget (spec
/// *Security and limits*: "the route's deadline in `deadline_for` covers the hold").
pub const LONG_POLL_EXTRA: Duration = Duration::from_secs(30);

pub async fn next_job(
    State(state): State<AppState>,
    agent: Agent,
    Query(q): Query<NextQuery>,
) -> AppResult<Response> {
    let wait = Duration::from_secs(u64::from(q.wait.unwrap_or(MAX_WAIT).min(MAX_WAIT)));
    let deadline = tokio::time::Instant::now() + wait;
    let notify = state.print_wake.handle(agent.id);
    loop {
        // Interest first, then the look: a job committed between the two still wakes this wait.
        let notified = notify.notified();
        tokio::pin!(notified);
        notified.as_mut().enable();
        if let Some(job) = jobs::take(&state.pool, agent.id).await? {
            metrics::counter!("taldro_print_jobs_total", "state" => "sent").increment(1);
            return Ok(Json(job).into_response());
        }
        let now = tokio::time::Instant::now();
        if now >= deadline {
            return Ok(StatusCode::NO_CONTENT.into_response());
        }
        // No connection is held while waiting: each look is one short query.
        let slice = (deadline - now).min(state.config.print_recheck);
        tokio::select! {
            _ = &mut notified => {}
            _ = tokio::time::sleep(slice) => {}
        }
    }
}

pub async fn report_result(
    State(state): State<AppState>,
    agent: Agent,
    AppPath(p): AppPath<AgentJobPath>,
    AppJson(req): AppJson<JobResult>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    match req.state {
        AgentOutcome::Printed => {}
        AgentOutcome::Failed => {
            if !req.reason.as_deref().is_some_and(jobs::valid_reason) {
                v.fail("reason", "1 to 100 characters of a-z, 0-9, - and _");
            }
        }
        AgentOutcome::MediaChanged => match &req.media {
            Some(m) => m.validate(&mut v, "media"),
            None => v.fail("media", "required with media_changed"),
        },
    }
    v.finish()?;
    match req.state {
        AgentOutcome::Printed => jobs::finish(&state.pool, p.id, agent.id, "printed", None).await?,
        AgentOutcome::Failed => jobs::finish(&state.pool, p.id, agent.id, "failed", req.reason.as_deref()).await?,
        AgentOutcome::MediaChanged => jobs::redraw(&state, p.id, agent.id, req.media.expect("validated")).await?,
    }
    Ok(StatusCode::NO_CONTENT)
}
```

In `api/src/lib.rs` `deadline_for`, before the final `else`:

```rust
    } else if method == Method::GET && path == crate::printing::agent::NEXT_JOB_PATH {
        // The print agent's long-poll holds up to 25 s by design (label printers plan).
        configured + crate::printing::agent::LONG_POLL_EXTRA
```

- [ ] **Step 5: The sweep and the gauge**

Create `api/src/printing/sweep.rs`:

```rust
//! Hourly: finished jobs 30 days after they finished, pairings a day after they were made, revoked
//! agents 30 days after revocation. A waiting job never expires (spec *Printing*).

use sqlx::PgPool;

use crate::error::AppResult;

pub async fn run(pool: &PgPool) -> AppResult<u64> {
    let jobs = sqlx::query!(
        "delete from print_jobs
         where state in ('printed', 'failed', 'cancelled') and finished_at < now() - interval '30 days'"
    )
    .execute(pool)
    .await?
    .rows_affected();
    let pairings = sqlx::query!("delete from print_pairings where created_at < now() - interval '1 day'")
        .execute(pool)
        .await?
        .rows_affected();
    let agents = sqlx::query!("delete from print_agents where revoked_at < now() - interval '30 days'")
        .execute(pool)
        .await?
        .rows_affected();
    Ok(jobs + pairings + agents)
}
```

Add `pub mod sweep;` to `api/src/printing/mod.rs`. In `api/src/tasks.rs`, in the hourly loop after the token purge:

```rust
            match crate::printing::sweep::run(&pool).await {
                Ok(rows) => {
                    metrics::counter!("taldro_print_sweep_rows_total").increment(rows);
                }
                Err(e) => {
                    metrics::counter!("taldro_print_sweep_failures_total").increment(1);
                    tracing::error!(error = %e, "the printing sweep failed");
                }
            }
```

In `api/src/metrics.rs` `render`, after the pool gauges:

```rust
    // Agents whose last request was under 90 s ago (label printers). Bounded like readiness: a
    // slow database must not hang the scrape.
    let online = tokio::time::timeout(
        std::time::Duration::from_secs(1),
        sqlx::query_scalar!(
            r#"select count(*) as "n!" from print_agents
               where revoked_at is null and last_seen_at > now() - interval '90 seconds'"#
        )
        .fetch_one(&state.pool),
    )
    .await;
    if let Ok(Ok(n)) = online {
        metrics::gauge!("taldro_print_agents_online").set(n as f64);
    }
```

- [ ] **Step 6: Run them and see them pass**

```bash
git add api/src/printing/jobs.rs api/src/printing/agent.rs api/src/printing/sweep.rs api/src/printing/mod.rs api/src/lib.rs api/src/tasks.rs api/src/metrics.rs
git commit -m "feat(api): the agent long-poll, results, redraws for a swapped roll, the sweep, the online gauge" && git push
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test printing_jobs --test printing_printers --test printing_pairing --test printing_contract --lib deadline_tests; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 7: The mutations**

MP1 and MP6 are must-run (Task 14). MP8, MP9, MP10, MP11, MP12, MP21 as named on their tests. MP8 is decisive only because the test sets `print_recheck` to an hour: with the default two seconds the re-check would find the job and hide a missing wake.

---

## Task 13: The chart — `config.publicApiUrl`

**Files:**
- Modify: `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `scripts/chart-lint.sh`
- Branch: `feat/printers-api`

- [ ] **Step 1: The failing check**

In `scripts/chart-lint.sh`, after its last render check and before its final success line, add:

```bash
# Label printers (plan 2026-09-28, decided question 2): the API's own address reaches the API as
# TALDRO_PUBLIC_API_URL when set, and renders nothing when not (so the goldens do not move).
if ! helm template taldro deploy/helm/taldro --set config.publicApiUrl=https://api.example.com \
  | grep -q 'TALDRO_PUBLIC_API_URL: "https://api.example.com"'; then
  echo "chart-lint: config.publicApiUrl does not reach TALDRO_PUBLIC_API_URL" >&2
  exit 1
fi
if helm template taldro deploy/helm/taldro | grep -q 'TALDRO_PUBLIC_API_URL'; then
  echo "chart-lint: TALDRO_PUBLIC_API_URL rendered without config.publicApiUrl" >&2
  exit 1
fi
```

(If `chart-lint.sh` renders with `--set` values its other checks need — a required `config.publicUiUrl` or the like — pass the same ones here.)

```bash
git add scripts/chart-lint.sh && git commit -m "test(chart): config.publicApiUrl reaches the API" && git push
w0-build feat/printers-api 'mise run chart:lint; echo "EXIT=$?"'
```

Expected: `chart-lint: config.publicApiUrl does not reach TALDRO_PUBLIC_API_URL`, `EXIT=1`.

- [ ] **Step 2: The value**

In `deploy/helm/taldro/values.yaml`, under `config:` after `publicUiUrl: ""`:

```yaml
  # The API's own public address, e.g. https://api.taldro.com. Print agents reach the API here
  # (the web UI's proxy never passes their credential on), and the Printers page shows it in the
  # pairing command. Optional: without it the page shows `<api url>`.
  publicApiUrl: ""
```

In `deploy/helm/taldro/templates/configmap.yaml`, in `data:` beside the other `TALDRO_*` keys and outside any `if` block:

```yaml
  {{- with .Values.config.publicApiUrl }}
  TALDRO_PUBLIC_API_URL: {{ . | quote }}
  {{- end }}
```

- [ ] **Step 3: See it pass**

```bash
git add deploy/helm/taldro/values.yaml deploy/helm/taldro/templates/configmap.yaml
git commit -m "feat(chart): config.publicApiUrl for print agents" && git push
w0-build feat/printers-api 'mise run chart:lint; echo "EXIT=$?"'
```

Expected `EXIT=0`, every golden unchanged.

- [ ] **Step 4: The mutation**

Not must-run: `{{- with .Values.config.publicApiUrl }}` → `{{- with "" }}` fails the first new check.

---

## Task 14: PR P2 — regenerate, the batch, the whole gate, the merge, staging and prod values

**Files:**
- Create: `scripts/mut-printers-api.sh`
- Regenerate: `api/.sqlx/**`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/printers-api`

- [ ] **Step 1: No 501 left**

```bash
git grep -n "status = 501" api/src/printing
```

Expected: no output. Every printing handler's `501` row went with its stub; if one is left, remove it.

- [ ] **Step 2: Regenerate on the build host and bring the text back**

```bash
w0-build feat/printers-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo sqlx prepare -- --all-targets && cd .. && mise run api:openapi && mise run ui:client && mise run app:client && git add -N api/.sqlx && git diff > /tmp/printers-api.diff; git status --short; echo "EXIT=$?"'
scp w0:/tmp/printers-api.diff /tmp/printers-api.diff && git apply /tmp/printers-api.diff && rm /tmp/printers-api.diff
git add api/.sqlx api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): regenerate the query cache, the document and both clients" && git push
```

Expected `EXIT=0`; the status lists new `api/.sqlx/query-*.json` files, `api/openapi.json` (the `501` rows and the `409` of **Use this printer** gone), `ui/web/src/api/schema.d.ts` and possibly `apis/PrintersApi.kt` (response docs).

- [ ] **Step 3: The batch script**

Create `scripts/mut-printers-api.sh` (mode 755), the same shape as `scripts/mut-printers-contract.sh` with these files and six mutations:

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- label printers, the API (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 14).
#
#   w0-build feat/printers-api 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing; bash scripts/mut-printers-api.sh; echo "EXIT=$?"'
#
# The SQL mutations keep every `$n` referenced (`$1::uuid is not null`): a parameter no clause
# uses cannot be typed, the statement would not prepare, and a build failure is not a RED.
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(api/src/printing/jobs.rs api/src/printing/agent_auth.rs api/src/printing/pairing.rs api/src/printing/agent.rs)
for f in "${FILES[@]}"; do mkdir -p "$BAK/$(dirname "$f")"; cp "$f" "$BAK/$f"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$f" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_api() {
  if ! (cd api && cargo nextest run --no-run --test "$1" >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test "$1" -E "test($2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MP1 take is not scoped to the agent" api/src/printing/jobs.rs \
  'where p.agent_id = $1' 'where $1::uuid is not null' \
  printing_jobs an_agent_never_sees_another_inventorys_jobs

mutate "MP2 a revoked credential still works" api/src/printing/agent_auth.rs \
  'where credential_hash = $1 and revoked_at is null' 'where credential_hash = $1' \
  printing_printers removing_the_last_printer_revokes_its_agent_at_once

mutate "MP3 a code pairs twice" api/src/printing/pairing.rs \
  'where code_hash = $1 and used_at is null and expires_at > now()' 'where code_hash = $1 and expires_at > now()' \
  printing_pairing a_pairing_code_pairs_once

mutate "MP4 every attempt is refunded" api/src/printing/agent.rs \
  '    state.pairing_limiter.hit(&ip.0)?;' \
  '    state.pairing_limiter.hit(&ip.0)?;
    state.pairing_limiter.refund(&ip.0);' \
  printing_pairing the_sixth_wrong_code_from_one_address_is_429

mutate "MP5 no ceiling" api/src/printing/jobs.rs \
  'if waiting >= MAX_WAITING {' 'if waiting < 0 {' \
  printing_jobs the_501st_waiting_job_is_print_queue_full

mutate "MP6 a sent job is handed out again at once" api/src/printing/jobs.rs \
  "j.sent_at < now() - interval '90 seconds'" "j.sent_at < now() - interval '0 seconds'" \
  printing_jobs a_sent_job_is_not_handed_out_again_while_its_agent_works_on_it

exit $fail
```

(MP5 uses `waiting < 0` rather than `false` so `waiting` stays used and no warning changes the build.)

- [ ] **Step 4: Run the batch**

```bash
git add scripts/mut-printers-api.sh && git commit -m "test(api): the P2 must-run mutations, batched" && git push
w0-build feat/printers-api 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing; bash scripts/mut-printers-api.sh; echo "EXIT=$?"'
```

Expected: six lines `RED (good)`, `EXIT=0`.

- [ ] **Step 5: The whole gate**

```bash
w0-fmt feat/printers-api api/src api/tests | git apply
git diff --quiet || { git add api/src api/tests && git commit -m "style(api): format" && git push; }
w0-build feat/printers-api 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run && cd .. && mise run chart:lint && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/printers-api \
  --title "feat(api): label printers -- pairing, agents, jobs, the long-poll and the label renderer" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P2. Migration 0016 (four new tables, additive), DejaVu Sans 2.37 and the label renderer in api/src/labels (pdf-writer, ttf-parser, qrcode; rqrr to decode in tests), pairing codes and the tpa_ credential, queues and printers, print/test/cancel, the long-poll with an in-process wake and a 2 s re-check, results and redraws for a swapped roll, the 30-day sweep, taldro_print_agents_online, TALDRO_PUBLIC_API_URL and config.publicApiUrl. Must-run: MP1 MP2 MP3 MP4 MP5 MP6 (all RED). Not run: MP7-MP22.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/Cargo.toml`, `api/Cargo.lock`, `api/assets/fonts/{DejaVuSans.ttf,LICENSE-DejaVu.txt,SHA256SUMS}`, `api/migrations/0016_label_printers.sql`, `api/src/{config,lib,metrics,tasks}.rs`, `api/src/mail/limit.rs`, `api/src/items/handlers.rs`, `api/src/labels/{mod,font,fit,pdf}.rs`, `api/src/printing/{mod,agent,agent_auth,pairing,printers,jobs,wake,sweep}.rs`, `api/tests/common/{mod,printing}.rs`, `api/tests/printing_{contract,schema,pairing,printers,jobs}.rs`, `api/.sqlx/**`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/configmap.yaml`, `scripts/chart-lint.sh`, `scripts/mut-printers-api.sh`.

```bash
gh pr merge --squash <url>
```

- [ ] **Step 7: Staging and prod learn their API address**

In `~/Sync/code/k8s/clusters/main-ha/apps/taldro-staging/` and `…/taldro-prod/`, in the ArgoCD Application's Helm values (the same block that sets `config.publicUiUrl`), add `publicApiUrl: https://staging.api.taldro.com` and `publicApiUrl: https://api.taldro.com` respectively; commit (`taldro: publicApiUrl for print agents`) and push the k8s repo (taldro-scoped, no confirmation needed). After ArgoCD syncs the merged chart:

```bash
curl -fsS https://staging.api.taldro.com/api/v1/server | python3 -c 'import json,sys; print(json.load(sys.stdin)["version"])'
```

names the merge's `sha-…`; the pairing answer's `api_url` is checked in Task 33.

- [ ] **Step 8: Clean up and report**

```bash
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/printers-api && git branch -D feat/printers-api
```

The final message names the merged sha and says: P2 is on staging; P5 may run its emulator step; P6 may start once P3 and P4 are merged.

---

## Task 15: The QL-700 status, read on w0 — never printed

**Files:**
- Create: `print-agent/tests/fixtures/probe-ql-status.py`, `print-agent/tests/fixtures/ql700-status-<width>-<kind>.hex`, `print-agent/tests/fixtures/README.md`
- Branch: `feat/print-agent` from `origin/main` with P1 merged: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/print-agent -b feat/print-agent origin/main`

This task sends three things to the printer: 200 `0x00` bytes (invalidate), `ESC @` (initialize) and `ESC i S` (status request). None of them feeds, cuts or prints. It sends no raster data, no `0x0C`/`0x1A` print command and runs nothing through CUPS.

- [ ] **Step 1: Look, touching nothing**

```bash
ssh w0 'lsusb -d 04f9:2042; ls -l /dev/usb/; id; systemctl is-active cups; lpstat -v 2>&1; sudo fuser -v /dev/usb/lp1 2>&1; echo "EXIT=$?"'
```

Expected: `Bus … ID 04f9:2042 Brother Industries, Ltd QL-700`; `crw-rw---- 1 root lp … lp1`; `active`; `lpstat: No destinations added.` (or no Brother queue); `fuser` prints nothing (nobody holds the node) and exits 1. **If the product id is `2043`, the printer is in Editor Lite mode (a mass-storage device): stop and report — the owner must hold the Editor Lite button until its green LED goes out; this task never changes the printer's mode itself.** If `fuser` names a process, stop and report it.

- [ ] **Step 2: The probe, as a committed script**

Create `print-agent/tests/fixtures/probe-ql-status.py`:

```python
#!/usr/bin/env python3
"""Reads a Brother QL printer's 32-byte status, and nothing else.

Label printers plan (docs/superpowers/plans/2026-09-28-label-printers.md), task 15. Sends exactly:
200 x 0x00 (invalidate), ESC @ (initialize), ESC i S (status information request) -- the raster
command reference's status request. None of these feeds, cuts or prints. Prints the reply as hex.

    sudo python3 probe-ql-status.py /dev/usb/lp1
"""
import os
import select
import sys
import time

dev = sys.argv[1] if len(sys.argv) > 1 else "/dev/usb/lp1"
fd = os.open(dev, os.O_RDWR | os.O_NONBLOCK)
try:
    os.write(fd, b"\x00" * 200 + b"\x1b@" + b"\x1biS")
    reply = b""
    deadline = time.monotonic() + 3.0
    while len(reply) < 32 and time.monotonic() < deadline:
        select.select([fd], [], [], 0.1)
        try:
            chunk = os.read(fd, 32 - len(reply))
        except BlockingIOError:
            chunk = b""
        reply += chunk
    print(reply.hex())
    sys.exit(0 if len(reply) == 32 else 2)
finally:
    os.close(fd)
```

- [ ] **Step 3: Read it**

```bash
scp print-agent/tests/fixtures/probe-ql-status.py w0:/tmp/probe-ql-status.py
ssh w0 'sudo python3 /tmp/probe-ql-status.py /dev/usb/lp1; echo "EXIT=$?"; rm -f /tmp/probe-ql-status.py'
```

Expected: 64 hex characters starting `802042` (`0x80` print head mark, `0x20` size 32, `0x42` "B"), then `30` and the model code, and `EXIT=0`. Byte 10 is the loaded width in millimetres, byte 11 the media type (`0a` continuous, `0b` die-cut, `00` none), byte 17 the length (die-cut) and bytes 8–9 the error flags (`0000` when all is well). **If the reply is not 32 bytes or does not start `802042`, stop here and report the bytes: decided question 34 applies.**

- [ ] **Step 4: Record it as a fixture**

Save the 64 hex characters, one line, as `print-agent/tests/fixtures/ql700-status-<width>-<kind>.hex`, where `<width>` is byte 10 in decimal and `<kind>` is `continuous` or `die-cut` from byte 11 — for the DK-22205 roll the owner uses, `ql700-status-62-continuous.hex`. Create `print-agent/tests/fixtures/README.md`:

```markdown
# Fixtures of the print agent

- `ql700-status-*.hex` — the 32-byte status of the owner's Brother QL-700 (USB 04f9:2042, w0), read
  on 2026-09-28 by `probe-ql-status.py` (task 15 of docs/superpowers/plans/2026-09-28-label-printers.md)
  with the roll named in the file loaded. Recorded, not written by hand: `brother.rs`'s parser is
  tested against what the printer actually says.
- Statuses for other media (die-cut, no media, cover open) are built in `brother.rs`'s tests from
  the recorded one by changing the documented bytes, and say so.
```

- [ ] **Step 5: What the agent will need on w0 later**

```bash
ssh w0 'for n in /sys/class/usbmisc/lp*; do echo "$n $(cat $n/device/../idVendor):$(cat $n/device/../idProduct) serial=$(cat $n/device/../serial 2>/dev/null)"; done; getent group lp; echo "EXIT=$?"'
```

Expected: a line `…/lp1 04f9:2042 serial=<serial>` and `lp:x:7:`. Put the serial and the group into the PR body (Task 21) — Task 33 needs them; `device-uri` visibility over IPP is confirmed there, because no queue exists yet.

- [ ] **Step 6: Commit**

```bash
git add print-agent/tests/fixtures/probe-ql-status.py print-agent/tests/fixtures/ql700-status-*.hex print-agent/tests/fixtures/README.md
git commit -m "test(print-agent): the QL-700's status, read on the owner's printer" && git push -u origin feat/print-agent
```

---

## Task 16: The crate — config, the CLI, CI

**Files:**
- Create: `print-agent/Cargo.toml`, `print-agent/rustfmt.toml`, `print-agent/src/lib.rs`, `print-agent/src/main.rs`, `print-agent/src/config.rs`
- Modify: `.github/workflows/ci.yml`, `.mise.toml`
- Branch: `feat/print-agent`

**Interfaces:**

```rust
// print-agent/src/lib.rs
pub const VERSION: &str;                               // TALDRO_VERSION at build time, else the crate version
pub mod api; pub mod brother; pub mod config; pub mod cups; pub mod ipp; pub mod media; pub mod run; pub mod sysfs;
// print-agent/src/config.rs
pub struct Config { pub api_url: String, pub agent_id: Uuid, pub credential: String, pub cups_url: String }
impl Config { pub fn load(path: &Path) -> anyhow::Result<Config>; pub fn save(&self, path: &Path) -> anyhow::Result<()> }
pub fn default_path() -> PathBuf
```

- [ ] **Step 1: The crate and the failing test**

Create `print-agent/Cargo.toml`:

```toml
[package]
name = "taldro-print"
# Stays 0.0.0 like api/: the released version reaches the binary through TALDRO_VERSION.
version = "0.0.0"
edition = "2024"
rust-version = "1.88"
publish = false

[lib]
path = "src/lib.rs"

[[bin]]
name = "taldro-print"
path = "src/main.rs"

[features]
# The tests in tests/cups_run.rs need a real cupsd: tests/cups/run.sh starts one and sets this.
cups-tests = []

[dependencies]
anyhow = "1"
base64 = "0.22"
clap = { version = "4", features = ["derive"] }
# rustls with the webpki roots: a static musl binary and a `FROM scratch` image need no CA bundle.
reqwest = { version = "0.12", default-features = false, features = ["json", "rustls-tls-webpki-roots"] }
serde = { version = "1", features = ["derive"] }
serde_json = "1"
thiserror = "2"
tokio = { version = "1", features = ["rt-multi-thread", "macros", "time", "fs", "signal", "sync"] }
toml = "0.8"
tracing = "0.1"
tracing-subscriber = { version = "0.3", features = ["env-filter"] }
uuid = { version = "1", features = ["serde", "v4"] }

[dev-dependencies]
axum = "0.8"
tempfile = "3"
```

Create `print-agent/rustfmt.toml` as a copy of `api/rustfmt.toml`.

Create `print-agent/src/lib.rs`:

```rust
//! taldro-print: fetches label print jobs from a taldro server and hands them to CUPS
//! (docs/superpowers/specs/2026-09-28-label-printers-design.md, *The agent*). It knows nothing
//! about items or layouts: every label arrives as a finished PDF with the media it was drawn for.

pub mod config;

/// The version the binary reports: `TALDRO_VERSION` set by the release build, else the crate's.
pub const VERSION: &str = match option_env!("TALDRO_VERSION") {
    Some(v) => v,
    None => env!("CARGO_PKG_VERSION"),
};
```

Create `print-agent/src/config.rs` with its tests first:

```rust
//! `/etc/taldro-print/config.toml` (or `$XDG_CONFIG_HOME/taldro-print/config.toml`): the API's
//! address, the agent's id and its credential. Written 0600, always.

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt;

    fn sample() -> Config {
        Config {
            api_url: "https://api.taldro.com".to_owned(),
            agent_id: uuid::Uuid::nil(),
            credential: format!("tpa_{}", "x".repeat(43)),
            cups_url: default_cups(),
        }
    }

    /// Mutation (MT3, must-run): `.mode(0o600)` -> `.mode(0o644)` in `Config::save` -> the file is
    /// world-readable and the mode assertion fails. Nothing else sets the mode: the file is new
    /// each time and then renamed over the old one.
    #[test]
    fn the_credential_file_is_readable_by_its_owner_only() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("taldro-print/config.toml");
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(&path, "old").unwrap();
        std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o644)).unwrap();
        sample().save(&path).unwrap();
        let mode = std::fs::metadata(&path).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o600, "{mode:o}");
        assert_eq!(Config::load(&path).unwrap(), sample());
    }

    #[test]
    fn cups_defaults_to_localhost() {
        let text = "api_url = \"https://api.taldro.com\"\nagent_id = \"00000000-0000-0000-0000-000000000000\"\ncredential = \"tpa_x\"\n";
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("config.toml");
        std::fs::write(&path, text).unwrap();
        assert_eq!(Config::load(&path).unwrap().cups_url, "http://localhost:631");
    }
}
```

```bash
git add print-agent/Cargo.toml print-agent/rustfmt.toml print-agent/src/lib.rs print-agent/src/config.rs
git commit -m "test(print-agent): the config file is 0600" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib config; echo "EXIT=$?"'
```

Expected: compile errors (`cannot find type 'Config'`, `default_cups`), `EXIT=101`. The build writes `print-agent/Cargo.lock`; bring it back in Step 3.

- [ ] **Step 2: The config**

Put above the tests in `print-agent/src/config.rs`:

```rust
use std::fs::OpenOptions;
use std::io::Write;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};

use anyhow::Context;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Config {
    /// The API's address, as the pairing command named it: `https://api.taldro.com`.
    pub api_url: String,
    pub agent_id: Uuid,
    /// `tpa_…`. Never logged.
    pub credential: String,
    /// Where CUPS answers IPP.
    #[serde(default = "default_cups")]
    pub cups_url: String,
}

pub fn default_cups() -> String {
    "http://localhost:631".to_owned()
}

/// `$TALDRO_PRINT_CONFIG`, else `/etc/taldro-print/config.toml` when `/etc/taldro-print` exists
/// (the systemd install), else `$XDG_CONFIG_HOME/taldro-print/config.toml` (or `~/.config/…`).
pub fn default_path() -> PathBuf {
    if let Some(p) = std::env::var_os("TALDRO_PRINT_CONFIG") {
        return PathBuf::from(p);
    }
    let system = Path::new("/etc/taldro-print");
    if system.is_dir() {
        return system.join("config.toml");
    }
    let base = std::env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))
        .unwrap_or_else(|| PathBuf::from("."));
    base.join("taldro-print/config.toml")
}

impl Config {
    pub fn load(path: &Path) -> anyhow::Result<Config> {
        let text = std::fs::read_to_string(path).with_context(|| format!("reading {}", path.display()))?;
        toml::from_str(&text).with_context(|| format!("parsing {}", path.display()))
    }

    /// Written to a new file created 0600 beside the target, then renamed over it: the credential
    /// is never on disk with any other mode, not even for an instant.
    pub fn save(&self, path: &Path) -> anyhow::Result<()> {
        let dir = path.parent().context("a config path has a directory")?;
        std::fs::create_dir_all(dir)?;
        let tmp = dir.join(format!(".config.toml.{}", Uuid::new_v4()));
        let mut f = OpenOptions::new().write(true).create_new(true).mode(0o600).open(&tmp)?;
        f.write_all(toml::to_string(self)?.as_bytes())?;
        f.sync_all()?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }
}
```

- [ ] **Step 3: The CLI shell**

Create `print-agent/src/main.rs`:

```rust
use std::path::PathBuf;
use std::process::ExitCode;

use clap::{Parser, Subcommand};
use taldro_print::config::{self, Config};

#[derive(Parser)]
#[command(name = "taldro-print", version = taldro_print::VERSION, about = "Prints taldro labels through CUPS")]
struct Cli {
    /// The config file; see `taldro_print::config::default_path`.
    #[arg(long, global = true)]
    config: Option<PathBuf>,
    #[command(subcommand)]
    cmd: Cmd,
}

#[derive(Subcommand)]
enum Cmd {
    /// Pair with an inventory: `taldro-print pair https://api.taldro.com ABCD2345`.
    Pair { api_url: String, code: String },
    /// Fetch jobs and print them, until stopped.
    Run,
    /// Report this machine's printers once and say whether the server accepts this agent.
    Status,
}

#[tokio::main]
async fn main() -> ExitCode {
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into()))
        .init();
    let cli = Cli::parse();
    let path = cli.config.unwrap_or_else(config::default_path);
    let outcome = match cli.cmd {
        Cmd::Pair { api_url, code } => taldro_print::run::pair(&path, &api_url, &code).await,
        Cmd::Run => match Config::load(&path) {
            Ok(c) => taldro_print::run::serve(c).await,
            Err(e) => Err(e),
        },
        Cmd::Status => match Config::load(&path) {
            Ok(c) => taldro_print::run::status(c).await,
            Err(e) => Err(e),
        },
    };
    match outcome {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) if e.downcast_ref::<taldro_print::run::Revoked>().is_some() => {
            eprintln!("taldro-print: {e}");
            ExitCode::from(2)
        }
        Err(e) => {
            eprintln!("taldro-print: {e:#}");
            ExitCode::FAILURE
        }
    }
}
```

(`run::pair`, `run::serve`, `run::status` and `run::Revoked` arrive in Task 19; until then `main.rs` is not compiled by the unit tests below, which build the library only — `cargo nextest run --lib`.)

```bash
git add print-agent/src/config.rs print-agent/src/main.rs
git commit -m "feat(print-agent): the crate, its config written 0600, the CLI" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib config && git diff --quiet Cargo.lock 2>/dev/null; git add -N Cargo.lock; git diff Cargo.lock > /tmp/agent-lock.diff; echo "EXIT=$?"'
scp w0:/tmp/agent-lock.diff /tmp/agent-lock.diff && git apply /tmp/agent-lock.diff && rm /tmp/agent-lock.diff
git add print-agent/Cargo.lock && git commit -m "build(print-agent): the lock file" && git push
```

Expected `EXIT=0`, two tests passed.

- [ ] **Step 4: CI and mise**

In `.github/workflows/ci.yml`'s `changes` job: add `print_agent: ${{ steps.filter.outputs.print_agent }}` to `outputs`; add `on print_agent;` to `everything()`; after the `ios` line add:

```bash
          # print-agent: the label printing agent, its own crate and image (label printers plan).
          if echo "$files" | grep -Eq '^(print-agent/|deploy/Dockerfile\.print$)'; then on print_agent; else off print_agent; fi
```

After the `api-fuzz` job, add:

```yaml
  print-agent:
    needs: changes
    if: needs.changes.outputs.print_agent == 'true'
    runs-on: [self-hosted, w0] # every taldro job runs on the w0 runners; the k8s-infra pool is not used (owner, 2026-09-14)
    # A small crate: a few minutes with a warm cache. The CUPS step builds a Debian image once.
    timeout-minutes: 45
    permissions:
      contents: read
    env:
      CARGO_TERM_COLOR: always
      CARGO_PROFILE_DEV_DEBUG: line-tables-only
    defaults:
      run:
        working-directory: print-agent
    steps:
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          persist-credentials: false
      - uses: dtolnay/rust-toolchain@d1031067263f94b142dd6c0ce24c5eb9d02d52a0 # master 2026-09-03
        with:
          toolchain: "1.94"
          components: rustfmt, clippy
      - uses: Swatinem/rust-cache@6323deb102c322ba6fcbdcafc7e3dddab59af2b6 # v2.9.2
        with:
          workspaces: print-agent
      - uses: taiki-e/install-action@fa23953489c080190314742a9b907f8e97c6767c # v2.87.10
        with:
          tool: cargo-nextest,cargo-deny
      # The runner image ships no C toolchain; rustc needs cc to link (the api job has the detail).
      - name: Install C toolchain
        run: sudo apt-get update -qq && sudo apt-get install -y -qq --no-install-recommends build-essential pkg-config
      - run: cargo fmt --check
      - run: cargo clippy --all-targets --features cups-tests -- -D warnings
      - run: cargo deny --config ../deny.toml check
      - run: cargo nextest run
      # A real cupsd in a container with two stub backends (decided question 20). The script picks
      # a free port, uses host networking and a directory under RUNNER_TEMP, which the runner and
      # its Docker daemon share.
      - name: Against a real CUPS
        run: tests/cups/run.sh
```

In `.mise.toml`, after the `ui:*` tasks:

```toml
[tasks."agent:lint"]
description = "fmt, clippy and cargo-deny for the print agent"
dir = "print-agent"
run = [
  "cargo fmt --check",
  "cargo clippy --all-targets --features cups-tests -- -D warnings",
  "cargo deny --config ../deny.toml check",
]

[tasks."agent:test"]
description = "The print agent's tests that need no CUPS"
dir = "print-agent"
run = "cargo nextest run"

[tasks."agent:cups"]
description = "The print agent's tests against a real cupsd in a container"
run = "print-agent/tests/cups/run.sh"
```

and add `"agent:lint", "agent:test",` to `[tasks.check]`'s `depends`.

```bash
git add .github/workflows/ci.yml .mise.toml && git commit -m "ci: the print agent's job and mise tasks" && git push
w0-build feat/print-agent 'mise run --skip-tools workflows:lint; echo "EXIT=$?"'
```

Expected `EXIT=0` (actionlint and zizmor accept the job).

- [ ] **Step 5: The mutation**

MT3 is must-run (Task 21).

---

## Task 17: The Brother status and the device node

**Files:**
- Create: `print-agent/src/media.rs` (the `Media` type only; the keyword parser is Task 18's), `print-agent/src/brother.rs`, `print-agent/src/sysfs.rs`
- Modify: `print-agent/src/lib.rs`
- Branch: `feat/print-agent`

**Interfaces:**

```rust
// print-agent/src/media.rs
#[serde(rename_all = "snake_case")] pub enum Kind { Continuous, DieCut }
#[serde(rename_all = "snake_case")] pub enum Source { Printer, Cups, Manual }
pub struct Media { pub width_mm: f32, pub length_mm: Option<f32>, pub kind: Kind }   // the API's wire shape
impl Media { pub fn same_as(&self, other: &Media) -> bool }                        // within 0.5 mm, same kind
// print-agent/src/brother.rs
pub enum MediaType { None, Continuous, DieCut, Other(u8) }
pub struct Status { pub model: u8, pub errors: u16, pub width_mm: u8, pub media_type: MediaType, pub length_mm: u8 }
pub struct BadStatus;
pub fn parse(raw: &[u8]) -> Result<Status, BadStatus>
impl Status { pub fn media(&self) -> Option<Media> }
pub const STATUS_REQUEST: &[u8];
pub async fn probe(node: PathBuf) -> std::io::Result<Vec<u8>>
// print-agent/src/sysfs.rs
pub fn serial_of_uri(uri: &str) -> Option<&str>
pub fn find_node(sys_root: &Path, dev_root: &Path, uri: &str) -> Option<PathBuf>
```

- [ ] **Step 1: The failing tests**

Create `print-agent/src/media.rs`:

```rust
//! The labels loaded in a printer, in the API's wire shape (`printing::dto::Media`).

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Kind {
    Continuous,
    DieCut,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Source {
    Printer,
    Cups,
    Manual,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Media {
    pub width_mm: f32,
    pub length_mm: Option<f32>,
    pub kind: Kind,
}

impl Media {
    /// The same labels within half a millimetre (plan, decided question 11).
    pub fn same_as(&self, other: &Media) -> bool {
        self.kind == other.kind
            && (self.width_mm - other.width_mm).abs() <= 0.5
            && match (self.length_mm, other.length_mm) {
                (None, None) => true,
                (Some(a), Some(b)) => (a - b).abs() <= 0.5,
                _ => false,
            }
    }
}
```

Create `print-agent/src/brother.rs` with its tests:

```rust
//! Brother QL media sensing (spec *Automatic label fit*, 1): the raster command reference's status
//! request, `ESC i S`, answered with 32 bytes. Read only while the queue is idle.

#[cfg(test)]
mod tests {
    use super::*;
    use crate::media::{Kind, Media};

    fn recorded() -> Vec<u8> {
        let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures");
        let file = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .find(|p| p.file_name().unwrap().to_string_lossy().starts_with("ql700-status-"))
            .expect("task 15 recorded the QL-700's status");
        let hex = std::fs::read_to_string(&file).unwrap();
        (0..64).step_by(2).map(|i| u8::from_str_radix(&hex.trim()[i..i + 2], 16).unwrap()).collect()
    }

    /// Mutation (MT5): swap `raw[10]` and `raw[17]` in `parse` -> a continuous roll reads its
    /// length byte (0) as its width and the width assertion fails.
    #[test]
    fn the_recorded_ql700_status_reads_as_its_roll() {
        let raw = recorded();
        let s = parse(&raw).unwrap();
        assert_eq!(s.errors, 0, "the printer reported an error while it was read");
        let media = s.media().expect("a roll is loaded");
        assert_eq!(f32::from(raw[10]), media.width_mm);
        match raw[11] {
            0x0a => assert_eq!(media, Media { width_mm: f32::from(raw[10]), length_mm: None, kind: Kind::Continuous }),
            0x0b => assert_eq!(media.length_mm, Some(f32::from(raw[17]))),
            other => panic!("media type {other:#04x}"),
        }
    }

    /// Built from the recorded status by changing the documented bytes.
    #[test]
    fn die_cut_no_media_and_errors_read_as_such() {
        let mut die = recorded();
        die[10] = 29;
        die[11] = 0x0b;
        die[17] = 90;
        assert_eq!(parse(&die).unwrap().media(), Some(Media { width_mm: 29.0, length_mm: Some(90.0), kind: Kind::DieCut }));
        let mut empty = recorded();
        empty[11] = 0x00;
        assert_eq!(parse(&empty).unwrap().media(), None);
        let mut cover = recorded();
        cover[9] = 0x10;
        assert_eq!(parse(&cover).unwrap().media(), None, "a status with an error is not a reading");
    }

    #[test]
    fn anything_else_is_not_a_status() {
        assert!(parse(&[0u8; 32]).is_err());
        assert!(parse(&recorded()[..31]).is_err());
    }
}
```

Create `print-agent/src/sysfs.rs` with its tests:

```rust
//! Which `/dev/usb/lpN` a CUPS `usb://` queue prints to (plan, decided question 19).

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::symlink;

    fn node(sys: &Path, lp: &str, dev: &str, vendor: &str, serial: Option<&str>) {
        let usb = sys.join("devices/usb1").join(dev);
        let iface = usb.join(format!("{dev}:1.0"));
        std::fs::create_dir_all(&iface).unwrap();
        std::fs::write(usb.join("idVendor"), format!("{vendor}\n")).unwrap();
        if let Some(s) = serial {
            std::fs::write(usb.join("serial"), format!("{s}\n")).unwrap();
        }
        let class = sys.join("class/usbmisc").join(lp);
        std::fs::create_dir_all(&class).unwrap();
        symlink(&iface, class.join("device")).unwrap();
    }

    /// Mutation (MT6): `serial_matches` returning `true` -> the first Brother node wins and the
    /// assertion names lp0 instead of lp1.
    #[test]
    fn the_node_is_the_one_whose_serial_the_uri_names() {
        let root = tempfile::tempdir().unwrap();
        node(root.path(), "lp0", "1-1", "04f9", Some("000A"));
        node(root.path(), "lp1", "1-2", "04f9", Some("000B"));
        let dev = Path::new("/dev");
        assert_eq!(
            find_node(root.path(), dev, "usb://Brother/QL-700?serial=000B"),
            Some(PathBuf::from("/dev/usb/lp1"))
        );
        assert_eq!(find_node(root.path(), dev, "usb://Brother/QL-700?serial=000C"), None);
        assert_eq!(find_node(root.path(), dev, "usb://Brother/QL-700"), None, "two candidates, no serial: none");
        assert_eq!(find_node(root.path(), dev, "ipp://printer.local/ipp/print"), None);
    }

    #[test]
    fn one_brother_node_is_found_without_a_serial() {
        let root = tempfile::tempdir().unwrap();
        node(root.path(), "lp0", "1-1", "0922", Some("dymo"));
        node(root.path(), "lp1", "1-2", "04f9", None);
        assert_eq!(find_node(root.path(), Path::new("/dev"), "usb://Brother/QL-700"), Some(PathBuf::from("/dev/usb/lp1")));
    }

    #[test]
    fn the_serial_is_read_out_of_the_uri() {
        assert_eq!(serial_of_uri("usb://Brother/QL-700?serial=000G0Z123456"), Some("000G0Z123456"));
        assert_eq!(serial_of_uri("usb://Brother/QL-700?serial=X&interface=1"), Some("X"));
        assert_eq!(serial_of_uri("usb://Brother/QL-700"), None);
    }
}
```

In `print-agent/src/lib.rs` add `pub mod brother; pub mod media; pub mod sysfs;`.

```bash
git add print-agent/src/media.rs print-agent/src/brother.rs print-agent/src/sysfs.rs print-agent/src/lib.rs
git commit -m "test(print-agent): the QL status and the device node" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib brother sysfs; echo "EXIT=$?"'
```

Expected: compile errors (`cannot find function 'parse'`, `'find_node'`), `EXIT=101`.

- [ ] **Step 2: The parser and the probe**

Put above the tests in `print-agent/src/brother.rs`:

```rust
use std::path::PathBuf;
use std::time::Duration;

use crate::media::{Kind, Media};

/// Invalidate (200 × NUL), initialize (`ESC @`), status request (`ESC i S`). Nothing that prints.
pub const STATUS_REQUEST: &[u8] = &{
    let mut b = [0u8; 205];
    b[200] = 0x1b;
    b[201] = b'@';
    b[202] = 0x1b;
    b[203] = b'i';
    b[204] = b'S';
    b
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MediaType {
    None,
    Continuous,
    DieCut,
    Other(u8),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Status {
    pub model: u8,
    /// Error information 1 and 2 (bytes 8 and 9): no media, end of media, cutter jam, cover open, ….
    pub errors: u16,
    pub width_mm: u8,
    pub media_type: MediaType,
    pub length_mm: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BadStatus;

pub fn parse(raw: &[u8]) -> Result<Status, BadStatus> {
    if raw.len() != 32 || raw[0] != 0x80 || raw[1] != 0x20 || raw[2] != 0x42 {
        return Err(BadStatus);
    }
    let media_type = match raw[11] {
        0x00 => MediaType::None,
        0x0a => MediaType::Continuous,
        0x0b => MediaType::DieCut,
        other => MediaType::Other(other),
    };
    Ok(Status {
        model: raw[4],
        errors: u16::from_le_bytes([raw[8], raw[9]]),
        width_mm: raw[10],
        media_type,
        length_mm: raw[17],
    })
}

impl Status {
    /// What is loaded, or `None` when nothing is, the kind is unknown, or the printer reports an
    /// error (then the reading is not trusted and the caller keeps the last one).
    pub fn media(&self) -> Option<Media> {
        if self.errors != 0 || self.width_mm == 0 {
            return None;
        }
        match self.media_type {
            MediaType::Continuous => Some(Media { width_mm: f32::from(self.width_mm), length_mm: None, kind: Kind::Continuous }),
            MediaType::DieCut if self.length_mm > 0 => Some(Media {
                width_mm: f32::from(self.width_mm),
                length_mm: Some(f32::from(self.length_mm)),
                kind: Kind::DieCut,
            }),
            _ => None,
        }
    }
}

/// `O_NONBLOCK` on Linux (x86_64 and aarch64 alike).
const O_NONBLOCK: i32 = 0o4000;

/// Sends [`STATUS_REQUEST`] to `node` and reads the 32-byte reply, giving up after three seconds.
pub async fn probe(node: PathBuf) -> std::io::Result<Vec<u8>> {
    tokio::task::spawn_blocking(move || {
        use std::io::{Read, Write};
        use std::os::unix::fs::OpenOptionsExt;
        let mut f = std::fs::OpenOptions::new().read(true).write(true).custom_flags(O_NONBLOCK).open(&node)?;
        f.write_all(STATUS_REQUEST)?;
        let mut reply = Vec::with_capacity(32);
        let deadline = std::time::Instant::now() + Duration::from_secs(3);
        let mut buf = [0u8; 32];
        while reply.len() < 32 && std::time::Instant::now() < deadline {
            match f.read(&mut buf[..32 - reply.len()]) {
                Ok(n) => reply.extend_from_slice(&buf[..n]),
                Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {}
                Err(e) => return Err(e),
            }
            std::thread::sleep(Duration::from_millis(50));
        }
        Ok(reply)
    })
    .await
    .map_err(std::io::Error::other)?
}
```

Put above the tests in `print-agent/src/sysfs.rs`:

```rust
use std::path::{Path, PathBuf};

const BROTHER: &str = "04f9";

pub fn serial_of_uri(uri: &str) -> Option<&str> {
    let (_, rest) = uri.split_once("serial=")?;
    Some(rest.split('&').next().unwrap_or(rest))
}

fn serial_matches(on_device: &str, in_uri: &str) -> bool {
    on_device.trim() == in_uri.trim()
}

fn read(p: PathBuf) -> Option<String> {
    std::fs::read_to_string(p).ok().map(|s| s.trim().to_owned())
}

/// The `/dev/usb/lpN` of the Brother printer a `usb://` URI names: by its serial, or -- when the
/// URI has none -- the only Brother node there is.
pub fn find_node(sys_root: &Path, dev_root: &Path, uri: &str) -> Option<PathBuf> {
    if !uri.starts_with("usb://") {
        return None;
    }
    let mut brothers = Vec::new();
    for entry in std::fs::read_dir(sys_root.join("class/usbmisc")).ok()?.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.starts_with("lp") {
            continue;
        }
        let usb = entry.path().join("device/..");
        if read(usb.join("idVendor")).as_deref() != Some(BROTHER) {
            continue;
        }
        brothers.push((name, read(usb.join("serial"))));
    }
    let pick = match serial_of_uri(uri) {
        Some(s) => brothers.into_iter().find(|(_, serial)| serial.as_deref().is_some_and(|d| serial_matches(d, s))),
        None if brothers.len() == 1 => brothers.pop(),
        None => None,
    };
    pick.map(|(name, _)| dev_root.join("usb").join(name))
}
```

The tests' `node` helper writes `idVendor` without a leading zero trim issue: `04f9` stays `04f9`.

- [ ] **Step 3: Run them and see them pass**

```bash
git add print-agent/src/brother.rs print-agent/src/sysfs.rs && git commit -m "feat(print-agent): the Brother QL status and its device node" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib brother sysfs; echo "EXIT=$?"'
```

Expected `EXIT=0`. (`device/..` resolves through the symlink first, in the test tree as under `/sys`.)

- [ ] **Step 4: The mutations**

Not must-run: MT5, MT6 as named on their tests.

---

## Task 18: IPP, CUPS and media keywords — and the CUPS test image

**Files:**
- Create: `print-agent/src/ipp.rs`, `print-agent/src/cups.rs`, `print-agent/tests/cups/Dockerfile`, `print-agent/tests/cups/entrypoint.sh`, `print-agent/tests/cups/backend/taldro-ok`, `print-agent/tests/cups/backend/taldro-fail`, `print-agent/tests/cups/run.sh`
- Modify: `print-agent/src/media.rs`, `print-agent/src/lib.rs`
- Branch: `feat/print-agent`

**Interfaces:**

```rust
// print-agent/src/ipp.rs
pub mod op { PRINT_JOB = 0x0002, CANCEL_JOB = 0x0008, GET_JOB_ATTRIBUTES = 0x0009, GET_JOBS = 0x000A,
             GET_PRINTER_ATTRIBUTES = 0x000B, CUPS_GET_PRINTERS = 0x4002 }
pub mod tag { OPERATION = 0x01, JOB = 0x02, END = 0x03, PRINTER = 0x04, INTEGER = 0x21, BOOLEAN = 0x22, ENUM = 0x23,
              RANGE = 0x33, BEG_COLLECTION = 0x34, END_COLLECTION = 0x37, TEXT = 0x41, NAME = 0x42, KEYWORD = 0x44,
              URI = 0x45, CHARSET = 0x47, LANGUAGE = 0x48, MIME = 0x49, MEMBER_NAME = 0x4A }
pub enum Value { Integer(i32), Boolean(bool), Enum(i32), Range(i32, i32), Text(String), Collection(Vec<(String, Value)>), Other(u8, Vec<u8>) }
pub struct Request { … }  impl Request { pub fn new(op: u16, id: u32, printer_uri: &str) -> Request;
    pub fn op(self, tag: u8, name: &str, value: &str) -> Request; pub fn op_int(self, tag: u8, name: &str, v: i32) -> Request;
    pub fn op_many(self, tag: u8, name: &str, values: &[&str]) -> Request; pub fn job(self, tag: u8, name: &str, value: &str) -> Request;
    pub fn encode(&self, document: &[u8]) -> Vec<u8> }
pub struct Response { pub status: u16, pub id: u32, pub groups: Vec<(u8, Vec<(String, Vec<Value>)>)> }
impl Response { pub fn first(&self, group: u8) -> Option<&Vec<(String, Vec<Value>)>>; pub fn all(&self, group: u8) -> impl Iterator<…> }
pub fn get<'a>(attrs: &'a [(String, Vec<Value>)], name: &str) -> &'a [Value]
pub fn decode(bytes: &[u8]) -> Result<Response, DecodeError>
// print-agent/src/cups.rs
pub struct Cups { … }  pub struct Queue { pub name: String, pub make_model: Option<String>, pub device_uri: Option<String>,
    pub state: i32, pub reasons: Vec<String>, pub jobs: i32, pub media_supported: Vec<String>, pub media_default: Option<String>,
    pub media_ready: Vec<String>, pub media_col_ready: Vec<Media> }
pub enum Outcome { Printed, Failed(String) }
impl Cups { pub fn new(base: &str) -> Cups; pub async fn queues(&self) -> anyhow::Result<Vec<Queue>>;
    pub async fn print(&self, queue: &str, name: &str, media: &str, pdf: Vec<u8>) -> anyhow::Result<i32>;
    pub async fn find_job(&self, queue: &str, name: &str) -> anyhow::Result<Option<i32>>;
    pub async fn job_state(&self, queue: &str, job: i32) -> anyhow::Result<(i32, Vec<String>)>;
    pub async fn printer_state(&self, queue: &str) -> anyhow::Result<(i32, Vec<String>)>;
    pub async fn cancel(&self, queue: &str, job: i32) -> anyhow::Result<()>;
    pub async fn wait(&self, queue: &str, job: i32) -> Outcome }
pub fn normalize_reason(r: &str) -> String
pub fn judge(job_state: i32, job_reasons: &[String], printer_state: i32, printer_reasons: &[String], troubled_for: Duration) -> Option<Outcome>
// print-agent/src/media.rs
pub fn from_keyword(k: &str) -> Option<Media>
pub fn from_col(size: &[(String, crate::ipp::Value)]) -> Option<Media>
pub fn media_option(m: &Media, page_length_mm: f32, supported: &[String]) -> String
```

- [ ] **Step 1: The failing unit tests**

Create `print-agent/src/ipp.rs` with its tests:

```rust
//! A minimal IPP/1.1 codec (RFC 8010) for the five operations the agent uses (plan, decided
//! question 18). Collections and ranges are decoded; everything else is kept as bytes.

#[cfg(test)]
mod tests {
    use super::*;

    fn attr(tag: u8, name: &str, value: &[u8]) -> Vec<u8> {
        let mut b = vec![tag];
        b.extend_from_slice(&(name.len() as u16).to_be_bytes());
        b.extend_from_slice(name.as_bytes());
        b.extend_from_slice(&(value.len() as u16).to_be_bytes());
        b.extend_from_slice(value);
        b
    }

    /// Mutation (MT7): the `name_len == 0` arm starting a new, nameless attribute -> the second
    /// keyword is lost from `printer-state-reasons` and the assertion fails.
    #[test]
    fn a_multi_valued_attribute_keeps_every_value() {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 7, tag::PRINTER];
        b.extend(attr(tag::KEYWORD, "printer-state-reasons", b"media-empty-error"));
        b.extend(attr(tag::KEYWORD, "", b"cover-open-report"));
        b.extend(attr(tag::ENUM, "printer-state", &5i32.to_be_bytes()));
        b.push(tag::END);
        let r = decode(&b).unwrap();
        assert_eq!(r.id, 7);
        let printer = r.first(tag::PRINTER).unwrap();
        assert_eq!(
            get(printer, "printer-state-reasons"),
            [Value::Text("media-empty-error".into()), Value::Text("cover-open-report".into())]
        );
        assert_eq!(get(printer, "printer-state"), [Value::Enum(5)]);
    }

    #[test]
    fn a_collection_and_a_range_decode() {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 1, tag::PRINTER];
        b.extend(attr(tag::BEG_COLLECTION, "media-col-ready", b""));
        b.extend(attr(tag::MEMBER_NAME, "", b"media-size"));
        b.extend(attr(tag::BEG_COLLECTION, "", b""));
        b.extend(attr(tag::MEMBER_NAME, "", b"x-dimension"));
        b.extend(attr(tag::INTEGER, "", &6200i32.to_be_bytes()));
        b.extend(attr(tag::MEMBER_NAME, "", b"y-dimension"));
        let mut range = 0i32.to_be_bytes().to_vec();
        range.extend(100_000i32.to_be_bytes());
        b.extend(attr(tag::RANGE, "", &range));
        b.extend(attr(tag::END_COLLECTION, "", b""));
        b.extend(attr(tag::END_COLLECTION, "", b""));
        b.push(tag::END);
        let r = decode(&b).unwrap();
        let col = &get(r.first(tag::PRINTER).unwrap(), "media-col-ready")[0];
        let Value::Collection(members) = col else { panic!("{col:?}") };
        let Value::Collection(size) = &members[0].1 else { panic!("{members:?}") };
        assert_eq!(size[0], ("x-dimension".into(), Value::Integer(6200)));
        assert_eq!(size[1], ("y-dimension".into(), Value::Range(0, 100_000)));
    }

    #[test]
    fn a_request_encodes_its_groups_in_order() {
        let body = Request::new(op::PRINT_JOB, 3, "ipp://localhost/printers/ok")
            .op(tag::NAME, "job-name", "taldro-x")
            .op_many(tag::KEYWORD, "requested-attributes", &["job-id", "job-state"])
            .job(tag::KEYWORD, "media", "Custom.62x26mm")
            .encode(b"%PDF");
        assert_eq!(&body[..8], &[1, 1, 0, 2, 0, 0, 0, 3]);
        assert_eq!(body[8], tag::OPERATION);
        assert!(body.ends_with(&[tag::END, b'%', b'P', b'D', b'F']));
        let job_group = body.iter().position(|b| *b == tag::JOB).unwrap();
        let requested = body.windows(20).position(|w| w == b"requested-attributes").unwrap();
        assert!(requested < job_group, "operation attributes come first");
    }
}
```

Append to `print-agent/src/media.rs`:

```rust
#[cfg(test)]
mod tests {
    use super::*;
    use crate::ipp::Value;

    /// Mutation (MT10): drop the `in` unit branch of `from_keyword` -> the Dymo keyword in inches
    /// parses to nothing and the second assertion fails.
    #[test]
    fn a_pwg_keyword_names_its_size() {
        assert_eq!(from_keyword("om_dk-22205_62x100mm"), Some(Media { width_mm: 62.0, length_mm: Some(100.0), kind: Kind::DieCut }));
        let dymo = from_keyword("oe_w162h90_2.25x1.25in").unwrap();
        assert!((dymo.width_mm - 57.15).abs() < 0.01 && (dymo.length_mm.unwrap() - 31.75).abs() < 0.01);
        assert_eq!(from_keyword("roll_max_62x1000mm").map(|m| m.kind), Some(Kind::Continuous));
        assert_eq!(from_keyword("Custom.62x29mm"), Some(Media { width_mm: 62.0, length_mm: Some(29.0), kind: Kind::DieCut }));
        assert_eq!(from_keyword("na_letter"), None);
    }

    #[test]
    fn a_media_col_with_a_range_is_a_roll() {
        let size = vec![("x-dimension".to_owned(), Value::Integer(6200)), ("y-dimension".to_owned(), Value::Range(0, 100_000))];
        assert_eq!(from_col(&size), Some(Media { width_mm: 62.0, length_mm: None, kind: Kind::Continuous }));
        let label = vec![("x-dimension".to_owned(), Value::Integer(2900)), ("y-dimension".to_owned(), Value::Integer(9000))];
        assert_eq!(from_col(&label), Some(Media { width_mm: 29.0, length_mm: Some(90.0), kind: Kind::DieCut }));
    }

    #[test]
    fn the_queues_own_size_wins_over_a_custom_one() {
        let die = Media { width_mm: 29.0, length_mm: Some(90.0), kind: Kind::DieCut };
        assert_eq!(media_option(&die, 90.0, &["om_dk-11201_29x90mm".to_owned()]), "om_dk-11201_29x90mm");
        let roll = Media { width_mm: 62.0, length_mm: None, kind: Kind::Continuous };
        assert_eq!(media_option(&roll, 26.0, &["om_dk-11201_29x90mm".to_owned()]), "Custom.62x26mm");
        assert_eq!(media_option(&roll, 26.5, &[]), "Custom.62x26.5mm");
    }
}
```

Create `print-agent/src/cups.rs` with its tests:

```rust
//! CUPS over IPP on `localhost:631`: the queues and their media, Print-Job, and the outcome.

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    /// Mutation (MT8): `normalize_reason` returning its input -> `media-empty-error` stays and
    /// the first assertion fails.
    #[test]
    fn a_reason_loses_its_severity_suffix() {
        assert_eq!(normalize_reason("media-empty-error"), "media-empty");
        assert_eq!(normalize_reason("offline-report"), "offline");
        assert_eq!(normalize_reason("toner-low-warning"), "toner-low");
        assert_eq!(normalize_reason("cover-open"), "cover-open");
    }

    #[test]
    fn judging_a_job() {
        let none: Vec<String> = vec!["none".into()];
        let empty = vec!["media-empty-error".to_owned()];
        assert_eq!(judge(9, &[], 3, &none, Duration::ZERO), Some(Outcome::Printed));
        assert_eq!(judge(8, &[], 3, &empty, Duration::ZERO), Some(Outcome::Failed("media-empty".into())));
        assert_eq!(judge(3, &[], 5, &empty, Duration::ZERO), Some(Outcome::Failed("media-empty".into())), "a stopped printer");
        assert_eq!(judge(5, &[], 4, &empty, Duration::from_secs(5)), None, "a moment of trouble is waited out");
        assert_eq!(judge(5, &[], 4, &empty, Duration::from_secs(31)), Some(Outcome::Failed("media-empty".into())));
        assert_eq!(judge(3, &[], 4, &none, Duration::from_secs(600)), None, "busy is not failed");
        assert_eq!(judge(7, &["job-canceled-by-user".into()], 3, &none, Duration::ZERO), Some(Outcome::Failed("job-canceled-by-user".into())));
    }
}
```

In `print-agent/src/lib.rs` add `pub mod cups; pub mod ipp;`.

```bash
git add print-agent/src/ipp.rs print-agent/src/media.rs print-agent/src/cups.rs print-agent/src/lib.rs
git commit -m "test(print-agent): IPP, CUPS outcomes and media keywords" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib; echo "EXIT=$?"'
```

Expected: compile errors for the missing items, `EXIT=101`.

- [ ] **Step 2: The codec**

Put above the tests in `print-agent/src/ipp.rs`:

```rust
pub mod op {
    pub const PRINT_JOB: u16 = 0x0002;
    pub const CANCEL_JOB: u16 = 0x0008;
    pub const GET_JOB_ATTRIBUTES: u16 = 0x0009;
    pub const GET_JOBS: u16 = 0x000A;
    pub const GET_PRINTER_ATTRIBUTES: u16 = 0x000B;
    pub const CUPS_GET_PRINTERS: u16 = 0x4002;
}

pub mod tag {
    pub const OPERATION: u8 = 0x01;
    pub const JOB: u8 = 0x02;
    pub const END: u8 = 0x03;
    pub const PRINTER: u8 = 0x04;
    pub const INTEGER: u8 = 0x21;
    pub const BOOLEAN: u8 = 0x22;
    pub const ENUM: u8 = 0x23;
    pub const RANGE: u8 = 0x33;
    pub const BEG_COLLECTION: u8 = 0x34;
    pub const END_COLLECTION: u8 = 0x37;
    pub const TEXT: u8 = 0x41;
    pub const NAME: u8 = 0x42;
    pub const KEYWORD: u8 = 0x44;
    pub const URI: u8 = 0x45;
    pub const CHARSET: u8 = 0x47;
    pub const LANGUAGE: u8 = 0x48;
    pub const MIME: u8 = 0x49;
    pub const MEMBER_NAME: u8 = 0x4A;
}

#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Integer(i32),
    Boolean(bool),
    Enum(i32),
    Range(i32, i32),
    /// text, name, keyword, uri, charset, language, mime type
    Text(String),
    Collection(Vec<(String, Value)>),
    Other(u8, Vec<u8>),
}

impl Value {
    pub fn text(&self) -> Option<&str> {
        if let Value::Text(s) = self { Some(s) } else { None }
    }

    pub fn int(&self) -> Option<i32> {
        match self {
            Value::Integer(v) | Value::Enum(v) => Some(*v),
            _ => None,
        }
    }
}

pub struct Request {
    op: u16,
    id: u32,
    operation: Vec<(u8, String, Vec<Vec<u8>>)>,
    job: Vec<(u8, String, Vec<Vec<u8>>)>,
}

impl Request {
    /// With the attributes every request starts with, and `requesting-user-name`.
    pub fn new(op: u16, id: u32, printer_uri: &str) -> Request {
        Request { op, id, operation: Vec::new(), job: Vec::new() }
            .op(tag::CHARSET, "attributes-charset", "utf-8")
            .op(tag::LANGUAGE, "attributes-natural-language", "en")
            .op(tag::URI, "printer-uri", printer_uri)
            .op(tag::NAME, "requesting-user-name", "taldro-print")
    }

    pub fn op(mut self, tag: u8, name: &str, value: &str) -> Request {
        self.operation.push((tag, name.to_owned(), vec![value.as_bytes().to_vec()]));
        self
    }

    pub fn op_int(mut self, tag: u8, name: &str, value: i32) -> Request {
        self.operation.push((tag, name.to_owned(), vec![value.to_be_bytes().to_vec()]));
        self
    }

    pub fn op_many(mut self, tag: u8, name: &str, values: &[&str]) -> Request {
        self.operation.push((tag, name.to_owned(), values.iter().map(|v| v.as_bytes().to_vec()).collect()));
        self
    }

    pub fn job(mut self, tag: u8, name: &str, value: &str) -> Request {
        self.job.push((tag, name.to_owned(), vec![value.as_bytes().to_vec()]));
        self
    }

    pub fn encode(&self, document: &[u8]) -> Vec<u8> {
        fn group(out: &mut Vec<u8>, delimiter: u8, attrs: &[(u8, String, Vec<Vec<u8>>)]) {
            out.push(delimiter);
            for (tag, name, values) in attrs {
                for (i, v) in values.iter().enumerate() {
                    let n = if i == 0 { name.as_bytes() } else { &[] };
                    out.push(*tag);
                    out.extend_from_slice(&(n.len() as u16).to_be_bytes());
                    out.extend_from_slice(n);
                    out.extend_from_slice(&(v.len() as u16).to_be_bytes());
                    out.extend_from_slice(v);
                }
            }
        }
        let mut out = vec![1, 1];
        out.extend_from_slice(&self.op.to_be_bytes());
        out.extend_from_slice(&self.id.to_be_bytes());
        group(&mut out, tag::OPERATION, &self.operation);
        if !self.job.is_empty() {
            group(&mut out, tag::JOB, &self.job);
        }
        out.push(tag::END);
        out.extend_from_slice(document);
        out
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Response {
    pub status: u16,
    pub id: u32,
    pub groups: Vec<(u8, Vec<(String, Vec<Value>)>)>,
}

impl Response {
    pub fn first(&self, group: u8) -> Option<&Vec<(String, Vec<Value>)>> {
        self.all(group).next()
    }

    pub fn all(&self, group: u8) -> impl Iterator<Item = &Vec<(String, Vec<Value>)>> {
        self.groups.iter().filter(move |(g, _)| *g == group).map(|(_, a)| a)
    }
}

/// The values of `name`, or none.
pub fn get<'a>(attrs: &'a [(String, Vec<Value>)], name: &str) -> &'a [Value] {
    attrs.iter().find(|(n, _)| n == name).map_or(&[], |(_, v)| v.as_slice())
}

#[derive(Debug, thiserror::Error)]
#[error("not an IPP response")]
pub struct DecodeError;

struct Reader<'a> {
    b: &'a [u8],
    at: usize,
}

impl Reader<'_> {
    fn take(&mut self, n: usize) -> Result<&[u8], DecodeError> {
        let s = self.b.get(self.at..self.at + n).ok_or(DecodeError)?;
        self.at += n;
        Ok(s)
    }
    fn u8(&mut self) -> Result<u8, DecodeError> {
        Ok(self.take(1)?[0])
    }
    fn u16(&mut self) -> Result<u16, DecodeError> {
        let s = self.take(2)?;
        Ok(u16::from_be_bytes([s[0], s[1]]))
    }
    /// One `name-length name value-length value` after its tag.
    fn nv(&mut self) -> Result<(String, Vec<u8>), DecodeError> {
        let n = self.u16()? as usize;
        let name = String::from_utf8_lossy(self.take(n)?).into_owned();
        let v = self.u16()? as usize;
        Ok((name, self.take(v)?.to_vec()))
    }
}

fn scalar(tag: u8, v: Vec<u8>) -> Value {
    let int = |v: &[u8]| v.get(..4).map(|b| i32::from_be_bytes([b[0], b[1], b[2], b[3]]));
    match tag {
        tag::INTEGER => int(&v).map_or(Value::Other(tag, v.clone()), Value::Integer),
        tag::ENUM => int(&v).map_or(Value::Other(tag, v.clone()), Value::Enum),
        tag::BOOLEAN => Value::Boolean(v.first() == Some(&1)),
        tag::RANGE if v.len() == 8 => Value::Range(int(&v[..4]).unwrap_or(0), int(&v[4..]).unwrap_or(0)),
        tag::TEXT | tag::NAME | tag::KEYWORD | tag::URI | tag::CHARSET | tag::LANGUAGE | tag::MIME => {
            Value::Text(String::from_utf8_lossy(&v).into_owned())
        }
        _ => Value::Other(tag, v),
    }
}

/// The members of a collection whose `begCollection` was just read, up to its `endCollection`.
fn collection(r: &mut Reader<'_>) -> Result<Value, DecodeError> {
    let mut members: Vec<(String, Value)> = Vec::new();
    let mut current: Option<String> = None;
    loop {
        let t = r.u8()?;
        let (_, v) = r.nv()?;
        match t {
            tag::END_COLLECTION => return Ok(Value::Collection(members)),
            tag::MEMBER_NAME => current = Some(String::from_utf8_lossy(&v).into_owned()),
            tag::BEG_COLLECTION => {
                let inner = collection(r)?;
                members.push((current.clone().unwrap_or_default(), inner));
            }
            _ => members.push((current.clone().unwrap_or_default(), scalar(t, v))),
        }
    }
}

pub fn decode(bytes: &[u8]) -> Result<Response, DecodeError> {
    let mut r = Reader { b: bytes, at: 0 };
    r.take(2)?;
    let status = r.u16()?;
    let id = u32::from_be_bytes(r.take(4)?.try_into().map_err(|_| DecodeError)?);
    let mut groups: Vec<(u8, Vec<(String, Vec<Value>)>)> = Vec::new();
    loop {
        let t = r.u8()?;
        if t == tag::END {
            break;
        }
        if t < 0x10 {
            groups.push((t, Vec::new()));
            continue;
        }
        let (name, v) = r.nv()?;
        let value = if t == tag::BEG_COLLECTION { collection(&mut r)? } else { scalar(t, v) };
        let (_, attrs) = groups.last_mut().ok_or(DecodeError)?;
        if name.is_empty() {
            // An additional value of the attribute before it.
            attrs.last_mut().ok_or(DecodeError)?.1.push(value);
        } else {
            attrs.push((name, vec![value]));
        }
    }
    Ok(Response { status, id, groups })
}
```

- [ ] **Step 3: Media keywords**

Insert above the tests in `print-agent/src/media.rs`:

```rust
/// A PWG self-describing media name (`class_name_WxHunit`) or a CUPS `Custom.WxHmm`: its size. A
/// `roll_` class, or a name saying `continuous`, is a roll whose length is not a label's.
pub fn from_keyword(k: &str) -> Option<Media> {
    let last = k.rsplit(['_', '.']).next()?;
    let (unit, scale) = if let Some(s) = last.strip_suffix("mm") {
        (s, 1.0)
    } else if let Some(s) = last.strip_suffix("in") {
        (s, 25.4)
    } else {
        return None;
    };
    let (w, h) = unit.split_once('x')?;
    let (w, h) = (w.parse::<f32>().ok()? * scale, h.parse::<f32>().ok()? * scale);
    let roll = k.starts_with("roll_") || k.contains("continuous");
    Some(if roll {
        Media { width_mm: w, length_mm: None, kind: Kind::Continuous }
    } else {
        Media { width_mm: w, length_mm: Some(h), kind: Kind::DieCut }
    })
}

/// A `media-col`'s `media-size` members: `x-dimension` and `y-dimension` in hundredths of a
/// millimetre; a `y-dimension` given as a range is a roll.
pub fn from_col(size: &[(String, crate::ipp::Value)]) -> Option<Media> {
    use crate::ipp::Value;
    let x = size.iter().find(|(n, _)| n == "x-dimension")?.1.int()?;
    let width_mm = x as f32 / 100.0;
    match &size.iter().find(|(n, _)| n == "y-dimension")?.1 {
        Value::Range(..) => Some(Media { width_mm, length_mm: None, kind: Kind::Continuous }),
        Value::Integer(y) => Some(Media { width_mm, length_mm: Some(*y as f32 / 100.0), kind: Kind::DieCut }),
        _ => None,
    }
}

fn mm(v: f32) -> String {
    let rounded = (v * 10.0).round() / 10.0;
    if rounded.fract() == 0.0 { format!("{}", rounded as i32) } else { format!("{rounded}") }
}

/// The `media` job attribute for a page of `width × page_length_mm`: the queue's own size when one
/// matches within half a millimetre, else `Custom.<w>x<l>mm` (plan, decided question 18).
pub fn media_option(m: &Media, page_length_mm: f32, supported: &[String]) -> String {
    let page = Media { width_mm: m.width_mm, length_mm: Some(page_length_mm), kind: Kind::DieCut };
    supported
        .iter()
        .find(|k| from_keyword(k).is_some_and(|s| s.kind == Kind::DieCut && s.same_as(&page)))
        .cloned()
        .unwrap_or_else(|| format!("Custom.{}x{}mm", mm(m.width_mm), mm(page_length_mm)))
}
```

- [ ] **Step 4: CUPS**

Put above the tests in `print-agent/src/cups.rs`:

```rust
use std::time::{Duration, Instant};

use anyhow::{Context, bail};

use crate::ipp::{self, Request, Value, get, op, tag};
use crate::media::{self, Media};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Outcome {
    Printed,
    Failed(String),
}

#[derive(Debug, Clone, Default)]
pub struct Queue {
    pub name: String,
    pub make_model: Option<String>,
    pub device_uri: Option<String>,
    /// 3 idle, 4 processing, 5 stopped.
    pub state: i32,
    pub reasons: Vec<String>,
    pub jobs: i32,
    pub media_supported: Vec<String>,
    pub media_default: Option<String>,
    pub media_ready: Vec<String>,
    pub media_col_ready: Vec<Media>,
}

/// How long trouble (an `-error` reason, `offline`) may last before the job is given up.
const TROUBLE: Duration = Duration::from_secs(30);
/// How long a job may take at all.
const GIVE_UP: Duration = Duration::from_secs(600);

pub struct Cups {
    http: reqwest::Client,
    base: String,
}

pub fn normalize_reason(r: &str) -> String {
    for suffix in ["-error", "-warning", "-report"] {
        if let Some(s) = r.strip_suffix(suffix) {
            return s.to_owned();
        }
    }
    r.to_owned()
}

fn meaningful(reasons: &[String]) -> Option<String> {
    reasons.iter().find(|r| r.as_str() != "none").map(|r| normalize_reason(r))
}

fn troubled(reasons: &[String]) -> Option<String> {
    reasons.iter().find(|r| r.ends_with("-error") || r.as_str() == "offline-report").map(|r| normalize_reason(r))
}

/// A job's outcome from CUPS's job and printer states, or `None` while it is still on its way.
pub fn judge(
    job_state: i32,
    job_reasons: &[String],
    printer_state: i32,
    printer_reasons: &[String],
    troubled_for: Duration,
) -> Option<Outcome> {
    match job_state {
        9 => return Some(Outcome::Printed),
        7 | 8 => {
            let why = meaningful(printer_reasons).or_else(|| meaningful(job_reasons)).unwrap_or_else(|| "aborted".to_owned());
            return Some(Outcome::Failed(why));
        }
        6 => return Some(Outcome::Failed(meaningful(printer_reasons).unwrap_or_else(|| "stopped".to_owned()))),
        _ => {}
    }
    if printer_state == 5 {
        if let Some(why) = meaningful(printer_reasons) {
            return Some(Outcome::Failed(why));
        }
    }
    if troubled_for >= TROUBLE {
        return troubled(printer_reasons).map(Outcome::Failed);
    }
    None
}

fn texts(v: &[Value]) -> Vec<String> {
    v.iter().filter_map(|x| x.text().map(str::to_owned)).collect()
}

impl Cups {
    pub fn new(base: &str) -> Cups {
        Cups { http: reqwest::Client::new(), base: base.trim_end_matches('/').to_owned() }
    }

    fn uri(&self, queue: &str) -> String {
        format!("{}/printers/{queue}", self.base.replacen("http://", "ipp://", 1))
    }

    async fn call(&self, path: &str, body: Vec<u8>) -> anyhow::Result<ipp::Response> {
        let res = self
            .http
            .post(format!("{}{path}", self.base))
            .header("content-type", "application/ipp")
            .body(body)
            .timeout(Duration::from_secs(30))
            .send()
            .await
            .context("CUPS did not answer")?;
        let bytes = res.error_for_status()?.bytes().await?;
        let r = ipp::decode(&bytes)?;
        if r.status >= 0x0100 {
            bail!("CUPS refused with IPP status {:#06x}", r.status);
        }
        Ok(r)
    }

    pub async fn queues(&self) -> anyhow::Result<Vec<Queue>> {
        let req = Request::new(op::CUPS_GET_PRINTERS, 1, &format!("{}/", self.uri("")))
            .op_many(tag::KEYWORD, "requested-attributes", &[
                "printer-name", "printer-make-and-model", "device-uri", "printer-state", "printer-state-reasons",
                "queued-job-count", "media-supported", "media-default", "media-ready", "media-col-ready",
            ]);
        let r = self.call("/", req.encode(&[])).await?;
        Ok(r.all(tag::PRINTER)
            .map(|a| Queue {
                name: get(a, "printer-name").first().and_then(Value::text).unwrap_or_default().to_owned(),
                make_model: get(a, "printer-make-and-model").first().and_then(Value::text).map(str::to_owned),
                device_uri: get(a, "device-uri").first().and_then(Value::text).map(str::to_owned),
                state: get(a, "printer-state").first().and_then(Value::int).unwrap_or(0),
                reasons: texts(get(a, "printer-state-reasons")),
                jobs: get(a, "queued-job-count").first().and_then(Value::int).unwrap_or(0),
                media_supported: texts(get(a, "media-supported")),
                media_default: get(a, "media-default").first().and_then(Value::text).map(str::to_owned),
                media_ready: texts(get(a, "media-ready")),
                media_col_ready: get(a, "media-col-ready")
                    .iter()
                    .filter_map(|c| match c {
                        Value::Collection(m) => m.iter().find_map(|(n, v)| match (n.as_str(), v) {
                            ("media-size", Value::Collection(size)) => media::from_col(size),
                            _ => None,
                        }),
                        _ => None,
                    })
                    .collect(),
            })
            .filter(|q| !q.name.is_empty())
            .collect())
    }

    pub async fn print(&self, queue: &str, name: &str, media: &str, pdf: Vec<u8>) -> anyhow::Result<i32> {
        let req = Request::new(op::PRINT_JOB, 2, &self.uri(queue))
            .op(tag::NAME, "job-name", name)
            .op(tag::MIME, "document-format", "application/pdf")
            .job(tag::KEYWORD, "media", media);
        let r = self.call(&format!("/printers/{queue}"), req.encode(&pdf)).await?;
        r.first(tag::JOB)
            .and_then(|a| get(a, "job-id").first().and_then(Value::int))
            .context("CUPS answered Print-Job without a job-id")
    }

    /// A job of this name on this queue, finished or not: the agent's journal (decided question 5).
    pub async fn find_job(&self, queue: &str, name: &str) -> anyhow::Result<Option<i32>> {
        let req = Request::new(op::GET_JOBS, 3, &self.uri(queue))
            .op(tag::KEYWORD, "which-jobs", "all")
            .op_many(tag::KEYWORD, "requested-attributes", &["job-id", "job-name"]);
        let r = self.call(&format!("/printers/{queue}"), req.encode(&[])).await?;
        Ok(r.all(tag::JOB).find_map(|a| {
            (get(a, "job-name").first().and_then(Value::text) == Some(name))
                .then(|| get(a, "job-id").first().and_then(Value::int))
                .flatten()
        }))
    }

    pub async fn job_state(&self, queue: &str, job: i32) -> anyhow::Result<(i32, Vec<String>)> {
        let req = Request::new(op::GET_JOB_ATTRIBUTES, 4, &self.uri(queue))
            .op_int(tag::INTEGER, "job-id", job)
            .op_many(tag::KEYWORD, "requested-attributes", &["job-state", "job-state-reasons"]);
        let r = self.call(&format!("/printers/{queue}"), req.encode(&[])).await?;
        let a = r.first(tag::JOB).context("no job attributes")?;
        Ok((get(a, "job-state").first().and_then(Value::int).unwrap_or(0), texts(get(a, "job-state-reasons"))))
    }

    pub async fn printer_state(&self, queue: &str) -> anyhow::Result<(i32, Vec<String>)> {
        let req = Request::new(op::GET_PRINTER_ATTRIBUTES, 5, &self.uri(queue))
            .op_many(tag::KEYWORD, "requested-attributes", &["printer-state", "printer-state-reasons"]);
        let r = self.call(&format!("/printers/{queue}"), req.encode(&[])).await?;
        let a = r.first(tag::PRINTER).context("no printer attributes")?;
        Ok((get(a, "printer-state").first().and_then(Value::int).unwrap_or(0), texts(get(a, "printer-state-reasons"))))
    }

    pub async fn cancel(&self, queue: &str, job: i32) -> anyhow::Result<()> {
        let req = Request::new(op::CANCEL_JOB, 6, &self.uri(queue)).op_int(tag::INTEGER, "job-id", job);
        self.call(&format!("/printers/{queue}"), req.encode(&[])).await.map(|_| ())
    }

    /// Polls until [`judge`] decides, for at most ten minutes. A job given up is cancelled in CUPS,
    /// so it can never print later behind the person's back; **Print again** is a new job.
    pub async fn wait(&self, queue: &str, job: i32) -> Outcome {
        let started = Instant::now();
        let mut trouble_since: Option<Instant> = None;
        loop {
            let states = tokio::try_join!(self.job_state(queue, job), self.printer_state(queue));
            if let Ok(((js, jr), (ps, pr))) = states {
                trouble_since = if troubled(&pr).is_some() { trouble_since.or(Some(Instant::now())) } else { None };
                let troubled_for = trouble_since.map_or(Duration::ZERO, |t| t.elapsed());
                if let Some(outcome) = judge(js, &jr, ps, &pr, troubled_for) {
                    if matches!(outcome, Outcome::Failed(_)) && !matches!(js, 7..=9) {
                        let _ = self.cancel(queue, job).await;
                    }
                    return outcome;
                }
            }
            if started.elapsed() >= GIVE_UP {
                let _ = self.cancel(queue, job).await;
                return Outcome::Failed("timeout".to_owned());
            }
            tokio::time::sleep(Duration::from_secs(1)).await;
        }
    }
}
```

- [ ] **Step 5: Run the unit tests and see them pass**

```bash
git add print-agent/src/ipp.rs print-agent/src/media.rs print-agent/src/cups.rs
git commit -m "feat(print-agent): a minimal IPP codec, CUPS queues and outcomes, media keywords" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --lib; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: The CUPS test image**

Create `print-agent/tests/cups/Dockerfile`:

```dockerfile
# A throwaway cupsd for the print agent's tests (label printers plan, decided question 20): two
# raw queues on stub backends, listening on 127.0.0.1:$CUPS_PORT only. Never shipped.
FROM debian:trixie-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends cups cups-client \
 && rm -rf /var/lib/apt/lists/*
COPY backend/taldro-ok backend/taldro-fail /usr/lib/cups/backend/
RUN chmod 0755 /usr/lib/cups/backend/taldro-ok /usr/lib/cups/backend/taldro-fail
COPY entrypoint.sh /entrypoint.sh
RUN chmod 0755 /entrypoint.sh
ENTRYPOINT ["/entrypoint.sh"]
```

Create `print-agent/tests/cups/entrypoint.sh` (mode 755):

```sh
#!/bin/sh
# cupsd on 127.0.0.1:$CUPS_PORT (host networking, so a random port keeps concurrent runs apart),
# no authentication, two queues: `ok` prints to /printed, `fail` is always out of labels.
set -eu
: "${CUPS_PORT:?}"
cat > /etc/cups/cupsd.conf <<EOF
LogLevel warn
Listen 127.0.0.1:${CUPS_PORT}
Listen /run/cups/cups.sock
DefaultAuthType None
DefaultEncryption Never
WebInterface No
PreserveJobHistory Yes
<Location />
  Order allow,deny
  Allow all
</Location>
<Policy default>
  <Limit All>
    Order deny,allow
  </Limit>
</Policy>
EOF
mkdir -p /run/cups
/usr/sbin/cupsd
for _ in $(seq 1 100); do lpstat -r >/dev/null 2>&1 && break; sleep 0.1; done
lpadmin -p ok -E -v taldro-ok:/ -m raw -o printer-error-policy=abort-job
lpadmin -p fail -E -v taldro-fail:/ -m raw -o printer-error-policy=stop-printer
echo ready
exec tail -F /var/log/cups/error_log
```

Create `print-agent/tests/cups/backend/taldro-ok` (mode 755):

```sh
#!/bin/sh
# A CUPS backend that "prints" to /printed/<job title>-<job id>.pdf. Two copies of one job are two
# files with the same prefix, which is how the tests see a double print.
if [ "$#" -eq 0 ]; then
  echo 'direct taldro-ok "Unknown" "taldro test backend (prints to a file)"'
  exit 0
fi
out="/printed/$3-$1.pdf"
if [ "$#" -ge 6 ]; then cat "$6" > "$out"; else cat > "$out"; fi
exit 0
```

Create `print-agent/tests/cups/backend/taldro-fail` (mode 755):

```sh
#!/bin/sh
# A CUPS backend that is always out of labels: it says so and asks CUPS to stop the queue.
if [ "$#" -eq 0 ]; then
  echo 'direct taldro-fail "Unknown" "taldro test backend (out of labels)"'
  exit 0
fi
cat > /dev/null
echo "STATE: +media-empty-error" >&2
echo "ERROR: out of labels" >&2
exit 4
```

Create `print-agent/tests/cups/run.sh` (mode 755):

```bash
#!/usr/bin/env bash
# The print agent's CUPS tests against a real cupsd (label printers plan, decided question 20).
#   print-agent/tests/cups/run.sh [extra nextest arguments]
# Host networking and a random port, so concurrent runs on the w0 runners never collide. The
# printed files land under RUNNER_TEMP in CI (shared by the runner and its Docker daemon) and in a
# fresh temporary directory elsewhere. The container always goes, pass or fail. It never touches
# the host's own CUPS: everything runs inside the container.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
AGENT="$(cd "$HERE/../.." && pwd)"
IMAGE=taldro-test-cups:local
docker build -q -t "$IMAGE" "$HERE" >/dev/null
PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')
BASE="${RUNNER_TEMP:-$(mktemp -d)}"
PRINTED="$BASE/taldro-printed-$PORT-$$"
mkdir -p "$PRINTED" && chmod 0777 "$PRINTED"
NAME="taldro-cups-$PORT-$$"
cleanup() { docker rm -f "$NAME" >/dev/null 2>&1 || true; rm -rf "$PRINTED"; }
trap cleanup EXIT
docker run -d --name "$NAME" --network host -e CUPS_PORT="$PORT" -v "$PRINTED:/printed" "$IMAGE" >/dev/null
for _ in $(seq 1 150); do
  docker logs "$NAME" 2>&1 | grep -qx ready && break
  sleep 0.2
done
docker logs "$NAME" 2>&1 | grep -qx ready || { docker logs "$NAME" >&2; echo "cupsd did not come up" >&2; exit 1; }
cd "$AGENT"
TALDRO_TEST_CUPS="http://127.0.0.1:$PORT" TALDRO_TEST_PRINTED="$PRINTED" \
  cargo nextest run --features cups-tests --test cups_run "$@"
```

**Never run `entrypoint.sh` or a backend outside the container**: they rewrite `/etc/cups/cupsd.conf` and add queues.

```bash
git add print-agent/tests/cups && git commit -m "test(print-agent): a throwaway cupsd with stub backends" && git push
```

(The image is exercised by Task 19's `cups_run` tests.)

- [ ] **Step 7: The mutations**

Not must-run: MT7, MT8, MT10 as named on their tests.

---

## Task 19: The API client and the loop — print once, check the roll, stop when revoked

**Files:**
- Create: `print-agent/src/api.rs`, `print-agent/src/run.rs`, `print-agent/tests/common/mod.rs`, `print-agent/tests/common/fake_api.rs`, `print-agent/tests/run_loop.rs`, `print-agent/tests/cups_run.rs`
- Modify: `print-agent/src/lib.rs`
- Branch: `feat/print-agent`

**Interfaces:**

```rust
// print-agent/src/api.rs
pub struct PairResponse { pub agent_id: Uuid, pub credential: String, pub inventory_name: String }
pub struct QueueReport { pub queue: String, pub make_model: Option<String>, pub media: Option<Media>, pub media_source: Option<Source> }
pub struct AgentJob { pub job_id: Uuid, pub queue: String, pub media: Media, pub media_source: Source, pub page_length_mm: f32, pub pdf_base64: String }
pub enum ResultState { Printed, Failed, MediaChanged }
pub struct JobResult { pub state: ResultState, pub reason: Option<String>, pub media: Option<Media> }
pub enum ApiError { Unauthorized, NotFound, Status(u16), Net(reqwest::Error) }
pub struct Api; impl Api { pub fn new(base: &str, credential: Option<String>) -> anyhow::Result<Api>;
    pub async fn pair(&self, code: &str, agent_name: &str) -> Result<PairResponse, ApiError>;
    pub async fn report(&self, queues: &[QueueReport]) -> Result<(), ApiError>;
    pub async fn next(&self, wait: u32) -> Result<Option<AgentJob>, ApiError>;
    pub async fn result(&self, job: Uuid, r: &JobResult) -> Result<(), ApiError> }
// print-agent/src/run.rs
pub trait Queues { fn list(&self) -> impl Future<Output = anyhow::Result<Vec<(String, Option<String>)>>> + Send;
    fn find_job(&self, queue: &str, name: &str) -> impl Future<Output = anyhow::Result<Option<i32>>> + Send;
    fn print(&self, queue: &str, name: &str, media: &str, pdf: Vec<u8>) -> impl Future<Output = anyhow::Result<i32>> + Send;
    fn wait(&self, queue: &str, job: i32) -> impl Future<Output = Outcome> + Send;
    fn media_supported(&self, queue: &str) -> impl Future<Output = Vec<String>> + Send }
pub trait Sensor { fn current(&self, queue: &str) -> impl Future<Output = Option<(Media, Source)>> + Send }
pub struct Revoked;  pub struct Backoff;  pub struct CupsSensor;
pub const MAX_WAIT: u32 = 25; pub const MAX_BACKOFF: Duration = 60 s; pub const HEARTBEAT: Duration = 30 s;
pub async fn handle<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S, job: AgentJob) -> Result<(), ApiError>
pub async fn heartbeat<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S) -> Result<(), ApiError>
pub async fn run<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S, stop: impl Future<Output = ()>) -> anyhow::Result<()>
pub async fn pair(path: &Path, api_url: &str, code: &str) -> anyhow::Result<()>
pub async fn serve(config: Config) -> anyhow::Result<()>
pub async fn status(config: Config) -> anyhow::Result<()>
```

The agent needs the page's length to name the CUPS media (`Custom.62x26mm`), which a continuous roll's `Media` does not carry: `AgentJob.page_length_mm` is part of P1's contract (Task 1), stored by Task 11's `JobMedia` and returned by Task 12's `take`. The fake API below speaks that shape.

- [ ] **Step 1: The fake API**

Create `print-agent/tests/common/mod.rs`:

```rust
pub mod fake_api;
```

Create `print-agent/tests/common/fake_api.rs`:

```rust
//! A taldro API that speaks the four agent routes from memory, for the agent's tests.

use std::collections::VecDeque;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::{any, get, post, put};
use axum::{Json, Router};
use serde_json::{Value, json};

#[derive(Default)]
pub struct Inner {
    pub jobs: VecDeque<Value>,
    pub results: Vec<(String, Value)>,
    pub reports: Vec<Value>,
    pub unauthorized: bool,
    pub redirect_to: Option<String>,
    pub hits: usize,
    pub bearers: Vec<String>,
}

pub type Shared = Arc<Mutex<Inner>>;

pub struct FakeApi {
    pub url: String,
    pub state: Shared,
}

fn seen(s: &Shared, headers: &HeaderMap) {
    let mut s = s.lock().unwrap();
    s.hits += 1;
    if let Some(v) = headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok()) {
        s.bearers.push(v.to_owned());
    }
}

async fn report(State(s): State<Shared>, headers: HeaderMap, Json(body): Json<Value>) -> StatusCode {
    seen(&s, &headers);
    let mut s = s.lock().unwrap();
    if s.unauthorized {
        return StatusCode::UNAUTHORIZED;
    }
    s.reports.push(body);
    StatusCode::NO_CONTENT
}

async fn next(State(s): State<Shared>, headers: HeaderMap) -> Response {
    seen(&s, &headers);
    let job = {
        let mut st = s.lock().unwrap();
        if st.unauthorized {
            return StatusCode::UNAUTHORIZED.into_response();
        }
        if let Some(to) = st.redirect_to.clone() {
            return (StatusCode::TEMPORARY_REDIRECT, [(header::LOCATION, to)]).into_response();
        }
        st.jobs.pop_front()
    };
    match job {
        Some(j) => Json(j).into_response(),
        None => {
            tokio::time::sleep(Duration::from_millis(50)).await;
            StatusCode::NO_CONTENT.into_response()
        }
    }
}

async fn result(State(s): State<Shared>, headers: HeaderMap, Path(id): Path<String>, Json(body): Json<Value>) -> StatusCode {
    seen(&s, &headers);
    s.lock().unwrap().results.push((id, body));
    StatusCode::NO_CONTENT
}

async fn anything(State(s): State<Shared>, headers: HeaderMap) -> StatusCode {
    seen(&s, &headers);
    StatusCode::NOT_FOUND
}

impl FakeApi {
    pub async fn start() -> FakeApi {
        let state: Shared = Arc::default();
        let app = Router::new()
            .route("/api/v1/agent/printers", put(report))
            .route("/api/v1/agent/jobs/next", get(next))
            .route("/api/v1/agent/jobs/{id}/result", post(result))
            .fallback(any(anything))
            .with_state(state.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        FakeApi { url, state }
    }

    pub fn push(&self, job: Value) {
        self.state.lock().unwrap().jobs.push_back(job);
    }

    /// The first `n` results, waiting up to twenty seconds for them.
    pub async fn results(&self, n: usize) -> Vec<(String, Value)> {
        for _ in 0..400 {
            let r = self.state.lock().unwrap().results.clone();
            if r.len() >= n {
                return r;
            }
            tokio::time::sleep(Duration::from_millis(50)).await;
        }
        panic!("{n} results did not arrive: {:?}", self.state.lock().unwrap().results);
    }
}

/// A job as `GET /agent/jobs/next` answers it.
pub fn job(id: uuid::Uuid, queue: &str, media: Value, source: &str, page_length_mm: f32, pdf: &[u8]) -> Value {
    use base64::Engine;
    json!({
        "job_id": id,
        "queue": queue,
        "media": media,
        "media_source": source,
        "page_length_mm": page_length_mm,
        "pdf_base64": base64::engine::general_purpose::STANDARD.encode(pdf),
    })
}

pub fn roll62() -> Value {
    json!({ "width_mm": 62.0, "length_mm": null, "kind": "continuous" })
}
```

- [ ] **Step 2: The failing tests — the loop against fakes**

Create `print-agent/tests/run_loop.rs`:

```rust
//! The run loop against a fake API, a fake CUPS and a fake sensor (label printers plan, task 19).

mod common;

use std::sync::Mutex;
use std::time::Duration;

use common::fake_api::{FakeApi, job, roll62};
use serde_json::json;
use taldro_print::api::Api;
use taldro_print::cups::Outcome;
use taldro_print::media::{Kind, Media, Source};
use taldro_print::run::{self, Queues, Sensor};
use uuid::Uuid;

#[derive(Default)]
struct FakeCups {
    existing: Option<i32>,
    printed: Mutex<Vec<(String, String, String)>>,
}

impl Queues for FakeCups {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        Ok(vec![("QL700".to_owned(), Some("Brother QL-700".to_owned()))])
    }
    async fn find_job(&self, _queue: &str, _name: &str) -> anyhow::Result<Option<i32>> {
        Ok(self.existing)
    }
    async fn print(&self, queue: &str, name: &str, media: &str, _pdf: Vec<u8>) -> anyhow::Result<i32> {
        self.printed.lock().unwrap().push((queue.to_owned(), name.to_owned(), media.to_owned()));
        Ok(1)
    }
    async fn wait(&self, _queue: &str, _job: i32) -> Outcome {
        Outcome::Printed
    }
    async fn media_supported(&self, _queue: &str) -> Vec<String> {
        Vec::new()
    }
}

struct Loaded(Option<(Media, Source)>);

impl Sensor for Loaded {
    async fn current(&self, _queue: &str) -> Option<(Media, Source)> {
        self.0
    }
}

fn roll(w: f32) -> Option<(Media, Source)> {
    Some((Media { width_mm: w, length_mm: None, kind: Kind::Continuous }, Source::Printer))
}

async fn drive(api: &FakeApi, cups: &FakeCups, sensor: &Loaded, results: usize) -> Vec<(String, serde_json::Value)> {
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    let loop_ = run::run(&client, cups, sensor, async {
        let _ = rx.await;
    });
    let watch = async {
        let r = api.results(results).await;
        let _ = tx.send(());
        r
    };
    let (_, r) = tokio::join!(loop_, watch);
    r
}

#[tokio::test]
async fn a_job_prints_with_its_custom_size_and_reports_printed() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(id, "QL700", roll62(), "printer", 26.0, b"%PDF-1.7"));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(62.0)), 1).await;
    assert_eq!(r[0], (id.to_string(), json!({ "state": "printed" })));
    assert_eq!(*cups.printed.lock().unwrap(), [("QL700".to_owned(), format!("taldro-{id}"), "Custom.62x26mm".to_owned())]);
}

/// Mutation (MT2, must-run): `if !current.same_as(&job.media)` -> `if false` in `run::handle` ->
/// the job prints on the 29 mm roll it was not drawn for and `printed` is not empty. Nothing else
/// compares the loaded roll with the job's.
#[tokio::test]
async fn a_roll_swapped_mid_way_reports_media_changed_and_prints_nothing() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(id, "QL700", roll62(), "printer", 26.0, b"%PDF-1.7"));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(29.0)), 1).await;
    assert_eq!(r[0].1["state"], "media_changed");
    assert_eq!(r[0].1["media"], json!({ "width_mm": 29.0, "length_mm": null, "kind": "continuous" }));
    assert!(cups.printed.lock().unwrap().is_empty(), "nothing printed on the wrong labels");
}

#[tokio::test]
async fn a_manual_media_is_never_checked() {
    let api = FakeApi::start().await;
    api.push(job(Uuid::new_v4(), "QL700", roll62(), "manual", 26.0, b"%PDF-1.7"));
    let cups = FakeCups::default();
    let r = drive(&api, &cups, &Loaded(roll(29.0)), 1).await;
    assert_eq!(r[0].1["state"], "printed");
}

#[tokio::test]
async fn a_job_cups_already_has_is_not_printed_again() {
    let api = FakeApi::start().await;
    api.push(job(Uuid::new_v4(), "QL700", roll62(), "printer", 26.0, b"%PDF-1.7"));
    let cups = FakeCups { existing: Some(41), ..FakeCups::default() };
    let r = drive(&api, &cups, &Loaded(roll(62.0)), 1).await;
    assert_eq!(r[0].1["state"], "printed");
    assert!(cups.printed.lock().unwrap().is_empty());
}

#[tokio::test]
async fn the_heartbeat_reports_every_queue_with_its_media() {
    let api = FakeApi::start().await;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    run::heartbeat(&client, &FakeCups::default(), &Loaded(roll(62.0))).await.unwrap();
    let reports = api.state.lock().unwrap().reports.clone();
    assert_eq!(reports[0]["queues"][0]["queue"], "QL700");
    assert_eq!(reports[0]["queues"][0]["media"], roll62());
    assert_eq!(reports[0]["queues"][0]["media_source"], "printer");
    assert_eq!(api.state.lock().unwrap().bearers[0], "Bearer tpa_test");
}

/// Mutation (MT11): `Err(ApiError::Unauthorized) => continue` in `run::run` -> the loop keeps
/// asking and the five-second timeout fails the test.
#[tokio::test]
async fn a_revoked_agent_stops_and_says_so() {
    let api = FakeApi::start().await;
    api.state.lock().unwrap().unauthorized = true;
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let ended = tokio::time::timeout(
        Duration::from_secs(5),
        run::run(&client, &FakeCups::default(), &Loaded(None), std::future::pending()),
    )
    .await
    .expect("a revoked agent stops by itself");
    assert!(ended.unwrap_err().downcast_ref::<run::Revoked>().is_some());
}

/// Mutation (MT4, must-run): `redirect(Policy::none())` -> `redirect(Policy::limited(10))` in
/// `Api::new` -> the client follows the 307 and the second server is hit. reqwest would strip the
/// bearer on a cross-origin hop, which is why the assertion is on the hit itself, not on the
/// header: with `Policy::none()` nothing whatever reaches another host.
#[tokio::test]
async fn the_credential_never_follows_a_redirect() {
    let trap = FakeApi::start().await;
    let api = FakeApi::start().await;
    api.state.lock().unwrap().redirect_to = Some(format!("{}/api/v1/agent/jobs/next", trap.url));
    let client = Api::new(&api.url, Some("tpa_secret".to_owned())).unwrap();
    assert!(client.next(0).await.is_err(), "a redirect is an error, never followed");
    assert_eq!(trap.state.lock().unwrap().hits, 0, "nothing reached the other host");
}
```

- [ ] **Step 3: The failing tests — against a real cupsd**

Create `print-agent/tests/cups_run.rs`:

```rust
//! The agent against a real cupsd with stub backends (tests/cups/run.sh starts it). Label
//! printers plan, task 19; decided question 20.
#![cfg(feature = "cups-tests")]

mod common;

use std::path::PathBuf;

use common::fake_api::{FakeApi, job, roll62};
use taldro_print::api::Api;
use taldro_print::cups::Cups;
use taldro_print::media::{Media, Source};
use taldro_print::run::{self, Sensor};
use uuid::Uuid;

struct Nothing;

impl Sensor for Nothing {
    async fn current(&self, _queue: &str) -> Option<(Media, Source)> {
        None
    }
}

fn cups() -> Cups {
    Cups::new(&std::env::var("TALDRO_TEST_CUPS").expect("run through print-agent/tests/cups/run.sh"))
}

/// Files the `taldro-ok` backend wrote for one job: `taldro-<job>-<cups id>.pdf`.
fn copies(job: Uuid) -> Vec<PathBuf> {
    let dir = PathBuf::from(std::env::var("TALDRO_TEST_PRINTED").unwrap());
    std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| p.file_name().unwrap().to_string_lossy().starts_with(&format!("taldro-{job}-")))
        .collect()
}

async fn drive(api: &FakeApi, results: usize) -> Vec<(String, serde_json::Value)> {
    let client = Api::new(&api.url, Some("tpa_test".to_owned())).unwrap();
    let cups = cups();
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    let loop_ = run::run(&client, &cups, &Nothing, async {
        let _ = rx.await;
    });
    let watch = async {
        let r = api.results(results).await;
        let _ = tx.send(());
        r
    };
    tokio::join!(loop_, watch).1
}

#[tokio::test]
async fn a_job_arrives_as_a_file_and_reports_printed() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    api.push(job(id, "ok", roll62(), "cups", 26.0, b"%PDF-1.7\n%taldro\n"));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "printed");
    let files = copies(id);
    assert_eq!(files.len(), 1, "{files:?}");
    assert_eq!(std::fs::read(&files[0]).unwrap(), b"%PDF-1.7\n%taldro\n");
}

/// Mutation (MT9): the stopped-printer arm of `cups::judge` answering `Outcome::Printed` -> the
/// out-of-labels backend reports `printed` and the state assertion fails.
#[tokio::test]
async fn a_failing_backend_reports_failed_with_its_reason() {
    let api = FakeApi::start().await;
    api.push(job(Uuid::new_v4(), "fail", roll62(), "cups", 26.0, b"%PDF-1.7"));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "failed");
    assert_eq!(r[0].1["reason"], "media-empty");
}

#[tokio::test]
async fn an_agent_that_was_offline_drains_its_waiting_jobs() {
    let api = FakeApi::start().await;
    let ids: Vec<Uuid> = (0..3).map(|_| Uuid::new_v4()).collect();
    for id in &ids {
        api.push(job(*id, "ok", roll62(), "cups", 26.0, b"%PDF-1.7"));
    }
    let r = drive(&api, 3).await;
    assert!(r.iter().all(|(_, v)| v["state"] == "printed"), "{r:?}");
    for id in ids {
        assert_eq!(copies(id).len(), 1);
    }
}

/// Mutation (MT1, must-run): `if let Some(existing) = cups.find_job(..)` -> `if let Some(existing)
/// = None::<i32>` in `run::handle` -> the job CUPS already printed before the "crash" is printed a
/// second time and `copies(id).len()` is 2. CUPS's job history is the agent's only journal.
#[tokio::test]
async fn a_restart_does_not_print_a_job_twice() {
    let api = FakeApi::start().await;
    let id = Uuid::new_v4();
    let name = format!("taldro-{id}");
    // The agent before its crash: it handed the job to CUPS and died before reporting.
    let cups = cups();
    let before = cups.print("ok", &name, "Custom.62x26mm", b"%PDF-1.7".to_vec()).await.unwrap();
    assert!(matches!(cups.wait("ok", before).await, taldro_print::cups::Outcome::Printed));
    // The server hands the job out again after 90 s; the restarted agent gets it.
    api.push(job(id, "ok", roll62(), "cups", 26.0, b"%PDF-1.7"));
    let r = drive(&api, 1).await;
    assert_eq!(r[0].1["state"], "printed");
    assert_eq!(copies(id).len(), 1, "one label, not two");
}
```

- [ ] **Step 4: Run them and see them fail**

```bash
git add print-agent/tests && git commit -m "test(print-agent): the run loop -- print once, the roll check, revocation, no redirects" && git push
w0-build feat/print-agent 'cd print-agent && cargo nextest run --test run_loop; echo "EXIT=$?"'
```

Expected: compile errors (`unresolved import taldro_print::api`, `taldro_print::run`), `EXIT=101`.

- [ ] **Step 5: The API client**

Create `print-agent/src/api.rs`:

```rust
//! The four agent routes. The credential goes into `Authorization` on requests to the paired API
//! and nowhere else: redirects are never followed (plan, question 33) and it is never logged.

use std::time::Duration;

use reqwest::redirect::Policy;
use reqwest::{Method, RequestBuilder, StatusCode};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::media::{Media, Source};

#[derive(Debug, Deserialize)]
pub struct PairResponse {
    pub agent_id: Uuid,
    pub credential: String,
    pub inventory_name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct QueueReport {
    pub queue: String,
    pub make_model: Option<String>,
    pub media: Option<Media>,
    pub media_source: Option<Source>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct AgentJob {
    pub job_id: Uuid,
    pub queue: String,
    pub media: Media,
    pub media_source: Source,
    pub page_length_mm: f32,
    pub pdf_base64: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ResultState {
    Printed,
    Failed,
    MediaChanged,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct JobResult {
    pub state: ResultState,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reason: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub media: Option<Media>,
}

#[derive(Debug, thiserror::Error)]
pub enum ApiError {
    #[error("the server refused this agent's credential")]
    Unauthorized,
    #[error("the server does not know that job")]
    NotFound,
    #[error("the server answered {0}")]
    Status(u16),
    #[error("the server could not be reached: {0}")]
    Net(#[from] reqwest::Error),
}

pub struct Api {
    http: reqwest::Client,
    base: String,
    credential: Option<String>,
}

impl Api {
    pub fn new(base: &str, credential: Option<String>) -> anyhow::Result<Api> {
        let http = reqwest::Client::builder()
            .redirect(Policy::none())
            .connect_timeout(Duration::from_secs(10))
            .user_agent(format!("taldro-print/{}", crate::VERSION))
            .build()?;
        Ok(Api { http, base: base.trim_end_matches('/').to_owned(), credential })
    }

    fn req(&self, method: Method, path: &str) -> RequestBuilder {
        let r = self.http.request(method, format!("{}{path}", self.base));
        match &self.credential {
            Some(c) => r.bearer_auth(c),
            None => r,
        }
    }

    async fn send(r: RequestBuilder) -> Result<reqwest::Response, ApiError> {
        let res = r.send().await?;
        match res.status() {
            StatusCode::UNAUTHORIZED => Err(ApiError::Unauthorized),
            StatusCode::NOT_FOUND => Err(ApiError::NotFound),
            s if s.is_success() => Ok(res),
            s => Err(ApiError::Status(s.as_u16())),
        }
    }

    pub async fn pair(&self, code: &str, agent_name: &str) -> Result<PairResponse, ApiError> {
        let body = serde_json::json!({ "code": code, "agent_name": agent_name, "version": crate::VERSION });
        let res = Self::send(self.req(Method::POST, "/api/v1/agent/pair").json(&body).timeout(Duration::from_secs(30))).await?;
        Ok(res.json().await?)
    }

    pub async fn report(&self, queues: &[QueueReport]) -> Result<(), ApiError> {
        let body = serde_json::json!({ "queues": queues });
        Self::send(self.req(Method::PUT, "/api/v1/agent/printers").json(&body).timeout(Duration::from_secs(30))).await?;
        Ok(())
    }

    /// Held by the server up to `wait` seconds; `None` when no job came.
    pub async fn next(&self, wait: u32) -> Result<Option<AgentJob>, ApiError> {
        let res = Self::send(
            self.req(Method::GET, &format!("/api/v1/agent/jobs/next?wait={wait}"))
                .timeout(Duration::from_secs(u64::from(wait) + 20)),
        )
        .await?;
        if res.status() == StatusCode::NO_CONTENT {
            return Ok(None);
        }
        Ok(Some(res.json().await?))
    }

    pub async fn result(&self, job: Uuid, r: &JobResult) -> Result<(), ApiError> {
        Self::send(self.req(Method::POST, &format!("/api/v1/agent/jobs/{job}/result")).json(r).timeout(Duration::from_secs(30))).await?;
        Ok(())
    }
}
```

- [ ] **Step 6: The loop**

Create `print-agent/src/run.rs`:

```rust
//! The agent's loop (spec *The agent*): report the queues, long-poll for a job, print it once,
//! report the outcome; back off on network errors; stop when revoked.

use std::collections::HashMap;
use std::future::Future;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use base64::Engine;

use crate::api::{AgentJob, Api, ApiError, JobResult, QueueReport, ResultState};
use crate::config::{self, Config};
use crate::cups::{Cups, Outcome};
use crate::media::{self, Media, Source};
use crate::{brother, sysfs};

pub const MAX_WAIT: u32 = 25;
pub const MAX_BACKOFF: Duration = Duration::from_secs(60);
pub const HEARTBEAT: Duration = Duration::from_secs(30);

#[derive(Debug, thiserror::Error)]
#[error("the server revoked this agent; pair it again with `taldro-print pair <api url> <code>`")]
pub struct Revoked;

pub trait Queues: Sync {
    fn list(&self) -> impl Future<Output = anyhow::Result<Vec<(String, Option<String>)>>> + Send;
    fn find_job(&self, queue: &str, name: &str) -> impl Future<Output = anyhow::Result<Option<i32>>> + Send;
    fn print(&self, queue: &str, name: &str, media: &str, pdf: Vec<u8>) -> impl Future<Output = anyhow::Result<i32>> + Send;
    fn wait(&self, queue: &str, job: i32) -> impl Future<Output = Outcome> + Send;
    fn media_supported(&self, queue: &str) -> impl Future<Output = Vec<String>> + Send;
}

pub trait Sensor: Sync {
    fn current(&self, queue: &str) -> impl Future<Output = Option<(Media, Source)>> + Send;
}

impl Queues for Cups {
    async fn list(&self) -> anyhow::Result<Vec<(String, Option<String>)>> {
        Ok(self.queues().await?.into_iter().map(|q| (q.name, q.make_model)).collect())
    }
    async fn find_job(&self, queue: &str, name: &str) -> anyhow::Result<Option<i32>> {
        Cups::find_job(self, queue, name).await
    }
    async fn print(&self, queue: &str, name: &str, media: &str, pdf: Vec<u8>) -> anyhow::Result<i32> {
        Cups::print(self, queue, name, media, pdf).await
    }
    async fn wait(&self, queue: &str, job: i32) -> Outcome {
        Cups::wait(self, queue, job).await
    }
    async fn media_supported(&self, queue: &str) -> Vec<String> {
        self.queues().await.ok().and_then(|qs| qs.into_iter().find(|q| q.name == queue)).map(|q| q.media_supported).unwrap_or_default()
    }
}

/// What is loaded, from the first source that answers (spec *Automatic label fit*): a Brother
/// QL's own status while its queue is idle, the IPP `media-col-ready`/`media-ready`, then CUPS's
/// `media-default`. A busy or unreadable QL keeps its last reading.
pub struct CupsSensor {
    pub cups: Cups,
    pub sys: PathBuf,
    pub dev: PathBuf,
    last: Mutex<HashMap<String, (Media, Source)>>,
}

impl CupsSensor {
    pub fn new(cups: Cups) -> CupsSensor {
        CupsSensor { cups, sys: PathBuf::from("/sys"), dev: PathBuf::from("/dev"), last: Mutex::default() }
    }

    fn last(&self, queue: &str) -> Option<(Media, Source)> {
        self.last.lock().expect("the readings").get(queue).copied()
    }
}

impl Sensor for CupsSensor {
    async fn current(&self, queue: &str) -> Option<(Media, Source)> {
        let Ok(queues) = self.cups.queues().await else { return self.last(queue) };
        let q = queues.into_iter().find(|q| q.name == queue)?;
        if q.make_model.as_deref().is_some_and(|m| m.contains("QL-"))
            && let Some(node) = q.device_uri.as_deref().and_then(|u| sysfs::find_node(&self.sys, &self.dev, u))
        {
            if q.state == 3 && q.jobs == 0
                && let Ok(raw) = brother::probe(node).await
                && let Ok(status) = brother::parse(&raw)
                && let Some(m) = status.media()
            {
                self.last.lock().expect("the readings").insert(queue.to_owned(), (m, Source::Printer));
                return Some((m, Source::Printer));
            }
            return self.last(queue);
        }
        if let Some(m) = q.media_col_ready.first() {
            return Some((*m, Source::Printer));
        }
        if let Some(m) = q.media_ready.iter().find_map(|k| media::from_keyword(k)) {
            return Some((m, Source::Printer));
        }
        q.media_default.as_deref().and_then(media::from_keyword).map(|m| (m, Source::Cups))
    }
}

pub struct Backoff {
    cur: Duration,
}

impl Default for Backoff {
    fn default() -> Backoff {
        Backoff { cur: Duration::from_secs(1) }
    }
}

impl Backoff {
    pub fn next(&mut self) -> Duration {
        let d = self.cur;
        self.cur = (self.cur * 2).min(MAX_BACKOFF);
        d
    }

    pub fn reset(&mut self) {
        self.cur = Duration::from_secs(1);
    }
}

fn outcome_result(o: Outcome) -> JobResult {
    match o {
        Outcome::Printed => JobResult { state: ResultState::Printed, reason: None, media: None },
        Outcome::Failed(r) => JobResult { state: ResultState::Failed, reason: Some(r), media: None },
    }
}

/// One job: its outcome if CUPS already has it (decided question 5), `media_changed` if another
/// roll is loaded, else printed through CUPS.
pub async fn handle<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S, job: AgentJob) -> Result<(), ApiError> {
    let name = format!("taldro-{}", job.job_id);
    let outcome = if let Some(existing) = cups.find_job(&job.queue, &name).await.unwrap_or(None) {
        cups.wait(&job.queue, existing).await
    } else {
        if job.media_source != Source::Manual
            && let Some((current, _)) = sensor.current(&job.queue).await
            && !current.same_as(&job.media)
        {
            let r = JobResult { state: ResultState::MediaChanged, reason: None, media: Some(current) };
            return api.result(job.job_id, &r).await;
        }
        match base64::engine::general_purpose::STANDARD.decode(&job.pdf_base64) {
            Err(_) => Outcome::Failed("bad-document".to_owned()),
            Ok(pdf) => {
                let supported = cups.media_supported(&job.queue).await;
                let media = media::media_option(&job.media, job.page_length_mm, &supported);
                match cups.print(&job.queue, &name, &media, pdf).await {
                    Ok(id) => cups.wait(&job.queue, id).await,
                    Err(e) => {
                        tracing::warn!(error = %e, queue = %job.queue, "CUPS refused the job");
                        Outcome::Failed("cups-refused".to_owned())
                    }
                }
            }
        }
    };
    api.result(job.job_id, &outcome_result(outcome)).await
}

/// Every queue and what is loaded in it.
pub async fn heartbeat<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S) -> Result<(), ApiError> {
    let mut queues = Vec::new();
    for (queue, make_model) in cups.list().await.unwrap_or_default() {
        let reading = sensor.current(&queue).await;
        queues.push(QueueReport {
            media: reading.map(|(m, _)| m),
            media_source: reading.map(|(_, s)| s),
            queue,
            make_model,
        });
    }
    api.report(&queues).await
}

pub async fn run<Q: Queues, S: Sensor>(api: &Api, cups: &Q, sensor: &S, stop: impl Future<Output = ()>) -> anyhow::Result<()> {
    tokio::pin!(stop);
    let mut backoff = Backoff::default();
    let mut last_beat: Option<Instant> = None;
    loop {
        if last_beat.is_none_or(|t| t.elapsed() >= HEARTBEAT) {
            match heartbeat(api, cups, sensor).await {
                Err(ApiError::Unauthorized) => return Err(Revoked.into()),
                Err(e) => tracing::warn!(error = %e, "could not report the printers"),
                Ok(()) => {}
            }
            last_beat = Some(Instant::now());
        }
        let step = async {
            match api.next(MAX_WAIT).await {
                Ok(Some(job)) => handle(api, cups, sensor, job).await.map(|()| true),
                Ok(None) => Ok(true),
                Err(e) => Err(e),
            }
        };
        tokio::select! {
            _ = &mut stop => return Ok(()),
            r = step => match r {
                Ok(_) | Err(ApiError::NotFound) => backoff.reset(),
                Err(ApiError::Unauthorized) => return Err(Revoked.into()),
                Err(e) => {
                    let wait = backoff.next();
                    tracing::warn!(error = %e, retry_in_s = wait.as_secs(), "the server could not be reached");
                    tokio::select! {
                        _ = &mut stop => return Ok(()),
                        _ = tokio::time::sleep(wait) => {}
                    }
                }
            }
        }
    }
}

fn host_name() -> String {
    std::fs::read_to_string("/etc/hostname")
        .ok()
        .map(|s| s.trim().to_owned())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "taldro-print".to_owned())
}

pub async fn pair(path: &Path, api_url: &str, code: &str) -> anyhow::Result<()> {
    let api = Api::new(api_url, None)?;
    let paired = match api.pair(code, &host_name()).await {
        Err(ApiError::Status(400)) => anyhow::bail!("the pairing code is not valid: make a new one on the Printers page"),
        Err(ApiError::Status(429)) => anyhow::bail!("too many wrong codes from here; wait ten minutes"),
        other => other?,
    };
    Config { api_url: api_url.trim_end_matches('/').to_owned(), agent_id: paired.agent_id, credential: paired.credential, cups_url: config::default_cups() }
        .save(path)?;
    println!("Paired with {}. Configuration written to {}.", paired.inventory_name, path.display());
    println!("Start it: sudo systemctl enable --now taldro-print");
    Ok(())
}

pub async fn serve(c: Config) -> anyhow::Result<()> {
    let api = Api::new(&c.api_url, Some(c.credential.clone()))?;
    let cups = Cups::new(&c.cups_url);
    let sensor = CupsSensor::new(Cups::new(&c.cups_url));
    tracing::info!(version = crate::VERSION, api = %c.api_url, agent = %c.agent_id, "taldro-print is running");
    let stop = async {
        let mut term = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).expect("SIGTERM");
        tokio::select! { _ = tokio::signal::ctrl_c() => {}, _ = term.recv() => {} }
    };
    run(&api, &cups, &sensor, stop).await
}

pub async fn status(c: Config) -> anyhow::Result<()> {
    let api = Api::new(&c.api_url, Some(c.credential.clone()))?;
    let cups = Cups::new(&c.cups_url);
    let sensor = CupsSensor::new(Cups::new(&c.cups_url));
    println!("taldro-print {}, agent {}, server {}", crate::VERSION, c.agent_id, c.api_url);
    for (queue, model) in cups.list().await? {
        let reading = sensor.current(&queue).await;
        println!("  {queue} ({}): {:?}", model.unwrap_or_default(), reading);
    }
    match heartbeat(&api, &cups, &sensor).await {
        Ok(()) => println!("The server accepts this agent."),
        Err(ApiError::Unauthorized) => return Err(Revoked.into()),
        Err(e) => return Err(e.into()),
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Mutation (MT12): `.min(MAX_BACKOFF)` dropped -> the seventh wait is 64 s.
    #[test]
    fn backoff_doubles_to_a_minute() {
        let mut b = Backoff::default();
        let waits: Vec<u64> = (0..8).map(|_| b.next().as_secs()).collect();
        assert_eq!(waits, [1, 2, 4, 8, 16, 32, 60, 60]);
        b.reset();
        assert_eq!(b.next(), Duration::from_secs(1));
    }
}
```

In `print-agent/src/lib.rs` add `pub mod api; pub mod run;`.

- [ ] **Step 7: Run them and see them pass**

```bash
git add print-agent/src/api.rs print-agent/src/run.rs print-agent/src/lib.rs
git commit -m "feat(print-agent): the API client and the run loop -- print once, check the roll, stop when revoked" && git push
w0-build feat/print-agent 'cd print-agent && cargo build && cargo nextest run && tests/cups/run.sh; echo "EXIT=$?"'
```

Expected `EXIT=0`: the unit tests, `run_loop` and the four `cups_run` tests pass, and the container is gone afterwards (`docker ps -a --filter name=taldro-cups` is empty). If `a_failing_backend_reports_failed_with_its_reason` sees `aborted` instead of `media-empty`, CUPS cleared the backend's `STATE:` reason before the agent looked: read `printer-state-message` as well in `judge`'s stopped arm rather than loosening the assertion.

- [ ] **Step 8: The mutations**

MT1, MT2 and MT4 are must-run (Task 21). MT9, MT11, MT12 as named on their tests.

---

## Task 20: Packaging — the systemd unit, the image, the release workflow

**Files:**
- Create: `print-agent/dist/taldro-print.service`, `print-agent/dist/config.example.toml`, `print-agent/dist/build-release.sh`, `deploy/Dockerfile.print`, `.github/workflows/print-agent.yml`
- Modify: `.github/workflows/release.yml`, `.dockerignore`
- Branch: `feat/print-agent`

- [ ] **Step 1: The unit and the example**

Create `print-agent/dist/taldro-print.service`:

```ini
# taldro-print as a system service (docs/printing.md). Runs as its own user; `lp` gives it the
# printer's device node for Brother QL media sensing, and nothing else.
[Unit]
Description=taldro label printing agent
Documentation=https://github.com/schaurian/taldro/blob/main/docs/printing.md
After=network-online.target cups.service
Wants=network-online.target

[Service]
User=taldro-print
Group=taldro-print
SupplementaryGroups=lp
Environment=TALDRO_PRINT_CONFIG=/etc/taldro-print/config.toml
ExecStart=/usr/local/bin/taldro-print run
Restart=always
RestartSec=5
# 2 is "revoked": restarting cannot help until somebody pairs it again.
RestartPreventExitStatus=2
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes

[Install]
WantedBy=multi-user.target
```

Create `print-agent/dist/config.example.toml`:

```toml
# /etc/taldro-print/config.toml -- written by `taldro-print pair`, mode 0600. Shown for reference.
api_url = "https://api.taldro.com"
agent_id = "00000000-0000-0000-0000-000000000000"
credential = "tpa_…"
cups_url = "http://localhost:631"
```

- [ ] **Step 2: The release build, as a script both CI and a lane can run**

Create `print-agent/dist/build-release.sh` (mode 755):

```bash
#!/usr/bin/env bash
# Static musl binaries of taldro-print for x86_64 and aarch64 (label printers plan, decided
# question 21). zig is the cross C compiler `ring` needs; it comes from PyPI's `ziglang` into a
# throwaway venv, so neither the runner nor w0 needs it installed.
#   print-agent/dist/build-release.sh v0.18.0      -> print-agent/dist/bin/taldro-print-linux-{amd64,arm64}
set -euo pipefail
TAG="${1:?usage: build-release.sh vX.Y.Z}"
AGENT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENV="$(mktemp -d)"
trap 'rm -rf "$VENV"' EXIT
python3 -m venv "$VENV"
"$VENV/bin/pip" install --quiet ziglang==0.14.1
ZIGDIR="$("$VENV/bin/python" -c 'import os, ziglang; print(os.path.dirname(ziglang.__file__))')"
export PATH="$ZIGDIR:$PATH"
command -v cargo-zigbuild >/dev/null || cargo install --locked cargo-zigbuild@0.20.1
rustup target add x86_64-unknown-linux-musl aarch64-unknown-linux-musl
cd "$AGENT"
export TALDRO_VERSION="$TAG"
cargo zigbuild --locked --release --target x86_64-unknown-linux-musl
cargo zigbuild --locked --release --target aarch64-unknown-linux-musl
mkdir -p dist/bin
cp target/x86_64-unknown-linux-musl/release/taldro-print dist/bin/taldro-print-linux-amd64
cp target/aarch64-unknown-linux-musl/release/taldro-print dist/bin/taldro-print-linux-arm64
./dist/bin/taldro-print-linux-amd64 --version
```

```bash
git add print-agent/dist && git commit -m "build(print-agent): the systemd unit, the example config, the release build" && git push
w0-build feat/print-agent 'print-agent/dist/build-release.sh v0.0.0-lane; echo "EXIT=$?"'
```

Expected: `taldro-print v0.0.0-lane`, `EXIT=0`. Add `print-agent/dist/bin/` and `print-agent/target/` to the repository's `.gitignore` if they are not covered (check with `git status --short` on the build host's output — the lane never commits a binary).

- [ ] **Step 3: The image**

Create `deploy/Dockerfile.print`:

```dockerfile
# The print agent's image (label printers plan, decided question 21): the static binary for the
# target architecture and nothing else. Run it with host networking (CUPS on localhost:631), the
# config at /etc/taldro-print, and for a Brother QL `--device /dev/usb/lp0 --group-add lp`
# (docs/printing.md). rustls with the webpki roots needs no CA bundle.
FROM scratch
ARG TARGETARCH
COPY print-agent/dist/bin/taldro-print-linux-${TARGETARCH} /taldro-print
ENV TALDRO_PRINT_CONFIG=/etc/taldro-print/config.toml
ENTRYPOINT ["/taldro-print"]
CMD ["run"]
```

In `.dockerignore`, after `!deploy/Dockerfile.ui`, add:

```text
# The print agent's image copies its two prebuilt static binaries and nothing else.
!print-agent/dist/bin/
!deploy/Dockerfile.print
```

- [ ] **Step 4: The workflow**

Create `.github/workflows/print-agent.yml`:

```yaml
name: Print agent

# Builds taldro-print for a release tag: two static binaries attached to the release and the
# multi-arch image ghcr.io/schaurian/taldro-print:<tag>. Called by release.yml beside the APK, and
# runnable by hand for an existing tag, as apk.yml is. The upload goes through the REST API with
# curl and python3 because the runners have no GitHub CLI (apk.yml has the story).

on:
  workflow_call:
    inputs:
      tag:
        type: string
        required: true
  workflow_dispatch:
    inputs:
      tag:
        description: Existing release tag to build and attach, e.g. v0.18.0
        type: string
        required: true

permissions: {}

jobs:
  print-agent:
    runs-on: [self-hosted, w0] # every taldro job runs on the w0 runners; the k8s-infra pool is not used (owner, 2026-09-14)
    timeout-minutes: 60
    permissions:
      contents: write
      packages: write
    env:
      TAG: ${{ inputs.tag }}
    steps:
      - name: Check the tag is a release tag
        run: |
          [[ "$TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "not a release tag: $TAG" >&2; exit 1; }
      - uses: actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5.1.0
        with:
          ref: ${{ inputs.tag }}
          persist-credentials: false
      - uses: dtolnay/rust-toolchain@d1031067263f94b142dd6c0ce24c5eb9d02d52a0 # master 2026-09-03
        with:
          toolchain: "1.94"
          targets: x86_64-unknown-linux-musl,aarch64-unknown-linux-musl
      - name: Install C toolchain
        run: sudo apt-get update -qq && sudo apt-get install -y -qq --no-install-recommends build-essential pkg-config python3-venv
      - name: Build both binaries
        run: print-agent/dist/build-release.sh "$TAG"
      - name: Attach to the release
        env:
          GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          REPO: ${{ github.repository }}
        run: |
          set -euo pipefail
          api=(-sSf -H "Authorization: Bearer $GH_TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")
          release=$(curl "${api[@]}" "https://api.github.com/repos/$REPO/releases/tags/$TAG")
          id=$(printf '%s' "$release" | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
          for arch in x86_64:amd64 aarch64:arm64; do
            name="taldro-print-${TAG#v}-${arch%%:*}-linux"
            file="print-agent/dist/bin/taldro-print-linux-${arch##*:}"
            old=$(printf '%s' "$release" | python3 -c 'import json,sys; n=sys.argv[1]; print(next((str(a["id"]) for a in json.load(sys.stdin)["assets"] if a["name"]==n), ""))' "$name")
            if [ -n "$old" ]; then
              curl "${api[@]}" -X DELETE "https://api.github.com/repos/$REPO/releases/assets/$old" -o /dev/null
            fi
            curl "${api[@]}" -X POST -H "Content-Type: application/octet-stream" --data-binary "@$file" \
              "https://uploads.github.com/repos/$REPO/releases/$id/assets?name=$name" \
              | python3 -c 'import json,sys; a=json.load(sys.stdin); print("attached", a["name"], a["size"], "bytes")'
          done
      - uses: docker/setup-buildx-action@8d2750c68a42422c14e847fe6c8ac0403b4cbd6f # v3.12.0
      - uses: docker/login-action@c94ce9fb468520275223c153574b00df6fe4bcc9 # v3.7.0
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
      - uses: docker/build-push-action@10e90e3645eae34f1e60eeb005ba3a3d33f178e8 # v6.19.2
        with:
          context: .
          file: deploy/Dockerfile.print
          push: true
          platforms: linux/amd64,linux/arm64
          tags: ghcr.io/schaurian/taldro-print:${{ inputs.tag }}
          provenance: false
```

In `.github/workflows/release.yml`, after the `apk` job, add:

```yaml
  # The print agent, from the same tag as the server (label printers plan, decided question 21).
  print-agent:
    needs: meta
    if: ${{ !cancelled() && needs.meta.outputs.publish == 'true' }}
    permissions:
      contents: write
      packages: write
    uses: ./.github/workflows/print-agent.yml
    with:
      tag: ${{ needs.meta.outputs.tag }}
```

- [ ] **Step 5: Lint the workflows and build the image locally on the build host**

```bash
git add deploy/Dockerfile.print .dockerignore .github/workflows/print-agent.yml .github/workflows/release.yml
git commit -m "ci(print-agent): release binaries and the ghcr image from the release tag" && git push
w0-build feat/print-agent 'mise run --skip-tools workflows:lint && print-agent/dist/build-release.sh v0.0.0-lane && docker buildx build --platform linux/amd64 -f deploy/Dockerfile.print -t taldro-print:lane --load . && docker run --rm taldro-print:lane --version && docker rmi taldro-print:lane; echo "EXIT=$?"'
```

Expected: `taldro-print v0.0.0-lane` from the container, `EXIT=0`. The first real run is the 0.18.0 release; Task 34 checks its assets and image.

---

## Task 21: PR P3 — the batch, the whole gate, the merge

**Files:**
- Create: `scripts/mut-print-agent.sh`
- Branch: `feat/print-agent`

- [ ] **Step 1: The batch script**

Create `scripts/mut-print-agent.sh` (mode 755), the shape of `scripts/mut-printers-contract.sh` with its own runner:

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P3 -- the print agent (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 21).
#
#   w0-build feat/print-agent 'bash scripts/mut-print-agent.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(print-agent/src/run.rs print-agent/src/config.rs print-agent/src/api.rs)
for f in "${FILES[@]}"; do mkdir -p "$BAK/$(dirname "$f")"; cp "$f" "$BAK/$f"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$f" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

# run <how> <filter>: how is `lib`, `test:<file>` or `cups`.
run() {
  local out
  case "$1" in
    lib) out=$(cd print-agent && cargo nextest run --lib -E "test($2)" 2>&1) ;;
    test:*) out=$(cd print-agent && cargo nextest run --test "${1#test:}" -E "test($2)" 2>&1) ;;
    cups) out=$(print-agent/tests/cups/run.sh -E "test($2)" 2>&1) ;;
  esac
  local code=$?
  if [ $code -eq 0 ]; then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <how> <filter>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MT1 CUPS's journal is not read" print-agent/src/run.rs \
  'if let Some(existing) = cups.find_job(&job.queue, &name).await.unwrap_or(None) {' \
  'if let Some(existing) = None::<i32> {' \
  cups a_restart_does_not_print_a_job_twice

mutate "MT2 the roll is not checked" print-agent/src/run.rs \
  '            && !current.same_as(&job.media)' '            && false' \
  test:run_loop a_roll_swapped_mid_way_reports_media_changed_and_prints_nothing

mutate "MT3 the config is world-readable" print-agent/src/config.rs \
  '.mode(0o600)' '.mode(0o644)' \
  lib the_credential_file_is_readable_by_its_owner_only

mutate "MT4 redirects are followed" print-agent/src/api.rs \
  '.redirect(Policy::none())' '.redirect(Policy::limited(10))' \
  test:run_loop the_credential_never_follows_a_redirect

exit $fail
```

(`&& false` leaves `current` used in the `let` above it; a timeout of the loop under MT2 would show as `RED WITHOUT A PANIC` — the test's `drive` returns once one result arrives, which under MT2 is `printed`, so the assertion panics.)

- [ ] **Step 2: Run the batch**

```bash
git add scripts/mut-print-agent.sh && git commit -m "test(print-agent): the P3 must-run mutations, batched" && git push
w0-build feat/print-agent 'bash scripts/mut-print-agent.sh; echo "EXIT=$?"'
```

Expected: four lines `RED (good)`, `EXIT=0`.

- [ ] **Step 3: The whole gate**

```bash
w0-fmt feat/print-agent print-agent/src print-agent/tests | git apply
git diff --quiet || { git add print-agent/src print-agent/tests && git commit -m "style(print-agent): format" && git push; }
w0-build feat/print-agent 'mise run agent:lint && mise run agent:test && mise run agent:cups && mise run --skip-tools workflows:lint; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/print-agent \
  --title "feat(print-agent): taldro-print -- pairs, reports its CUPS queues and their media, prints each job once" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P3. The QL-700 status recorded on w0 (<paste the hex>; USB serial <serial>; /dev/usb/lp1 is root:lp 0660). A minimal IPP codec, CUPS queues, media from the QL status / IPP / CUPS default, print-once through the CUPS job name, media_changed on a swapped roll, backoff, revocation. CI job print-agent on w0 with a throwaway cupsd; release binaries (musl x86_64/aarch64) and ghcr.io/schaurian/taldro-print from the release workflow. Must-run: MT1 MT2 MT3 MT4 (all RED). Not run: MT5-MT12. Note: release assets and the ghcr package of a private repository are visible only to its members.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `print-agent/**` (no `target/`, no `dist/bin/`), `deploy/Dockerfile.print`, `.dockerignore`, `.gitignore` (only if Task 20 Step 2 changed it), `.github/workflows/{ci,release,print-agent}.yml`, `.mise.toml`, `scripts/mut-print-agent.sh`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/print-agent && git branch -D feat/print-agent
```

---

## Task 22: Web — THE wording table

**Files:**
- Create: `ui/web/src/routes/printers/printCopy.ts`, `ui/web/src/routes/printers/printCopy.test.ts`
- Branch: `feat/ui-printers` from `origin/main` with P1 merged: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/ui-printers -b feat/ui-printers origin/main`

**Interfaces:**

```ts
// ui/web/src/routes/printers/printCopy.ts — every id of decided question 32, plus:
export interface Stock { id: string; label: string; media: Media }
export const STOCKS: readonly Stock[]
export function reasonWords(reason: string | null | undefined): string
export function mediaLine(media: Media, source: MediaSource): string
export const PRINT_WORDS: readonly string[]   // every sentence, for the naming test
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/routes/printers/printCopy.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import * as copy from './printCopy'

describe('printCopy', () => {
  // Mutation (MW4): change one word of PRINT_SWITCH -> the first expectation fails.
  it('says exactly what the spec says', () => {
    expect(copy.PRINT_SWITCH).toBe('Print label')
    expect(copy.labelSent('Werkstatt')).toBe('Label sent to Werkstatt')
    expect(copy.waitingFor('Werkstatt')).toBe('Waiting for Werkstatt')
    expect(copy.notPrinted('out of labels')).toBe('Label not printed: out of labels')
    expect(copy.PRINT_AGAIN).toBe('Print again')
    expect(copy.sendTo('Werkstatt')).toBe('Send to Werkstatt')
    expect(copy.USE_PRINTER).toBe('Use this printer')
    expect(copy.TEST_PRINT).toBe('Test print')
    expect(copy.CANCEL).toBe('Cancel')
    expect(copy.CANCEL_ALL).toBe('Cancel all')
    expect(copy.REMOVE_AGENT).toBe('Remove agent')
    expect(copy.SHOW_NAME).toBe('Show name')
    expect(copy.LARGE).toBe('Large')
    expect(copy.ADD_PRINTER).toBe('Add printer')
    expect(copy.PRINTERS_TITLE).toBe('Printers')
  })

  it('writes the pairing command with or without the API address', () => {
    expect(copy.pairCommand('https://api.taldro.com', 'ABCD2345')).toBe('taldro-print pair https://api.taldro.com ABCD2345')
    expect(copy.pairCommand(null, 'ABCD2345')).toBe('taldro-print pair <api url> ABCD2345')
  })

  it('counts labels sent', () => {
    expect(copy.sentCount(1, 'Werkstatt')).toBe('1 label sent to Werkstatt')
    expect(copy.sentCount(3, 'Werkstatt')).toBe('3 labels sent to Werkstatt')
  })

  it('puts CUPS reasons into words and keeps the ones it does not know', () => {
    expect(copy.reasonWords('media-empty')).toBe('out of labels')
    expect(copy.reasonWords('offline')).toBe('the printer is offline')
    expect(copy.reasonWords('media_changed')).toBe('the labels kept changing')
    expect(copy.reasonWords('toner-low')).toBe('toner-low')
    expect(copy.reasonWords(null)).toBe('unknown')
  })

  it('describes media and where it was read', () => {
    expect(copy.mediaLine({ width_mm: 62, length_mm: null, kind: 'continuous' }, 'printer')).toBe(
      '62 mm continuous, read from the printer',
    )
    expect(copy.mediaLine({ width_mm: 29, length_mm: 90, kind: 'die_cut' }, 'manual')).toBe('29 × 90 mm, chosen here')
  })

  it('lists the spec’s stocks', () => {
    expect(copy.STOCKS.map((s) => s.label)).toEqual([
      'Brother DK 62 mm continuous',
      'Brother DK 29 × 90 mm',
      'Brother DK 12 mm continuous',
      'Dymo 11354, 57 × 32 mm',
      'Dymo 99012, 36 × 89 mm',
      'Dymo 99014, 54 × 101 mm',
      '12 mm tape',
      '19 mm tape',
      '24 mm tape',
    ])
  })
})
```

```bash
git add ui/web/src/routes/printers/printCopy.test.ts && git commit -m "test(ui): the label printing wording table" && git push -u origin feat/ui-printers
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/printers/printCopy.test.ts; echo "EXIT=$?"'
```

Expected: `Failed to resolve import "./printCopy"`, `EXIT=1`.

- [ ] **Step 2: The table**

Create `ui/web/src/routes/printers/printCopy.ts`:

```ts
/**
 * THE wording table of label printing (#420), for BOTH clients. Android's `PrintCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`) maps onto these ids one to
 * one and writes nothing of its own; `PrintCopyMappingTest.kt` asserts it. Decided question 32 of
 * docs/superpowers/plans/2026-09-28-label-printers.md is the source of every string here.
 */
import type { Media, MediaSource } from '@/api/types'

export const PRINT_SWITCH = 'Print label'
export const labelSent = (printer: string): string => `Label sent to ${printer}`
export const waitingFor = (printer: string): string => `Waiting for ${printer}`
export const notPrinted = (reason: string): string => `Label not printed: ${reason}`
export const PRINT_AGAIN = 'Print again'
export const sendTo = (printer: string): string => `Send to ${printer}`
export const sentCount = (n: number, printer: string): string =>
  n === 1 ? `1 label sent to ${printer}` : `${n} labels sent to ${printer}`

export const PRINTERS_TITLE = 'Printers'
export const PRINTERS_EMPTY =
  'No printers yet. taldro-print, a small program on a computer next to the printer, fetches the labels and hands them to CUPS.'
export const ADD_PRINTER = 'Add printer'
export const PAIRING_TITLE = 'Pairing code'
export const PAIRING_HELP =
  'Run this on the computer the printer is connected to. The code works once, for 10 minutes.'
export const pairCommand = (apiUrl: string | null | undefined, code: string): string =>
  `taldro-print pair ${apiUrl ?? '<api url>'} ${code}`
export const PAIRING_NO_URL = 'Replace <api url> with the address the taldro app uses.'
export const USE_PRINTER = 'Use this printer'
export const REMOVE_PRINTER = 'Remove printer'
export const REMOVE_AGENT = 'Remove agent'
export const DEFAULT_BADGE = 'Default'
export const MAKE_DEFAULT = 'Make default'
export const ONLINE = 'Online'
export const OFFLINE = 'Offline'
export const TEST_PRINT = 'Test print'
export const CONTENT_LABEL = 'On the label'
export const CONTENT_QR_AND_NUMBER = 'QR code and number'
export const CONTENT_QR_ONLY = 'QR code only'
export const CONTENT_NUMBER_ONLY = 'Number only'
export const SHOW_NAME = 'Show name'
export const LARGE = 'Large'
export const MEDIA_LABEL = 'Loaded labels'
export const MEDIA_QUESTION = 'Which labels are loaded?'
export const MEDIA_OTHER = 'Other size'
export const SOURCE_PRINTER = 'read from the printer'
export const SOURCE_CUPS = 'set in CUPS'
export const SOURCE_MANUAL = 'chosen here'
export const TOO_SMALL =
  'These labels are too small for a readable QR code. Choose Number only, or load larger labels.'
export const WAITING_JOBS = 'Waiting labels'
export const CANCEL = 'Cancel'
export const CANCEL_ALL = 'Cancel all'
export const QUEUE_FULL =
  '500 labels are already waiting for this printer. Cancel some, or bring the printer back online.'
export const SETUP_ON_WEB = 'Printers are set up in taldro on the web.'
export const OPEN_ON_WEB = 'Open printer settings'

const SOURCES: Record<MediaSource, string> = {
  printer: SOURCE_PRINTER,
  cups: SOURCE_CUPS,
  manual: SOURCE_MANUAL,
}

/** `62 mm continuous, read from the printer` / `29 × 90 mm, chosen here`. */
export function mediaLine(media: Media, source: MediaSource): string {
  const size =
    media.length_mm === null || media.length_mm === undefined
      ? `${media.width_mm} mm continuous`
      : `${media.width_mm} × ${media.length_mm} mm`
  return `${size}, ${SOURCES[source]}`
}

const REASONS: Record<string, string> = {
  'media-empty': 'out of labels',
  'media-jam': 'labels jammed',
  'cover-open': 'the cover is open',
  offline: 'the printer is offline',
  media_changed: 'the labels kept changing',
  label_too_small: 'the labels are too small',
}

/** A CUPS reason (without its severity) or a server reason, in words; unknown ones as they are. */
export function reasonWords(reason: string | null | undefined): string {
  if (reason === null || reason === undefined || reason === '') return 'unknown'
  return REASONS[reason] ?? reason
}

export interface Stock {
  id: string
  label: string
  media: Media
}

const roll = (w: number): Media => ({ width_mm: w, length_mm: null, kind: 'continuous' })
const die = (w: number, l: number): Media => ({ width_mm: w, length_mm: l, kind: 'die_cut' })

/** The spec's list for a printer that cannot say what is loaded (*Automatic label fit*, 3). */
export const STOCKS: readonly Stock[] = [
  { id: 'dk-62', label: 'Brother DK 62 mm continuous', media: roll(62) },
  { id: 'dk-29x90', label: 'Brother DK 29 × 90 mm', media: die(29, 90) },
  { id: 'dk-12', label: 'Brother DK 12 mm continuous', media: roll(12) },
  { id: 'dymo-11354', label: 'Dymo 11354, 57 × 32 mm', media: die(57, 32) },
  { id: 'dymo-99012', label: 'Dymo 99012, 36 × 89 mm', media: die(36, 89) },
  { id: 'dymo-99014', label: 'Dymo 99014, 54 × 101 mm', media: die(54, 101) },
  { id: 'tape-12', label: '12 mm tape', media: roll(12) },
  { id: 'tape-19', label: '19 mm tape', media: roll(19) },
  { id: 'tape-24', label: '24 mm tape', media: roll(24) },
]

/** Every sentence this feature can put on screen, for the naming test. */
export const PRINT_WORDS: readonly string[] = [
  PRINT_SWITCH, PRINT_AGAIN, PRINTERS_TITLE, PRINTERS_EMPTY, ADD_PRINTER, PAIRING_TITLE, PAIRING_HELP,
  PAIRING_NO_URL, USE_PRINTER, REMOVE_PRINTER, REMOVE_AGENT, DEFAULT_BADGE, MAKE_DEFAULT, ONLINE, OFFLINE,
  TEST_PRINT, CONTENT_LABEL, CONTENT_QR_AND_NUMBER, CONTENT_QR_ONLY, CONTENT_NUMBER_ONLY, SHOW_NAME, LARGE,
  MEDIA_LABEL, MEDIA_QUESTION, MEDIA_OTHER, TOO_SMALL, WAITING_JOBS, CANCEL, CANCEL_ALL, QUEUE_FULL,
  SETUP_ON_WEB, OPEN_ON_WEB, labelSent('X'), waitingFor('X'), notPrinted('x'), sendTo('X'),
]
```

(`Media` and `MediaSource` come from `@/api/types`, which Task 23 extends; until then `npm run typecheck` fails and the Vitest run below passes, because Vitest strips types.)

- [ ] **Step 3: See it pass**

```bash
git add ui/web/src/routes/printers/printCopy.ts && git commit -m "feat(ui): the label printing wording table" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/printers/printCopy.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=0`. If a repository test asserts that no user-visible string says "AI" or runs a naming check over every `*_WORDS` list (as `PLACE_WORDS` is used), add `PRINT_WORDS` to it; none of these strings names AI.

- [ ] **Step 4: The mutation**

MW4 (not must-run) as named on its test.

---

## Task 23: Web — types, query keys, hooks, the remembered switch, the notes

**Files:**
- Create: `ui/web/src/routes/printers/usePrinters.ts`, `ui/web/src/routes/printers/printPrefs.ts`, `ui/web/src/routes/printers/printPrefs.test.ts`, `ui/web/src/routes/printers/printNotes.ts`, `ui/web/src/routes/printers/printNotes.test.ts`
- Modify: `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts`
- Branch: `feat/ui-printers`

**Interfaces:**

```ts
// ui/web/src/api/types.ts
export type Media, MediaKind, MediaSource, LabelContent, Printer, PrinterAgent, AgentQueue, PrintersView,
             Pairing, PrintJob, PrintJobs, PrintRequest, PrintQueued, PrinterPatch, JobState
// ui/web/src/api/queryKeys.ts
qk.printers(inv) = ['printers', inv]; qk.printerJobs(inv, id) = ['printerJobs', inv, id]; qk.printJob(inv, job) = ['printJob', inv, job]
// ui/web/src/routes/printers/usePrinters.ts
export function usePrinters(inv: string): UseQueryResult<PrintersView, ApiError>
export function useDefaultPrinter(inv: string): Printer | null
export function usePrintItem(inv: string): UseMutationResult<PrintQueued, ApiError, { id: string; body?: PrintRequest }>
export function usePrintJob(inv: string, job: string | null): UseQueryResult<PrintJob, ApiError>
export function useCreatePairing(inv: string); useUsePrinter(inv: string); useUpdatePrinter(inv: string);
export function useDeletePrinter(inv: string); useDeleteAgent(inv: string); useTestPrint(inv: string);
export function usePrinterJobs(inv: string, id: string); useCancelJob(inv: string); useCancelAll(inv: string)
export function reasonOf(e: ApiError | null): string | null
// ui/web/src/routes/printers/printPrefs.ts
export const PRINT_ON_SAVE_KEY = 'taldro.printOnSave'
export function readPrintOnSave(): boolean | null; export function writePrintOnSave(on: boolean): void
export function usePrintOnSave(): readonly [boolean, (on: boolean) => void]
// ui/web/src/routes/printers/printNotes.ts
export const WAITING_AFTER_MS = 60_000
export interface PrintNote { job: string; printer: string; sentAt: number }
export function setNote(item: string, note: PrintNote): void; export function clearNote(item: string): void
export function useNote(item: string): PrintNote | null
export type NoteView = { kind: 'sent' | 'waiting' | 'failed'; text: string } | null
export function noteView(note: PrintNote, job: PrintJob | undefined, now: number): NoteView
```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/printers/printPrefs.test.ts`:

```ts
import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'

import { PRINT_ON_SAVE_KEY, readPrintOnSave, usePrintOnSave, writePrintOnSave } from './printPrefs'

afterEach(() => window.localStorage.clear())

describe('printPrefs', () => {
  it('is on until this browser says otherwise', () => {
    expect(readPrintOnSave()).toBeNull()
    const { result } = renderHook(() => usePrintOnSave())
    expect(result.current[0]).toBe(true)
  })

  // Mutation (MW8): `writePrintOnSave` does not write -> the second mount reads on again.
  it('remembers off across mounts', () => {
    const first = renderHook(() => usePrintOnSave())
    act(() => first.result.current[1](false))
    first.unmount()
    expect(window.localStorage.getItem(PRINT_ON_SAVE_KEY)).toBe('off')
    const second = renderHook(() => usePrintOnSave())
    expect(second.result.current[0]).toBe(false)
    writePrintOnSave(true)
    expect(readPrintOnSave()).toBe(true)
  })
})
```

Create `ui/web/src/routes/printers/printNotes.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import type { PrintJob } from '@/api/types'

import { WAITING_AFTER_MS, noteView } from './printNotes'

const note = { job: 'j1', printer: 'Werkstatt', sentAt: 1_000_000 }
const job = (over: Partial<PrintJob>): PrintJob => ({
  id: 'j1',
  printer_id: 'p1',
  printer_name: 'Werkstatt',
  item_id: 'i1',
  item_name: 'Drill',
  state: 'waiting',
  reason: null,
  created_at: '2026-09-28T10:00:00Z',
  sent_at: null,
  finished_at: null,
  ...over,
})

describe('noteView', () => {
  it('says the label was sent right after the save', () => {
    expect(noteView(note, undefined, note.sentAt)).toEqual({ kind: 'sent', text: 'Label sent to Werkstatt' })
    expect(noteView(note, job({ state: 'sent' }), note.sentAt + 5_000)?.text).toBe('Label sent to Werkstatt')
  })

  // Mutation (MW5): WAITING_AFTER_MS = Infinity -> a minute later it still says "sent".
  it('says Waiting for after a minute', () => {
    expect(noteView(note, job({}), note.sentAt + WAITING_AFTER_MS)).toEqual({
      kind: 'waiting',
      text: 'Waiting for Werkstatt',
    })
    expect(WAITING_AFTER_MS).toBe(60_000)
  })

  it('says why a label was not printed', () => {
    expect(noteView(note, job({ state: 'failed', reason: 'media-empty' }), note.sentAt)).toEqual({
      kind: 'failed',
      text: 'Label not printed: out of labels',
    })
  })

  it('goes away once printed or cancelled', () => {
    expect(noteView(note, job({ state: 'printed' }), note.sentAt)).toBeNull()
    expect(noteView(note, job({ state: 'cancelled' }), note.sentAt)).toBeNull()
  })
})
```

```bash
git add ui/web/src/routes/printers/printPrefs.test.ts ui/web/src/routes/printers/printNotes.test.ts
git commit -m "test(ui): the remembered switch and the job notes" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/printers; echo "EXIT=$?"'
```

Expected: `Failed to resolve import "./printPrefs"` and `"./printNotes"`, `EXIT=1`.

- [ ] **Step 2: Types and keys**

Append to `ui/web/src/api/types.ts`:

```ts
/** Label printers (#420). */
export type Media = S['Media']
export type MediaKind = S['MediaKind']
export type MediaSource = S['MediaSource']
export type LabelContent = S['LabelContent']
export type JobState = S['JobState']
export type Printer = S['Printer']
export type PrinterAgent = S['PrinterAgent']
export type AgentQueue = S['AgentQueue']
export type PrintersView = S['PrintersView']
export type Pairing = S['Pairing']
export type PrinterPatch = S['PrinterPatch']
export type PrintJob = S['PrintJob']
export type PrintJobs = S['PrintJobs']
export type PrintRequest = S['PrintRequest']
export type PrintQueued = S['PrintQueued']
```

In `ui/web/src/api/queryKeys.ts`, add to `qk` before `lookup`:

```ts
  /** An inventory's printers and agents (#420). */
  printers: (inv: string) => ['printers', inv] as const,
  /** One printer's waiting and recent jobs. */
  printerJobs: (inv: string, id: string) => ['printerJobs', inv, id] as const,
  /** One job, for the note after a save. */
  printJob: (inv: string, job: string) => ['printJob', inv, job] as const,
```

and in `contentKeys`, before `qk.trash(inv)`, add `['printers', inv], ['printerJobs', inv], ['printJob', inv],` with the comment `// Label printers: here for the REMOVAL half -- after a leave or a delete the API answers 404 for them.`

- [ ] **Step 3: Fixtures and the default handler**

Append to `ui/web/test/fixtures.ts`:

```ts
export const roll62: Media = { width_mm: 62, length_mm: null, kind: 'continuous' }

export function printer(over: Partial<Printer> = {}): Printer {
  return {
    id: '44444444-4444-7444-8444-000000000001',
    agent_id: '55555555-5555-7555-8555-000000000001',
    queue: 'QL700',
    name: 'Werkstatt',
    is_default: true,
    content: 'qr_and_number',
    show_name: true,
    media: roll62,
    media_source: 'printer',
    manual_media: null,
    online: true,
    fits: true,
    waiting: 0,
    ...over,
  }
}

export function printersView(printers: Printer[] = [], agents: PrintersView['agents'] = []): PrintersView {
  return { printers, agents, setup_url: null }
}

export function printJob(over: Partial<PrintJob> = {}): PrintJob {
  return {
    id: '66666666-6666-7666-8666-000000000001',
    printer_id: printer().id,
    printer_name: 'Werkstatt',
    item_id: null,
    item_name: null,
    state: 'waiting',
    reason: null,
    created_at: '2026-09-28T10:00:00Z',
    sent_at: null,
    finished_at: null,
    ...over,
  }
}
```

(adding `Media`, `Printer`, `PrintersView`, `PrintJob` to its type import from `@/api/types`), and to `handlers` in `ui/web/test/handlers.ts`, after the `inventories` handler:

```ts
  // Label printers (#420): no printer unless a test says so, so every existing form is unchanged.
  http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView())),
```

- [ ] **Step 4: Prefs, notes, hooks**

Create `ui/web/src/routes/printers/printPrefs.ts` — `ai/prefs.ts` with the name, the key and the doc changed:

```ts
import { useCallback, useSyncExternalStore } from 'react'

/**
 * Whether a new item's label is printed when it is saved (#420): the **Print label** switch's last
 * position in THIS browser (spec *Printing*: "the last choice remembered per device"). A per-browser
 * UI preference, as `ai/prefs.ts`'s is, and stored the same way: never a token, never server state,
 * every access behind a try/catch.
 */
export const PRINT_ON_SAVE_KEY = 'taldro.printOnSave'

const listeners = new Set<() => void>()

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange)
  return () => {
    listeners.delete(onChange)
  }
}

export function readPrintOnSave(): boolean | null {
  try {
    const raw = window.localStorage.getItem(PRINT_ON_SAVE_KEY)
    return raw === 'on' ? true : raw === 'off' ? false : null
  } catch {
    return null
  }
}

export function writePrintOnSave(on: boolean): void {
  try {
    window.localStorage.setItem(PRINT_ON_SAVE_KEY, on ? 'on' : 'off')
  } catch {
    // A browser that refuses to remember keeps the default; every reader is still told.
  }
  for (const onChange of [...listeners]) onChange()
}

/** `[on, setOn]`, ON by default (spec: "on by default"). */
export function usePrintOnSave(): readonly [boolean, (on: boolean) => void] {
  const stored = useSyncExternalStore(subscribe, readPrintOnSave, () => null)
  const set = useCallback((on: boolean) => writePrintOnSave(on), [])
  return [stored ?? true, set] as const
}
```

Create `ui/web/src/routes/printers/printNotes.ts`:

```ts
import { useSyncExternalStore } from 'react'

import type { PrintJob } from '@/api/types'

import { labelSent, notPrinted, reasonWords, waitingFor } from './printCopy'

/**
 * The note an item shows after it was saved with **Print label** on (#420, decided question 24):
 * in memory only -- never page storage -- keyed by item id. A reload forgets it; the printer's
 * settings page still lists the job.
 */
export const WAITING_AFTER_MS = 60_000

export interface PrintNote {
  job: string
  printer: string
  /** `Date.now()` when the print was answered. */
  sentAt: number
}

const notes = new Map<string, PrintNote>()
const listeners = new Set<() => void>()

function emit(): void {
  for (const l of [...listeners]) l()
}

export function setNote(item: string, note: PrintNote): void {
  notes.set(item, note)
  emit()
}

export function clearNote(item: string): void {
  if (notes.delete(item)) emit()
}

export function useNote(item: string): PrintNote | null {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l)
      return () => {
        listeners.delete(l)
      }
    },
    () => notes.get(item) ?? null,
    () => null,
  )
}

export type NoteView = { kind: 'sent' | 'waiting' | 'failed'; text: string } | null

/** What the note says now, or `null` once there is nothing to say. */
export function noteView(note: PrintNote, job: PrintJob | undefined, now: number): NoteView {
  const state = job?.state ?? 'waiting'
  if (state === 'printed' || state === 'cancelled') return null
  if (state === 'failed') return { kind: 'failed', text: notPrinted(reasonWords(job?.reason)) }
  if (now - note.sentAt >= WAITING_AFTER_MS) return { kind: 'waiting', text: waitingFor(note.printer) }
  return { kind: 'sent', text: labelSent(note.printer) }
}
```

Create `ui/web/src/routes/printers/usePrinters.ts`:

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type {
  Pairing,
  Printer,
  PrinterPatch,
  PrintersView,
  PrintJob,
  PrintJobs,
  PrintQueued,
  PrintRequest,
} from '@/api/types'

/** `details.reason` of a refusal, or null. */
export function reasonOf(e: ApiError | null | undefined): string | null {
  const d = e?.detail
  return typeof d === 'object' && d !== null && 'reason' in d && typeof d.reason === 'string' ? d.reason : null
}

export function usePrinters(inv: string): UseQueryResult<PrintersView, ApiError> {
  return useQuery<PrintersView, ApiError>({
    queryKey: qk.printers(inv),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}/printers', { params: { path: { inv } } })),
    staleTime: 30_000,
  })
}

/** The printer the New item switch prints on, or null when the inventory has none. */
export function useDefaultPrinter(inv: string): Printer | null {
  const { data } = usePrinters(inv)
  return data?.printers.find((p) => p.is_default) ?? null
}

function useInvalidatePrinters(inv: string): () => Promise<void> {
  const qc = useQueryClient()
  return async () => {
    await Promise.all([
      qc.invalidateQueries({ queryKey: qk.printers(inv) }),
      qc.invalidateQueries({ queryKey: ['printerJobs', inv] }),
    ])
  }
}

export function usePrintItem(
  inv: string,
): UseMutationResult<PrintQueued, ApiError, { id: string; body?: PrintRequest }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<PrintQueued, ApiError, { id: string; body?: PrintRequest }>({
    mutationFn: ({ id, body }) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/print', {
          params: { path: { inv, id } },
          body: body ?? {},
        }),
      ),
    onSuccess: refresh,
  })
}

/** Polled every 5 s while the job is waiting or being printed (decided question 24). */
export function usePrintJob(inv: string, job: string | null): UseQueryResult<PrintJob, ApiError> {
  return useQuery<PrintJob, ApiError>({
    queryKey: qk.printJob(inv, job ?? ''),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/print-jobs/{job}', { params: { path: { inv, job: job ?? '' } } })),
    enabled: job !== null,
    refetchInterval: (q) => (q.state.data?.state === 'waiting' || q.state.data?.state === 'sent' || q.state.data === undefined ? 5_000 : false),
  })
}

export function useCreatePairing(inv: string): UseMutationResult<Pairing, ApiError, void> {
  return useMutation<Pairing, ApiError, void>({
    mutationFn: () =>
      unwrap(api.POST('/api/v1/inventories/{inv}/printers/pairings', { params: { path: { inv } } })),
  })
}

export function useUsePrinter(inv: string): UseMutationResult<Printer, ApiError, { agent_id: string; queue: string }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<Printer, ApiError, { agent_id: string; queue: string }>({
    mutationFn: (body) => unwrap(api.POST('/api/v1/inventories/{inv}/printers', { params: { path: { inv } }, body })),
    onSuccess: refresh,
  })
}

export function useUpdatePrinter(inv: string): UseMutationResult<Printer, ApiError, { id: string; patch: PrinterPatch }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<Printer, ApiError, { id: string; patch: PrinterPatch }>({
    mutationFn: ({ id, patch }) =>
      unwrap(api.PATCH('/api/v1/inventories/{inv}/printers/{id}', { params: { path: { inv, id } }, body: patch })),
    onSuccess: refresh,
  })
}

export function useDeletePrinter(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrap(api.DELETE('/api/v1/inventories/{inv}/printers/{id}', { params: { path: { inv, id } } }))
    },
    onSuccess: refresh,
  })
}

export function useDeleteAgent(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrap(api.DELETE('/api/v1/inventories/{inv}/printer-agents/{id}', { params: { path: { inv, id } } }))
    },
    onSuccess: refresh,
  })
}

export function useTestPrint(inv: string): UseMutationResult<PrintJob, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<PrintJob, ApiError, string>({
    mutationFn: (id) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/printers/{id}/test', { params: { path: { inv, id } } })),
    onSuccess: refresh,
  })
}

export function usePrinterJobs(inv: string, id: string): UseQueryResult<PrintJobs, ApiError> {
  return useQuery<PrintJobs, ApiError>({
    queryKey: qk.printerJobs(inv, id),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/printers/{id}/jobs', { params: { path: { inv, id } } })),
    refetchInterval: 10_000,
  })
}

export function useCancelJob(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (job) => {
      await unwrap(api.DELETE('/api/v1/inventories/{inv}/print-jobs/{job}', { params: { path: { inv, job } } }))
    },
    onSuccess: refresh,
  })
}

export function useCancelAll(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrap(api.DELETE('/api/v1/inventories/{inv}/printers/{id}/jobs', { params: { path: { inv, id } } }))
    },
    onSuccess: refresh,
  })
}
```

If `unwrap` cannot take a `DELETE` whose success has no body, follow how `useLabels.ts`'s neighbours delete (e.g. the trash hooks) instead.

- [ ] **Step 5: See them pass, and the types check**

```bash
git add ui/web/src/api/types.ts ui/web/src/api/queryKeys.ts ui/web/test/handlers.ts ui/web/test/fixtures.ts ui/web/src/routes/printers/printPrefs.ts ui/web/src/routes/printers/printNotes.ts ui/web/src/routes/printers/usePrinters.ts
git commit -m "feat(ui): printer types, keys, hooks, the remembered switch, in-memory notes" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/printers src/api/queryKeys.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 24: Web — the Printers page

**Files:**
- Create: `ui/web/src/routes/printers/PrintersPage.tsx`, `ui/web/src/routes/printers/PrintersPage.test.tsx`, `ui/web/src/routes/printers/routes.tsx`, `ui/web/src/styles/printers.css`
- Modify: `ui/web/src/router.tsx`, `ui/web/src/routes/inventories/SettingsPage.tsx`
- Branch: `feat/ui-printers`

**Interfaces:**

```tsx
export function PrintersPage(): JSX.Element                         // /inv/$inv/printers
export function printerRoutes<TParent extends AnyRoute>(parent: TParent): readonly [AnyRoute]
```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/printers/PrintersPage.test.tsx`:

```tsx
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary } from '@/api/types'
import { inventory, printer, printJob, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import * as copy from './printCopy'
import { PrintersPage } from './PrintersPage'

function mount(node: ReactNode, inv: InventorySummary = inventory) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: inv, caps: caps(inv.role) }}>{node}</InventoryContext.Provider>,
  )
}

const agent = {
  id: '55555555-5555-7555-8555-000000000001',
  name: 'werkstatt-pi',
  version: '0.18.0',
  online: true,
  last_seen_at: '2026-09-28T10:00:00Z',
  queues: [
    { queue: 'QL700', make_model: 'Brother QL-700', media: null, media_source: null, printer_id: printer().id },
    { queue: 'Dymo', make_model: 'DYMO LabelWriter 450', media: null, media_source: null, printer_id: null },
  ],
}

describe('PrintersPage', () => {
  it('shows the pairing code and the command to run', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/printers/pairings`, () =>
        HttpResponse.json({ code: 'ABCD2345', expires_at: '2026-09-28T10:10:00Z', api_url: 'https://api.taldro.com' }, { status: 201 }),
      ),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.PRINTERS_EMPTY)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: copy.ADD_PRINTER }))
    expect(await screen.findByText('taldro-print pair https://api.taldro.com ABCD2345')).toBeInTheDocument()
    expect(screen.getByText(copy.PAIRING_HELP)).toBeInTheDocument()
  })

  it('offers a reported queue and uses it', async () => {
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer()], [agent]))),
      http.post(`${base}/inventories/:inv/printers`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(printer({ id: 'x', queue: 'Dymo', name: 'Dymo', is_default: false }), { status: 201 })
      }),
    )
    await mount(<PrintersPage />)
    const dymo = await screen.findByTestId('printers.queue.Dymo')
    await userEvent.click(within(dymo).getByRole('button', { name: copy.USE_PRINTER }))
    expect(bodies).toEqual([{ agent_id: agent.id, queue: 'Dymo' }])
    expect(within(await screen.findByTestId(`printers.printer.${printer().id}`)).getByText('62 mm continuous, read from the printer')).toBeInTheDocument()
  })

  it('asks which labels are loaded when nothing says, and says when they are too small', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer({ media: null, media_source: null, fits: false })], [agent])),
      ),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.MEDIA_QUESTION)).toBeInTheDocument()
  })

  it('says when the loaded labels are too small', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer({ media: { width_mm: 12, length_mm: null, kind: 'continuous' }, fits: false })], [agent])),
      ),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.TOO_SMALL)).toBeInTheDocument()
  })

  it('lists waiting labels with Cancel and Cancel all', async () => {
    const cancelled: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer({ waiting: 1 })], [agent]))),
      http.get(`${base}/inventories/:inv/printers/:id/jobs`, () =>
        HttpResponse.json({ jobs: [printJob({ item_name: 'Drill' })] }),
      ),
      http.delete(`${base}/inventories/:inv/print-jobs/:job`, ({ params }) => {
        cancelled.push(String(params.job))
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await mount(<PrintersPage />)
    expect(await screen.findByText(copy.WAITING_JOBS)).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('button', { name: copy.CANCEL }))
    expect(cancelled).toEqual([printJob().id])
    expect(screen.getByRole('button', { name: copy.CANCEL_ALL })).toBeInTheDocument()
  })

  // Mutation (MW3, must-run): `caps.admin` -> `caps.write` in PrintersPage -> the editor sees Add
  // printer and the `toBeNull` fails. The page is the only place these controls exist.
  it('an editor sees the printers but cannot add one', async () => {
    server.use(http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer()], [agent]))))
    await mount(<PrintersPage />, { ...inventory, role: 'editor' })
    expect(await screen.findByTestId(`printers.printer.${printer().id}`)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: copy.ADD_PRINTER })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.USE_PRINTER })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.REMOVE_AGENT })).toBeNull()
    expect(screen.queryByRole('button', { name: copy.TEST_PRINT })).toBeNull()
  })
})
```

```bash
git add ui/web/src/routes/printers/PrintersPage.test.tsx && git commit -m "test(ui): the Printers page" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/printers/PrintersPage.test.tsx; echo "EXIT=$?"'
```

Expected: `Failed to resolve import "./PrintersPage"`, `EXIT=1`.

- [ ] **Step 2: The page**

Create `ui/web/src/routes/printers/PrintersPage.tsx`:

```tsx
import { Badge, Button, Code, Group, Paper, Select, Stack, Switch, Text, TextInput, Title } from '@mantine/core'
import { useState } from 'react'

import { useInventory } from '@/api/roles'
import type { LabelContent, Media, Printer, PrinterAgent } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'

import * as copy from './printCopy'
import {
  reasonOf,
  useCancelAll,
  useCancelJob,
  useCreatePairing,
  useDeleteAgent,
  useDeletePrinter,
  usePrinterJobs,
  usePrinters,
  useTestPrint,
  useUpdatePrinter,
  useUsePrinter,
} from './usePrinters'

/**
 * Inventory settings › Printers (#420): pairing, the agents and their queues, the printers with
 * their media and settings, waiting labels. Owners manage; every member may look (decided question 26).
 */
export function PrintersPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const view = usePrinters(inv)
  const owner = caps.admin
  const pairing = useCreatePairing(inv)
  const printers = view.data?.printers ?? []
  const agents = view.data?.agents ?? []

  return (
    <Stack gap="md" maw={760} mx="auto" w="100%">
      <Title order={1} tabIndex={-1}>
        {copy.PRINTERS_TITLE}
      </Title>
      <ErrorBanner error={view.error ?? pairing.error} />
      {printers.length === 0 && agents.length === 0 && view.isSuccess ? <Text>{copy.PRINTERS_EMPTY}</Text> : null}
      {owner ? (
        <Group>
          <Button onClick={() => pairing.mutate()} loading={pairing.isPending}>
            {copy.ADD_PRINTER}
          </Button>
        </Group>
      ) : null}
      {owner && pairing.data ? (
        <Paper withBorder p="md" data-testid="printers.pairing">
          <Title order={2} fz="lg">
            {copy.PAIRING_TITLE}
          </Title>
          <Text>{copy.PAIRING_HELP}</Text>
          <Code block>{copy.pairCommand(pairing.data.api_url, pairing.data.code)}</Code>
          {pairing.data.api_url ? null : <Text c="dimmed">{copy.PAIRING_NO_URL}</Text>}
        </Paper>
      ) : null}
      {printers.map((p) => (
        <PrinterCard key={p.id} printer={p} inv={inv} owner={owner} />
      ))}
      {agents.map((a) => (
        <AgentCard key={a.id} agent={a} inv={inv} owner={owner} />
      ))}
    </Stack>
  )
}

const CONTENTS: { value: LabelContent; label: string }[] = [
  { value: 'qr_and_number', label: copy.CONTENT_QR_AND_NUMBER },
  { value: 'qr_only', label: copy.CONTENT_QR_ONLY },
  { value: 'number_only', label: copy.CONTENT_NUMBER_ONLY },
]

function PrinterCard({ printer: p, inv, owner }: { printer: Printer; inv: string; owner: boolean }) {
  const update = useUpdatePrinter(inv)
  const remove = useDeletePrinter(inv)
  const test = useTestPrint(inv)
  const [name, setName] = useState(p.name)
  const patch = (body: Parameters<typeof update.mutate>[0]['patch']) => update.mutate({ id: p.id, patch: body })
  return (
    <Paper withBorder p="md" data-testid={`printers.printer.${p.id}`}>
      <Stack gap="xs">
        <Group justify="space-between">
          <Group gap="xs">
            <Title order={2} fz="lg">
              {p.name}
            </Title>
            {p.is_default ? <Badge>{copy.DEFAULT_BADGE}</Badge> : null}
            <Badge color={p.online ? 'teal' : 'gray'} variant="dot">
              {p.online ? copy.ONLINE : copy.OFFLINE}
            </Badge>
          </Group>
          {owner && !p.is_default ? (
            <Button variant="subtle" onClick={() => patch({ is_default: true })}>
              {copy.MAKE_DEFAULT}
            </Button>
          ) : null}
        </Group>
        <ErrorBanner error={update.error ?? remove.error ?? test.error} />
        {test.error && reasonOf(test.error) === 'print_queue_full' ? <Text c="red">{copy.QUEUE_FULL}</Text> : null}
        <Text>
          {copy.MEDIA_LABEL}: {p.media && p.media_source ? copy.mediaLine(p.media, p.media_source) : copy.MEDIA_QUESTION}
        </Text>
        {owner && (p.media === null || p.media_source === 'manual') ? (
          <MediaChoice value={p.manual_media ?? null} onChange={(m) => patch({ manual_media: m })} />
        ) : null}
        {p.media && !p.fits ? <Text c="red">{copy.TOO_SMALL}</Text> : null}
        {owner ? (
          <>
            <TextInput label="Name" value={name} maxLength={100} onChange={(e) => setName(e.target.value)} onBlur={() => name.trim() !== p.name && patch({ name: name.trim() })} />
            <Select label={copy.CONTENT_LABEL} data={CONTENTS} value={p.content} allowDeselect={false} onChange={(v) => v && patch({ content: v as LabelContent })} />
            <Switch label={copy.SHOW_NAME} checked={p.show_name} onChange={(e) => patch({ show_name: e.currentTarget.checked })} />
            <Group>
              <Button variant="default" onClick={() => test.mutate(p.id)} loading={test.isPending} disabled={!p.fits}>
                {copy.TEST_PRINT}
              </Button>
              <Button variant="subtle" color="red" onClick={() => remove.mutate(p.id)}>
                {copy.REMOVE_PRINTER}
              </Button>
            </Group>
          </>
        ) : null}
        {p.waiting > 0 ? <Jobs inv={inv} printer={p.id} owner={owner} /> : null}
      </Stack>
    </Paper>
  )
}

function MediaChoice({ value, onChange }: { value: Media | null; onChange: (m: Media | null) => void }) {
  const current = copy.STOCKS.find((s) => value !== null && s.media.width_mm === value.width_mm && s.media.length_mm === value.length_mm)
  return (
    <Select
      label={copy.MEDIA_QUESTION}
      data={copy.STOCKS.map((s) => ({ value: s.id, label: s.label }))}
      value={current?.id ?? null}
      placeholder={copy.MEDIA_OTHER}
      clearable
      onChange={(id) => onChange(copy.STOCKS.find((s) => s.id === id)?.media ?? null)}
    />
  )
}

function Jobs({ inv, printer, owner }: { inv: string; printer: string; owner: boolean }) {
  const jobs = usePrinterJobs(inv, printer)
  const cancel = useCancelJob(inv)
  const all = useCancelAll(inv)
  const waiting = (jobs.data?.jobs ?? []).filter((j) => j.state === 'waiting')
  if (waiting.length === 0) return null
  return (
    <Stack gap="xs" data-testid={`printers.jobs.${printer}`}>
      <Group justify="space-between">
        <Title order={3} fz="md">
          {copy.WAITING_JOBS}
        </Title>
        {owner ? (
          <Button variant="subtle" onClick={() => all.mutate(printer)}>
            {copy.CANCEL_ALL}
          </Button>
        ) : null}
      </Group>
      {waiting.map((j) => (
        <Group key={j.id} justify="space-between">
          <Text>{j.item_name ?? copy.TEST_PRINT}</Text>
          <Button variant="subtle" size="xs" onClick={() => cancel.mutate(j.id)}>
            {copy.CANCEL}
          </Button>
        </Group>
      ))}
    </Stack>
  )
}

function AgentCard({ agent, inv, owner }: { agent: PrinterAgent; inv: string; owner: boolean }) {
  const use = useUsePrinter(inv)
  const remove = useDeleteAgent(inv)
  return (
    <Paper withBorder p="md" data-testid={`printers.agent.${agent.id}`}>
      <Stack gap="xs">
        <Group justify="space-between">
          <Text fw={600}>
            {agent.name} · taldro-print {agent.version}
          </Text>
          <Badge color={agent.online ? 'teal' : 'gray'} variant="dot">
            {agent.online ? copy.ONLINE : copy.OFFLINE}
          </Badge>
        </Group>
        <ErrorBanner error={use.error ?? remove.error} />
        {agent.queues
          .filter((q) => q.printer_id === null)
          .map((q) => (
            <Group key={q.queue} justify="space-between" data-testid={`printers.queue.${q.queue}`}>
              <Text>
                {q.queue}
                {q.make_model ? ` · ${q.make_model}` : ''}
              </Text>
              {owner ? (
                <Button variant="default" size="xs" onClick={() => use.mutate({ agent_id: agent.id, queue: q.queue })}>
                  {copy.USE_PRINTER}
                </Button>
              ) : null}
            </Group>
          ))}
        {owner ? (
          <Group>
            <Button variant="subtle" color="red" onClick={() => remove.mutate(agent.id)}>
              {copy.REMOVE_AGENT}
            </Button>
          </Group>
        ) : null}
      </Stack>
    </Paper>
  )
}
```

Create `ui/web/src/routes/printers/routes.tsx`:

```tsx
import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import '@/styles/printers.css'

import { PrintersPage } from './PrintersPage'

/** `/inv/$inv/printers` (#420): under the inventory route, which supplies the caps. */
export function printerRoutes<TParent extends AnyRoute>(parent: TParent) {
  return [createRoute({ getParentRoute: () => parent, path: '/printers', component: PrintersPage })] as const
}
```

Create `ui/web/src/styles/printers.css` with one rule the page may use (`[data-testid^='printers.pairing'] pre { white-space: pre-wrap; word-break: break-all; }`) — the command must wrap on a phone.

In `ui/web/src/router.tsx`, import `printerRoutes` from `@/routes/printers/routes` and add `...printerRoutes(inventoryRoute),` after `...labelRoutes(inventoryRoute),`.

In `ui/web/src/routes/inventories/SettingsPage.tsx`, inside the owner's settings (after the section whose title renders at line ~115), add a section:

```tsx
        <Paper withBorder p="md">
          <Group justify="space-between">
            <Title order={2} fz="lg">
              {PRINTERS_TITLE}
            </Title>
            <Anchor component={Link} to="/inv/$inv/printers" params={{ inv: inventory.id }}>
              {PRINTERS_TITLE}
            </Anchor>
          </Group>
        </Paper>
```

importing `PRINTERS_TITLE` from `@/routes/printers/printCopy` and `Link` from `@tanstack/react-router` (use the page's existing `Paper`/`Group`/`Anchor` imports; `SettingsPage.test.tsx` keeps passing — if it snapshots the section list, add the new one).

- [ ] **Step 3: See them pass**

```bash
git add ui/web/src/routes/printers/PrintersPage.tsx ui/web/src/routes/printers/routes.tsx ui/web/src/styles/printers.css ui/web/src/router.tsx ui/web/src/routes/inventories/SettingsPage.tsx
git commit -m "feat(ui): the Printers page -- pairing, queues, media, settings, waiting labels" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/printers src/routes/inventories src/router; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The mutation**

MW3 is must-run (Task 27).

---

## Task 25: Web — the switch, the print after the save, the note

**Files:**
- Create: `ui/web/src/routes/printers/PrintSwitch.tsx`, `ui/web/src/routes/printers/PrintNote.tsx`, `ui/web/src/routes/items/NewPage.print.test.tsx`, `ui/web/src/routes/items/DetailPage.print.test.tsx`
- Modify: `ui/web/src/routes/items/NewPage.tsx`, `ui/web/src/routes/items/DetailPage.tsx`
- Branch: `feat/ui-printers`

**Interfaces:**

```tsx
export function PrintSwitch({ inv }: { inv: string }): JSX.Element | null   // reads usePrintOnSave itself
export function PrintNote({ inv, item }: { inv: string; item: string }): JSX.Element | null
```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/routes/items/NewPage.print.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import { NewPage } from '@/routes/items/NewPage'
import { PRINT_SWITCH } from '@/routes/printers/printCopy'
import { writePrintOnSave } from '@/routes/printers/printPrefs'
import { inventory, item, printJob, printer, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const MADE = item(999)

function withPrinter(prints: unknown[]) {
  server.use(
    http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer()]))),
    http.post(`${base}/inventories/:inv/items`, () => HttpResponse.json(MADE, { status: 201 })),
    http.post(`${base}/inventories/:inv/items/:id/print`, async ({ request, params }) => {
      prints.push({ id: params.id, body: await request.json() })
      return HttpResponse.json({ job: printJob({ item_id: MADE.id }) }, { status: 202 })
    }),
  )
}

async function mountAndSave() {
  await renderWithRouter(
    <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
      <NewPage />
    </InventoryContext.Provider>,
  )
  await userEvent.type(await screen.findByLabelText(/^name/i), 'Akkuschrauber')
}

afterEach(() => window.localStorage.clear())

describe('NewPage and label printers', () => {
  // Mutation (MW1, must-run): `printers.length > 0` -> `true` in PrintSwitch -> the switch shows
  // for an inventory without printers and `toBeNull` fails. The switch is the only print control
  // on the form.
  it('shows no switch when the inventory has no printer', async () => {
    await mountAndSave()
    expect(screen.queryByRole('switch', { name: PRINT_SWITCH })).toBeNull()
  })

  it('prints after the save when the switch is on, which it is by default', async () => {
    const prints: unknown[] = []
    withPrinter(prints)
    await mountAndSave()
    expect(await screen.findByRole('switch', { name: PRINT_SWITCH })).toBeChecked()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    expect(prints).toEqual([{ id: MADE.id, body: {} }])
  })

  // Mutation (MW2, must-run): `if (printOn)` -> `if (true)` in NewPage's onSuccess -> a print is
  // posted with the switch off and `toEqual([])` fails. Nothing else stands between a save and a
  // print.
  it('prints nothing when the switch is off', async () => {
    const prints: unknown[] = []
    withPrinter(prints)
    writePrintOnSave(false)
    await mountAndSave()
    expect(await screen.findByRole('switch', { name: PRINT_SWITCH })).not.toBeChecked()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await screen.findByText(`${MADE.name} created.`)
    expect(prints).toEqual([])
  })

  it('never lets a failed print undo the save', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer()]))),
      http.post(`${base}/inventories/:inv/items`, () => HttpResponse.json(MADE, { status: 201 })),
      http.post(`${base}/inventories/:inv/items/:id/print`, () =>
        HttpResponse.json({ error: { code: 'conflict', message: 'm', details: { reason: 'label_too_small' }, request_id: 'r' } }, { status: 409 }),
      ),
    )
    await mountAndSave()
    await userEvent.click(await screen.findByRole('button', { name: /create item/i }))
    expect(await screen.findByText(`${MADE.name} created.`)).toBeInTheDocument()
  })
})
```

Create `ui/web/src/routes/items/DetailPage.print.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { PRINT_AGAIN, labelSent } from '@/routes/printers/printCopy'
import { PrintNote } from '@/routes/printers/PrintNote'
import { clearNote, setNote } from '@/routes/printers/printNotes'
import { printJob } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const INV = '11111111-1111-7111-8111-000000000001'
const ITEM = '22222222-2222-7222-8222-000000000001'

afterEach(() => clearNote(ITEM))

describe('PrintNote', () => {
  it('says the label was sent', async () => {
    server.use(http.get(`${base}/inventories/:inv/print-jobs/:job`, () => HttpResponse.json(printJob())))
    setNote(ITEM, { job: printJob().id, printer: 'Werkstatt', sentAt: Date.now() })
    await renderWithRouter(<PrintNote inv={INV} item={ITEM} />)
    expect(await screen.findByText(labelSent('Werkstatt'))).toBeInTheDocument()
  })

  // Mutation (MW6): `onPrintAgain` calls nothing -> no second POST and `toHaveLength(1)` fails.
  it('Print again sends a new job', async () => {
    const posts: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/print-jobs/:job`, () =>
        HttpResponse.json(printJob({ state: 'failed', reason: 'media-empty' })),
      ),
      http.post(`${base}/inventories/:inv/items/:id/print`, ({ params }) => {
        posts.push(params.id)
        return HttpResponse.json({ job: printJob({ id: 'next' }) }, { status: 202 })
      }),
    )
    setNote(ITEM, { job: printJob().id, printer: 'Werkstatt', sentAt: Date.now() })
    await renderWithRouter(<PrintNote inv={INV} item={ITEM} />)
    expect(await screen.findByText('Label not printed: out of labels')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: PRINT_AGAIN }))
    expect(posts).toHaveLength(1)
  })
})
```

```bash
git add ui/web/src/routes/items/NewPage.print.test.tsx ui/web/src/routes/items/DetailPage.print.test.tsx
git commit -m "test(ui): the Print label switch and the note" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/items/NewPage.print.test.tsx src/routes/items/DetailPage.print.test.tsx; echo "EXIT=$?"'
```

Expected: `Failed to resolve import "@/routes/printers/PrintNote"`; the NewPage tests fail finding the switch, `EXIT=1`.

- [ ] **Step 2: The switch and the note**

Create `ui/web/src/routes/printers/PrintSwitch.tsx`:

```tsx
import { Switch } from '@mantine/core'

import { PRINT_SWITCH } from './printCopy'
import { usePrintOnSave } from './printPrefs'
import { usePrinters } from './usePrinters'

/** **Print label** on New item: only when the inventory has a printer (spec *Printing*). */
export function PrintSwitch({ inv, disabled }: { inv: string; disabled?: boolean }) {
  const printers = usePrinters(inv).data?.printers ?? []
  const [on, setOn] = usePrintOnSave()
  if (!(printers.length > 0)) return null
  return (
    <Switch
      label={PRINT_SWITCH}
      checked={on}
      disabled={disabled}
      onChange={(e) => setOn(e.currentTarget.checked)}
      data-testid="new.printLabel"
    />
  )
}
```

Create `ui/web/src/routes/printers/PrintNote.tsx`:

```tsx
import { Alert, Button, Group, Text } from '@mantine/core'
import { useEffect, useState } from 'react'

import { PRINT_AGAIN } from './printCopy'
import { clearNote, noteView, setNote, useNote } from './printNotes'
import { usePrintItem, usePrintJob } from './usePrinters'

/** The note under an item saved with **Print label** on (decided question 24). */
export function PrintNote({ inv, item }: { inv: string; item: string }) {
  const note = useNote(item)
  const job = usePrintJob(inv, note?.job ?? null)
  const print = usePrintItem(inv)
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 5_000)
    return () => window.clearInterval(t)
  }, [])
  if (note === null) return null
  const view = noteView(note, job.data, now)
  if (view === null) return null
  const onPrintAgain = () =>
    print.mutate(
      { id: item, body: { printer_id: job.data?.printer_id } },
      { onSuccess: (r) => setNote(item, { job: r.job.id, printer: r.job.printer_name, sentAt: Date.now() }) },
    )
  return (
    <Alert color={view.kind === 'failed' ? 'red' : 'gray'} data-testid="item.printNote">
      <Group justify="space-between">
        <Text>{view.text}</Text>
        {view.kind === 'failed' ? (
          <Group gap="xs">
            <Button size="xs" onClick={onPrintAgain} loading={print.isPending}>
              {PRINT_AGAIN}
            </Button>
            <Button size="xs" variant="subtle" onClick={() => clearNote(item)} aria-label="Dismiss">
              ×
            </Button>
          </Group>
        ) : null}
      </Group>
    </Alert>
  )
}
```

- [ ] **Step 3: The form and the detail page**

In `ui/web/src/routes/items/NewPage.tsx`: import `PrintSwitch`, `usePrintOnSave`, `useDefaultPrinter`, `usePrintItem`, `setNote`. In `NewItemForm`, beside `const create = useCreateItem(inv)`:

```tsx
  const [printOn] = usePrintOnSave()
  const defaultPrinter = useDefaultPrinter(inv)
  const printItem = usePrintItem(inv)
```

In the submit's `onSuccess`, after `toast(\`${made.name} created.\`)`:

```tsx
              // A second request: the save never depends on the printer (spec *Printing*). A
              // refusal is not the save's failure; the note on the item says what happened.
              if (printOn && defaultPrinter !== null) {
                printItem.mutate(
                  { id: made.id },
                  {
                    onSuccess: (r) => setNote(made.id, { job: r.job.id, printer: r.job.printer_name, sentAt: Date.now() }),
                  },
                )
              }
```

and render the switch just above the `<Group>` with the submit button:

```tsx
          <PrintSwitch inv={inv} disabled={create.isPending} />
```

In `ui/web/src/routes/items/DetailPage.tsx`, render `<PrintNote inv={inv} item={id} />` directly under the page title (the item's id and inventory are already in scope there as `id` and `inv`; use the names the page uses).

- [ ] **Step 4: See them pass**

```bash
git add ui/web/src/routes/printers/PrintSwitch.tsx ui/web/src/routes/printers/PrintNote.tsx ui/web/src/routes/items/NewPage.tsx ui/web/src/routes/items/DetailPage.tsx
git commit -m "feat(ui): Print label on New item, the note and Print again on the item" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/items src/routes/printers; echo "EXIT=$?"'
```

Expected `EXIT=0`, the existing `NewPage.test.tsx` and `DetailPage.test.tsx` unchanged and green (the default handler answers no printers).

- [ ] **Step 5: The mutations**

MW1 and MW2 are must-run (Task 27). MW5 and MW6 as named on their tests; MW8 on `printPrefs.test.ts`.

---

## Task 26: Web — Send to on the Labels page

**Files:**
- Create: `ui/web/src/routes/printers/SendToPanel.tsx`, `ui/web/src/routes/printers/SendToPanel.test.tsx`
- Modify: `ui/web/src/routes/labels/LabelsPage.tsx`
- Branch: `feat/ui-printers`

**Interfaces:**

```tsx
export function SendToPanel({ inv, items }: { inv: string; items: string[] }): JSX.Element | null
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/routes/printers/SendToPanel.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { printJob, printer, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import * as copy from './printCopy'
import { SendToPanel } from './SendToPanel'

const INV = '11111111-1111-7111-8111-000000000001'

describe('SendToPanel', () => {
  it('is not there without a printer', async () => {
    await renderWithRouter(<SendToPanel inv={INV} items={['a']} />)
    expect(screen.queryByRole('button', { name: copy.sendTo('Werkstatt') })).toBeNull()
  })

  // Mutation (MW7): drop `show_name: showName` from the body -> the posted body lacks it and
  // `toEqual` fails.
  it('sends the one-off choices', async () => {
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () => HttpResponse.json(printersView([printer()]))),
      http.post(`${base}/inventories/:inv/items/:id/print`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json({ job: printJob() }, { status: 202 })
      }),
    )
    await renderWithRouter(<SendToPanel inv={INV} items={['a', 'b']} />)
    await userEvent.click(await screen.findByRole('switch', { name: copy.SHOW_NAME }))
    await userEvent.click(screen.getByRole('switch', { name: copy.LARGE }))
    await userEvent.click(screen.getByRole('button', { name: copy.sendTo('Werkstatt') }))
    expect(await screen.findByText(copy.sentCount(2, 'Werkstatt'))).toBeInTheDocument()
    const expected = { printer_id: printer().id, content: 'qr_and_number', show_name: false, large: true }
    expect(bodies).toEqual([expected, expected])
  })
})
```

```bash
git add ui/web/src/routes/printers/SendToPanel.test.tsx && git commit -m "test(ui): Send to beside the A4 sheet" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run test -- src/routes/printers/SendToPanel.test.tsx; echo "EXIT=$?"'
```

Expected: `Failed to resolve import "./SendToPanel"`, `EXIT=1`.

- [ ] **Step 2: The panel**

Create `ui/web/src/routes/printers/SendToPanel.tsx`:

```tsx
import { Button, Group, Paper, Select, Stack, Switch, Text } from '@mantine/core'
import { useState } from 'react'

import type { LabelContent } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'

import * as copy from './printCopy'
import { reasonOf, usePrintItem, usePrinters } from './usePrinters'

/**
 * **Send to <printer>** beside the A4 sheet (decided question 23): one `print` per item on the
 * chosen printer, with this print's content, **Show name** and **Large**.
 */
export function SendToPanel({ inv, items }: { inv: string; items: string[] }) {
  const printers = usePrinters(inv).data?.printers ?? []
  const print = usePrintItem(inv)
  const initial = printers.find((p) => p.is_default) ?? printers[0]
  const [printerId, setPrinterId] = useState<string | null>(null)
  const chosen = printers.find((p) => p.id === printerId) ?? initial
  const [content, setContent] = useState<LabelContent | null>(null)
  const [showName, setShowName] = useState<boolean | null>(null)
  const [large, setLarge] = useState(false)
  const [sent, setSent] = useState<number | null>(null)
  if (chosen === undefined) return null
  const send = async () => {
    let n = 0
    for (const id of items) {
      await print.mutateAsync({
        id,
        body: {
          printer_id: chosen.id,
          content: content ?? chosen.content,
          show_name: showName ?? chosen.show_name,
          large,
        },
      })
      n += 1
      setSent(n)
    }
  }
  return (
    <Paper withBorder p="md" className="taldro-print-hidden" data-testid="labels.sendTo">
      <Stack gap="xs">
        {printers.length > 1 ? (
          <Select data={printers.map((p) => ({ value: p.id, label: p.name }))} value={chosen.id} allowDeselect={false} onChange={setPrinterId} />
        ) : null}
        <Select
          label={copy.CONTENT_LABEL}
          data={[
            { value: 'qr_and_number', label: copy.CONTENT_QR_AND_NUMBER },
            { value: 'qr_only', label: copy.CONTENT_QR_ONLY },
            { value: 'number_only', label: copy.CONTENT_NUMBER_ONLY },
          ]}
          value={content ?? chosen.content}
          allowDeselect={false}
          onChange={(v) => v && setContent(v as LabelContent)}
        />
        <Group>
          <Switch label={copy.SHOW_NAME} checked={showName ?? chosen.show_name} onChange={(e) => setShowName(e.currentTarget.checked)} />
          <Switch label={copy.LARGE} checked={large} onChange={(e) => setLarge(e.currentTarget.checked)} />
        </Group>
        <ErrorBanner error={print.error} />
        {reasonOf(print.error) === 'print_queue_full' ? <Text c="red">{copy.QUEUE_FULL}</Text> : null}
        {reasonOf(print.error) === 'label_too_small' ? <Text c="red">{copy.TOO_SMALL}</Text> : null}
        <Group>
          <Button onClick={() => void send().catch(() => undefined)} loading={print.isPending}>
            {copy.sendTo(chosen.name)}
          </Button>
          {sent !== null ? <Text>{copy.sentCount(sent, chosen.name)}</Text> : null}
        </Group>
      </Stack>
    </Paper>
  )
}
```

In `ui/web/src/routes/labels/LabelsPage.tsx`, render `<SendToPanel inv={inventory.id} items={items} />` as the first child of the returned `<Stack>` (before the `taldro-print-hidden` header block).

- [ ] **Step 3: See it pass**

```bash
git add ui/web/src/routes/printers/SendToPanel.tsx ui/web/src/routes/labels/LabelsPage.tsx
git commit -m "feat(ui): Send to a label printer beside the A4 sheet" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/printers src/routes/labels; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 27: PR P4 — the batch, the whole gate, the merge

**Files:**
- Create: `scripts/mut-ui-printers.sh`
- Branch: `feat/ui-printers`

- [ ] **Step 1: The batch**

Create `scripts/mut-ui-printers.sh` (mode 755), the shape of `scripts/mut-ui-place.sh` (read it first and keep its runner): a `mutate <label> <file> <old> <new> <test file> <test name>` helper that swaps, runs `cd ui/web && npx vitest run <test file> -t "<test name>"`, expects a failure with an assertion message, and restores. The three mutations:

```bash
mutate "MW1 the switch without a printer" ui/web/src/routes/printers/PrintSwitch.tsx \
  'if (!(printers.length > 0)) return null' 'if (!(true)) return null' \
  src/routes/items/NewPage.print.test.tsx 'shows no switch when the inventory has no printer'

mutate "MW2 a print with the switch off" ui/web/src/routes/items/NewPage.tsx \
  'if (printOn && defaultPrinter !== null) {' 'if (true && defaultPrinter !== null) {' \
  src/routes/items/NewPage.print.test.tsx 'prints nothing when the switch is off'

mutate "MW3 an editor manages printers" ui/web/src/routes/printers/PrintersPage.tsx \
  'const owner = caps.admin' 'const owner = caps.write' \
  src/routes/printers/PrintersPage.test.tsx 'an editor sees the printers but cannot add one'
```

```bash
git add scripts/mut-ui-printers.sh && git commit -m "test(ui): the P4 must-run mutations, batched" && git push
w0-build feat/ui-printers 'cd ui/web && npm ci && cd ../.. && bash scripts/mut-ui-printers.sh; echo "EXIT=$?"'
```

Expected: three lines `RED (good)`, `EXIT=0`.

- [ ] **Step 2: The whole gate**

```bash
w0-fmt feat/ui-printers ui/web/src ui/web/test | git apply
git diff --quiet || { git add ui/web/src ui/web/test && git commit -m "style(ui): prettier" && git push; }
w0-build feat/ui-printers 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 3: The PR**

```bash
gh pr create --base main --head feat/ui-printers \
  --title "feat(ui): label printers -- the Printers page, Print label on New item, Send to, the notes" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P4. printCopy.ts is THE wording table (Android maps onto it). Printers page (pairing code and command, agents and queues, Use this printer, default, content, Show name, media and its source, the manual choice, Test print, waiting labels with Cancel / Cancel all), the switch (remembered per browser), the note with Print again (in memory only), Send to on the Labels page. Must-run: MW1 MW2 MW3 (all RED). Not run: MW4-MW8.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths: `ui/web/src/routes/printers/**`, `ui/web/src/styles/printers.css`, `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts`, `ui/web/src/router.tsx`, `ui/web/src/routes/inventories/SettingsPage.tsx`, `ui/web/src/routes/items/{NewPage,DetailPage}.tsx`, `ui/web/src/routes/items/{NewPage,DetailPage}.print.test.tsx`, `ui/web/src/routes/labels/LabelsPage.tsx`, `scripts/mut-ui-printers.sh`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ui-printers && git branch -D feat/ui-printers
```

---

## Task 28: Android — the web's words, the preference, the repository

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrinterRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/platform/PrintPreference.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/PrintPreference.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/PrintPreference.ios.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PrintCopyMappingTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PrinterBodies.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`
- Branch: `feat/app-printers` from `origin/main` with P1 merged: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/app-printers -b feat/app-printers origin/main`

**Interfaces:**

```kotlin
// print/PrintCopy.kt — the ids of decided question 32, verbatim:
object PrintCopy { const val SWITCH; fun labelSent(p: String); fun waitingFor(p: String); fun notPrinted(r: String);
  const val PRINT_AGAIN; fun sendTo(p: String); fun sentCount(n: Int, p: String); const val SHOW_NAME; const val LARGE;
  const val CONTENT_QR_AND_NUMBER; const val CONTENT_QR_ONLY; const val CONTENT_NUMBER_ONLY; const val TOO_SMALL;
  const val QUEUE_FULL; const val SETUP_ON_WEB; const val OPEN_ON_WEB; fun reasonWords(r: String?): String }
// platform/PrintPreference.kt
interface PrintPreference { fun read(): Boolean?; fun write(on: Boolean); class InMemory(stored: Boolean? = null) : PrintPreference
  companion object { const val KEY = "print_on_save" } }
expect fun printPreference(): PrintPreference
// print/PrinterRepository.kt
class PrinterRepository(client: TaldroClient, active: ActiveInventory) {
  suspend fun list(): ApiResult<PrintersView>; suspend fun print(itemId: String, body: PrintRequest = PrintRequest()): ApiResult<PrintQueued>
  suspend fun job(jobId: String): ApiResult<PrintJob> }
// net/TaldroClient.kt
val printers: PrintersApi
```

- [ ] **Step 1: The failing mapping test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PrintCopyMappingTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.print.PrintCopy
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of label printing (#420), pinned character for character against the web's
 * `ui/web/src/routes/printers/printCopy.ts` -- THE table. If a string here has to change, it changes
 * there first, in the same wave.
 */
class PrintCopyMappingTest {
    /** Mutation (MA4, must-run): change one word of `PrintCopy.SWITCH` -> the first assertion fails. */
    @Test
    fun every_word_of_printing_is_the_web_s_word() {
        assertEquals("Print label", PrintCopy.SWITCH)
        assertEquals("Label sent to Werkstatt", PrintCopy.labelSent("Werkstatt"))
        assertEquals("Waiting for Werkstatt", PrintCopy.waitingFor("Werkstatt"))
        assertEquals("Label not printed: out of labels", PrintCopy.notPrinted("out of labels"))
        assertEquals("Print again", PrintCopy.PRINT_AGAIN)
        assertEquals("Send to Werkstatt", PrintCopy.sendTo("Werkstatt"))
        assertEquals("1 label sent to Werkstatt", PrintCopy.sentCount(1, "Werkstatt"))
        assertEquals("3 labels sent to Werkstatt", PrintCopy.sentCount(3, "Werkstatt"))
        assertEquals("Show name", PrintCopy.SHOW_NAME)
        assertEquals("Large", PrintCopy.LARGE)
        assertEquals("QR code and number", PrintCopy.CONTENT_QR_AND_NUMBER)
        assertEquals("QR code only", PrintCopy.CONTENT_QR_ONLY)
        assertEquals("Number only", PrintCopy.CONTENT_NUMBER_ONLY)
        assertEquals(
            "These labels are too small for a readable QR code. Choose Number only, or load larger labels.",
            PrintCopy.TOO_SMALL,
        )
        assertEquals(
            "500 labels are already waiting for this printer. Cancel some, or bring the printer back online.",
            PrintCopy.QUEUE_FULL,
        )
        assertEquals("Printers are set up in taldro on the web.", PrintCopy.SETUP_ON_WEB)
        assertEquals("Open printer settings", PrintCopy.OPEN_ON_WEB)
        assertEquals("out of labels", PrintCopy.reasonWords("media-empty"))
        assertEquals("labels jammed", PrintCopy.reasonWords("media-jam"))
        assertEquals("the cover is open", PrintCopy.reasonWords("cover-open"))
        assertEquals("the printer is offline", PrintCopy.reasonWords("offline"))
        assertEquals("the labels kept changing", PrintCopy.reasonWords("media_changed"))
        assertEquals("the labels are too small", PrintCopy.reasonWords("label_too_small"))
        assertEquals("toner-low", PrintCopy.reasonWords("toner-low"))
        assertEquals("unknown", PrintCopy.reasonWords(null))
    }
}
```

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/PrintCopyMappingTest.kt
git commit -m "test(app): printing says exactly what the web says" && git push -u origin feat/app-printers
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PrintCopyMappingTest"; echo "EXIT=$?"'
```

Expected: `Unresolved reference 'PrintCopy'`, `EXIT=1`.

- [ ] **Step 2: The copy**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`:

```kotlin
package com.taldro.app.print

/**
 * Label printing's words (#420), mapped one to one from the web's
 * `ui/web/src/routes/printers/printCopy.ts`, THE table. Nothing here is written anew;
 * `PrintCopyMappingTest` pins every literal.
 */
object PrintCopy {
    const val SWITCH = "Print label"
    const val PRINT_AGAIN = "Print again"
    const val SHOW_NAME = "Show name"
    const val LARGE = "Large"
    const val CONTENT_QR_AND_NUMBER = "QR code and number"
    const val CONTENT_QR_ONLY = "QR code only"
    const val CONTENT_NUMBER_ONLY = "Number only"
    const val TOO_SMALL = "These labels are too small for a readable QR code. Choose Number only, or load larger labels."
    const val QUEUE_FULL = "500 labels are already waiting for this printer. Cancel some, or bring the printer back online."
    const val SETUP_ON_WEB = "Printers are set up in taldro on the web."
    const val OPEN_ON_WEB = "Open printer settings"

    fun labelSent(printer: String) = "Label sent to $printer"

    fun waitingFor(printer: String) = "Waiting for $printer"

    fun notPrinted(reason: String) = "Label not printed: $reason"

    fun sendTo(printer: String) = "Send to $printer"

    fun sentCount(
        n: Int,
        printer: String,
    ) = if (n == 1) "1 label sent to $printer" else "$n labels sent to $printer"

    private val REASONS =
        mapOf(
            "media-empty" to "out of labels",
            "media-jam" to "labels jammed",
            "cover-open" to "the cover is open",
            "offline" to "the printer is offline",
            "media_changed" to "the labels kept changing",
            "label_too_small" to "the labels are too small",
        )

    fun reasonWords(reason: String?): String = if (reason.isNullOrEmpty()) "unknown" else REASONS[reason] ?: reason
}
```

- [ ] **Step 3: The preference, the client, the repository**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/PrintPreference.kt`:

```kotlin
package com.taldro.app.platform

/**
 * The **Print label** switch's last position on THIS device (spec *Printing*: "the last choice
 * remembered per device"). A tri-state for the reason [AiPreference] is one: `null` is "never
 * chosen", which reads as ON.
 */
interface PrintPreference {
    fun read(): Boolean?

    fun write(on: Boolean)

    class InMemory(
        private var stored: Boolean? = null,
    ) : PrintPreference {
        override fun read(): Boolean? = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "print_on_save"

        fun fromWire(wire: String?): Boolean? =
            when (wire) {
                "on" -> true
                "off" -> false
                else -> null
            }

        fun toWire(on: Boolean): String = if (on) "on" else "off"
    }
}

expect fun printPreference(): PrintPreference
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/PrintPreference.android.kt` and `app/shared/src/iosMain/kotlin/com/taldro/app/platform/PrintPreference.ios.kt` as copies of the `AiPreference` actuals with `PrintPreference` for `AiPreference`, `printPreference` for `aiPreference`, and the Android prefs file `taldro_print`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, beside `val items: ItemsApi get() = ItemsApi(baseUrl(), http)`:

```kotlin
    val printers: PrintersApi get() = PrintersApi(baseUrl(), http)
```

(importing `com.taldro.app.api.generated.apis.PrintersApi`).

Create `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrinterRepository.kt`:

```kotlin
package com.taldro.app.print

import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.PrintQueued
import com.taldro.app.api.generated.models.PrintRequest
import com.taldro.app.api.generated.models.PrintersView
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.repo.ActiveInventory

/** The three printing calls the app makes (#420); setup stays on the web (spec *Clients*). */
class PrinterRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    suspend fun list(): ApiResult<PrintersView> {
        val inv = active.id ?: return ApiResult.noInventory()
        return client.call { printers.listPrinters(inv) }
    }

    suspend fun print(
        itemId: String,
        body: PrintRequest = PrintRequest(),
    ): ApiResult<PrintQueued> {
        val inv = active.id ?: return ApiResult.noInventory()
        return client.call { printers.printItem(inv, itemId, body) }
    }

    suspend fun job(jobId: String): ApiResult<PrintJob> {
        val inv = active.id ?: return ApiResult.noInventory()
        return client.call { printers.getPrintJob(inv, jobId) }
    }
}
```

`ApiResult.noInventory()` stands for whatever `ItemRepository.noInventory()` returns — reuse that helper (move it to a shared place only if it is private; otherwise call it). `ActiveInventory`'s package is the one `ItemRepository` imports.

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PrinterBodies.kt`:

```kotlin
package com.taldro.app.fake

/** Canned bodies for the printing routes (the fake server does not model printers). */
object PrinterBodies {
    const val PRINTER_ID = "44444444-4444-7444-8444-000000000001"
    const val JOB_ID = "66666666-6666-7666-8666-000000000001"

    fun view(withPrinter: Boolean): String =
        if (!withPrinter) {
            """{"printers":[],"agents":[],"setup_url":null}"""
        } else {
            """{"printers":[{"id":"$PRINTER_ID","agent_id":"55555555-5555-7555-8555-000000000001","queue":"QL700",
               "name":"Werkstatt","is_default":true,"content":"qr_and_number","show_name":true,
               "media":{"width_mm":62.0,"length_mm":null,"kind":"continuous"},"media_source":"printer",
               "manual_media":null,"online":true,"fits":true,"waiting":0}],"agents":[],
               "setup_url":"https://ui.test/inv/x/printers"}"""
        }

    fun job(state: String, reason: String? = null): String =
        """{"id":"$JOB_ID","printer_id":"$PRINTER_ID","printer_name":"Werkstatt","item_id":null,"item_name":null,
           "state":"$state","reason":${reason?.let { "\"$it\"" } ?: "null"},"created_at":"2026-09-28T10:00:00Z",
           "sent_at":null,"finished_at":null}"""

    fun queued(): String = """{"job":${job("waiting")}}"""
}
```

- [ ] **Step 4: See it pass**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/print/PrinterRepository.kt app/shared/src/commonMain/kotlin/com/taldro/app/platform/PrintPreference.kt app/shared/src/androidMain/kotlin/com/taldro/app/platform/PrintPreference.android.kt app/shared/src/iosMain/kotlin/com/taldro/app/platform/PrintPreference.ios.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/PrinterBodies.kt
git commit -m "feat(app): printing's words from the web table, the switch's preference, the printer calls" && git push
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PrintCopyMappingTest" :shared:compileKotlinIosArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 29: Android — `AutoPrint`, the switch in the three create forms, the print after a save

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintLabelSwitch.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AutoPrintTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `vm/HomeViewModel.kt`, `vm/BrowseViewModel.kt`, `vm/DraftViewModel.kt`, `ui/screens/HomeScreen.kt`, `ui/screens/BrowseScreen.kt`, `ui/screens/DraftScreen.kt`, `ui/TestTags.kt`, `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`
- Branch: `feat/app-printers`

**Interfaces:**

```kotlin
// print/AutoPrint.kt
data class AutoPrintState(val printerName: String? = null, val on: Boolean = true) { val showSwitch: Boolean }
data class NoteRecord(val job: String, val printer: String, val sentAt: Instant)
sealed interface PrintNote { data class Sent(val text: String); data class Waiting(val text: String); data class Failed(val text: String) }
class AutoPrint(repo: PrinterRepository, preference: PrintPreference, clock: AppClock) {
  val state: StateFlow<AutoPrintState>; val notes: StateFlow<Map<String, NoteRecord>>
  suspend fun refresh(); fun setOn(on: Boolean); suspend fun afterCreate(itemId: String)
  suspend fun printAgain(itemId: String); fun clear(itemId: String)
  companion object { val WAITING_AFTER: Duration = 60.seconds; fun view(n: NoteRecord, job: PrintJob?, now: Instant): PrintNote? } }
// print/PrintLabelSwitch.kt
@Composable fun PrintLabelSwitch(state: AutoPrintState, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier)
// ui/TestTags.kt
const val PRINT_SWITCH = "print.switch"; const val ITEM_PRINT_NOTE = "item.printNote"; const val ITEM_PRINT_AGAIN = "item.printAgain"; const val LABELS_SEND_TO = "labels.sendTo"
```

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AutoPrintTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.platform.PrintPreference
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.PrintNote
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoPrintTest {
    private suspend fun TestScope.graph(
        withPrinter: Boolean,
        preference: PrintPreference = PrintPreference.InMemory(),
    ): Pair<TestGraph, Seeded> {
        val g = TestGraph(scheduler = testScheduler, printPreference = preference)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, s.inventory.id)
        g.server.respond("GET", "inventories/${s.inventory.id}/printers", 200, PrinterBodies.view(withPrinter))
        g.server.respond("POST", "inventories/${s.inventory.id}/items/item-1/print", 202, PrinterBodies.queued())
        advanceUntilIdle()
        g.graph.autoPrint.refresh()
        return g to s
    }

    private fun prints(g: TestGraph) = g.server.calls().count { it.startsWith("POST") && it.endsWith("/print") }

    /** Mutation (MA1, must-run): `showSwitch = printerName != null` -> `true` -> the switch shows without a printer. */
    @Test
    fun no_printer_no_switch() =
        runTest {
            val (g, _) = graph(withPrinter = false)
            assertFalse(g.graph.autoPrint.state.value.showSwitch)
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(0, prints(g))
        }

    /** Mutation (MA3, must-run): the `notes.update` in `afterCreate` dropped -> no note, `assertIs` fails. */
    @Test
    fun a_save_with_the_switch_on_says_label_sent() =
        runTest {
            val (g, _) = graph(withPrinter = true)
            assertTrue(g.graph.autoPrint.state.value.showSwitch)
            assertTrue(g.graph.autoPrint.state.value.on, "on by default")
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(1, prints(g))
            val record = g.graph.autoPrint.notes.value["item-1"]!!
            val view = AutoPrint.view(record, null, record.sentAt)
            assertIs<PrintNote.Sent>(view)
            assertEquals("Label sent to Werkstatt", view.text)
        }

    /** Mutation (MA2, must-run): `if (!state.value.on) return` dropped -> a print is sent with the switch off. */
    @Test
    fun switch_off_sends_nothing() =
        runTest {
            val (g, _) = graph(withPrinter = true)
            g.graph.autoPrint.setOn(false)
            g.graph.autoPrint.afterCreate("item-1")
            assertEquals(0, prints(g))
            assertNull(g.graph.autoPrint.notes.value["item-1"])
        }

    /** Mutation (MA5, must-run): `preference.write(on)` dropped in `setOn` -> the new graph reads ON again. */
    @Test
    fun the_choice_survives_a_new_graph() =
        runTest {
            val store = PrintPreference.InMemory()
            val (first, _) = graph(withPrinter = true, preference = store)
            first.graph.autoPrint.setOn(false)
            val (second, _) = graph(withPrinter = true, preference = store)
            assertFalse(second.graph.autoPrint.state.value.on)
        }

    @Test
    fun a_minute_later_it_is_waiting_and_a_failure_says_why() {
        val record = com.taldro.app.print.NoteRecord("j", "Werkstatt", kotlin.time.Instant.fromEpochSeconds(1_000))
        val later = record.sentAt + AutoPrint.WAITING_AFTER
        assertEquals("Waiting for Werkstatt", (AutoPrint.view(record, null, later) as PrintNote.Waiting).text)
        val failed = kotlinx.serialization.json.Json.decodeFromString(
            com.taldro.app.api.generated.models.PrintJob.serializer(),
            PrinterBodies.job("failed", "media-empty"),
        )
        assertEquals("Label not printed: out of labels", (AutoPrint.view(record, failed, record.sentAt) as PrintNote.Failed).text)
        val printed = kotlinx.serialization.json.Json.decodeFromString(
            com.taldro.app.api.generated.models.PrintJob.serializer(),
            PrinterBodies.job("printed"),
        )
        assertNull(AutoPrint.view(record, printed, record.sentAt))
    }
}
```

(`g.server.respond(method, path, status, body)` is the fake server's canned-answer API; use its exact parameter order as its KDoc at `FakeTaldroServer.kt:509` states, and `g.signedIn` as the other VM tests do.)

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/AutoPrintTest.kt && git commit -m "test(app): the switch, the print after a save, the note" && git push
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.AutoPrintTest"; echo "EXIT=$?"'
```

Expected: `Unresolved reference 'AutoPrint'` and `No parameter with name 'printPreference'`, `EXIT=1`.

- [ ] **Step 2: `AutoPrint`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt`:

```kotlin
package com.taldro.app.print

import com.taldro.app.api.generated.models.JobState
import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.net.ApiResult
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.PrintPreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class AutoPrintState(
    val printerName: String? = null,
    val on: Boolean = true,
) {
    /** Only when the inventory has a printer (spec *Printing*). */
    val showSwitch: Boolean get() = printerName != null
}

data class NoteRecord(
    val job: String,
    val printer: String,
    val sentAt: Instant,
)

sealed interface PrintNote {
    val text: String

    data class Sent(override val text: String) : PrintNote

    data class Waiting(override val text: String) : PrintNote

    data class Failed(override val text: String) : PrintNote
}

/**
 * The **Print label** switch and what follows a save with it on (#420): one per graph, shared by the
 * three create forms and the item screen. Notes live in memory only (decided question 24).
 */
class AutoPrint(
    private val repo: PrinterRepository,
    private val preference: PrintPreference,
    private val clock: AppClock,
) {
    private val mutable = MutableStateFlow(AutoPrintState(on = preference.read() ?: true))
    val state: StateFlow<AutoPrintState> = mutable.asStateFlow()

    private val records = MutableStateFlow<Map<String, NoteRecord>>(emptyMap())
    val notes: StateFlow<Map<String, NoteRecord>> = records.asStateFlow()

    /** Reads the active inventory's default printer. Called when an inventory is selected and when a create form opens. */
    suspend fun refresh() {
        val r = repo.list()
        if (r is ApiResult.Ok) {
            mutable.update { st -> st.copy(printerName = r.value.printers.firstOrNull { it.isDefault }?.name) }
        }
    }

    fun setOn(on: Boolean) {
        preference.write(on)
        mutable.update { it.copy(on = on) }
    }

    /** The second request after a save; its failure is never the save's. */
    suspend fun afterCreate(itemId: String) {
        if (!state.value.showSwitch) return
        if (!state.value.on) return
        send(itemId)
    }

    suspend fun printAgain(itemId: String) = send(itemId)

    fun clear(itemId: String) = records.update { it - itemId }

    private suspend fun send(itemId: String) {
        val r = repo.print(itemId)
        if (r is ApiResult.Ok) {
            records.update { it + (itemId to NoteRecord(r.value.job.id, r.value.job.printerName, clock.now())) }
        }
    }

    suspend fun job(record: NoteRecord): PrintJob? = (repo.job(record.job) as? ApiResult.Ok)?.value

    companion object {
        val WAITING_AFTER: Duration = 60.seconds

        /** What the note says now, the web's `noteView`, or null once there is nothing to say. */
        fun view(
            n: NoteRecord,
            job: PrintJob?,
            now: Instant,
        ): PrintNote? =
            when (job?.state ?: JobState.WAITING) {
                JobState.PRINTED, JobState.CANCELLED -> null
                JobState.FAILED -> PrintNote.Failed(PrintCopy.notPrinted(PrintCopy.reasonWords(job?.reason)))
                else ->
                    if (now - n.sentAt >= WAITING_AFTER) {
                        PrintNote.Waiting(PrintCopy.waitingFor(n.printer))
                    } else {
                        PrintNote.Sent(PrintCopy.labelSent(n.printer))
                    }
            }
    }
}
```

- [ ] **Step 3: The graph, the switch, the three forms**

In `AppGraph.kt`: a constructor parameter `printPreference: PrintPreference = PrintPreference.InMemory(),` after `speakPreference`, and after `val items`:

```kotlin
    val printerRepo: PrinterRepository = PrinterRepository(client, activeInventory)

    /** The Print label switch and its notes (#420). */
    val autoPrint: AutoPrint = AutoPrint(printerRepo, printPreference, clock)
```

Pass `autoPrint = autoPrint` to `HomeViewModel`, `BrowseViewModel`, `DraftViewModel` and (Task 30) `ItemViewModel` and `LabelsViewModel`. In `TestGraph.kt` add the parameter `val printPreference: PrintPreference = PrintPreference.InMemory(),` and pass it to `AppGraph`; in `TaldroApplication.kt` and `IosAppHost.kt` pass `printPreference = printPreference()`.

In each of `HomeViewModel`, `BrowseViewModel` and `DraftViewModel`: a last constructor parameter `private val autoPrint: AutoPrint? = null` (a default so every existing test fixture keeps compiling), `val printState: StateFlow<AutoPrintState> = autoPrint?.state ?: MutableStateFlow(AutoPrintState())`, `fun setPrintOn(on: Boolean) { autoPrint?.setOn(on) }`, a refresh when the form opens (Home's and Browse's `startCreate`/`openCreate` — the function that sets `creating = true` — and Draft's `init`): `viewModelScope.launch { autoPrint?.refresh() }`, and in the `is ApiResult.Ok ->` branch of the create:

```kotlin
                    // A second request; the save never waits for or depends on it (spec *Printing*).
                    viewModelScope.launch { autoPrint?.afterCreate(r.value.id) }
```

(`result.value.id` in `DraftViewModel`, whose variable is `result`.)

Create `app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintLabelSwitch.kt`:

```kotlin
package com.taldro.app.print

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.TestTags

/** **Print label** in a create form; nothing at all without a printer. */
@Composable
fun PrintLabelSwitch(
    state: AutoPrintState,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.showSwitch) return
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = state.on, onCheckedChange = onToggle, modifier = Modifier.testTag(TestTags.PRINT_SWITCH))
        Spacer(Modifier.width(8.dp))
        Text(PrintCopy.SWITCH)
    }
}
```

Render it in `HomeScreen.kt`'s and `BrowseScreen.kt`'s create panels directly above the `browse.createConfirm` button, and in `DraftScreen.kt` above `draft.save`: `PrintLabelSwitch(state = vm.printState.collectAsState().value, onToggle = vm::setPrintOn)`. In `TestTags.kt` add the four constants of the interface list and add them to the catalogue list the file keeps (the one that holds `ITEM_PRINT_LABEL` at line ~1100).

- [ ] **Step 4: See them pass**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintLabelSwitch.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/BrowseViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt
git commit -m "feat(app): Print label in the three create forms, the print after a save" && git push
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.*" :shared:compileKotlinIosArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`, the existing VM tests unchanged (their printers route is never reached: `autoPrint` is null in hand-built VMs, and a graph-built one gets `GET …/printers` unanswered only in tests that never open a create form — if the fake server fails such a test on an unexpected route, answer it with `PrinterBodies.view(false)` in `TestGraph.signedIn`).

- [ ] **Step 5: The mutations**

MA1, MA2, MA3, MA5 are must-run (Task 31).

---

## Task 30: Android — the note on the item, Send to, the link to the web

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemPrintNoteTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/LabelsSendToTest.kt`
- Modify: `vm/ItemViewModel.kt`, `vm/LabelsViewModel.kt`, `ui/screens/ItemScreen.kt`, `ui/screens/LabelsScreen.kt`, `ui/screens/SettingsScreen.kt`, `di/AppGraph.kt`
- Branch: `feat/app-printers`

**Interfaces:**

```kotlin
// ItemViewModel: val printNote: StateFlow<PrintNote?>; fun printAgain()
// LabelsViewModel: data class SendState(val printers: List<Printer> = emptyList(), val printerId: String? = null,
//   val content: LabelContent? = null, val showName: Boolean? = null, val large: Boolean = false, val sent: Int? = null, val error: String? = null)
//   val send: StateFlow<SendState>; fun setSendContent(c: LabelContent); fun setSendShowName(on: Boolean); fun setSendLarge(on: Boolean); fun sendTo()
```

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/LabelsSendToTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class LabelsSendToTest {
    /** Mutation (MA6): `showName = st.showName ?: printer.showName` dropped from the body -> `show_name` is absent. */
    @Test
    fun send_to_carries_the_one_off_choices() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.items.first().id
            g.server.respond("GET", "inventories/${s.inventory.id}/printers", 200, PrinterBodies.view(true))
            g.server.respond("POST", "inventories/${s.inventory.id}/items/$item/print", 202, PrinterBodies.queued())
            val vm = g.graph.labelsViewModel(listOf(item))
            advanceUntilIdle()
            vm.setSendShowName(false)
            vm.setSendLarge(true)
            vm.sendTo()
            advanceUntilIdle()
            val body = g.server.lastRequest("POST", "inventories/${s.inventory.id}/items/$item/print").body!!.jsonObject
            assertEquals(PrinterBodies.PRINTER_ID, body["printer_id"]!!.jsonPrimitive.content)
            assertEquals("false", body["show_name"]!!.jsonPrimitive.content)
            assertEquals("true", body["large"]!!.jsonPrimitive.content)
            assertEquals(1, vm.send.value.sent)
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemPrintNoteTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.print.PrintNote
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ItemPrintNoteTest {
    /** Mutation (MA7): the Failed note offered without its Print again -> `printAgain` sends nothing, the count stays 1. */
    @Test
    fun a_failed_job_offers_print_again() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val item = s.items.first().id
            val inv = s.inventory.id
            g.server.respond("GET", "inventories/$inv/printers", 200, PrinterBodies.view(true))
            g.server.respond("POST", "inventories/$inv/items/$item/print", 202, PrinterBodies.queued())
            g.server.respond("GET", "inventories/$inv/print-jobs/${PrinterBodies.JOB_ID}", 200, PrinterBodies.job("failed", "media-empty"))
            g.graph.autoPrint.refresh()
            g.graph.autoPrint.afterCreate(item)
            val vm = g.graph.itemViewModel(item)
            advanceTimeBy(6_000)
            val note = vm.printNote.value
            assertIs<PrintNote.Failed>(note)
            assertEquals("Label not printed: out of labels", note.text)
            vm.printAgain()
            advanceUntilIdle()
            assertEquals(2, g.server.count("POST", "inventories/$inv/items/$item/print"))
        }
}
```

(`s.items` is whatever `seedInventory` returns for its seeded items — use the field `Seeded` has. Both classes set `Dispatchers.setMain(StandardTestDispatcher(testScheduler))` before and `resetMain` after, as `BrowseCreateNumberTest` does: the view models launch on `viewModelScope`.)

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/LabelsSendToTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemPrintNoteTest.kt
git commit -m "test(app): Send to and the note on the item" && git push
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.LabelsSendToTest" --tests "com.taldro.app.vm.ItemPrintNoteTest"; echo "EXIT=$?"'
```

Expected: unresolved `setSendShowName`, `printNote`, `EXIT=1`.

- [ ] **Step 2: The item's note**

In `ItemViewModel`: constructor parameter `private val autoPrint: AutoPrint? = null` (last); passed by `AppGraph.itemViewModel`. Add:

```kotlin
    private val note = MutableStateFlow<PrintNote?>(null)
    val printNote: StateFlow<PrintNote?> = note.asStateFlow()

    init {
        val ap = autoPrint
        if (ap != null) {
            viewModelScope.launch {
                // Every 5 s while a note stands (decided question 24).
                while (true) {
                    val record = ap.notes.value[itemId]
                    note.value = record?.let { AutoPrint.view(it, ap.job(it), SystemClock.now()) }
                    if (record == null || note.value == null) {
                        if (record != null) ap.clear(itemId)
                        ap.notes.first { it[itemId] != null && it[itemId] != record }
                        continue
                    }
                    delay(5_000)
                }
            }
        }
    }

    fun printAgain() {
        val ap = autoPrint ?: return
        viewModelScope.launch { ap.printAgain(itemId) }
    }
```

Use the graph's clock rather than `SystemClock` if `ItemViewModel` already receives one; otherwise pass `clock` from `AppGraph` as a further defaulted parameter `clock: AppClock = SystemClock` and use `clock.now()` (the test's virtual time then drives the minute).

In `ItemScreen.kt`, under the name: when `vm.printNote.collectAsState().value` is not null, a `Text(note.text, Modifier.testTag(TestTags.ITEM_PRINT_NOTE))`, and for `PrintNote.Failed` a `TextButton(onClick = vm::printAgain, Modifier.testTag(TestTags.ITEM_PRINT_AGAIN)) { Text(PrintCopy.PRINT_AGAIN) }`.

- [ ] **Step 3: Send to on the Labels screen, and the web link in Settings**

In `LabelsViewModel`: constructor parameters `private val printers: PrinterRepository? = null` (last), passed by `AppGraph.labelsViewModel` as `printers = printerRepo`. Add:

```kotlin
data class SendState(
    val printers: List<Printer> = emptyList(),
    val printerId: String? = null,
    val content: LabelContent? = null,
    val showName: Boolean? = null,
    val large: Boolean = false,
    val sent: Int? = null,
    val error: String? = null,
) {
    val printer: Printer? get() = printers.firstOrNull { it.id == printerId } ?: printers.firstOrNull { it.isDefault } ?: printers.firstOrNull()
}

    private val sendState = MutableStateFlow(SendState())
    val send: StateFlow<SendState> = sendState.asStateFlow()

    init {  // beside load()
        work.launch {
            val r = printers?.list()
            if (r is ApiResult.Ok) sendState.update { it.copy(printers = r.value.printers) }
        }
    }

    fun setSendContent(c: LabelContent) = sendState.update { it.copy(content = c) }

    fun setSendShowName(on: Boolean) = sendState.update { it.copy(showName = on) }

    fun setSendLarge(on: Boolean) = sendState.update { it.copy(large = on) }

    /** One `print` per item on the chosen printer, with this print's choices (decided question 23). */
    fun sendTo() {
        val repo = printers ?: return
        val st = sendState.value
        val printer = st.printer ?: return
        work.launch {
            var n = 0
            for (id in ids) {
                val body =
                    PrintRequest(
                        printerId = printer.id,
                        content = st.content ?: printer.content,
                        showName = st.showName ?: printer.showName,
                        large = st.large,
                    )
                when (val r = repo.print(id, body)) {
                    is ApiResult.Ok -> n += 1
                    is ApiResult.Err -> sendState.update { it.copy(error = r.error.message) }
                }
                sendState.update { it.copy(sent = n) }
            }
        }
    }
```

In `LabelsScreen.kt`, above the sheet, when `send.printer != null`: a row with the content choice (three `FilterChip`s labelled `PrintCopy.CONTENT_*`), two `Switch`es labelled `PrintCopy.SHOW_NAME` and `PrintCopy.LARGE`, a `Button(onClick = vm::sendTo, modifier = Modifier.testTag(TestTags.LABELS_SEND_TO)) { Text(PrintCopy.sendTo(printer.name)) }`, and `Text(PrintCopy.sentCount(n, printer.name))` once `sent` is set.

In `SettingsScreen.kt`, in the inventory group: a line `Text(PrintCopy.SETUP_ON_WEB)` and, when `GET …/printers` answered a `setup_url`, a `TextButton` labelled `PrintCopy.OPEN_ON_WEB` opening it with the platform's URI handler (`LocalUriHandler.current.openUri(url)`); the settings view model reads it through `PrinterRepository.list()` once, the way it reads its other inventory facts.

- [ ] **Step 4: See them pass**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/ItemViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/LabelsViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LabelsScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
git commit -m "feat(app): the print note with Print again, Send to beside the sheet, the link to printer settings" && git push
w0-build feat/app-printers 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest :shared:compileKotlinIosArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 31: PR P5 — the fake printer for e2e, flows 04 and 13, the batch, the gate, the merge

**Files:**
- Create: `app/e2e/fake-printer.sh`, `scripts/mut-app-printers.sh`
- Modify: `app/e2e/seed.sh`, `app/e2e/run.sh`, `app/e2e/flows/13-create-and-tag.yaml`
- Branch: `feat/app-printers`
- Needs: P2 merged and on staging (the e2e run talks to staging).

- [ ] **Step 1: The fake printer**

Create `app/e2e/fake-printer.sh` (mode 755):

```bash
#!/usr/bin/env bash
# A fake print agent for the Maestro run (label printers plan, decided question 30): pairs with the
# run's inventory as the seed owner, reports queue `e2e` with a 62 mm roll, and makes it the printer
# "E2E printer". Nothing drains its jobs; the teardown deletes the inventory and with it everything.
#   fake-printer.sh <inventory id>      (API, SEED_TOKEN from the environment seed.sh exports)
set -euo pipefail
INV="${1:?inventory id}"
: "${API:?}" "${SEED_TOKEN:?}"
json() { python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }
code=$(curl -fsS -X POST -H "Authorization: Bearer $SEED_TOKEN" "$API/inventories/$INV/printers/pairings" | json code)
paired=$(curl -fsS -X POST -H 'Content-Type: application/json' \
  -d "{\"code\":\"$code\",\"agent_name\":\"e2e agent\",\"version\":\"e2e\"}" "$API/agent/pair")
agent=$(printf '%s' "$paired" | json agent_id)
credential=$(printf '%s' "$paired" | json credential)
curl -fsS -X PUT -H "Authorization: Bearer $credential" -H 'Content-Type: application/json' \
  -d '{"queues":[{"queue":"e2e","make_model":"fake","media":{"width_mm":62,"length_mm":null,"kind":"continuous"},"media_source":"printer"}]}' \
  "$API/agent/printers" -o /dev/null
printer=$(curl -fsS -X POST -H "Authorization: Bearer $SEED_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"agent_id\":\"$agent\",\"queue\":\"e2e\"}" "$API/inventories/$INV/printers" | json id)
curl -fsS -X PATCH -H "Authorization: Bearer $SEED_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"E2E printer"}' "$API/inventories/$INV/printers/$printer" -o /dev/null
echo "fake printer $printer in $INV"
```

In `app/e2e/run.sh`: a `--fake-printer` flag (beside `--skip-build` in the argument loop and the usage text: `--fake-printer  pair a fake print agent with the run's inventory (flows 04, 13)`) that exports `E2E_FAKE_PRINTER=1`. In `app/e2e/seed.sh` `pass1`, after the run's inventory `e2e-$RUN_ID` exists and before `env.pass1` is written: `if [ "${E2E_FAKE_PRINTER:-}" = 1 ]; then API="$API" SEED_TOKEN="$SEED_TOKEN" "$E2E_DIR/fake-printer.sh" "$INV_ID"; fi` (with the variable seed.sh already holds that inventory's id), and write `E2E_FAKE_PRINTER=${E2E_FAKE_PRINTER:+true}` into `env.pass1` (empty when off).

In `app/e2e/flows/13-create-and-tag.yaml`, after the `extendedWaitUntil: visible: id: "item.root"` that follows `browse.createConfirm`:

```yaml
# Label printers (#420): with a fake printer present (run.sh --fake-printer) the create printed a
# label and the item says so. Without one there is no switch and no note, and this block is skipped.
- runFlow:
    when:
      true: ${E2E_FAKE_PRINTER == 'true'}
    commands:
      - extendedWaitUntil:
          visible:
            id: "item.printNote"
            text: "Label sent to E2E printer"
          timeout: 15000
```

(`env.pass1` is how every flow gets its variables; if the flows read them under another name, follow that.)

- [ ] **Step 2: The batch**

Create `scripts/mut-app-printers.sh` (mode 755), the shape of `scripts/mut-app-place.sh` (read it: it swaps, runs one Gradle test class, expects a failed assertion, restores). The five mutations:

```bash
mutate "MA1 the switch without a printer" app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt \
  'val showSwitch: Boolean get() = printerName != null' 'val showSwitch: Boolean get() = true' \
  'com.taldro.app.vm.AutoPrintTest.no_printer_no_switch'
mutate "MA2 a print with the switch off" app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt \
  '        if (!state.value.on) return
' '' \
  'com.taldro.app.vm.AutoPrintTest.switch_off_sends_nothing'
mutate "MA3 no note after the save" app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt \
  'records.update { it + (itemId to NoteRecord(r.value.job.id, r.value.job.printerName, clock.now())) }' 'Unit' \
  'com.taldro.app.vm.AutoPrintTest.a_save_with_the_switch_on_says_label_sent'
mutate "MA4 a word of its own" app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt \
  'const val SWITCH = "Print label"' 'const val SWITCH = "Print a label"' \
  'com.taldro.app.vm.PrintCopyMappingTest.every_word_of_printing_is_the_web_s_word'
mutate "MA5 the choice is forgotten" app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt \
  '        preference.write(on)
' '' \
  'com.taldro.app.vm.AutoPrintTest.the_choice_survives_a_new_graph'
```

MA3's `Unit` leaves the `if` a statement with an unused `r` — a warning, not an error. MA2's removal leaves `afterCreate` sending with the switch off, which only `switch_off_sends_nothing` observes.

```bash
git add app/e2e/fake-printer.sh app/e2e/run.sh app/e2e/seed.sh app/e2e/flows/13-create-and-tag.yaml scripts/mut-app-printers.sh
git commit -m "test(app): a fake printer for the e2e run, flow 13's note, the P5 batch" && git push
w0-build feat/app-printers 'bash scripts/mut-app-printers.sh; echo "EXIT=$?"'
```

Expected: five lines `RED (good)`, `EXIT=0`.

- [ ] **Step 3: The gate**

```bash
w0-fmt feat/app-printers app/shared/src | git apply
git diff --quiet || { git add app/shared/src && git commit -m "style(app): ktlint format" && git push; }
w0-build feat/app-printers 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The emulator, once, with and without a printer**

P2 must be on staging first (`curl -fsS https://staging.api.taldro.com/api/v1/agent/jobs/next -o /dev/null -w '%{http_code}'` answers `401`, not `404`). Then, through the build host as every lane runs Maestro:

```bash
w0-build feat/app-printers 'mise run app:e2e -- --flows 04,13 --fake-printer; echo "EXIT=$?"'
w0-build feat/app-printers 'mise run app:e2e -- --flows 04,13; echo "EXIT=$?"'
```

Expected `EXIT=0` both times: flow 04 (the scan sheet's create) is unchanged with a printer present, flow 13 shows `Label sent to E2E printer` with it and no switch without it. The run's teardown deletes the inventory and the fake agent with it.

- [ ] **Step 5: The PR**

```bash
gh pr create --base main --head feat/app-printers \
  --title "feat(app): Print label in the create forms, the print note, Send to" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P5. PrintCopy maps THE web table; the switch in Home's and Browse's New item and the photo form (not the scan sheet or stow, decided question 22), remembered per device; the second request after a save; the note with Print again on the item; Send to on the Labels screen; the web link in Settings. Emulator: flows 04 and 13 with --fake-printer and without, both green. Must-run: MA1-MA5 (all RED). Not run: MA6 MA7.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths: under `app/shared/src/{commonMain,androidMain,iosMain,commonTest}/…` the files of Tasks 28–30, `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/e2e/{fake-printer.sh,run.sh,seed.sh}`, `app/e2e/flows/13-create-and-tag.yaml`, `scripts/mut-app-printers.sh`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/app-printers && git branch -D feat/app-printers
```

---

## Task 32: `docs/printing.md` and the self-hosted address

**Files:**
- Create: `docs/printing.md`
- Modify: `selfhost/compose.yml`, `.env.example`, `docs/self-hosting.md`
- Branch: `docs/printing` from `origin/main` with P2, P3 and P4 merged: `git -C ~/Sync/code/taldro worktree add .claude/worktrees/printing-docs -b docs/printing origin/main`

- [ ] **Step 1: The guide**

Create `docs/printing.md` with these sections, in this order and with these commands (prose in the repository's documentation voice; nothing here is a placeholder — fill each from the named source):

1. **What you need** — a label printer CUPS can drive, a computer next to it that stays on (a Raspberry Pi is enough), and an owner of the inventory. taldro never connects to the printer; `taldro-print` fetches the labels.
2. **Set the printer up in CUPS** — once, the normal way (`sudo apt install cups`, the web interface on `http://localhost:631` or `lpadmin`), then per family:
   - **Brother QL (QL-500 … QL-820)** over USB: `sudo apt install printer-driver-ptouch`; `sudo lpinfo -v | grep -i brother` gives `usb://Brother/QL-700?serial=…`; `lpinfo -m | grep -i 'QL-700'` gives the driver name; `sudo lpadmin -p QL700 -E -v '<uri>' -m '<driver>'`. **The QL-700's Editor Lite switch** (the button with the green LED): Editor Lite must be OFF (LED dark) — with it on, the printer is a USB stick (`04f9:2043`) and CUPS cannot print. taldro reads what is loaded from the printer itself; the agent needs the `lp` group for that (the systemd unit below has it).
   - **Dymo LabelWriter 450 / 4XL**: `sudo apt install printer-driver-dymo`; `lpadmin … -m 'lw450.ppd'`; these cannot sense labels, so set the queue's default size to what is loaded (`lpadmin -p … -o PageSize=w162h90` for 11354) — taldro reads it as "set in CUPS".
   - **Dymo LabelWriter 550 series, Zebra and other IPP Everywhere / driverless printers on the network**: `lpadmin -p <name> -E -v ipp://<printer>/ipp/print -m everywhere`; they report what is loaded.
   - Check it: `lp -d <queue> /usr/share/cups/data/testprint` prints CUPS's own test page.
3. **Install taldro-print** — from the release (`taldro-print-<version>-x86_64-linux` or `-aarch64-linux`): `sudo install -m 0755 taldro-print-*-linux /usr/local/bin/taldro-print`; `sudo useradd --system --no-create-home --groups lp taldro-print`; `sudo install -d -o taldro-print -g taldro-print -m 0700 /etc/taldro-print`; `sudo install -m 0644 taldro-print.service /etc/systemd/system/` (from `print-agent/dist/`).
4. **Pair it** — inventory settings › Printers › **Add printer** shows the command; run it as the service user: `sudo -u taldro-print TALDRO_PRINT_CONFIG=/etc/taldro-print/config.toml taldro-print pair <api url> <code>`; then `sudo systemctl enable --now taldro-print`. Back on the Printers page, **Use this printer** next to the queue. `taldro-print status` shows what the agent sees.
5. **Docker instead** — `docker run -d --name taldro-print --restart unless-stopped --network host -v /etc/taldro-print:/etc/taldro-print ghcr.io/schaurian/taldro-print:v<version>`, pairing with `docker run --rm --network host -v /etc/taldro-print:/etc/taldro-print ghcr.io/schaurian/taldro-print:v<version> pair <api url> <code>`; for a Brother QL add `--device /dev/usb/lp0 --group-add lp` (the node `ls /dev/usb` shows). CUPS stays on the host.
6. **What goes over the wire** — outgoing HTTPS only, to the API address; no open port. A job carries the label PDF and the size it was drawn for — the QR link, the number, the name — and nothing else; the server deletes the PDF when the label is printed.
7. **When a label does not come out** — the item says *Waiting for …* (agent offline: `systemctl status taldro-print`, `journalctl -u taldro-print`) or *Label not printed: …* with CUPS's reason; waiting labels never expire and are cancelled on the Printers page; a revoked agent stops with exit code 2 and must be paired again.
8. **Self-hosted** — set `TALDRO_PUBLIC_API_URL` to the address of your API (with the `tls` profile, `https://$TALDRO_API_HOST`); the pairing command uses it.

- [ ] **Step 2: The self-hosted address**

In `selfhost/compose.yml`, in the `api` service's `environment:` after `TALDRO_PUBLIC_UI_URL`:

```yaml
      # The API's own address, for print agents (docs/printing.md). Empty is allowed.
      TALDRO_PUBLIC_API_URL: ${TALDRO_PUBLIC_API_URL:-}
```

In `.env.example` beside `TALDRO_PUBLIC_UI_URL`, the line `# TALDRO_PUBLIC_API_URL=https://api.example.com   # print agents reach the API here (docs/printing.md)`; in `docs/self-hosting.md`'s variable table, one row for it pointing at `docs/printing.md`.

- [ ] **Step 3: Check the self-host job's inputs still hold**

```bash
git add docs/printing.md selfhost/compose.yml .env.example docs/self-hosting.md
git commit -m "docs: label printers -- CUPS per family, installing and pairing taldro-print" && git push -u origin docs/printing
w0-build docs/printing 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing cargo nextest run --test selfhost_config && cd .. && selfhost/tests.sh; echo "EXIT=$?"'
```

Expected `EXIT=0` (`selfhost_config` boots `Config::from_lookup` on what compose hands the container: an empty `TALDRO_PUBLIC_API_URL` is `None`).

---

## Task 33: The real print on w0 — CUPS, the agent, the QL-700, a label

**Files:**
- Modify: `docs/printing.md` (only if a command below differed on the real machine)
- Branch: `docs/printing`
- Needs: P2 and P4 on staging; P3 merged (the agent is built from `main`).

Everything here changes w0 (`<build-host>`). Each step lists its undo; Step 9 is the complete list.

- [ ] **Step 1: The driver** *(undo: `sudo apt-get remove -y printer-driver-ptouch`)*

```bash
ssh w0 'sudo apt-get update -qq && sudo apt-get install -y printer-driver-ptouch && lsusb -d 04f9:2042 && sudo lpinfo -v | grep -i brother; lpinfo -m | grep -i "QL-700"; echo "EXIT=$?"'
```

Expected: the USB line (product `2042`, Editor Lite off), a `usb://Brother/QL-700?serial=<the serial Task 15 recorded>` line and at least one driver line (e.g. `…ptouch…Brother-QL-700…ppd Brother QL-700 Foomatic/ptouch-ql`). Note the exact driver name.

- [ ] **Step 2: The queue** *(undo: `sudo lpadmin -x QL700`)*

```bash
ssh w0 'sudo lpadmin -p QL700 -E -v "usb://Brother/QL-700?serial=<serial>" -m "<driver name from step 1>" && lpoptions -p QL700 -l | grep -i -E "pagesize|media"; lpstat -v QL700; echo "EXIT=$?"'
```

Expected: the queue exists (`device for QL700: usb://…`), and its PageSize list includes 62 mm sizes and `Custom.WIDTHxHEIGHT` (the ptouch driver supports custom sizes). As a non-root user, `lpstat -v` shows the device URI — that is decided question 19's check that `device-uri` reaches a local client.

- [ ] **Step 3: The agent, installed the documented way** *(undo in Step 9)*

```bash
w0-build origin/main 'print-agent/dist/build-release.sh v0.0.0-w0 && cp print-agent/dist/bin/taldro-print-linux-amd64 /tmp/taldro-print && cp print-agent/dist/taldro-print.service /tmp/taldro-print.service; echo "EXIT=$?"'
ssh w0 'sudo install -m 0755 /tmp/taldro-print /usr/local/bin/taldro-print && sudo useradd --system --no-create-home --groups lp taldro-print && sudo install -d -o taldro-print -g taldro-print -m 0700 /etc/taldro-print && sudo install -m 0644 /tmp/taldro-print.service /etc/systemd/system/taldro-print.service && sudo systemctl daemon-reload && taldro-print --version; echo "EXIT=$?"'
```

Expected `taldro-print v0.0.0-w0`, `EXIT=0`.

- [ ] **Step 4: Pair with staging**

Sign in to `https://staging.ui.taldro.com` as the staging seed owner (Bitwarden "taldro staging seed owner") in the owner's own inventory there, open **Printers**, press **Add printer**. The page must show `taldro-print pair https://staging.api.taldro.com <code>` (the `api_url` Task 14 Step 7 configured). Then:

```bash
ssh w0 'sudo -u taldro-print TALDRO_PRINT_CONFIG=/etc/taldro-print/config.toml taldro-print pair https://staging.api.taldro.com <code> && sudo stat -c "%a %U" /etc/taldro-print/config.toml && sudo systemctl enable --now taldro-print && sleep 5 && systemctl is-active taldro-print && sudo -u taldro-print TALDRO_PRINT_CONFIG=/etc/taldro-print/config.toml taldro-print status; echo "EXIT=$?"'
```

Expected: `Paired with <inventory>.`, `600 taldro-print`, `active`, and a status line `QL700 (…QL-700…): Some((Media { width_mm: 62.0, length_mm: None, kind: Continuous }, Printer))` — the roll read from the printer through the agent's own path (sysfs, `lp` group, `ESC i S`). On the Printers page: the agent online, **Use this printer** on `QL700`; after it, the printer shows `62 mm continuous, read from the printer` and is the default.

- [ ] **Step 5: The real print**

On the web, **New item**, name `taldro label test <date>`, **Print label** on (the default), **Create item**. Expected within a few seconds: a label comes out of the QL-700; the item shows `Label sent to QL700` and the note disappears once the job is `printed`; `ssh w0 'journalctl -u taldro-print --since "-5 min" --no-pager'` shows the job and no warning; `ssh w0 'lpstat -W completed -o QL700 | tail -1'` names `taldro-<job id>`. Then **Test print** on the Printers page: a second label with a QR code and `taldro test`. Scan the first label's QR code with a phone: it opens `https://staging.ui.taldro.com/t/tt-…`, the item.

If nothing comes out: `lpstat -p QL700 -l` for CUPS's reason, the job's reason on the Printers page, and the agent's journal. A CUPS reason the plan did not foresee goes into `docs/printing.md`'s troubleshooting section.

- [ ] **Step 6: Optional, best effort — the webcam reads the label back** *(undo: `sudo apt-get remove -y fswebcam zbar-tools`)*

Only if w0's LifeCam HD-3000 (`lsusb | grep -i 045e:0779`) faces the printer's output. Not a gate: a missing or misaimed camera ends this step without failing the task.

```bash
ssh w0 'lsusb | grep -i 045e:0779 && ls /dev/video* && sudo apt-get install -y fswebcam zbar-tools && fswebcam -d /dev/video0 -r 1280x720 --no-banner /tmp/label.jpg && zbarimg --quiet --raw /tmp/label.jpg; echo "EXIT=$?"'
```

Expected when it works: the printed link, `https://staging.ui.taldro.com/t/tt-…`, equal to the item's generated tag link. Record the result (or why it was skipped) in the PR body.

- [ ] **Step 7: A media change, for real (best effort)**

If a second DK roll (for example DK-11201 29 × 90) is at hand next to w0, the owner may swap it; the agent's next status then reports `29 × 90` and the settings page shows it. Nobody is asked to do this; it is recorded if it happened.

- [ ] **Step 8: The PR**

```bash
git add docs/printing.md && git commit -m "docs(printing): what the real QL-700 setup on w0 needed" && git push   # only if the guide changed
gh pr create --base main --head docs/printing \
  --title "docs: label printers -- CUPS per family, taldro-print, the self-hosted API address" \
  --body "Issue #420, plan docs/superpowers/plans/2026-09-28-label-printers.md PR P6. docs/printing.md; TALDRO_PUBLIC_API_URL for self-hosters. Real print on w0: QL-700 queue with printer-driver-ptouch, taldro-print installed as a system service and paired with staging, New item with Print label printed a label whose QR opens the item; Test print printed. Webcam: <result or why skipped>. Changes on w0 and their undo are listed in the plan, task 33 step 9.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths: `docs/printing.md`, `selfhost/compose.yml`, `.env.example`, `docs/self-hosting.md`.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/printing-docs && git branch -D docs/printing
```

- [ ] **Step 9: What w0 keeps, and how to undo all of it**

w0 keeps (decided question 31): `printer-driver-ptouch`; the CUPS queue `QL700`; `/usr/local/bin/taldro-print`; the system user `taldro-print`; `/etc/taldro-print/config.toml` (0600, a staging credential); `taldro-print.service`, enabled; `fswebcam` and `zbar-tools` if Step 6 ran. The complete undo, in order:

```bash
ssh w0 'sudo systemctl disable --now taldro-print; sudo rm -f /etc/systemd/system/taldro-print.service; sudo systemctl daemon-reload; sudo rm -rf /etc/taldro-print; sudo userdel taldro-print; sudo rm -f /usr/local/bin/taldro-print; sudo lpadmin -x QL700; sudo apt-get remove -y printer-driver-ptouch fswebcam zbar-tools'
```

and **Remove agent** on staging's Printers page. The final message of the lane repeats this list, so the coordinator can record it where w0's other changes are recorded.

---

## Task 34: After all six — the whole gate on `main`, the adversary scope, the issue, the checklist

**Files:** none (the coordinator's session).

- [ ] **Step 1: The whole gate on `main`**

```bash
git fetch origin
w0-build origin/main 'mise run check && mise run agent:cups; echo "EXIT=$?"'
w0-build origin/main 'mise run app:e2e -- --flows 04,13 --fake-printer; echo "EXIT=$?"'
```

Expected `EXIT=0` both times.

- [ ] **Step 2: Staging is the release candidate**

`curl -fsS https://staging.api.taldro.com/api/v1/server` names the last merge's `sha-…`; the w0 agent is `online` on staging's Printers page; one more **New item** with **Print label** prints (the owner's printer, Task 33's rig).

- [ ] **Step 3: The adversary's scope (REQUIRED before 0.18.0)**

Dispatch the `adversary` agent against `main` with this scope, and the rule that it edits nothing:

1. **Isolation.** An agent of inventory A never receives, reports on, cancels or learns of a job, printer or queue of inventory B — through `jobs/next`, `jobs/{id}/result` (guessing ids), `PUT /agent/printers` (queue names that collide with B's), or by `use_printer` with A's agent id in B.
2. **The credential's reach.** A `tpa_` credential on every non-agent route (401); a user's session, an API token and a read-only token on every agent route (401); the UI proxy's path to `/api/v1/agent/*` with a browser session (must not act as an agent).
3. **Pairing.** Brute force against `/agent/pair` from one and from many addresses (`x-forwarded-for` handling, the refund on success), replay of a used code, an expired code, concurrent pairing with one code (exactly one 201).
4. **A revoked agent.** After **Remove agent** and after removing its last printer: every route 401 at once, including a long-poll already waiting when the revocation happened (it must not receive a job after it).
5. **Job-state races.** Two long-polls of one agent; two agents sharing one credential; cancel against take; `media_changed` against cancel; results for a `waiting`, `printed` or `cancelled` job; a `sent` job re-offered after 90 s while the first agent still prints it (the CUPS-name guard).
6. **PDF content.** A job's PDF carries nothing but the label: no description, properties, photographs, member names or item ids beyond the tag link; names with control characters, RTL overrides and 10 000 characters render or are dropped, never crash the renderer (`fit_text`'s loops end).
7. **The ceiling.** 500 waiting jobs per inventory under concurrent prints (the inventory lock); test prints counted.
8. **The agent.** Redirects (never followed, never with the credential), a server that answers slowly or with garbage, a CUPS that lies about job state, the config file's mode, and whether anything logs the credential.
9. **`TALDRO_PUBLIC_API_URL`** reaches the page only from configuration.

The adversary's findings are checked against `main` before any is relayed (memory: *Check findings against HEAD*). A finding in scope blocks 0.18.0 until fixed by its own PR.

- [ ] **Step 4: The issue**

Comment on #420 with links to the six PRs, this plan and the adversary's report; close it once 0.18.0 is released and its release carries `taldro-print-0.18.0-x86_64-linux`, `taldro-print-0.18.0-aarch64-linux` and `ghcr.io/schaurian/taldro-print:v0.18.0` (the first run of `print-agent.yml`; if it failed, run it by hand for the tag with `workflow_dispatch` as `apk.yml` is).

- [ ] **Step 5: The checklist**

- [ ] P1–P6 merged, each with its must-run mutations RED and its "not run" list in the body.
- [ ] `0016_label_printers.sql` (or its renumbered name) is additive: four new tables, no existing table touched.
- [ ] `printCopy.ts` is the only wording source; `PrintCopyMappingTest` pins every Android string.
- [ ] The QL-700 status fixture is the printer's own bytes (Task 15), not hand-written.
- [ ] Staging and prod carry `config.publicApiUrl`.
- [ ] w0's changes and their undo are recorded (Task 33 Step 9).
- [ ] The adversary pass is done and its findings are fixed or ruled out of scope by the coordinator.
- [ ] 0.18.0's release has both agent binaries and the image.

---

## Spec coverage

| Spec section | Where |
|---|---|
| Decisions: the switch only with a printer; printers per inventory; agent + CUPS; any CUPS printer; no expiry; content; orientation and size; nothing manual | Tasks 7, 11, 25, 29; decided questions 9, 12, 22 |
| The pieces: API draws every label; the agent in `print-agent/`, its own crate | Tasks 6–8, 16–19 |
| Setup and pairing (code, command, pair, report, Use this printer, default, online dot, Test print) | Tasks 9, 10, 11, 24; decided questions 2, 13, 27 |
| Revocation, cascade on inventory delete | Tasks 5, 10 |
| Printing: the switch, the second request, the tag, the render, the wake, the agent's report, the notes, Send to, Cancel / Cancel all, print once | Tasks 11, 12, 19, 25, 26, 29, 30; decided questions 4, 5, 16, 23, 24 |
| Automatic label fit: media from the printer (QL status, IPP), CUPS default, manual; the source; drawing rules; the 12 mm floor; text; the PDF; a swapped roll | Tasks 7, 8, 12, 15, 17, 18, 19; decided questions 9, 11, 12, 19, 34 |
| Security and limits: codes, attempts, the credential's reach, what an agent can do, what leaves the server, who prints, the ceiling, the long-poll deadline, cost | Tasks 2, 9, 11, 12, 14, 34; decided questions 1, 6, 14, 25 |
| API tables and new reasons | Tasks 1, 2; decided questions 15, 16, 17 |
| Data (additive migration, the four tables, the index, one default) and metrics | Tasks 5, 12 |
| The agent: distribution, config, CLI, printing and outcome, backoff | Tasks 16, 18, 19, 20; decided questions 18, 20, 21 |
| Clients: the copy table, web, Android, iOS by shared code | Tasks 22–31 |
| Testing: renderer, API, agent against fake CUPS, the Brother parser, the real printer on w0 with the webcam, clients, e2e 04 and 13 | Tasks 7, 8, 9–12, 15, 17–19, 22–31, 33 |
| Rollout: six PRs, contract first, adversary, 0.18.0 | PR table, Task 34 |
