# Duplicate detection (#378) — captures

Both clients from fixed state (web: `ui/web/scripts/duplicate-shots.mjs` against the production bundle, every API
request answered from fixtures; Android: `DuplicateShotsTest` on the emulator), light and dark. The answers are
ones `POST /inventories/{inv}/duplicates` gives since #378's P2: `tag` and `serial` lead with *You already have
this:*, `barcode` with *You already have one of these:*, `name` and `meaning` with *You may already have this:*.

| Shot | Surface |
|---|---|
| `DU01` | New item, a tag another item holds: **You already have this:** *Bohrmaschine, in Garage › Regal A*, **Open**, ✕ — no **Add** (a tag is one thing) |
| `DU02` | The same barcode: **You already have one of these:**, **Open**, **Add 1 to it**, ✕ |
| `DU03` | The same name: **You may already have this:**, **Open**, **Add 1 to it**, ✕ |
| `DU04` | After **Add 1 to it**: the existing item's screen, *Added to Bohrmaschine*, **Undo** (Android: the line alone, `ItemAddedLine`) |

On a device, flow 04 (`app/e2e/flows/04-create-item-properties.yaml`) asserts the row answered by staging for
real and **Add 1 to it** raising the quantity to 2; its `draft-duplicate` and `item-added` screenshots are the
run's evidence. **Undo** was tapped once on the emulator against staging on 2026-10-02 (run 20261002T083704Z):
the line read *e2e created … is back as it was*.

The web script also fails when any action in a row is clipped: before P5 a 1280 px window drew **Add 1 to i**.
