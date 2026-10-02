#!/usr/bin/env bash
# Checks every listing text against its store's limit (characters, trailing newline ignored). Exit 1 on any overrun.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
limit() {
  case "$1" in
    */title.txt | */name.txt | */subtitle.txt) echo 30 ;;
    */short_description.txt) echo 80 ;;
    */keywords.txt) echo 100 ;;
    */promotional_text.txt) echo 170 ;;
    play/*/changelogs/*.txt) echo 500 ;;
    *) echo 4000 ;;
  esac
}
fail=0
for f in play/*/*.txt play/*/changelogs/*.txt appstore/*/*.txt; do
  n="$(tr -d '\n' <"$f" | wc -m)"
  max="$(limit "$f")"
  if [ "$n" -gt "$max" ]; then echo "TOO LONG $n/$max $f"; fail=1; else echo "ok $n/$max $f"; fi
done
exit "$fail"
