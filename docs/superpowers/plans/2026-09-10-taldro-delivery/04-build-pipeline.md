# Task 4: Build pipeline for main

**Files:**
- Create: `.github/workflows/build.yml`
- Modify: `k8s: clusters/main-ha/argocd-config/values.yaml` (`taldro-ci` account and policy; committed locally, pushed by the controller after review)
- GitHub secrets: `ARGOCD_SERVER`, `ARGOCD_AUTH_TOKEN`
- Branch protection on `main`

**Interfaces:**
- Consumes: `deploy/Dockerfile` (Task 2), chart `deploy/helm/taldro` (Task 3), CI job names from Tasks 1 to 3.
- Produces: `ghcr.io/schaurian/taldro-api:sha-<7>` and chart `oci://ghcr.io/schaurian/charts/taldro-staging:0.0.0-main.<run>` on every green `main`; a best-effort ArgoCD refresh of `taldro-staging`; the `taldro-ci` ArgoCD account Task 5 reuses.

- [ ] **Step 1: Workflow**

Create `.github/workflows/build.yml` (SHAs per the README table; `permissions` per job):

```yaml
name: Build

on:
  workflow_run:
    workflows: [CI]
    types: [completed]
    branches: [main]

permissions: {}

concurrency:
  group: build-main
  cancel-in-progress: false

env:
  IMAGE: ghcr.io/schaurian/taldro-api
  CHARTS: oci://ghcr.io/schaurian/charts

jobs:
  image:
    if: github.event.workflow_run.conclusion == 'success'
    runs-on: arc-runner-taldro
    permissions:
      contents: read
      packages: write
    outputs:
      tag: ${{ steps.meta.outputs.tag }}
      digest: ${{ steps.build.outputs.digest }}
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          ref: ${{ github.event.workflow_run.head_sha }}
          persist-credentials: false
      - name: Compute tag
        id: meta
        run: echo "tag=sha-${HEAD_SHA::7}" >> "$GITHUB_OUTPUT"
        env:
          HEAD_SHA: ${{ github.event.workflow_run.head_sha }}
      - uses: docker/setup-buildx-action@<sha> # v3.x
      - uses: docker/login-action@<sha> # v3.x
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}
      - uses: docker/build-push-action@<sha> # v6.x
        id: build
        with:
          context: .
          file: deploy/Dockerfile
          push: true
          platforms: linux/amd64
          tags: ${{ env.IMAGE }}:${{ steps.meta.outputs.tag }}
          build-args: TALDRO_VERSION=${{ steps.meta.outputs.tag }}
          cache-from: type=gha,scope=taldro-api
          cache-to: type=gha,scope=taldro-api,mode=max
          provenance: false

  chart:
    needs: image
    runs-on: arc-runner-taldro
    permissions:
      contents: read
      packages: write
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          ref: ${{ github.event.workflow_run.head_sha }}
          persist-credentials: false
      - uses: azure/setup-helm@<sha> # v4.x
      - name: Login to the chart registry
        run: echo "$GITHUB_TOKEN" | helm registry login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
          GITHUB_ACTOR: ${{ github.actor }}
      - name: Package as taldro-staging
        run: |
          sed -i 's/^name: taldro$/name: taldro-staging/' deploy/helm/taldro/Chart.yaml
          helm package deploy/helm/taldro --version "0.0.0-main.${RUN_NUMBER}" --app-version "$TAG" -d dist
          ls dist
        env:
          RUN_NUMBER: ${{ github.run_number }}
          TAG: ${{ needs.image.outputs.tag }}
      - name: Push chart
        run: helm push "dist/taldro-staging-0.0.0-main.${RUN_NUMBER}.tgz" "$CHARTS"
        env:
          RUN_NUMBER: ${{ github.run_number }}
      # Best-effort. The runner namespace cannot reach in-cluster addresses, so this goes through the
      # public endpoint; if it fails, ArgoCD's own Helm poll picks the chart up within ~3 minutes.
      - name: Refresh ArgoCD staging (best-effort)
        continue-on-error: true
        run: |
          curl -sSf -X GET "${ARGOCD_SERVER}/api/v1/applications/taldro-staging?refresh=normal" \
            -H "Authorization: Bearer ${ARGOCD_AUTH_TOKEN}" -o /dev/null -w "ArgoCD refresh: HTTP %{http_code}\n"
        env:
          ARGOCD_SERVER: ${{ secrets.ARGOCD_SERVER }}
          ARGOCD_AUTH_TOKEN: ${{ secrets.ARGOCD_AUTH_TOKEN }}
```

`provenance: false` keeps the pushed manifest a plain image so `helm`, ArgoCD tooling and `docker pull` by tag behave the same.

