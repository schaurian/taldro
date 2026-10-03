# Receipt intake (#377) — captures

Both clients from fixed state (web: `ui/web/scripts/receipt-shots.mjs` against the production bundle, every API
request answered from fixtures; Android: `ReceiptShotsTest` on the emulator, composed from `ReceiptSamples`), light
and dark. `scripts/receipt-captures.sh` makes all twenty in one build-host call. The answers are ones
`POST /inventories/{inv}/ai/receipt` gives since #377's P2: two items (the drill matched to the one already in the
garage, so it attaches by default), a consumable offered but not ticked, food and a deposit not offered.

| Shot | Surface |
|---|---|
| `RC01` | The review: Shop, Date, Currency, Total, **Goes in**, **Keep the receipt**, the ticked lines with their prices, **Save 2** |
| `RC02` | The same with **Not added** open: the lines not offered — the pretzel and the deposit |
| `RC03` | Lines that do not add up: *The lines don't add up to the total — check the prices.* |
| `RC04` | An item saved from a receipt: **Purchase** — price, date, shop, *Warranty until … (from the receipt)*, **Receipt** |
| `RC05` | Web: the paste box with an order confirmation in it, before **Read with AI**. Android: the share target's **Which inventory?** |

Real runs against staging (2026-10-03, the configured provider):

- Web, a PDF invoice (`api/tests/fixtures/receipts/invoice-de.pdf`, text layer) in a throwaway inventory: read in
  2.8 s, one line (*Waschmaschine 8 kg*, 1 299,00 EUR, ElektroWelt, 28 Sep 2026), saved with the receipt kept; the
  item's purchase carried price, date, shop, *Warranty until 28 Sep 2028 (default)* and the receipt, whose document
  answered 200. Inventory deleted, the session's token revoked (sign-out, then `GET /me` 401).
- Android, flow 26 (`app/e2e/flows/26-receipt.yaml`), run `p5receipt-063506`: an order confirmation pasted from
  New item's capture stage, read (*Werkzeughandel Nord*, 1 Oct 2026, 174,97 EUR; two tools ticked, shipping left
  out), **Save 2**, and the item changed last showed its Purchase section and **Receipt**. Passed. Its first three
  runs failed after the save, not in it: Home came back with the create panel open and the list scrolled to its
  end, so row 0 of the visible rows was the oldest item; the flow now scrolls the list to its top first.
