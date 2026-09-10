# Task 5: Release pipeline

**Files:**
- Create: `version.txt`, `release-please-config.json`, `.release-please-manifest.json`, `.github/workflows/release.yml`
- Modify: `api/src/lib.rs`, `api/src/main.rs`, `api/src/openapi.rs`, `api/openapi.json`, `api/Cargo.toml` (version from `TALDRO_VERSION`)
- Test: `api/src/lib.rs` unit test for `version()`

**Interfaces:**
- Consumes: Dockerfile build arg `TALDRO_VERSION` (Task 2), chart (Task 3), CI checks and the `taldro-ci` ArgoCD token (Task 4).
- Produces: `vX.Y.Z` tags and GitHub releases; image `ghcr.io/schaurian/taldro-api:vX.Y.Z`; chart `oci://ghcr.io/schaurian/charts/taldro:X.Y.Z`; `taldro::version()`.

- [ ] **Step 1: Version in the binary (TDD)**

Add to `api/src/lib.rs`:

```rust
/// The version the binary reports: `TALDRO_VERSION` set at build time by CI, else the crate version.
pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or(env!("CARGO_PKG_VERSION"))
}

#[cfg(test)]
mod version_tests {
    #[test]
    fn version_is_never_empty() {
        assert!(!super::version().is_empty());
    }
}
```

Run `cargo test version_is_never_empty` from `api/`: fails with "cannot find function `version`" before, passes after.

Use it: in `api/src/main.rs` change the clap attribute to `#[command(name = "taldro", version = taldro::version(), about = ...)]`; in `api/src/openapi.rs` set the document's `info.version` to `crate::version()` inside the existing `Modify` implementation (`openapi.info.version = crate::version().to_owned();`). Regenerate `api/openapi.json` (`mise run api:openapi`) and confirm `info.version` is `0.0.0` locally, then `TALDRO_VERSION=v9.9.9 cargo run -q -- openapi | grep '"version"'` prints `v9.9.9`. Remove the `# x-release-please-version` comment from `api/Cargo.toml`: that file stays at `0.0.0` on purpose, because bumping it would invalidate `Cargo.lock` under `--locked`.

- [ ] **Step 2: release-please files**

`version.txt`:

```
0.0.0
```

`.release-please-manifest.json`:

```json
{ ".": "0.0.0" }
```

`release-please-config.json`. With `bump-minor-pre-major` and no `bump-patch-for-minor-pre-major`, the first `feat:` on `main` bumps `0.0.0` to `0.1.0`; `initial-version` states the same intent for release-please versions that honour it.

```json
{
  "$schema": "https://raw.githubusercontent.com/googleapis/release-please/main/schemas/config.json",
  "release-type": "simple",
  "bump-minor-pre-major": true,
  "initial-version": "0.1.0",
  "include-component-in-tag": false,
  "include-v-in-tag": true,
  "changelog-sections": [
    { "type": "feat", "section": "Features" },
    { "type": "fix", "section": "Bug Fixes" },
    { "type": "perf", "section": "Performance" },
    { "type": "refactor", "section": "Refactoring" },
    { "type": "build", "section": "Build" },
    { "type": "ci", "section": "CI", "hidden": true },
    { "type": "chore", "section": "Chores", "hidden": true },
    { "type": "docs", "section": "Documentation", "hidden": true },
    { "type": "test", "section": "Tests", "hidden": true }
  ],
  "packages": {
    ".": {
      "extra-files": [
        { "type": "yaml", "path": "deploy/helm/taldro/Chart.yaml", "jsonpath": "$.version" },
        { "type": "yaml", "path": "deploy/helm/taldro/Chart.yaml", "jsonpath": "$.appVersion" }
      ]
    }
  }
}
```

If the action rejects `initial-version` as unknown, remove the key; the `bump-minor-pre-major` rule alone yields `0.1.0` for a first release that contains at least one `feat:` commit, which `main` will.

- [ ] **Step 3: Workflow**

