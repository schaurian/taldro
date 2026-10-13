# Any code as a tag, and printable QR labels

Design, 2026-09-16. Roadmap issue #144. Architectural: touches the scanner, the tag model's payloads, a new label
renderer on both clients and a web route.

## Decisions (owner, 2026-09-16)
- **Any scannable code can be linked** to an item as its tag: QR, Data Matrix, Aztec, PDF417, EAN-8/13, UPC-A/E,
  Code 39/93/128, ITF, Codabar. A product barcode identifies the product, not the object: the second object with
  the same barcode gets `409 tag_taken`, which the sheet already explains.
- **Generated codes carry a link:** `https://<public ui url>/t/<tag>`. A phone camera opens the web app on that
  item (after login); the apps recognise the link form and treat it as a scan of `<tag>`.
- **Label:** 25 × 25 mm square, QR with quiet zone, the item number underneath, the name in one small line.

## Scanning
- Android: `ZxingCodeScanner` reads every format below with zxing on the device (it was ML Kit's
  `FORMAT_ALL_FORMATS` until the owner dropped ML Kit on 2026-10-13; UPC-A reads as its 13-digit EAN-13, as on iOS). iOS later:
  `AVCaptureMetadataOutput` with the equivalent list.
- **Payload normalisation**, one function in the shared module (`scan/CodePayload.kt`), used by camera and NFC:
  1. trim; 2. if it is a taldro link (`<any of the configured public UI origins>/t/<tag>`) → `tag`; 3. if it is any
  other URL → keep the full URL as the tag (a QR on a product box is still a stable identifier); 4. else the raw
  string. The result must satisfy the API's tag rules (`api/src/items/tags.rs`: length and charset); a payload that
  cannot be a tag shows *"This code can't be used as a tag"* instead of a server error.
- NFC unchanged (the UID or NDEF text is the payload; an NDEF URL goes through the same normalisation, so an NFC
  sticker written with the link form behaves exactly like a printed QR).

## Fresh tags for printing
- `POST /inventories/{inv}/items/{id}/tags/generate` → `201 { tag }`: allocates a tag `tt-<16 lowercase base32
  chars>` (prefix marks it as taldro-generated), stores it on the item as a normal tag (max-tags rule applies), and
  returns it. Idempotent per item: if a generated tag already exists on the item, that one is returned.
- The label QR encodes `<TALDRO_PUBLIC_UI_URL>/t/<tag>` (the API knows the origin from #140); the label text shows
  the item number (or the name when numbering is off).

## Web
- Route `/t/<tag>`: requires a session; resolves through `GET /lookup/{tag}` (cross-inventory) and opens the item;
  unknown tag → the existing "not found" page with a *Create item with this tag* action.
- Route `/labels?items=<ids>`: the label sheet, print-ready with `@media print`, exact millimetres, A4 grid for 25 mm
  square stock; a small block for margins/columns/rows with a default that matches common 7 × 10 sheets, and a
  *start at label N* field so a partly used sheet is not wasted. Entry points: an item's menu (*Print label*), pick
  mode in Browse (*Print labels*), a box's menu (*Print labels for contents*).

## Android
- The same label model rendered natively: a shared composable (`ui/labels/LabelSheet.kt`) draws the labels; QR
  bitmaps from a Kotlin Multiplatform QR encoder (pure Kotlin, no platform dependency); output via Android's
  `PrintManager` as a PDF sized A4 with the same grid. Same three entry points as the web.
- Camera mode gains a *format* readout in the debug overlay only (which code type was read), no user-facing change.

## Testing
- Unit: every payload form in `CodePayload` (link with and without trailing slash, other URL, EAN digits, whitespace,
  over-long string); generated tag format and idempotency; the QR encoder's output decodes back to the link (zxing in
  the test).
- API: `generate` allocates once, respects the tag limit, `404` for an outsider; `lookup` finds generated tags.
- Web: the sheet renders exactly N labels at 25 mm in a print media query test (jsdom cannot print; a Playwright
  print-to-PDF test in CI measures the PDF's page count and a label's bounding box).
- Android e2e: `19-print-labels` renders the PDF for two items, the harness rasterises page 1 and decodes both QR codes
  with zxing, then scans one of them in camera mode from a scene image → the item opens. `20-scan-barcode`: a scene
  image with an EAN-13 → resolve sheet offers *Create item with this tag*.

## Rollout
Scanner + normalisation first (small, both clients), then the API `generate` endpoint, then the web sheet, then
Android printing. Each its own PR; one release at the end.
