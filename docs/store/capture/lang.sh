# shellcheck shell=bash disable=SC2034  # sourced; the callers use the variables
# The per-language words the flows type and tap; sourced by capture-ios.sh and capture-android.sh.
# lang_vars <en|de>: sets BOX_TAG ASK_Q to match api/assets/demo/inventory.<lang>.json.
lang_vars() {
  case "$1" in
    en) BOX_TAG=tt-campinggearbox22; ASK_Q="Where are the string lights?" ;;
    de) BOX_TAG=tt-campingsachen222; ASK_Q="Wo sind die Lichterketten?" ;;
    *) echo "unknown language $1 (en|de)" >&2; return 1 ;;
  esac
}
