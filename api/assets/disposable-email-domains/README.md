# Disposable email domains

`blocklist.conf` is vendored unchanged from
<https://github.com/disposable-email-domains/disposable-email-domains>
(`disposable_email_blocklist.conf`), released under CC0 1.0 (`LICENSE`, copied from the same commit).

- Source commit: `aa6cbc8922833cbf384e3204fba01bb2ad6d8177` (fetched 2026-10-16)

The API compiles it in (`api/src/auth/disposable.rs`). An open server
(`TALDRO_REGISTRATION=open`) refuses a registration whose address is at one of these domains or a
subdomain of one, unless `TALDRO_BLOCK_DISPOSABLE_EMAIL=false`.

## Updating

`scripts/update-disposable-domains.sh` fetches the list at the upstream `main` head, checks every
line is a bare lowercase domain, and rewrites `blocklist.conf`, `LICENSE` and the commit line
above. Run it about once a month (and before a release that opens a server), then open a
`chore(api): refresh the disposable email domain list` PR.
