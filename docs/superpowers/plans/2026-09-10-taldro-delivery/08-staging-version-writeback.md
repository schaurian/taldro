# Task 8 (conditional): Write the staging chart version into the k8s repository

**This task is skipped. It is kept as a record of the decision and of the fallback, should the assumption ever break.**

The condition it waited on did not occur. ArgoCD 3.3 resolves `targetRevision: ">=0.0.0-0"` against the private OCI chart repository correctly: on 2026-09-11 the `taldro-staging` Application followed the chart from `0.0.0-main.2` to `0.0.0-main.7` with no intervention, which closes spec verification item 1 and removes the reason for a write-back. Nothing below was implemented, and no `K8S_REPO_TOKEN` was created.

The original text follows, unchanged, so the fallback is on record if a future ArgoCD version regresses.

**Files:**
- Modify: `.github/workflows/build.yml` (write-back step), `k8s: clusters/main-ha/apps/taldro-staging/application.yaml` (exact `targetRevision`)
- GitHub secret: `K8S_REPO_TOKEN`

**Interfaces:**
- Consumes: the chart push in `build.yml` (Task 4).
- Produces: a commit on the k8s repository's `main` per build that sets `spec.source.targetRevision` to the chart version just pushed; ArgoCD syncs Git changes immediately through its GitLab webhook.

- [ ] **Step 1: GitLab project access token**

In the k8s GitLab project (`schauer.to/k8s`, project id 75507131): Settings → Access tokens → create `taldro-build` with role Developer and scope `write_repository`, expiry one year. This is a UI step for the user; report `BLOCKED_ON_USER` with that path if no token is provided. Store it in Bitwarden as "GitLab project token — taldro-build (k8s)" and `gh secret set K8S_REPO_TOKEN --repo schaurian/taldro`. The k8s `main` branch must allow Developers to push; if it is protected, the user adds the token's role to the allowed pushers.

- [ ] **Step 2: Pin staging**

In `k8s: clusters/main-ha/apps/taldro-staging/application.yaml` replace `targetRevision: ">=0.0.0-0"` with the exact newest version, e.g. `targetRevision: 0.0.0-main.57`, with the comment `# written by taldro build.yml on every merge to main`. Commit locally `taldro: pin staging chart version for write-back`; the controller pushes.

- [ ] **Step 3: Write-back step**

Append to the `chart` job in `.github/workflows/build.yml`, after `Push chart` and before the ArgoCD refresh:

```yaml
      - name: Write the chart version into the k8s repository
        run: |
          git clone --depth 1 --branch main "https://oauth2:${K8S_REPO_TOKEN}@gitlab.com/schauer.to/k8s.git" "$RUNNER_TEMP/k8s"
          cd "$RUNNER_TEMP/k8s"
          FILE=clusters/main-ha/apps/taldro-staging/application.yaml
          sed -i -E "s|^(\s*targetRevision:).*|\1 ${VERSION}  # written by taldro build.yml on every merge to main|" "$FILE"
          git -c user.name=taldro-build -c user.email=taldro-build@users.noreply.github.com \
            commit -am "taldro-staging: chart ${VERSION}" || { echo "no change"; exit 0; }
          git push origin HEAD:main
        env:
          K8S_REPO_TOKEN: ${{ secrets.K8S_REPO_TOKEN }}
          VERSION: 0.0.0-main.${{ github.run_number }}
```

`sed` is enough because the file has exactly one `targetRevision:` line; add a guard `grep -c '^\s*targetRevision:' "$FILE" | grep -qx 1` before it so a second occurrence fails loudly.

- [ ] **Step 4: Verify and commit**

After merge, one build run: the k8s repository shows the new commit on `main`, the GitLab pipeline for it passes (`validate-manifests` still skips the app), and `kubectl --context admin@k8s -n argocd get app taldro-staging` reports the new version within a minute of the push.

```bash
git add .github/workflows/build.yml
git commit -m "ci: write the staging chart version into the k8s repository"
```
