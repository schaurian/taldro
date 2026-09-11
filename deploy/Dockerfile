# syntax=docker/dockerfile:1@sha256:ecfaec9ed6d810b56388c508f4121597bfbba70d41a6dfeee4d8cad5f295fc32

# ---- cargo-chef caches the dependency build as its own layer
FROM rust:1.94-bookworm@sha256:6ae102bdbf528294bc79ad6e1fae682f6f7c2a6e6621506ba959f9685b308a55 AS chef
RUN cargo install cargo-chef --locked
WORKDIR /app

FROM chef AS planner
COPY api/ .
RUN cargo chef prepare --recipe-path recipe.json

FROM chef AS builder
COPY --from=planner /app/recipe.json recipe.json
RUN cargo chef cook --release --recipe-path recipe.json
COPY api/ .
ARG TALDRO_VERSION=dev
ENV SQLX_OFFLINE=true TALDRO_VERSION=${TALDRO_VERSION}
RUN cargo build --release --locked --bin taldro \
 && strip target/release/taldro

# ---- runtime: distroless with libgcc/libstdc++ for Rust's std, no shell, non-root uid 65532
FROM gcr.io/distroless/cc-debian12:nonroot@sha256:9dac0a79194e45a7da0158a9c6da57b217585af0786db3845d1f0ec1a0dd182f
COPY --from=builder /app/target/release/taldro /usr/local/bin/taldro
USER nonroot
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/taldro"]
CMD ["serve"]
