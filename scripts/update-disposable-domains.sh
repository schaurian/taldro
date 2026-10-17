#!/usr/bin/env bash
# Refresh the vendored disposable email domain list (api/assets/disposable-email-domains/).
#
#   scripts/update-disposable-domains.sh [<commit-sha>]
#
# Without an argument it takes the head of upstream `main`. It refuses a file with any line that
# is not a bare lowercase domain, so a changed upstream format cannot slip into the binary.
set -euo pipefail

repo=disposable-email-domains/disposable-email-domains
dir="$(cd "$(dirname "$0")/.." && pwd)/api/assets/disposable-email-domains"
sha="${1:-$(gh api "repos/$repo/commits/main" --jq .sha)}"
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || { echo "not a commit sha: $sha" >&2; exit 1; }

tmp="$(mktemp -d)"
trap 'rm -rf -- "${tmp:?}"' EXIT
base="https://raw.githubusercontent.com/$repo/$sha"
curl -sfL -o "$tmp/blocklist.conf" "$base/disposable_email_blocklist.conf"
curl -sfL -o "$tmp/LICENSE" "$base/LICENSE.txt"

if grep -vqE '^[a-z0-9.-]+$' "$tmp/blocklist.conf"; then
  echo "upstream list has lines that are not bare domains:" >&2
  grep -nvE '^[a-z0-9.-]+$' "$tmp/blocklist.conf" | head >&2
  exit 1
fi
lines=$(wc -l <"$tmp/blocklist.conf")
(( lines > 1000 )) || { echo "only $lines domains; refusing" >&2; exit 1; }

cp "$tmp/blocklist.conf" "$dir/blocklist.conf"
cp "$tmp/LICENSE" "$dir/LICENSE"
sed -i -E "s/^- Source commit: .*/- Source commit: \`$sha\` (fetched $(date -u +%F))/" "$dir/README.md"
echo "blocklist.conf: $lines domains at $sha"