Create `.github/workflows/release.yml`. Releases created with `GITHUB_TOKEN` do not trigger other workflows, so publishing runs in the same workflow, gated on release-please's outputs. Permissions are per job.

```yaml
name: Release

on:
  push:
    branches: [main]

permissions: {}

concurrency:
  group: release-main
  cancel-in-progress: false

env:
  IMAGE: ghcr.io/schaurian/taldro-api
  CHARTS: oci://ghcr.io/schaurian/charts

jobs:
  release-please:
    runs-on: arc-runner-taldro
    permissions:
      contents: write
      pull-requests: write
    outputs:
      release_created: ${{ steps.rp.outputs.release_created }}
      tag_name: ${{ steps.rp.outputs.tag_name }}
      version: ${{ steps.rp.outputs.version }}
    steps:
      - uses: googleapis/release-please-action@<sha> # v4.x
        id: rp
        with:
          config-file: release-please-config.json
          manifest-file: .release-please-manifest.json

  publish:
    needs: release-please
    if: needs.release-please.outputs.release_created == 'true'
    runs-on: arc-runner-taldro
    permissions:
      contents: read
      packages: write
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          ref: ${{ needs.release-please.outputs.tag_name }}
          persist-credentials: false
      - uses: docker/setup-buildx-action@<sha> # v3.x
      - uses: docker/login-action@<sha> # v3.x
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
      - uses: docker/build-push-action@<sha> # v6.x
        with:
          context: .
          file: deploy/Dockerfile
          push: true
          platforms: linux/amd64
          tags: ${{ env.IMAGE }}:${{ needs.release-please.outputs.tag_name }}
          build-args: TALDRO_VERSION=${{ needs.release-please.outputs.tag_name }}
          cache-from: type=gha,scope=taldro-api
          cache-to: type=gha,scope=taldro-api,mode=max
          provenance: false
      - uses: azure/setup-helm@<sha> # v4.x
      - name: Package and push the release chart
        run: |
          echo "$GITHUB_TOKEN" | helm registry login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
          helm package deploy/helm/taldro --version "$VERSION" --app-version "$TAG" -d dist
          helm push "dist/taldro-${VERSION}.tgz" "$CHARTS"
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          GITHUB_ACTOR: ${{ github.actor }}
          VERSION: ${{ needs.release-please.outputs.version }}
          TAG: ${{ needs.release-please.outputs.tag_name }}
      - name: Refresh ArgoCD prod (best-effort)
        continue-on-error: true
        run: |
          curl -sSf -X GET "${ARGOCD_SERVER}/api/v1/applications/taldro-prod?refresh=normal" \
            -H "Authorization: Bearer ${ARGOCD_AUTH_TOKEN}" -o /dev/null -w "ArgoCD refresh: HTTP %{http_code}\n"
        env:
          ARGOCD_SERVER: ${{ secrets.ARGOCD_SERVER }}
          ARGOCD_AUTH_TOKEN: ${{ secrets.ARGOCD_AUTH_TOKEN }}
```

The signed APK job is added by the app plan later, after `release-please` in the same workflow.

- [ ] **Step 4: Verify**

- `mise run workflows:lint` clean.
- `cargo test`, `mise run api:openapi:check` pass; `api/openapi.json` committed with the regenerated `info.version`.
- After this PR is merged: `gh pr list --search "chore(main): release"` shows the release PR release-please opened, with `version.txt` and `Chart.yaml` at `0.1.0` and a CHANGELOG entry per conventional commit on `main`. If it shows `0.0.1`, the config is wrong: fix it in a follow-up PR before merging the release PR. The controller merges the release PR when it is correct; the `publish` job is verified on that run.

- [ ] **Step 5: Commit**

```bash
git add version.txt release-please-config.json .release-please-manifest.json .github/workflows/release.yml api/src/lib.rs api/src/main.rs api/src/openapi.rs api/openapi.json api/Cargo.toml
git commit -m "ci: release-please with versioned image and chart publishing"
```
