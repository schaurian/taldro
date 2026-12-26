# Web parity checklist (redesign step 9)

Roadmap issue #143. The inventory of surfaces for `docs/superpowers/specs/2026-09-16-web-parity-design.md`.

One row per Android surface. **Android** names the surface and the file it is composed in; **Web** names the
counterpart file or `MISSING`; **Difference** quotes both strings when the wording differs and says what differs
in state, order or primary action; **Fix** is what the web does about it; **Task** is the fix PR that carries it.

Rules this table obeys (spec, Rules): behaviour is decided by the Android implementation; a place where the web
is better becomes an Android issue and is recorded here with `→ android issue`; a difference the owner ratifies
as correct is recorded as `intentional: <reason>`. Error copy on the web comes from `ERROR_CODES`
(`ui/web/src/api/errors.ts`).

`=` in **Difference** means the two strings are already identical, character for character; the row is closed
and kept because a later edit to either side has to be noticed.

## Home — `HomeScreen.kt` (`ScanRoute`) ↔ `ui/web/src/routes/items/ListPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| H1 | Place bar: inventory name at h3 + `inventoryLine` — `"Owner · 247 items"` (`HomeScreen.kt:296-349`, `HomeViewModel.kt:413-420`) | `ListPage.tsx:188-190` — `<Title order={1}>{inventory.name}</Title>`, no second line | Web shows the name alone; the role and count line exists only on `OverviewPage.tsx:17-20` as `"You are owner here · 3 items · last changed …"` — and prints the wire enum `owner` where Android prints `Owner` | Render `` `${roleWord(inventory.role)} · ${n} ${n === 1 ? 'item' : 'items'}` `` under the title; `roleWord` from `api/roles.ts` | 2 |
| H2 | `home.hub` 48 dp target → Hub (`HomeScreen.kt:329-338`) | Shell nav + `OverviewPage.tsx` | Android puts the hub behind one icon on Home; the web's nav column is always on screen | none | `intentional: a wide screen shows the nav that the phone hides behind one target` |
| H3 | Scan strip `scan.status`, polite live region, state colour + icon + `statusLine` (`HomeScreen.kt:361-405,839-857`) | MISSING | No NFC in a browser; the six landed-scan sentences live on the lookup screen instead (rows R1) | State line moves to `LookupView` (R1); no strip on the web | `intentional: the browser has no always-armed scanner` |
| H4 | **Look up** button on the strip → `LookupPanel` (`HomeScreen.kt:391-402`, `LookupPanel.kt`) | Nav entry **Look up** → `LookupView` (`AppShell.tsx`, `routes/lookup/routes.tsx`) | = label | none | — |
| H5 | Session notice: `"You no longer have access to <name>"` / `"No connection"` + **Dismiss** (`HomeScreen.kt:196-217,827-832`) | MISSING | The web has no active-inventory concept and no offline queue | none | `intentional: no active inventory and no offline tape on the web` |
| H6 | Search field above the list, placeholder `"Search names and descriptions"`, 250 ms debounce (`HomeScreen.kt:413-444`) | `SearchBox.tsx` — label `"Search this inventory"`, placeholder `"name or description"` | wording | Label `"Search"`, placeholder `"Search names and descriptions"` at the flat scope and `"Search inside <level>"` inside a level (`BrowseScreen.kt:308-314`) | 2 |
| H7 | Scope segment, **Everything** first then **This level**, filled half marks the selection (`HomeScreen.kt:448-496`, `HomePreference.kt:18-19`) | `ListPage.tsx:201-218` — `Fieldset legend="Show"` with **This level** first, then **Everything** | order | Swap to Everything, This level; keep the radio group | 2 |
| H8 | Sort chip cycling `"As added"` / `"Name A–Z"` / `"Recently changed"` (`HomePreference.kt:31-45`) | `ListPage.tsx:220-232` — `'Oldest first (as stored)'`, `'Name'`, `'Number'`, `'Quantity'`, `'Recently changed'` | wording + two extra values | Rename the three shared labels to Android's exactly; keep Number and Quantity | 2 |
| H8a | **Number** and **Quantity** in Home's sort cycle (`HomeSort`, `HomeViewModel.kt` `sorted`, #167); Browse's level sort offers the same two (`BrowseSort`, parity #7, 2026-10-02) | Sort by Number / Quantity (`ListPage.tsx`) | = both sorts on both clients; **Name A–Z** collates by the device locale on Android (`nameCollator`) as `localeCompare` does on the web (parity #3) | none | 2; closed by #167 and 2026-10-02 |
| H9 | Rows/cards toggle, label names what it switches **to** (`HomePreference.kt:60-61`) | MISSING — the web is always cards | Android needs the escape hatch for a level of identical bins; a wide screen shows five cards a row | none | `intentional: the density trade the toggle answers does not exist at 1100 px` |
| H10 | Cap caveat `"Sorting applies to the 50 items loaded."`, composed only when a non-default sort is over a partial page (`HomeViewModel.kt:85-86`) | `ListPage.tsx:250-252` — `"Sorting applies to the loaded pages only."`, always composed | wording + state | Android's string with the loaded count, and only when `sort !== 'server' && hasNextPage` | 2 |
| H11 | Row: 72 dp reserved photo, name, locate line, `"7 inside · 3× · #wrench +2"`, number as dimmed mono (`LocateRow.kt`) | `ItemCard.tsx` — photo, name, `ItemNumberLine`, `"3× "` + `"7 inside"` link, two tag badges + `+N` | = the three facts and the number's treatment; the web has no locate line | Locate line needs the item's `path`, which the list response does not carry | `intentional: no per-row path on the list endpoint; the level trail above the grid carries it` |
| H12 | Footer: sentinel + 48 dp **Load more** / `"Loading…"`, then terminator (`HomeScreen.kt:593-627`) | `ListPage.tsx:303-320` — `"Loading items…"`, **Load more** / `"Loading…"`, terminator | = the button and its busy label | none | — |
| H13 | Terminator `"247 items. That's all of them."` (`"1 item"` at one) (`HomeViewModel.kt:89-95`) | `"247 items loaded. That is all of them."` (`ListPage.tsx:316-319`) | wording | Android's string; `item(s)` at the flat scope, `thing(s)` inside a level, `match(es)` while searching (`BrowseViewModel.kt:210-220`) | 2 |
| H14 | Empty, listing failed: `"Couldn't load your things"` / `"The listing above says why. Try again when you have a connection."` (`HomeScreen.kt:644-649`) | MISSING — a failed list shows the banner over the grid and no panel | state | Add the arm | 2 |
| H15 | Empty, search: `"Nothing matches “bolt”"` / `"Search looks at names and descriptions — not tags, and not property values."` (`HomeScreen.kt:657-666`) | `"Nothing matches"` / `` `No item's name or description contains “bolt”.` `` | wording | Android's title (with the term) and body | 2 |
| H16 | Empty, search offer: **Look the number up** for a counter-shaped term, `"Look up “abc123” as a code"` for a tag-shaped one, as the panel's one action (`HomeScreen.kt:698-703`) | `ListPage.tsx:254-265` — a paragraph above the list: `"… looks like an item number, and this box reads names and descriptions only — look the number up."` | order + wording | Move the offer into the empty panel's action slot with Android's two labels | 2 |
| H17 | Empty, level scope: `"Nothing at the top level"` / `"Everything you own is inside something. Switch to Everything to see all of it."` (`HomeScreen.kt:667-672`) | MISSING — falls into the generic arm | state | Add the arm | 2 |
| H18 | Empty, default: `"Nothing here yet"` / `"Add the first thing with New item, or hold a tag to the back of the phone."` (`HomeScreen.kt:673-678`) | `"Nothing here yet"` / `"Add an item, or switch to Everything to see items filed elsewhere."` | = title, body differs | Title stays; body `"Add the first thing with New item, or look a tag up."` | 2 + `intentional: a browser has no NFC, so the second clause names the web's own path` |
| H19 | Empty, no inventory: `"No inventory selected"` / `"Choose one from the name at the top of the screen."` (`HomeScreen.kt:651-656`) | MISSING | Every web item route is under `/inv/$inv` | none | `intentional: the web has no active-inventory state to be missing` |
| H20 | Thumb bar: one 56 dp **New item**, hidden for a viewer (`HomeScreen.kt:712-810`) | `ListPage.tsx:234-244` — **New item** link, `caps.write` | = label and gating; the web's is in the header row, not a bottom bar | none | `intentional: no thumb zone on a mouse` |
| H21 | Tape strip / `scan.queuedChip` over the list (`HomeScreen.kt:243-262`) | MISSING | Stow is a scanner mode | none | `intentional: no scan session on the web` |

## Browse / Place — `BrowseScreen.kt` ↔ `ui/web/src/routes/items/ListPage.tsx` (`?parent=`)

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| B1 | Back bar: 48 dp `browse.back`, then the trail whose root crumb is the **inventory name** (`BrowseScreen.kt:202-221`) | `Breadcrumbs.tsx` — root crumb reads `"Top level"` | wording | Root crumb renders the inventory name; the browser's Back is the back target | 2 |
| B2 | Identity row: 56 dp photo, level name at h2, `contentsLine` — `"12 things · 3 of them are boxes"`, `"12 things so far · …"` while more pages exist, `"1 thing · it is a box"` at one, null while searching or empty (`BrowseScreen.kt:229-283`, `BrowseViewModel.kt:186-201`) | MISSING — the title is the inventory name at every level | state + wording | Inside a level, the h1 is the level's name and the contents line sits under it, built by the same rules | 2 |
| B3 | Search placeholder `"Search the top level"` / `"Search inside <level>"` (`BrowseScreen.kt:308-314`) | `"name or description"` at every level | wording | see H6 | 2 |
| B4 | **Search everywhere** beside the field while a level-scoped query is typed (`BrowseScreen.kt:317-325`) | The scope radio is always on screen | order | none | `intentional: the scope control is always visible on the web, so the shortcut has nothing to shorten` |
| B5 | Scope caveat `"Type to search the whole inventory."` while **Everything** is selected with no query (`BrowseViewModel.kt:229`) | MISSING — **Everything** with no query really does list every item on the web | behaviour | none | `intentional: the web's Everything is the flat listing, which is Home on Android` |
| B6 | Sort and view as bordered value chips with a chevron, not as a fourth and fifth option in the scope group (`BrowseScreen.kt:346-414`) | `NativeSelect` labelled `"Sort"` | control shape | none | `intentional: a select is the mouse's cycling chip` |
| B7 | Cards inside a level, rows on Home (`BrowseScreen.kt:471-548`) | Cards everywhere | see H9 | none | `intentional` |
| B8 | Empty level: `"Nothing is in here yet"` / `"Put something in, or scan things into this box."` + action **Put something in** (`BrowseScreen.kt:601-624`) | `"Nothing here yet"` / `"Add an item, or switch to Everything to see items filed elsewhere."`, no action | wording + state | Android's title and body with `"scan things into this box"` dropped (row B11), action **Put something in** → the create screen at this parent | 2 |
| B9 | Empty search inside a level: `"No matches"` / `"Search looks at names and descriptions — not tags, and not the details in a property."` (`BrowseScreen.kt:605-610`) | see H15 | wording | Android's level-search body | 2 |
| B10 | Terminator `"12 things. That's all of them."` / `"3 matches. That's all of them."` (`BrowseViewModel.kt:210-220`) | see H13 | wording | see H13 | 2 |
| B11 | Bar: **Scan things into this** (only on a real level) above **New item here** (`BrowseScreen.kt:659-684`) | **New item** at every level, no stow control | wording + MISSING | Label becomes **New item here** inside a level; stow has no web counterpart | 2 + `intentional: no scan session on the web` |
| B12 | Pick mode: rows, no search, no scope row, no create; pinned **Top level** / `"✓ Top level"` row (`BrowseScreen.kt:528-548,627-638`) | `ItemPicker.tsx` modal — flat search, row `"Top level (no parent)"` | wording + shape | Root row reads `"Top level"`; the flat search stays | 4 + `intentional: a modal search is the mouse's level walk` |
| B13 | Pick bar: **Cancel** first, primary **Move here — <name>** last, disabled until a target is legal (`BrowseScreen.kt:736-757`) | Clicking a row moves immediately; the modal's only button is **Cancel** | order + primary action | Select then confirm: the modal gets **Cancel** then **Move here — <name>**, the primary disabled with nothing selected | 4 |

## Item — `ItemScreen.kt` ↔ `ui/web/src/routes/items/DetailPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| I1 | Locate block first: `"IN"`, ancestor crumbs, then the parent as a 48 dp chip opening **that level**; `"Top level"` at the root (`ItemScreen.kt:288-343`) | `DetailPage.tsx:174` breadcrumbs at the top; `DetailPage.tsx:305-314` a **Where it lives** card far below reading `"At the top level."` / `` `Inside <parent>.` `` as plain text | order + wording + behaviour (the web's parent is not a link) | The trail keeps the top; the parent chip becomes a link to `/inv/$inv/items?parent=<parent_id>` reading the parent's name, or `"Top level"`, and moves directly under the trail | 3 |
| I2 | Name at h1 with a pencil target (`ItemScreen.kt:351-398`) | `Title` + a `Name` text box in the form | = the field is always editable on the web | none | `intentional: a form page, not a tap-to-edit phone screen` |
| I3 | Number badge `"№ 000-042"` beside the name, or **Add a number** for an editor (`ItemScreen.kt:410-431`, `ItemNumberBadge.kt`) | `ItemNumberBadge` beside the title (`DetailPage.tsx:181`) | = badge and glyph; the web has no **Add a number** because the field is always on screen | none | — |
| I4 | Number editor helper `"Leave it empty to take the number off this item"` (`ItemScreen.kt:454`) | `"Any short text. Clear the box to take the number off."` (`DetailPage.tsx:258`) | wording | Android's sentence | 3 |
| I5 | 409 on the number: `"<n> already belongs to another item"`; retired: `"<n> belonged to an item that was deleted; an owner can change that in the inventory's settings"` (`ui/text/ItemNumber.kt:55-60`) | `ItemNumber.tsx` — `"… already belongs to another item. A number, like a tag, is on one item per inventory."` and `"… belonged to an item that was deleted; numbers of deleted items stay taken here. An owner can change that in the inventory's settings."` | wording | Android's two sentences; the web keeps the link to the holder | 3 + `intentional: the holder is a link on the web` |
| I6 | Quantity: stepper, or **Set quantity** at one, or `"3×"` (`ItemScreen.kt:471-517`) | `Quantity` number input, always shown | = the value; no stepper | none | `intentional: a number input is the mouse's stepper` |
| I7 | Photo at its own aspect; **Add a photo** in a dashed panel when there is none (`ItemScreen.kt:530-586`) | `ImagePicker.tsx` / `Photo.tsx` | = the dashed empty affordance | none | — |
| I8 | Description: body copy with a pencil, or a dashed **Add a description** (`ItemScreen.kt:590-639`) | Textarea labelled `Description` | see I2 | none | `intentional` |
| I9 | `"Inside — 7 things"` / `"Inside — 1 thing"` / `"Inside — nothing yet"` at h-level, hoisted above the description (`ItemScreen.kt:654-675`) | `"Contents (7)"` (`DetailPage.tsx:342-344`) | wording | Android's three headings | 3 |
| I10 | Childless: dashed panel `"Nothing is in this yet"` + **Open inside** (`ItemScreen.kt:676-688`) | `"Nothing is filed inside this."` + always-present **Browse what is inside** | wording | Android's sentence and the **Open inside** label | 3 |
| I11 | Up to six child cards, then **See all 7** only when more than six exist (`ItemScreen.kt:689-714`, `showsSeeAll`) | Every loaded child as a bare link, plus **Browse what is inside** always | state + order | Six cards, `"See all <total>"` only above six, no link at one-to-six | 3 |
| I12 | Properties as a two-column table with per-row **Remove** (hold) and **Add detail** (`ItemScreen.kt:743-818`) | `PropertiesEditor.tsx` — key/value rows, remove, add | = shape; label check only | Add-row button reads **Add detail** | 3 |
| I13 | Tags: badges with **Remove**, one `Tag` field, **Scan NFC tag**, **Scan QR code** (`ItemScreen.kt:862-937`) | `TagInput.tsx` — `Add a tag`, remove ×, **Scan** | wording + MISSING (NFC) | Field label `"Tag"`, scan button `"Scan QR code"` | 3 + `intentional: no NFC` |
| I14 | Footer `"Added 4 Mar · changed 2 days ago"` (`ItemScreen.kt:944-952`, `Dates.kt`) | MISSING | state | Add the line, using the new `formatDate` / `formatRelative` | 3 |
| I15 | Thumb bar order: **Put things in this** + **Trash** in one row, then the 56 dp primary **Move…** last (`ItemScreen.kt:973-1091`) | `Move…` inside **Where it lives**, `Move to trash…` inside a danger zone, no stow | order | **Move…** stays with the locate block (I1); the trash control reads `"Trash…"` | 3 |
| I16 | Trash control: `HoldToConfirm` labelled **Trash** (`ItemScreen.kt:1076-1088`) | `"Move to trash…"` → type-the-name dialog titled `` `Move <name> to the trash` `` | wording + gesture | Label `"Trash…"` — Android's noun plus the web's dialog ellipsis; the dialog stays | 3 + `intentional: a hold has no mouse equivalent; the typed name is the web's confirmation` |
| I17 | Take out of box: on the sheet, `ScanInput.CheckOut` → `parent_id: null`, offered only when the item has a parent (`ResolveSheet.kt:940-944`, `ScanMachine.kt:226`) | `"Move to the top level"` on the detail page, same condition (`DetailPage.tsx:320-334`) | wording | Android's label **Take out of box** | 3 |
| I18 | Trashed banner `"In the trash since 4 Sep"` + **Restore** (`ItemScreen.kt:991-1019`) | A trashed item 404s here; `DetailPage.tsx:93-114` says `"That item is not here"` / `"It is in the trash, or it was purged, or it belongs to an inventory you are no longer in."` with links **Back to the items** and **Check the trash** | behaviour | none — the API's `get_item` excludes trashed rows; the restore lives on the trash and lookup screens | `intentional: get_item is include_trashed=false` |
| I19 | Gone: `"That item is gone"` + **Back** (`ItemScreen.kt:264-277`) | see I18 | wording | none | `intentional: the web's 404 panel says more because it is also the trashed case` |
| I20 | Viewer: `"Viewer in <inventory>"` in the bar (`ItemScreen.kt:1036-1037`) | Controls hidden, no line | state | Add `"Viewer in <inventory>"` under the read-only facts | 3 |
| I21 | Refused move: `"An item cannot be put inside itself"` / `"That item contains this box"` / `"It is already there"` (`BrowseViewModel.kt:911-917`) | `"That move would put the item inside itself or inside one of its own contents."` (`DetailPage.tsx:185-187`) | wording | `"That item contains this box"` for the 409 `cycle` the picker can produce | 3 |

## Resolve sheet — `ResolveSheet.kt` + `SheetCopy.kt` ↔ `ui/web/src/routes/lookup/LookupView.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| R1 | State line `resolve.variant`, six sentences: `"In this inventory"`, `"In the trash"`, `"In another inventory"`, `"Found in 3 inventories"`, `"This tag is not used yet"`, `"That number is retired"`, `"Could not read that tag"` (`SheetCopy.kt:28-61,122-126`) | MISSING — the screen jumps straight to a card or an empty panel | state | `routes/lookup/state.ts::lookupStateLabel` mirrors `SheetCopy.kt`; the line renders above the answer | 3 |
| R2 | **Dismiss** closes the sheet (`ResolveSheet.kt:397-402`) | The lookup is a page | none | none | `intentional: a page, not a sheet` |
| R3 | Place block: `"IN"`, crumbs, parent chip; `Building` skeleton; `"Location not recorded"` / `"Where it was is no longer recorded."` (`ResolveSheet.kt:443-493`, `SheetCopy.kt:68-73`) | MISSING — a hit shows name, number and nothing about where it is | state | For a live hit fetch `qk.item(inv, hit.id)` and render `Breadcrumbs`; for a trashed hit render `"Where it was is no longer recorded."`; while the item query is pending render nothing rather than a wrong trail | 3 |
| R4 | Thing row: 64 dp reserved photo, name at title, number on its own full-width line, middle-ellipsised (`ResolveSheet.kt:572-603`) | `LookupView.tsx:288-308` — 64 px photo, name link, `ItemNumberLine` | = the three facts | none | — |
| R5 | Quantity stepper on a `Here` sheet (`ResolveSheet.kt:281-290`) | MISSING | The web's quantity is edited on the item page | none | `intentional: the lookup is a finder on the web; the item page is one click away` |
| R6 | Tag badges on the sheet (`ResolveSheet.kt:291`) | MISSING | see R5 | none | `intentional` |
| R7 | Place strip: `"Inside this — 7"` for a box, else `"Also in <parent>"` / `"Also at the top level"`, the scanned tile ringed and captioned `"this one"` (`ResolveSheet.kt:703-757`, `ScanViewModel.kt:296-327`) | MISSING | state | Render the first page of `useInfiniteItems(inv, parentId ?? 'root', '')` as a tile row under the hit, headings from `state.ts::stripHeading`, the hit's own tile ringed and captioned `"this one"` | 3 |
| R8 | `Here` actions: primary **Open**, then **Take out of box** (when it has a parent), **Put in box…**, **Put things in this** (`ResolveSheet.kt:933-953`) | The name is a link; no actions | order + primary | Primary **Open** as a button; **Take out of box** and **Put in box…** are on the item page (I17, I1); stow is out | 3 + `intentional: two of the four live on the item page on the web` |
| R9 | Also-elsewhere expander: `"Also in Garage — show"` / `"— hide"`, or `"Also in 2 other inventories — show"` (`ResolveSheet.kt:822-841`) | MISSING — the scoped lookup never mentions other inventories | state | The scoped miss already links **search everywhere**; a scoped *hit* gets the same link | 3 |
| R10 | `TrashedHere`: state `"In the trash"`, `"In the trash since 4 Sep — 3 things inside it went with it"`, primary **Restore**, then **Create a new item on this tag** with a `Name` and a `Number` field, plus `"The new item takes all 3 of its tags."` (`ResolveSheet.kt:295-314,957-973`) | `"This item is in the trash."`, **Restore it**, **New item on this tag** (`LookupView.tsx:303-338`) | wording + state | State line; the dated line with the child count; **Restore**; **Create a new item on this tag**; the all-tags sentence beside it (the web already passes every tag through `?tag=`) | 3 |
| R11 | `Elsewhere`: state `"In another inventory"`, primary **Switch to <inventory>** (`ResolveSheet.kt:974-979`) | `/scan` lists matches with `"in <inventory>"` (`LookupView.tsx:240-243`) | state | State line `"In another inventory"` above a single match; the row's link is the web's switch | 3 + `intentional: the web has no active inventory to switch` |
| R12 | `Several`: state `"Found in 3 inventories"`, one row per match, the row is the control (`SheetCopy.kt:58`, `ResolveSheet.kt:771-814`) | `"Matches"` list, no count line | state | State line for `matches.length > 1`; rows unchanged | 3 |
| R13 | `Unknown`: state `"This tag is not used yet"`, `"New tag"`, the tag in mono, primary **Create item**, secondary **Attach to an existing item…** (`ResolveSheet.kt:328-342,984-999`) | `"No item in this inventory carries that tag"` / `"It may be in another inventory — search everywhere."` + **New item on this tag** | wording + MISSING secondary | State line `"This tag is not used yet"` and panel heading `"New tag"` — **both**, as the sheet has both; keep the search-everywhere sentence; keep **New item on this tag**; add **Attach to an existing item…** opening `ItemPicker` and PATCHing the chosen item's tags | 3 + `intentional: the web's create opens the create screen instead of creating inline` |
| R14 | `Unknown` retired: state `"That number is retired"`, `"This number belonged to an item that was deleted"`, then `"Numbers of deleted items stay taken in this inventory, so nothing carries it now. An owner can change that in the inventory's settings."`, no create at all (`ResolveSheet.kt:612-627,984-985`) | `LookupView.tsx:143-164` — same title, `=` same body; offers **New item on this number** only when `reuse_numbers` | = title and body; state line missing | Add the state line; the conditional offer stays | 3 + `intentional: Android hides the create because its create is inline; the web's is a pre-filled form that succeeds when numbers are reused` |
| R15 | `Failed`: `"Could not read that tag"` + primary **Retry** (`ResolveSheet.kt:348-359,1000-1001`) | `ErrorBanner` with the API message and no retry (`LookupView.tsx:136`) | state | `onRetry` on both lookup banners; the banner's own **Retry** is the primary | 3 |
| R16 | Viewer note `"Viewer in this inventory"` (`ResolveSheet.kt:151-157`) | Controls hidden, no note | state | Add the note when `!canWrite` | 3 |
| R17 | Queued chip / provisional hairline (`ResolveSheet.kt:150,241`) | MISSING | No scan pipeline | none | `intentional` |
| R18 | Field label `"Tag or code"`, buttons **Look up**, **Scan a QR code**, **Close** (`LookupPanel.kt:144,166,180,194`) | Label `"Tag"`, **Look up**, **Scan a code** (`LookupView.tsx:93-111`) | wording | `"Tag or code"` and `"Scan a QR code"` | 3 |

## Create — `HomeScreen.kt` panel / `BrowseScreen.kt` panel / sheet fields ↔ `ui/web/src/routes/items/NewPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| C1 | Panel: **Cancel**, one row of `Name` + `Number`, then the 56 dp **Add** (`HomeScreen.kt:745-808`, `BrowseScreen.kt:689-724`) | A full page: Name, Description, Quantity, Number, photo, tags, properties, **Create item** (`NewPage.tsx`) | shape | none | `intentional: the web has room for the whole form; the phone's panel is the fast path` |
| C2 | Number helper: `"Next: 000-042"` / `"No number unless you give one"` / `"Every number is used"`, and nothing once something is typed (`SheetCopy.kt:106-119`) | `"Gets the next number automatically"` / `"No number unless you give one"`, nothing once typed (`NewPage.tsx:76-82`) | wording (`auto` arm) | `` `Next: ${counterNumber(next_number)}` `` and `"Every number is used"` when the counter is spent | 4 |
| C3 | Field labels `Name`, `Number` (`HomeScreen.kt:769`, `ResolveSheet.kt:646`) | `Name`, `Number` | = | none | — |
| C4 | Primary **Add** (`HomeScreen.kt:796`) | **Create item** / `"Creating…"` | wording | none | `intentional: the web's page needs the noun; the phone's panel has the field beside it` |
| C5 | Title: the create panel belongs to the level it was opened at; the level is named by the screen around it | `"New item"` at every level (`NewPage.tsx:86-88`) | state | `"New item here"` when `?parent=` names a level, matching `browse.create` (`BrowseScreen.kt:681`) | 4 |
| C6 | Seeded fields: a trashed hit pre-fills the trashed item's own number and takes every tag (`ResolveSheet.kt:111-115`) | `?tag=` (one or many) and `?number=` (`routes/items/routes.tsx`) | = behaviour | none | — |
| C7 | Refusals on create: `tag_taken`, `number_retired`, `numbers_exhausted` — `"Every number up to 999-999 is used — give this item a number, or an owner can switch numbering off in the inventory's settings"` (`ui/text/ItemNumber.kt:66-68`) | `ERROR_CODES` carries all three (`api/errors.ts:14-15`); the web renders the server message in a banner | wording | The three numbering refusals render Android's sentences on the number field | 4 |
| C8 | One AI action on the photo block: filled, full width, at the 56 dp primary target, with the counter and the generic-model note as ONE line beneath it joined by ` · ` and the failure line under that (`DraftScreen.kt::DraftAiBlock`) | `ui/web/src/ai/AiAction.tsx`, composed by `NewPage.tsx` inside the Photo section | = shape, = wording, = the disabled-at-zero rule | none | N3 |
| C9 | Drafted name and description carry a chip that is the mark AND its undo, the dismiss named after its field (`"Clear the drafted Name"`); a property row keeps the plain word beside its own **Remove** (`components/DraftedChip.kt`) | `ui/web/src/ai/DraftedChip.tsx`; `PropertiesEditor` keeps `draftedMark` | = behaviour; the web's chip is inside the field's own wrapper, Android's sits in the label row beside it | none | N3 + `intentional: Compose has no description slot inside a text field, so the chip is a sibling and the mark is repeated as the field's own stateDescription` |
| C10 | Three sections: **Photo**, **What it is**, **Details** (`AiCopy.SECTION_*`, `DraftScreen.kt`) | Four: **Photo**, **What it is**, **Where and how many**, **Details** (`NewPage.tsx`) | = the three shared headings, character for character; the web has a fourth | none | `intentional: the Android draft form has neither a quantity nor a number control (row C1), so "Where and how many" would head nothing; the wording id is mapped in AiCopy all the same` |

## Move — `BrowseScreen.kt` pick mode ↔ `ui/web/src/components/ItemPicker.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| M1 | Entry: **Move…** primary on Item (`ItemScreen.kt:1030-1034`) | **Move…** (`DetailPage.tsx:317-319`) | = | none | — |
| M2 | Target list: browsable levels, rows, root row **Top level** (`BrowseScreen.kt:627-638`) | Flat search, `"Top level (no parent)"` | wording | `"Top level"` | 4 |
| M3 | Confirm: **Cancel** first, **Move here — <name>** last and disabled until legal (`BrowseScreen.kt:736-757`) | Immediate on click | order + behaviour | see B13 | 4 |
| M4 | Search label inside the picker | `"Search for the destination"` (`ItemPicker.tsx`) | web-only | none | `intentional: the web's picker searches where Android walks` |

## Trash — `TrashScreen.kt` ↔ `ui/web/src/routes/trash/TrashPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| T1 | Header **Trash** + back target (`TrashScreen.kt:93-98`) | `"Trash"` h1 (`TrashPage.tsx:88-90`) | = | none | — |
| T2 | Count line `"12 things"` (`"1000+ things"` at the listing cap; the "server lists at most" wording dropped in design review r2), `"Looking in the trash…"` before the first answer, plain `"0 things"` when empty (`TrashScreen.kt:125-135`) | A three-sentence intro paragraph (`TrashPage.tsx:93-97`) | state + wording | Android's count line under the title; the intro's second sentence (`"This list shows only the top of each group…"`) stays as a separate line | 4 |
| T3 | Row: 56 dp photo, name, `"4 things inside it went with it · removed 4 Sep"` (`TrashScreen.kt:157-232`) | `"Trashed 12 Mar 2026, 14:03 · 4 items went with it"` (`TrashPage.tsx:129-133`) | wording + order | Android's order and words, with `formatDate` | 4 |
| T4 | Per-row **Restore** (34 dp) above **Delete forever** (hold) (`TrashScreen.kt:243-272`) | **Restore** then **Delete forever…** → dialog | = labels and order; gesture differs | Keep the dialogs | `intentional: see I16` |
| T5 | Empty: `"The trash is empty"` / `"Anything you remove lands here first, with everything that was inside it."` (`TrashScreen.kt:107-111`) | `"The trash is empty"` / `"Anything you move to the trash shows up here, with everything that was filed inside it."` | = title, body differs | Android's body | 4 |
| T6 | Bar: one 56 dp **Empty the trash** hold, disabled while the list is empty, hidden for a viewer (`TrashScreen.kt:290-304`) | Danger zone **Empty the trash…**, rendered only when rows exist and `caps.write` | = the gating; wording differs by the ellipsis | none | `intentional: the ellipsis is the web's dialog convention` |
| T7 | Error: message + `trash.errorCode` node (`TrashScreen.kt:275-286`) | `ErrorBanner` with the message + request id | wording | none | `intentional: the request id is the web's ops handle` → android issue: show the request id on the app's banners |
| T8 | Restore result | Toast `"<name> has been restored to the top level — a restore puts an item in its nearest surviving container, and its own may still be in the trash."` (`TrashPage.tsx:60-64`) | web-only | none | `intentional: the web has a toast region; Android re-renders the row` → android issue |

## Settings — `SettingsScreen.kt` ↔ `ui/web/src/routes/inventories/SettingsPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| S1 | Header **Settings**; the inventory's name and `roleSentence` — `"You are the owner"` / `"You can edit"` / `"You can view"` (`SettingsScreen.kt:112,190-201,323-329`) | `` `<name> settings` `` h1; non-owner branch says `"Only an owner can change or delete this inventory."` + `"You are owner here."` with the wire enum (`SettingsPage.tsx:47-63`) | wording | `roleSentence(inventory.role)`; the wire enum never reaches a screen | 5 |
| S2 | Rename: field labelled `Inventory name`, button **Save name**, owner-only and hidden (`SettingsScreen.kt:204-220`) | Heading `Name`, field `Name`, button **Save** (`SettingsPage.tsx:74-94`) | wording | Field label `"Inventory name"`, button `"Save name"` | 5 |
| S3 | Numbering heading `Numbering` (`SettingsScreen.kt:260-264`) | `Numbering` (`SettingsPage.tsx:120-122`) | = | none | — |
| S4 | Switch `"Number new items automatically"` + `"Every item added gets the next free number, 000-000 upwards."` (`SettingsScreen.kt:265-275`) | = (`SettingsPage.tsx:125-132`) | = | none | — |
| S5 | Next number helper: `"Next: 000-042"` / `"Every number up to 999-999 is used."` / `"A whole number from 0 to 1000000."` (`SettingsScreen.kt:315-320`) | `` `The next item gets 000-042.` `` / `"Every number up to 999-999 is used."` / `"A whole number from 0 to 1000000."` (`SettingsPage.tsx:148-162`) | wording (first arm) | `` `Next: ${nextRendered}` `` | 5 |
| S6 | Switch `"Numbers of deleted items stay taken"` + `"Off, a number goes back into use when the item holding it is purged."`; button **Save numbering** / `"Saving…"` (`SettingsScreen.kt:291-308`) | = (`SettingsPage.tsx:165-182`) | = | none | — |
| S7 | Danger heading `"These cannot be undone"` in `error` (`SettingsScreen.kt:127`) | `"Danger zone"` (`SettingsPage.tsx:187`) | wording | Android's heading | 5 |
| S8 | **Delete this inventory and everything in it** (hold, owner only) (`SettingsScreen.kt:565-573`) | **Delete this inventory** → type-the-name dialog (`SettingsPage.tsx:193-195`) | wording | Android's label; the dialog stays | 5 |
| S9 | **Leave this inventory** (hold) at the foot of **People**, for every role, disabled with the web's sole-owner sentence for the only owner (`MembersScreen.kt::LeaveBlock`; moved from Settings by design review r2) | **Leave this inventory** on the People page (`MembersPage.tsx`) | = | none: one home, People, on every platform | — |
| S10 | Links row: **Inventory hub**, **People**, **Switch inventory** (`SettingsScreen.kt:226-242`) | Nav column | see H2 | none | `intentional` |
| S11 | Appearance: theme chips System / Light / Dark, **Haptics**, **Keep the screen on while scanning** (`SettingsScreen.kt:491-544`) | MISSING — the web follows the OS scheme | behaviour | none | `intentional: no haptics, no wake lock; the scheme follows the browser` |
| S12 | About: `Connected to` / `Version` (`SettingsScreen.kt:598-601`) | MISSING | state | none | `intentional: the web is served from the origin it talks to` |
| S13 | Bar: one **Sign out** (`SettingsScreen.kt:133-140`) | Header **Sign out** (`AppShell.tsx`) | = label | none | — |
| S14 | Inventory list row `"Owner · 3 items"`, `"1 item"` at one (`InventoriesScreen.kt:304-307`); empty `"No inventories yet"` / `"Create one, or join someone else's with a code."` | `IndexPage.tsx:64-66` — `"owner · 3 items"`, and `"1 items"` at one; empty `"No inventories yet"` / `"Create one below, or accept an invite to somebody else's."` | wording | `roleWord` and Android's singular; Android's empty body | 5 |
| S15 | Hub summary `"You are the owner · 247 items · last changed 2 days ago"` (`HubScreen.kt:198-208`) | `OverviewPage.tsx:17-20` — `"You are owner here · 3 items · last changed 12 Mar 2026, 14:03"` | wording | `roleSentence` + `formatRelative` | 5 |
| S16 | Hub tiles: `"Everything in here"`, `"Trash (12)"`, `"People (3)"`, `"Invite codes (2)"`, `"Inventory settings"`, `"Switch inventory"`, `"Your account"`, each with one dimmed sentence (`HubScreen.kt:138-189`) | `OverviewPage.tsx:38-87` — `Items`, `Look up`, `Trash`, `Settings`, `Members`, `Invites`, each with one dimmed sentence, no counts | wording + state | Android's titles and counts where the web already holds the number; keep **Look up** (Android reaches it from the strip) | 5 |

## People and invites — `MembersScreen.kt` ↔ `MembersPage.tsx` / `InvitesPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| P1 | Header `"Who can get in"` (`MembersScreen.kt:97`) | `` `Members of <name>` `` (`MembersPage.tsx:71-73`) | wording | Android's title | 5 |
| P2 | Count line `"3 people · you are the owner"` / `"… · only an owner can change this"` (`MembersScreen.kt:124-133`) | MISSING | state | Add the line | 5 |
| P3 | Member row: display name, `"me@x · joined 4 Mar"`, role chip in words (`MembersScreen.kt:136-199,206-211`) | Name + `you` badge, `"me@x · joined 12 Mar 2026, 14:03"`, a `<select>` of `viewer`/`editor`/`owner` (`MembersPage.tsx:94-138`) | wording | `formatDate` for the join date; the select's options read `Owner` / `Can edit` / `Can view`; the read-only role reads `roleWord` | 5 |
| P4 | **Remove** (hold) on another's row only (`MembersScreen.kt:181-188`) | `"Remove <name>"` → dialog, own row excluded | = the gating | none | `intentional: dialog, see I16` |
| P5 | `last_owner` refusal | `"An inventory always has to keep at least one owner. Make somebody else an owner in <name> first, then try again."` (`MembersPage.tsx:26-33`) | web-only sentence; Android shows the server message + code | wording | none | `intentional` → android issue: carry the sentence in the app too |
| V1 | Section `"Invite codes"` (`MembersScreen.kt:255-260`) | `` `Invites to <name>` `` h1 (`InvitesPage.tsx:92-95`) | wording | Heading `"Invite codes"` under the page title | 5 |
| V2 | Empty `"No codes are out"` / `"A code lets one person — or a few — into this inventory."` (`MembersScreen.kt:261-266`) | `"No invites"` / `"Create one above and hand over the link, or let somebody scan the code."` | wording | Android's title and body | 5 |
| V3 | Row subtitle `"can edit · 2 of 5 uses · expires in 6 days"` / `"3 uses"` / `"never expires"` (`MembersScreen.kt:336-346`) | `"editor · used 2 of 5 · expires 12 Mar 2026, 14:03"` + `" · spent"` (`InvitesPage.tsx:180-188`) | wording | Android's three clauses with `formatRelative`; `" · spent"` stays | 5 + `intentional: the web marks a spent code` |
| V4 | Row actions **Copy**, **Share**, **Revoke** (hold) (`MembersScreen.kt:303-316`) | **Copy link**, **Revoke** → dialog, plus a QR image | wording | none | `intentional: the web copies a URL and can draw the QR; the phone shares the code` |
| V5 | Compose bar: role cycle `"They can edit"`, `"Expires in hours (optional)"`, `"Max uses (optional)"`, primary **Create the code**; closed state **Invite someone** (`MembersScreen.kt:389-439`) | Selects `Role` / `Expires` / `Uses` and **Create invite** / `"Creating…"` (`InvitesPage.tsx:113-152`) | wording | Primary **Create the code**; the role select's options read `roleWord` | 5 + `intentional: fixed choices suit a mouse better than a free-text hour count` |
| V6 | New code block: the code at h-level + **Copy** / **Share** (`MembersScreen.kt:349-372`) | The new row appears in the list + toast `"Invite created."` | state | none | `intentional` |

## Account and devices — `SettingsScreen.kt` blocks ↔ `AccountPage.tsx` / `TokensPage.tsx`

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| A1 | Email at title, saved display name under it (`SettingsScreen.kt:332-349`) | `"Your account"` h1 + email dimmed (`AccountPage.tsx:138-144`) | = the two facts | none | — |
| A2 | `Display name` field + **Save name** (`SettingsScreen.kt:351-365`) | `Display name` field + **Save** / `"Saving…"` (`AccountPage.tsx:160-175`) | wording | Button **Save name** | 5 |
| A3 | `Current password`, `New password`, **Change password** (`SettingsScreen.kt:367-399`) | Same two plus `Repeat the new password` (`AccountPage.tsx:217-263`) | extra field | none | `intentional: a browser form confirms the new password` |
| A4 | After a change: `"Password changed — your other devices were signed out"` (`SettingsScreen.kt:387-393`) | Toast `"Password changed."` plus a standing sentence `"Changing it signs every other device out and keeps this one. …"` | wording | The toast reads Android's sentence | 5 |
| A5 | Delete account: `"Password, to delete this account"` field, then the **Delete this account** hold appears only once a password is typed (`SettingsScreen.kt:574-593`) | **Delete my account** → dialog carrying `Your password` and a type-the-email confirm | order | none | `intentional: dialog, see I16` |
| A6 | Devices: name at title, `"This device"` badge, `"last used 2 minutes ago · added 14 Mar"`, **Revoke** (hold) — **Sign out** on the current one (`SettingsScreen.kt:433-488`) | `"Signed-in devices"` h1; badge `"this browser"`; `"Added 12 Mar 2026, 14:03 · last used 12 Mar 2026, 15:40"`; button `"Revoke <name>"` (`TokensPage.tsx:59-100`) | wording + order | Badge `"This device"`; the subtitle in Android's order with `formatRelative` / `formatDate`, and no `last used` clause at all on a device that has never been used; the button's TEXT reads **Revoke**, or **Sign out** on the current token, and its `aria-label` carries the device's name (an `aria-label` replaces the accessible name, so the two cannot both be the name) | 5 |
| A7 | Devices empty | `"No devices"` / `"Nothing is signed in, which should be impossible."` | web-only | none | `intentional` |
| A8 | Revoking the current token signs you out | Same, with the dialog saying so first (`TokensPage.tsx:104-113`) | = behaviour | none | — |
| A9 | The current token is **This device**; its action is **Sign out** (`SettingsScreen.kt`) | The page is `"Signed-in devices"`; the current token's dialog says `"Sign this browser out"` / `"Sign out this browser"` (`TokensPage.tsx:131-140`) | wording | none | `intentional (2026-10-02, parity #10): each client names the thing the reader is holding — a phone is a device, a tab is a browser; the list of tokens is "Signed-in devices" on both` |

## Shell, banners and error copy

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| E1 | Error banner: message + a sibling node carrying the API `code`, **Retry** when the caller passes one (`ErrorBanner.kt`) | Message + `request_id` + **Retry** when `onRetry` is given (`ErrorBanner.tsx`) | content | none | `intentional: the request id is the web's ops handle` → android issue |
| E2 | Error codes | `ERROR_CODES` (`api/errors.ts:3-26`) is the single source for web error copy (spec, Rules) | — | Every fix in tasks 2–5 that branches on a failure branches on `code`, never on `status` | 2–5 |
| E3 | Default messages for a body the API did not write: `"taldro is busy. Try again in a moment."` / `"That took too long."` / `"Something went wrong on the server."` (`api/errors.ts:124-135`) | — | web-only, no Android counterpart in words | none | `intentional: the app's client has its own offline copy` |
| E4 | Field errors under the field (`ItemScreen.kt:954-966`, `SettingsScreen.kt:403-414`) | `FieldErrors.tsx` | = shape | none | — |
| E5 | Destructive confirmation is always a 600 ms hold; there are no dialogs anywhere in the app (app spec 3.3) | Type-the-name `ConfirmDialog` | gesture | none | `intentional: a hold has no mouse equivalent; the typed word is the web's` |
| E6 | Toasts | `Toasts.tsx`, one `role="status"` region | web-only | none | `intentional` → android issue: the app answers in the row it changed |
| E7 | Hub tiles **People**, **Invite codes**, **Inventory settings** (`HubScreen.kt:154,162,170`) | Nav entries **People**, **Invite codes**, **Inventory settings** (`AppShell.tsx`); the invites list is labelled `Invite codes` and its h1 reads `Invite codes for <name>` (`InvitesPage.tsx`), the member list `People` (`MembersPage.tsx`) | = label | done — the web used **Members**, **Invites** and **Settings** until the owner ruled the two clients share Android's words | done |

## Screenshots

Both halves, both schemes, at 412 px, in `docs/superpowers/specs/web-parity-shots/`. The set is reproducible
from two commands:

```bash
# the web half -> <screen>-<scheme>.png, every screen the harness carries
cd ui/web && npx vite --port 5199 & sleep 3 && OUT=/tmp/parity-web node scripts/shots.mjs && kill %1

# the Android half -> app/e2e/out/<RUN_ID>/shots/<row>-android-<scheme>.png, both schemes in one run
app/e2e/run.sh --flows 16
```

The committed names are `<row>-<platform>-<scheme>.png`: `H01-web-light.png` beside `H01-android-light.png`.
One picture carries a group of rows, because one screen does. The Android flow is
`app/e2e/flows/16-parity-shots.yaml`, which drives `subflows/parity-shots-pass.yaml` once per scheme and
passes end to end (`[Passed] 16-parity-shots`, 24 files).

| Shot | Rows it shows | Web screen | Android |
|---|---|---|---|
| `H01` | H1, H6–H8, H10, H12, H13, H18, H20 | `items` (the flat listing) | Home |
| `I01` | I1, I3, I6–I9, I11–I14, I16, I17 | `detail` | Item |
| `R01` | R1, R3, R4, R7, R9, R18 | `lookup-live` | the sheet on a live tag |
| `R10` | R10 | `lookup-hit` | the sheet on a trashed tag |
| `R13` | R13 | `lookup-fresh` | the sheet on a tag nothing carries |
| `M02` | B12, B13, M1–M4 | `picker` | the pick bar |
| `T01` | T1–T6 | `trash` | Trash |
| `S01` | S1, and A1–A5 (see below) | `settings` | Settings — the app puts "This inventory" and "Your account" on ONE screen, so this frame is both |
| `S15` | S15, S16 | `overview` | the Hub |
| `P01` | P1–P4 | `members` | Who can get in |
| `A06` | A6–A8 | `tokens` | the devices block on Settings |
| `A01` | A1–A5 | `account` | — on `S01-android-*`, which is byte-identical to what a separate A01 would have been |
| `B01` | B1, B2, B6, B11 | `items-level` | — |
| `C05` | C1–C3, C5 | `form-level` | — |
| `H15` | H14–H17, B8, B9 | `items-empty` | — |
| `R14` | R14 | `lookup-retired` | — |
| `S14` | S14 | `inventories` | — |
| `V01` | V1–V5 | `invites` | — |

Six rows have a web picture and no Android one. Each reason is a fact about the app or the fixture, and two
of them are this pass finding its own rules being obeyed:

- **B01, C05** — the control that opens a level from an item screen is **See all &lt;n&gt;**, and
  `ItemScreen.kt:712` composes it only above the six children the grid already shows. The seeded box holds
  two, so there is nothing to tap. That is row I11's rule, which this pass ported to the web, working.
- **V01, and the owner-only half of S01** (rows S2, S5, S7, S8) — the e2e account is an EDITOR of the
  seeded inventory, so `InviteSection` (`if (state.isOwner)`) and the rename, numbering and danger blocks
  are correctly not composed. `P01-android-*` says so in words on its count line: "2 people · only an
  owner can change this".
- **H15, R14, S14** — an empty search, a retired number and a second inventory are states `seed.sh` does
  not create.

None of the six is a row this pass changed on the Android side, and each is pinned on the app by a unit
test — `HomeViewModelTest` and `BrowseViewModelTest` for the empty states and the level, `ItemNumberTest`
for the retired number, `MembersScreenTest` for the codes, `InventoriesViewModelTest` for the switcher's
row line.

## Plans — `PlanScreen.kt` / `PlanBlock.kt` / `plan/PlanCopy.kt` ↔ `ui/web/src/plan/`

> **Superseded 2026-12-22:** paid plans were removed from both clients and the API (no paid plans; open source,
> self-hosted only). This section is history.

Issue #186. The wording both clients print is decided question 1 of
`docs/superpowers/plans/2026-09-21-plans-web.md`, one stable id per string; the Android plan maps
onto it in `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt` and fills the **Android**
column here. The two files were compared literal by literal on 2026-09-22: 85 of the 87 prose strings
are identical character for character with the same interpolations in the same places, and the two
`keyRateLimited` templates — whose nested conditional no literal diff can read — agree by output on
every input. A row closes when both columns are filled and the strings are `=`. The captures are
`docs/superpowers/specs/web-parity-shots/plans.md` (web) and `plans-android.md` (Android, `PL01`–`PL11`).

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| PL1 | `PlanScreen.kt` through `PlanCopy.planView`, Free (`PL01`) | `PlanPage.tsx`, Free (`PL01`) | = | none | — |
| PL2 | `PlanScreen.kt`, a key in force: seats, items, AI, keys held (`PL02`) | `PlanPage.tsx`, a key in force: seats, items, AI, keys held (`PL02`) | = | none | — |
| PL3 | `PlanScreen.kt`, in grace (`PL03`) | `PlanPage.tsx`, in grace (`PL03`) | = | none | — |
| PL4 | `PlanScreen.kt`, lapsed (`PL04`) | `PlanPage.tsx`, lapsed (`PL04`) | = | none | — |
| PL5 | `PlanScreen.kt`, over the item limit (`PL05`) | `PlanPage.tsx`, over the item limit (`PL05`) | = | none | — |
| PL6 | `PlanScreen.kt` key form, each key refusal (`PL06`) | `KeyForm.tsx`, each key refusal (`PL06`) | = | none | — |
| PL7 | `PlanScreen.kt`, the inline confirmation and the hold (`PL07`) | `HeldKeys.tsx`, the removal confirmation (`PL07`) | gesture | none | `intentional: this app has no dialogs; a destructive action is a hold (row E5)` |
| PL8 | `PlanScreen.kt`, instance mode (`PL08`) | `PlanPage.tsx`, instance mode (`PL08`) | = | none | — |
| PL9 | Settings' **Plan** group (`PlanBlock.kt`) and the **About** row (`SettingsScreen.kt`) (`PL09`) | `PlanCard.tsx` on the account page (`PL09`) | location | none | `intentional: the web has no About screen (row S12), so the account page carries the About line` |
| PL10 | `ErrorBanner.kt` for a `PlanRefused`, and the error lines of Trash, Settings, Members, Inventories, SignIn (`PL10`) | `ErrorBanner` → `PlanNotice` on every write (`PL10`) | `content`: the app shows the API code where the web shows the request id (row E1) | none | `intentional` |
| PL11 | `AiCopy.aiCounter` on the draft form, **Ask** and the Settings AI block (`PL11`) | `aiCounter` beside **Ask**, **AI draft from photo** and on the AI card (`PL11`, `PL16`) | = | none | — |
| PL12 | `InventoriesViewModel.kt` `withError(…, PlanContext.JOIN)` — the joiner's seat sentence on the inventories screen, no link (`InventoriesViewModelTest`) | `PlanNotice` on **Join this inventory** — the seat sentence, no link (`PL12`) | = | none | — |
| PL13 | `SignInViewModel.kt` `PlanContext.REGISTER` — the registrant's seat sentence under **Create account**, no link (`SignInViewModelTest`) | `PlanNotice` on **Create account** with an invite — no account was created (`PL13`) | = | none | — |
| PL14 | `MembersViewModel.kt` `PlanContext.PROMOTE` — the owner's seat sentence with its numbers above the rows, no link (`MembersViewModelTest`) | `PlanNotice` on a role change — the seat sentence with its numbers (`PL14`) | = | none | — |
| PL15 | `InventoriesViewModel.kt` import → `ImportCopy.failure`: a `PlanRefused` says the plan's own sentence with its numbers, then `NOTHING_KEPT` (`InventoriesImportTest`) | `importCopy.importFailure` + `planRefusalLine` in the import panel (`PL15`) | = both clients import (updated 2026-10-02: the app has had import since this row was written); the sentence is the shared table's plan.refusal.items_import | none | — |
| PL16 | `AiCopy.aiCounter`, a lapsed plan: `AI_LAPSED` inside an inventory and `AI_LAPSED_ACCOUNT` on the Settings AI block (`AiCounterTest`) | `aiCounter`, a lapsed plan inside an inventory (`PL17`) and on the account card (`PL20`) | = | none | — |
| PL17 | `AiCopy.aiCounter`, every AI seat taken: `AI_SEATS_TAKEN` (`AiCounterTest`) | `aiCounter`, every AI seat taken (`PL18`) | = | none | — |
| PL18 | `AiCopy.aiCounter`, a plan that sells no AI: `AI_NOT_INCLUDED` inside an inventory and `AI_NOT_INCLUDED_ACCOUNT` on the account block (`AiCounterTest`) | `aiCounter`, a plan that sells no AI, inside an inventory (`PL19`) and on the account card (`PL21`) | = | none | — |
| PL19 | `PlanCopy.PLAN_UNAVAILABLE` / `KEY_UNAVAILABLE`, the `501` window — not captured, pinned by `PlanCopyTest`, `PlanCopyMappingTest` and `PlanSettingsTest` | `PLAN_UNAVAILABLE` / `KEY_UNAVAILABLE`, the `501` window — not captured, pinned by `PlanPage.test.tsx` and `KeyForm.test.tsx` | = | none | — |

**`not_implemented` stays on both clients** (coordinator ruling, 2026-09-22). Against this API it
never fires — API PRs 3 and 4 are deployed — but a newer client talking to an OLDER self-hosted
server (0.13.0 or earlier) still gets a `501` on `GET /me/plan`, on redeem and on release. So
`plan.page.unavailable` ("Plans are not available on this server yet.") and
`plan.key.refusal.unavailable` ("Plan keys cannot be entered on this server yet.") stay in the
wording table, the web answers them (row PL19), and Android mirrors them rather than treating a
`501` as a generic failure.

## Find by photo — `FindPanel.kt` ↔ `ui/web/src/ai/FindByPhoto.tsx`

Issue #342. The wording both clients print is decided question 1 of
`docs/superpowers/plans/2026-09-22-find-by-photo.md` — fourteen entries, one stable id each, in
`ui/web/src/ai/copy.ts` and asserted there character for character. Android maps onto those ids in
`app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` (PR F4) and writes no wording of its
own; `AiCopyMappingTest::every_word_of_finding_by_photo_is_the_web_s_word` asserts all fourteen against
the web's strings, and the spending map is now FIVE entries on both clients.

The captures are `find-by-photo.md` (web, `FP01`–`FP06`) and `find-by-photo-android.md` (Android, the
same six rows). A row closes when both columns are filled and the strings are `=`; where the two differ
the row says why, and stays, because a later edit to either side has to be noticed.

The web captures are `docs/superpowers/specs/web-parity-shots/find-by-photo.md`, `FP01`–`FP06`,
light and dark. What each shows, and the rule behind it:

| Shot | Surface | The rule it records |
|---|---|---|
| `FP01` | Look up, the **AI photo** option and its hint | The option exists only where `GET /server` says `ai.find` and only inside an inventory: `/scan` has none to match against. |
| `FP02` | the find working | One action, its own label as the progress, disabled while it is in flight. |
| `FP03` | `sure` | ONE item is named — **Looks like: …** — and the rest are behind **Not it?**, which is the API's decision and never the client's. |
| `FP04` | not sure | **Could be one of these**, in the API's order, with the list named and no claim about any row. The `score` is drawn nowhere. |
| `FP05` | nothing | **Nothing you have matches**, and the drafted NAME in the body so the reader can tell a bad photograph from a missing item. |
| `FP06` | a refusal | A plan's refusal is the plan's own sentence with **See your plan**, in `PlanNotice`, where the action is — an explanation, not a failure. |

**Create it from this photo** is in all three answer states and spends nothing: the draft came back
with the answer and travels in the router's `state`; the photograph travels in memory
(`ui/web/src/ai/photoHandoff.ts`). Neither is asked of the provider a second time (MF9), and the same
is true on Android through `FindHandoff` (MF11).

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| FP1 | **AI photo** on the look-up panel, under **Look up** and **Scan a QR code**, with `FIND_HINT` beneath (`FP01`) | **AI photo** under the tag form on `/inv/{inv}/lookup`, with `FIND_HINT` beneath (`FP01`) | `surface`: the app's look-up is an overlay of Home, the web's is a route | none | `intentional: row R1's shape — the app has no look-up page, and the panel is where a tag is typed on this client` |
| FP2 | absent on the Home strip outside an inventory: `LookupPanel` is only ever composed inside one | absent on `/scan`, which has no inventory to match against | = | none | — |
| FP3 | composed only when `caps.aiFind` (`LookupPanelTest`, MF12) | composed only when `ai.find` (`LookupView.test.tsx`, MF10) | = | none | — |
| FP4 | the camera `DraftScreen` already uses — `CameraPreview` + the platform `ImageSource` + `compressForUpload` (`FP02`) | `ImagePicker`, the create form's own resize (`FP02`) | `gesture`: the app opens a viewfinder, the browser opens a file picker | none | `intentional: a phone has a camera and a desktop browser does not; both send the same compressed JPEG` |
| FP5 | `DraftAiBlock` with `FIND_OPTION` / `FIND_WORKING`, the counter and the model note beneath (`FP02`) | `AiAction` with the same two labels and the same note line (`FP02`) | = | none | — |
| FP6 | `sure`: `FIND_TITLE`, `findSure(name)`, one `LocateRow`, the rest composed only when **Not it?** is open (`FP03`) | `sure`: the same, the rest rendered only when the disclosure is open (`FP03`) | = | none | — |
| FP7 | not sure: `FIND_MAYBE`, every candidate in the API's order, the list named `FIND_LIST_LABEL` through `contentDescription`, `score` drawn nowhere (`FP04`) | not sure: the same, the list named through `aria-label` (`FP04`) | = | none | — |
| FP8 | `matched: words` adds `FIND_WORDS_NOTE` under the heading (`FindPanelTest`) | the same (`FindByPhoto.test.tsx`) | = | none | — |
| FP9 | nothing: `EmptyState(FIND_NONE_TITLE, findNoneBody(name))` (`FP05`) | nothing: `EmptyState` with the same two strings (`FP05`) | = | none | — |
| FP10 | the result row is `LocateRow` with the server's own `path` — the row Home and the meaning section already draw | the row `LookupView` draws for a cross-inventory match, extracted as `CandidateRow` | = (both are the client's existing mixed-location row) | none | — |
| FP11 | **Create it from this photo** in all three, `state.canWrite` only; the draft AND the photograph go through `FindHandoff`, an in-memory slot read once, and `DraftRoute.fromFind` is a BOOLEAN (`FindViewModelTest`, `FindPanelTest`) | the same three states, `canWrite` only; the draft in the router's `state`, the photograph in `photoHandoff.ts` | `mechanism`: Android has no URL to carry a hand-off and uses a route seed plus one in-memory slot | none | `intentional: a typed Navigation argument is written to saved state, which is exactly where a photograph must not go (FindPhotoNotKeptTest, MF13's twin)` |
| FP12 | a plan refusal is `ErrorBanner` on a `PlanRefused` where the action is — the plan's sentence, the wire code, **See your plan**, no Retry (`FP06`) | a plan refusal is `PlanNotice` where the action is — the plan's sentence, **See your plan**, the request id (`FP06`) | `content`: the app shows the API code where the web shows the request id | none | `intentional: row E1, unchanged` |
| FP13 | every other failure, the `501` window included, is `AiCopy.noticeForFind` → `FIND_FAILED`, one line with its wire code beside it | `findFailureLine` → `FIND_FAILED`, one line | = | none | — |
| FP14 | the app asks for the camera permission when the surface opens, and the surface is an overlay with a scrim and a `BackHandler` | the web has neither | `platform` | none | `intentional: rows I2 and R5's shape — permissions and Back are Android's, and a browser has no equivalent to ask for` |

## Where does this belong? — `DraftScreen.kt` (`PlaceRow`, `PlacePicker`) ↔ `ui/web/src/routes/items/NewPage.tsx` (`PlaceField`, `ItemPicker`)

Issue #374. The wording is decided question 1 of `docs/superpowers/plans/2026-09-25-where-does-this-belong.md`,
in `ui/web/src/routes/items/placeCopy.ts`; Android maps onto it in `vm/Placement.kt` (`PlaceCopyMappingTest`).
Captures `WB01`–`WB04`, both clients, both schemes (`web-parity-shots/placement.md`).

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| WB-1 | **Goes in** row under *Description* on the draft form | **Goes in** row first in *Where and how many* | `intentional: Android's draft form has no *Where and how many* section (no quantity or number control there, row C10), so the row sits under the field it is computed from` | — | 12, 16 |
| WB-2 | the row is not drawn for a place given at open | the same | = | — | 12, 16 |
| WB-3 | in-screen picker, select then confirm | `ItemPicker` modal, select then confirm | intentional: Maestro reaches one Compose root, the web has a dialog | — | 12, 16 |
| WB-4 | the picker opens on the top level's rows | the picker opens on the flat listing | intentional: the web's picker is a search over the flat listing (row B12) | — | 12, 15 |
| WB-5 | the reason line, polite live region | the same | = | — | 12, 16 |
| WB-6 | asks after 500 ms, 3 characters | the same | = | — | 11, 15 |
| WB-7 | one like in the singular: *The thing most like this is in it* | the same | = | — | 18 |