- [ ] **Step 2: ArgoCD account for CI**

ArgoCD on main-ha has only the `admin` account. Add a least-privilege one in `k8s: clusters/main-ha/argocd-config/values.yaml`:

```yaml
configs:
  rbac:
    policy.csv: |
      g, admin, role:admin
      # taldro CI refreshes its two applications after publishing a chart (build.yml, release.yml)
      p, taldro-ci, applications, get, default/taldro-*, allow
  cm:
    accounts.admin: apiKey, login
    accounts.taldro-ci: apiKey
```

(keep every existing key; only the two `taldro-ci` lines are new). Validate with `scripts/ci/validate-manifests.sh`, commit locally `argocd: taldro-ci account for chart refreshes`; the controller pushes after review.

After ArgoCD has synced the change (`kubectl --context admin@k8s -n argocd get cm argocd-cm -o yaml | grep taldro-ci`), mint the token with the admin credentials from `k8s: clusters/main-ha/secrets/argocd-rest-auth.yaml` (keys `USER` and `PASSWORD`):

```bash
cd ~/Sync/code/k8s
ARGO=https://argocd.schauer.to
U=$(sops -d --extract '["stringData"]["USER"]' clusters/main-ha/secrets/argocd-rest-auth.yaml)
P=$(sops -d --extract '["stringData"]["PASSWORD"]' clusters/main-ha/secrets/argocd-rest-auth.yaml)
SESSION=$(curl -sf "$ARGO/api/v1/session" -H 'content-type: application/json' -d "{\"username\":\"$U\",\"password\":\"$P\"}" | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
TOKEN=$(curl -sf -X POST "$ARGO/api/v1/account/taldro-ci/token" -H "Authorization: Bearer $SESSION" -H 'content-type: application/json' -d '{"name":"github-actions"}' | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $TOKEN" "$ARGO/api/v1/applications/schautrack-staging"   # 403 expected: not in the policy
```

If the `USER` is not `admin`, it must at least have `accounts, update` in the policy for token creation; if the session call fails with 401, the credentials in that secret are stale: report it, do not guess passwords. Store the token in Bitwarden as "taldro ArgoCD CI token" (AI Access collection) and set the secrets:

```bash
gh secret set ARGOCD_SERVER --repo schaurian/taldro --body "$ARGO"
printf '%s' "$TOKEN" | gh secret set ARGOCD_AUTH_TOKEN --repo schaurian/taldro
```

The 200 check against `taldro-staging` becomes possible after Task 6; record the 403 result now and the 200 in Task 6's report.

- [ ] **Step 3: Branch protection**

Requires a PR for every change, including by the owner, with the CI checks green and the branch up to date:

```bash
gh api -X PUT repos/schaurian/taldro/branches/main/protection --input - <<'EOF'
{
  "required_status_checks": { "strict": true, "contexts": ["pr-title", "workflows", "api", "api-fuzz", "chart"] },
  "enforce_admins": true,
  "required_pull_request_reviews": { "required_approving_review_count": 0 },
  "restrictions": null,
  "required_linear_history": true,
  "allow_force_pushes": false,
  "allow_deletions": false,
  "required_conversation_resolution": false
}
EOF
gh api repos/schaurian/taldro/branches/main/protection --jq '{checks: .required_status_checks.contexts, admins: .enforce_admins.enabled, linear: .required_linear_history.enabled, pr: .required_pull_request_reviews.required_approving_review_count}'
```

Any PR still open at this point whose head predates `ci.yml` has no check results and cannot be merged until it is rebased onto `main`; list such PRs in the report.

- [ ] **Step 4: Verify**

Before merge: `mise run workflows:lint` passes on `build.yml`; the ArgoCD account token works (Step 2). After this PR is merged: `gh run list --workflow Build --limit 1` and `gh run view <id>` green; `gh api /user/packages/container/taldro-api/versions --jq '.[0].metadata.container.tags'` shows `sha-<7>`; `gh api "/user/packages/container/charts%2Ftaldro-staging/versions" --jq '.[0].metadata.container.tags'` shows `0.0.0-main.<run>`; `helm registry login ghcr.io -u schaurian --password-stdin <<< "$(bw get password 'GitHub PAT — k8s-home ghcr pull')"` then `helm show chart oci://ghcr.io/schaurian/charts/taldro-staging --version 0.0.0-main.<run>` prints the chart, and `helm show chart oci://ghcr.io/schaurian/charts/taldro-staging --version '>=0.0.0-0'` resolves to the newest one (spec verification item 1, helm side). Record which of these ran before and after the merge.

- [ ] **Step 5: Commit**

```bash
git add .github/workflows/build.yml
git commit -m "ci: build sha image and staging chart on main, refresh ArgoCD"
```
