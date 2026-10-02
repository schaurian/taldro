#!/usr/bin/env bash
# Download the bulk intake calibration photographs named in manifest.json.
#
#   bash ai/eval/bulk/fetch.sh [dir]        # default ~/Pictures/taldro-eval/bulk
#   BULK_MANIFEST=container.json bash ai/eval/bulk/fetch.sh [dir]   # the container class
#
# Every entry with a `url` is fetched into <dir>/<file> unless it is already there, then its sha256
# is printed. Entries without a url (the owner's household photos) are named and skipped. Exits
# non-zero if any download fails. The photographs never enter this repository: the manifest holds
# their source, author and licence, and the truth written for each.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
manifest="$here/${BULK_MANIFEST:-manifest.json}"
dir="${1:-$HOME/Pictures/taldro-eval/bulk}"
mkdir -p "$dir"

failed=0
while IFS=$'\t' read -r file url; do
  if [[ -z "$url" ]]; then
    echo "skip  $file (no url: drop it into $dir yourself)"
    continue
  fi
  if [[ ! -s "$dir/$file" ]]; then
    if ! curl -fsSL --retry 3 -A 'taldro-eval/1.0 (https://github.com/schaurian/taldro)' \
      -o "$dir/$file.part" "$url"; then
      echo "FAIL  $file <- $url" >&2
      rm -f "$dir/$file.part"
      failed=1
      continue
    fi
    mv "$dir/$file.part" "$dir/$file"
  fi
  (cd "$dir" && sha256sum "$file")
done < <(jq -r '.photos[] | [.file, (.url // "")] | @tsv' "$manifest")

exit "$failed"
