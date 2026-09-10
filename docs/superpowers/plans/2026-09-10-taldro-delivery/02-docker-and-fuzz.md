# Task 2: Container image, compose files, Schemathesis

**Files:**
- Create: `deploy/Dockerfile`, `.dockerignore`, `compose.test.yml`, `compose.ci.yml`, `scripts/fuzz.sh`
- Modify: `compose.yml` (add the `api` service behind the `full` profile), `.github/workflows/ci.yml` (add `api-fuzz` job)

**Interfaces:**
- Consumes: the API binary with `serve`, `/readyz`, `/openapi.json`, `POST /auth/register` (API Tasks 1 to 3 at minimum; the fuzz run is only meaningful after API Task 11 serves `/openapi.json`).
- Produces: image build context `.` with `deploy/Dockerfile`; build arg `TALDRO_VERSION`; `scripts/fuzz.sh` used by CI and `mise run api:fuzz`; CI job name `api-fuzz`.

- [ ] **Step 1: Dockerfile**

Create `.dockerignore`:

```
*
!api/
api/target/
!deploy/Dockerfile
```

Create `deploy/Dockerfile`. Resolve the two base-image digests with `docker buildx imagetools inspect <image> --format '{{json .Manifest.Digest}}'` and pin them.

```dockerfile
# syntax=docker/dockerfile:1

# ---- cargo-chef caches the dependency build as its own layer
FROM rust:1.94-bookworm@sha256:<digest> AS chef
RUN cargo install cargo-chef --locked
WORKDIR /app

FROM chef AS planner
COPY api/ .
RUN cargo chef prepare --recipe-path recipe.json

FROM chef AS builder
COPY --from=planner /app/recipe.json recipe.json
RUN cargo chef cook --release --recipe-path recipe.json
COPY api/ .
ARG TALDRO_VERSION=dev
ENV SQLX_OFFLINE=true TALDRO_VERSION=${TALDRO_VERSION}
RUN cargo build --release --locked --bin taldro \
 && strip target/release/taldro

# ---- runtime: distroless with libgcc/libstdc++ for Rust's std, no shell, non-root uid 65532
FROM gcr.io/distroless/cc-debian12:nonroot@sha256:<digest>
COPY --from=builder /app/target/release/taldro /usr/local/bin/taldro
USER nonroot
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/taldro"]
CMD ["serve"]
```

`cargo chef cook` takes no `--locked`; the lockfile is enforced by the final `cargo build --locked`. `TALDRO_VERSION` is read by the binary from Task 5 on; until then the arg is harmless.

Build and smoke-test locally:

```bash
docker build -f deploy/Dockerfile -t taldro-api:dev .
docker run --rm taldro-api:dev --help
docker run --rm -e DATABASE_URL=postgres://x@localhost/x taldro-api:dev serve; echo "exit $?"
docker image inspect taldro-api:dev --format '{{.Config.User}} {{.Size}}'
```

Expected: help text; the serve run logs a connection error and exits non-zero within seconds; user `nonroot`, size well under 60 MB.

- [ ] **Step 2: Compose files**

Create `compose.test.yml`:

```yaml
# Throwaway API + database for Schemathesis and for running the app against a local API.
# Host port 8090 so it never collides with a locally running `cargo run`.
# The Android emulator reaches it at http://10.0.2.2:8090.
services:
  postgres:
    image: postgres:18-alpine
    environment:
      POSTGRES_USER: taldro
      POSTGRES_PASSWORD: taldro
      POSTGRES_DB: taldro
    tmpfs:
      - /var/lib/postgresql:size=1g
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U taldro -d taldro"]
      interval: 2s
      timeout: 2s
      retries: 30

  api:
    build:
      context: .
      dockerfile: deploy/Dockerfile
    environment:
      DATABASE_URL: postgres://taldro:taldro@postgres:5432/taldro
      TALDRO_LOG_FORMAT: text
      TALDRO_DOCS: "true"
      TALDRO_TRASH_RETENTION_DAYS: "0"
      RUST_LOG: info
    ports:
      - "8090:8080"
    depends_on:
      postgres:
        condition: service_healthy
```

Create `compose.ci.yml`, layered on top in CI only (`COMPOSE_FILE=compose.test.yml:compose.ci.yml`), so local builds never see the `gha` cache backend:

```yaml
services:
  api:
    build:
      cache_from:
        - type=gha,scope=taldro-api
      cache_to:
        - type=gha,scope=taldro-api,mode=max
```

Add to `compose.yml` an `api` service that only starts with `--profile full`:

```yaml
  api:
    profiles: [full]
    build:
      context: .
      dockerfile: deploy/Dockerfile
    environment:
      DATABASE_URL: postgres://taldro:taldro@postgres:5432/taldro
      TALDRO_LOG_FORMAT: text
    ports:
      - "8090:8080"
    depends_on:
      postgres:
        condition: service_healthy
```

