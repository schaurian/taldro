#!/usr/bin/env bash
# Fetches the demo inventory's photos ONCE into api/assets/demo/photos/<key>.jpg, where the API bakes
# them in (docs/superpowers/specs/2026-10-13-demo-instance-design.md, D6). Run on w0 and commit the
# output; nothing downloads them at runtime.
#
#   scripts/demo-photos.sh
#
# For each key of api/assets/demo/photos.tsv: the Wikimedia Commons file (all CC0 or public domain) at
# 1024 px wide, then auto-oriented, stripped of metadata, fitted into 1024x1024 at JPEG quality 82
# (lower, in steps of 6, for a photo that would otherwise exceed 300 KB).
# Fails if a key is left without a file, a file is over 300 KB, or an inventory names a key that
# photos.tsv does not have.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ASSETS="$ROOT/api/assets/demo"
OUT="$ASSETS/photos"
UA="taldro-store-demo/1.0 (https://taldro.com)"
MAX_BYTES=$((300 * 1024))
mkdir -p "$OUT"
TMP="$(mktemp -d)"
trap 'rm -rf -- "${TMP:?}"' EXIT

keys="$(awk -F'\t' '!/^#/ && NF >= 2 {print $1}' "$ASSETS/photos.tsv")"

for key in $keys; do
  title="$(awk -F'\t' -v k="$key" '$1==k{print $2}' "$ASSETS/photos.tsv")"
  url="$(curl -sSf -A "$UA" -G 'https://commons.wikimedia.org/w/api.php' \
    --data-urlencode "titles=$title" -d action=query -d prop=imageinfo -d iiprop=url -d iiurlwidth=1024 \
    -d format=json | jq -r '.query.pages[].imageinfo[0].thumburl')"
  [ -n "$url" ] && [ "$url" != null ] || { echo "no thumbnail for $key ($title)" >&2; exit 1; }
  curl -sSf -A "$UA" -o "$TMP/$key.src" "$url"
  # Quality 82; a photo that still exceeds 300 KB there steps down by 6 until it fits (not below 58).
  q=82
  while :; do
    convert "$TMP/$key.src" -auto-orient -strip -resize '1024x1024>' -quality "$q" "$OUT/$key.jpg"
    [ "$(stat -c %s "$OUT/$key.jpg")" -gt "$MAX_BYTES" ] && [ "$q" -gt 58 ] || break
    q=$((q - 6))
  done
  echo "$key: $(stat -c %s "$OUT/$key.jpg") bytes at quality $q" >&2
  sleep 1 # Wikimedia asks for gentle clients
done

fail=0
for key in $keys; do
  f="$OUT/$key.jpg"
  if [ ! -s "$f" ]; then echo "missing $f" >&2; fail=1; continue; fi
  size="$(stat -c %s "$f")"
  [ "$size" -le "$MAX_BYTES" ] || { echo "$f is $size bytes, over 300 KB" >&2; fail=1; }
done
for lang in en de; do
  for key in $(jq -r '.. | objects | .photo? // empty' "$ASSETS/inventory.$lang.json"); do
    grep -qx "$key" <<<"$keys" || { echo "inventory.$lang.json names photo $key, not in photos.tsv" >&2; fail=1; }
  done
done
[ "$fail" -eq 0 ] || exit 1
echo "$(wc -w <<<"$keys") photos, $(du -sh "$OUT" | cut -f1)"
