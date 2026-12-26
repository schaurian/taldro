# Running taldro yourself

The five-minute version is in [README.md](../README.md), under *Run taldro yourself*. This is
everything that did not fit in five steps: reaching it from a phone, what needs TLS and what does
not, your own model, backups, upgrades, and the Helm chart.

taldro is open source and self-hosted only; there are no paid plans. There is no key, no licence check
and no crippled free path: a household running it at home gets every feature the code has, and if
you plug in your own model you get the AI features too.

## The two addresses

A taldro install answers on two ports, and they are not interchangeable.

| | What it is | Who talks to it | Default |
|---|---|---|---|
| **web UI** | the pages, plus a proxy that holds your session | your browser | `8080` |
| **API** | the JSON API | the Android and iOS apps, and scripts | `8081` |

The browser never talks to the API port. It talks to the web UI, which keeps your token in a
sealed, `HttpOnly` cookie the page itself cannot read, and refuses any request that did not come
from its own address. The apps never talk to the web UI: they carry a token of their own and send
no `Origin` header, which that refusal would reject.

This is why `TALDRO_PUBLIC_URL` in `.env` must be **exactly** what your browser shows — scheme,
host and port, no trailing slash. Get it wrong and every button answers *403, request origin not
allowed*, including the one that signs you in.

## Who may make an account

`TALDRO_REGISTRATION=invite` is the default, and it means: **the first account on an empty instance
is always allowed, and it is the only one that is.** Everybody after you needs a code, which you
make under *Invite codes* in the inventory's menu. Nothing needs to be flipped after you register — the rule is "is this
instance empty", not a setting you have to remember to change.

`TALDRO_REGISTRATION=open` lets anyone who can reach the server make an account and an inventory of
their own. That is the right setting for a server on a network only you can reach. On the
internet, an open server has three guards, all on by default and all ignored under `invite`:

- `TALDRO_BLOCK_DISPOSABLE_EMAIL` (default `true`): an address at a disposable email domain, or a
  subdomain of one, is refused. The check is against a list compiled into the binary
  (`api/assets/disposable-email-domains/`, CC0); no lookup leaves the server.
- `TALDRO_SIGNUP_IP_LIMIT` (default `10/1h`): registrations per network (an IPv6 /64, an IPv4
  address), with or without mail.
- `TALDRO_SIGNUP_DAILY_CAP` (default: none; `0` is none too): at most this many self-service accounts —
  no invite code, a Home of their own — per Europe/Berlin day. The next one is told sign-ups are
  paused until midnight in Berlin. An invite code still works, and the first account of an empty
  instance is never counted.

## Email

Until `TALDRO_SMTP_HOST` is set, taldro sends nothing at all. That is a supported way to run it, and
it has one consequence worth knowing **before** you need it:

> With email off there is no reset link. New accounts are confirmed on creation, "Forgot password?"
> is not offered, and a lost password is set again by whoever runs the server, on the server.

That is one command, run beside `docker compose` like every other one here:

```sh
docker compose exec api taldro set-password someone@example.test
```

It asks for the new password twice without showing it, and signs that account out everywhere:
every browser and every phone has to sign in again, every API token stops working, and so does any
link already mailed to it. On Kubernetes, with the release named `taldro` as below, it is
`kubectl exec -it deploy/taldro -- taldro set-password someone@example.test`.

It never takes the password as an argument — an argument is visible to every process on the machine
and lands in your shell history. A script pipes it in instead, one line on standard input, with
`-T` so that standard input is not a terminal:

```sh
printf '%s\n' "$NEW_PASSWORD" | docker compose exec -T api taldro set-password someone@example.test
```

`-T` is for piped input only: typed at a terminal with `-T`, the command has no terminal of its own to
switch echo off on, so the password you type is shown on the screen, and it is asked for only once.

It can set the password of **any** account on the instance, which is why it is a command on the
server and not a button in the app: only somebody who can already reach the database can run it.

If more than one person will use the instance, or if you would rather people reset their own
passwords, set the `TALDRO_SMTP_*` block in `.env` and restart. Any relay will do — your provider's,
a free transactional account, or a box of your own — as long as it will accept mail from the address
in `TALDRO_SMTP_FROM`.

## Reminders

