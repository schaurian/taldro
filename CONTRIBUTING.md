# Contributing to taldro

taldro is an inventory app for things with tags on them: tap the box, photograph the thing, run it yourself.
The code is open source under the AGPL-3.0; the plan behind it is in `docs/strategy/`.

## Ground rules

- **Every change is a pull request** with a conventional title (`feat(app): …`, `fix(api): …`, `docs: …`) and green
  checks. Nothing is pushed to `main` directly; PRs are squash-merged.
- **Every rule ships with a test that fails when the rule is removed.** Say in the PR which change you made to see
  the test fail. A test that cannot fail is not a test.
- **Android, web and iOS follow the same design and wording.** A capability the API has must be reachable from every
  client; a string that exists on one client exists on the others.
- **Server settings are environment variables.** There is no admin UI and none is planned.
- **Never commit secrets.** `.env` files are ignored for a reason.
- API changes: `cargo fmt`, `cargo clippy --all-targets -- -D warnings`, `cargo sqlx prepare` when a query changes,
  `mise run api:openapi` when a handler or DTO changes (commit the regenerated document and both generated clients).
- App changes: `mise run app:check`. Web changes: `mise run ui:check`. Chart changes: `mise run chart:lint`.

## Getting started

`mise install` sets up the toolchain; `mise run` lists the tasks. The API needs PostgreSQL (`compose.yml`); the
Android app builds with the pinned JDK and SDK; the web app is a Vite project under `ui/web`.

Small, focused PRs are reviewed fastest. If you are unsure whether something fits, open an issue first; the
`roadmap` label shows what is planned and `docs/strategy/2026-09-17-plan.md` says what is deliberately not.

## Copyright assignment

By submitting a contribution to this project, you agree to assign the copyright of your contribution to the
project owner. This allows the project to be relicensed under different terms in the future if needed (including
permissive or commercial licenses). Until then your contribution is published under the AGPL-3.0, like the rest of
the code.

If you do not agree to these terms, please do not submit contributions.

The name "taldro", the logo and the official builds are not covered by the code licence.
