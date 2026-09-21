# taldro

Home inventory for people with things in boxes. Stick a tag on the box, tap it with your phone, and
the phone shows you what is inside. Photograph a thing to catalogue it; search for it in plain
words later. Run it on your own machine, or don't.

- **Tags are addresses.** NFC stickers and printed QR labels, one per box or per thing.
- **The phone is the scanner.** Tap, scan, photograph, name. Android now; iOS is coming.
- **Yours to run.** One compose file, one database, no key and no account required.

## Run taldro yourself

You need Docker with the compose plugin, and five minutes. The container images are not published
yet, so step 3 builds them from this checkout — that one takes about fifteen minutes, and only ever
happens once.

1. **Get it.**

   ```sh
   git clone https://github.com/schaurian/taldro.git
   cd taldro/selfhost
   ```

2. **Make your settings file.** This generates a database password and a session key on your own
   machine and writes them into `.env`. Nothing is sent anywhere.

   ```sh
   ./setup.sh
   ```

3. **Build the images.** Once, and it is slow.

   ```sh
   docker compose build
   ```

4. **Start it**, and wait until every container reports healthy.

   ```sh
   docker compose up -d --wait
   ```

5. **Make your account.** Open <http://localhost:8080>, choose **Register**, and fill it in. Yours
   is the first account on this server, so it needs no invite code — and it is the only one that
   does not. Everybody after you needs a code you make under **Members → Invite**.

That is a working taldro: make an inventory, make a box, put things in it, print labels.
`docker compose down` stops it and keeps everything; `docker compose down -v` deletes the data.

### Point the app at it

The app talks to the **API** port, `8081` — not the one the browser uses.

- On the same network, over plain `http` (**from app version 0.12**): install the Android app, and
  on the sign-in screen set **Server** to `http://<the machine's address>:8081`, for example
  `http://192.168.1.50:8081`. The app asks you to confirm once that you mean to connect without
  encryption, because on that network everything between the phone and the server is readable —
  your password included. It refuses a plain `http://` address that is not on a private network.
  Earlier releases refuse plain `http` outright, so use the TLS path below until you are on 0.12.
- From anywhere, properly: give the machine two DNS names and turn on the TLS profile, which fetches
  certificates for both by itself. Then **Server** is `https://api.taldro.example.com` and nothing
  is in the clear. [docs/self-hosting.md](docs/self-hosting.md#reaching-it-from-a-phone) has the six
  lines of configuration.

Then tap a tag with the phone and the box opens.

### When it does not work

**Every button answers 403, including sign-in.** `TALDRO_PUBLIC_URL` in `.env` is not exactly what
your browser's address bar shows. It must match on scheme, host and port, with no trailing slash —
`http://localhost:8080`, not `http://127.0.0.1:8080` and not `https://…`. Fix it, then
`docker compose up -d ui`.

**You sign in, and land back on the sign-in page, with no error.** You are reaching it over plain
`http` at something other than `localhost`. The session cookie is `Secure`, and browsers refuse to
store such a cookie on a plain-`http` address that is not loopback, so the browser throws it away
and the next request arrives signed out. Use the machine running Docker, or set up TLS — taldro will
not weaken that cookie.

**The phone says it cannot reach the server.** In order: the app must be version 0.12 or later for a
plain-`http` address at all; the **Server** field must be the API port (`8081`), not `8080`; the
phone must be on the same network as the machine; and the address must be `http://` with a private
address, or `https://` with a name. From another machine on that network,
`curl http://<address>:8081/api/v1/server` answers a short JSON document when the server is
reachable.

**Somebody forgot their password, and mail is off.** There is no reset link without mail, so the
password is set again on the machine running Docker. It asks twice and shows nothing, and signs that
account out on every device:

```sh
docker compose exec api taldro set-password someone@example.test
```

Anything else: `docker compose ps` says which container is unhealthy, and `docker compose logs api`
says why. A container that refuses to start prints one line naming the setting it refused.

### More

[docs/self-hosting.md](docs/self-hosting.md) covers TLS and the phone in full, email (and how a
forgotten password is set again without it), running your own model so the AI features cost nothing
and send nothing, backups, upgrades, rolling back, and the Helm chart.

## What is in here

- `api/` — Rust (axum, sqlx, Postgres) JSON API with an OpenAPI document
- `ui/` — the web UI: a React SPA in `ui/web`, served by a Rust static server and API proxy in `ui/server`
- `app/` — Kotlin Multiplatform + Compose Multiplatform app (Android and iOS, one UI)
- `app/iosApp/` — the SwiftUI shell around one `ComposeUIViewController`; `app/iosApp/build.sh` builds it (macOS only)
- `deploy/` — the two Dockerfiles and the Helm chart
- `selfhost/` — the compose file, settings and scripts the quickstart above uses
- `docs/` — design specs, implementation plans and the strategy

## Development

```sh
mise install          # toolchains, pinned in .mise.toml
lefthook install      # rustfmt on commit, clippy and freshness checks on push
cp .env.example .env  # local settings; the API listens on 127.0.0.1:8090
mise run db           # Postgres (pgvector), Mailpit and the fake AI provider, in Docker
mise run check        # everything CI runs
```

The database is **PostgreSQL 18 with pgvector**: migration `0007` creates the extension, so a
Postgres without it fails to migrate at boot — which is why `selfhost/compose.yml` pins a pgvector
image too. `TALDRO_EMBEDDINGS=off` switches off computing and using vectors, not the column that
holds them.

The development stack in `compose.yml` and the self-hosting stack in `selfhost/compose.yml` are
separate projects on separate ports, so both can run at once.

`CLAUDE.md` has the working agreements: what to regenerate after which change, how a change reaches
staging and prod, and where secrets live. See `docs/superpowers/specs/` for the design.

## Licence

The code is open source under the [GNU AGPL-3.0](LICENSE): run it, change it, host it yourself; if you offer it
as a service, publish your changes. Any AI models taldro trains are not part of this repository and are
proprietary — *code open, models proprietary*. The name "taldro", the logo and the official builds belong to the
project owner. See [CONTRIBUTING.md](CONTRIBUTING.md) and the plan in `docs/strategy/`.
