#!/usr/bin/env bash
# The print agent's CUPS tests against a real cupsd (label printers plan, decided question 20).
#   print-agent/tests/cups/cupsd-tests.sh [extra nextest arguments]
# Host networking and a random port, so concurrent runs on the w0 runners never collide. The
# printed files land under RUNNER_TEMP in CI (shared by the runner and its Docker daemon) and in a
# fresh temporary directory elsewhere. The container and the directory always go, pass or fail;
# the image stays, under one tag, so the next run reuses it. It never touches the host's own
# CUPS: everything runs inside the container.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
AGENT="$(cd "$HERE/../.." && pwd)"
IMAGE=taldro-test-cups:local
docker build -q -t "$IMAGE" "$HERE" >/dev/null
PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')
if [ -n "${RUNNER_TEMP:-}" ]; then
  PRINTED="$RUNNER_TEMP/taldro-printed-$PORT-$$"
  mkdir -p "$PRINTED"
else
  PRINTED="$(mktemp -d)"
fi
chmod 0777 "$PRINTED"
NAME="taldro-cups-$PORT-$$"
cleanup() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  # The backend's files belong to CUPS's `lp` user, but the directory is this user's, so they go.
  rm -rf "$PRINTED"
}
trap cleanup EXIT
docker run -d --name "$NAME" --network host -e CUPS_PORT="$PORT" -v "$PRINTED:/printed" "$IMAGE" >/dev/null
for _ in $(seq 1 150); do
  docker logs "$NAME" 2>&1 | grep -qx ready && break
  sleep 0.2
done
docker logs "$NAME" 2>&1 | grep -qx ready || { docker logs "$NAME" >&2; echo "cupsd did not come up" >&2; exit 1; }
cd "$AGENT"
status=0
TALDRO_TEST_CUPS="http://127.0.0.1:$PORT" TALDRO_TEST_PRINTED="$PRINTED" \
  cargo nextest run --features cups-tests --test cups_run "$@" || status=$?
if [ "$status" -ne 0 ]; then
  echo "--- cupsd error_log ---" >&2
  docker logs "$NAME" 2>&1 | tail -40 >&2
fi
exit "$status"