## Duplicate detection — `DraftScreen.kt` (`DuplicateRow`) / `ItemScreen.kt` (`ItemAddedLine`) ↔ `ui/web/src/routes/items/DuplicateHints.tsx` (`DuplicateHints`, `AddedLine`)

Issue #378. The wording is decided question 1 of `docs/superpowers/plans/2026-10-01-duplicate-detection.md`,
in `ui/web/src/routes/items/duplicateCopy.ts`; Android maps onto it in `vm/Duplicates.kt` (`DuplicateCopyMappingTest`).
Captures `DU01`–`DU04`, both clients, both schemes (`web-parity-shots/duplicates.md`).

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| DU01 | `DuplicateRow` for a `tag` match: *You already have this:*, where, **Open**, ✕, no **Add** | `DuplicateHints` row, the same | intentional: Android puts **Open** / **Add** on a second line (phone width); the web keeps one row | — | 12, 15 |
| DU02 | `DuplicateRow` for a `barcode` match: *You already have one of these:*, **Add 1 to it** | the same | = | — | 12, 15 |
| DU03 | `DuplicateRow` for a `name` match: *You may already have this:*, **Add 1 to it** | the same; the actions never shrink (`flex: none`, P5) | = | — | 12, 15, 17 |
| DU04 | `ItemAddedLine` under the name: *Added to Bohrmaschine*, **Undo** | `AddedLine` under the name, the same | = | — | 12, 15 |
| DU-5 | **Open** pushes the item over the draft (its view model survives) | **Open** is a new tab (`target="_blank"`, `rel="noopener"`) | intentional: a tab keeps the form on the web; the back stack keeps it on Android | — | 12, 15 |
| DU-6 | asks after 500 ms for words, at once for tags; any failure is no hint | the same | = | — | 11, 15 |

