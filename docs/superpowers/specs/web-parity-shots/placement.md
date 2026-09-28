# Where does this belong? (#374) — captures

Both clients from fixed state (web: `ui/web/scripts/placement-shots.mjs` against the production bundle;
Android: `PlaceShotsTest` on the emulator), light and dark. The answers are ones the API gives since #414:
the nearest like decides, `likes` counts the neighbours in a row in that place, `of` adds the first one
elsewhere.

| Shot | Surface |
|---|---|
| `WB01` | New item with the place pre-filled by its likes: **Goes in**, **Video cables**, its path `Garage`, *3 of the 4 things most like this are in it*, **Change** |
| `WB02` | The newest box, when nothing alike decides: **Box 13**, *The newest box in this inventory* |
| `WB03` | The picker after **Change**: **Top level**, the rows, **Garage** picked, **Put it here — Garage** |
| `WB04` | No suggestion (an inventory with no box, or an older server): **Top level** and no reason line |

On a device, flow 22 (`app/e2e/flows/22-photo-draft.yaml`) asserts the same row answered by staging for real:
the drafted TV goes in the seeded box `e2e living room` with a `likes` reason; its `draft-filled` screenshot
is the run's evidence.
