# taldro app design

Date: 2026-09-10
Status: approved for planning (synthesised from three judged designs, four critique rounds)
Component: `app/` (`app/shared`, `app/androidApp`, `app/e2e`)
Assumes: the API design of 2026-09-10 (section 7 endpoints, 8
representations, 9 item semantics, 10 limits, 11 errors) and the delivery
design of 2026-09-10 (section 7 app test automation). Where this document
names a path, field or error code, it is the one in those documents; the
generated client from `api/openapi.json` is the authority on request and
response field names. Paths are written without the `/api/v1` prefix, as in
the API design.

## 1. Purpose and scope

taldro's app is a scanner with an inventory attached. It opens into an armed
scan surface: NFC reader mode is on, the camera is one thumb-press away, and
the fast path for every task is holding a tag to the phone or pointing it at a
code. A bottom sheet resolves what was scanned and offers the two or three
actions that matter; a rapid-add mode files every further scan into a box; a
browser exists one level below for the three things scanning cannot do (find an
untagged item, create one, pick a target for a link or a move). The whole
layout assumes one hand on the phone and the other on a thing at a shelf.

A tag is an ordinary optional field of an item, never the way in: an item is
created with none and given one later — typed, pasted, read from NFC or read
from a QR code — and may hold several.

The app is Kotlin Multiplatform with Compose Multiplatform. Android is built
now; iOS later reuses everything in `commonMain` behind the platform seams of
section 7. It talks only to the taldro API; there is no local database and no
offline writing.

v1 covers: sign in and invite registration; several inventories per user with
switching, creation and invite acceptance; scanning by NFC and QR with local
index acceleration; the resolve sheet; rapid add into a box; item detail with
inline editing, properties, tags, one photo, move and trash; browse, search and
trash with restore and purge; members and invites for owners; device tokens,
display name and password; a debug build that automation can drive.

Non-goals for v1:

- Offline editing, write queues, sync, conflict resolution. Reads may be served
  stale from memory; writes need the network and fail visibly.
- Any persistent on-device store of items.
- More than one image per item; cropping, annotation, galleries.
- Typed properties, property templates, per-key UI. Properties are string pairs.
- Web UI, push notifications, background sync, widgets, shortcuts.
- Item history or audit.
- Play Store, in-app updates, crash reporting, analytics.
- Tablet, landscape and foldable layouts. Portrait only.
- Writing NFC tags. Tags are read-only UIDs.
- Barcode formats other than QR; product lookup against external databases.
- Renaming or deleting an inventory, deleting the account, changing email.
  (The e2e runner uses `DELETE /inventories/{inv}` and `DELETE /me` through the
  API; the app has no screen for them.)
- Text search across inventories (the API searches one inventory).
- Localisation beyond English; theming beyond light/dark.
- iOS code. Only the seams and source-set shape are kept honest.

## 2. Stack

| Concern | Choice | Version |
|---|---|---|
| Language | Kotlin, K2, `kotlin("multiplatform")` | 2.2.20 |
| Android build | Android Gradle Plugin | 8.13.0 |
| Gradle | wrapper | 8.14.3 |
| UI | Compose Multiplatform (`org.jetbrains.compose`), Material 3, plus `org.jetbrains.compose.ui:ui-backhandler` for the `commonMain` `BackHandler` of 4.3 — `compose.ui` carries that API into the common metadata but resolves on Android to Google's `androidx.compose.ui:ui`, which does not | 1.9.0 |
| Navigation | `org.jetbrains.androidx.navigation:navigation-compose`, `@Serializable` routes | 2.9.0 |
| View models | `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose`, `lifecycle-runtime-compose` | 2.9.2 |
| Coroutines | `kotlinx-coroutines-core` | 1.10.2 |
| Serialization | `kotlinx-serialization-json` | 1.9.0 |
| Date/time | `kotlinx-datetime` | 0.7.1 |
| HTTP | Ktor client: `ktor-client-core`, `ktor-client-content-negotiation`, `ktor-serialization-kotlinx-json`, `ktor-client-logging`; engine `ktor-client-okhttp` (Android), `ktor-client-darwin` (iOS later) | 3.3.0 |
| Generated client | openapi-generator-cli, generator `kotlin`, `library=multiplatform`, `serializationLibrary=kotlinx_serialization` | 7.15.0 |
| Images | Coil 3: `coil-compose`, `coil-network-ktor3`, `coil-network-cache-control` | 3.3.0 |
| Camera | CameraX `camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view` | 1.5.0 |
| Barcodes | zxing `com.google.zxing:core`, on the device (no ML Kit, Play services or Firebase; owner decision 2026-10-13) | 3.5.4 |
| Token storage | `androidx.datastore:datastore-preferences-core` (commonMain), `datastore-preferences` (Android) plus `AndroidKeyStore` AES-256-GCM | 1.1.7 |
| Activity | `androidx.activity:activity-compose` | 1.10.1 |
| Tests | `kotlin-test`, `kotlinx-coroutines-test`, Turbine 1.2.1, Robolectric 4.15, `androidx.compose.ui:ui-test-junit4`, Maestro 1.41 | as listed |
| Lint | ktlint Gradle plugin 13.0, detekt 1.23.8 | as listed |

Versions are pinned in `app/gradle/libs.versions.toml`; Renovate moves them.
No DI framework: one `AppGraph` built in `TaldroApplication` and passed down by
constructor, so `commonTest` builds its own graph with fakes. No Room, no
SQLDelight, no Hilt, no Koin, no `androidx.security:security-crypto`
(deprecated).

Rationale for the choices that had real alternatives: Compose Multiplatform
over an Android-only UI because every screen except the camera preview is
shareable and the iOS port is a fixed decision; Coil 3 over a hand-rolled
loader because it has a Ktor fetcher that can share the authenticated client
and a cache strategy that honours `ETag`; DataStore plus a Keystore envelope
over `EncryptedSharedPreferences` because the latter is deprecated; a committed
generated client over a build-time generator because the delivery design fixes
a freshness check and a reviewable diff.

## 3. Product model

### 3.1 The scan surface

`Scan` (`ScanRoute` in code) is the start destination and is never popped. The
`TagScanner` is armed whenever the signed-in part of the app is in the
foreground (section 7.1), so a tag read on `Scan`, `Item` or `Browse` reaches
the same pipeline. While `Scan` is visible the screen stays awake.

