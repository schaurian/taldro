# Contributing to taldro

taldro is an inventory app for things with tags on them: tap the box, photograph the thing, run it yourself.
It is open source under the AGPL-3.0 and self-hosted only: there are no paid plans, no licence keys and no
hosted tier to protect, so every feature belongs in this repository.

Everyone taking part follows the [Code of Conduct](CODE_OF_CONDUCT.md). Security problems go through
[SECURITY.md](SECURITY.md), never a public issue.

## Where to start

- **Issues labelled [`good first issue`](https://github.com/schaurian/taldro/labels/good%20first%20issue)** are
  small and self-contained; [`help wanted`](https://github.com/schaurian/taldro/labels/help%20wanted) are bigger
  ones nobody is working on. Say in the issue that you are taking one, so two people do not.
- **A bug you hit while self-hosting** is the best first contribution there is: the bug form asks for what the
  fix needs.
- **Anything bigger than a fix: open an issue first.** Small, focused PRs are reviewed fastest.

## Building it on your machine

You need [mise](https://mise.jdx.dev), Docker with the compose plugin, and git. The toolchains are pinned in
`.mise.toml`; the project is developed on Linux, and the iOS app needs macOS and Xcode.

```sh
mise install          # Rust, Node, the JDK and the linters, at the pinned versions
lefthook install      # rustfmt on commit, clippy and freshness checks on push
cp .env.example .env  # local settings; the API listens on 127.0.0.1:8090
mise run db           # Postgres (pgvector), Mailpit and the fake AI provider, in Docker
mise run api          # the API
mise run ui:web       # build the web app into ui/web/dist
mise run ui           # serve it on 127.0.0.1:8091, against the API
```

`mise run` lists every task. The Android app builds with `mise run app:build` and needs an Android SDK in
`ANDROID_HOME` (default `~/Android/Sdk`, which `mise install` does not set up); the iOS app builds with
`mise run app:ios:build` on macOS.

## Running the tests

| What you changed | Run |
|---|---|
| API (`api/`) | `mise run api:test` and `mise run api:lint` |
| Web (`ui/`) | `mise run ui:check` |
| App (`app/`) | `mise run app:check` |
| Helm chart (`deploy/helm/`) | `mise run chart:lint` |
| Print agent (`print-agent/`) | `mise run agent:test` and `mise run agent:lint` |
| Self-hosting stack (`selfhost/`) | `mise run selfhost:test` |
| Everything CI runs | `mise run check` |

The API tests need the database from `mise run db` (`DATABASE_URL` in `.env`). The end-to-end flows
(`mise run app:e2e`) need an Android emulator; you do not have to run them yourself.

**What CI runs on your pull request.** A pull request from a fork runs `ci-fork.yml` on GitHub-hosted machines:
the PR title check, the web app's lint, typecheck and tests, and the API's and print agent's format and clippy
checks (plus the print agent's tests). The database tests, the app and the emulator flows run on the project's
own runners, which never run a fork's code directly: a maintainer runs the full CI by pushing your change to a
branch of this repository. So please run the tests for what you changed locally before asking for review.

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

## Copyright assignment

taldro has no separate CLA to sign; this section is the agreement, and opening a pull request accepts it.

By submitting a contribution to this project, you agree to assign the copyright of your contribution to the
project owner. This allows the project to be relicensed under different terms in the future if needed (including
permissive or commercial licenses). Until then your contribution is published under the AGPL-3.0, like the rest of
the code.

If you do not agree to these terms, please do not submit contributions.

The name "taldro", the logo and the official builds are not covered by the code licence.
