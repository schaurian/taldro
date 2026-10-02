#!/usr/bin/env bash
# Download the find-verification photographs named in manifest.json (#408).
#
#   bash ai/eval/find/fetch.sh [dir] [manifest]   # default ~/Pictures/taldro-eval/find, manifest.json
#   bash ai/eval/find/fetch.sh ~/Pictures/taldro-eval/find-fresh ai/eval/find/fresh.json
#
# Every entry is fetched from Wikimedia Commons at its 1280 px rendition into <dir>/<file> unless it is
# already there, flattened onto white (one source is a transparent PNG), cut to 1024 px on the long edge
# the way the clients send a photograph, and its sha256 printed. Needs ImageMagick. Exits non-zero if any
# download fails. The photographs never enter this repository: the manifest holds their source, author
# and licence, and the calibration cases each one stands for.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
manifest="${2:-$here/manifest.json}"
dir="${1:-$HOME/Pictures/taldro-eval/find}"
mkdir -p "$dir"

failed=0
while IFS=$'\t' read -r file url; do
  if [[ ! -s "$dir/$file" ]]; then
    if ! curl -fsSL --retry 3 -A 'taldro-eval/1.0 (https://github.com/schaurian/taldro)' \
      -o "$dir/$file.part" "$url"; then
      echo "FAIL  $file <- $url" >&2
      rm -f "$dir/$file.part"
      failed=1
      continue
    fi
    magick "$dir/$file.part" -background white -flatten -resize '1024x1024>' -quality 88 "jpg:$dir/$file"
    rm -f "$dir/$file.part"
  fi
  (cd "$dir" && sha256sum "$file")
done < <(jq -r '.photos[] | [.file, .url] | @tsv' "$manifest")

exit "$failed"
