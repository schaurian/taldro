# taldro

Inventory for a home or a small business, built around NFC and QR tags: stick a tag on the box,
tap it with your phone, and the phone shows you what is inside. A photograph drafts the item for
you, a photograph finds it again later, and a label printer beside you prints each tag as you save.

<p>
  <img src="docs/superpowers/specs/web-parity-shots/B01-web-light.png" alt="A box on the web: its things, their numbers and tags" width="180">
  <img src="docs/brand/screenshots/android-draft-light.png" alt="Android: an item drafted from a photograph" width="180">
  <img src="docs/superpowers/specs/web-parity-shots/FP03-android-light.png" alt="Android: finding an item by photographing it" width="180">
  <img src="docs/brand/screenshots/web-labels-light.png" alt="The web: a sheet of QR labels ready to print" width="400">
</p>

The web and Android today, iOS from the same code to follow, all on one API you can run yourself.
The Android app is the APK on the [latest release](https://github.com/schaurian/taldro/releases/latest)
until it is in Google Play.

## What it does

- **Items in boxes, boxes in boxes.** Every thing has a number, a photo, properties and a place;
  a box is a thing with things inside, as deep as your shelves go.
- **NFC and QR tags.** Tap or scan a tag and the box opens, on the phone or in the browser.
- **Label printers.** QR labels on an A4 sheet from the web, or straight to a label printer next to
  you through a small print agent ([docs/printing.md](docs/printing.md)).
- **Drafts from a photo.** Photograph a thing and the AI fills in the name, description and
  properties for you to check.
- **Find by photo.** Photograph a thing you are holding and taldro tells you whether you already
  have it, and where.
- **Where does this belong.** A new item is offered the box its likes already live in.
- **Duplicate hints.** New item says when you are about to add something you already have.
- **Search by meaning, and ask.** "Cordless screwdriver" finds the drill; "where are the
  Christmas lights?" gets an answer with the box. Search runs on your server, with no provider.
- **Import and export.** The whole inventory, photographs included, as one archive you can take
  elsewhere or restore.
- **Members and invites.** Share an inventory; each member is an owner, an editor or a viewer.
- **No paid plans.** taldro is open source and self-hosted: every feature, no item limit, no
  licence key. AI uses your own provider or model, and you decide whether it is capped.

The AI features run against Anthropic or any OpenAI-compatible endpoint, including a model on your
own hardware; without one, everything else works.

## Run taldro yourself

You need Docker with the compose plugin, and about five minutes plus one image build. The container
images are not published yet, so step 3 builds them from this checkout: about seven minutes on an
8-core desktop, longer on a small machine, and only ever once. Measured from a clean clone on
2026-10-02: 7 minutes 2 seconds to a signed-in first account, 6½ of them the build.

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

3. **Build the images.** Once, and it is the slow step.

   ```sh
   docker compose build
   ```

4. **Start it**, and wait until every container reports healthy.

   ```sh
   docker compose up -d --wait
   ```

   If it stops with `address already in use`, something on this machine already has port `8080`
   or `8081`: see *When it does not work* below.

5. **Make your account.** Open <http://localhost:8080/register> (or **Create an account** under
   the sign-in form) and fill it in. Leave **Invite code** empty: yours is the first account on
   this server, so it needs none — and it is the only one that does not. Everybody after you needs
   a code you make under **Invite codes** in the inventory's menu.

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

**`failed to bind host port … address already in use`.** Another program on this machine already
listens on `8080` (the web UI) or `8081` (the API). Pick free ports in `.env` and run
`docker compose up -d --wait` again:

```sh
TALDRO_UI_PORT=8180
TALDRO_PUBLIC_URL=http://localhost:8180   # must follow TALDRO_UI_PORT, see the next entry
TALDRO_API_PORT=8181
```

Moving only the API port needs nothing else; the app's **Server** field then names the new one.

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

- [docs/self-hosting.md](docs/self-hosting.md): TLS and the phone in full, email (and setting a
  forgotten password again without it), AI providers and your own model, memory, backups,
  upgrades, rolling back, and the Helm chart.
- [docs/printing.md](docs/printing.md): label printers, CUPS and the print agent.
- The API: every route is in [api/openapi.json](api/openapi.json), and a running server shows it
  at `/docs` on the API port (`http://localhost:8081/docs` here).

## What is in here

- `api/` — Rust (axum, sqlx, Postgres) JSON API with an OpenAPI document
- `ui/` — the web UI: a React SPA in `ui/web`, served by a Rust static server and API proxy in `ui/server`
- `app/` — Kotlin Multiplatform + Compose Multiplatform app (Android and iOS, one UI)
- `app/iosApp/` — the SwiftUI shell around one `ComposeUIViewController`; `app/iosApp/build.sh` builds it (macOS only)
- `deploy/` — the two Dockerfiles and the Helm chart
- `selfhost/` — the compose file, settings and scripts the quickstart above uses
- `docs/` — design specs, implementation plans, and the strategy history (`docs/strategy/`, superseded:
  there are no paid plans)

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

## Contributing

Pull requests are welcome; [CONTRIBUTING.md](CONTRIBUTING.md) has the setup, how to run the tests,
the ground rules and the copyright assignment. For anything bigger than a fix, open an issue first.
Everyone follows the [Code of Conduct](CODE_OF_CONDUCT.md).

**Looking for a first contribution?**

- Issues labelled [`good first issue`](https://github.com/schaurian/taldro/labels/good%20first%20issue)
  are small and self-contained; [`help wanted`](https://github.com/schaurian/taldro/labels/help%20wanted)
  are bigger ones nobody has taken.
- Self-host it with the steps above and report what tripped you up: every rough edge in the
  quickstart is a bug.
- Docs fixes count: `docs/self-hosting.md` and `docs/printing.md` are read by every new operator.

## Security

Please report vulnerabilities privately, never in a public issue: [SECURITY.md](SECURITY.md) says
how.

## Licence

The code is open source under the [GNU AGPL-3.0](LICENSE): run it, change it, host it yourself; if
you offer it as a service, publish your changes. The name "taldro", the logo and the official builds
belong to the project owner.