**Amended by the redesign (2026-09-13).** `Scan` keeps its identity — the route
name, its place at the bottom of the stack, `ScanHost.Scan`, and the Stow
branch it composes — and changes what it *renders*: the inventory. Launch lands
you in your possessions ("Home", the user-facing word), searchable, scoped and
paged, with the scanner's state as a 28 dp strip above the list rather than
the whole screen. The route stays `ScanRoute` because the scan machine encodes
`host == ScanHost.Scan` as "the Stow panel is on screen", and the Stow panel
is composed inside this route; a new base route mapped to `ScanHost.Scan`
would tell the machine a Stow panel is visible when none is. The scanner does
not need a screen of its own: NFC is armed app-wide, the resolve sheet floats
above the `NavHost`, and the camera is an in-composition overlay. The
foundation of that change (insets, shapes, icons, dates, the empty state, the
thumb bar's height) landed first; the inventory body of `Scan` — `HomeScreen` —
followed it in redesign step 4 and is what the route composes now.

`HomeScreen`, top to bottom: a 60 dp place bar (the inventory name, its role as
a word and its item count, keeping `scan.inventoryChip` and its destination,
with a 48 dp `home.hub` target at its end); the 28 dp scan strip (`scan.status`,
a polite live region, on the state's `ExtendedColors` container colour, with a
34 dp **Look up** button that opens the manual-entry panel — replacing a
long-press on an unlabelled line whose `onClick` was an empty lambda); the
session notice; the search field (`browse.search`, 250 ms debounce) ABOVE the
list it filters; a scope / sort / rows-cards row; the cap caveat, composed only
when a client-side sort is looking at a partial page; the list, cursor-paged,
each row carrying a reserved photo box, the name and a locate line ellipsised
from the LEFT; the tape strip, expanding OVER the list; and a thumb bar holding
one 56 dp **New item**. `scan.browse` and `scan.settings` retire with the old
idle screen: drilling is a row's own **Open** target, and Settings is one tap
further away through the Hub.

**The colour of the whole screen still carries the scan state.** The owner reads
it from across a room, so every state change floods the screen with that state's
container colour and settles it back into the 28 dp strip over ~800 ms
(`ScanStateBloom`, `BLOOM_MS`). It paints and takes no pointer input, so nothing
under it is blocked while it runs. This replaces `StateBackdrop`, whose
full-bleed wash — and whose 30-second idle dim — the inventory body would
otherwise have cost outright.

Every scan produces a `Resolution` (section 5.3) and the `ResolveSheet` opens
on it. The sheet is hosted above the navigation host (section 4), so it opens
over `Scan`, `Item` and `Browse` alike. Nothing mutates without an explicit tap
on the sheet, so a stray scan is free. Dismissing the sheet returns to the
screen underneath, armed.

Rapid add (**Stow**) is a mode of the `Scan` surface: after "Put things in
this" on a box, every further scan files the scanned item into that box and
appends a row to the Tape (section 5.6). Done returns to idle.

### 3.2 ResolveSheet variants

One sheet, six variants, named after the `Resolution` that selects them. The
`resolve.variant` node renders the state **in English** — "In this inventory",
"In the trash", "In another inventory", "Found in *n* inventories", "This tag
is not used yet", "Could not read that tag" — in the variant's `ExtendedColors`
role (redesign step 5, redesign spec 4.1). It rendered the class name verbatim
until then; the debug-only `scan.state` node still carries the machine's name
for flows that need it.

**Order (redesign spec 4.1, amended here).** Top to bottom: the handle; the
state line; **the place** — a 12/400 "IN", the ancestors as tappable crumbs
(`resolve.crumb.<id>`), and the immediate parent last in a 48 dp
`primaryContainer` chip (`resolve.parent`), all inside `resolve.path`; a crumb
or the chip closes the sheet and opens that level (`ScanInput.OpenCrumb` →
`ScanEffect.OpenPlace` → pop to Scan, push `BrowseRoute(parentId)`); **the
thing** — 64 dp reserved photo, name, stepper, tag badges; **the place strip**
(`resolve.strip`) — a box's children ("Inside this — *n*"), otherwise its
siblings with the scanned one first, ringed and captioned "this one"
("Also in *box*"), each tile `resolve.tile.<id>` opening that item; then the
actions in a bottom band. The place and the strip come from the local
`TagIndex` (`path()`, `childrenOf()`) with no request. The place has three
states that are drawn differently and never collapsed: known (an empty chain
reads "Top level"), building (a skeleton, while the index or the single-item
`GET` has not answered), and not recorded ("Location not recorded"; on a
trashed item, "Where it was is no longer recorded.").

| Variant | Colour | Primary action | Secondary actions |
|---|---|---|---|
| `Here` | live green | Open | quantity ±, Take out of box, Put in box…, Put things in this, also-elsewhere chip |
| `TrashedHere` | amber | Restore | Create a new item on this tag *(name field, not focused)* — exactly these two (redesign spec 10.5); a viewer sees Open (read-only) |
| `Elsewhere` | blue | Switch to *inventory* | — |
| `Several` | blue | one row per match: *inventory* › *item*, tap switches | — |
| `Unknown` | blue | Create item *(name field pre-focused)* | Attach to an existing item… |
| `Failed` | error | Retry | Dismiss; shows the provisional name as a hint when there was one |

The `Unknown` variant is the fast path to a create, not the only one. An item
with no tag is created from `Browse` (4.7) and given a tag afterwards on `Item`
(4.5); `Unknown`'s **Create item** keeps its body
`{"name", "parent_id", "tags": [tag]}` because a scan is exactly the case where
the tag is already in hand.

The `Here` variant renders twice for an index hit: first **provisional** (from
the local index, in under a frame, every mutating control disabled and a
hairline progress bar under the name), then **confirmed** when the server
answers. If the server disagrees the sheet is replaced and the `CORRECTED`
haptic plays. Only the confirmed sheet can write (section 5.4).

A viewer sees the same sheet with every mutating control hidden and a
"Viewer in *inventory*" caption; the role comes from `InventorySummary.role`
of `Session.active`. Controls are hidden, not disabled, for viewers on every
screen, so `403 forbidden` is unreachable by design and a received one is a
bug signal (section 6.7).

### 3.3 Thumb layout rules

- A `ThumbBar` composable is the bottom band of every screen. Every screen's
  **primary action** and every **destructive action** live in it: the sheet's
  primary and secondary actions, **New item** on Home (redesign step 4 replaced
  `Scan`'s **Camera** / **Browse** / **Settings** row with it), **Done** in
  Stow, **Move…** / **Put things in this** / **Trash** on
  `Item`, **Save** / **Cancel** while a field is being edited, **Move here** /
  **Cancel** in a picker, **Empty trash**, **Sign out**, **Leave inventory**,
  **Create invite**.
- **Amended by the redesign (2026-09-13): the bar is as tall as its content.**
  It used to fill a fixed 40 % of the screen whatever it held, which put a
  void above one button on most screens. Now it wraps its content, bottom
  anchored, never shorter than 88 dp and never taller than 45 % of the height
  it is offered (`THUMB_MIN_DP`, `THUMB_MAX_FRACTION`), and scrolls internally
  past that cap so text at 200 % never clips. The guarantee that replaces the
  fixed fraction: **the primary action is bottom-anchored and its centre is
  never more than 120 dp above the navigation bar.** It has two halves. The
  bar's half is mechanical: children are bottom-aligned, the internal scroll
  opens at its end, and the last child's bottom edge is always 12 dp above the
  bar's own — so a 56 dp last child has its centre 40 dp above the navigation
  bar, in every regime including overflow (`ThumbBarHeightTest`). The screen's
  half is a rule: **the primary action is the last child of the bar, or at
  most one 48 dp row above it** (12 + 48 + 12 + 28 = 100 dp). A Save / Cancel
  or Move… / Trash pair is one `Row`, so the pair is the last child. At this
  commit `Item`, Stow, Members and Home put the primary last — Home's bar holds
  one 56 dp **New item** and nothing else, so its centre is 40 dp above the
  navigation bar — and `Browse` puts **New item** above the search field,
  inside the 120 dp. `Settings` does not: its **Save name** / **Change
  password** / **Save inventory name** sit above **Leave inventory**, **Delete
  this inventory** and **Sign out** (`SettingsThumbBar`), so an active Save's
  centre is up to 228 dp above the navigation bar for an owner; the Settings
  rebuild (redesign step 7) moves the active Save to the end of the bar. Until
  then the guarantee is a property of the bar and of every screen but that
  one. One-handed reach survives; the known-height-on-every-screen property
  does not — the primary sits at a different height on different screens, and
  that is accepted. This is a change to this document only:
  docs/design-tokens.md names a default
  button (42 px) and a compact control (34 px) and says nothing about a thumb
  zone; 56/48 dp remain this section's thumb targets and 42/34 the token
  file's in-content controls.
- The area above the bar holds display, navigation targets and inline editing:
  list rows, breadcrumbs, tabs, chips, tap-to-edit fields, and the per-row
  actions that cannot be relocated because they belong to one row (remove a
  tag or property, restore or purge a trash entry, revoke a token, change a
  member's role, remove a member, copy or revoke an invite, Undo / Retry on a
  Tape row). A per-row action is 48 dp and, when destructive, `HoldToConfirm`
  wherever it sits.
- Primary targets 56 dp, secondary 48 dp, 12 dp spacing.
- `ResolveSheet` opens at a fixed 45 % height so the primary action always
  lands under the thumb. It reaches full height two ways: the user drags it
  there, or the soft keyboard comes up — 45 % of what is left above a
  keyboard is not a usable sheet, and `Unknown` asks for focus as it opens,
  so keyboard-up is that variant's ordinary state. The drag target is the
  sheet's handle (`resolve.handle`, 4.4): a vertical drag on it snaps the
  sheet between 45 % and full height, and it exposes the same move as an
  accessibility expand / collapse action, so the gesture is never the only
  way to it. That action always names the height the sheet is actually at,
  keyboard included — it may never offer a move that changes nothing — and
  coming down while the keyboard is what holds the sheet up dismisses focus
  too, so the keyboard leaves with it instead of fighting it.
- Destructive actions (purge, empty trash, delete photo, remove member, revoke
  token, trash an item with children, leave inventory, Switch from inside
  Stow) are `HoldToConfirm`: a 600 ms press with a progress ring. No
  confirmation dialogs anywhere; a dialog's buttons sit mid-screen.
- Errors are banners in the thumb zone, not dialogs.
- The type scale is one step above Material 3 defaults: item names at
  `headlineSmall`, body at `bodyLarge`, the scan status line at `displaySmall`.
- Keep the screen on while `Scan` is visible (setting, default on). The
  backdrop dims to 30 % after 30 s idle and stays armed.
- Portrait locked (`screenOrientation="portrait"`).

### 3.4 Haptic table

`Feedback` is the only vocabulary the UI uses; `Haptics` maps it per platform.
Every haptic has a visible twin (state text, row icon, banner) because Maestro
cannot assert vibration and TalkBack users cannot feel it.

| Feedback | Meaning | API ≥ 30 | API 28–29 |
|---|---|---|---|
| `RESOLVED` | a scan resolved outside a job (any variant except `Failed`); not played in `Stowing` or `Linking`, where the row's feedback replaces it | `PRIMITIVE_CLICK` @1.0 | `createOneShot(20, 180)` |
| `ADDED` | a Tape row reached `Done` or `Undone` | `PRIMITIVE_TICK` @0.4 rising to 0.9 with the session count | `createOneShot(12, 120)` |
| `CORRECTED` | server disagreed with the provisional sheet | `PRIMITIVE_TICK` then `PRIMITIVE_CLICK` | `createWaveform([0,10,60,20], -1)` |
| `REFUSED` | a row was refused locally or by the API (self, cycle, foreign, conflict); a scan dropped by a full channel; a code rejected by tag hygiene (5.4) | `PRIMITIVE_LOW_TICK` ×2 | `createWaveform([0,25,80,25], -1)` |
| `NEUTRAL` | no-op (duplicate within 1500 ms, already in this box, a queued scan replaced, a scan on a scan-inert screen) | `PRIMITIVE_TICK` @0.3 | `createOneShot(10, 80)` |
| `ERROR` | transport or server failure | `createOneShot(120, 200)` | same |

`Settings › Haptics` disables all of them. No sound, ever.

## 4. Screens and navigation

Single `MainActivity` (`launchMode="singleTask"`, portrait), one `NavHost` in
`commonMain` with `@Serializable` routes. Two graphs: `SignIn` while
`Session.current == null`, `Main` otherwise; the switch is a state, not a
navigation, so a 401 wipe can swap graphs from anywhere.

```kotlin
@Serializable object SignInRoute
@Serializable object ScanRoute                       // start of Main, never popped
@Serializable data class ItemRoute(val id: String)
@Serializable data class PhotoRoute(val itemId: String, val capture: Boolean)
@Serializable data class BrowseRoute(
    val parentId: String? = null,
    val pickMoveOf: String? = null,                   // MoveTarget mode: the item being moved
    val pickAttachTag: String? = null,                // AttachTarget mode: the tag being linked
)
@Serializable object InventoriesRoute
@Serializable object SettingsRoute
@Serializable object MembersRoute
```

Pick modes are two nullable strings rather than a sealed type because
type-safe Navigation serialises route arguments as primitives; at most one of
them is set. `ResolveSheet` is an in-tree modal sheet composed in `TaldroApp`
above the `NavHost` — a scrim plus a bottom-aligned surface at 45 % height, in
the same composition — driven by `ScanViewModel`, so it can open over
whichever screen is on top; a tap on the scrim dismisses it. It is not a
route, and it is not a `ModalBottomSheet`: that renders in a window of its
own, a second Compose root which the one `testTagsAsResourceId` node in
`MainActivity` (9.3) does not reach, so no `resolve.*` tag would become a
resource id and Maestro, which selects by `id:` only, could address none of
them. `Stow` and the camera are modes of `ScanRoute`.

Opening an item goes through one function:

```kotlin
class Navigator(private val nav: NavHostController) {
    val itemOnTop: StateFlow<String?>                 // ItemRoute.id of the current entry, else null
    /** From the sheet or a Tape row: pops to Scan first so sheet-opened items never stack. */
    fun openItemFromScan(id: String)
    /** From a child row on Item or a row on Browse: pushes; Back returns to the screen it came from. */
    fun pushItem(id: String)
    /** From a crumb on Item: never pushes. Pops to the existing ItemRoute(id) when one is on the
     *  stack; otherwise pops every Item entry above the nearest non-Item entry and pushes the
     *  ancestor in their place. */
    fun openAncestor(id: String)
}
```

All three first compare `id` with `itemOnTop`: when equal, nothing is
navigated and `ItemViewModel.flash()` is called (a double NFC read, or a
re-scan of the open item). `openItemFromScan` then navigates with
`popUpTo(ScanRoute) { inclusive = false }`, so the back stack under a
sheet-opened item is always exactly `Scan`. `pushItem` pushes. `openAncestor`
pops: `popBackStack(ItemRoute(id), inclusive = false)` when that entry exists
(type-safe Navigation matches the route's arguments), otherwise `popUpTo` the
nearest `Scan` or `Browse` entry and `navigate(ItemRoute(id))`. Because crumbs
never push and every push from `Item` is a child of the item on top, the
`Item` entries on the stack always form one descending path of the tree: their
number is bounded by tree depth, and Back always means "up one level" or "back
to where I came from". `launchSingleTop` is not used: it matches the
destination, not its arguments, and would collapse every `Item` → `Item`
navigation into one entry.

Scans are routed by where they arrive. `AppGraph.scanContext` is a
`MutableStateFlow<ScanContext>` with two writers and one rule each.
`TaldroApp` writes the host half from the current back-stack entry, with
`dirty = false` for every new top entry **but `Item`**, because the screen
that held unsaved input is no longer the visible one. `ItemRoute` is the one
exception: its unsaved edit lives in a retained `ItemViewModel` that survives
being covered, so an `Item` that comes back to the top still holds it and
re-reports it itself (4.5), and a `false` written here would race that report.
Every other surface with unsaved input keeps its text in composition state
that dies with the screen and reports clean as it goes, so writing `false` for
those entries is redundant rather than wrong — and writing it is the only
thing that clears the flag when an `Item` is left, because `Item` reports no
change on the way out. Whatever holds unsaved text input —
`ItemViewModel`, the Stow panel's rename field through `ScanViewModel`, the
`Unknown` sheet's name field; not `Browse`'s search field, which holds none —
writes `dirty` into the flow itself and, once the flag is clear again, sends
`ScanInput.FieldSettled`, so the context is already clean when the scan
queued behind the field is released (5.9). A flag handed to a composable
that folds it into the context on its next run would reach the pipeline a
frame after the `FieldSettled` of the same tap, and the released scan would
queue again. `FieldSettled` reaches the machine as `ScanEvent.FieldSettled`
on the pipeline's event channel rather than as a reduction of its own (5.6).
A scan still waiting in that channel carries the `ScanContext` snapshot taken
when it was submitted, `dirty` and all; reduced ahead of it, `FieldSettled`
would find nothing queued yet, and the scan behind it would queue against a
field that has already settled, leaving the chip up until that field is
dirtied and settled a second time. On the channel it is ordered behind the
scan and releases it. It is not ordered against an input that is reduced
directly: an input sent through `ScanPipeline.input` in the same tap is
reduced ahead of a `FieldSettled` that has gone to the channel, which is why
`Queued` answers `Done` — the one such pair the app makes, a Tape row's
**Open** — explicitly, rather than relying on the order the two were sent in
(4.3, 5.9). The pipeline reads the context when a tag arrives and
receives every change of it, from either writer, as
`ScanInput.ContextChanged`, which is what ends a job whose screen has left
the top (section 5.9):

```kotlin
data class ScanContext(
    val host: ScanHost,           // Scan, Item, Browse, Inert
    val itemOnTop: String?,       // ItemRoute.id when host == Item
    val dirty: Boolean,           // a text field on the visible screen has unsaved input
    val pickMoveOf: String?,      // Browse in MoveTarget mode
    val pickAttachTag: String?,   // Browse in AttachTarget mode
)
```

| Screen on top | `host` | A scan does |
|---|---|---|
| `Scan` | `Scan` | resolves; sheet or Stow row |
| `Item` | `Item` | `Linking`: links; same item: header flash; else resolves and the sheet opens over `Item` |
| `Browse`, no pick | `Browse` | resolves; the sheet opens over `Browse` |
| `Browse`, `AttachTarget` | `Browse` | a `Here` selects that item as the target; anything else `NEUTRAL` |
| `Browse`, `MoveTarget` | `Browse` | a `Here` that is neither the moved item nor one of its descendants (index guard, section 4.7) selects it as the target; anything else `NEUTRAL` |
| any of the above with `dirty` | — | `Queued`: chip "1 scan waiting"; the surface the scan interrupted — the sheet, the Stow panel, the `Linking` banner — stays up and keeps its text, and the scan resolves into that surface when the field is saved, cleared or discarded (5.9) |
| `Inventories`, `Settings`, `Members`, `Photo` | `Inert` | dropped with `NEUTRAL`; no sheet |
| `SignIn` graph | — | scanner disarmed |

testTag convention: `<screen>.<element>[.<qualifier>]`, lower camel after the
dot, ASCII. Qualifiers are server ids (`item.child.<itemId>`,
`inventories.row.<inventoryId>`) or zero-based positions (`item.tag.0`); a
testTag never contains a tag value or a name. `testTagsAsResourceId = true` is
set once, in `androidApp`'s `MainActivity`, on a root semantics node wrapped
around `TaldroApp` (section 9.3), so Maestro's `id:` selector matches every
tag. Maestro flows select by `id:` only.

### 4.1 SignIn

- Purpose: obtain a device token, or register with an invite; the only place
  the server URL is visible.
- Elements: base URL field (prefilled from the `base_url` launch extra in debug,
  else the last-used origin — `LastBaseUrl` (7.4), a small preference of its
  own written whenever `BaseUrl.set` accepts an origin, kept outside the
  session record and so surviving a sign-out and a cold start (6.2) — else
  `https://api.taldro.com`;
  the value is an
  origin without `/api/v1`, section 6.1); email; password; **Sign in**;
  **Have an invite?** expander with invite code, display name, **Register**;
  an invite preview line filled from `GET /invites/{code}` (debounced 400 ms)
  reading "*inventory* as *role*"; inline error line.
- API: `POST /auth/login` (email, password, token name
  `"<device model> (taldro)"`); `POST /auth/register` (email, password, display
  name, invite code, token name); `GET /invites/{code}`. **Register** with the
  code field empty sends the request without an invite code: the server ignores
  the code when bootstrapping the first user (API section 5) and otherwise
  answers 422 `validation_failed` with a field error on `invite_code`, which
  renders inline as "Invite code needed". A code that is filled in but
  unknown is a different answer, 404 `not_found`, rendered as "Unknown code"
  (6.7).
- testTags: `signin.root`, `signin.baseUrl`, `signin.email`, `signin.password`,
  `signin.submit`, `signin.registerToggle`, `signin.inviteCode`,
  `signin.invitePreview`, `signin.displayName`, `signin.register`,
  `signin.error`, `signin.errorCode`, `signin.progress`.
- Back: leaves the app.

### 4.2 Inventories

- Purpose: choose the active inventory; create one; join one by invite code.
  Shown while `Session.mustPickInventory` is true (6.2) — after a sign-in or
  a restore that could not pick an active inventory, and when the active
  inventory stops being visible with zero or several left (section 6.8) —
  and from the inventory chip on `Scan`.
- Elements: rows from `GET /inventories` (name, role chip, `item_count`), the
  active one marked; **Create** with a name field; **Join with a code** with a
  code field, preview from `GET /invites/{code}` and **Join**; refresh; a
  reason line with **Dismiss** when the screen was entered because the active
  inventory went away ("You no longer have access to *name*").
- API: `GET /inventories`; `POST /inventories`; `GET /invites/{code}`;
  `POST /invites/{code}/accept`. Selecting a row calls
  `Session.selectInventory(id)` (section 6.2). **Join** calls
  `InventoryRepository.acceptInvite(code)`, whose 2xx body is the joined
  inventory as `InventorySummary` (the representation the register response
  carries; verification item, 11.6); the repository inserts that summary
  into the `inventories` `ListCache` entry, or replaces its `id` there,
  rather than invalidating it, and the view model then calls
  `Session.selectInventory(summary)` with it — the joined inventory is not
  yet in `Session.inventories`, and the summary variant needs no fetch — and
  pops to `Scan`. The joined inventory is identified by the returned `id`
  only — the preview's `inventory_name` is not unique — and because accept
  is idempotent (API section 7), joining an inventory the user is already in
  selects it. A rejected code renders inline per 6.7.
- testTags: `inventories.root`, `inventories.list`,
  `inventories.row.<inventoryId>`, `inventories.create`,
  `inventories.createName`, `inventories.createConfirm`, `inventories.join`,
  `inventories.joinCode`, `inventories.joinPreview`, `inventories.joinConfirm`,
  `inventories.refresh`, `inventories.empty`, `inventories.reason`,
  `inventories.reasonDismiss`, `inventories.error`, `inventories.errorCode`.
- Back: to `Scan` when an active inventory exists; otherwise disabled (the app
  cannot run without one) and the screen says so.

### 4.3 Scan

- Purpose: the armed surface; hosts the state machine of section 5 and renders
  one of three modes: **Idle** (armed, waiting), **Camera** (CameraX preview
  replacing the backdrop, `CodeScanner` collecting), **Stow** (rapid add).
- Elements, Idle: full-bleed backdrop carrying the state colour; status line
  ("Hold a tag to the back of the phone", "NFC is off", "This phone has no
  NFC — use the camera", "Tap to scan" on gesture platforms); inventory chip
  top-left (name + role, tap → `Inventories`); session Tape strip ("3 changes
  this session", tap expands the whole Tape with per-row Undo / Retry / Open);
  `ThumbBar` with **Camera** (56 dp, primary), **Browse & add** (left),
  **Settings** (right); a manual-entry field behind a long-press on the status
  line, which looks a code up and never creates: creating without a tag is
  `Browse`'s **New item** (4.7); error banner slot. In debug builds a caption
  node with testTag `scan.state` renders `ScanState.name` verbatim.
- Elements, Camera: preview, torch toggle, close; the permission rationale
  state with **Allow camera** and **Open settings**.
- Elements, Stow: box name and ancestor path in a sticky header; a large
  running count of this Stow session's rows in `Done` or `Undoing`
  (section 5.6); this
  session's Tape rows newest first, each with thumbnail, name, status icon,
  **Undo** / **Retry** / **Open**, and for rows that created an item an inline
  rename field; a persistent "Scanning into *box*" banner; **Done**; refusal
  banner slot with **Switch** (`HoldToConfirm`) for foreign matches. A scan
  that arrives while a rename field holds text waits as
  `Queued(resume = Stowing)`: the panel stays up, the field keeps its text,
  and the queued chip shows until the field is saved or cleared (5.9).
  While that scan waits, **Done** and the banner's **Switch** are composed
  disabled and the chip is what says why: ending the session or leaving the
  inventory would take the rename field, and the text in it, out from under
  the waiting scan. The rename field stays editable, because settling it is
  the way out, and a Tape row's **Open** stays enabled: it settles the field
  itself, and the `Done` it sends releases the waiting scan in the same
  transition that ends the session, so nothing is dropped and nothing is
  filed into the box afterwards (5.9).
- testTags: `scan.root`, `scan.state`, `scan.status`, `scan.notice`,
  `scan.inventoryChip`,
  `scan.camera`, `scan.cameraClose`, `scan.torch`, `scan.cameraPermission`,
  `scan.cameraSettings`, `scan.browse`, `scan.settings`, `scan.manualEntry`,
  `scan.manualSubmit`, `scan.banner`, `scan.bannerCode`, `scan.bannerRetry`,
  `scan.tapeStrip`, `scan.queuedChip`, `tape.row.<n>`, `tape.row.status.<n>`,
  `tape.row.undo.<n>`, `tape.row.retry.<n>`, `tape.row.rename.<n>`,
  `tape.row.open.<n>`, `stow.header`, `stow.boxName`, `stow.boxPath`,
  `stow.count`, `stow.done`, `stow.banner`, `stow.bannerCode`,
  `stow.bannerSwitch`.
- `tape.row.<n>` indexes the list that is visible: the current Stow session's
  rows inside Stow, the whole Tape in the expanded strip on Idle. Only one of
  the two is composed at a time. `tape.row.open.<n>` calls
  `Navigator.openItemFromScan(row.itemId)`; it is absent when `itemId` is
  null. Inside Stow, `tape.row.open.<n>` (and **Open** on a
  `Refused(TagTaken)` row) first settles the rename field and then sends
  `Done` through `ScanViewModel`, so
  `Stowing` ends — the header, count and banner go, the rows stay in the
  Tape — and only then navigates; `Stowing` also ends whenever the Stow panel
  stops being the top-most destination for any other reason (5.9), so a scan
  on the opened `Item` resolves through the sheet and is never re-parented by
  a `StowController` the user cannot see. The two do not travel together: the
  settle reaches the machine on the event channel and the `Done` as a
  reduction of its own (section 4), so with a scan waiting it is `Done` that
  arrives in `Queued`, where 5.9's row for it releases that scan and ends the
  session in the one transition. The released scan carries no job, so it
  resolves through the sheet like any other scan made after Stow was left:
  it is not lost, and it is not filed into a box the user has stopped
  looking at. `tape.row.undo.<n>` is composed on
  `Done` rows with effects and,
  labelled **Retry undo**, on `UndoFailed(retryable = true)` rows (5.6);
  `tape.row.retry.<n>` on `Failed(retryable = true)` rows. Neither exists on
  `Pending`, `Undoing`, `Undone` or `Refused` rows. `tape.row.status.<n>`
  renders the `RowStatus` class name.
- Back: Idle → leaves the app, which is the system's default and needs no
  handler. Camera → Idle. Stow → Done → Idle. With the sheet open → dismiss
  the sheet (4.4). With a scan queued behind a dirty field — the Stow panel's
  rename field, the sheet's name field — Back does neither: it discards that
  field's unsaved text, which settles the field and releases the scan into
  the surface it interrupted (5.9), and a second Back then does the ordinary
  thing. Each surface carries the handler for its own text or mode — the
  sheet host, the Stow panel, the camera, and `Item` on its own rule (4.5) —
  and Idle carries none, so Back there falls through to the system.

### 4.4 ResolveSheet

- Purpose: answer "what did I just scan?" and offer the actions of section 3.2.
- Elements: 64 dp thumbnail; name at `headlineSmall`; ancestor path
  ("Garage › Shelf 2 › Bin 4", parent name from the index immediately, full
  path from `GET /inventories/{inv}/items/{id}` when it arrives, for a live
  item only: that read answers 404 for a trashed one, 6.6); quantity
  stepper with value (clamped to 0…1 000 000, API section 10); primary action;
  secondary actions; also-elsewhere chip; the `Several` chooser rows; the
  `Unknown` name field; the `Failed` message with the provisional hint; the
  dismiss control; the handle above it, whose vertical drag snaps the sheet
  between 45 % and full height and which exposes that move as an
  accessibility expand / collapse action as well (3.3); the scrim behind the
  sheet, whose tap dismisses it.
- testTags: `resolve.sheet`, `resolve.scrim`, `resolve.handle`,
  `resolve.variant` (text: the state in English, 3.2), `resolve.name`,
  `resolve.path`, `resolve.parent`, `resolve.crumb.<id>`, `resolve.strip`,
  `resolve.tile.<id>`, `resolve.thumb`,
  `resolve.qtyMinus`, `resolve.qtyPlus`, `resolve.qtyValue`,
  `resolve.primary`, `resolve.open`, `resolve.checkOut`, `resolve.putInBox`,
  `resolve.stowInto`, `resolve.restore`, `resolve.switch`,
  `resolve.match.<n>`, `resolve.elsewhereChip`, `resolve.createName`,
  `resolve.createNumber`, `resolve.number` (the scanned thing's number, under
  the name and inside the thing row's TWO-line budget — the sheet opens at 45 %
  and that row is its last visible one, so a third line falls below the fold:
  a numbered item spends one line on its number and one on its name),
  `resolve.retired`,
  `resolve.create`, `resolve.attach`, `resolve.retry`, `resolve.dismiss`,
  `resolve.viewerNote`, `resolve.progress`, `resolve.error`,
  `resolve.errorCode`.
- A scan that arrives while a text field is dirty and the sheet is up waits as
  `Queued(resume = <this sheet's own state>)`, whatever the variant: the sheet
  is the surface the scan interrupted, so it is the surface it resumes into,
  and it stays up unchanged while the scan waits. The dirty field is either
  the `Unknown` variant's own name field or, under any other variant, a field
  on the screen the sheet opened over — an `Item` editor (4.5). The queued
  chip (`scan.queuedChip`) shows in the sheet and **only** there: the chip
  belongs to the surface the scan will resume into, so the screen underneath
  draws none while a sheet is the resume target, and the tag stays on one node
  (5.9). The auto-dismiss cannot close a sheet a scan is waiting behind —
  `Queued` drops the timer, because closing would take the scan with it — and
  on `Unknown` it was never armed at all. **Create** performs the
  create and releases the scan in the same transition; settling the field
  — saved, cleared or discarded — releases it through `FieldSettled` (5.9).
  Nothing typed is lost to a scan.
- Back: dismisses the sheet; state → `Idle`. With a scan queued behind the
  sheet's own name field it discards the typed name instead, which settles the
  field and releases the scan (4.3, 5.9); behind a field on the screen
  underneath, which the sheet cannot settle, Back is the dismiss it always
  is, and the waiting scan goes with the surface (5.9). The sheet also
  dismisses itself
  8 s after the last interaction in any resolved variant except `Unknown`,
  which never arms the timer, typed or not: that sheet exists because the user
  has to invent a name for a thing they are still picking up, and eight
  seconds is not long enough to do it. It waits for them, and only **Create**,
  **Attach**, a tap outside, Back or another scan closes it. The timer is
  paused while a write from the sheet is in flight.

### 4.5 Item

- Purpose: everything about one item; the only screen with free text beyond a
  name.
- Elements: image header (tap → `Photo` view; empty → **Add photo** →
  `Photo` capture); tap-to-edit name, description, quantity and **number**
  (each edit is its own **Save**/**Cancel** pair in the `ThumbBar`, one
  `PATCH` with only the changed field, section 6.1); ancestor breadcrumb built from the `path` of
  the single-item `GET` (each crumb → `Navigator.openAncestor(id)`, which
  never pushes, section 4); properties list with add and remove rows and
  inline key/value editing (each save goes through
  `ItemRepository.setProperty` / `removeProperty`, the read-modify-write rule
  of section 5.8); tags list with per-tag remove (`removeTag`) and one **Tag**
  field with three ways to fill it, all writing the same thing: typing or
  pasting into the field itself (`TagHygiene` locally, then
  `ItemRepository.addTag`), **Scan NFC tag** (enters `Linking(itemId)`,
  section 5.7; the screen shows a blue banner "Hold the new tag to the phone"
  with **Cancel**, and on gesture platforms the button itself calls
  `TagScanner.arm()`) and **Scan QR code** (the camera panel of 4.3, whose
  payload fills the same field; task 12). Exactly one of three arrangements is
  composed at a time — the empty field with **Scan NFC tag** and **Scan QR
  code** under it, the filled field with **Scan QR code** still under it and
  the `ThumbBar`'s **Save** / **Cancel**, or the `Linking` banner — so a typed
  value and an armed NFC read can never contend, while the camera, which
  reaches no part of the scan pipeline, stays one tap away at every point in
  the typing. Opening another editor (name, description, quantity, a property)
  discards a tag being typed, exactly as switching between those editors
  already discards each other's draft.

  **The number** (API section 9) sits on its own row directly under the name
  as an outlined monospace badge, `№ 000-042`, on `item.number` — under and
  not beside, because a `Row` measures its unweighted children first and a
  badge holding a 64-character custom number starved the `weight(1f)` name; an editable item that has
  none carries **Add a number** on that same tag instead, and a viewer looking
  at an unnumbered item gets no node at all — the same trade the quantity row
  makes at one. Tapping either opens `item.numberField`, the fourth field of
  the single-field edit machine: any text up to 64 characters is a number
  ("the label someone already printed"), and an EMPTY box removes it, which
  travels as `NullableField.NUMBER` because `explicitNulls = false` would
  otherwise erase the null and leave the number alone. Both 409s that answer
  this field land on `item.fieldError.number`: `tag_taken` — which tags and
  numbers share, because they share one namespace — is routed by whichever
  editor is open, and `number_retired` says the string belonged to a deleted
  item and points at the inventory's own setting. A `tags` list carrying the
  item's own number is a 422 on `tags` and lands on the Tag field's node. A tag being typed is unsaved input and
  counts towards `ScanContext.dirty`; a scan arriving meanwhile shows
  `scan.queuedChip` in the `ThumbBar` and lands on the next save or cancel
  (section 4); children list from
  `GET /inventories/{inv}/items?parent={id}&limit=1000` through
  `ItemRepository.children(id)` and the `children:<id>` `ListCache` key
  (section 6.3), rendered from the page with name and `child_count` (tap →
  `Navigator.pushItem(childId)`; a box with more than 1000 live children shows
  a "first 1000" footer, as search does); **Browse & add inside** under that
  list (`Navigator.openBrowse(BrowseRoute(parentId = itemId))`, composed for
  every role because opening a level is a read), which is the only way into
  this item's own level: `Browse` composes an **Enter** chevron only on rows
  with `child_count > 0` (4.7), so without it the level of an empty box could
  never be opened and **New item** could never create anything inside one;
  `ThumbBar`: **Move…** (→ `Browse` in
  `MoveTarget` mode), **Put things in this** (→ `Scan` in Stow), **Trash**
  (`HoldToConfirm` when `child_count > 0`).
- Refresh on return: `ItemScreen` observes the lifecycle of its
  `NavBackStackEntry` and calls `ItemViewModel.refresh()` on every
  `ON_RESUME`, so the item is fetched on entry and again each time the entry
  returns to the top of the stack — after `Browse` in `MoveTarget` mode pops
  back (moved or cancelled), after `Photo`, after a child `Item`. This is the
  only rule; no picker pushes a result back. It is load-bearing for `path`: a
  `PATCH` response carries no `path` (API section 8), so a move performed
  from the picker reaches the breadcrumb through this re-fetch alone, and
  flow 10 asserts `item.crumb.${E2E_BOX_A_ID}` on it. The children list
  refetches on the same return because the write invalidated its
  `children:` key (6.6). The cached copy renders meanwhile (6.3).
- Reporting `dirty`: `Item` is the one screen the provider leaves
  `ScanContext.dirty` alone for (section 4), so `ItemViewModel` reports it on
  its own at both edges the provider cannot see. The same `ON_RESUME`
  re-reports the flag, because an entry that was covered — by a pushed `Item`,
  by `Browse`, by `Photo` — comes back with its editor still open while
  whatever was on top meanwhile has settled the context, and a scan would
  otherwise land on unsaved input. A save the server refuses (6.7) leaves the
  editor open, which is unsaved input again, so `dirty` is reported once more
  when the write fails; the field was settled before the request went out, so
  a queued scan is never held by a write in flight. `FieldSettled` goes out
  only on the edge from dirty to clean, so re-reporting the same value
  announces nothing.
- API: `GET /inventories/{inv}/items/{id}` on entry and on every return to
  the top (the rule above; the item, its `path` and
  its `child_count`; the single-item representation carries no children).
  That read serves live items only (6.6): on a 404 naming the item the screen
  looks the id up in `GET .../trash` before it shows `item.gone`; an item the
  listing holds renders as the trashed variant from its entry's `item`, and
  because the listing holds only the roots of trashed subtrees, an item
  trashed with its box is `item.gone`;
  `GET /inventories/{inv}/items?parent={id}&limit=1000` for the children list;
  `PATCH .../items/{id}` per save; `DELETE .../items/{id}` for trash, followed
  by the same `GET`, whose 404 goes through the trash listing, so the screen
  re-renders in place as the trashed variant with **Restore** one tap away;
  tag and property changes follow the read-modify-write rule (section 5.8). A
  typed tag, a pasted one and one filled in from a QR payload are the same
  read-modify-write `addTag` a tag held to the phone takes (5.8); a 409
  `tag_taken` renders on `item.fieldError.tags`.
- testTags: `item.root`, `item.goneBack`, `item.image`, `item.addPhoto`,
  `item.name`,
  `item.nameField`, `item.description`, `item.descriptionField`,
  `item.quantity`, `item.qtyMinus`, `item.qtyPlus`, `item.save`,
  `item.cancel`, `item.crumb.<itemId>`, `item.prop.<n>`,
  `item.propKey.<n>`, `item.propValue.<n>`, `item.propRemove.<n>`,
  `item.propAdd`, `item.tag.<n>`, `item.tagRemove.<n>`, `item.tagField`,
  `item.tagAddByScan`, `item.tagCamera`,
  `item.linkingBanner`, `item.linkingCancel`, `item.child.<itemId>`,
  `item.browseChildren`,
  `item.move`, `item.stowInto`, `item.trash`, `item.trashedBanner`,
  `item.restore`, `item.fieldError.<field>`, `item.error`, `item.errorCode`,
  `item.errorRetry`, `item.gone`, `item.flash`, and `scan.queuedChip` — Scan's
  own constant, reused by this screen's `ThumbBar` while a read waits behind a
  dirty field, so the one-tag-per-node rule of 9.3 still reads.
- Trashed variant: amber banner "In trash since *date*", edits hidden,
  **Restore** in the `ThumbBar`. Viewer variant: edits hidden, caption
  "Viewer in *inventory*". `item.flash` is a node that exists for 600 ms after
  `ItemViewModel.flash()`, so a flow can assert the double-read rule.
- Back: pops to whatever opened it (`Scan`, `Browse`, another `Item`). A dirty
  field prompts nothing: Back cancels the edit first, then pops. A tag being
  typed is a dirty field like any other — Back clears it first, then pops. Back
  in `Linking` cancels the link first.

### 4.6 Photo

- Purpose: capture or view the item's single image.
- Elements, capture: CameraX preview, shutter, gallery pick, confirm, retake.
  View: full-screen zoomable image (thumb as placeholder), **Replace**,
  **Delete** (`HoldToConfirm`), close.
- API: `PATCH .../items/{id}` `{"image": {"base64": …, "mime": "image/jpeg"}}`
  after `compressForUpload` (longest edge 2048 px, JPEG q85); `{"image": null}`
  to delete (section 6.1 explains how the null is sent). Bytes are read
  through the authenticated Coil loader (section 6.5).
- testTags: `photo.root`, `photo.preview`, `photo.shutter`, `photo.pick`,
  `photo.confirm`, `photo.retake`, `photo.image`, `photo.replace`,
  `photo.delete`, `photo.close`, `photo.progress`, `photo.error`,
  `photo.errorCode`.
- Back: to `Item`.

### 4.7 Browse

- Purpose: the three things scanning cannot do (find an untagged item; create
  one; see what is in a box you are not holding), and the two pickers.
- Elements: **New item** above the search field in the `ThumbBar` (Items mode
  only, not in a pick mode, hidden for viewers): a 48 dp toggle that replaces
  the search field with a name field and an **Add** button, creating into the
  level on screen — `parent_id` is the level's box, null at the top — with no
  tags and no Tape row. Opening it clears the search, so the list behind the
  panel is the level the item will land in; there is no second destination to
  name. On success the app pushes the created `Item` (4.5), where the tag field
  is; the level behind it has refetched when Back returns to it. Then: search
  field pinned at the bottom of the `ThumbBar` (Items mode
  only; hidden in Trash mode, whose listing accepts no `q`), results above it;
  segmented control **Items / Trash**; breadcrumb when drilled into a box;
  **Up**; rows with 44 dp thumbnail, name, `child_count` chip, tag glyph when
  `tags` is non-empty, and — on rows with `child_count > 0` — a trailing 48 dp
  **Enter** chevron. A row has two targets: tapping its body opens the item
  (`Navigator.pushItem(id)`; Back returns to this level), tapping **Enter**
  pushes `BrowseRoute(parentId = id)`, one level down. The breadcrumb of a
  level is the `path` of its box from `GET /inventories/{inv}/items/{parentId}`
  (served from `ItemCache` when present, one small `GET` otherwise, in
  parallel with the children page) plus the box's own name; tapping a crumb
  pops back to the level that shows it (`popBackStack(BrowseRoute(parentId =
  crumbId))`, the root crumb to `parentId = null`), which always exists
  because a level is only ever entered from the level above. Items mode with a
  query → `GET .../items?q=&limit=50` (debounced 250 ms, server-side, active
  inventory only; results are capped at 50 and `next_cursor` is not followed —
  the field says "first 50 matches"; result rows open and enter exactly like
  level rows); without a query → `GET .../items?parent=root` or
  `?parent=<id>` through `ItemRepository.children` and the `children:` keys of
  `ListCache` (section 6.3), so a level and `Item`'s children list share one
  cached page. Trash mode → `GET .../trash`, rows with `contains`, per-row
  **Restore**, **Purge** (`HoldToConfirm`), and **Empty trash**
  (`HoldToConfirm`, in the `ThumbBar`); a trash row's body opens the trashed
  `Item` variant read-only (section 4.5); the API caps the listing at 1000
  entries and the screen says so in a footer when it receives that many.
- Pick modes (Items mode only; the Trash tab is not composed): `MoveTarget`
  (`pickMoveOf`) shows a **Move here** bar. A row tap **selects** that item as
  the target (highlighted) instead of opening it; **Enter** still drills so a
  nested box can be picked; a pinned first row **Top level** at the root level
  (`browse.pickRoot`) selects "no box" (`parent_id: null`). The moved item
  itself and its descendants are disabled (descendants computed from the index
  by walking `parentId`, and re-checked by the server's `cycle`). **Move here**
  performs `Perform(MoveController(pickMoveOf, target))` for the selected
  target, or, with nothing selected, for the box whose level is open (root →
  `null`). `AttachTarget` (`pickAttachTag`) works the same way with an **Attach
  here** bar and no **Top level** row; it performs
  `Perform(LinkTagController(target), Resolution.Unknown(pickAttachTag))` —
  there was no fresh scan, so the controller's server-side `tag_taken` handling
  (5.7) is the guard. In both modes a scan of a `Here` item selects it as the
  target (section 4). Both pop back on success and hand nothing back —
`Item`, when it is the caller, refreshes itself on return (4.5); **Cancel**
pops without a call.
- testTags: `browse.root`, `browse.search`, `browse.tabItems`,
  `browse.tabTrash`, `browse.create`, `browse.createName`,
  `browse.createNumber` (beside the name on ONE row, not under it: the
  `ThumbBar` caps at 45 % and a second full-width field pushed **Add** off the
  bottom edge),
  `browse.createConfirm`, `browse.up`, `browse.crumbRoot`,
  `browse.crumb.<itemId>`,
  `browse.row.<itemId>`, `browse.enter.<itemId>`, `browse.restore.<itemId>`,
  `browse.purge.<itemId>`, `browse.emptyTrash`, `browse.empty`,
  `browse.pickHere`, `browse.pickRoot`, `browse.pickCancel`, `browse.error`,
  `browse.errorCode`, `browse.errorRetry`. There is no positional
  `browse.row.<n>`: a node carries one `testTag` (9.3), and rows are keyed by
  the server id the runner exports.
- Back: pops one level while drilled in (the same as **Up**); at the root
  level, pops to the caller (`Scan`, or `Item` for **Move…**).

### 4.8 Settings

- Purpose: everything that is not scanning, kept short.
- Elements: active inventory card (name, role; for an owner the name is an
  inline edit with its own **Save inventory name** in the `ThumbBar` →
  `PATCH /inventories/{inv}` with `{"name"}`, whose `InventorySummary` refreshes
  `Session.inventories` so the chip on `Scan` renames too; **Members &
  invites** → `Members`; **Leave inventory**, `HoldToConfirm`, then the
  inventory-gone rule of section 6.8; **Delete inventory** for an owner,
  `HoldToConfirm` → `DELETE /inventories/{inv}`, which deletes everything in
  it and goes through the same inventory-gone rule; a **Numbering** block for
  an owner — **Number new items automatically** (`numbering` `auto` / `off`),
  **Next number** over the counter's integer 0…1 000 000 with `000-042`
  previewed under it, and **Numbers of deleted items stay taken**, which is
  `!reuse_numbers` because that is the owner's own sentence — saved as ONE
  `PATCH /inventories/{inv}` carrying all three beside the `name` the API
  requires on every one of them, then a refetch, because the counter may
  already be past what was set (API section 9); **Switch** →
  `Inventories`); account (display name
  inline edit → `PATCH /me`; **Change password** with current and new fields →
  `POST /me/password`, after which the token list is refetched because the
  server revoked every other token; **Delete account**, `HoldToConfirm`, with
  the current password beside it → `DELETE /me` with `{"password"}`: a 401
  `invalid_credentials` renders on that field, a 409 `last_owner` renders the
  inventories that would be left without an owner and says to hand them over or
  delete them first, and a 204 wipes the session exactly as a sign-out does);
  this account's tokens from
  `GET /me/tokens` with the current one marked and per-row **Revoke**
  (`HoldToConfirm`, `DELETE /me/tokens/{id}`; on the row marked `current` the
  action is labelled **Sign out** and behaves as the sign-out below); scanner
  preferences (haptics, keep screen on); server URL read-only; **Sign out**
  (`POST /auth/logout` best effort, then wipe); version.
- API: `PATCH /me`; `POST /me/password`; `GET /me/tokens`;
  `DELETE /me/tokens/{id}`; `DELETE /me`; `PATCH /inventories/{inv}`;
  `DELETE /inventories/{inv}`; `DELETE /inventories/{inv}/members/{user}` with
  the caller's own id for leave; `POST /auth/logout`. The two inventory writes
  are owner-only — the three numbering settings with them —: hidden, not
  disabled, for anyone whose
  `InventorySummary.role` is not `owner`, like every other role-gated control
  (3.2), and refused by the view model anyway. Deleting the account is not
  role-gated — a `last_owner` 409 is the server's answer for the one case it
  cannot allow.
- testTags: `settings.root`, `settings.inventoryName`,
  `settings.inventoryNameField`, `settings.inventoryNameSave`,
  `settings.inventoryRole`, `settings.numberingAuto`, `settings.nextNumber`,
  `settings.reuseNumbers`, `settings.numberingSave`,
  `settings.members`, `settings.leave`,
  `settings.deleteInventory`,
  `settings.switch`, `settings.displayName`, `settings.displayNameField`,
  `settings.displayNameSave`, `settings.passwordCurrent`,
  `settings.passwordNew`, `settings.passwordSave`,
  `settings.deleteAccountPassword`, `settings.deleteAccount`,
  `settings.token.<tokenId>`,
  `settings.tokenRevoke.<tokenId>`, `settings.haptics`,
  `settings.keepAwake`, `settings.baseUrl`, `settings.signOut`,
  `settings.version`, `settings.error`, `settings.errorCode`,
  `settings.fieldError.<field>`.
- Back: to `Scan`.

### 4.9 Members

- Purpose: who is in the active inventory and how they get in.
- Elements: members from `GET /inventories/{inv}/members` (display name,
  email, role); for owners a role chooser per row (`PATCH .../members/{user}`)
  and **Remove** (`HoldToConfirm`, `DELETE .../members/{user}`); invites from
  `GET /inventories/{inv}/invites` (code, role, `uses`/`max_uses`,
  `expires_at`) with **Copy** and **Revoke** (`DELETE .../invites/{id}`);
  **Create invite** in the `ThumbBar` with role, optional expiry hours and
  optional max uses (`POST .../invites`), showing the new code with **Copy**
  and **Share**. Editors and viewers see the member list only.
- testTags: `members.root`, `members.row.<userId>`, `members.role.<userId>`,
  `members.remove.<userId>`, `members.invite.<inviteId>`,
  `members.inviteCode.<inviteId>`, `members.inviteCopy.<inviteId>`,
  `members.inviteRevoke.<inviteId>`, `members.inviteCreate`,
  `members.inviteRole`, `members.inviteExpiry`, `members.inviteMaxUses`,
  `members.inviteConfirm`, `members.newCode`, `members.newCodeCopy`,
  `members.newCodeShare`, `members.error`, `members.errorCode`.
- Back: to `Settings`.

### 4.10 Endpoint coverage

| Endpoint | Used by |
|---|---|
| `POST /auth/register`, `POST /auth/login`, `POST /auth/logout` | SignIn, Settings |
| `GET /me`, `PATCH /me`, `POST /me/password`, `GET /me/tokens`, `DELETE /me/tokens/{id}` | session restore, Settings |
| `GET /lookup/{tag}` | ScanResolver (index miss, or per-inventory 404) |
| `GET /inventories`, `POST /inventories` | Inventories, session restore, the inventory-gone rule (6.8) |
| `GET /inventories/{inv}/members`, `PATCH …/members/{user}`, `DELETE …/members/{user}` | Members, Settings (leave) |
| `GET /inventories/{inv}/invites`, `POST …/invites`, `DELETE …/invites/{id}` | Members |
| `GET /invites/{code}`, `POST /invites/{code}/accept` | SignIn preview, Inventories join |
| `GET /inventories/{inv}/items` | tag index (flat, paged), Browse levels and search, `Item`'s children list (`?parent={id}`) |
| `POST /inventories/{inv}/items` | Unknown create, Stow quick-create, Browse **New item** (no tags) |
| `GET /inventories/{inv}/items/{id}` | Item, sheet path, read-modify-write rule |
| `PATCH /inventories/{inv}/items/{id}` | every move, quantity, tag, property, field, image write |
| `DELETE /inventories/{inv}/items/{id}` | trash from `Item`, undo of a create or a restore |
| `POST /inventories/{inv}/items/{id}/restore` | Restore everywhere |
| `GET /inventories/{inv}/items/{id}/image` | Coil loader |
| `GET /inventories/{inv}/trash`, `DELETE …/trash/{id}`, `DELETE …/trash` | Browse trash tab |
| `GET /inventories/{inv}/lookup/{tag}` | ScanResolver (index hit confirmation) |
| `PATCH /inventories/{inv}` | Settings, rename the active inventory (owner only) |
| `DELETE /inventories/{inv}` | Settings, delete the active inventory (owner only) |
| `DELETE /me` | Settings, delete the account |
| `GET /inventories/{inv}` | not used by the app: `GET /inventories` carries the same `InventorySummary` for every inventory the caller is in, and that list is what `Session` holds |

Every other endpoint of the API design is reachable from a screen; the app has
no operation it can only perform by talking to the API directly.

## 5. Scan state machine

### 5.1 Parts

| Part | Package | Responsibility |
|---|---|---|
| `ScanMachine` | `scan` | Pure reducer `(ScanState, ScanInput) -> Transition(state, effects)`. Performs nothing. |
| `ScanPipeline` | `scan` | Owns `Channel<ScanEvent>(capacity = 16)`, the single drain coroutine and the single-threaded `stateDispatcher` on which every reduction runs; runs effects; the only place that calls a `JobController`. |
| `ScanResolver` | `scan` | Turns a tag into a `Resolution`: index guess first, then server confirmation. No screen calls the lookup endpoints directly. |
| `TagIndex` | `index` | `tag -> IndexEntry` for the active inventory, plus `itemId -> IndexEntry`. An accelerator, never a truth. |
| `Tape` | `tape` | Ordered session log of rows with status and undo data, grouped into job sessions. |
| `JobController` | `job` | One `suspend fun onResolution(r: Resolution): RowOutcome`. Stow is persistent; the others are one-shot. |
| `ScanViewModel` | `vm` | Holds `StateFlow<ScanState>`, forwards UI actions as `ScanInput`, exposes the Tape and the scanner states. App-scoped (lives in `AppGraph`), because the sheet is hosted above the `NavHost`. |

`AppGraph.stateDispatcher = Dispatchers.Default.limitedParallelism(1)`. The
`ScanMachine` reduction, `Tape`, `ItemCache`, `ListCache` and `TagIndex`
mutations all run on it, so there is exactly one writer for every piece of
scan state (section 5.6). Reads take immutable snapshots from `StateFlow`s,
are thread-free and never mutate anything — not even recency (6.3).

Nothing in this section depends on `Session`. `ScanResolver`, `TagIndex`, the
repositories and the controllers read the active inventory from
`ActiveInventory` (6.2), a holder built first in `AppGraph` and written only
by `Session`, and report an inventory that has disappeared through
`ActiveInventory.reportGone`. The pipeline talks upward to `Session` only by
sending a `SessionCommand` on a channel (6.2). `Session` is therefore built
last, over the parts it resets (6.2, 8), and the graph has no constructor
cycle.

### 5.2 States

`ScanState.name` is the string rendered by the `scan.state` node.

| State | `name` | Meaning | Surface |
|---|---|---|---|
| `Idle` | `Idle` | Armed, nothing pending | whichever screen is on top, no sheet |
| `Resolving(seq, tag)` | `Resolving` | Index miss; `GET /lookup/{tag}` in flight; skeleton sheet after 150 ms | sheet skeleton |
| `Provisional(seq, tag, guess, silent)` | `Provisional` | Index hit; confirmation in flight; `Here` variant with writes disabled. `silent = true` when `guess.itemId` is the item on top of `Item` (5.9): the header flashed instead and no sheet opens unless the server disagrees | sheet, provisional; nothing when `silent` |
| `Resolved(tag, resolution)` | `Resolved.Here`, `Resolved.TrashedHere`, `Resolved.Elsewhere`, `Resolved.Several`, `Resolved.Unknown` | Confirmed | sheet variant |
| `Failed(tag, error, guess?)` | `Failed` | Lookup failed | sheet `Failed` |
| `Stowing(box: BoxRef, session: SessionId, activeRow: RowId?)` | `Stowing` | Rapid add; every scan goes to `StowController`; ends when the Stow panel leaves the top (5.9) | Scan stow |
| `Linking(itemId, activeRow: RowId?)` | `Linking` | `Item › Scan NFC tag` armed; next scan goes to `LinkTagController` | Item with banner |
| `Queued(tag, resume: ScanState)` | `Queued` | A scan arrived while a text field was dirty; resolved when that field settles | chip "1 scan waiting" on the surface the scan interrupted, which stays up and is the only surface that draws the chip: the Stow panel when `resume` is `Stowing`, the sheet when `resume` is any `Resolved.*` — with its typed name on `Unknown` (5.9) |

`seq` is a monotonically increasing scan generation assigned by the pipeline;
a `Confirmed` step carries the `seq` of the scan that produced it and is
ignored when the state no longer holds that `seq` (the user dismissed, or a
newer scan superseded it). `BoxRef(id, name, path: List<String>)` is a
projection, not an `Item`. `Queued` remembers the state it interrupted so a
queued scan resumes into the surface it arrived on: `Stowing` and `Linking`
survive a queued scan, and so does any `Resolved.*` sheet — with the name half
typed on `Unknown` (5.9). Only `Idle` and `Failed` resume as `Idle`.

### 5.3 Resolution

```kotlin
package com.taldro.app.scan

sealed interface Resolution {
    val tag: String
    /**
     * `Unknown(tag, retired)`: `retired` is the miss that is a FACT rather than an absence — the string was an
     * item's NUMBER, that item was purged, and this inventory keeps deleted items' numbers taken. Set only
     * when the inventory does NOT reuse numbers, so `offersCreate` stays a pure function of the resolution.
     */
    /** One live match in the active inventory. `elsewhere` lists matches in other inventories. */
    data class Here(override val tag: String, val item: Item, val inventory: InventorySummary,
                    val elsewhere: List<LookupMatch>) : Resolution
    /** The active inventory's match is trashed (`deleted_at != null`). */
    data class TrashedHere(override val tag: String, val item: Item, val inventory: InventorySummary) : Resolution
    /** No match in the active inventory, exactly one elsewhere. */
    data class Elsewhere(override val tag: String, val match: LookupMatch) : Resolution
    /** No match in the active inventory, more than one elsewhere. */
    data class Several(override val tag: String, val matches: List<LookupMatch>) : Resolution
    /** No match anywhere the user is a member. */
    data class Unknown(override val tag: String) : Resolution
    /** The lookup itself failed; `guess` is the index entry if there was one. */
    data class Failed(override val tag: String, val error: TaldroError, val guess: IndexEntry?) : Resolution
}
```

`Item`, `InventorySummary` and `LookupMatch` are the generated models.
`Here.inventory` and `TrashedHere.inventory` are `ActiveInventory.current`
(6.2; `Session.active` is the same flow) — the
per-inventory lookup returns only an `Item`; the global lookup's match carries
its own `InventorySummary`, which is used for `elsewhere`, `Elsewhere` and
`Several`). Classification of a `GET /lookup/{tag}` body
`{ "matches": [ { inventory, item } ] }` against `activeInventoryId`:

1. A match with `inventory.id == active` and `item.deleted_at == null` → `Here`,
   the others → `elsewhere`.
2. A match with `inventory.id == active` and `deleted_at != null` → `TrashedHere`.
3. No active match, one match → `Elsewhere`; more than one → `Several`.
4. `matches` empty → `Unknown`.

Tag uniqueness is per inventory, so at most one match can be in the active
inventory.

### 5.4 Provisional then confirmed

```kotlin
class ScanResolver(
    private val index: TagIndex,
    private val api: TaldroClient,
    private val active: ActiveInventory,      // 6.2; never Session
    private val cache: ItemCache,
) {
    /** Emits `Provisional` at most once, then exactly one `Confirmed`. */
    fun resolve(tag: String): Flow<ResolveStep>
}

sealed interface ResolveStep {
    data class Provisional(val entry: IndexEntry) : ResolveStep
    data class Confirmed(val resolution: Resolution, val corrected: Boolean) : ResolveStep
}
```

The exact calls:

| Index | Call | Answer | Result |
|---|---|---|---|
| hit `entry` | emit `Provisional(entry)`; `GET /inventories/{inv}/lookup/{tag}` | 200, `item.id == entry.itemId`, `deleted_at == null` | `Confirmed(Here, corrected = false)`; cache and index updated from the body |
| hit | same | 200, different id or `deleted_at != null` | `Confirmed(Here or TrashedHere for the server's item, corrected = true)` |
| hit | same | 404 `not_found`, `details.resource` names the tag or item | drop `entry`; then `GET /lookup/{tag}` and classify as in 5.3; `corrected = true` |
| hit | same | 404 `not_found`, `details.resource` names the inventory | `Confirmed(Failed(tag, error, entry))` and the inventory-gone rule (6.8) |
| hit | same | 403, 408, 5xx, network | `Confirmed(Failed(tag, error, entry), corrected = false)` |
| miss | `GET /lookup/{tag}` | 200 | classify; a `Here` adds the entry to the index |
| miss | same | 408, 5xx, network | `Confirmed(Failed(tag, error, null))` |

The `Here` produced by `GET /inventories/{inv}/lookup/{tag}` has no `elsewhere`
list; the chip is omitted in that case. The per-inventory lookup returns
trashed items too, which is what makes case two possible.

Rule: **no mutating write on an unconfirmed guess.** In `Provisional` every
control that would `PATCH`, `POST` or `DELETE` is disabled; `Open` (a read) is
enabled. The index only makes the sheet appear instantly. `corrected = true`
plays `CORRECTED` and replaces the sheet; `corrected = false` plays `RESOLVED`
and enables the controls in place.

Tag hygiene before any call, in `ScanPipeline.submit` before an event is
enqueued (5.6): trim; reject empty; reject longer than 128 characters ("That
code is too long to use as a tag"); reject control characters. A rejected
code plays `REFUSED`, shows its message on the status line, and creates
neither an event nor a Tape row. NFC UIDs arrive lower-cased hex from
`NfcTagScanner`; QR payloads are sent verbatim, percent-encoded as one path
segment.

### 5.5 Local tag index

```kotlin
data class IndexEntry(
    val itemId: String, val name: String, val parentId: String?,
    val thumbUrl: String?, val childCount: Int, val tags: List<String>,
    val updatedAt: Instant, val number: String?,
) {
    /** Every string that resolves to this item: its tags AND its number (API section 9). */
    val lookupKeys: List<String> get() = if (number == null) tags else tags + number
}

sealed interface IndexState {
    data object Empty : IndexState
    data class Loading(val pages: Int) : IndexState
    data class Ready(val builtAt: Instant, val itemCount: Int) : IndexState
    /** The cap was reached: the first `itemCount` items are indexed, the rest take the network path. */
    data class Partial(val builtAt: Instant, val itemCount: Int) : IndexState
    data object Disabled : IndexState                                 // debug `force_no_index`
}

class TagIndex(private val api: TaldroClient, private val active: ActiveInventory,
               private val dispatcher: CoroutineDispatcher, private val debug: Boolean) {
    val state: StateFlow<IndexState>
    val maxItems: Int = 5000
    fun lookup(tag: String): IndexEntry?                    // snapshot read, any thread
    fun byId(itemId: String): IndexEntry?
    fun isDescendant(itemId: String, ofId: String): Boolean  // walks parentId; false when a link is missing
    suspend fun rebuild()                                    // full build for active.current; coalesced
    fun refresh()                                            // requests a rebuild; a request during a rebuild marks it dirty and one more run follows
    suspend fun apply(item: Item)                            // write-through, guarded by updated_at
    suspend fun remove(itemId: String)                       // one entry
    suspend fun removeSubtree(rootId: String)                // the entry and every descendant, for a trashed subtree
    suspend fun clear()
}
```

`rebuild` runs `GET /inventories/{inv}/items?limit=1000` and follows
`next_cursor` until it is `null` or `maxItems` entries have been read, building
both maps from `Item.tags`, `Item.parent_id`, `Item.image.thumb_url`,
`Item.child_count` and `Item.updated_at`. Past the cap the state is `Partial`
and every unindexed tag takes the miss path of 5.4 — one extra round trip per
scan, never a wrong answer. In debug builds it logs a warning above 2000
items. Index pages populate the index only; they do not write through
`ItemCache` (section 6.3).

Rebuild triggers, and nothing else: inventory selection; app resume
(`ON_RESUME` of the `Main` graph) when `builtAt` is older than 5 minutes; a
404 or 409 on an item write (section 6.4, debounced 5 s); a `Partial` index
when the user opens `Scan` more than 5 minutes after `builtAt`. There is no
periodic rebuild: correctness comes from write-through and from the
confirmation step of 5.4, and a stale entry costs a `CORRECTED` sheet, never a
wrong write.

Mutation rules (all on `stateDispatcher`, copy-on-write snapshots published
through `state` and an internal `StateFlow<Snapshot>`):

- `apply(item)` is a no-op when the stored entry for `item.id` has an
  `updatedAt` newer than `item.updated_at` (last writer by server time wins;
  equal timestamps apply). Otherwise it removes every tag the stored entry had
  that `item.tags` no longer lists, then inserts every tag in `item.tags`, so
  a tag removed on `Item` stops resolving immediately.
- `remove(itemId)` drops the entry and all of its tags.
- A rebuild builds a fresh map from the pages, then replays the journal of
  `apply`/`remove` calls recorded since it started onto the new map (same
  `updatedAt` rule), then swaps it in. Scanning continues from the old snapshot
  meanwhile, and no write applied during the rebuild is lost.
- `clear()` empties both maps and sets `Empty`; it runs on sign-out and
  before the rebuild that follows an inventory switch.

When the debug launch extra `force_no_index=true` is present the index reports
`Disabled` and every scan takes the miss path: `lookup` returns null however
full the maps are, so a tag scanned a second time takes that path too and the
runner's second Maestro pass (9.5) really does exercise the confirmation rows.
`rebuild` and `refresh` do nothing under the flag, while `apply` and `remove`
carry on maintaining the maps — the flag changes what is read, not what is
stored. `byId` and `isDescendant` read those maps as usual: they answer
questions about items rather than about a scanned tag, and with no rebuild
behind them they hold only what this session wrote, so the descendant guard
of 4.7 fires for that much and the server's `cycle` answers for the rest.

Descendant checks read the index and are advisory: they save a round trip on
the obvious refusals and the server's `cycle` remains the authority.

### 5.6 The serial pipeline and the Tape

```kotlin
sealed interface ScanEvent {
    data class Scanned(val seq: Long, val tag: ScannedTag, val context: ScanContext, val row: RowId?) : ScanEvent
    data class Perform(val controller: JobController, val resolution: Resolution) : ScanEvent
    data class Retry(val rowId: RowId) : ScanEvent
    data class Undo(val rowId: RowId) : ScanEvent
    /** `ScanInput.FieldSettled` (section 4) travels on this channel instead of being reduced by
     *  `input()`: it releases a scan that may still be queued behind a write, and reducing it out
     *  of turn would apply it to a `dirty` snapshot the field has already settled. */
    data object FieldSettled : ScanEvent
}

class ScanPipeline(
    private val machine: ScanMachine, private val resolver: ScanResolver,
    private val tape: Tape, private val haptics: Haptics, private val controllers: ControllerFactory,
    private val scanContext: StateFlow<ScanContext>,
    private val sessionCommands: SendChannel<SessionCommand>,   // 6.2; the pipeline never holds or calls Session
    scope: CoroutineScope, dispatcher: CoroutineDispatcher,
) {
    val state: StateFlow<ScanState>
    fun submit(tag: ScannedTag)              // on `dispatcher`: hygiene, dedupe, then — in Stowing and not dirty — tape.begin, then trySend;
                                             // a full channel fails that row as Overflow or, with no row, drops the scan; REFUSED either way
    fun retry(rowId: RowId); fun undo(rowId: RowId); fun perform(controller: JobController, r: Resolution)
                                             // user taps: mark the row on `dispatcher`, then `send` — they wait for a slot, never drop
    fun input(input: ScanInput)              // UI actions and ContextChanged; reduced on `dispatcher`, never on the caller's thread.
                                             // FieldSettled is the exception: it is sent on `events` (above) and reduced in its turn
    suspend fun reset()                      // cancels the drain job and any in-flight call, drains the channel, forgets the dedupe memory,
                                             // state → Idle, restarts the drain; called only by Session, never from a pipeline effect
}
```

**One writer.** Every reduction of `ScanMachine` — from the drain coroutine
and from `input()` — is executed on `stateDispatcher`, which runs one task at
a time. `input()` launches its reduction onto that dispatcher; the drain
coroutine runs on it too and holds it only for the synchronous slice of a
reduction, releasing it while a resolver or controller call is suspended. So
a `Dismiss` tapped during a lookup is reduced before the lookup's
`Confirmed(seq)` arrives, and the `Confirmed` is then dropped because the
state no longer carries that `seq`. `ScanPipelineTest` asserts this with a
reducer that fails on re-entrancy and with interleaved inputs and resolver
steps under a `StandardTestDispatcher`.

One coroutine drains `events` in order. Hygiene and dedupe happen in `submit`,
before an event exists (below); a dequeued `Scanned` is routed by
`context.host` (section 4) and resolved; the `Confirmed` step is reduced into
the machine, and when a `JobController` is active (`Stowing`, `Linking`) the
resolution is handed to it. `Perform`, `Retry` and `Undo` are the mutating
paths; because they share the coroutine, no two `PATCH`, `POST` or `DELETE`
calls are ever in flight together and the Tape, the counter and the index
update in scan order.

**Accept, then row, then enqueue.** `submit` runs one block on
`stateDispatcher`, in this order: tag hygiene (5.4; a rejected code plays
`REFUSED`, shows its message on the status line and ends here); dedupe (the
same value as the last accepted scan within 1500 ms plays `NEUTRAL` and ends
here; the memory is the last accepted `ScannedTag`, kept on `stateDispatcher`
and forgotten by `reset()`); then a read of `scanContext` and `state`. If the
state is `Stowing` and the context is not `dirty`, the scan is accepted for
execution now: `tape.begin(...)` inserts a `Pending` row with the index name or
the raw tag as its label, and `trySend(Scanned(seq, tag, context, row))`
follows, so a burst of sixteen scans shows sixteen `Pending` rows at once
rather than one at a time. When `trySend` fails — sixteen scans are still
undrained — the same block immediately `finish`es that row as
`Failed(Overflow, retryable = true)` and plays `REFUSED`: the row reads "Too
fast", keeps **Retry** like any other failed row, and Retry re-resolves its
tag, so a dropped scan is one tap from recovery and no `Pending` row can
outlive its event. In every other case — not `Stowing`, or `dirty` — the
event is enqueued with `row = null`, and a full channel drops the scan with
`REFUSED` and the status line "Too fast — scan that one again". A scan that
waits behind a dirty field (`Queued`, 5.9) therefore has no row until it is
released: the `Stowing × Scanned` transition begins the row at that moment,
before resolving, and a second scan that replaces a queued one never had a row
to orphan. A `Done` that finds a scan waiting releases it in the transition
that ends the session, and that release carries no `JobRef` either: the scan
is reduced against the `Idle` it leaves behind and gets no row at all (5.9).
A `Scanned` event that carries a row is executed
by the drain against the controller rebuilt from that row's `job`, whatever
the state is when it is dequeued and without touching the state table or
opening a sheet, so **Done** tapped during a burst finishes every row the
burst had already created (11.1). Rejected and deferred scans never create
rows: every row that exists stands behind an accepted event. `retry`, `undo`
and `perform` are user taps, never bursts: each marks its row on
`stateDispatcher` first (`Pending` for Retry and Perform, `Undoing` for Undo)
and then `send`s, suspending until the drain frees a slot rather than
dropping, so the marked row is exactly what the user sees while the tap waits.

`reset()` is called by `Session.signOut`, `Session.selectInventory` and
`Session.onInventoryGone` (section 6.2), always from a coroutine on the
application scope and never from a pipeline effect: the drain job is
cancelled, which aborts the Ktor call in flight; buffered events are drained
and dropped; the dedupe memory is forgotten; the state becomes `Idle`; a
fresh drain coroutine starts so the pipeline is reusable after the next
sign-in. The row that was in flight is not finished; the Tape is cleared by
the same callers immediately afterwards. A transition that needs the session
to act — switching inventory from the sheet or from the Stow banner — does
not call `Session`: it moves the machine to `Idle` and sends a
`SessionCommand` (6.2) on `sessionCommands`, an unlimited channel, so
`trySend` always succeeds and `Session` performs the switch on its own scope
after the pipeline has let go.

```kotlin
package com.taldro.app.tape

@JvmInline value class RowId(val value: Int)
@JvmInline value class SessionId(val value: Int)

sealed interface RowStatus {
    data object Pending : RowStatus
    data object Done : RowStatus
    data class Failed(val error: TaldroError, val retryable: Boolean) : RowStatus   // Overflow (5.6) is a TaldroError
    data class Refused(val reason: RefusalReason) : RowStatus   // Self, AlreadyThere, Cycle, Foreign, Viewer, TagTaken(holderId)
    data object Undoing : RowStatus                             // an Undo is in flight; no buttons
    /** An inverse call failed. `undone` effects, counted from the end of `effects`, are already reversed. */
    data class UndoFailed(val error: TaldroError, val retryable: Boolean, val undone: Int) : RowStatus
    data object Undone : RowStatus
}

sealed interface RowEffect {
    data class Moved(val itemId: String, val fromParentId: String?, val toParentId: String?) : RowEffect
    data class Created(val itemId: String) : RowEffect
    data class Restored(val itemId: String, val parentAfterRestore: String?) : RowEffect
    data class Linked(val itemId: String, val tag: String) : RowEffect
    data class Quantity(val itemId: String, val from: Int, val to: Int) : RowEffect
}

/** Enough to rebuild the controller for Retry: each variant carries exactly its controller's
 *  constructor arguments (5.7), so `ControllerFactory.from(ref)` is total. Never an Item. */
sealed interface JobRef {
    val kind: JobKind
    data class Stow(val box: BoxRef) : JobRef                                   // StowController(box); BoxRef is the projection of 5.2
    data class Move(val itemId: String, val targetParentId: String?) : JobRef   // MoveController; CheckOut when target is null
    data class Restore(val itemId: String) : JobRef                             // RestoreController
    data class Link(val itemId: String) : JobRef                                // LinkTagController
    data class Create(val name: String, val parentId: String?) : JobRef         // CreateController
    data class Quantity(val itemId: String, val from: Int, val to: Int) : JobRef   // QuantityController; `from` is what Undo restores
}

data class TapeRow(
    val id: RowId, val session: SessionId, val at: Instant, val tag: String,
    val inventoryId: String,
    val itemId: String?, val label: String, val thumbUrl: String?,   // projection; the Item body is not retained
    val job: JobRef,
    val status: RowStatus,
    val effects: List<RowEffect>,          // in the order they were applied; undone in reverse
)

data class RowOutcome(val status: RowStatus, val effects: List<RowEffect>, val label: String, val itemId: String?, val thumbUrl: String?)

class Tape(dispatcher: CoroutineDispatcher) {
    val rows: StateFlow<List<TapeRow>>      // newest first, whole session
    val currentSession: StateFlow<SessionId>
    fun rowsOf(session: SessionId): Flow<List<TapeRow>>
    suspend fun beginSession(): SessionId   // on entering Stowing or Linking
    suspend fun begin(tag: String, job: JobRef, label: String, thumbUrl: String?): RowId
    suspend fun finish(id: RowId, outcome: RowOutcome)
    suspend fun restart(id: RowId)          // Failed | UndoFailed → Pending, for Retry; effects and label kept until finish
    suspend fun beginUndo(id: RowId)        // Done | UndoFailed → Undoing
    suspend fun finishUndo(id: RowId, status: RowStatus)   // Undone | UndoFailed
    suspend fun rename(id: RowId, label: String)
    suspend fun clear()                     // on inventory switch and sign-out only
}
```

Row lifecycle: `begin` inserts a `Pending` row at the top before any call is
made; `finish` sets `Done`, `Failed` or `Refused`, stores the effects and
overwrites `label`, `itemId` and `thumbUrl` from the outcome (a quick-created
"Untitled" gets its id here); a `Failed(retryable = true)` row keeps its
**Retry** and is never removed; a `Done` row with effects keeps its **Undo**
for the whole session; `Undo` sets `Undoing`, applies the inverse of each
effect in reverse order and sets `Undone` (the row stays, greyed) — or, when
an inverse fails, `UndoFailed` per the table below, which records how many
effects were already reversed so **Retry undo** resumes at the one that
failed rather than replaying the ones that succeeded. `Retry` re-resolves the
row's `tag` through `ScanResolver` and hands the fresh `Resolution` to a
controller rebuilt from `job` — never to a stored resolution, because the item
may have moved since. An error inside a batch never leaves the job: it becomes
a row — and an error inside an undo never leaves the row.

Sessions: `beginSession()` is called on every entry into `Stowing` or
`Linking`; rows created while that state holds carry its `SessionId`. The
Stow panel lists `rowsOf(currentSession)` and `stow.count` is the number of
rows in `Done` or `Undoing` **in that session**, so a second Stow session
starts at 0. A row leaves the count only when the server has answered its
undo — with `Undone`, or with `UndoFailed`, which is counted out
conservatively because the item may be half-way and the row's warning icon
says so. The strip on `Scan` idle counts the same statuses across the whole
Tape, and its expanded list shows every row.

Inverse of each effect:

| Effect | Undo call |
|---|---|
| `Moved(item, from, to)` | `PATCH /inventories/{inv}/items/{item}` `{"parent_id": from}` (the null form of section 6.1 when `from` is null) |
| `Created(item)` | `DELETE /inventories/{inv}/items/{item}` (trash, recoverable) |
| `Restored(item, _)` | `DELETE /inventories/{inv}/items/{item}` |
| `Linked(item, tag)` | `ItemRepository.removeTag(item, tag)` (GET then PATCH difference) |
| `Quantity(item, from, _)` | `PATCH .../items/{item}` `{"quantity": from}` |

Every inverse is a network call and can fail. `TapeUndo` handles each answer
per this table, in the order the inverses run (last effect first); `undone`
in `UndoFailed` is the number of inverses that had already succeeded:

| Answer to an inverse | Outcome |
|---|---|
| 2xx | next inverse, or `Undone` after the last; `ADDED` |
| 404 `not_found` naming the item | the item is gone, so every remaining inverse addresses nothing: the undo ends as `Undone`; 6.4 invalidation runs |
| 422 `validation_failed` on `parent_id` (the previous box has since been trashed or purged) | `UndoFailed(error, retryable = false, undone)`; row text "Its old box is gone"; **Open** stays so the user moves it by hand; `REFUSED` |
| 409 `cycle` (the previous box is now inside the item) | `UndoFailed(Cycle, retryable = false, undone)`; `REFUSED` |
| 403 `forbidden` | `UndoFailed(Forbidden, retryable = false, undone)`; the bug-signal treatment of 6.7 |
| 408, 5xx, `Network`, `Timeout` | `UndoFailed(error, retryable = true, undone)`; the row keeps **Retry undo**, which sets `Undoing` again and resumes at effect `effects.size - undone - 1`; `ERROR` |
| 401 `unauthorized` | `Session.signOut(Expired)`; the row goes with the Tape (11.4) |

A multi-effect row (restore-then-move, 5.7) can therefore stop half-way — moved
back out of the box but still live — and says so: the status is `UndoFailed`,
never `Done` and never `Undone`, until a retry reaches the end. `undo` on a
row whose status is not `Done` or `UndoFailed(retryable = true)` is ignored by
the reducer.

The Tape lives in `AppGraph`, survives navigation, and is shown as a strip on
`Scan` idle and in full in Stow. Its rows hold ids, labels and thumbnail URLs
only; a 300-item Stow session retains 300 small rows, not 300 `Item` bodies.

### 5.7 JobControllers

```kotlin
package com.taldro.app.job

enum class JobKind { Stow, Move, CheckOut, Restore, Link, Create, Quantity }

interface JobController {
    val ref: JobRef
    /** Exactly one call sequence per invocation; returns the finished row data. Never throws. */
    suspend fun onResolution(r: Resolution): RowOutcome
}

class ControllerFactory(items: ItemRepository, index: TagIndex, active: ActiveInventory) {
    /** Used by Retry and by the drain for a row-carrying event (5.6). Total over JobRef:
     *  Stow(box) → StowController(box); Move(id, target) → MoveController(id, target);
     *  Restore(id) → RestoreController(id); Link(id) → LinkTagController(id);
     *  Create(name, parent) → CreateController(name, parent);
     *  Quantity(id, from, to) → QuantityController(id, from, to). */
    fun from(ref: JobRef): JobController
}
```

Each controller receives `ItemRepository`, `TagIndex` and `ActiveInventory`
(6.2) by constructor — never `Session`, so the whole job layer can be built
before it. `ScanPipeline.perform` does `tape.begin` (unless the row already
exists from `submit`), calls `onResolution`, then `tape.finish`, then plays
`ADDED`, `REFUSED` or `ERROR`.

**StowController(box)** — persistent while `Stowing`:

| Resolution | Local guard | Call | Outcome |
|---|---|---|---|
| `Here`, `item.id == box.id` | yes | — | `Refused(Self)` |
| `Here`, `item.parent_id == box.id` | yes | — | `Refused(AlreadyThere)`, `NEUTRAL` |
| `Here`, `index.isDescendant(box.id, ofId = item.id)` | yes | — | `Refused(Cycle)` |
| `Here` | — | `PATCH .../items/{id}` `{"parent_id": box.id}` | `Done`, `[Moved(id, item.parent_id, box.id)]` |
| `Here`, server 409 `cycle` | — | — | `Refused(Cycle)` |
| `TrashedHere` | — | `POST .../items/{id}/restore` then `PATCH` `{"parent_id": box.id}` | `Done`, `[Restored(id, restored.parent_id), Moved(id, restored.parent_id, box.id)]` |
| `Elsewhere`, `Several` | — | — | `Refused(Foreign)`; the banner offers Switch (the API cannot move across inventories) |
| `Unknown` | — | `POST .../items` `{"name": "Untitled", "parent_id": box.id, "tags": [tag]}` | `Done`, `[Created(id)]`; the row shows a rename field (`PATCH` `{"name": …}`) |
| `Unknown`, server 409 `tag_taken` | — | — | `Refused(TagTaken(details.item_id))` with **Open** |
| `Failed` | — | — | `Failed(error, retryable = true)` |
| any, role viewer | yes | — | `Refused(Viewer)` (Stow cannot be entered as a viewer; this is a bug signal) |

**MoveController(itemId, targetParentId)** — one-shot; used by *Put in box…*,
*Item › Move…* and *Take out of box* (`targetParentId = null`, presented as
`CheckOut`). Guards `Self` and `Cycle` from the index, then
`PATCH .../items/{itemId}` `{"parent_id": target}` (the explicit-null body of
section 6.1 when `target` is null) → `Done`, `[Moved(itemId, previous,
target)]`. A `Here` whose `parent_id` is already `null` on check-out is
`Refused(AlreadyThere)`.

**RestoreController(itemId)** — `POST .../items/{itemId}/restore` → `Done`,
`[Restored(itemId, restored.parent_id)]`. 409 `not_trashed` → `Done` with no
effects (someone restored it first) and a silent refresh.

**LinkTagController(itemId)** — the read-modify-write rule (5.8):
`ItemRepository.addTag(itemId, tag)` → `Done`, `[Linked(itemId, tag)]`. A
resolution `Here` for another item → `Refused(TagTaken(holder))` without a
call; `Here` for the same item → `Refused(AlreadyThere)`; `TrashedHere` →
proceed: a TRASHED holder yields its tag (API #106 moves the `item_tags` row
inside `lock_inventory`; redesign spec 10.5), so the request is sent and the
server's answer decides; `Elsewhere` or `Several` → proceed (uniqueness is per
inventory); `Unknown` → proceed; 409 `tag_taken` from the server →
`Refused(TagTaken(details.item_id))`.

**CreateController(name, parentId)** — the `Unknown` variant's *Create*, and
the `TrashedHere` variant's *Create a new item on this tag*:
`POST .../items` `{"name": name, "parent_id": parentId, "tags": [tag]}` →
`Done`, `[Created(id)]`. A `Here` resolution is refused `TagTaken` without a
call; a `TrashedHere` one is NOT — the body carries EVERY tag the trashed item
holds (`TrashedHere.item.tags`, the scanned one first), because one thing can
carry an NFC id, a QR payload and a printed number and the API moves only the
tags a write names; the trashed holder yields them all, stays in the trash
without them, and is found by none of them from then on (redesign spec 10.5).
The sheet has no tag editor, so all of them go and the sheet says so. 409 `tag_taken` → `Refused(TagTaken)`; 422 →
`Failed(Validation, retryable = false)` with the field message on the name
field.

**QuantityController(itemId, from, to)** — steps within 400 ms coalesce into
one event; `from` is the quantity the sheet showed before the first step and
`to` is clamped to 0…1 000 000 before the call; `PATCH` `{"quantity": to}` →
`Done`, `[Quantity(itemId, from, to)]`. Its `JobRef.Quantity(itemId, from,
to)` carries both, so a Retry rebuilds the same controller and its Undo still
restores `from`.

A shared `commonTest` matrix runs every `Resolution` case through every
controller, so a case handled in Stow cannot be forgotten in Link.

### 5.8 The read-modify-write rule for `tags` and `properties`

`PATCH` replaces `tags` and `properties` wholesale (API section 9). Therefore
every write to either field is read-modify-write against a fresh item:
`GET /inventories/{inv}/items/{id}` immediately before the `PATCH`, and the
body is computed from the fetched value. `ItemRepository.addTag`,
`removeTag`, `setProperty`, `removeProperty` and `setProperties` are the only
functions that send `tags` or `properties`, and they refuse an `Item`
argument: they take an id and fetch. `ItemRepository.patch` rejects a body
carrying either field. The cache, the index and a screen's copy are never the
source of a `tags` or `properties` body.

### 5.9 Transitions

`ScanInput` is the union of resolver steps, UI actions, timers and
`ContextChanged(context)`, which `TaldroApp` sends on every change of the
`ScanContext` of section 4. Effects are performed by the pipeline; none of
them calls `Session`. The table names the API call each transition causes.
`Scanned` carries the `ScanContext` (section 4); rows whose context column is
blank apply on every host except `Inert`. The `Scanned` rows below are written
from `Idle`, and every state that holds a sheet — `Resolving`, `Provisional`,
any `Resolved.*`, `Failed` — reduces a `Scanned` that is not `dirty` by
exactly those rows, replacing what the sheet was showing. A scan released from
a `Queued` whose `resume` is a sheet state lands on them too; one released
into `Stowing` or `Linking` lands on those states' own `Scanned` rows. Either
way "per the row for `resume`" names a row that exists.

| From | Input, context | Effect / call | To |
|---|---|---|---|
| any | `Scanned(tag)`, `host == Inert` | `NEUTRAL`; dropped | unchanged |
| `Idle`, `Failed` | `Scanned(tag)`, `dirty` | chip `scan.queuedChip` on the scan surface; the dirty field belongs to the screen underneath and stays with it, and neither state holds text of its own | `Queued(tag, resume = Idle)` |
| any `Resolved.*` | `Scanned(tag)`, `dirty` | chip inside the sheet, which stays up as it is — with the typed name on `Unknown` — and is the only surface that draws the chip (4.4); the auto-dismiss cannot close it while the scan waits | `Queued(tag, resume = that state)` |
| `Stowing`, `Linking` | `Scanned(tag)`, `dirty` | chip; no row is begun (5.6); from `Stowing` the Stow panel stays up (below) | `Queued(tag, resume = that state)` |
| `Queued` | `Scanned(tag2)` | `NEUTRAL`; `tag2` replaces `tag` | `Queued` |
| `Queued(tag, resume)` | `FieldSettled` (the field was saved, cleared or discarded) | as `resume` + `Scanned(tag)` | per the row for `resume` |
| `Queued(tag, resume = Resolved.Unknown)` | `Create(name)` | as `Resolved.Unknown × Create`, and the queued scan is released in the same transition, so the release never waits on the field's own `FieldSettled` | as that row, then `Scanned(tag)` |
| `Queued(tag, resume = Stowing)` | `Done` | the waiting scan is released and the session ends in the one transition. The release carries no `JobRef`, so the scan is reduced against the `Idle` this row leaves and takes the ordinary sheet path (5.6): it is neither dropped nor handed to a `StowController` running behind a panel the user has walked out from. The panel's own **Done** is disabled while a scan waits (4.3), so what this row answers is the `Done` a Tape row's **Open** sends | `Idle` |
| `Queued(tag, resume = Stowing)` | `SwitchInventory` | dropped; the banner's **Switch** is composed disabled while the scan waits and the queued chip says why (4.3) | unchanged |
| `Queued` | `AutoDismissElapsed` | dropped: the surface the scan resumes into stays up, and closing it would take the waiting scan with it (4.4) | unchanged |
| `Queued` | `Back`, `Dismiss` | the queued scan and the `resume` are both dropped; the Stow panel, and a sheet whose own name field holds the text, never send `Back` while a scan waits — their back handlers discard that text instead, and the `FieldSettled` that follows releases the scan (4.3, 4.4, below). A sheet queued behind a field it does not own has nothing to discard, and its Back is the dismiss this row describes | `Idle` |
| `Queued(tag, resume)` | `ContextChanged` that would end `resume` (the exit rows for `Stowing` and `Linking` below) | — | `Queued(tag, resume = Idle)` |
| `Idle` | `Scanned(tag)`, index hit, `host == Item`, `guess.itemId == itemOnTop` | `RESOLVED`; `ItemViewModel.flash()`; **no sheet**; `GET /inventories/{inv}/lookup/{tag}` still runs, for confirmation only | `Provisional(silent = true)` |
| `Idle` | `Scanned(tag)`, index hit | sheet opens provisional; `GET /inventories/{inv}/lookup/{tag}` | `Provisional` |
| `Idle` | `Scanned(tag)`, index miss or `Disabled` / `Partial` miss | `GET /lookup/{tag}`; skeleton sheet after 150 ms unless `host == Item`, where the `Item` header shows the hairline instead and nothing opens before confirmation | `Resolving` |
| `Idle` | `Scanned(tag)`, `host == Browse`, a pick mode set | resolve; on `Here` that qualifies: pick it as the target (section 4.7); else `NEUTRAL` | `Idle` |
| `Provisional` / `Resolving` | `Confirmed(seq ≠ current)` | ignored | unchanged |
| `Provisional(silent)` | `Confirmed(r, corrected = false)` | cache and index updated from `r`; nothing shown | `Idle` |
| `Provisional(silent)` | `Confirmed(r, corrected = true)`, `r` is not the item on top | `CORRECTED`; the sheet opens on `r` (the index was wrong about the open item) | `Resolved.*` |
| `Provisional(silent)` | `Confirmed(Failed)` | nothing shown: the open item is the best answer available; the index entry is kept | `Idle` |
| `Provisional` / `Resolving` | `Confirmed(Here)`, `host == Item`, `item.id == itemOnTop` | `RESOLVED`; `ItemViewModel.flash()`; the provisional sheet or skeleton, if any, closes; no sheet | `Idle` |
| `Provisional` / `Resolving` | `Confirmed(r, corrected)` | `CORRECTED` or `RESOLVED`; `Here`: `GET .../items/{id}` for `path` | `Resolved.*` |
| `Provisional` / `Resolving` | `Confirmed(Failed)` | `ERROR` | `Failed` |
| `Provisional` | `Open` | `Navigator.openItemFromScan(guess.itemId)`; the confirmation continues and its result is applied to the cache only | `Idle` |
| `Failed` | `Retry` | resolve again | `Provisional` / `Resolving` |
| `Resolved.Here` | `Open` | `Navigator.openItemFromScan(id)` | `Idle` |
| `Resolved.Here` | `CheckOut` | `Perform(MoveController(id, null))` | `Resolved.Here` (item refreshed from the response) |
| `Resolved.Here` | `PutInBox` | navigate `BrowseRoute(pickMoveOf = id)`; on pick `Perform(MoveController(id, target))` | `Idle` |
| `Resolved.Here` | `StowInto` | `GET .../items/{id}` for `path`; `Tape.beginSession()` | `Stowing(BoxRef)` |
| `Resolved.Here` | `Quantity(±1)` | `Perform(QuantityController)` after 400 ms | `Resolved.Here` |
| `Resolved.TrashedHere` | `Restore` | `Perform(RestoreController(id))` | `Resolved.Here` (from the restore response) |
| `Resolved.TrashedHere` | `Create(name)` | `Perform(CreateController(name, null))`; the created item carries the tag, so its `ItemRefreshed` replaces the trashed item under the sheet (redesign spec 10.5) | `Resolved.Here` for the NEW item |
| `Resolved.Here`, `Provisional` | `OpenCrumb(id?)` | `Navigator.openPlaceFromScan(id)`: pop to Scan, push `BrowseRoute(parentId = id)` | `Idle` |
| `Resolved.Here`, `Provisional` | `OpenNeighbour(id)` | `Navigator.openItemFromScan(id)` | `Idle` |
| `Resolved.Elsewhere` | `Switch` | sheet closes; `sessionCommands.trySend(SwitchInventory(inv, resubmit = tag))`. `Session` then runs `selectInventory(inv)` (which resets the pipeline and clears the Tape), joins the index rebuild and calls `pipeline.submit(tag)` (6.2), so the tag resolves again on the new inventory | `Idle`; then `Provisional` / `Resolving` from the resubmission |
| `Resolved.Several` | `Pick(n)` | as `Switch` for that match's inventory | `Idle`; then as `Switch` |
| `Resolved.Unknown` | `Create(name)` | `Perform(CreateController(name, null))` | `Resolved.Here` (from the create response) |
| `Resolved.Unknown` | `Attach` | navigate `BrowseRoute(pickAttachTag = tag)`; on pick `Perform(LinkTagController(itemId), Unknown(tag))` (4.7) | `Idle` |
| any `Resolved.*`, `Failed` | `Dismiss`, back, 8 s idle (never on `Resolved.Unknown`, which arms no timer, 4.4) | — | `Idle` |
| `Stowing` | `Scanned(tag, row)` | the row was begun by `submit` when it accepted the scan (5.6); an event released from `Queued` arrives with `row = null` and gets `tape.begin` here, before anything else; resolve, then `StowController.onResolution` (calls in 5.7) | `Stowing` |
| `Stowing` | `Retry(row)` | re-resolve `row.tag`, then `onResolution` | `Stowing` |
| `Stowing` | `Undo(row)` | inverse calls of 5.6 | `Stowing` |
| `Stowing` | `Rename(row, name)` | `PATCH .../items/{id}` `{"name": name}` | `Stowing` |
| `Stowing` | `SwitchInventory(inv)` from the foreign banner (`HoldToConfirm`) | leave Stow; `sessionCommands.trySend(SwitchInventory(inv, resubmit = the refused tag))`; the rest as `Switch` | `Idle`; then as `Switch` |
| `Stowing` | `Done`, back, `ContextChanged` with `host != Scan` (the Stow panel left the top: `tape.row.open.<n>` or **Open** on a refused row, which send `Done` first (4.3), or any other navigation) | — ; rows already begun still finish (5.6) | `Idle` |
| `Item` on top, `Idle` | `AddTagByScan(itemId)` | `Tape.beginSession()`; banner; `arm()` on gesture platforms | `Linking(itemId)` |
| `Linking(itemId)` | `Scanned(tag)` | resolve, then `LinkTagController(itemId).onResolution`; `Item` refreshes from the returned `Item` | `Idle` |
| `Linking(itemId)` | back, `Cancel`, `ContextChanged` with `itemOnTop != itemId` | — | `Idle` |
| any | 401 `unauthorized` from any call | `TaldroClient.onUnauthorized` launches `Session.signOut(Expired)` on the application scope, which resets the pipeline (6.2) | `Idle`, graph → `SignIn` |
| any | the active inventory is gone (6.8) | reported on `ActiveInventory.gone`; `Session.onInventoryGone()` on the application scope resets the pipeline | `Idle`, `Inventories` shown |
| any | `ScannerState` becomes `Disabled` / `Unavailable` | status line + settings link | unchanged |

Timers: dedupe 1500 ms; skeleton at 150 ms; sheet auto-dismiss 8 s (paused
while a sheet write is in flight); quantity coalesce 400 ms; backdrop dim
30 s; rebuild debounce 5 s.

`ContextChanged` binds a job to the screen that started it: `Stowing` cannot
outlive the Stow panel and `Linking` cannot outlive its `Item`. The three
rows that name it are the only ones that read it, and a scan that arrives on
`Item` after Stow was left this way takes the ordinary sheet path.

A queued scan resumes into the surface it interrupted, and that surface stays
on screen while the scan waits. `Queued(resume = Stowing)` keeps the Stow
panel up — header, count, rows and the rename field with its text — and shows
the queued chip; the field's save or clear sends `FieldSettled` (section 4),
which releases the scan into `Stowing`, where it gets its row. Moving between
the two states neither disposes the panel nor clears the field. A panel shown
for `Stowing` alone would take the field away with the scan still queued
behind it, and nothing on screen could release it.
A `Queued` whose `resume` is any `Resolved.*` keeps the sheet up the same way,
with the chip and, on `Unknown`, the typed name: the sheet is what the scan
interrupted, and closing it would throw away a name the user typed and was
never asked about, or answer a question the user is still reading. The field
the scan is waiting on need not be the sheet's own — a sheet over a dirty
`Item` editor queues just as an `Unknown` sheet with a half-typed name does,
and the editor underneath is what releases it. **Create** releases the scan
together with the create, and settling the field releases it through
`FieldSettled`.

One surface draws the chip: the one the scan will resume into. While `resume`
is a `Resolved.*` that surface is the sheet, and the screen underneath draws
none. The sheet is composed above the `NavHost` in the same composition and
not in a window of its own (section 4), so both are in the tree at once; a
chip in each would put `scan.queuedChip` on two nodes, against the one-tag
rule, and show the user the same chip twice, the lower one through the scrim.

While a scan waits, the only controls that act are the ones that settle the
field, and the `Done` that ends the session with it. `Queued`
drops `SwitchInventory`, so the Stow panel composes the banner's **Switch**
disabled rather than leaving it looking live, and the chip is what explains
it; it drops `Rename` too, so the panel holds a rename until the release has
put the machine back in `Stowing`. The rename and name fields themselves stay
editable, because settling one is the way out. `Done` is the exception: it
releases the waiting scan and ends the session in the one transition, so the
scan is neither dropped nor filed into a box the user has left — released
without a job, it resolves through the sheet like any scan made after Stow
(5.6). It reaches `Queued` from a Tape row's **Open**, which settles the field
and sends `Done` on the way to the item (4.3); the panel's own **Done** stays
disabled, because ending the session from under the rename field would take
the text with it. Back loses nothing either: the Stow panel's
back handler, and a sheet's while the dirty field is its own, discard that
unsaved text rather than send `Back`, and the `FieldSettled` that follows
releases the scan (4.3, 4.4); what Back throws away is text that was typed and
not saved, and a second Back then ends Stow or dismisses the sheet.
`Dismiss` is the one exit that does drop a waiting scan — the dismiss control
and the scrim are the user asking for the surface itself to go — and Back on a
sheet queued behind a field it does not own is that same dismiss.

Scan while `Item` is on top and the resolved item is the same: no sheet, no
navigation, the header flashes (`item.flash`) and `RESOLVED` plays. Scan
while `Item` is on top and different: the sheet opens over `Item`; `Open`
pops to `Scan` and pushes the new item (section 4).

## 6. Data layer

### 6.1 Generated client

`api/openapi.json` is the only source of request and response types. The
client is generated by openapi-generator-cli into
`app/shared/src/commonMain/kotlin/com/taldro/app/api/generated`, package
`com.taldro.app.api.generated`, and committed:

```
openapi-generator-cli generate \
  -i api/openapi.json -g kotlin \
  --library multiplatform \
  --additional-properties=serializationLibrary=kotlinx_serialization,\
packageName=com.taldro.app.api.generated,dateLibrary=kotlinx-datetime,\
enumPropertyNaming=UPPERCASE,omitGradlePluginVersions=true \
  -o app/shared/build/openapi-tmp
```

The mise task `app:client` runs the generator, copies
`src/commonMain/kotlin/**` from the temp output over the committed directory,
and deletes everything else the generator emits (its Gradle files, README,
docs). `app:client:check` generates into a temp directory and diffs; it runs in
the pre-push hook and in the CI `app` job. One generated `*Api` class exists
per OpenAPI tag; the generated models (`Item`, `InventorySummary`, `Member`,
`Invite`, `LookupMatch`, `TrashEntry`, `ErrorEnvelope`, `ItemWrite`, …) are the
app's models. Hand-written DTOs are forbidden: view models hold generated types
directly, and the only hand-written data classes are those with no API
counterpart (`StoredSession`, `IndexEntry`, `TapeRow`, `ScannedTag`,
`ScanContext`).

```kotlin
package com.taldro.app.net

class TaldroClient(
    private val baseUrl: StateFlow<String>,        // origin only, e.g. https://staging.api.taldro.com
    private val token: () -> String?,
    engine: HttpClientEngine,
    debug: Boolean,
) {
    val json: Json                             // the one Json instance, also used by patchBody
    val http: HttpClient                       // shared with Coil
    val apis: GeneratedApis                    // one property per generated *Api, bound to `http`
    var onUnauthorized: () -> Unit             // assigned by AppGraph once Session exists; breaks the Session ↔ client cycle
    suspend fun <T> call(block: suspend GeneratedApis.() -> HttpResponse<T>): ApiResult<T>
    suspend fun <T> raw(block: suspend HttpClient.() -> io.ktor.client.statement.HttpResponse, decode: KSerializer<T>): ApiResult<T>
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T, val requestId: String?) : ApiResult<T>
    data class Err(val error: TaldroError) : ApiResult<Nothing>
}
```

`json` is `Json { ignoreUnknownKeys = true; explicitNulls = false }`. `http`
is built with `ContentNegotiation(json)`, `DefaultRequest` (URL
`"${baseUrl.value}/api/v1/"`, `Authorization: Bearer` when `token()` is
non-null, `Accept: application/json`), `HttpTimeout` (request 30 s, connect
10 s), `HttpRequestRetry` on GET only (one retry on `IOException`), and
`Logging` at `LogLevel.INFO` with `Authorization` redacted in debug builds
only. `BaseUrl` holds the origin without `/api/v1`; the client appends the
prefix, and image paths from the API (which already carry `/api/v1/…`) are
prefixed with the origin only (section 6.5).

`call {}` and `raw {}` map a non-2xx response to `TaldroError` by parsing the
`{ "error": { code, message, details, request_id } }` envelope from the
response body, an unparsable body to `TaldroError.Server(status)`,
`SocketTimeoutException` and `HttpRequestTimeoutException` to `Timeout`, and
any other `IOException` to `Network`. The `x-request-id` header is captured
into `Ok.requestId` and into the error. A 401 `unauthorized` from any call
invokes `onUnauthorized` (which is `Session.signOut(Expired)`) before `Err` is
returned; `invalid_credentials` is not. An authenticated call made while
`token()` is null returns `Err(Unauthorized)` without a request and without
invoking the hook, so a request racing a sign-out cannot re-enter it.

**Partial `PATCH` bodies.** API section 9 makes three things true at once: an
absent field is left alone; `parent_id: null` and `image: null` are meaningful
writes; `null` for `name`, `description`, `quantity`, `tags` or `properties`
is a 422. With `explicitNulls = false`, encoding the generated write model
omits every field left at its default `null`, which is what a partial update
needs; the two meaningful nulls are then added explicitly:

```kotlin
package com.taldro.app.net

/** The fields of the item write model whose JSON null is a write, not an omission (API section 9). */
enum class NullableField(val json: String) { PARENT_ID("parent_id"), IMAGE("image") }

/** `write` encoded with unset fields omitted, plus `nulls` written as JSON null. */
fun patchBody(json: Json, write: ItemWrite, nulls: Set<NullableField> = emptySet()): JsonObject =
    JsonObject(json.encodeToJsonElement(write).jsonObject + nulls.associate { it.json to JsonNull })
```

`ItemRepository.patch` sends the `JsonObject` through `raw {}` to
`PATCH inventories/{inv}/items/{id}` and decodes the response with the
generated `Item` serializer. `ItemWrite` stays the only write model; nothing
hand-written mirrors the schema. `PatchBodyTest` asserts that
`ItemWrite(quantity = 3)` encodes to exactly `{"quantity":3}`, that
`nulls = {PARENT_ID}` encodes to `{"parent_id":null}`, and `ItemRepositoryTest`
asserts against `FakeTaldroServer` that no `PATCH` body ever carries a null
for the five fields the API rejects. The generated write model is expected to
declare every field nullable with default `null` on the PATCH schema; whether
the document declares one write schema or two is a task 2 verification item
(section 11.6), and the encoder works on either.

**Driving the generated client.** The generated multiplatform `ApiClient`
must be constructed over `http` (so Coil, `DefaultRequest` and the token
share one client) and its operations must surface the raw Ktor
`HttpResponse` for a non-2xx status, with body and headers, so `call {}` can
parse the envelope and `x-request-id`. openapi-generator 7.x's
`library=multiplatform` template wraps every operation result in its own
`HttpResponse<T>` exposing the underlying response and does not set
`expectSuccess`, which is what this design relies on. It is verified in
task 2 (section 11.6); the fallback is `net/Requests.kt`, one hand-written
Ktor request per endpoint over the shared `http` and the generated models
(`raw {}` already is that shape), which still satisfies the no-hand-written-
DTOs rule.

### 6.2 Token storage and session

```kotlin
package com.taldro.app.auth

data class StoredSession(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val activeInventoryId: String?,
)

interface TokenStore {
    suspend fun read(): StoredSession?
    suspend fun write(session: StoredSession)
    suspend fun clear()
}

expect fun tokenStore(): TokenStore
```

Android: `DataStore<Preferences>` file `taldro_session.preferences_pb` holding
`base_url`, `user_id`, `active_inventory_id` in the clear and `token` as
`base64(iv ‖ ciphertext)` encrypted with AES/GCM/NoPadding under a 256-bit key
in `AndroidKeyStore`, alias `taldro_token`, `setUserAuthenticationRequired(false)`,
a fresh 12-byte IV per write. A decrypt failure (key lost after a device
restore) reads as no session. iOS later: a Keychain generic-password item with
`kSecAttrAccessibleAfterFirstUnlock`.

`clear()` drops the record whole — all four keys, `base_url` with them — and
that is right: a sign-out, or a token revoked under the user (11.4), must
leave nothing of the session behind. The last-used origin 4.1 prefills is
therefore not kept here. It is not a secret, it outlives every session, and
it is the one thing a self-hoster would otherwise retype after every
sign-out, so it is a preference of its own, `LastBaseUrl` (7.4), in a store
of its own — never `taldro_session.preferences_pb` — written whenever
`BaseUrl.set` accepts an origin and out of `clear()`'s reach by construction.
`StoredSession.baseUrl` stays what it is, the origin the *stored session*
belongs to, so a restored session always talks to the server it was issued
by. At boot `BaseUrl` is seeded from the `base_url` launch extra (debug only,
9.3), else the stored session's origin, else the last-used one, else
`BaseUrl.DEFAULT`. The third is what 4.1's field shows when there is no
session left to restore, which is the only time SignIn is on screen.

```kotlin
package com.taldro.app.auth

/** Read side of "which inventory is active". Built first in AppGraph, written only by Session, read by
 *  TagIndex, ScanResolver, the repositories and the controllers, so none of them depends on Session. */
class ActiveInventory {
    val current: StateFlow<InventorySummary?>
    val id: String? get() = current.value?.id
    /** A 404 whose `details.resource` names the inventory is reported here by the repositories (6.8);
     *  Session collects it. SharedFlow(replay = 0, extraBufferCapacity = 4, DROP_OLDEST). */
    val gone: SharedFlow<String>
    fun reportGone(inventoryId: String)
}

/** One-method seams for the parts Session resets. They are declared beside SessionParts because Session
 *  is built in task 3 while every implementation arrives later (section 13), so nothing in `auth` depends
 *  on those classes. `ListCachePart.clear(except)` is what lets a selection keep the per-account
 *  `inventories` entry (below); `put` is how `refreshInventories` replaces it. */
interface PipelinePart { suspend fun reset(); fun submit(tag: ScannedTag) }
fun interface ClearablePart { suspend fun clear() }
interface IndexPart : ClearablePart { suspend fun rebuild() }
interface ListCachePart {
    fun clear(except: String? = null)                   // a selection keeps the `inventories` key (below)
    fun <T> put(key: String, value: T, ttl: Duration)   // 6.3; the TTL defaults to the key's row in its table
}
fun interface ImageCachePart { fun clearAll() }
fun interface ScannerPart { suspend fun disarm() }

/** Everything Session resets or clears, in the fixed order of 11.4. Each field is null until the task
 *  that builds it (section 13) and in tests that do not need it; the constructor never changes. */
class SessionParts(
    val pipeline: PipelinePart? = null,     // ScanPipeline, task 7
    val tape: ClearablePart? = null,        // Tape, task 7
    val itemCache: ClearablePart? = null,   // ItemCache, task 6
    val listCache: ListCachePart? = null,   // ListCache, task 4
    val index: IndexPart? = null,           // TagIndex, task 6
    val images: ImageCachePart? = null,     // the Coil ImageLoader's memory and disk caches, task 6
    val scanner: ScannerPart? = null,       // TagScanner, task 5
)

/** What the scan pipeline may ask the session to do. Sent by ScanPipeline effects (5.9), collected by
 *  Session on the application scope; the pipeline never holds or calls Session. */
sealed interface SessionCommand {
    /** Switch to `inventoryId`; when `resubmit` is set, feed it to `pipeline.submit` once the index is rebuilt. */
    data class SwitchInventory(val inventoryId: String, val resubmit: ScannedTag?) : SessionCommand
}

/** Thrown by selectInventory(id) when the id is not in `inventories` even after refreshInventories(); the caller hands the id
 *  to ActiveInventory.reportGone and 6.8 takes over. Declared in Session.kt. */
class InventoryGone(val inventoryId: String) : Exception()

class Session(
    private val store: TokenStore, private val client: TaldroClient,
    private val activeInventory: ActiveInventory, private val parts: SessionParts,
    private val commands: ReceiveChannel<SessionCommand>,   // Channel(UNLIMITED), built first in AppGraph; the send side goes to ScanPipeline
    private val scope: CoroutineScope,      // the application scope; outlives pipeline.reset(), so the onUnauthorized hook
                                            // and the command handler launched on it cannot cancel themselves
) {
    val current: StateFlow<StoredSession?>
    val user: StateFlow<User?>
    val inventories: StateFlow<List<InventorySummary>>
    val active: StateFlow<InventorySummary?> get() = activeInventory.current   // role comes from here
    val notice: StateFlow<SessionNotice?>             // "Signed out — …", "You no longer have access to …"
    val indexRebuild: Job?                            // the rebuild launched by the last selectInventory; joined by the command handler
    val mustPickInventory: StateFlow<Boolean>         // "the user must choose": raised by restore() when GET /me accepts the token and no
                                                      // inventory can be picked, by the refreshInventories() that follows a login when
                                                      // nothing is active and not exactly one inventory is listed, and by 6.8 phase three
                                                      // with zero or several left; cleared by a selection and by sign-out. The Main graph
                                                      // keeps Inventories on top while it is true (4.2)
    suspend fun restore(): RestoreResult              // read → GET /me → GET /inventories → pick active
    suspend fun signIn(baseUrl: String, token: String, user: User)
    suspend fun refreshInventories(): ApiResult<List<InventorySummary>>   // GET /inventories, never under sessionMutex; on 2xx replaces
                                                      // `inventories` and the `inventories` ListCache entry. Returns the result, so
                                                      // 6.8 phase one can tell "still listed" from "the refetch failed"
    suspend fun selectInventory(id: String)           // `id` looked up in `inventories`; absent → refreshInventories() before the mutex is taken; still absent →
                                                      // throw InventoryGone(id). Then under sessionMutex: 1 parts.pipeline?.reset(); 2 parts.tape?.clear();
                                                      // 3 itemCache clear and listCache clear except the `inventories` key, which is
                                                      //   per-account, not per-inventory (and Join has just refreshed it); 4 store + activeInventory; 5 parts.index?.clear(), then
                                                      // indexRebuild = scope.launch { parts.index?.rebuild() }
    suspend fun selectInventory(summary: InventorySummary)   // under sessionMutex: steps 1–3, then `summary` inserted into or replacing its id in
                                                      // `inventories`, then 4–5 with `summary` as the active one; no network call — Join (4.2) hands it
                                                      // the accept response
    suspend fun onInventoryGone(inventoryId: String)  // section 6.8, three phases; also run for every value collected from activeInventory.gone on `scope`
    suspend fun signOut(reason: SignOutReason)        // idempotent; see 11.4
}
```

`Session` is the last object `AppGraph` constructs (the order is in section
8): everything it resets is already built and is handed to it in
`SessionParts`, and everything below it reads `ActiveInventory` instead of
`Session`. The three upward paths are hooks and channels, not references:
`TaldroClient.onUnauthorized` is assigned after construction (6.1), an
inventory that has disappeared arrives as a value on `ActiveInventory.gone`,
and a switch requested by a scan arrives as a `SessionCommand`. There is no
`lateinit`, no lazy proxy and no constructor cycle, and the constructor
signature of `Session`, `TagIndex`, `ScanResolver` and `ItemRepository` is
the same in task 3 as in task 14.

`restore()` runs on launch: a stored token is validated with `GET /me`; a
401 wipes it, and nothing else does: a network failure, a timeout or a 5xx —
503 `unavailable` included, which only means the server is at capacity —
keeps the session and shows `Scan` with a banner ("No connection") so the app
still opens at the shelf. The active inventory is the remembered id if it is
still in `GET /inventories`, else the only inventory; when neither applies,
or the token is good but that list cannot be read, nothing is selected,
`mustPickInventory` is raised and the `Main` graph opens on `Inventories`,
which fetches the list again on entry. A login applies the same rule after
`refreshInventories()`: `SignInViewModel` selects the only inventory itself,
and with several or none the refresh raises the flag. It is a state, not an
event, because `restore()` runs before the `Main` graph is composed; a
subscriber that arrives later still reads it.

**Locking.** One non-reentrant `Mutex`, `sessionMutex`, serialises every
mutation of the session. `signIn`, `selectInventory(summary)` and `signOut`
hold it for their whole body; `selectInventory(id)` takes it once the id is
in `inventories` — `refreshInventories()` for an unlisted id runs before the
mutex is taken — and holds it to the end; `restore` holds it from the token
read to the active-inventory pick (launch, when nothing else runs);
`onInventoryGone` holds it only for its wipe phase (6.8). Two rules keep a
non-reentrant lock safe: no network call runs under it except inside
`restore` (`refreshInventories` is always unlocked), and no `Session`
function calls another public `Session` function while holding it —
`onInventoryGone` releases the lock after its wipe and only then calls
`selectInventory`, which takes it again; the `SwitchInventory` handler and
the `onUnauthorized` hook call `selectInventory` and `signOut` from plain
coroutines on `scope` that hold nothing. `signOut` is idempotent: a second
call waits for the lock, finds `current == null` and returns. `signOut`,
`selectInventory` and the wipe phase of `onInventoryGone` call
`parts.pipeline?.reset()` first, so nothing is in flight when the caches, the
Tape and the token go. A null part is skipped, which is how tasks 3 and 4 run
the same `Session` before the pipeline, the Tape and the index exist.

**Commands.** `Session` collects `commands` on `scope` for its whole life,
one at a time. `SwitchInventory(id, resubmit)`: `selectInventory(id)`; then
`indexRebuild?.join()`, so the resubmitted tag takes the index path when the
rebuild succeeded and the miss path when it did not; then
`parts.pipeline?.submit(resubmit)` when `resubmit` is set (`reset()` forgot
the dedupe memory, so the tag is never treated as a duplicate of the scan
that started the switch). The pipeline returned to `Idle` before it sent the
command (5.9), so `reset()` cancels nothing the switch depends on, and the
handler holds no lock while it waits. `Inventories` and `Settings › Switch`
call `selectInventory` directly from their view models; only pipeline
transitions go through a command.

### 6.3 Cache

In memory only.

```kotlin
package com.taldro.app.cache

class ItemCache(dispatcher: CoroutineDispatcher, val capacity: Int = 256) {
    val items: StateFlow<Map<String, Item>>      // insertion-ordered snapshot, newest write last
    fun get(id: String): Item?                   // pure snapshot read, items.value[id]; never mutates; any thread
    suspend fun apply(item: Item)                // on `dispatcher`; no-op when the stored copy has a newer updated_at; re-inserts at the newest end
    suspend fun invalidate(id: String)           // on `dispatcher`
    suspend fun clear()                          // on `dispatcher`
}

data class Cached<T>(val value: T, val fetchedAt: Instant, val stale: Boolean)

class ListCache(dispatcher: CoroutineDispatcher, val capacity: Int = 32) {
    fun <T> flow(key: String, ttl: Duration, fetch: suspend () -> T): Flow<Cached<T>>   // reads a snapshot; stores the fetch result on `dispatcher`
    fun <T> put(key: String, value: T, ttl: Duration)   // dispatched to `dispatcher`; how Session replaces the `inventories` entry (6.2);
                                                 // the TTL defaults to the key's row in the table below
    fun invalidate(prefix: String)               // dispatched to `dispatcher`
    fun clear(except: String? = null)            // dispatched to `dispatcher`; a selection keeps the per-account `inventories` key (6.2)
}
```

Both caches evict by **write** recency, never by read recency: the map is
insertion-ordered, `apply` (and a `ListCache` store) re-inserts at the newest
end, and past `capacity` the oldest write goes. A read-recency LRU would make
`get` a second writer off `stateDispatcher` — a view model on the main thread
touching the same structure that `apply` and `invalidate` mutate — which 5.1
forbids. Nothing is lost by the choice: every screen that shows an item issues
its own `GET .../items/{id}`, and that response's `apply` is what keeps a
displayed item young. `ListCache` is touched from view models (`flow`) and
from the pipeline's coroutines (6.4's `invalidate`), so its mutations are
dispatched too; `flow` itself only reads.

| Data | Source | TTL | Bound | Notes |
|---|---|---|---|---|
| tag index | `GET .../items?limit=1000` paged | rebuilt per 5.5 | 5000 entries | load-bearing for provisional resolve; writes to the index only |
| item by id | `GET one`, lookups, create, patch, restore | write-through, no TTL | 256, evicted by write recency | reads never wait on it; `Item` always issues `GET .../items/{id}` for `path` and shows the cached copy meanwhile |
| children of a parent | `GET .../items?parent=` (one page of 1000) | 30 s, stale-while-revalidate | 32 keys, evicted by write recency | key `children:<parentId>` (`children:root` for the top level); Browse levels and `Item`'s children list; rows render from the page, not from `ItemCache`; invalidated per 6.6 by every write that changes a `parent_id` or creates, trashes or restores an item, and by 6.4 |
| inventories | `GET /inventories` | 10 min | one | refreshed on `Inventories` entry and by 6.8 |
| trash | `GET .../trash` | none | one | refetched on entry and after every restore or purge |
| lookups, search, members, invites, tokens | their endpoints | none | — | always fresh |

Stale values render immediately with a hairline progress bar; a spinner never
covers content. Writes are not optimistic: the UI shows `Pending` (a Tape row,
a disabled control with progress) until the server answers, then applies the
returned `Item`. `ItemCache.apply` and `TagIndex.apply` share the
`updated_at` rule of 5.5, so a listing or lookup that started before a
`PATCH` and lands after it cannot overwrite the newer body.

### 6.4 Invalidation on write failure

Any 404 `not_found` or 409 (`tag_taken`, `cycle`, `not_trashed`) returned by
a `PATCH`, `POST` or `DELETE` on an item: `ItemCache.invalidate(id)` (for a
409 `tag_taken` on a `POST`, which has no id yet, the holder's
`details.item_id`), `ListCache.invalidate("children:")`, and
`TagIndex.refresh()` — a full, coalesced rebuild (5.5). Per-page refresh was
rejected: the listing is live-only and cursor windows shift whenever items are
created, trashed or purged, so no stored page range describes the same window
twice. A 404 on a scanned tag is not a failure; it is the unknown-tag path of
5.4. A 404 whose `details.resource` names the inventory is the inventory-gone
path of 6.8, not an item invalidation.

### 6.5 Images

Coil 3 `ImageLoader` built once in `AppGraph` with
`KtorNetworkFetcherFactory(client.http)` so the bearer header and base URL come
from the same `DefaultRequest`, and `CacheControlCacheStrategy()` so
`Cache-Control: private, max-age=31536000, immutable` is honoured and, when a
cached entry does expire, `If-None-Match` is sent with the stored `ETag` and a
304 refreshes it. `Item.image.url` and `thumb_url` are absolute paths that
already carry `/api/v1`; a `Mapper<ImageRef, String>` prefixes the origin from
`BaseUrl` (not the `/api/v1/` default request base) and the full URL is the
cache key, so a replaced image is a new key. Memory cache 25 % of app memory;
disk cache 128 MB at `cacheDir/taldro_images`. Lists, sheet and Tape use
`thumb_url`; `Photo` uses `url` with the thumb as placeholder.
`Session.signOut()` clears the memory cache and the disk cache. The loader is
built in task 6 because the sheet and Browse rows need thumbnails before the
camera arrives.

Upload: `compressForUpload(bytes, maxEdge = 2048, quality = 85)` applies EXIF
orientation and re-encodes JPEG in `androidMain`; `ItemRepository.setImage`
base64-encodes and sends `PATCH .../items/{id}` `{"image": {"base64": …,
"mime": "image/jpeg"}}`; `removeImage` sends `patchBody(ItemWrite(), nulls =
{IMAGE})`, i.e. `{"image": null}`. A create from `Photo` capture on a new item
is not a path in v1: the item exists before its photo.

### 6.6 Repositories

```kotlin
package com.taldro.app.repo

class ItemRepository(client: TaldroClient, cache: ItemCache, index: TagIndex, lists: ListCache, active: ActiveInventory) {
    suspend fun get(id: String): ApiResult<Item>                          // GET, has `path`
    suspend fun children(parentId: String?, limit: Int = 1000): ApiResult<ItemListPage>   // one page; ListCache key children:<parentId ?: "root">
    suspend fun search(q: String, limit: Int = 50): ApiResult<ItemListPage>
    suspend fun create(body: ItemWrite): ApiResult<Item>
    suspend fun patch(id: String, body: ItemWrite, nulls: Set<NullableField> = emptySet()): ApiResult<Item>
                                                                          // rejects a body carrying tags or properties
    suspend fun move(id: String, parentId: String?): ApiResult<Item>      // nulls = {PARENT_ID} when parentId is null
    suspend fun setQuantity(id: String, quantity: Int): ApiResult<Item>   // clamped 0…1 000 000
    suspend fun addTag(id: String, tag: String): ApiResult<Item>          // GET then PATCH union
    suspend fun removeTag(id: String, tag: String): ApiResult<Item>       // GET then PATCH difference
    suspend fun setProperty(id: String, key: String, value: String): ApiResult<Item>   // GET then PATCH fresh + (key → value)
    suspend fun removeProperty(id: String, key: String): ApiResult<Item>  // GET then PATCH fresh − key
    suspend fun setProperties(id: String, mutate: (Map<String, String>) -> Map<String, String>): ApiResult<Item>
    suspend fun setImage(id: String, jpeg: ByteArray): ApiResult<Item>
    suspend fun removeImage(id: String): ApiResult<Item>                  // nulls = {IMAGE}
    suspend fun trash(id: String): ApiResult<Unit>
    suspend fun restore(id: String): ApiResult<Item>
}
class TrashRepository      // list, purge(id), purgeAll
class LookupRepository     // inInventory(tag): ApiResult<Item>, everywhere(tag): ApiResult<LookupResult>
class InventoryRepository  // list, create, members, setRole, remove, leave, invites, createInvite, revokeInvite, previewInvite,
                           // acceptInvite(code): ApiResult<InventorySummary> — the joined inventory (4.2, 11.6); inserted into or replacing its id in the
                           // `inventories` ListCache entry (refreshed, not invalidated: Session.selectInventory(summary) then needs no fetch)
class AccountRepository    // login, register, logout, me, setDisplayName, changePassword, tokens, revokeToken
```

`ItemWrite` is the generated write model. Every repository applies returned
items to `ItemCache` and `TagIndex` (5.5's `updated_at` rule), invalidates the
`ListCache` keys the write touched — `children:<previous parent>` and
`children:<new parent>` (`root` for `null`) on create, move, trash and
restore; `trash` on trash, restore and purge — so `Item`'s children list and a
Browse level refetch on their next composition while the stale page still
renders (6.3), and runs 6.4 on failure. A 404 whose `details.resource` names
the inventory is reported through `ActiveInventory.reportGone` instead (6.8);
a repository never holds or calls `Session`.

`POST .../items/{id}/restore` answers 200 with the restored `Item`,
reattached to its nearest live ancestor (`api/openapi.json`), so `restore`
above needs no follow-up `GET`. Which routes serve a trashed item is fixed by
the same document, and the single-item read is not one of them:
`GET .../items/{id}` serves live items only and answers 404 `not_found`
naming the item for a trashed one, exactly as for a purged one. Both lookups
do serve trashed items — `GET /inventories/{inv}/lookup/{tag}` and every
match of `GET /lookup/{tag}` carry the item whether or not `deleted_at` is
set, which is what makes `TrashedHere` possible (5.4) — and so do the trash
listing, whose entries carry the roots of the trashed subtrees as `item`, and
`GET .../items/{id}/image`. The `Item` trashed variant is therefore fed from
the trash listing (4.5).

### 6.7 Error mapping

```kotlin
package com.taldro.app.net

sealed interface TaldroError {
    val status: Int?; val message: String; val requestId: String?
    data class Unauthorized(...) : TaldroError            // 401 unauthorized
    data class InvalidCredentials(...) : TaldroError      // 401 invalid_credentials
    data class Forbidden(...) : TaldroError               // 403 forbidden
    data class NotFound(val resource: String?, ...) : TaldroError   // details.resource
    data class Timeout(...) : TaldroError                 // 408 timeout, client timeouts
    data class EmailTaken(...) : TaldroError              // 409
    data class TagTaken(val tag: String, val itemId: String, ...) : TaldroError
    data class Cycle(...) : TaldroError
    data class LastOwner(val inventoryIds: List<String>, ...) : TaldroError
    data class NotTrashed(...) : TaldroError
    data class InviteExpired(...) : TaldroError           // 410
    data class PayloadTooLarge(...) : TaldroError         // 413
    data class UnsupportedMedia(...) : TaldroError        // 415
    data class Validation(val fields: List<FieldError>, ...) : TaldroError   // 422, details[].field/message
    data class BadRequest(...) : TaldroError              // 400
    data class Server(override val status: Int, ...) : TaldroError          // 500 internal, 503 unavailable, unknown
    data class Network(val cause: Throwable) : TaldroError
    data object Overflow : TaldroError                    // client only: the scan channel was full (5.6); status null, code `overflow`
}
```

`(...)` stands for the three properties of the interface: `status`, `message`,
`requestId`. Every `*.error` node has a sibling `*.errorCode` node carrying the
API `code` (or `network` / `timeout` for transport failures) so flows assert on
codes, not copy.

| Status, code | Where | UI |
|---|---|---|
| 400 `bad_request` | never expected | banner "Something went wrong" with the request id, long-press copies |
| 401 `unauthorized` | any call | `Session.signOut(Expired)`; `SignIn` with "Signed out" line |
| 401 `invalid_credentials` | SignIn | inline "Email or password is wrong"; email kept |
| 403 `forbidden` | any write | mutating controls are hidden for viewers; if it arrives anyway: banner "You can only view this inventory", `GET /inventories` to refresh the role, logged as a bug signal |
| 404 `not_found` | scanned tag | unknown-tag path (5.4), not an error |
| 404 `not_found`, `details.resource` = inventory | any `/inventories/{inv}/…` call | the inventory-gone rule (6.8) |
| 404 `not_found`, item | item write, open | "That item is gone"; invalidate (6.4); `Item` shows `item.gone` with Back — on open, only once the trash listing turns out not to hold the item (4.5) |
| 404 / 410 on invite | SignIn, Inventories | inline on the code field: "Unknown code" / "That invite is used up" |
| 408 `timeout`, 503 `unavailable`, 500 `internal`, `Network`, `Timeout` | any | retryable: Tape row `Failed(retryable)` with Retry; sheet `Failed` with Retry; screen banner with Retry; `internal` shows the request id |
| 409 `email_taken` | SignIn register | inline on the email field |
| 409 `tag_taken` | link, create, Stow unknown | `Refused(TagTaken)` row or banner "Already on *name*" with **Open** (`details.item_id`); name from the cache or a `GET` |
| 409 `cycle` | move, Stow | `Refused(Cycle)` inline: "That item contains this box" |
| 409 `last_owner` | Members, leave | banner naming the inventories from `details.inventory_ids`: "Make someone else an owner first" |
| 409 `not_trashed` | restore | silent refresh; `Done` with no effects |
| 413 `payload_too_large`, the first | Photo | "Photo is too big — retrying smaller" then one retry at 1536 px; not a failure yet, so the line is a notice and the upload is still running |
| 413 `payload_too_large`, on that retry | Photo | terminal: "That photo is too large, even shrunk" — the first line promises a retry that is not coming. There is never a third attempt, and the capture is kept so it can be retaken or replaced |
| 415 `unsupported_media_type` | Photo | "That image format isn't supported" |
| 422 `validation_failed`, field `invite_code` | SignIn register with the code field empty | inline on the code field: "Invite code needed" (4.1) |
| 422 `validation_failed` | any form | each `details[].field` onto `<screen>.fieldError.<field>`; unmapped fields into the screen's error line |

### 6.8 The active inventory stops being visible

API section 6 returns 404 `not_found` for an inventory the user is not a
member of, so after the owner deletes it, removes this user, or this user
leaves from `Settings`, every `/inventories/{inv}/…` call 404s — the index
rebuild, every confirmation, every browse level, every write. The rule:

1. A 404 whose `details.resource` names the inventory kind (the value
   `api/openapi.json` enumerates for it; read in task 2) is reported by the
   repository through `ActiveInventory.reportGone(inv)` (6.2); `Session`
   collects `gone` on the application scope and runs `onInventoryGone(inv)`.
   The app's own successful `DELETE …/members/{me}` (leave, from `Settings`)
   calls `Session.onInventoryGone(inv)` directly.
2. `onInventoryGone` runs in three phases and holds `sessionMutex` (6.2)
   only in the second. Phase one, unlocked: refetch `GET /inventories`; if
   `inv` is still listed (a transient inconsistency), nothing happens, and
   if the refetch fails nothing happens either — the next 404 reports the
   inventory again. Phase two, under the lock: if `current` is null or
   `activeInventory.id != inv` (a sign-out or a switch got there first),
   return; otherwise `pipeline.reset()`, `Tape.clear()`,
   `ItemCache`/`ListCache`/`TagIndex` cleared, `active` set to `null`, the
   stored `active_inventory_id` cleared, `notice` set to "You no longer have
   access to *name*"; release the lock.
   Phase three, unlocked: with exactly one remaining inventory,
   `selectInventory(remaining.id)` — which takes the lock itself, which is
   why phase two released it — and the notice shows on `Scan`; otherwise
   `mustPickInventory` is raised (6.2) and the `Main` graph, which follows
   it, navigates to `Inventories` with `popUpTo(ScanRoute)`.
   `onInventoryGone` never holds the mutex while calling `selectInventory`;
   `SessionTest`'s one-remaining case runs under `runTest`, where a
   re-entrant `lock()` hangs past the timeout and fails.
3. Repositories never retry or refresh against the gone inventory; 6.4's
   refresh is skipped for that error, which is what stops the loop.

## 7. Platform seams

All seams are declared in `commonMain`; `androidMain` implements them now,
`iosMain` later. Nothing else in `shared` is platform-specific. One
Android-only setting lives outside `shared` and has no seam by design:
`testTagsAsResourceId`, set in `androidApp`'s `MainActivity` (9.3).

### 7.1 TagScanner

```kotlin
package com.taldro.app.scan

enum class ScanSource { NFC, QR, MANUAL }

data class ScannedTag(
    val value: String,          // NFC: lower-case hex UID; QR: payload verbatim
    val source: ScanSource,
    val at: Instant,
)

sealed interface ScannerState {
    data object Unavailable : ScannerState      // no NFC hardware (and no injector)
    data object Disabled : ScannerState         // NFC switched off in system settings
    data object Disarmed : ScannerState
    data object Armed : ScannerState            // ambient reading (Android reader mode)
    data object RequiresGesture : ScannerState  // the platform needs a user gesture per session (iOS CoreNFC)
    data object Reading : ScannerState          // a gesture-started session is open
}

interface TagScanner {
    val tags: Flow<ScannedTag>
    val state: StateFlow<ScannerState>
    suspend fun arm()
    suspend fun disarm()
}

/** Debug and test source. Injected scans carry the source the caller names (`NFC` or `QR`). */
class InjectedTagScanner : TagScanner {
    fun inject(value: String, source: ScanSource = ScanSource.NFC, delay: Duration = Duration.ZERO)
}

/** Merges delegates; `state` is `Armed` if any delegate is armed, so an emulator with no NFC radio still reports a working scanner when the injector is present. */
class CompositeTagScanner(private val delegates: List<TagScanner>) : TagScanner

```

`openNfcSystemSettings()` is **not** part of this package: it is declared in
`com.taldro.app.platform` beside `haptics()` and `KeepScreenOn` (7.3), because
it opens a system settings screen rather than scanning anything.

`tags` is a hot `SharedFlow(replay = 0, extraBufferCapacity = 8,
onBufferOverflow = DROP_OLDEST)` in every implementation.

**Arming is app-scoped.** `TaldroApp` observes the Activity lifecycle through
`LocalLifecycleOwner` while the `Main` graph is composed: `ON_RESUME` →
`arm()`, `ON_PAUSE` → `disarm()`; leaving the `Main` graph (sign-out) →
`disarm()`. Both are idempotent. The hardware therefore stays armed on
`Scan`, `Item`, `Browse` and the inert screens alike, and it is the pipeline's
routing by `ScanContext` (section 4), not the hardware, that decides what a
scan does. `ScanViewModel` collects `TagScanner.tags` once for the life of
`AppGraph` and feeds `ScanPipeline.submit`. In `Stowing` on a gesture
platform the pipeline calls `arm()` again after each finished row, and
`Item › Scan NFC tag` calls `arm()` on tap.

Android: `NfcTagScanner(activityProvider: () -> ComponentActivity?)` in
`androidMain` calls `NfcAdapter.enableReaderMode(activity, callback,
FLAG_READER_NFC_A or FLAG_READER_NFC_B or FLAG_READER_NFC_F or
FLAG_READER_NFC_V or FLAG_READER_SKIP_NDEF_CHECK or
FLAG_READER_NO_PLATFORM_SOUNDS, null)` and emits
`tag.id.toHexString().lowercase()`. `state` is `Unavailable` when
`NfcAdapter.getDefaultAdapter()` is null, `Disabled` when `!isEnabled`
(re-checked on resume and on `ACTION_ADAPTER_STATE_CHANGED`), `Armed` after
`arm()`. Reading a UID needs no `connect()`, so there is no mid-read failure to
report. `openNfcSystemSettings()` starts `Settings.ACTION_NFC_SETTINGS`.

**The OS launch path (Android).** A tag waved past the phone while taldro is
*not* the resumed Activity with reader mode on — from the home screen, over
another app, or over SignIn, where nothing is armed — launches it: the manifest
declares `TECH_DISCOVERED` on `MainActivity` with a tech list of exactly the
four reader-mode technologies (`NfcA`, `NfcB`, `NfcF`, `NfcV`), and no NDEF
filter, since taldro tags are plain UIDs. `MainActivity` (singleTask, so a
second tag is `onNewIntent`, never a second Activity) turns the Intent's `Tag`
into a `ScannedTag` through the same `Tag.uid()` and `ScannedTag.nfc` the
reader callback uses, and offers it to `AppGraph.launchScans`, a
`LaunchScanGate`. The gate holds the tag until the pipeline can act — signed in,
with an inventory active and a screen that takes scans on top — and then calls
`ScanPipeline.submit` once, re-stamping `at` as it leaves. The inventory is a
condition of its own because a login publishes the session before
`GET /inventories` and the pick that follows it: released on the session alone,
the tag would resolve to "No inventory is selected" and the pick's
`pipeline.reset()` would then wipe that sheet with the tag already consumed.
A later tag before that moment replaces the held one. Over an inert screen
`TaldroApp` pops to Scan first, which is what releases the tag; while an
inventory must be picked it waits for the pick. A dispatch Intent replayed from
Recents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`, after the user backed out of a
tag-launched task) is not a tag near the phone and is ignored. The two paths
never both fire: the NFC service dispatches an Intent only when no resumed
Activity's reader mode took the tag. The filter matches every NfcA/B/F/V tag —
a bank card in the same pocket launches taldro too — which is the accepted
cost of not having to open the app first.

### 7.2 CodeScanner

```kotlin
sealed interface CodeScannerState {
    data object NoCamera : CodeScannerState
    data object PermissionRequired : CodeScannerState
    data object PermissionDenied : CodeScannerState       // denied permanently; offer system settings
    data object Ready : CodeScannerState
    data object Active : CodeScannerState                 // a collector is bound
}

interface CodeScanner {
    /** Cold: collecting binds the camera and analysis; cancelling releases both. At most one emission per payload per 1500 ms. */
    val codes: Flow<ScannedTag>
    val state: StateFlow<CodeScannerState>
    val torchAvailable: StateFlow<Boolean>
    suspend fun requestPermission(): Boolean
    fun setTorch(on: Boolean)
}

@Composable expect fun CameraPreview(scanner: CodeScanner, modifier: Modifier = Modifier)
expect fun openAppSystemSettings()
```

Android: `ZxingCodeScanner(context, lifecycleOwnerProvider)` binds CameraX
`Preview` and `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`, back camera, the
analyzer on its own thread) to `ZxingFrameDecoder` — zxing on the Y plane,
every format the labels spec lists, entirely on the device (owner decision
2026-10-13: no Google ML Kit) — emitting the decoded text verbatim with
`ScanSource.QR`. `CameraPreview.android.kt`
is an `AndroidView` over `PreviewView` (`COMPATIBLE` mode, so it renders under
the emulator's swiftshader). Permission goes through
`ActivityResultContracts.RequestPermission` from a `rememberLauncher` inside
the actual `CameraPreview`. `Photo` capture reuses the same CameraX session
with an `ImageCapture` use case. Codes from the camera enter
`ScanPipeline.submit` exactly like tags.

### 7.3 Haptics

```kotlin
package com.taldro.app.platform

enum class Feedback { RESOLVED, ADDED, CORRECTED, REFUSED, NEUTRAL, ERROR }

interface Haptics {
    var enabled: Boolean
    fun play(feedback: Feedback, intensity: Float = 1f)   // intensity scales ADDED with the session count
}

expect fun haptics(): Haptics
```

Android: `AndroidHaptics(context)` over `VibratorManager.defaultVibrator`
(API 31+) or `Vibrator` (API 28–30), using `VibrationEffect.startComposition()`
primitives when `areAllPrimitivesSupported` says so and the fallbacks of
section 3.4 otherwise. `commonTest` uses `FakeHaptics` recording calls.

### 7.4 Token storage, last-used origin, HTTP engine, images, screen

```kotlin
expect fun tokenStore(): TokenStore                                   // 6.2

/** The last origin `BaseUrl.set` accepted, kept beside the session record and never in it (4.1, 6.2).
 *  Both calls are synchronous: `BaseUrl.set` writes from the field's thread, `AppGraph.boot` reads once. */
interface LastBaseUrl { fun read(): String?; fun write(origin: String) }
expect fun lastBaseUrl(): LastBaseUrl                                  // SharedPreferences file of its own; NSUserDefaults on iOS

expect fun httpEngine(): HttpClientEngine                              // OkHttp on Android, Darwin later
expect suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray
@Composable expect fun KeepScreenOn(enabled: Boolean)                  // FLAG_KEEP_SCREEN_ON on the window
@Composable expect fun rememberImageSource(): ImageSource              // TakePicture + PickVisualMedia on Android
interface ImageSource { suspend fun capture(): ByteArray?; suspend fun pick(): ByteArray? }
```

Android actuals that need a `Context` read it from `PlatformContext`, a
holder in `androidMain` that `TaldroApplication` initialises before
`AppGraph` is built.

### 7.5 iOS later

`iosMain` implements: `CoreNfcTagScanner` over `NFCTagReaderSession`
(`NFCMiFareTag`, `NFCISO15693Tag` identifiers, hex lower-cased);
`AvFoundationCodeScanner` over `AVCaptureMetadataOutput`;
`CameraPreview.ios.kt` as a `UIKitView` over `AVCaptureVideoPreviewLayer`;
`KeychainTokenStore`; `httpEngine()` returning `Darwin`; `compressForUpload`
over `UIImage`; `IosHaptics` over `UIImpactFeedbackGenerator` and
`UINotificationFeedbackGenerator`; `KeepScreenOn` over
`UIApplication.idleTimerDisabled`. `lastBaseUrl()` is the one seam that does
not wait for the port: an `NSUserDefaults` actual needs no view controller, so
it is real in `iosMain` from the task that declares the seam.

CoreNFC is session-modal: a reader session shows a system sheet, reads one
tag, and ends. There is no ambient scanning on iOS. `CoreNfcTagScanner.state`
is therefore `RequiresGesture` while idle and `Reading` while a session is
open; `arm()` starts a session and `disarm()` invalidates it; the app-scoped
`ON_RESUME` arming of 7.1 is a no-op on this platform. `ScanScreen` renders a
56 dp **Tap to scan** primary control whenever `state` is `RequiresGesture`,
`Item › Scan NFC tag` starts the session itself, and in `Stowing` the
pipeline calls `arm()` again after each finished row so rapid add becomes
tap-scan-tap-scan. Every scan-reachable destination is also reachable through
`Browse`, so nothing in the design depends on ambient scanning being
available. The iOS targets (`iosArm64`, `iosSimulatorArm64`) are declared in
`shared/build.gradle.kts` from task 1 with an empty `iosMain`, so the source
set exists before the port begins. The guard against a JVM-only API leaking
into `commonMain` is `:shared:compileCommonMainKotlinMetadata`, which compiles
`commonMain` against the common stdlib alone and runs on any host; that is the
task every gate, the `app:lint` task and the CI `app` job run. Compiling the
Apple targets themselves (`:shared:compileKotlinIosArm64`,
`:shared:compileKotlinIosSimulatorArm64`) is also a CI gate, and is the only
thing that type-checks the `iosMain` actuals. This section said until task 2
that it needs macOS; it does not. Kotlin/Native ships Linux-hosted prebuilt
platform libraries for `ios_arm64`, `ios_simulator_arm64` and `ios_x64`, so
producing a klib for an Apple target works on any host. macOS is needed to
*link* a framework or an app binary and to run a simulator, which is where the
port begins, not where it is checked.

## 8. Module and package layout

```
app/
  settings.gradle.kts                  includes :shared, :androidApp
  build.gradle.kts                     plugin versions from the catalog, ktlint, detekt
  gradle/libs.versions.toml            every version in section 2; `taldro` version bumped by release-please
  shared/
    build.gradle.kts                   androidTarget(); iosArm64(); iosSimulatorArm64(); compose (with ui-backhandler,
                                       section 2); serialization
    src/commonMain/kotlin/com/taldro/app/
      api/generated/                   openapi-generator output, committed, never edited
      net/
        TaldroClient.kt                HttpClient, GeneratedApis, call {}, raw {}, onUnauthorized
        PatchBody.kt                   NullableField, patchBody()
        ApiResult.kt                   Ok / Err
        TaldroError.kt                 sealed error + FieldError
        ErrorParser.kt                 envelope → TaldroError, status fallbacks, details.resource
        BaseUrl.kt                     StateFlow<String> holder (origin only), default, validation, the onSet hook (7.4)
      auth/
        StoredSession.kt  TokenStore.kt (interface + expect fun)  ActiveInventory.kt  SessionParts.kt
        SessionCommand.kt  Session.kt  SignOutReason.kt  SessionNotice.kt
      cache/
        ItemCache.kt  ListCache.kt  Cached.kt  Bounded.kt (insertion-ordered map with a cap; evicts the oldest write)
      index/
        TagIndex.kt  IndexEntry.kt  IndexState.kt  IndexJournal.kt
      repo/
        ItemRepository.kt  TrashRepository.kt  LookupRepository.kt  InventoryRepository.kt  AccountRepository.kt
      scan/
        ScannedTag.kt  ScanSource.kt  TagScanner.kt  ScannerState.kt  CodeScanner.kt  CodeScannerState.kt
        InjectedTagScanner.kt  CompositeTagScanner.kt  TagHygiene.kt
        Resolution.kt  ScanResolver.kt  ResolveStep.kt  ScanContext.kt
        ScanState.kt  ScanInput.kt  ScanEffect.kt  ScanMachine.kt  ScanEvent.kt  ScanPipeline.kt
      tape/
        Tape.kt  TapeRow.kt  RowStatus.kt  RowEffect.kt  JobRef.kt  TapeUndo.kt
      job/
        JobController.kt  JobKind.kt  RowOutcome.kt  RefusalReason.kt  ControllerFactory.kt
        StowController.kt  MoveController.kt  RestoreController.kt  LinkTagController.kt
        CreateController.kt  QuantityController.kt
      platform/
        Haptics.kt (interface, Feedback, expect fun)  HttpEngine.kt (expect)  ImageCompress.kt (expect)
        ImageSource.kt (interface, expect composable)  KeepScreenOn.kt (expect composable)
        SystemSettings.kt (expect funs)  Clock.kt  LastBaseUrl.kt (interface + expect fun, 7.4)
      images/
        ImageLoaderFactory.kt  ImageRef.kt  ImageRefMapper.kt
      vm/
        SignInViewModel.kt  InventoriesViewModel.kt  ScanViewModel.kt  ItemViewModel.kt
        PhotoViewModel.kt  BrowseViewModel.kt  SettingsViewModel.kt  MembersViewModel.kt
      ui/
        TaldroApp.kt                   theme, graph switch, NavHost, ResolveSheet host with its BackHandler and drag
                                       handle (4.4), ScanContext provider (feeds ContextChanged to the pipeline),
                                       lifecycle arming; no root semantics
        nav/Routes.kt  nav/Navigator.kt  nav/TaldroNavHost.kt
        theme/Color.kt  theme/ExtendedColors.kt  theme/Type.kt  theme/Theme.kt
        components/ThumbBar.kt  HoldToConfirm.kt  StateBackdrop.kt  ItemRow.kt  TapeStrip.kt  TapeRowView.kt
                   ErrorBanner.kt  QuantityStepper.kt  Breadcrumb.kt  ProgressHairline.kt  QueuedChip.kt
        screens/SignInScreen.kt  InventoriesScreen.kt  ScanScreen.kt  ResolveSheet.kt  StowPanel.kt
                CameraPanel.kt  ItemScreen.kt  PhotoScreen.kt  BrowseScreen.kt  SettingsScreen.kt  MembersScreen.kt
      di/AppGraph.kt                   constructor wiring of everything above, in this order, with no lateinit and no
                                       lazy proxy: sessionCommands (Channel<SessionCommand>(UNLIMITED)), ActiveInventory,
                                       BaseUrl, TaldroClient, stateDispatcher, ItemCache, ListCache, TagIndex, repositories,
                                       ScanResolver, Tape, ControllerFactory, scanContext (MutableStateFlow<ScanContext>;
                                       its host half written by TaldroApp, its `dirty` by whatever holds unsaved input,
                                       section 4), ScanPipeline (send side of sessionCommands), ImageLoader,
                                       ScanViewModel, Session(SessionParts, receive side of sessionCommands), then
                                       client.onUnauthorized = { scope.launch { session.signOut(Expired) } };
                                       `debug` and `forceNoIndex` flags
    src/androidMain/kotlin/com/taldro/app/
      platform/PlatformContext.kt  Haptics.android.kt  HttpEngine.android.kt  ImageCompress.android.kt
               ImageSource.android.kt  KeepScreenOn.android.kt  SystemSettings.android.kt
      auth/TokenStore.android.kt       DataStore + AndroidKeyStore envelope
      scan/NfcTagScanner.kt  ZxingCodeScanner.kt  CameraPreview.android.kt
    src/iosMain/                       empty in v1; the targets are declared so it compiles
    src/commonTest/kotlin/com/taldro/app/
      fake/FakeTaldroServer.kt         Ktor MockEngine handler with an in-memory inventory model
      fake/FakeHaptics.kt  fake/FakeTagScanner.kt  fake/FakeTokenStore.kt  fake/TestGraph.kt
      net/ErrorParserTest.kt  net/TaldroClientTest.kt  net/PatchBodyTest.kt
      index/TagIndexTest.kt  index/TagIndexPropertyTest.kt
      scan/ScanMachineTest.kt  scan/ScanResolverTest.kt  scan/ScanPipelineTest.kt  scan/TagHygieneTest.kt
      tape/TapeTest.kt  tape/TapeUndoTest.kt
      job/ControllerMatrixTest.kt  job/StowControllerTest.kt  job/LinkTagControllerTest.kt
      repo/ItemRepositoryTest.kt  cache/ListCacheTest.kt  cache/ItemCacheTest.kt  auth/SessionTest.kt
      vm/*ViewModelTest.kt
    src/androidUnitTest/kotlin/        TokenStoreTest.kt (Robolectric), ImageCompressTest.kt
  androidApp/
    build.gradle.kts                   applicationId com.taldro.app; debug applicationIdSuffix ".debug"; signing from env; verifyReleaseManifest task
    src/main/AndroidManifest.xml       NFC (not required), CAMERA, INTERNET; MainActivity singleTask portrait
    src/main/kotlin/com/taldro/app/android/
      TaldroApplication.kt             PlatformContext, AppGraph, ImageLoader
      MainActivity.kt                  setContent { Box(Modifier.semantics { testTagsAsResourceId = true }) { TaldroApp(graph) } };
                                       NFC adapter state receiver
      LaunchExtras.kt                  reads nothing in release
    src/debug/AndroidManifest.xml      DebugScanReceiver, DebugScanLinkActivity with the taldro-debug scheme
    src/debug/kotlin/com/taldro/app/android/debug/
      LaunchExtras.kt                  reads base_url and force_no_index from the launch intent
      DebugScanInjector.kt  DebugScanReceiver.kt  DebugScanLinkActivity.kt  DebugGraph.kt
    src/androidTest/kotlin/com/taldro/app/android/
      SmokeTest.kt  TestTagAuditTest.kt  DebugInjectorTest.kt
  e2e/
    run.sh  seed.sh  lib.sh  verify-lookup-encoding.sh
    flows/subflows/sign-in.yaml  flows/*.yaml  qr/  out/
```

`shared` holds every line of business logic and every screen; `androidApp` is
the Activity, the manifest, the debug hooks and signing. The `debug` source set
replaces `LaunchExtras.kt` and adds the injector; release builds compile
without it, so the receiver, the scheme and the extras reader do not exist in
the release APK. `app/e2e/` exists from task 1 (runner skeleton) and grows
per task (section 13).

## 9. Debug build and test automation

### 9.1 Build types

| | debug | release |
|---|---|---|
| application id | `com.taldro.app.debug` | `com.taldro.app` |
| version name | `<taldro>-debug` | `<taldro>` |
| `LaunchExtras` | reads `base_url`, `force_no_index` | no-op |
| `TagScanner` | `CompositeTagScanner(NfcTagScanner, InjectedTagScanner)` | `NfcTagScanner` |
| `scan.state` caption | composed | not composed |
| Ktor logging | INFO, redacted | off |
| signing | debug keystore | keystore from `ANDROID_KEYSTORE_B64` and friends |
| `verifyReleaseManifest` | — | fails `assembleRelease` if the merged manifest contains `com.taldro.app.debug.SCAN` or `taldro-debug` |

Both builds install side by side. Debug is what Maestro drives.

### 9.2 Injector

Two debug-only entry points, one implementation:

```kotlin
object DebugScanInjector {
    fun inject(context: Context, tag: String, source: String?, delayMs: Long?)   // → InjectedTagScanner.inject
}
```

1. `DebugScanReceiver`, exported, action `com.taldro.app.debug.SCAN`, string
   extra `tag` (required), optional string `source` (`nfc` | `qr`, default
   `nfc`), optional long `delay_ms` (default 0). `adb shell am broadcast -a
   com.taldro.app.debug.SCAN --es tag e2e-item-a -p com.taldro.app.debug`.
   This is the contract fixed by the delivery design.
2. `DebugScanLinkActivity`, `android:theme="@android:style/Theme.NoDisplay"`,
   `noHistory`, `excludeFromRecents`, `exported`, intent-filter for
   `taldro-debug://scan?tag=<urlencoded>&source=…&delay_ms=…`; it calls the
   injector and finishes without touching the visible screen. Maestro has no
   shell step, so `openLink` is the only way a flow can inject mid-flow.

The injected tag enters `InjectedTagScanner.tags` and from there the same
`CompositeTagScanner`, pipeline, hygiene, routing and dedupe as a physical
tap; `source` only sets `ScannedTag.source`, so `qr` payloads go verbatim and
`nfc` values are lower-cased. `delay_ms` delays the emission, which is how a
flow asserts the skeleton at 150 ms. The composite reports `Armed` on the
emulator even though `NfcAdapter.getDefaultAdapter()` is null there.

### 9.3 Launch extras and test hooks

- `base_url` (string, an origin): written into `BaseUrl` before the first
  composition; if it differs from the stored session's base URL the session
  is wiped.
- `force_no_index` (`"true"`): `TagIndex` reports `Disabled` and `lookup`
  returns null even for an entry write-through added since (5.5); every scan
  takes the network path. The runner runs the two index-sensitive flows twice.
- `testTagsAsResourceId = true`, from task 1, set in `androidApp`'s
  `MainActivity`: `setContent { Box(Modifier.semantics { testTagsAsResourceId
  = true }) { TaldroApp(graph) } }`.
  `androidx.compose.ui.platform.testTagsAsResourceId` is an Android-only
  Compose API with no `commonMain` counterpart, so it lives in platform code
  and no `expect` seam is declared for it (section 7); `TaldroApp` in
  `commonMain` sets no root semantics. It is what turns every `testTag` into
  a resource id for Maestro's `id:` selector.
- `scan.state` renders `ScanState.name` verbatim (section 5.2);
  `resolve.variant` renders the state in English (3.2); `tape.row.status.<n>`
  renders the `RowStatus` class name; `*.error` nodes carry the API `code` in
  a sibling `*.errorCode` node so flows assert on codes, not copy.
- Every interactive element has a `testTag`. `TestTagAuditTest`
  (`androidTest`) launches `MainActivity` against `FakeTaldroServer` (the
  debug `AppGraph` accepts an engine override through a static hook), visits
  every route with fixture data, and walks `onRoot().fetchSemanticsNode()`;
  any node carrying `OnClick`, `SetText`, `SetProgress`, `ToggleableState`,
  `Role.Button`, `Role.Checkbox`, `Role.Switch` or `Role.Tab` without
  `TestTag`, and any duplicate `TestTag` on one screen, fails the test with the
  node's merged text. Hidden controls (viewer variants) are not composed and
  therefore not audited. `SmokeTest`, in its final form, launches against
  `FakeTaldroServer` through the same hook, signs in, asserts
  `scan.state == Idle`, broadcasts one tag, asserts `scan.state ==
  Resolved.Unknown` and then that `resolve.sheet` is visible; it grows in
  four steps (task 1: `Idle`; task 3: a cleared launch opens `SignIn`;
  task 7: sign-in and the state; task 8: the sheet), so no gate asserts a
  node before the task that composes it. Both run with
  `connectedDebugAndroidTest` as step 2 of the runner.

### 9.4 Maestro flows

Every flow is independent of every other. Each starts with
`runFlow: subflows/sign-in.yaml`, which does `launchApp` with
`clearState: true` and `arguments: { base_url: ${BASE_URL}, force_no_index:
${FORCE_NO_INDEX} }`, types `${E2E_EMAIL}` / `${E2E_PASSWORD}` into
`signin.email` / `signin.password`, taps `signin.submit`, taps
`inventories.row.${E2E_INVENTORY_ID}` (the user is a member of more than one
inventory, so `Inventories` is always shown after a cleared state), and
asserts `scan.root` and `scan.state` = `Idle`. Flows `01` and `02` are the
exceptions: they launch with `clearState: true` themselves and exercise the
sign-in and registration screens. Every flow declares `env: FORCE_NO_INDEX:
"false"` as its default; the second pass overrides it with `-e`. `appId:
com.taldro.app.debug`; selectors `id:` only; screenshots on every assertion
failure. The runner exports the variables in 9.5.

| Flow file | Screens | Drive | Asserts |
|---|---|---|---|
| `01-login.yaml` | SignIn → Inventories → Scan | `launchApp clearState`; `inputText` `signin.email`/`signin.password`, `tapOn signin.submit`; `inventories.row.${E2E_INVENTORY_ID}` | `inventories.root`; then `scan.root`, `scan.state` = `Idle`, `scan.inventoryChip` |
| `02-register-invite.yaml` | SignIn → Scan | `launchApp clearState`; `signin.registerToggle`, `signin.inviteCode` = `${E2E_INVITE_CODE_B}`, `signin.invitePreview` visible, `signin.email` = `${E2E_EMAIL_B}`, `signin.password`, `signin.displayName`, `signin.register` | `scan.root`, `scan.state` = `Idle` (user b has one inventory, so `Scan` opens directly, and the flow needs nothing beyond task 3's screens); user b is signed out by the runner's teardown, which deletes the account (9.5) |
| `03-create-inventory.yaml` | Scan → Inventories | sign-in; `scan.inventoryChip`, `inventories.create`, `inventories.createName`, `inventories.createConfirm` | new `inventories.row.*` selected; back to `scan.root`; then `scan.inventoryChip`, `inventories.row.${E2E_INVENTORY_ID}`, `scan.root` |
| `04-create-item-properties.yaml` | Scan → sheet → Item | sign-in; `openLink taldro-debug://scan?tag=${E2E_TAG_NEW}`; `resolve.variant` = `This tag is not used yet`; `resolve.createName`, `resolve.create`; `resolve.variant` = `In this inventory`; `resolve.open`; `item.propAdd`, `item.propKey.0`, `item.propValue.0`, `item.save` | `item.name` text; `item.prop.0` visible; back; `scan.state` = `Idle` |
| `05-photo.yaml` | Scan → sheet → Item → Photo | sign-in; `openLink …tag=${E2E_TAG_NEW}` (created by `04`); `resolve.open`; `item.addPhoto`; allow camera permission (`id:` of the system dialog's allow button, the one system control the flows touch); `photo.shutter`, `photo.confirm` | `item.image` visible; `photo.image` after tap |
| `06-link-unknown-tag.yaml` | Scan → sheet | sign-in; `openLink` a random tag; `resolve.variant` = `This tag is not used yet`; `resolve.createName`, `resolve.create`; `resolve.dismiss`; `openLink` same tag | `resolve.variant` = `In this inventory`; `resolve.name` |
| `07-open-known-tag.yaml` | Scan → sheet → Item | sign-in; `openLink …tag=${E2E_TAG_ITEM_C}`; `resolve.variant` = `In this inventory`; `resolve.open`; wait 2 s (outside the 1500 ms dedupe window); `openLink` the same tag again; back; scan it once more and tap `resolve.parent` | `item.root`; `item.crumb.${E2E_BOX_A_ID}`; after the second scan `item.flash` visible **first**, then `resolve.sheet` not visible; on the third, `resolve.tile.${E2E_ITEM_C_ID}` (index pass only), `resolve.parent` naming box A, and `browse.root` after the tap; run twice — index on exercises the silent provisional row of 5.9, `force_no_index` the confirmation row |
| `08-rapid-add.yaml` | Scan → sheet → Stow | sign-in; `openLink …tag=${E2E_TAG_BOX_A}`; `resolve.stowInto`; `openLink` `${E2E_TAG_ITEM_A}`, `${E2E_TAG_ITEM_IN_B}`, a random tag, `${E2E_TAG_BOX_A}` (self), `${E2E_TAG_TRASHED_STOW}`, `${E2E_TAG_OTHER}`, each at least 2 s apart so no scan falls inside the dedupe window; then `stow.done`, `openLink …tag=${E2E_TAG_BOX_B}`, `resolve.stowInto`, `openLink …tag=${E2E_TAG_BOX_A}` (cycle) | first session: `stow.count` = `4`; `tape.row.status.0…5` = `Refused`, `Done`, `Refused`, `Done`, `Done`, `Done`; `tape.row.undo.1` → count `3`; no `tape.row.retry.*`; second session: `tape.row.status.0` = `Refused`, `stow.count` = `0`; run twice |
| `09-qr-virtual-scene.yaml` | Scan → Camera → sheet | sign-in; `scan.camera`; the virtual scene shows `qr/${RUN_ID}.png` | `resolve.variant` = `In this inventory` within 10 s; `resolve.name` |
| `10-move-item.yaml` | Scan → sheet → Item → Browse picker | sign-in; `openLink …tag=${E2E_TAG_ITEM_D}`; `resolve.open`; `item.move`; `browse.row.${E2E_BOX_A_ID}`; `browse.pickHere` | `item.crumb.${E2E_BOX_A_ID}` (rendered by `Item`'s re-fetch on return, 4.5); `scan.tapeStrip` text contains `1` after back |
| `11a-restore.yaml` | Scan → Browse trash → sheet | sign-in; `scan.browse`, `browse.tabTrash`, `browse.restore.${E2E_TRASHED_BROWSE_ID}`; back; then `openLink …tag=${E2E_TAG_TRASHED}`, `resolve.variant` = `In the trash`, `resolve.restore`; then `openLink …tag=${E2E_TAG_TRASHED_NEW}`, `resolve.createName`, `resolve.create`, and the same tag again | `browse.restore.${E2E_TRASHED_BROWSE_ID}` gone; `resolve.variant` = `In this inventory`; after the create and after the re-scan, `resolve.name` = the new item's name (redesign spec 10.5); needs Browse and the sheet only (task 10's gate) |
| `11b-trash-item.yaml` | Scan → sheet → Item → Browse trash | sign-in; `openLink …tag=${E2E_TAG_ITEM_C}`; `resolve.open`; `item.trash`; `item.restore`; back; `scan.browse`, `browse.tabTrash` | `item.trashedBanner` visible after trash and gone after restore; no `browse.restore.${E2E_ITEM_C_ID}` in the trash tab (task 11's gate) |
| `12-logout.yaml` | Scan → Settings → SignIn | sign-in; `scan.settings`, `settings.signOut` | `signin.root` |
| `15-item-number.yaml` | Home → Item → sheet | sign-in; `browse.create`, `browse.createName`, an EMPTY `browse.createNumber`, `browse.createConfirm`; then on the pushed `Item`: `item.number`, `item.numberField` = a custom number, `item.save`; back; `openLink taldro-debug://scan?tag=<that number>` | `item.number` after the create (the inventory's counter numbered it and `toItem()` kept it); `item.save` gone after the edit; `resolve.variant` = `In this inventory`, `resolve.name` and `resolve.number` for the custom number — a number resolves exactly as a tag does (API section 9) |
| `13-create-and-tag.yaml` | Scan → Browse → Item → sheet | sign-in; `scan.browse`; `browse.create`, `browse.createName` = `e2e untagged ${RUN_ID}`, `browse.createConfirm`; then on the pushed `Item`: `item.tagField` = `e2e-typed-${RUN_ID}`, `item.save`; back; `openLink taldro-debug://scan?tag=e2e-typed-${RUN_ID}` | `item.root` and `item.name` after the create (the app pushes it, so the flow never needs the server-assigned id); `item.tag.0` after the save; `resolve.variant` = `In this inventory` and `resolve.name` for the typed tag (task 11's gate) |

The delivery design's eleven flows are thirteen files: login / register and
trash / restore are each split in two so that every file needs only the
screens of the task that delivers it (section 13), and a task's gate never
waits on a later task. A fourteenth, `13-create-and-tag.yaml`, corresponds to
no delivery-design flow: it covers the two things a scan cannot start —
creating an item with no tag (4.7) and giving one a tag by typing it (4.5) —
in one file, because the create pushes straight onto `Item`. Flows `07` and `08` run a second time with
`FORCE_NO_INDEX=true` against a freshly seeded inventory so the provisional
path and the pure network path are both exercised on every run and neither
pass depends on the other's leftovers. `09` is the only flow that touches the
real camera pipeline; the
physical NFC path stays untested until a phone exists and every report says
so. Attach-to-existing (`Browse` in `AttachTarget` mode) and `Members` are
covered by `commonTest` view-model tests, not by a flow, in v1.

### 9.5 Runner script contract

`app/e2e/run.sh`, invoked by `mise run app:e2e`, reads `TALDRO_E2E_BASE_URL`
(an origin) and `TALDRO_E2E_SEED_TOKEN` from the environment (the seed
owner's token from Bitwarden via `.env`) and `RUN_ID` (default: UTC
timestamp). `run.sh --flows 04,07` runs a subset of pass 1 (used by the
per-task gates of section 13); `--skip-build` reuses the installed APK.

1. Boot the AVD `taldro-e2e` headless (`-no-window -no-audio -no-boot-anim
   -gpu swiftshader_indirect -camera-back virtualscene`) if not running; wait
   for `sys.boot_completed`.
2. `./gradlew :androidApp:installDebug :androidApp:connectedDebugAndroidTest
   -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true` (smoke and
   testTag audit). Without that property AGP uninstalls both the test APK and
   the app when the instrumented run ends, and the first `launchApp` of
   step 4 fails.
3. `seed.sh pass1`: through the API with the seed token, delete inventories
   named `e2e-*` older than one day (`GET /inventories`,
   `DELETE /inventories/{inv}`); create inventory `e2e-<RUN_ID>` and
   `e2e-<RUN_ID>-other`; create two editor invites on the first
   (`E2E_INVITE_CODE`, `E2E_INVITE_CODE_B`) and one on the second; register
   user `e2e-<RUN_ID>-a@taldro.test` with the first invite, accept the second
   inventory's invite as that user (`POST /invites/{code}/accept`), keep the
   user's token; seed the fixtures below through that token; render
   `qr/<RUN_ID>.png` with `qrencode`; write the exports to
   `out/<RUN_ID>/env.pass1`.
4. Source the exports; run `maestro test app/e2e/flows`.
5. `seed.sh pass2`: create `e2e-<RUN_ID>-p2` with an editor invite, accept it
   as the throwaway user, seed the same fixtures there (tags may repeat:
   uniqueness is per inventory), export `E2E_INVENTORY_ID` and the fixture
   ids for that inventory, and `E2E_TAG_OTHER` again (flow 08 scans it in
   both passes, and the throwaway user is still a member of
   `e2e-<RUN_ID>-other`); run
   `maestro test -e FORCE_NO_INDEX=true app/e2e/flows/07-*.yaml
   app/e2e/flows/08-*.yaml`.
6. Collect Maestro screenshots, the flow report and `adb logcat -d` into
   `app/e2e/out/<RUN_ID>/`.
7. Unless a flow failed: as the throwaway user, `DELETE /inventories/{inv}` for
   every inventory where `role == owner` (the one `03` created), then
   `DELETE /me` with the password; log in as `e2e-<RUN_ID>-b@taldro.test`
   with the password `02` used (`POST /auth/login`) and `DELETE /me` with it,
   if `02` ran; as the seed owner, delete every `e2e-<RUN_ID>*` inventory. On
   failure everything is left in place and named in the report.

Seed fixtures (created in `e2e-<RUN_ID>` by pass 1 and again in
`e2e-<RUN_ID>-p2` by pass 2, unless noted) and the variables exported:

| Fixture | Tag | Variable(s) | Used by |
|---|---|---|---|
| box "e2e box A" (root) | `e2e-box-a` | `E2E_TAG_BOX_A`, `E2E_BOX_A_ID` | 07, 08, 10 |
| box "e2e box B" inside A | `e2e-box-b` | `E2E_TAG_BOX_B`, `E2E_BOX_B_ID` | 08 (cycle) |
| item "e2e in B" inside B | `e2e-item-in-b` | `E2E_TAG_ITEM_IN_B`, `E2E_ITEM_IN_B_ID` | 08 |
| item "e2e item A" (root) | `e2e-item-a` | `E2E_TAG_ITEM_A`, `E2E_ITEM_A_ID` | 08 |
| item "e2e item C" inside A | `e2e-item-c` | `E2E_TAG_ITEM_C`, `E2E_ITEM_C_ID` | 07 (crumb), 11b |
| item "e2e item D" (root) | `e2e-item-d` | `E2E_TAG_ITEM_D`, `E2E_ITEM_D_ID` | 10 |
| item "e2e trashed for stow", then `DELETE` | `e2e-item-trashed-stow` | `E2E_TAG_TRASHED_STOW` | 08 |
| item "e2e trashed", then `DELETE` | `e2e-item-trashed` | `E2E_TAG_TRASHED`, `E2E_TRASHED_ID` | 11a (sheet restore) |
| item "e2e trashed for browse", then `DELETE` | `e2e-item-trashed-browse` | `E2E_TAG_TRASHED_BROWSE`, `E2E_TRASHED_BROWSE_ID` | 11a (trash tab restore) |
| item "e2e other" in `e2e-<RUN_ID>-other` (created by pass 1 only; `E2E_TAG_OTHER` is exported by both passes) | `e2e-item-other` | `E2E_TAG_OTHER`, `E2E_OTHER_INVENTORY_ID` | 08 (foreign) |
| item "e2e qr" | `TALDRO/e2e?run=<RUN_ID>` | `E2E_TAG_QR`; file `qr/<RUN_ID>.png` | 09 |
| unused tag value | `e2e-new-<RUN_ID>` | `E2E_TAG_NEW` | 04, 05 |
| — | — | `BASE_URL`, `RUN_ID`, `E2E_EMAIL`, `E2E_PASSWORD`, `E2E_EMAIL_B`, `E2E_INVITE_CODE`, `E2E_INVITE_CODE_B`, `E2E_INVENTORY_ID`, `E2E_INVENTORY_NAME` | sign-in subflow, 01, 02, 03 |

Flow order within pass 1 is by file name, but no flow relies on it: `04`
creates the item `05` opens, and `08`, `10` and `11` each mutate different
fixtures. Which mechanism sets the virtual scene poster is the delivery
design's verification item; the fallback is v4l2loopback fed by ffmpeg with
`-camera-back webcam0`. `run.sh` isolates that behind `set_scene_image` in
`lib.sh`.

## 10. Theming and accessibility

Material 3, **dynamic colour off**. Colour carries scan state, and Monet would
recolour those signals differently per wallpaper, which breaks shelf-side
muscle memory and screenshot review. One fixed scheme, light and dark,
following `isSystemInDarkTheme()`; the schemes are generated once from the
seed with the Material Theme Builder and committed as `Color.kt`.

| Role | Seed | Used for |
|---|---|---|
| brand primary | `#8A5A44` terracotta | chrome, primary buttons, SignIn |
| state live | `#2E7D32` | `Scan` backdrop and sheet accent on `Here`; `Done` rows |
| state trashed | `#B26A00` | `TrashedHere`; trash tab; trashed banner |
| state unknown / elsewhere | `#1565C0` | `Unknown`, `Elsewhere`, `Several`; `Linking` banner; queued chip |
| state refused / error | M3 `error` | `Refused` and `Failed` rows, conflicts, network failure |

The brand avoids green, blue and amber so the state colours never read as
chrome. The four state colours and their containers are an `ExtendedColors`
`CompositionLocal` defined for light and dark alongside the M3 `ColorScheme`.

Type: M3 scale, one step up (section 3.3); tags and request ids in
`FontFamily.Monospace` at `bodySmall`. Motion: one shared-element transition
(sheet thumbnail into the `Item` header); everything else a 150 ms fade; no
skeleton shimmer before 150 ms; all motion disabled when the system's
animation scale is 0.

Accessibility:

- Every icon-only control has a `contentDescription`; every haptic has a
  visible twin; state is never carried by colour alone — rows and sheet
  variants carry a leading icon (check, dash, exclamation, question, trash)
  and text.
- `scan.status` and the Tape are `LiveRegionMode.Polite`, so TalkBack reads
  "Resolved: Drill, in Garage" and "Added: Drill" without focus changes.
- 56 dp / 48 dp targets, 12 dp spacing, no gesture-only actions:
  `HoldToConfirm` also accepts a double-tap when TalkBack is on
  (`LocalAccessibilityManager` reports touch exploration), the sheet's handle
  carries an expand / collapse accessibility action beside its drag (3.3),
  and swipe-to-undo does not exist — Undo is a button.
- Text scales with the system font size to 200 % without clipping: the sheet
  and `ThumbBar` scroll internally rather than overflow.
- Minimum contrast 4.5:1 for text on every state container, checked once with
  the theme builder output.

## 11. Error handling and edge cases

### 11.1 Rapid-add batch semantics

- Scans are serialised: one `Channel(16)`, one coroutine, scan order preserved.
  A scan arriving while the channel is full fails its row as
  `Failed(Overflow, retryable = true)` with **Retry** and plays `REFUSED`;
  outside Stow, where no row exists, it is dropped with `REFUSED` and the
  status line "Too fast — scan that one again" (5.6). Retry, Undo and the
  sheet's actions are taps, not bursts: they mark their row and then wait for
  a channel slot, so a tap is never dropped.
- Same tag within 1500 ms: dropped in `submit`, `NEUTRAL`, no row. Same item
  already in the box: `Refused(AlreadyThere)` row, `NEUTRAL`, no call.
- Every scan the pipeline accepts becomes a `Pending` row the moment it is
  accepted, before it is even dequeued: `submit` runs hygiene and dedupe first
  and begins the row only for a scan that passes both and is not waiting
  behind a dirty field (5.6). A duplicate or a malformed code plays its
  haptic and creates nothing; a queued scan gets its row when `FieldSettled`
  releases it into `Stowing`, and none when the `Done` behind a Tape row's
  **Open** releases it instead, because that release lands on the `Idle` the
  same transition leaves (5.9); a queued scan replaced by a newer one
  never had a row. A failed
  call becomes a `Failed(retryable)` row with Retry; a refusal becomes a
  `Refused` row with the reason; a scan the channel refuses becomes a
  `Failed(Overflow)` row with Retry. Nothing that has a row is ever silently
  dropped, and no `Pending` row exists without an event behind it.
- The running count is the number of rows in `Done` or `Undoing` in the
  current Stow session; it never moves before the server has answered — a
  finished forward call moves it up, a finished undo (`Undone` or
  `UndoFailed`) moves it down.
- Undo is per row, any row, for the whole session, in any order; undoing a
  `Created` row trashes the item (recoverable from Browse › Trash), it does not
  purge.
- Undo can fail like any other call and follows the table of 5.6: the row
  becomes `UndoFailed` with the number of effects already reversed, keeps
  **Retry undo** when the failure is retryable (it resumes at the inverse
  that failed) and **Open** always, and is never shown as `Done` or `Undone`
  while the server state is unknown. A 404 on the item ends the undo as
  `Undone`, since there is nothing left to reverse.
- Retry re-resolves the row's tag and hands the fresh resolution to a
  controller rebuilt from the row's `JobRef`; a row never replays a stored
  resolution.
- Unknown tags are created as "Untitled" inside the box so the loop is never
  interrupted by a keyboard; the row's rename field is optional and the item
  stays findable through the tag.
- Trashed items are restored and then moved in one row with two effects;
  restore may re-parent (API section 9), so the `Moved.fromParentId` recorded
  is the `parent_id` the restore response returned, never the pre-trash one.
- Foreign matches are refused with a banner naming the inventory and a Switch
  action (`HoldToConfirm` when the Tape has undoable rows, because switching
  clears it); the switch itself is a `SessionCommand` that `Session` runs
  after the pipeline is `Idle` (6.2). The API cannot move an item between
  inventories and the app does not pretend to.
- Leaving Stow — by **Done**, back, or opening a row's item (4.3) — does not
  cancel an in-flight row or the rows a burst already created: the pipeline
  finishes them against each row's `JobRef` and the Tape keeps them (5.6).
  Sign-out, inventory switch and the inventory-gone rule do cancel them
  through `pipeline.reset()`, and the Tape is cleared with them; there is no
  Retry after sign-out because there is no row.

### 11.2 The read-modify-write rule

Section 5.8. `ItemRepository.addTag` / `removeTag` / `setProperty` /
`removeProperty` / `setProperties` fetch first and send the union, difference
or merged map; no code path sends `tags` or `properties` from `ItemCache`,
`TagIndex` or a screen's copy, and `patch()` rejects a body carrying either.
`commonTest` asserts that `FakeTaldroServer` receives a `GET` for the item
immediately before every `PATCH` carrying `tags` or `properties`.

### 11.3 Stale index

- Every provisional sheet is confirmed against `GET /inventories/{inv}/lookup/{tag}`
  before any write; a disagreement corrects the sheet and the index entry.
- A per-inventory 404 on the tag removes the entry and falls back to
  `GET /lookup/{tag}`.
- Any 404 or 409 on a write requests a full, coalesced rebuild (6.4).
- A `Here` from the network path adds the entry; every `Item` in any response
  is applied write-through under the `updated_at` rule, tags removed from the
  item included.
- The index is rebuilt on inventory selection, on resume when older than
  5 minutes, and on write failures. A rebuild in progress does not block
  scanning: hits come from the old snapshot until the new one is swapped in,
  and writes applied meanwhile are replayed onto the new snapshot before the
  swap, so none is lost.
- Descendant guards from the index are advisory; `cycle` from the server is
  final and becomes a `Refused(Cycle)` row.
- The index holds at most 5000 entries; past the cap it is `Partial` and
  unindexed tags take the network path. Past 2000 a debug warning is logged.
  The design degrades to one extra round trip per scan, not to a wrong answer.

### 11.4 Sign-out on 401

`TaldroClient.onUnauthorized` routes every 401 `unauthorized` to
`Session.signOut(Expired)`, which is idempotent and runs under the session
mutex, in this order: `pipeline.reset()` (cancels the in-flight call and
drops buffered scans), `TokenStore.clear()`, `ItemCache.clear()`,
`ListCache.clear()`, `TagIndex.clear()`, `Tape.clear()`, Coil memory and disk
caches cleared, `TagScanner.disarm()`, the graph switches to `SignIn`, and the
line "Signed out — your token was revoked" is shown. A user-initiated sign-out
calls `POST /auth/logout` best effort first (a failure is ignored) and then
does the same. A call that finds `token()` null returns `Err(Unauthorized)`
without a request and without invoking the hook, so a request racing the
wipe cannot re-enter `signOut`. `invalid_credentials` never signs out.

### 11.5 Permissions, hardware, connectivity

| Situation | Detection | Behaviour |
|---|---|---|
| no NFC hardware | `ScannerState.Unavailable` | status line "This phone has no NFC — use the camera"; Camera becomes the 56 dp primary; nothing else changes |
| NFC off | `ScannerState.Disabled` | status line "NFC is off" with **Turn on** (`openNfcSystemSettings()`); re-checked on resume |
| gesture platform | `ScannerState.RequiresGesture` | **Tap to scan** primary control; Stow re-arms after each row; `Scan NFC tag` arms on tap |
| camera permission not yet asked | `CodeScannerState.PermissionRequired` | rationale panel with **Allow camera** → `requestPermission()` |
| camera permission denied permanently | `CodeScannerState.PermissionDenied` | panel with **Open settings** (`openAppSystemSettings()`); NFC keeps working |
| no camera | `CodeScannerState.NoCamera` | Camera button hidden; Photo capture hidden, gallery pick remains |
| no network on launch | `restore()` network failure | `Scan` opens with the stored session and a "No connection" banner; scans go to `Failed` with Retry; `Browse` serves the last children lists |
| slow lookup | 150 ms without an index hit | skeleton sheet; the status line says "Looking up…"; after 30 s `Timeout` → `Failed` |
| scan while a text field is dirty | `Queued` | chip "1 scan waiting"; resolved when the field is saved, cleared or discarded; a second scan replaces the queued one with `NEUTRAL`; the surface the scan interrupted is resumed, not lost, and stays on screen with its text — the Stow panel with its rename field, the sheet in any `Resolved.*` variant (with its typed name on `Unknown`), `Linking` on its `Item` (5.9) |
| scan on `Inventories`, `Settings`, `Members`, `Photo` | `ScanContext.host == Inert` | dropped with `NEUTRAL`; no sheet |
| scan of the item already open | `ItemRoute` on top with the same id | header flash (`item.flash`), `RESOLVED`, no sheet and no skeleton — decided from the index guess before anything opens (`Provisional(silent)`, 5.9), or from the confirmation when the index missed; the sheet opens only if the server says the tag now belongs to something else (`CORRECTED`) |
| scan of a different item over `Item` or `Browse` | `host == Item` / `Browse` | sheet opens over that screen; `Open` pops to `Scan` first (section 4) |
| active inventory deleted, left, or membership removed | 404 with `details.resource` naming the inventory | the inventory-gone rule (6.8): `Inventories` with a reason line, or the single remaining inventory |
| switch inventory from inside Stow | `SwitchInventory` from the foreign banner | leaves Stow, `HoldToConfirm` when undoable rows exist, then 5.9's `Switch` row: a `SessionCommand` that `Session` handles once the pipeline is `Idle` (6.2) |
| app backgrounded in Stow | `ON_PAUSE` | `disarm()`; the row in flight completes; on resume `arm()` and the rebuild rule apply |

### 11.6 Verification items

Assumptions the design rests on that task 2 confirms against staging and
`api/openapi.json`, each with its fallback:

| Assumption | Fallback if wrong |
|---|---|
| The generated multiplatform `ApiClient` can be built over an externally constructed `HttpClient` and its operation results expose the raw response (status, headers, body) on a non-2xx status | `net/Requests.kt`: one hand-written Ktor request per endpoint over the shared `http` and the generated models (the shape `raw {}` already has); the generated `*Api` classes go unused |
| The generated write model for `PATCH` has every field nullable with default `null` (one schema, or a separate patch schema) so `explicitNulls = false` omits unset fields | `patchBody` takes a `Map<String, JsonElement>` built by `ItemRepository` from named fields; still no hand-written DTO |
| QR payloads containing `/`, `?`, `#` and a space round-trip through `GET /api/v1/lookup/{tag}` as one percent-encoded path segment (`app/e2e/verify-lookup-encoding.sh`) | ask the API for `GET /lookup?tag=` before `api/openapi.json` is frozen |
| `POST .../items/{id}/restore` returns the restored `Item` | `restore` issues `GET .../items/{id}` afterwards |
| `POST /invites/{code}/accept` returns the joined inventory as `InventorySummary` (the register response's shape), so **Join** identifies it by `id` (4.2) | ask the API to return that body before `api/openapi.json` is frozen; the register response already carries the representation and the name in the preview is not unique |
| `GET .../items/{id}` succeeds on a trashed item. It does not: it serves live items only and answers 404 `not_found` naming the item, while both lookups and the trash listing return trashed items (6.6) | taken: the `Item` trashed variant is fed from the trash listing's `item` (4.5) |
| The 404 envelope's `details.resource` distinguishes the inventory from an item, member, invite, token and tag | 6.8 is triggered by a 404 on `GET /inventories/{inv}/items` (the rebuild) and on the leave call only |
| The emulator's virtual scene accepts a custom poster image | v4l2loopback with ffmpeg |

## 12. Testing strategy

### 12.1 commonTest

Runs on the JVM with `kotlinx-coroutines-test` and Turbine; no emulator.

- `FakeTaldroServer`: a Ktor `MockEngine` handler backed by an in-memory model
  of users, inventories, items, tags and trash that implements the API
  semantics the app depends on — per-inventory tag uniqueness with
  `tag_taken` and `details.item_id`, `cycle`, `not_trashed`, restore
  re-parenting, wholesale `tags` and `properties` replacement, 422 on a null
  for the five protected fields, cursor paging over live items only, both
  lookups (404 on the per-inventory miss, `matches: []` on the global miss,
  trashed items returned like live ones), 404 `not_found` naming the item on
  the single-item `GET` of a trashed item (6.6), 404 with `details.resource`
  for a non-member inventory, `updated_at` bumping on every write, the error
  envelope with `request_id`. It records every request so tests assert call
  order. It is the "fake client": the generated client runs unchanged over it,
  so the tests also exercise the generated (de)serialisation.
- `PatchBodyTest`: quantity-only encodes to one key; `PARENT_ID` and `IMAGE`
  nulls are explicit; nothing else is ever null.
- `ScanMachineTest`: every row of the transition table in 5.9, including the
  timers, `ScanContext` routing, `Queued` resuming `Stowing` and every
  `Resolved.*` variant (with `Create` releasing the scan in the same
  transition), `Queued × Done` releasing the waiting scan with no `JobRef`
  and ending the session in the same transition, the inputs `Queued`
  drops (`SwitchInventory`, `Rename`, `AutoDismissElapsed`, and `Back` and
  `Dismiss` taking the scan and the resume with them),
  `ContextChanged`
  ending `Stowing`, `Linking` and a `Queued` resume, `Switch` and `Pick(n)`
  returning to `Idle` with a `SwitchInventory` effect, `seq` mismatch
  ignored, `Provisional × Open`, the three `Provisional(silent)` rows (a
  re-scan of the open item never emits a sheet effect on the provisional step,
  opens one only on `corrected = true`, and stays silent on `Failed`), and
  the skeleton suppressed while `host == Item`; exhaustive over
  `ScanState × ScanInput` with a table of expected "ignored" pairs.
- `ScanResolverTest`: every row of 5.4, plus `corrected` flags and index
  side effects; `force_no_index` behaviour; the `Partial` miss path.
- `ScanPipelineTest`: ordering under a burst of 20 scans; dedupe and hygiene
  rejections in `submit` (no event and, in `Stowing`, no row for either); a
  full channel in `Stowing` (the 17th–20th scans of a burst end
  as `Failed(Overflow, retryable = true)` rows, no row is left `Pending`
  without an event, and Retry on one of them re-resolves the tag) and outside
  it (dropped, `REFUSED`); `retry`, `undo` and `perform` on a full channel
  wait and are never dropped; no two writes in flight (asserted from the fake
  server's request timeline); single-writer reductions (a reducer that fails
  on re-entrancy, UI inputs interleaved with resolver steps); `reset()`
  during an in-flight `PATCH` leaves no row and no request and forgets the
  dedupe memory; `Pending` rows appear on submit in `Stowing` for accepted
  scans only, a scan queued behind a dirty field gets its row on
  `FieldSettled`, a `FieldSettled` sent while a write is in flight is reduced
  behind it rather than against the `dirty` snapshot that write carries
  (section 4), and rows begun before `Done` still finish; `Switch` sends
  `SwitchInventory` on the command channel and leaves the state `Idle`
  without touching `Session`; haptic calls through `FakeHaptics`.
- `TapeTest`, `TapeUndoTest`: row lifecycle, sessions and per-session count
  (including `Undoing` counted and `UndoFailed` counted out), retry keeps
  the row and re-resolves, undo of each `RowEffect` and of multi-effect rows
  in reverse order, and every row of 5.6's undo-failure table: 404 → `Undone`
  with the remaining inverses skipped, 422 on `parent_id` and 409 `cycle` →
  `UndoFailed(retryable = false)`, a network failure on the second inverse of
  a restore-then-move row → `UndoFailed(undone = 1)` with the item live and
  out of the box, and **Retry undo** resuming at that inverse and reaching
  `Undone` without repeating the first.
- `ControllerMatrixTest`: every `Resolution` case × every `JobController`
  produces a defined `RowOutcome` with the expected calls; `StowControllerTest`
  and `LinkTagControllerTest` add the refusal and conflict rows of 5.7.
- `TagIndexTest`, `TagIndexPropertyTest`: paging and the 5000 cap,
  `isDescendant`, `updated_at` ordering, tag removal on apply, rebuild
  journal replay; a property test applies random create/move/trash/restore
  sequences to the index and to a naive rebuild from the fake server and
  asserts they agree, with applies interleaved into a running rebuild.
- `ItemCacheTest`, `ListCacheTest`: the write-recency bound (`apply` of an
  old id re-inserts it at the newest end; the oldest write is evicted past
  `capacity`), `updated_at` ordering, and a single-writer check: `get` is a
  pure read — 10 000 concurrent `get`s on `Dispatchers.Default` interleaved
  with `apply` / `invalidate` on a single-threaded dispatcher leave the map
  equal to a sequential replay, and a `ListCache.flow` collected on one thread
  while `invalidate` runs on another never throws or loses an entry.
- `ItemRepositoryTest`: the read-modify-write rule (GET immediately before
  every `PATCH` with `tags` or `properties`), `patch` refusing those fields,
  the explicit nulls for move-to-root and image removal, write-through, 6.4
  invalidation, 6.8 forwarding.
- `ErrorParserTest`: one recorded body per code of section 11 of the API
  design, plus unparsable bodies, timeouts and IO failures, and
  `details.resource`.
- `SessionTest`: restore paths (valid, 401, network), `mustPickInventory`
  (raised by a restore or a login that leaves nothing to select
  automatically and by 6.8 with several left, cleared by a selection and by
  sign-out), inventory selection order, sign-out idempotence and wiping
  order over a `SessionParts` of fakes
  (recorded call order equals 11.4's list; every null part is skipped without
  error), `onInventoryGone` in all three outcomes (still listed; gone with
  several left; gone with one left, which must complete under `runTest` — a
  re-entrant lock would hang it), `ActiveInventory.gone` values reaching
  `onInventoryGone`, the `SwitchInventory` handler (select, join the
  rebuild, resubmit; a null pipeline part skipped), and joining an unknown
  inventory: `selectInventory(summary)` for an id not in `inventories`
  selects it from the summary, adds it to `inventories` and persists the id
  while the fake server records no request. `TestGraph` builds the
  whole graph in the order
  of section 8 with plain constructors, which is itself the test that no cycle
  exists.
- `LastBaseUrlTest`: a refused origin is never remembered, an accepted one is;
  and end to end over `TestGraph`, an origin set before a sign-out is what
  `AppGraph.boot()` applies on the next process, with a cleared `TokenStore`
  holding no session (4.1, 6.2, 7.4).
- View-model tests over `TestGraph` for SignIn, Inventories (join selecting
  the `id` the accept response returns), Item (including `Linking`, attach,
  the refresh on every return to the top, the children page and its
  invalidation after a move, trash re-rendering as the trashed variant),
  Browse (row body opens and
  **Enter** drills, the crumb source, crumb pop, both pick modes with row
  selection, **Top level** and the no-selection default, scan-to-pick),
  Settings, Members.

### 12.2 Android unit and instrumented

- `androidUnitTest` (Robolectric): `TokenStore` round trip, clear (which
  leaves nothing of the record, 6.2) and the
  decrypt-failure path; `compressForUpload` size and orientation on fixture
  images.
- `androidTest` on the emulator: `SmokeTest` (launch, sign in against the
  fake, `scan.state == Idle`, broadcast a tag, `scan.state ==
  Resolved.Unknown`, sheet appears), `TestTagAuditTest` (9.3),
  `DebugInjectorTest` (broadcast and deep link both emit through
  `InjectedTagScanner` with the right `source` and delay).
- Gradle: `verifyReleaseManifest` in `check`; `app:client:check` in the
  pre-push hook and CI; `:androidApp:compileDebugAndroidTestKotlin` in the CI
  `app` job, which needs neither an emulator nor KVM, so a broken
  instrumented test fails on its PR rather than on the next emulator run.

### 12.3 Maestro

The fourteen flow files of 9.4 (the delivery design's eleven flows, with
login / register and trash / restore each in two files, plus
`13-create-and-tag.yaml`) and the
`force_no_index` pass, run by `run.sh`
against staging on the developer machine before an app PR merges, with the
screenshots attached to the PR. Not in CI (no KVM on the runners). Flows
assert on `scan.state`, `resolve.variant`, `tape.row.status.*`,
`*.errorCode` and ids, never on copy. Every flow is self-contained (cleared
state plus the sign-in subflow), so a task's gate can run its own flows alone
with `run.sh --flows`.

## 13. Task breakdown

Fourteen tasks, each one PR. Dependencies: 1 → 2 → 3 → 4; 5 needs 3 (it
fills `SessionParts.scanner` and uses the `AppGraph` and clock that task 3
defines); 6 needs 2 and 4; 7 needs 5 and 6; 8 needs 7; 9 needs 8; 10 needs 8;
11 needs 8 and 10; 12 needs 5 and 11; 13 needs 10 (its screens are reached
through `Scan`'s `ThumbBar` and it uses the composable signatures task 10
fixes); 14 needs everything. 5 can run beside 4, and 13 beside 11 and 12.
The e2e harness is built early so that every later gate is runnable: task 1
delivers the runner skeleton, task 2 the encoding check, task 3 the seeding
and the one flow its own screens can satisfy, task 4 the sign-in subflow;
each screen task adds its own flow files and its gate runs them with
`run.sh --flows`. Every gate below names only tests and flows whose screens
and hooks that task or an earlier one delivers. Likewise no task navigates to
a destination a later task declares: `NavHostController.navigate` throws for
a route the graph does not have, and every merge to `main` reaches staging,
so a control whose destination arrives later does nothing until the task
that declares the destination wires it.

1. **Gradle skeleton, app shell, runner skeleton.** `app/settings.gradle.kts`,
   `app/build.gradle.kts`, `app/gradle/libs.versions.toml` with every version
   of section 2, `shared/build.gradle.kts` declaring `androidTarget()`,
   `iosArm64()`, `iosSimulatorArm64()` and Compose, `androidApp/build.gradle.kts`
   with `applicationId com.taldro.app`, debug `applicationIdSuffix ".debug"`,
   minSdk 28, signing from the four `ANDROID_*` variables, and the
   `verifyReleaseManifest` task; `AndroidManifest.xml` (portrait, singleTask,
   NFC not required, CAMERA, INTERNET); `TaldroApplication`, `MainActivity`,
   `LaunchExtras.kt` in `main` (no-op) and `debug` (reads `base_url`,
   `force_no_index`); `MainActivity` wrapping `TaldroApp` in the root
   semantics node with `testTagsAsResourceId = true` (9.3); `TaldroApp`,
   `Theme.kt`, `Color.kt`, `ExtendedColors.kt`, `Type.kt`; a `ScanScreen`
   placeholder rendering `scan.root` and `scan.state` = `Idle`; ktlint and
   detekt config; `androidTest/SmokeTest.kt` in its first form (launch,
   `scan.state` = `Idle`); `app/e2e/run.sh` steps 1, 2 and 6 with `--flows`
   and `--skip-build`, `lib.sh` (`set_scene_image`, emulator helpers), the
   `app:e2e`, `app:build` and `app:test` mise tasks and the `.env.example`
   entries. Gated by: `assembleDebug` and `assembleRelease` green,
   `verifyReleaseManifest` passing on release and failing on a deliberately
   added debug receiver, `SmokeTest` launching the debug app and asserting
   `scan.state` through `run.sh` on the `taldro-e2e` AVD, the CI `app` job
   running.

2. **Generated client, `TaldroClient`, patch bodies, spike.** `api/generated/**`
   produced by the command in 6.1, mise tasks `app:client` and
   `app:client:check`, the check wired into `lefthook.yml` pre-push and the
   CI `app` job; `net/TaldroClient.kt` (`json`, `http`, `call`, `raw`,
   `onUnauthorized`), `PatchBody.kt`, `ApiResult.kt`, `TaldroError.kt`,
   `ErrorParser.kt`, `BaseUrl.kt`, `platform/HttpEngine.kt` with the OkHttp
   actual; `commonTest/fake/FakeTaldroServer.kt` in its first form (canned
   bodies per route). Runs every verification item of 11.6 that touches the
   document or staging: the generated `ApiClient` over an external
   `HttpClient` and non-2xx exposure (fallback `net/Requests.kt`), the PATCH
   schema's nullability, `app/e2e/verify-lookup-encoding.sh`, the restore
   response body, the accept response body (`InventorySummary`, 4.2), `GET`
   on a trashed item, and the `details.resource` value for an inventory; any finding that needs an API change is filed before
   the document is frozen and this spec is amended. Gated by:
   `ErrorParserTest` with one recorded body per code of API section 11,
   `PatchBodyTest`, `TaldroClientTest` covering bearer header, timeout,
   GET-only retry, `x-request-id` capture, the 401 hook and the no-token
   short-circuit, `app:client:check` clean, the spike's findings recorded in
   the PR.

3. **Token storage, session, SignIn, navigation host, seeding, first flow.**
   `auth/StoredSession.kt`, `TokenStore.kt`, `TokenStore.android.kt`
   (DataStore + Keystore envelope), `ActiveInventory.kt`, `SessionParts.kt`
   (every field null in this task), `SessionCommand.kt` and the unlimited
   command channel built first in `AppGraph`, `scan/ScannedTag.kt` and
   `ScanSource.kt` (which `SwitchInventory` carries), `Session.kt` with its
   final constructor (restore, signIn, signOut with `sessionMutex` and the
   locking rules of 6.2, the wiping order over `SessionParts`, skipping null
   parts, the command channel taken by constructor; `selectInventory`,
   `onInventoryGone`, `mustPickInventory` and the command handler arrive in
   task 4),
   `SignOutReason.kt`,
   `SessionNotice.kt`; `ui/nav/Routes.kt`, `Navigator.kt` (all three
   functions, section 4), `TaldroNavHost.kt`, the graph switch in
   `TaldroApp`; `vm/SignInViewModel.kt`, `screens/SignInScreen.kt` with
   login, register (empty code allowed), invite preview and the `base_url`
   prefill; `repo/AccountRepository.kt`; `app/e2e/seed.sh` (`pass1` and
   `pass2` provisioning, fixtures, exports, teardown), `run.sh` steps 3–5
   and 7, `flows/02-register-invite.yaml` — the one flow whose screens all
   exist after this task: user b has a single inventory, so registration
   lands on task 1's `Scan` placeholder without `Inventories`, the chip or
   `Settings`. Gated by: `TokenStoreTest` (Robolectric round trip, clear,
   decrypt failure), `SessionTest` (restore valid / 401 / offline, sign-out
   wiping and idempotence, null parts skipped), `SignInViewModelTest`
   (`invalid_credentials`, `email_taken`, `invite_expired`, unknown code,
   empty code, `validation_failed` per field), `run.sh --flows 02` green
   against staging with the seeded invite and teardown deleting user b and
   leaving nothing behind.

4. **Inventories, list cache, role gating, inventory-gone rule, sign-in
   subflow.** `cache/ListCache.kt` (dispatched mutations), `Cached.kt`,
   `Bounded.kt`, `repo/InventoryRepository.kt` (list, create, preview,
   accept returning `InventorySummary`, leave; a gone inventory reported
   through `ActiveInventory.reportGone`), `Session.selectInventory` (with
   `indexRebuild`), `Session.onInventoryGone` in its three phases (6.8),
   `Session.mustPickInventory`, which the `Main` graph follows to
   `Inventories` (6.2), and the `SwitchInventory` command handler (6.2;
   `SessionParts.listCache` filled in `AppGraph`, the pipeline, Tape and
   index steps skipped while those parts are null),
   `vm/InventoriesViewModel.kt`,
   `screens/InventoriesScreen.kt`
   with the reason line, the inventory chip on `Scan`, a `Role` helper that
   every mutating control reads (hidden for viewers),
   `flows/subflows/sign-in.yaml` (needs `inventories.row.*`, which is why it
   lands here and not in task 3), `01-login.yaml`,
   `03-create-inventory.yaml`, and the CI `app` job's
   `:androidApp:compileDebugAndroidTestKotlin` step (12.2), which keeps a
   broken instrumented test off `main` without an emulator.
   Gated by: `ListCacheTest` (TTL, stale
   emission, invalidate, write-recency bound, cross-thread safety),
   `InventoriesViewModelTest` (create, join selecting the returned `id`,
   switch, empty, reason line), `SessionTest` extended for `selectInventory`
   order, `onInventoryGone` (still a member; gone with several left; gone
   with one left, completing without a self-deadlock), `mustPickInventory`
   raised and cleared, `gone` values collected from `ActiveInventory` and the
   `SwitchInventory` handler with a null pipeline part,
   `run.sh --flows 01,03`.

5. **Scanner seams, NFC, injector, haptics.** `scan/TagScanner.kt`,
   `ScannerState.kt`, `CodeScanner.kt`, `CodeScannerState.kt`,
   `InjectedTagScanner.kt`, `CompositeTagScanner.kt`, `TagHygiene.kt`, the
   `nfc` / `uidHex` companion on task 3's `ScannedTag`; `platform/Haptics.kt`,
   `Haptics.android.kt`, `SystemSettings.kt` and actual, `KeepScreenOn.kt` and
   actual;
   `androidMain/scan/NfcTagScanner.kt`; the app-scoped arming in `TaldroApp`
   (`ON_RESUME` / `ON_PAUSE` on the `Main` graph); `androidApp/src/debug`
   with `DebugScanInjector.kt`, `DebugScanReceiver.kt`,
   `DebugScanLinkActivity.kt`, `DebugGraph.kt` and the debug manifest;
   `SessionParts.scanner` filled in `AppGraph`. Gated
   by: `TagHygieneTest`, `CompositeTagScannerTest` (state merge, `Armed`
   with only the injector), `DebugInjectorTest` (broadcast and deep link,
   `source`, `delay_ms`), an instrumented case that a broadcast while a
   non-`Scan` route is on top still reaches `InjectedTagScanner.tags`,
   `verifyReleaseManifest` still passing.

6. **Tag index, item cache, item repositories, resolver, image loader.**
   `index/TagIndex.kt`, `IndexEntry.kt`, `IndexState.kt`, `IndexJournal.kt`;
   `cache/ItemCache.kt` (pure `get`, write-recency eviction);
   `repo/ItemRepository.kt` (including the read-modify-write functions for
   tags and properties, `move` and `removeImage` through `patchBody` nulls,
   `children` with its `ListCache` key, and the `children:` / `trash`
   invalidation on every successful write), `LookupRepository.kt`,
   `TrashRepository.kt`; `scan/Resolution.kt`, `ResolveStep.kt`,
   `ScanResolver.kt` — all three over `ActiveInventory`, none over `Session`;
   `images/ImageLoaderFactory.kt`, `ImageRef.kt`, `ImageRefMapper.kt`;
   `AppGraph.stateDispatcher`; `SessionParts.itemCache`, `.index` and
   `.images` filled in `AppGraph`; `FakeTaldroServer` grown into the full
   in-memory model of 12.1. Gated by: `TagIndexTest` (paging, the 5000 cap
   and `Partial`, `isDescendant`, `updated_at` ordering, tag removal, journal
   replay, 2000-item warning, `lookup` null under `force_no_index` while
   `apply` keeps writing, 5.5), `TagIndexPropertyTest`, `ItemCacheTest`
   (write-recency bound, concurrent pure reads), `ItemRepositoryTest`
   (GET-before-PATCH for `tags` and `properties`, `patch` refusing them,
   explicit nulls, write-through, `children:` invalidation on move, create,
   trash and restore, 6.4 invalidation, `reportGone` on an inventory 404),
   `ScanResolverTest` (every row of 5.4, `corrected`, `force_no_index`,
   `Partial`), a `TaldroClientTest` case proving the Coil fetcher sends the
   bearer header and honours a 304.

7. **Scan machine, pipeline, Tape, Scan screen, sheet host.**
   `scan/ScanState.kt`, `ScanInput.kt`, `ScanEffect.kt`, `ScanMachine.kt`,
   `ScanEvent.kt`, `ScanContext.kt`, `ScanPipeline.kt` (single writer,
   `seq`, `reset`, hygiene and dedupe in `submit`, the command send side,
   the re-arm after each finished Stow row on gesture platforms);
   `tape/*` including `JobRef.kt`; `job/JobController.kt`, `JobKind.kt`,
   `RowOutcome.kt`, `RefusalReason.kt`, `ControllerFactory.kt`;
   `vm/ScanViewModel.kt` (app-scoped); the `ScanContext` provider (the host
   half of `AppGraph.scanContext`, every change fed as `ContextChanged`,
   section 4) and the `ResolveSheet` host slot in `TaldroApp`;
   `SessionParts.pipeline` and
   `.tape` filled in `AppGraph` (no change to `Session`);
   `screens/ScanScreen.kt` idle mode with status line, `scan.state`, chip,
   `ThumbBar` (**Camera**, **Browse**, **Settings**), `TapeStrip`, queued
   chip, banner; `components/ThumbBar.kt`, `StateBackdrop.kt`,
   `TapeStrip.kt`, `TapeRowView.kt` (Undo / Retry / Retry undo presence per
   4.3), `ErrorBanner.kt`, `ProgressHairline.kt`, `QueuedChip.kt`;
   `tape/TapeUndo.kt` with the inverse and undo-failure tables of 5.6.
   Gated by: `ScanMachineTest` (every row of 5.9, the timers, context
   routing, `Queued` resume, `seq` mismatch, the silent provisional rows),
   `ScanPipelineTest` (order under a burst, dedupe and hygiene rejections
   creating no event and no row, full channel → `Overflow` rows in Stow and
   drops outside it, taps waiting on a full channel, single write in flight,
   single-writer reductions, `reset` mid-`PATCH`, rows on submit for
   accepted scans only, haptics), `TapeTest`, `TapeUndoTest` (sessions,
   per-session count, retry re-resolves, every row of the undo-failure
   table, resume after **Retry undo**), `SessionTest` extended for the reset
   order with a real `SessionParts.pipeline`, `SmokeTest` extended to sign in
   against `FakeTaldroServer` through the engine hook, broadcast one tag and
   assert `scan.state` = `Resolved.Unknown` — the sheet node is task 8's, so
   this gate does not name it.

8. **ResolveSheet and one-shot controllers.** `screens/ResolveSheet.kt` in all
   six variants with the provisional rendering and the paused auto-dismiss,
   `components/QuantityStepper.kt` (clamped), `HoldToConfirm.kt`;
   `job/MoveController.kt`, `RestoreController.kt`, `CreateController.kt`,
   `QuantityController.kt`, `LinkTagController.kt` (used by Attach and,
   later, Item); the collector of the pipeline's navigation effects, so that
   **Open**, **Put in box…** and **Attach to an existing item…** close the
   sheet and open nothing until tasks 10 and 11 declare `BrowseRoute` and
   `ItemRoute`; the `Switch` and `Pick(n)` transitions sending
   `SessionCommand.SwitchInventory` (6.2); the sheet's drag-to-expand handle
   `resolve.handle` with its accessibility action (3.3) and its
   `BackHandler` (4.4), and with them the `org.jetbrains.compose.ui:ui-backhandler`
   catalog alias and `commonMain` dependency that the plan's first common
   `BackHandler` needs — tasks 9, 11 and 12 consume them and add none; the
   `Resolved.*` rows that keep the sheet up behind a queued scan — with the
   sheet, and not the screen under it, carrying the queued chip — and release
   it on **Create** (5.9);
   `flows/06-link-unknown-tag.yaml`. Gated by: `ControllerMatrixTest` (every
   `Resolution` × every controller), `LinkTagControllerTest`
   (read-modify-write, `TagTaken` local and server, elsewhere allowed),
   `ScanMachineTest` extended for the sheet actions including `Switch` and
   `Pick(n)` returning to `Idle`, `ScanPipelineTest` for the command send,
   `SmokeTest` extended to assert `resolve.sheet` after the broadcast,
   `run.sh --flows 06`.

9. **Stow.** `job/StowController.kt`, `screens/StowPanel.kt`, Stow mode in
   `ScanScreen` (header, per-session count, session rows, rename field,
   Done, refusal banner with `HoldToConfirm` Switch; kept up with the queued
   chip while a scan waits behind the rename field, with **Done** and
   **Switch** composed disabled until it settles, 5.9), the panel's
   `BackHandler` (Back is **Done**, or discards the rename field's unsaved
   text while a scan is queued, 4.3), the rename field's
   `dirty` written into `AppGraph.scanContext` (section 4),
   `Tape.beginSession` wiring, the `SwitchInventory` transition (a command,
   6.2), the Stow exit on `ContextChanged` and **Open** settling the field and
   sending `Done` first — which with a scan waiting releases that scan in the
   transition that ends the session, jobless, so it takes the sheet path
   (4.3, 5.9),
   `flows/08-rapid-add.yaml`. Gated by:
   `StowControllerTest` (all eleven rows of 5.7 including restore-then-move
   with the returned `parent_id`, quick-create, `tag_taken`), the matrix
   extended, `ScanPipelineTest` for retry and undo in Stow, for `Pending`
   rows on submit (none for a duplicate, a rejected code or a queued scan;
   one on `FieldSettled`), for rows finishing after `Done` and for the
   `Overflow` row under a 20-scan burst, `ScanMachineTest` for
   `SwitchInventory` leaving Stow and for `ContextChanged` ending it,
   `run.sh --flows 08` in both index modes (the runner's pass 2 with only
   `08`).

10. **Browse.** `vm/BrowseViewModel.kt`, `screens/BrowseScreen.kt` with
    Items and Trash tabs, search (capped at 50), row body → `pushItem`
    (wired by task 11, which declares `ItemRoute`) and **Enter** → one level
    down, the crumb from the level box's `path` and crumb pop, both pick
    modes with row selection, **Top level**, the no-selection default and
    scan-to-pick, restore, purge one, empty trash; **New item** — a name field
    in the `ThumbBar` posting `CreateItem(name, parent_id)` with no tags,
    hidden for viewers and in a pick mode, pushing the created `Item` on
    success; `components/ItemRow.kt`
    (two targets), `Breadcrumb.kt`; the sheet's **Put in box…** and **Attach
    to an existing item…** wired to the two pickers;
    `flows/11a-restore.yaml`, which needs only this screen and task 8's
    sheet. Gated by: `BrowseViewModelTest` (search debounce and escaping left
    to the server, levels and crumbs, open versus enter, trash refresh after
    restore and purge, descendant exclusion and selection in `MoveTarget`,
    `AttachTarget` performing with `Unknown(tag)`, `not_trashed` handling,
    scan-to-pick in both modes, a tagless create into the open level and at
    the top, a blank name, a failed create keeping the panel, a create while
    searching resetting the search so the same term searches again),
    `run.sh --flows 11a`. Its flow set does not grow: `ItemRoute` has no
    destination until task 11, so the create's end-to-end proof is flow `13`
    at task 11's gate.

11. **Item.** `vm/ItemViewModel.kt`, `screens/ItemScreen.kt` with inline
    edits, properties through `setProperty` / `removeProperty`, tags with
    remove, a **Tag** field typed or pasted through `TagHygiene` and
    `ItemRepository.addTag`, and **Scan NFC tag** / **Scan QR code** beside it
    (`Linking` state with banner and cancel; the QR button inert until task
    12), **Browse & add inside** opening this item's own level, the
    refresh on every return to the top (4.5), the
    children page from `ItemRepository.children` with rows through
    `Navigator.pushItem`, crumbs through `Navigator.openAncestor`, the
    hairline instead of a skeleton while a scan resolves over `Item`, Move
    via `BrowseRoute(pickMoveOf)`, Put things in this, Trash with
    `HoldToConfirm` re-rendering as the trashed variant, trashed and viewer
    variants, `item.gone`, `item.flash`; the sheet's **Open**, the Tape
    rows' **Open** and Browse's row bodies wired to `Item` in the step that
    declares `ItemRoute`;
    `flows/04-create-item-properties.yaml`, `07-open-known-tag.yaml`,
    `10-move-item.yaml`, `11b-trash-item.yaml`,
    `13-create-and-tag.yaml`. Gated by: `ItemViewModelTest`
    (one `PATCH` per save with only the changed field, the refresh on return
    re-fetching `path` after a move, tag remove through
    `removeTag`, property save through the read-modify-write functions with
    the GET asserted, `validation_failed` onto `item.fieldError.*`, 404 →
    gone, `Linking` outcome refresh, dirty-field `Queued`, `dirty` reported
    again on a return to the top and after a refused save (4.5), the children
    page refetching after a move, trash → trashed variant, a typed tag through
    the read-modify-write pair, a duplicate and a hygiene failure making no
    call, a 409 `tag_taken` on `item.fieldError.tags`, the dirty edge on the
    tag field, and **Scan NFC tag** settling a typed draft so the read is not
    queued), a `NavigatorTest`
    over a `TestNavHostController` (crumb → child → crumb → child never
    grows the stack; a crumb not on the stack replaces the `Item` run; the
    `Item` entries are always a descending path), `ScanMachineTest` for
    `Linking`, the same-item flash and the silent provisional,
    `run.sh --flows 04,07,10,11b,13` and pass 2 with `07`.

12. **Camera and photo.** `androidMain/scan/MlKitCodeScanner.kt`,
    `CameraPreview.android.kt`, `screens/CameraPanel.kt` (permission states,
    torch), `platform/ImageSource.kt` and actual, `ImageCompress.android.kt`,
    `vm/PhotoViewModel.kt`, `screens/PhotoScreen.kt` capture and view,
    `ItemRepository.setImage` / `removeImage` wired to the screen, the 413
    retry (one retry at 1536 px behind "Photo is too big — retrying smaller",
    and the terminal "That photo is too large, even shrunk" when that retry is
    refused too, 6.7), the camera's `BackHandler` (Camera → Idle, 4.3) over the artifact
    task 8 added, and `item.tagCamera` wired — `CameraPanel` composed over
    `ItemScreen` to fill the tag field from a QR payload;
    `flows/05-photo.yaml`, `09-qr-virtual-scene.yaml` and the
    `qr/<RUN_ID>.png` rendering in `seed.sh`. Gated by: `ImageCompressTest`
    (Robolectric: 2048 px edge, orientation, size under 2 MB),
    `PhotoViewModelTest` (413 retried once, a second 413 terminal with the
    capture kept, 415 message, `image: null` sent as
    an explicit null), `run.sh --flows 05,09`.

13. **Settings and Members.** `vm/SettingsViewModel.kt`, `MembersViewModel.kt`,
    `screens/SettingsScreen.kt` (current-token revoke as sign-out, token
    list refetch after a password change), `MembersScreen.kt`,
    `InventoryRepository` members and invites functions plus `rename` and
    `delete` (both owner-only), `AccountRepository`
    display name, password, tokens and `deleteAccount`, leave with
    `last_owner` and the
    inventory-gone rule, which the inventory delete goes through too;
    `platform/LastBaseUrl.kt` with both actuals, the
    `onSet` hook on `BaseUrl` that writes it and the `AppGraph.boot()` arm
    that reads it back — 4.1's last-used-origin prefill (7.4), which belongs
    here because this is where the server URL and sign-out meet. Gated by:
    `LastBaseUrlTest`, `SettingsViewModelTest` (password change
    field errors and list refetch, token revoke, current-token revoke signs
    out, leave refused by `last_owner` with the inventory ids, leave
    succeeding into `onInventoryGone`, sign-out best effort, renaming the
    inventory sending only `{"name"}` and refreshing the summary, deleting the
    inventory going through `onInventoryGone`, deleting the account sending the
    typed password, rendering a wrong one on the password field and a
    `last_owner` as the inventories that would be orphaned, then wiping the
    session; the two inventory writes refused outright for a non-owner),
    `MembersViewModelTest` (role change, remove, invite create with expiry
    and cap, revoke, editor sees no admin controls); this task delivers
    `flows/12-logout.yaml`, which needs `scan.settings` (task 7) and
    `settings.signOut` (here), and is gated by `run.sh --flows 12`.

14. **End-to-end suite completion and audit.**
    `androidTest/TestTagAuditTest.kt` over every route, the full pass 1 and
    pass 2 wiring in `run.sh` (both flows of pass 2 together against
    `e2e-<RUN_ID>-p2`), the `out/<RUN_ID>/` collection and report, the
    teardown of user b, the PR convention of attaching
    `app/e2e/out/<RUN_ID>/` screenshots, and a README in `app/e2e/`. Gated
    by: the audit passing on every route, `mise run app:e2e` green on
    staging twice in a row from a clean emulator, teardown leaving no
    `e2e-*` inventories behind on success and all of them on a forced
    failure.

## 14. Decisions log

| Decision | Chosen | Rejected |
|---|---|---|
| Product shape | scan-first: an armed surface with a resolve sheet (design `scan-first`, 126 judge points) | workflow-first's five-job home screen (123): a mode tap before every scan and a wrong-mode scan mutates data; browse-first's tree browser (106): no armed surface, a back stack that grows per scan, features the API cannot serve |
| Plumbing | workflow-first's one resolver, serial channel, Tape with per-row retry and session-wide undo, thin `JobController`s | scan-first's four-in-flight optimistic `PATCH` pipeline with last-only undo |
| Where writes may start | only on a confirmed resolution | scan-first's writes on the provisional guess |
| Scanner arming | app-scoped (`Main` graph resumed), scans routed by `ScanContext`; sheet hosted above the `NavHost` | armed only on `ScanScreen` (made `Linking`, `Queued` and the double-read rule unreachable) |
| Scan state writers | one: every reduction on `stateDispatcher`, `seq` per scan | synchronous reduction from the UI thread beside the drain coroutine |
| Partial `PATCH` | `explicitNulls = false` plus `patchBody()` adding `parent_id` / `image` nulls explicitly | `explicitNulls = true` (every partial update a 422); a hand-written patch DTO |
| Resolution shape | `Here(item, elsewhere)` / `TrashedHere` / `Elsewhere` / `Several` / `Unknown` / `Failed` | scan-first's overlapping `ResolvedItem` / `ResolvedForeign` / `Ambiguous` |
| Lookup calls | index hit confirmed by `GET /inventories/{inv}/lookup/{tag}`, miss by `GET /lookup/{tag}` | cross-inventory lookup for everything (two extra matches parsed per scan); per-inventory only (no Elsewhere) |
| Local index | tag → entry map from one paged flat listing, capped at 5000, an accelerator never a truth; rebuilt on selection, resume and write failure | browse-first's adjacency-map snapshot with dual `TreeSource`; no index (workflow-first); a 60 s periodic full refetch |
| Index consistency | `updated_at` last-writer-wins; rebuild replays a journal before swapping | blind write-through; per-page refresh by cursor range (windows shift on a live-only listing) |
| Cache bounds | `ItemCache` capped at 256 and evicted by write recency, fed by single-item responses; listings feed the index and `ListCache` only; Tape rows are projections | unbounded write-through of every listing; `Item` bodies retained per Tape row |
| Cache recency | write-recency eviction; `get` is a pure snapshot read, so the single-writer rule of 5.1 holds for every cache | a read-recency LRU (`get` mutating the map from the main thread beside `apply` on `stateDispatcher`) |
| Graph wiring | `ActiveInventory` as the read side of the session plus a `gone` event flow; `Session` built last over `SessionParts` with nullable, per-task-filled fields | `Session` passed into the index, resolver and repositories (a constructor cycle); a DI framework's lazy proxies; `lateinit` |
| Full channel in Stow | the row is failed as `Overflow` with Retry; user taps `send` and wait instead of dropping | dropping the scan and leaving its `Pending` row; a second unbounded channel for taps |
| Undo failure | `Undoing` / `UndoFailed(undone)` statuses, a per-answer table, **Retry undo** resuming at the failed inverse | marking the row `Undone` regardless; silently replaying all inverses; a fallback move to the root on a 422 |
| Tape rows | begun only when `submit` accepts the scan (after hygiene and dedupe, not dirty) or when `FieldSettled` releases a queued one; a row-carrying event runs against its `JobRef` whatever the state | a row on every submit (orphans on dedupe, hygiene and `Queued`) |
| Inventory switch from a scan | `SessionCommand.SwitchInventory` on an unlimited channel; the pipeline goes `Idle`, `Session` switches on its own scope, joins the rebuild and resubmits the tag | `Session.selectInventory` as a pipeline effect (`reset()` cancels the coroutine performing it) |
| Job lifetime | `Stowing` and `Linking` end on `ContextChanged` when their panel leaves the top; **Open** in Stow settles the field and sends `Done` first, and a `Done` that finds a scan waiting releases it, without a job, in the transition that ends the session | `Stowing` surviving navigation (a later scan re-parents with no Stow UI visible); a `Done` dropped in `Queued` (the released scan is then stowed from a screen the user has left) |
| Reporting unsaved input | whatever holds it writes `ScanContext.dirty` into `AppGraph.scanContext` itself and sends `FieldSettled` once it is clear, on the pipeline's event channel so the release is ordered with the scan it releases; the provider writes `dirty = false` for every new top entry but `Item`, whose retained editor survives being covered and re-reports the flag itself (4.5); the surface a queued scan interrupted stays up and is the one that draws the chip — the Stow panel for `Queued(resume = Stowing)`, the sheet for any `Queued(resume = Resolved.*)` | a flag folded into the context by a composable on its next run (a frame after `FieldSettled`, so the released scan queues again); `FieldSettled` reduced out of turn (released against a `dirty` snapshot the field has already settled); a Stow panel shown for `Stowing` only (the field goes while the scan waits behind it); a sheet closed by the queued scan (the typed name goes with it) |
| `JobRef` | each variant carries its controller's constructor arguments (`Stow(box)`, `Quantity(id, from, to)`) | ids only (`Stow(boxId)`, `Quantity(id, to)`: two controllers unbuildable for Retry) |
| `testTagsAsResourceId` | set in `androidApp`'s `MainActivity` around `TaldroApp`; no seam | on the root node in `commonMain` (an Android-only API; does not compile) |
| Sheet host | an in-tree scrim plus a bottom-aligned surface above the `NavHost`; the scrim is a control and carries `resolve.scrim` | `ModalBottomSheet` (a window of its own: no `resource-id` for any `resolve.*` tag); an untagged scrim (fails the audit) or one with its semantics cleared (hides a real control from it) |
| Back | one `BackHandler` per surface that owns text or a mode — the sheet host, the Stow panel, the camera, `Item` while dirty or `Linking` (4.5) — from `org.jetbrains.compose.ui:ui-backhandler` in `commonMain`; with a scan queued behind that surface's own text it discards the text instead of leaving, and `Idle` adds none so Back still leaves the app | leaving 4.3 and 4.4 unimplemented; an Android-only handler in `androidApp` (the sheet and the panel live in `commonMain`); sending `ScanInput.Back` while `Queued` (the machine drops the scan and the Stow session both) |
| `Item` after a picker | re-fetch on every `ON_RESUME` of the entry | passing a result back from the picker; trusting the `PATCH` response (no `path`) |
| Join | accept returns `InventorySummary`; `selectInventory(summary)` from it, identified by `id` | matching the preview's non-unique name; diffing `GET /inventories` |
| Picking an inventory | `Session.mustPickInventory`, a state the `Main` graph follows to `Inventories`; a single inventory is selected without asking | an event emitted during `restore()`, before the `Main` graph subscribes (lost) |
| Selecting an unlisted inventory | two `selectInventory` entry points: the summary variant inserts into `inventories` and selects with no network; the `id` variant runs `refreshInventories()` before taking the mutex and throws `InventoryGone` when the id is still absent | `selectInventory(id)` after an invalidate-only accept (no summary for `ActiveInventory.current`); fetching the summary under the mutex (forbidden by the locking rule) |
| Session locking | one non-reentrant mutex; no network and no nested public call under it; `onInventoryGone` wipes locked, selects unlocked | a reentrant lock; calling `selectInventory` under the lock (self-deadlock) |
| Wholesale fields | GET immediately before every `PATCH` with `tags` or `properties`; repositories refuse a cached item | PATCH from cache; the rule for `tags` only |
| Item navigation | `Navigator` with an explicit id comparison; sheet-opened items pop to `Scan` first; crumbs pop to the existing entry or replace the `Item` run, never push, so the stack is a descending path bounded by tree depth | `launchSingleTop` on `ItemRoute` (collapses every Item → Item navigation); crumbs pushing ancestors (unbounded crumb → child loops) |
| Browse rows | two targets per row — body opens the item, **Enter** drills — keyed by server id only; crumbs from the level box's `path` | one tap with type-dependent behaviour; a second positional `browse.row.<n>` tag on the same node (fails the audit) |
| Same-item re-scan | decided on the index guess before the sheet opens (`Provisional(silent)`), and on the confirmation when the index missed; no skeleton over `Item` | opening the provisional sheet and closing it at confirmation (the flash rule then fails on the index path) |
| Item children | `GET .../items?parent={id}` through `ItemRepository.children` and the `children:` cache keys shared with Browse; invalidated by every write that touches a parent | reading children off the single-item `GET` (the representation has `child_count` and `path` only) |
| First flows | task 3 gates on the register flow alone; the sign-in subflow and the login flow move to task 4, logout to task 13, trash/restore split into a Browse half (task 10) and an Item half (task 11) | gating task 3 on flows that need `Inventories`, the `ThumbBar` and `Settings`; one trash/restore file gating Browse while needing `Item` |
| Inventory disappearing | 404 on the inventory → `onInventoryGone` → `Inventories` with a reason | treating it as an item 404 and refreshing in a loop |
| Sign-out mid-batch | `pipeline.reset()` first, idempotent `signOut`, no-token short circuit | letting the in-flight row finish against a cleared token |
| Unknown tag in Stow | quick-create "Untitled" with a row rename | a sheet interrupting the loop |
| Client generation | committed output plus freshness check | build-time generation, gitignored |
| Token storage | DataStore + AndroidKeyStore AES-GCM envelope; `clear()` drops the record whole | `EncryptedSharedPreferences` (deprecated); a `clear()` that keeps some keys back |
| Last-used origin (4.1) | a preference of its own, `LastBaseUrl` (7.4), in its own store, written from `BaseUrl.set` | a fourth `TokenStore` method or a `clear()` exemption (the origin is not the secret, and 6.2's store is the secret's); the session record's `baseUrl` alone (a sign-out forgets a self-hoster's server) |
| Images | Coil 3 over the shared Ktor client with `CacheControlCacheStrategy`, built in the data-layer task | OkHttp interceptor loader; hand-rolled cache; loader arriving with the camera task |
| Dialogs | none; `HoldToConfirm` and banners | two-button dialogs |
| Thumb rule | primary and destructive actions in the `ThumbBar`; rows, crumbs, tabs and inline edits above it | "the only place interactive controls may live" (contradicted by four screens) |
| Colour | fixed terracotta seed, state colours as `ExtendedColors`, dynamic colour off | Monet dynamic colour; per-job accents |
| `scan.state` | debug-only caption with the state name verbatim | asserting on copy; a release-visible caption |
| testTags | `<screen>.<element>[.<id \| index>]`, ids from the runner, never tag values | repeated row tags with `text:` disambiguation |
| Injection | broadcast receiver plus a `NoDisplay` deep-link trampoline; `source`, `delay_ms` | broadcast only (Maestro cannot send one); an `error` extra (UID reads have no mid-read failure) |
| Flow isolation | every flow clears state and signs in through a subflow; pass 2 against a freshly seeded inventory | flows sharing one app session in file order |
| Index test coverage | `force_no_index` second Maestro pass | throttled-network flows only |
| Harness timing | runner skeleton in task 1, seeding and first flows in task 3, flows accumulate per task | all of `app/e2e` in the last task (unsatisfiable gates) |
| Invite acceptance | `POST /invites/{code}/accept` on Inventories | omitted (scan-first's hole) |
| Members | list, role change, remove, leave, invites in one owner screen | invite creation only; a full admin section in Settings |
| iOS scanning | `RequiresGesture` state with a Tap-to-scan control; Stow re-arms per row | pretending ambient scanning exists; a different home screen for iOS |
| DI | hand-rolled `AppGraph` | Hilt, Koin |
| Screens | nine plus the sheet | thirteen (browse-first); twelve (workflow-first) |
| Task count | fourteen, with Browse before Item and camera split from Item | twelve with two overloaded tasks |
| Creating and tagging without a scan | a tagless `POST` from Browse's **New item** (which pushes the created `Item`) and a **Tag** field on `Item` filled by typing, NFC or QR, all three composed as peers and mutually exclusive by composition; every one a direct `ItemRepository` call outside the pipeline, and the scan path keeps its one-tap create | a `Resolution` variant or a nullable `Resolution.tag` (ripples through the resolver, the machine, the Tape and `ControllerFactory` totality); `JobRef.Create(name, parent, tags)` performed with `Resolution.Unknown("")` (an empty string travelling the Tape and re-resolved by Retry); a create field on `Scan` (3.1 forbids a FAB there); a `CodeScanner` delegate inside `CompositeTagScanner` (`arm()` is app-scoped, so it would hold a CameraX session and a lit privacy indicator for the life of the app); an optional tag field on Browse's create panel (the create pushes `Item`, where the list, the hygiene check and the 409 handling already are) |