Each account can ask for a daily digest of warranties about to end and maintenance that is due, by
email, by [ntfy](https://ntfy.sh) push or by webhook. `TALDRO_REMINDER_CHANNELS` is the list of
channels this server offers: `email,ntfy,webhook` by default for the compose setup, `email` by
default in the Helm chart (`config.reminders.channels`), or `off` for none. Email needs the
`TALDRO_SMTP_*` block above; the digest goes out once a day after `TALDRO_REMINDER_HOUR` (UTC,
default `7`).

ntfy and webhook make the server send requests to addresses your users type in, so taldro reaches
only **public** addresses with them: loopback, private (`10/8`, `172.16/12`, `192.168/16`,
`100.64/10`, `fc00::/7`), link-local (including `169.254.169.254`) and the like are refused, also
when a name resolves to one, and redirects are not followed. If your ntfy server lives on your own
network and you trust everyone with an account, set `TALDRO_REMINDER_ALLOW_PRIVATE=on`
(`config.reminders.allowPrivate: true` in the chart).

## Reaching it from a phone

The apps talk to the API port directly. Whether that works over your network, and whether it should,
is the one part of self-hosting that genuinely needs a decision.

### The recommended path: a real name and a real certificate

Two DNS names pointing at the machine, ports 80 and 443 reachable from the internet, and Caddy in
front. Certificates are fetched and renewed with no further work.

```sh
# in .env
TALDRO_UI_HOST=taldro.example.com
TALDRO_API_HOST=api.taldro.example.com
TALDRO_ACME_EMAIL=you@example.com
TALDRO_PUBLIC_URL=https://taldro.example.com
# only Caddy should be reachable from outside
TALDRO_BIND_ADDR=127.0.0.1
```

```sh
docker compose --profile tls up -d --wait
```

Then the browser goes to `https://taldro.example.com` and the app's **Server** field is
`https://api.taldro.example.com`. Everything works from anywhere, nothing is in the clear, and the
app raises no warning. Two names rather than one because they are two different servers; a single
name cannot serve both without the browser and the app fighting over the same path.

### The honest path: your own network, no certificate

No domain, no open ports: taldro on a machine at home, reached over plain `http`.

**The browser.** It works at `http://localhost:8080` **on the machine running Docker** and nowhere
else. From another computer, at `http://192.168.1.50:8080`, you will sign in, be sent back to the
sign-in page, and get no error at all. The reason is not taldro being clever: the session cookie is
`Secure` and carries the `__Host-` prefix (`ui/server/src/session.rs`), and browsers store such a
cookie only over `https` or on a loopback address. On an `http://` LAN address the browser accepts
the response, drops the cookie, and the next request arrives signed out. taldro will not weaken that
cookie — it is what stops a page script, or a neighbouring host, taking your session — so the
browser on another machine needs TLS, and there is no way around it.

**The phone — from app version 0.12.** Point the app's **Server** field at
`http://192.168.1.50:8081` — the API port, not the web UI's. The app carries a token rather than a
cookie, so none of the browser's cookie rules apply to it. It asks you to confirm once that you mean
to connect without encryption, and it refuses a plain `http://` address that is not on a private
network, because a password sent in the clear across the internet is not a trade-off anyone should
be offered.

> Before version 0.12 the Android release build refuses plain `http` outright, at the platform
> level, so a home server on a LAN address cannot be reached from the app at all. Until you are on
> 0.12 or later, use the TLS path above.

Everything on that network can read what passes between the phone and the server: your password when
you sign in, and every photograph after that. On a home network that is your own it is a reasonable
trade; on a café's it is not.

## Label printers

A label printer next to you prints each item's label as you save it, through a small agent on a
computer beside the printer. [printing.md](printing.md) covers CUPS, the agent and pairing. The one
self-hosting setting is `TALDRO_PUBLIC_API_URL` in `.env`: the API's address as that computer
reaches it (with `--profile tls`, `https://$TALDRO_API_HOST`), which the pairing command names. On
Kubernetes it is `config.publicApiUrl`.

## AI: a provider, or your own model

The AI features — a draft from a photograph, find by photo, "where does this belong", and asking
taldro where something is — are off until `TALDRO_AI_PROVIDER` is set; everything else works
without them. There are two providers (`api/src/config.rs`):

| `TALDRO_AI_PROVIDER` | Also needs | Defaults |
|---|---|---|
| `anthropic` | `TALDRO_AI_API_KEY` | `TALDRO_AI_MODEL` is `claude-sonnet-5` |
| `openai-compatible` | `TALDRO_AI_ENDPOINT` (the full chat-completions URL) and `TALDRO_AI_MODEL` | no key unless your host wants one |

A missing companion setting refuses the start with one line naming it. With a hosted provider only
the photograph and the question travel; the inventory stays on your server.

**Your own model** costs nothing and sends nothing anywhere. `--profile ai` runs Ollama beside the
API:

```sh
docker compose --profile ai up -d --wait
docker compose exec ollama ollama pull <a vision model>
```

then uncomment these in `.env` and `docker compose up -d api`:

```sh
TALDRO_AI_PROVIDER=openai-compatible
TALDRO_AI_ENDPOINT=http://ollama:11434/v1/chat/completions
TALDRO_AI_MODEL=<the model you pulled>
```

Any other OpenAI-compatible server (llama.cpp's `llama-server`, vLLM) works the same way with its
own URL. Which model, on what hardware, at what speed and with which settings: see the
[local-model results](../ai/eval/results/2026-10-02-local-model.md). The apps label any provider
but Anthropic a *generic model* (`TALDRO_AI_GENERIC`). The comments beside the `ollama` service in
`selfhost/compose.yml` say what to add for an NVIDIA or an AMD card.

`TALDRO_AI_ACCESS=all`, the self-hosted default, lets every account use AI and counts nothing.
`TALDRO_AI_ACCESS=taste` is a cost cap for a server open to people you do not know: each confirmed
account gets `TALDRO_AI_TASTE_ACTIONS` actions (default 25) for its lifetime, and the whole server
`TALDRO_AI_TASTE_DAILY_CAP` (default 500) per UTC day. Saved conversations
are swept 30 days after their last turn; `TALDRO_AI_THREAD_RETENTION_DAYS=0` keeps them for ever.

Ask taldro can also propose changes — "move the drill to the garage" — that happen only after the
person taps **Do it**. `TALDRO_AI_ACTIONS` (`on` or `off`) switches that; it defaults to `on` for
Anthropic and `off` for a generic model, because only Anthropic's model has been measured on the
evaluation set, so turn it on for your own model only after measuring it (`ai/eval/README.md`).

### A model on your own graphics card

Two setups were measured against Claude Sonnet 5 on the same 40 photographs, through llama.cpp's
`llama-server` (Vulkan build) on AMD RX 7800 XT cards with 16 GiB each. The numbers, the misses and
the raw output are in [the local-model results](../ai/eval/results/2026-10-02-local-model.md).

| | Sonnet 5 (hosted) | Qwen3.8-27B, two cards | Qwen3.5-9B, one card |
|---|---|---|---|
| Weights | — | UD-Q6_K_XL + mmproj bf16, ~15 GB per card | Q8_0 + mmproj BF16, 10.4 GB |
| Draft: name right | 67.5 % | 65.0 % | 57.5 % |
| Find by photo: name right | 92.5 % | 87.5 % | 85.0 % |
| Draft: typical / slow (p50 / p95) | 3 / 5 s | 19 / 23 s | 8 / 11 s |

The 27B on two cards drafts about as well as Sonnet, at about 20 s a photograph. The 9B on one card
is ten points behind on names, as good on brands, and twice as fast. Both run one request at a
time (`-np 1`): a second person's draft waits for the first.

The 27B across two cards:

```sh
llama-server --jinja -ngl 99 --split-mode layer -np 1 -c 8192 -b 2048 -ub 2048 \
  -fa on --cache-type-k q8_0 --cache-type-v q8_0 \
  -m Qwen3.8-27B-UD-Q6_K_XL.gguf --mmproj mmproj-model-bf16.gguf --alias qwen-27b
```

The 9B on one card:

```sh
llama-server --jinja -ngl 99 --device Vulkan0 -np 1 -c 16384 -b 2048 -ub 2048 \
  -hf lmstudio-community/Qwen3.5-9B-GGUF:Q8_0 --alias qwen-9b
```

Keep `-ub` at 2048: a micro-batch smaller than a photograph's tokens crashes the server on the first
draft. Then, in `.env`:

```sh
TALDRO_AI_PROVIDER=openai-compatible
TALDRO_AI_ENDPOINT=http://<the GPU machine>:8080/v1/chat/completions
TALDRO_AI_MODEL=qwen-9b
TALDRO_AI_EXTRA_BODY='{"chat_template_kwargs":{"enable_thinking":false}}'
TALDRO_AI_TIMEOUT=60s
```

and `docker compose up -d api ui`.

**Thinking off.** Qwen-style models "think" before they answer unless told not to. For a draft
that buys nothing: the same names, three quarters more output, and on the 27B a third of the drafts
past the timeout. `TALDRO_AI_EXTRA_BODY` is a JSON object taldro adds to every request it sends
(`openai-compatible` only); `chat_template_kwargs` is what llama.cpp and vLLM read to switch it off
per request, and Ollama reads `think` instead:

| Server | `TALDRO_AI_EXTRA_BODY` |
|---|---|
| llama.cpp `llama-server`, vLLM | `'{"chat_template_kwargs":{"enable_thinking":false}}'` |
| Ollama | `'{"think":false}'` |

If thinking stays on anyway, taldro drops a leading `<think>…</think>` block from the answer and
never reads a `reasoning_content` field, so the draft still parses — it just takes longer. Single quotes keep the JSON literal in `.env`. Starting `llama-server` with
`--chat-template-kwargs '{"enable_thinking":false}'` does the same from the server's side. The
API refuses the variable at startup if it is not one JSON object, or if it names a member taldro
writes itself (`model`, `max_tokens`, `response_format`, `messages`).

**The timeout.** `TALDRO_AI_TIMEOUT` is how long taldro waits for one answer: `25s` by default,
anything from `1s` to `300s`. The first draft after the model loads is the slow one (26–31 s in the
measurements), so `60s` is a sensible value for a model of your own. With `openai-compatible`, a
call that times out while the server has been idle for five minutes or more (or since taldro
started) — a model still loading — is sent once more, so one draft can take up to twice the
timeout; the API's deadline for the AI requests allows for that, and so does the web UI's, which
reads the same variable from the same `.env`. In the Helm chart the values are `config.ai.timeout`
and `config.ai.extraBody`. The apps wait up to 330 s for an AI answer from version 0.19 on (older
apps give up after 30 s), so past `165s` the retry can outlast the app.

### Local AI: which model for which machine

What to run, by the hardware it runs on. Ollama tags; with llama.cpp or vLLM pick the same model
as a GGUF or safetensors build. Only the rows marked *measured* come from
[the local-model results](../ai/eval/results/2026-10-02-local-model.md) (llama.cpp, Vulkan, RX 7800
XT cards); every other speed is an estimate.

| Machine | Model | `TALDRO_AI_TIMEOUT` | Time per photograph |
|---|---|---|---|
| Mini PC, CPU only (Intel N100 class, 16 GB RAM) | `qwen3.5:2b` | `120s`–`300s` | slow: a minute or more (estimate) |
| One 8–16 GB GPU | `qwen3.5:9b` (Q4_K_M) | `60s` | about 8 s median (*measured*, 9B at Q8_0 on a 16 GB card); Q4_K_M a little faster (estimate) |
| A 24 GB+ GPU | `qwen3.8:27b` (Q4_K_M) | `60s` | about 15–20 s (estimate); the 27B at Q6 across two 16 GB cards measured ~19 s median |

The CPU tier works, but expect to wait: a draft is a minute or more, and smaller models get more
names wrong. Whatever the tier:

- **Thinking off** (the table above): it doubles the time and buys nothing for a draft.
- **Photographs are shrunk first.** `TALDRO_AI_IMAGE_MAX_EDGE` (default `1280` for
  `openai-compatible`, `off` for Anthropic) is the longest edge, in pixels, a draft or find sends;
  a larger photograph is oriented, shrunk and sent as a JPEG. A local model's time grows with the
  pixels, and the apps upload up to 2048 px. `off` sends every upload as it is; values from `256` to
  `4096` are accepted.
- **A schema the server enforces.** `TALDRO_AI_RESPONSE_FORMAT=json_schema` sends the draft's JSON
  schema as `response_format`, which llama.cpp, vLLM and Ollama turn into a grammar: a small model
  cannot drop or invent a field. The default, `json_object`, is the one every OpenAI-compatible
  server understands; turn `json_schema` on only if yours accepts it (an older server answers
  `400` to every draft). The schema stays in the prompt either way. Any other value refuses the
  start, and so does setting it with `anthropic`.
- **The bundled Ollama** (`--profile ai`) is started with `OLLAMA_KEEP_ALIVE=-1` (the model stays
  loaded, so no draft pays for loading it after a quiet spell), `OLLAMA_CONTEXT_LENGTH=16384` (room
  for a photograph and the schema) and `OLLAMA_NUM_PARALLEL=1` (one draft at a time gets all the
  compute). Each can be overridden in `.env`; `-1` keeps the model in memory for good, so set a
  duration such as `30m` if the machine needs that memory back.

## Smart search, and the memory it costs

Searching by meaning — typing "cordless screwdriver" and finding the *drill*, and the retrieval behind
"ask taldro" — needs no provider, no key and no network. It works within the language an inventory is
written in: an English "drill" does not find a German *Bohrmaschine* (the model does not bridge
languages; the AI design records why). The model is baked into the API image and runs
in the API process, so nothing leaves your machine and there is nothing to set up. It is **on by
default**.

What it costs is memory: the weights are about 449 MB on the heap, so the API container is about
**740 MiB resident** with it against about 60 MB without — give it a **1 GiB** memory limit. On a
small machine, or in the Helm chart whose default limit is 256Mi, that is the difference between a container that runs and one that is
OOM-killed at boot — the symptom is the API restarting immediately after `migrations applied`.

To hand the memory back, in `.env`:

```sh
TALDRO_EMBEDDINGS=off
```

and `docker compose up -d api`. Search and ask keep working on word matches alone: narrower, never
broken, and `GET /api/v1/server` reports `"smart_search": false` so the apps stop drawing the "by
meaning" section. The Helm chart has the same switch as `config.embeddings`, and there it defaults
to **false**, because a chart default that OOM-killed every existing install on upgrade would be
the wrong kind of surprise; an environment that turns it on raises `resources.limits.memory` to 1Gi
and `limits.cpu` to 1000m with it (see `deploy/helm/examples/staging.yaml`).

Either way the database needs **pgvector** from migration `0007` on — the bundled Postgres image
ships it, and a Postgres without it fails that migration at boot rather than quietly serving a
schema it cannot hold.

## Your privacy policy and help address

The web UI and the apps carry a **Privacy** link, a **What is sent** link beside the AI controls,
and **Help & feedback**. On your server they are yours to set, in `.env`:

```sh
TALDRO_PRIVACY_URL=https://example.org/taldro-privacy
#TALDRO_PRIVACY_AI_URL=https://example.org/taldro-privacy#ai   # defaults to the line above
#TALDRO_SUPPORT_EMAIL=you@example.org
```

then `docker compose up -d api`. Unset, there is **no** privacy link: taldro.com's policy describes
taldro.com's servers, not yours, and pointing your users at it would tell them something untrue.
**Help & feedback** then mails the taldro project, which is who can fix the software; set
`TALDRO_SUPPORT_EMAIL` to have your people write to you instead. The phone apps follow the server
they are signed in to; before one has answered, the sign-in screen links the published app's own
policy. The Helm chart's defaults are the hosted instance's; `examples/selfhost.yaml` clears them.

## No plans, no keys

taldro has no paid plans (2026-12-22): it is open source and self-hosted only. Every feature works
with nothing configured, and no inventory has an item limit. Servers that still set
`TALDRO_PLAN_KEY`, `TALDRO_PLAN_PUBKEYS` or `TALDRO_PLAN_REDEEM_LIMIT` refuse to start with a
sentence naming the variable; unset it. AI is on or off by your own provider configuration, and
whether it is capped is yours to decide (`TALDRO_AI_ACCESS`, above).

## Restoring a big archive

An import request is the archive's `inventory.json` and nothing else — **at most 12 MiB**, zipped,
which is three times what a 20 000-item inventory comes to. The photographs follow it afterwards,
one `PATCH` per item, which the app and the web do for you; an archive that still carries an
`images/` entry is refused with `422` naming it, and a body over 12 MiB is `413`. So no request on
this route is bigger than an item photograph already was, and a reverse proxy in front of taldro
needs no exception for it: the chart's ingress annotations allow 14 MiB on every route.

What the request does ask for is work. The rebuild behind it holds the one import slot, a database
connection and a transaction until it is done, so a proxy in front of taldro must let the *answer*
take minutes even though the body was small — the chart's `proxy-read-timeout` and
`proxy-send-timeout` are 620 s for that reason. And it has a limit:
**`TALDRO_IMPORT_ITEM_LIMIT` defaults to 25 000 items**, and an archive above it is refused with
`403 forbidden`, `details.reason = "plan_item_limit"` (the import's plan of work, not a paid plan),
before anything is read into the database.
`inventory.json` itself may be at most 32 MiB once unzipped, which is what 25 000 generous items
come to; a larger one is `422` and names the entry.

Twenty-five thousand is more than any household has, but if your archive really is bigger — and
it is your server and your core:

```dotenv
# in .env
TALDRO_IMPORT_ITEM_LIMIT=60000   # or 0 for no limit at all
```

Give the container enough memory before you do: the manifest is parsed whole, and the parsed
document is roughly one and a half times its JSON.

The same limit bounds what an archive may carry besides its items: at most that many retired
numbers, and at most four tags per admitted item across the whole archive (one item may still
carry a hundred). The upload itself has two minutes to arrive.

**`TALDRO_INVENTORY_LIMIT` defaults to 50** inventories owned per account, for creating one and for
importing one; over it the answer is `403 forbidden` with `details.reason = "inventory_limit"`.
`0` is no limit.

## Rate limits behind a proxy

The login, sign-up, password-reset and pairing limits count per client address. The API takes
that address from `X-Forwarded-For` only when the connection comes from a proxy listed in
**`TALDRO_TRUSTED_PROXIES`** (comma-separated CIDRs), reading the header from the right and
skipping every listed proxy; from anybody else it uses the connection's own address. The compose
file trusts Docker's networks (`172.16.0.0/12`), where the UI container and Caddy run. If your own
reverse proxy sits in front of this machine, add its address; never add `0.0.0.0/0`, which lets
every client name its own address.

## Backups

### Scheduled backups (on by default)

The API writes every inventory's export archive — the same zip **Export** gives you, photographs and
receipts included — into a directory once a day, plus a `manifest.json` naming each file, and keeps
the newest three runs (the compose default; the binary and the Helm chart keep seven):

```
backups/
  taldro-backup-20261225T030000Z/
    manifest.json
    home-0193f1c2-….zip
    garage-0193f1c5-….zip
  taldro-backup-20261224T030000Z/
  …
```

| Variable | Default (compose) | |
|---|---|---|
| `TALDRO_BACKUP_DIR` | `/var/lib/taldro/backups` | Empty turns it off. Unset in the binary means off. |
| `TALDRO_BACKUP_INTERVAL` | `24h` | `30m`, `6h`, `7d`; at least `1m`. |
| `TALDRO_BACKUP_KEEP` | `3` | Complete runs kept; older ones are deleted after a successful run. |
| `TALDRO_BACKUP_VOLUME` | `backups` (a named volume) | A host path instead, to put the copies on another disk. |

A run is written into a hidden `.partial-…` directory and renamed only once every file is written
and synced, so a directory called `taldro-backup-…` is never half written. A run that fails
deletes its own partial directory at once and nothing else. If one inventory cannot be read, the
run still writes the others, names the one it skipped (and why) under `skipped` in its
`manifest.json`, shows as failing, and deletes no older run — those hold that inventory's last
good copy. The run directories are `0700` and the files `0600`, owned by uid `65532`: the archives
hold every member's receipts. The schedule lives in the database: a restart neither runs an extra
backup nor postpones the next, and with several API replicas only one writes (a Postgres advisory
lock).

**The default volume is on the database's disk.** The named `backups` volume lives where Docker
keeps its volumes, next to `pgdata`, so backups there use the space the database grows into. A run
does not start unless that disk has room for another run the size of the last one plus 256 MiB;
it records the refusal like any failure. Keep `TALDRO_BACKUP_KEEP` small there, or move the copies
off that disk as below.

**Keep a copy off the machine.** A backup on the disk that dies with the database is not much of
one. Point `TALDRO_BACKUP_VOLUME` at a USB disk, a NAS share, a Syncthing/Nextcloud folder, or an
[rclone mount](https://rclone.org/commands/rclone_mount/) of any S3-compatible bucket; the directory
must be writable by uid `65532` (the image's `nonroot`). There is no built-in S3 upload yet.

The account that set the instance up — its oldest account — sees **Backups** on its Account page
while backups are on: when the last backup ran, in warning style when it failed (with the reason,
the backup directory written as `TALDRO_BACKUP_DIR` and other paths left out; the server's log has
them in full) or is more than two intervals old. `GET /api/v1/server/backup` answers the same for scripts and monitoring, and
`taldro_backup_failures_total` counts failures on `/metrics`.

**Restoring** one inventory: open **Import** in the web or the app and choose the archive from the
backup directory (`docker compose cp api:/var/lib/taldro/backups ./backups` copies them out of a
named volume). The import creates a new inventory with everything the archive held and uploads the
photographs after it; members are not restored, so invite them again.

### The whole database

The whole of taldro is in the database — items, inventories, members, tags and the photographs
themselves — so the Postgres dump below **includes every photo**. There is no image directory to
forget, and no other volume to copy (Caddy's certificates and Ollama's models can be fetched again).

```sh
# a backup, on the machine running taldro
docker compose exec -T postgres pg_dump -U taldro -Fc taldro > taldro-$(date +%F).dump
```

Keep `selfhost/.env` with it: the dump is useless without the database password, and every signed-in
browser is signed out if the cookie key is lost. Restore into an empty instance:

```sh
docker compose up -d postgres --wait
docker compose exec -T postgres pg_restore -U taldro -d taldro --clean --if-exists < taldro-2026-09-18.dump
docker compose up -d --wait
```

Test a restore once, into a throwaway copy, before you need one. A backup nobody has restored is a
file, not a backup.

## Upgrades

```sh
git pull                              # or: git checkout v<x.y.z> for exactly a release
docker compose build
docker compose up -d --wait
```

The images are built from your checkout until they are published (*The images are private for
now*, below), so an upgrade is a pull and a build. `docker compose pull` is the step for later.

**Which version am I running?** `curl http://localhost:8081/api/v1/server` names it. An image built
from a checkout says `v<x.y.z>-source`: built from the source of release x.y.z or of a commit after
it (the repository's `version.txt`). For the exact commit, build with
`TALDRO_VERSION=$(git describe --tags --always --dirty) docker compose build`; a published image
names its release, `v<x.y.z>`.

On Kubernetes, `helm upgrade taldro oci://ghcr.io/schaurian/charts/taldro --version <x.y.z> --reuse-values`.

The API applies its own migrations at startup, before it opens the listener (`api/src/main.rs`), so
there is no separate step and no window where a new binary reads an old schema. Migrations are
additive by rule — a column is added, never dropped in the release that stops using it — which is
what makes the next section possible. Take a backup first anyway; it costs seconds.

## Rolling back

`git checkout` the previous release and `docker compose build` (once the images are published:
put the previous `TALDRO_IMAGE_TAG` back) and `docker compose up -d --wait`; on Kubernetes,
`helm rollback taldro` or `helm upgrade` with the previous `--version`. The old binary runs
against the newer schema, which is why migrations stay additive. **The database is not rolled back**:
rolling back the image or the chart leaves the schema and everything written by the newer version
where they are, and a restore from a dump is the only way to undo data. Roll the code back first, then decide about the data.

**One exception:** migration `0027_drop_paid_plans` drops the paid-plan tables and columns. A
release from before it writes those columns and fails against the newer schema, so rolling back
past it needs the database restored from a dump taken before the upgrade.

## On Kubernetes

The chart is published to `ghcr.io` beside the images, and like them it is **not public yet**
(see *The images are private for now* below): until it is, `helm install oci://…` answers
`unauthorized`. `helm install taldro deploy/helm/taldro …` from a checkout installs the same chart.

The chart ships both workloads and its own PostgreSQL:

```sh
helm install taldro oci://ghcr.io/schaurian/charts/taldro --version <x.y.z> \
  -f deploy/helm/examples/selfhost.yaml \
  --set postgresql.auth.password="$(openssl rand -hex 24)" \
  --set ui.config.cookieKey="$(openssl rand -base64 64 | tr -d '\n')"
```

`deploy/helm/examples/selfhost.yaml` is a working values file with four lines marked *CHANGE ME*:
the release tag, the two Ingress hostnames and `ui.config.publicOrigin`, which must equal the UI's
hostname exactly for the same reason `TALDRO_PUBLIC_URL` must in compose. The render is covered by a
committed golden (`deploy/helm/goldens/selfhost.yaml`), so this mode cannot quietly rot.

For anything you keep, put the secrets in a Secret of your own and set `existingSecret` to its name,
with the keys `POSTGRES_PASSWORD`, `DATABASE_URL`, `TALDRO_UI_COOKIE_KEY` and, as needed,
`smtp-user` and `smtp-password` (mail) and `ai-api-key` (a hosted AI provider). A values file with a password in it lands in git, in a
backup and in `helm get values`.

The values a self-hoster is most likely to touch, all in `deploy/helm/taldro/values.yaml` with a
comment each:

| Value | Default | What it is |
|---|---|---|
| `image.tag`, `ui.image.tag` | empty: the chart's `appVersion`; `ui.image.tag` follows `image.tag` | leave both empty, so the chart version picks both images and they move together; set only `image.tag` to pin both |
| `config.publicUiUrl` | empty | the browser's address; the base of mail links and label QR codes |
| `config.publicApiUrl` | empty | the API's public address, shown in the print agent's pairing command |
| `ui.config.publicOrigin` | empty | must equal the UI's address exactly |
| `config.registration` | `invite` | `open` lets anyone who can reach it register |
| `config.smtp.host`, `.from`, `.auth` | empty, empty, `true` | mail; empty host sends nothing |
| `config.ai.provider`, `.endpoint`, `.model` | empty | as in *AI* above |
| `config.ai.apiKeySecret` | `true` | reads `ai-api-key` from `existingSecret`; `false` for a local model with no key |
| `config.ai.timeout`, `.extraBody` | `25s`, empty | `TALDRO_AI_TIMEOUT` (handed to the web UI too) and `TALDRO_AI_EXTRA_BODY`, as in *A model on your own graphics card* |
| `config.embeddings` | `false` | smart search; raise `resources.limits.memory` to `1Gi` with it |
| `postgresql.persistence.size` | `5Gi` | the photographs live here too |
| `backup.enabled`, `.interval`, `.keep` | `false`, `24h`, `7` | scheduled backups into a PVC (`backup.persistence.*`, or `backup.persistence.existingClaim`); with more than one API replica the claim must be `ReadWriteMany`; without `ReadWriteMany` in `backup.persistence.accessModes` the Deployment updates by `Recreate` |
| `existingSecret` | empty | your own Secret; keys below |

`postgresql.enabled: false` together with `externalDatabase.secretName` points the API at a database
you already run; the chart refuses to render both at once rather than leaving you with two
(`deploy/helm/taldro/templates/_helpers.tpl`).

## The images are private for now

`ghcr.io/schaurian/taldro-api` and `ghcr.io/schaurian/taldro-ui` are not public yet, so a plain
`docker pull` will not find them. `TALDRO_IMAGE_TAG=local` — the default in `.env.example` — builds
both from this checkout instead, which is why the quickstart clones the repository. Once the images
are published, set `TALDRO_IMAGE_TAG` to a release, run `docker compose pull`, and nothing else
changes. On Kubernetes the same is true with `imagePullSecrets` until then.

## When it does not work

Four failures account for nearly all of them; the README has the short version.

**`address already in use` on `docker compose up`.** Something else on the machine has `8080` or
`8081`. Set `TALDRO_UI_PORT` and `TALDRO_API_PORT` in `.env` to free ports; when you move the web
UI's port, move `TALDRO_PUBLIC_URL` with it (`http://localhost:8180` for `8180`), or the next
entry is what you get.

**Everything answers 403, including sign-in.** `TALDRO_PUBLIC_URL` is not what the browser shows.
Compare the two character by character — `http` against `https`, a port that is there against one
that is not, a trailing slash. Fix `.env`, then `docker compose up -d ui`.

**Sign-in seems to work and lands you back on sign-in.** You are on plain `http` at something other
than `localhost`. See *The honest path* above: the cookie is being dropped by the browser, not by
taldro. Use the machine itself, or set up TLS.

**The phone cannot reach the server.** Check, in order: the app is version 0.12 or later, or the
server is on `https`; the **Server** field is the API port (`8081`), not the web UI's; the phone is
on the same network; and the address is `http://` with a private address or `https://` with a name.
`curl http://<address>:8081/api/v1/server` from another machine on that network answers a small JSON
document when the server is reachable, and hangs or refuses when it is not.

**Anything else:** `docker compose ps` says which container is not healthy and
`docker compose logs api` says why. A container that will not start almost always prints one line
naming the setting it refused.
