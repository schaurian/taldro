#!/usr/bin/env bash
# The committed TypeScript view of api/openapi.json (web spec section 3.1). That document is the
# only source of request and response types; ui/web/src/api/schema.d.ts is it in TypeScript.
#   scripts/ui-client.sh generate   regenerate in place            (mise run ui:client)
#   scripts/ui-client.sh check      regenerate and diff, no writes (mise run ui:client:check)
#
# `check` runs in the CI `ui` job, in the lefthook pre-push hook AND inside deploy/Dockerfile.ui,
# so a drifted file cannot be released even if someone pushes past the hook.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SPEC="$ROOT/api/openapi.json"
WEB="$ROOT/ui/web"
COMMITTED="$WEB/src/api/schema.d.ts"
LOCAL_BIN="$WEB/node_modules/.bin/openapi-typescript"

die() { printf 'ui-client: %s\n' "$*" >&2; exit 1; }

[ -f "$SPEC" ] || die "$SPEC is missing; run 'mise run api:openapi' and commit it"
[ -f "$WEB/package.json" ] || die "$WEB/package.json is missing"

# The pinned devDependency version, so a machine without node_modules generates the same output
# as one with it. node, not jq: jq is not pinned in .mise.toml and node is.
VERSION="$(node -e 'const p=require(process.argv[1]);process.stdout.write(p.devDependencies["openapi-typescript"]||"")' "$WEB/package.json")"
[ -n "$VERSION" ] || die "no openapi-typescript version in $WEB/package.json"

generate_into() { # out
  if [ -x "$LOCAL_BIN" ]; then
    "$LOCAL_BIN" "$SPEC" --output "$1" --root-types
  else
    npx --yes "openapi-typescript@$VERSION" "$SPEC" --output "$1" --root-types
  fi
}

case "${1:-}" in
  generate)
    mkdir -p "$(dirname "$COMMITTED")"
    generate_into "$COMMITTED"
    printf 'ui-client: regenerated %s (%s lines)\n' "${COMMITTED#"$ROOT"/}" "$(wc -l < "$COMMITTED")"
    ;;
  check)
    [ -f "$COMMITTED" ] || die "the committed schema is missing; run 'mise run ui:client'"
    tmp="$(mktemp -d)"
    trap 'rm -rf "$tmp"' EXIT
    generate_into "$tmp/schema.d.ts"
    diff -u "$COMMITTED" "$tmp/schema.d.ts" \
      || die "the committed schema is stale: run 'mise run ui:client' and commit the result"
    printf 'ui-client: %s matches api/openapi.json\n' "${COMMITTED#"$ROOT"/}"
    ;;
  *) die "usage: ui-client.sh generate|check" ;;
esac