`docker compose --profile full up -d` then `curl -s localhost:8090/readyz` returns `{"status":"ready"}`; `docker compose --profile full down`.

- [ ] **Step 3: Fuzz script**

Create `scripts/fuzz.sh` and `chmod +x` it:

```bash
#!/usr/bin/env bash
# Runs Schemathesis against a throwaway API started from compose.test.yml (plus compose.ci.yml in CI
# via COMPOSE_FILE). Fails on any 5xx, response-schema violation or other contract breach.
set -euo pipefail
cd "$(dirname "$0")/.."

export COMPOSE_FILE=${COMPOSE_FILE:-compose.test.yml}
BASE=${TALDRO_FUZZ_URL:-http://localhost:8090}

docker compose up -d --build
trap 'docker compose down -v' EXIT

for _ in $(seq 1 90); do
  curl -sf "$BASE/readyz" >/dev/null && break
  sleep 1
done
curl -sf "$BASE/readyz" >/dev/null || { docker compose logs api; echo "API did not become ready" >&2; exit 1; }

curl -sf "$BASE/openapi.json" -o /tmp/taldro-openapi.json || { echo "/openapi.json is not served yet (API Task 11)" >&2; exit 1; }

# The instance is empty, so the first registration bootstraps an owner and returns a token.
TOKEN=$(curl -sf -X POST "$BASE/api/v1/auth/register" \
  -H 'content-type: application/json' \
  -d '{"email":"fuzz@example.com","password":"fuzz-password-1","display_name":"Fuzz","token_name":"fuzz"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')

# Operations that would invalidate the fuzzing token or the account are excluded. Their ids come
# from the document itself (utoipa uses the handler name), and each exclusion must match something.
EXCLUDE=()
for op in logout change_password delete_me revoke_token; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' /tmp/taldro-openapi.json "$op"; then
    echo "operationId '$op' not found in /openapi.json; refusing to fuzz with a token that could be revoked" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' /tmp/taldro-openapi.json >&2
    exit 1
  fi
  EXCLUDE+=(--exclude-operation-id "$op")
done

uvx --from schemathesis schemathesis run "$BASE/openapi.json" \
  --url "$BASE" \
  --header "Authorization: Bearer $TOKEN" \
  --checks all \
  --max-examples 60 \
  --workers 4 \
  "${EXCLUDE[@]}"
```

Run `uvx --from schemathesis schemathesis run --help` first and adjust flag names to the installed major version (the flags above are Schemathesis 4). Confirm in the run output that requests go to `/api/v1/...` (the `--url` base plus the document's paths); if they hit `/inventories` without the prefix, the document's `servers` block is wrong and that is an API finding to record. Invalid-image requests that return 400/415 are expected and do not fail the run. A genuine 5xx is an API bug: record the request in the report and file it for the API plan; do not exclude the operation. If more than a quarter of the generated requests fail on image validation and the run stops finding anything else, add a hooks file `scripts/fuzz_hooks.py` that replaces `image.base64` with a valid 1x1 PNG (`SCHEMATHESIS_HOOKS=scripts.fuzz_hooks`); that file is only written if this threshold is hit, and the report says so.

Run `mise run api:fuzz` locally. Before API Task 11 the script stops at the `/openapi.json` check; then verify Steps 1 and 2 only and say so.

- [ ] **Step 4: CI job**

Add to `.github/workflows/ci.yml`:

```yaml
  api-fuzz:
    runs-on: arc-runner-taldro
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          persist-credentials: false
      - uses: docker/setup-buildx-action@<sha> # v3.x
      - uses: crazy-max/ghaction-github-runtime@<sha> # v3.x
      - uses: astral-sh/setup-uv@<sha> # v7.x
      - name: Fuzz the API from its OpenAPI document
        env:
          COMPOSE_FILE: compose.test.yml:compose.ci.yml
          COMPOSE_DOCKER_CLI_BUILD: "1"
          DOCKER_BUILDKIT: "1"
        run: scripts/fuzz.sh
```

- [ ] **Step 5: Verify and commit**

- Local: Step 1 smoke test output, Step 2 profile check, and the `mise run api:fuzz` result in the report.
- CI: push the branch; the `api-fuzz` job is green, or stops at the `/openapi.json` check because API Task 11 is not merged yet; state which. Re-run the job once: the build log shows `importing cache manifest from gha` (spec verification item 3 for buildx); if the cache never imports, report it with the buildx and action versions in use.

```bash
git add .dockerignore deploy/Dockerfile compose.yml compose.test.yml compose.ci.yml scripts/fuzz.sh .github/workflows/ci.yml
git commit -m "build(docker): distroless image with cargo-chef, compose files, Schemathesis job"
```
