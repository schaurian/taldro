# taldro

Home inventory with NFC and QR tags. A Rust API and a Kotlin Multiplatform app.

- `api/` — Rust (axum, sqlx, Postgres) JSON API with an OpenAPI document
- `app/` — Kotlin Multiplatform + Compose Multiplatform app (Android and iOS, one Compose Multiplatform UI)
- `app/iosApp/` — the SwiftUI shell around one `ComposeUIViewController`; `app/iosApp/build.sh` builds it (macOS only)
- `deploy/` — Dockerfile, Helm chart, local compose
- `docs/` — design specs and implementation plans

See `docs/superpowers/specs/` for the design.

## Development

```sh
mise install          # toolchains, pinned in .mise.toml
lefthook install      # rustfmt on commit, clippy and freshness checks on push
cp .env.example .env  # local settings; the API listens on 127.0.0.1:8090
mise run db           # Postgres (pgvector) and Mailpit in Docker
mise run check        # everything CI runs
```

The database is **PostgreSQL 18 with pgvector**: migration `0007` creates the extension, so a
Postgres without it fails to migrate at boot. `TALDRO_EMBEDDINGS=off` switches off computing and
using vectors, not the column that holds them.

`CLAUDE.md` has the working agreements: what to regenerate after which change, how a
change reaches staging and prod, and where secrets live.

## Licence

The code is open source under the [GNU AGPL-3.0](LICENSE): run it, change it, host it yourself; if you offer it
as a service, publish your changes. Any AI models taldro trains are not part of this repository and are
proprietary — *code open, models proprietary*. The name "taldro", the logo and the official builds belong to the
project owner. See [CONTRIBUTING.md](CONTRIBUTING.md) and the plan in `docs/strategy/`.
