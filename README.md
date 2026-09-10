# taldro

Home inventory with NFC and QR tags. A Rust API and a Kotlin Multiplatform app.

- `api/` — Rust (axum, sqlx, Postgres) JSON API with an OpenAPI document
- `app/` — Kotlin Multiplatform + Compose Multiplatform app (Android first, iOS later)
- `deploy/` — Dockerfile, Helm chart, local compose
- `docs/` — design specs and implementation plans

See `docs/superpowers/specs/` for the design.
