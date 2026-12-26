#!/usr/bin/env bash
# Runs Schemathesis against a throwaway API started from compose.test.yml (plus compose.ci.yml in CI
# via COMPOSE_FILE). Fails on any 5xx, response-schema violation or other contract breach.
set -euo pipefail
cd "$(dirname "$0")/.."

# Preflight: uvx is only reached at the very end, after the image is built and the API is up, so a
# missing one would throw away the whole build to tell you something knowable now.
for cmd in docker curl python3 uvx; do
  command -v "$cmd" >/dev/null || { echo "$cmd is required but not on PATH" >&2; exit 1; }
done

export COMPOSE_FILE=${COMPOSE_FILE:-compose.test.yml}
BASE=${TALDRO_FUZZ_URL:-http://localhost:8090}
SCHEMA=$(mktemp)
# The owner scripts/fuzz-seed.py seeds as, and the pair `POST /auth/login` is handed so that it
# reaches its success path rather than only its rejection path. Named here because this script
# registers them and the seeder writes them into the dictionaries the config binds.
FUZZ_EMAIL=fuzz@example.com
FUZZ_PASSWORD=fuzz-password-1
# Beside the config that names these files, because a dictionary path in schemathesis.toml is
# resolved against the config's own directory.
SEED_DIR="$PWD/scripts/.fuzz-seed"

# Armed before the stack starts: `up` brings postgres up first, so a failure creating the api
# container must still tear the project down, and `set -e` would otherwise exit past a trap
# installed on the next line. `cancel-in-progress` in ci.yml cancels a superseded run with
# SIGTERM, so the signals get a handler too, and arc-runner-taldro has a single slot -- anything
# left behind here waits for the next run on the same host. `down -v` on a project that was
# never created is a no-op, so arming early is free.
cleanup() {
  trap - EXIT INT TERM
  docker compose down -v || true
  rm -f "$SCHEMA"
  rm -rf "$SEED_DIR"
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

# Build, then start -- two steps rather than `up -d --build`, and the build gets a second attempt.
#
# The build is the one step here that fails for the build host's state rather than for anything in
# this repository. docker/setup-buildx-action (ci.yml, the api-fuzz job) installs a
# `docker-container` builder and makes it the default, so the image buildkit produces has to be
# handed back to the docker engine's image store, and buildkit does that by exporting an OCI image
# over the build session. On a starved daemon that session's deadline is reached mid-export and the
# build dies having already done every byte of the work (CI run 34888499476, job 104125140101):
#
#   #20 [stage-3 2/2] COPY --from=builder /app/target/release/taldro /usr/local/bin/taldro
#   #20 DONE 13.2s
#   #21 exporting to oci image format
#   #21 exporting layers 3.0s done
#   #21 exporting manifest sha256:c9c26ea9... 0.7s done
#   #21 exporting config sha256:1611ef5c... 0.3s done
#   #21 ERROR: no active session for ofewnynxfpgaia9lv89ji6do5: context deadline exceeded
#   failed to solve: DeadlineExceeded: no active session for ...: context deadline exceeded
#
# The same run had already seen the daemon miss a deadline before any build started -- `docker buildx
# inspect --bootstrap` answered `context deadline exceeded` on /var/run/docker.sock, and creating the
# buildkit container took 45.6 s -- so this is the host, not the export. That is what makes a retry
# the right shape and a cheap one: every layer is in the local buildkit cache, so the second attempt
# redoes the export and little else.
#
# NOT switched to the plain `docker` builder, which would remove the OCI export entirely:
# compose.ci.yml caches to `type=gha`, which only the docker-container driver supports, and the
# comment on the api-fuzz job records that cache as most of this job (a 406 MB dependency layer).
# Trading it away would make every run slower to avoid a failure two attempts already cover.
#
# `build` separately from `up` so the retry rebuilds only the image: `up -d --build` would tear down
# and re-create the postgres container the first attempt started. Nothing is created by `build`, so
# the EXIT trap armed above still covers both.
build_status=0
docker compose build || build_status=$?
if [ "$build_status" -ne 0 ]; then
  echo "image build failed with $build_status; retrying once in ${TALDRO_BUILD_RETRY_DELAY:-20}s" >&2
  sleep "${TALDRO_BUILD_RETRY_DELAY:-20}"
  docker compose build
fi

docker compose up -d

for _ in $(seq 1 90); do
  curl -sf "$BASE/readyz" >/dev/null && break
  sleep 1
done
curl -sf "$BASE/readyz" >/dev/null || { docker compose logs api; echo "API did not become ready" >&2; exit 1; }

# The document is served as of API Task 11, so anything but 200 is a real failure -- a 404 from a
# route that went missing, a 5xx, a TALDRO_DOCS that fell out of compose.test.yml, a dropped
# connection, an unwritable $SCHEMA (curl exits non-zero, so `code` becomes 000). The 404 used to
# skip the whole run with an exit 0; that was the one path by which this required check could go
# green having tested nothing, and a required check that cannot go red is worse than no check.
code=$(curl -s -o "$SCHEMA" -w '%{http_code}' "$BASE/openapi.json") || code=000
if [ "$code" != 200 ]; then
  echo "/openapi.json returned $code" >&2
  docker compose logs api || true
  exit 1
fi

# The instance is empty, so the first registration bootstraps an owner and returns a token.
TOKEN=$(curl -sf -X POST "$BASE/api/v1/auth/register" \
  -H 'content-type: application/json' \
  -d "{\"email\":\"$FUZZ_EMAIL\",\"password\":\"$FUZZ_PASSWORD\",\"display_name\":\"Fuzz\",\"token_name\":\"fuzz\"}" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')

# Then give the run something to address. Twenty-four of the thirty-four operations are
# `/{inv}`-scoped, and a generated UUID names nothing: measured on this instance before seeding,
# six of the thirty selected operations ever saw a 2xx, and Schemathesis said as much itself --
# "Missing test data: 24 operations repeatedly returned 404 Not Found". The seeder writes pools of
# real ids into $SEED_DIR and scripts/schemathesis.toml binds each path parameter to the right
# pool; the header comment in each explains which pool and why it is separate from the others.
# Not stateful testing, which is the other way to reach these: the document declares no `links`,
# and adding them means changing api/openapi.json, which drags the committed Kotlin client with it.
#
# That is still true of DECLARED links, and it is no longer the whole story: Schemathesis infers
# them from the path structure, so a run reports "API Links: 37 total (37 inferred)" and the
# stateful phase does have something to chain. This sentence used to end "so a run reports
# `transitions: 0` and the stateful phase has nothing to chain", which is what made a stateful
# failure on an unchanged API look impossible. The one operation that inference must not reach is
# held out in scripts/schemathesis.toml -- see the comment on `restore_item` there.
rm -rf "$SEED_DIR"
mkdir -p "$SEED_DIR"
python3 scripts/fuzz-seed.py "$BASE" "$TOKEN" "$SEED_DIR" "$FUZZ_EMAIL" "$FUZZ_PASSWORD"

# Operations that would invalidate the fuzzing token or the account are excluded. Their ids come
# from the document itself (utoipa uses the handler name), and each exclusion must match something.
#
# The operations that are published and not yet answered join them: Schemathesis's
# `not_a_server_error` check fails on any status at or above 500, and a documented 501 is still a
# 5xx. The ask-and-search six came off this list when their handlers landed: `search`,
# `list_threads`, `get_thread` and `delete_thread` are fuzzed in every phase now, and `ask` and
# `delete_threads` are stateful-phase holdouts in scripts/schemathesis.toml. Each implementation PR
# takes its own name off this list, and the `operationId not found` guard below makes that a forced
# move rather than an optional one -- a name left here after the route works is a name that no
# longer resolves, and the run goes red.
#
# `find` (#342) came off this list when its handler landed: it is fuzzed in every phase but the
# stateful one, where scripts/schemathesis.toml holds it out for the reason `draft` and `ask` are
# held out -- it calls a provider, and a chained scenario that finds, finds and finds again
# spends an allowance or money. Its documented 501 is unreachable from the handler, so
# `not_a_server_error` has nothing to fail on; the row stays in the document until the two client
# lanes that word it have merged.
#
# `suggest_placement` (#374) came off this list when its handler landed (PR P2 of
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md). It is fuzzed in every phase,
# the stateful one included: it reads, calls no provider and spends nothing. Its documented 501
# is unreachable from the handler and stays in the document until the client lanes have merged.
#
# `import_inventory` is here for a different reason, and permanently: **Schemathesis cannot send
# its body at all.** The operation consumes `application/zip`, and the runner has no serializer
# for that media type -- it answers "Serialization not possible: No supported serializers for
# media types: application/zip" and errors the operation instead of generating a case (measured
# on the PR that built the importer; the plan had assumed `format: binary` would generate raw
# bytes). A custom serializer would be a Python extension loaded into this uvx invocation for one
# operation. The property that was wanted from it -- thousands of malformed archives, not one of
# them a 5xx -- is instead
# `inventories::import::archive::tests::a_thousand_malformed_archives_are_all_sentences_and_none_is_a_crash`,
# which is seeded, reproducible and runs in the ordinary test suite.
#
# `import_csv` (#241) is here for the same reason, and as permanently: it consumes `text/csv`,
# and Schemathesis answers "No supported serializers for media types: text/csv" and errors the
# operation (measured on the PR that built the CSV import). Its property -- a thousand malformed
# files, not one of them a panic or a 5xx -- is
# `inventories::import::sheet::tests::a_thousand_malformed_csvs_are_all_sentences_and_none_is_a_crash`,
# seeded the same way and run in the ordinary test suite.
#
# Label printers (#420, docs/superpowers/plans/2026-09-28-label-printers.md): PR P1 published
# thirteen operations that answered 501 after their role check and held them out here; PR P2 landed
# every handler and took all thirteen off, so the printing routes are fuzzed like any other. The
# three agent routes that take a credential were never here: without a paired agent they answer 401.
#
# `find_duplicates` (#378) was here while its handler answered 501 (PR P1 of
# docs/superpowers/plans/2026-10-01-duplicate-detection.md); PR P2 landed the handler and took it
# off. It reads, calls no provider and spends nothing, so it needs no stateful-phase holdout.
#
# Receipt intake (#377): PR P1 of docs/superpowers/plans/2026-10-02-receipt-intake.md held its
# five routes out here while they answered 501; PR P2 landed every handler and took all five off.
# `read_receipt` calls a provider, so it is a stateful-phase holdout in scripts/schemathesis.toml
# beside `draft`, `ask` and `find`.
#
# Actions from Ask taldro (#460, docs/superpowers/plans/2026-10-02-ask-actions.md): PR C1
# published `get_proposal`, `confirm_proposal`, `cancel_proposal` and `undo_change` answering 501
# after their role check and held them out here; PR A1 landed the handlers and took all four off.
# They spend nothing, so they are fuzzed in every phase; scripts/fuzz-seed.py seeds proposals and
# changes for them (compose.test.yml turns TALDRO_AI_ACTIONS on for this stack).
EXCLUDE=()
for op in logout change_password delete_me revoke_token \
          import_inventory import_csv; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' "$SCHEMA" "$op"; then
    echo "operationId '$op' not found in /openapi.json; refusing to fuzz with a token that could be revoked" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' "$SCHEMA" >&2
    exit 1
  fi
  EXCLUDE+=(--exclude-operation-id "$op")
done

# scripts/schemathesis.toml holds `restore_item` out of the stateful phase, and so do the three
# mail-sending operations, for the reason given beside them there. Each is named by operationId. A filter that matches nothing is not an error to Schemathesis -- the section is
# simply inert -- so renaming the handler would silently put the resurrecting operation back into
# the state machine and return `use_after_free` to failing about one run in three, and would put a
# provider call back into a chained scenario for `draft`. That is the
# shape of failure this whole guard exists to prevent: red on a commit that changed nothing, on a
# job that only runs when `api/`, `scripts/` or a compose file moves. Checked here rather than
# trusted, for the same reason the exclusions above are.
for op in restore_item draft ask find delete_threads forgot resend_verification change_email; do
  if ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); ids={o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}; sys.exit(0 if sys.argv[2] in ids else 1)' "$SCHEMA" "$op"; then
    echo "operationId '$op' not found in /openapi.json; scripts/schemathesis.toml holds it out of the stateful phase by that name and would now be inert" >&2
    python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(sorted({o.get("operationId") for p in d["paths"].values() for o in p.values() if isinstance(o, dict)}))' "$SCHEMA" >&2
    exit 1
  fi
done

# TALDRO_FUZZ_REPORT_DIR is the measuring hook. The comment below asks anyone re-measuring
# coverage to run each arm more than once and compare ranges; the terminal summary only names the
# operations it warns about, so the numbers behind it -- which operation got which status, how
# many times -- have to come from the NDJSON event stream. Unset in CI, so the job's own behaviour
# is unchanged.
REPORT=()
if [ -n "${TALDRO_FUZZ_REPORT_DIR:-}" ]; then
  REPORT=(--report ndjson --report-dir "$TALDRO_FUZZ_REPORT_DIR")
fi

# Every check except the two that contradict a decision the API made on purpose. Both were found
# by the first real run, on API Task 11, which is when a served document turned this job from a
# skip into a check:
#   unsupported_method wants 405 plus an Allow header for a method a path does not have. This API
#     answers a wrong method the way it answers an unknown path, because spec section 11 has no
#     405 row -- see the `method_not_allowed_fallback` in api/src/lib.rs.
#   positive_data_acceptance wants every schema-compliant body accepted. Section 10's limits are in
#     the document as of issue #30 and the check was tried without this exclusion; it still fails,
#     on three rules of that section no JSON Schema keyword states:
#       - short text refuses every Unicode control character, `Cc` in both of its ranges. Measured:
#         `PATCH /me` with display_name "\u008c..." and `POST /auth/login` with token_name
#         "\u008a0" are 422s the schema calls legal. A `pattern` could say it, at the price of a
#         second encoding of `validate::has_control` beside the first.
#       - an address needs a dot in its domain. `format: email` generates RFC-valid addresses whose
#         domain is a bare top-level one, so `0@com` is schema-compliant and a 422.
#       - short text is trimmed before its LOWER bound is read, so a name of nothing but spaces is
#         a 422 while `minLength: 1` calls it legal. Only a lookahead expresses that. The upper
#         bound is read on the value as sent, so `maxLength` holds in both directions and the
#         mirror of this -- a padded name over `maxLength` answered 201, which
#         `negative_data_rejection` caught (issue #315) -- is gone; this one stays, because
#         storing an empty name to satisfy the schema would be the wrong fix.
#     Two more are structural: an inline image is "base64 of a JPEG or a PNG", which is a 400 for
#     anything that is not base64 and a 415 for base64 that is not one of the two, and neither
#     status is one this check allows; and rules like "a registration with a code that names
#     nothing" are not expressible at all.
#     What the limits did buy is measured, not assumed: one API binary, seed 4242, the exclusions
#     above, and the two documents as the only difference, each arm starting from an emptied
#     database. Before them 23 operations "mostly rejected generated data"; after them 20 to 21.
#     The three that consistently drop off are `PATCH /inventories/{inv}/items/{id}`, `PATCH /me`
#     and `POST /inventories`; `POST /inventories/{inv}/invites` sometimes joins the list in their
#     place, which is why the net is 2 to 3 operations rather than a flat 3.
#     The range is not sloppiness, it is the measurement: `--workers 4` schedules generation across
#     threads, so the seed does not pin the run. Two runs of the same arm at seed 4242 gave 21 and
#     20, with 3316 and 3110 cases generated. The control is the stable half -- main's document
#     gave 23 twice -- so the direction is solid and the exact figure is not. Anyone re-measuring
#     should run each arm more than once and compare ranges, not single numbers.
#     What was left was not the schemas. The other warning, "missing test data", named 24
#     operations with either document, and contained every operation that still warns here: the
#     generated `{inv}`, `{id}` and `{code}` named nothing that existed, so the request was
#     answered before its body was worth anything. That is what the seeding above fixes, and it is
#     also why the figures in this paragraph are a record of that era rather than of a run today:
#     with real ids in the path those operations reach their handlers, so what they answer -- and
#     therefore which of them "mostly rejected generated data" -- is a different measurement.
# Everything that guards the contract stays on: 5xx, status-code and response-schema conformance,
# content type, response headers, negative-data rejection, resource lifecycle and ignored_auth.
# The exit code is captured rather than left to `set -e` because the EXIT trap tears the project
# down with `down -v`: once that has run the container logs are gone, so anything the API said
# about a failure has to be printed before the script exits. A Schemathesis "Network Error" names
# the request that got no answer but says nothing about why, and the answer -- a panic, an OOM
# kill, a connection closed with the request body undrained -- is only ever in the API's own log.
# Pinned, not floating: `uvx --from schemathesis` resolves the newest release at job time, so an
# upstream release that adds a check -- or changes which test phases run -- turns a required job
# red with no change in this repository. It already diverged once: the first CI run of this job
# reported "Coverage DISABLED" where the same command locally ran the coverage phase and generated
# 183 more cases. Renovate bumps the pin like any other dependency.
#
# No `--checks all`: every check is on by default, and naming them on the command line makes each
# one explicitly enabled, which Schemathesis lets win over a per-operation `enabled = false` in
# scripts/schemathesis.toml. That is how the `print_item` holdout there sat inert until main's
# api-fuzz went red on it (run 50723766725). The guard below loads the config with these same
# flags and fails if any per-operation check holdout is not in effect in every phase.
# The one check the default leaves off is `max_response_time`; `--checks all` ran it at its 10 s
# default, and `--max-response-time 10` keeps exactly that, so the set of checks is unchanged.
CHECK_ARGS=(--exclude-checks unsupported_method,positive_data_acceptance --max-response-time 10)
SCHEMATHESIS=(uvx --from schemathesis==4.26.1)
"${SCHEMATHESIS[@]}" python scripts/fuzz-checks-guard.py scripts/schemathesis.toml "$SCHEMA" "${CHECK_ARGS[@]}"
set +e
"${SCHEMATHESIS[@]}" schemathesis --config-file scripts/schemathesis.toml run "$BASE/openapi.json" \
  --url "$BASE" \
  --header "Authorization: Bearer $TOKEN" \
  "${CHECK_ARGS[@]}" \
  --max-examples 60 \
  --workers 4 \
  "${REPORT[@]}" \
  "${EXCLUDE[@]}"
status=$?
set -e

# The numbering invariants of spec section 9, over whatever the run wrote: at most one number per
# item, one holder per string per inventory, no tag without an item (only a number may be
# retired), every counter in range, and the view agreeing with the rows under it. The schema
# enforces the first three -- the primary key, the one-number index, the check constraints -- so
# those are a tripwire for a migration that drops one while the API goes on writing, not a second
# copy of the rules; Schemathesis only ever sees responses and could not notice. A failed query
# counts as a violation.
#
# The last two compare `items_view` against `item_tags` rather than against itself. The check that
# stood here, `number = any(tags)`, could not fail: both columns come from the same view, each
# already filtered by `kind`, so the view's own definition made it true whatever the rows said. A
# view whose `number` stopped filtering on `kind`, or an `item_tags` row of the wrong kind, is
# exactly what this section is a tripwire for, and only a query that reads the table can see it.
violations=$(docker compose exec -T postgres psql -U taldro -d taldro -v ON_ERROR_STOP=1 -tAc "
  select
      (select count(*) from (select 1 from item_tags where kind = 'number' and item_id is not null
                             group by item_id having count(*) > 1) as twice_numbered)
    + (select count(*) from (select 1 from item_tags
                             group by inventory_id, tag having count(*) > 1) as doubly_held)
    + (select count(*) from item_tags where kind <> 'number' and item_id is null)
    + (select count(*) from inventories where next_number < 0 or next_number > 1000000)
    + (select count(*) from items_view v
       where v.number is not null
         and not exists (select 1 from item_tags t
                         where t.item_id = v.id and t.kind = 'number' and t.tag = v.number))
    + (select count(*) from items_view v
       where exists (select 1 from item_tags t
                     where t.item_id = v.id and t.kind = 'tag' and t.tag = v.number))
") || violations="the invariant query failed"
echo "numbering invariants: $violations violations"
if [ "$violations" != 0 ] && [ "$status" -eq 0 ]; then
  status=1
fi

if [ "$status" -ne 0 ]; then
  echo "--- api container logs ---" >&2
  docker compose logs --no-color --timestamps api >&2 || true
  echo "--- api container state ---" >&2
  docker compose ps -a api >&2 || true
fi
exit "$status"
