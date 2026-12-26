# syntax=docker/dockerfile:1@sha256:572cebbc2b15e6f84c077742952674889cb63cd5e9b80abdffcbe587b6f19183

# ---- cargo-chef caches the dependency build as its own layer
FROM rust:1.100-bookworm@sha256:348bbd81d9ca743b08e1093f830fb4c0460cedbf34e99689bb8f68872a33efd8 AS chef
RUN cargo install cargo-chef --locked
WORKDIR /app

FROM chef AS planner
COPY api/ .
RUN cargo chef prepare --recipe-path recipe.json

FROM chef AS builder
COPY --from=planner /app/recipe.json recipe.json
RUN cargo chef cook --release --recipe-path recipe.json
COPY api/ .
# What the binary reports (`taldro::version()`, GET /api/v1/server). CI and the release pass the
# image tag. A build from a checkout passes nothing and names itself after the release its source
# is at or after, `v<version.txt>-source` -- never a bare `dev` a bug report cannot place.
COPY version.txt /version.txt
ARG TALDRO_VERSION=
ENV SQLX_OFFLINE=true
RUN TALDRO_VERSION="${TALDRO_VERSION:-v$(cat /version.txt)-source}" \
    cargo build --release --locked --bin taldro \
 && strip target/release/taldro

# ---- the embedding model, in a layer of its own
#
# Its own stage and its own COPY so the layer's content -- and therefore its digest -- changes only
# when the pinned commit does. Every sha-* image that follows reuses it, so a node pulls these
# ~449 MiB once however many deploys go past. ~467 MB on top of an image that is otherwise ~90 MB;
# TALDRO_EMBEDDINGS=off never opens the files, so the cost is disk and not memory.
#
# Built on `chef` rather than a curl image, deliberately: rust:1.100-bookworm already has curl and
# sha256sum and is already pinned by digest above, so this adds no second base image to trust, to
# renovate and to audit. Nothing of this stage reaches the runtime image except the three files.
#
# The commit is pinned here AND in scripts/fetch-embedding-model.sh, and api/models/SHA256SUMS is
# what makes the duplication safe: if the two ever disagree, or if HuggingFace serves anything but
# the bytes this repository was built against, `sha256sum -c --strict` fails the build.
FROM chef AS model
WORKDIR /model
COPY api/models/SHA256SUMS ./
RUN REPO=intfloat/multilingual-e5-small; \
    COMMIT=614241f622f53c4eeff9890bdc4f31cfecc418b3; \
    for f in config.json tokenizer.json model.safetensors; do \
      curl -fsSL --retry 3 -o "$f" "https://huggingface.co/$REPO/resolve/$COMMIT/$f"; \
    done \
 && sha256sum -c --strict SHA256SUMS \
 && rm -f SHA256SUMS

# ---- runtime: distroless with libgcc/libstdc++ for Rust's std, no shell, non-root uid 65532
# An empty directory for scheduled backups (TALDRO_BACKUP_DIR), owned by `nonroot`. Distroless has
# no shell to mkdir with, and a new named volume mounted here takes this directory's owner -- so
# selfhost/compose.yml's `backups` volume is writable without a root init container.
FROM chef AS dirs
RUN mkdir -p /dirs/backups

FROM gcr.io/distroless/cc-debian12:nonroot@sha256:9dac0a79194e45a7da0158a9c6da57b217585af0786db3845d1f0ec1a0dd182f
COPY --from=builder /app/target/release/taldro /usr/local/bin/taldro
# TALDRO_EMBEDDINGS_DIR's default. Read-only to the process, which is all the embedder needs: it
# mmaps model.safetensors and never writes.
COPY --from=model /model /usr/share/taldro/models/multilingual-e5-small
COPY --from=dirs --chown=65532:65532 /dirs/backups /var/lib/taldro/backups
USER nonroot
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/taldro"]
CMD ["serve"]
