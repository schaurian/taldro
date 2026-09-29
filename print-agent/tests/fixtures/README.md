# Fixtures of the print agent

- `ql700-status-*.hex` — the 32-byte status of the owner's Brother QL-700 (USB 04f9:2042, w0), read
  on 2026-09-29 by `probe-ql-status.py` (task 15 of docs/superpowers/plans/2026-09-28-label-printers.md)
  with the roll named in the file loaded (29 mm continuous, DK-22210). Recorded, not written by hand:
  `brother.rs`'s parser is tested against what the printer actually says.
- Statuses for other media (die-cut, no media, cover open) are built in `brother.rs`'s tests from
  the recorded one by changing the documented bytes, and say so.