## Home quick-create placement — `HomeScreen.kt` create panel (`HomeViewModel`, #468) ↔ `ui/web/src/routes/items/NewPage.tsx`

The #374 rule on Home's panel (#468): the same `POST /placement`, the same words (`PlaceCopy`), the same pin.
Added 2026-10-02.

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| HQ-1 | The panel's **Goes in** line under Name + Number, with the reason line (`HomePlacementTest`) | The web has no quick-create; **New item** opens the full form, whose **Goes in** row is WB-1 | surface | none | `intentional: the web's create is the whole form (row C1)` |
| HQ-2 | A FAILED ask is **Top level** with no reason line, never the previous words' place (`HomePlacementTest.a_failed_ask_falls_back_to_top_level`, `DraftPlacementTest` likewise) | The same (`usePlacement.test.tsx`, "a failed ask after an answer leaves no suggestion") | = (parity #8, ruled 2026-10-02) | none | — |
| HQ-3 | A pick or **Cancel** forgets the suggestion; the panel closed takes none | A pick pins the place (WB-3) | = | none | — |

## Label printers — `print/` (`AutoPrint`, `PrintSurfaces.kt`, `LabelsScreen.kt`) ↔ `ui/web/src/routes/printers/`, `ui/web/src/routes/labels/`

#420. The wording is `printCopy.ts`; Android's `PrintCopy` maps onto it (`PrintCopyMappingTest`). Added 2026-10-02.

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| LP-1 | **Print label** switch in the create forms, only with a printer (`PrintLabelSwitch`) | The same on **New item** | = | none | — |
| LP-2 | The note on the item: sent / waiting / `Label not printed: <reason>` with **Print again** (`ItemPrintNote`) | `PrintNote.tsx` | = | none | — |
| LP-3 | **Print again** asks the failed job's printer; a refused one replaces the note (`AutoPrintTest.print_again_goes_to_the_failed_jobs_printer`) | The same (`PrintNote.test.tsx`) | = (parity #6, 2026-10-02; the web's refused Print again used to say nothing) | none | — |
| LP-4 | A refusal reads the shared reason table, `Label not printed: unknown` without a reason, never the server's message (`AutoPrint.refusal`) | `printCopy.refusal` | = (parity #6) | none | — |
| LP-5 | Labels sheet: opening it mints nothing; **Make 1 label** / **Make N labels** first, then **Print** (`LabelsViewModelTest`) | `LabelsPage.tsx` `started` | = (parity #2) | none | — |
| LP-6 | **Print labels for contents** for an editor only (`PrintContents`) | `LabelsPage.tsx` answers a viewer "Viewer in this inventory" | = the gate; the app hides the entry where the web explains at the destination | none | `intentional: the app has no route a viewer can reach the sheet by` |
| LP-7 | **Send to**: a printer chooser when there is more than one, the first refusal stops the run, `label_too_small` says `TOO_SMALL` (`LabelsSendToTest`) | `SendToPanel.tsx` | = (parity #5) | none | — |
| LP-8 | Settings: `Printers are set up in taldro on the web.` + **Open printer settings**, owners only (`PrintersRow`) | Printers page, owners | = (parity #9) | none | — |
| LP-9 | Printer setup, pairing, media | `PrintersPage.tsx` | surface | none | `intentional: printers are set up on the web (spec *Clients*)` |

## Receipt intake — `ReceiptScreen.kt` / `PurchaseSection.kt` / the share target ↔ `ui/web/src/routes/receipts/`, `ui/web/src/routes/items/PurchaseSection.tsx`

#377. The wording is the web's `ui/web/src/routes/receipts/receiptCopy.ts` (`RECEIPT_WORDS`); Android's `ReceiptCopy`
maps onto it id by id (`ReceiptCopyMappingTest`). Captures `RC01`–`RC05`, both clients, both schemes
(`web-parity-shots/receipts.md`). Added 2026-10-03.

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| RC01 | The review: Shop, Date, Currency, Total, **Goes in**, **Keep the receipt**, a card per ticked line, **Save n** in the thumb bar (`ReceiptBody`) | `ReceiptPage` + `ReceiptReview`, **Save n** under the list | intentional: Android's primary sits in the thumb zone | none | 16, 20 |
| RC02 | **Not added (n)** opens the lines not offered (food, deposit), each still drawn as an **Add …** checkbox with its price | `<details>` **Not added (n)**: a plain list, name · price, nothing to tick | open: Android draws the not-offered lines as rows to tick, the web as text (seen in the P5 captures) | to the adversary/parity pass | 16, 20 |
| RC03 | *The lines don't add up to the total — check the prices.* above the lines | the same | = | none | 16, 20 |
| RC04 | **Purchase** on the item: price, date, shop, *Warranty until … (from the receipt)*, **Receipt** / **Delete receipt** for editors | `PurchaseSection.tsx`, the same | = | none | 17, 22 |
| RC05 | Share → taldro → **Read receipt (AI)**; with several writable inventories **Which inventory?**, the last used preselected | **Paste the text** box and **Choose a photo or PDF** on the receipt page; no share target | surface: a browser has no share target | none | `intentional: the web takes the file or the text on its own page` |
| RC-6 | A refused share says why on Home: *Receipts aren't available on this server.*, *This server doesn't read this kind of receipt.*, *This file is too large to read.*, *This text is too long to read.*, *Only a photo, a PDF or text can be read as a receipt.*, *There is no inventory you can add to.* (`ShareRefusal`, P5) | no share target; the picker offers only what the server reads (`accept`) | intentional | none | P5 |
| RC-7 | Photos are offered only where `receipt_inputs.photo` allows (`off` on staging and prod since the calibration) | the same (`accept`) | = | none | 15, 20 |

## Voice

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| VO-1 | Voice in on **Ask**: on-device `SpeechRecognizer` (`SpeechRecogniser.android.kt`) | MISSING | surface | none | `intentional (2026-10-02, parity #4): Chrome's Web Speech recognition sends the audio to Google, against the AI spec's "no audio leaves the device"; not built until a browser offers on-device recognition` |

## Adversary pass

Every row whose **Fix** column is a bare `intentional: …` is a claim for the owner to ratify. They are listed
here rather than assumed: **H2, H3, H5, H9, H11, H18 (second clause), H19–H21, B4–B7, B12, I2, I5, I6, I8,
I13, I16, I18, I19, R2, R5, R6, R8, R11, R13, R14, R17, C1, C4, M4, T4, T6–T8, S9–S13, P4, P5, V3–V6, A3, A5,
A7, E1, E3, E5, E6.**

Below is what a fourth walk over every row, app beside browser at the same width, still finds. Each entry ends
as `intentional: <reason>` for the owner, or as an Android issue.

### Divergences the fix PRs introduced or left standing

| # | Row | What still differs | Verdict |
|---|---|---|---|
| 1 | B9 | Inside a level the app titles an empty search `"No matches"`; the web says `"Nothing matches “bolt”"` at every scope and varies only the body. | `intentional: the web has ONE list screen for both scopes, and a title that names the term is the more useful of the app's two` |
| 2 | B8 | The app's empty-level body is `"Put something in, or scan things into this box."`; the web's is `"Put something in."` | `intentional: the second clause names a scan session the browser has no counterpart for (row B11)` |
| 3 | S16 vs the shell nav | The overview's tiles now read **Everything in here**, **Inventory settings**, **People**, **Invite codes**; the shell's nav column beside them still reads **Items**, **Settings**, **Members**, **Invites**. Two names for one destination, both on screen at once. | `intentional (owner ratifies): the tiles are the hub's sentences and the nav is a column of one-word section labels — but this is the one place in the pass where the web now disagrees with itself, and renaming the nav is the alternative` |
| 4 | R8 | The sheet's primary on a live hit is **Open**; the web's hit has no button, only the item's name as a link. | `intentional (owner ratifies): a second control to the place the name already goes is a second thing to read; the phone needs the 56 dp target and the mouse does not` |
| 5 | R9 | The app shows the also-elsewhere expander only when the cross-inventory answer really has one; the web offers **search everywhere** on every live hit. Since design review r2 (P1-5) the app's Look up panel has the web's **This inventory / All inventories** switch too: All asks `GET /lookup/{tag}` even when the local index holds the tag, so a hit here comes back with its expander. | `intentional: the scoped lookup is one request and does not know, and a second one on every hit is a request this bounded pass forbids` |
| 6 | I15 | The app's thumb bar is **Put things in this** + **Trash** in one row with **Move…** last; on the web **Move…** sits with the locate block and **Trash…** in a danger zone at the foot. | `intentional: no thumb zone on a mouse (row H20), and the destructive control is furthest from the reader rather than nearest` |
| 7 | T2 | The web keeps a sentence the app has nowhere: `"This list shows only the top of each group…"` | `intentional: the app's rows expand and the web's do not, so the web has to say in words what the app says by being tappable` |
| 8 | P3 | The app cycles a member's role with a chip; the web uses a select carrying the same three words. | `intentional: a select is the mouse's cycling chip (row B6)` |
| 9 | A6 | The web's revoke button carries the device's name in its `aria-label` rather than in its visible text. | `intentional: an aria-label replaces the accessible name, so the name cannot be in both; the app puts the name at 18/600 above the button, which the web does too` |
| 10 | C7 | On the web a `tag_taken` that is NOT about the number lands on the create screen's tag editor, which the app's create panel does not have. | `intentional: the web's create is the whole form (row C1), so it has a tag editor to answer` |

### Web-better, recorded as Android issues

| Row | What the web does | Issue |
|---|---|---|
| H8a | Sorted the list by Number and by Quantity, which `HomeSort` had no arm for. Closed: Home has both (#167), Browse since 2026-10-02. | [#167](https://github.com/schaurian/taldro/issues/167) (closed) |
| T7, E1 | Puts the API's `request_id` on every error banner; the app shows the code alone. | [#168](https://github.com/schaurian/taldro/issues/168) |
| T8, E6 | Answers a restore, a purge and a rename in a `role="status"` toast region; the app re-renders the row and says nothing. | [#169](https://github.com/schaurian/taldro/issues/169) |

### Rows this pass could not close

None. Every row whose **Task** column names 2, 3, 4 or 5 is closed, has a test that fails when its rule is
removed, and appears in a screenshot above.
