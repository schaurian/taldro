#!/usr/bin/env bash
# Downloads intfloat/multilingual-e5-small into api/models/multilingual-e5-small.
#
# Pinned to a repository COMMIT, not to `main`: a model that changes underneath a committed
# SHA256SUMS is a search that changes meaning without a commit. Run by a developer once, by
# deploy/Dockerfile at image build time, and by CI never -- the image carries the result.
set -euo pipefail
REPO=intfloat/multilingual-e5-small
COMMIT=614241f622f53c4eeff9890bdc4f31cfecc418b3
DEST="${1:-api/models/multilingual-e5-small}"
mkdir -p "$DEST"
for f in config.json tokenizer.json model.safetensors; do
  curl -fsSL --retry 3 -o "$DEST/$f" \
    "https://huggingface.co/$REPO/resolve/$COMMIT/$f"
done
if [ -f api/models/SHA256SUMS ]; then
  (cd "$DEST" && sha256sum -c --strict "$OLDPWD/api/models/SHA256SUMS")
else
  echo "no api/models/SHA256SUMS yet; here are the digests to commit:" >&2
  (cd "$DEST" && sha256sum config.json tokenizer.json model.safetensors)
fi
