# Task 6: Staging and prod on main-ha

All files in this task live in the k8s repository (`~/Sync/code/k8s`). Read its `CLAUDE.md` first and follow it. Work on `main`, commit locally in the steps below, never push: the controller pushes after the task review is clean and `scripts/ci/validate-manifests.sh` passes.

**Files:**
- Create: `clusters/main-ha/apps/taldro-staging/application.yaml`, `clusters/main-ha/apps/taldro-prod/application.yaml`
- Create: `clusters/main-ha/secrets/taldro-staging-secrets.yaml`, `taldro-prod-secrets.yaml`, `taldro-staging-ghcr-pull.yaml`, `taldro-prod-ghcr-pull.yaml`, `taldro-staging-backup-repo.yaml`, `taldro-prod-backup-repo.yaml`, `taldro-staging-sftp-config.yaml`, `taldro-prod-sftp-config.yaml`, `argocd-taldro-charts.yaml` (all SOPS-encrypted)
- Create: `clusters/main-ha/apps/k8up-schedules/taldro-{staging,prod}-{repo,podconfig,schedule,passwd}.yaml` (dropped into the directory; that app is a directory source and must not get a `kustomization.yaml`)
- Modify: `clusters/main-ha/apps/kustomization.yaml`, `clusters/main-ha/apps/victoria-metrics/values.yaml`, `CLAUDE.md` (backup minute table)

**Interfaces:**
- Consumes: chart `taldro-staging` on ghcr (Task 4 has run at least once), chart `taldro` (after the first release), the example values from Task 3, the read:packages PAT from `~/Sync/code/k8s-home/cluster-secrets-ghcr-pull.yaml`, the `taldro-ci` ArgoCD token (Task 4).
- Produces: ArgoCD apps `taldro-staging` and `taldro-prod`; `https://staging.api.taldro.com` and `https://api.taldro.com`; a `taldro` scrape job in VictoriaMetrics.

- [ ] **Step 1: Secrets (plaintext first, then encrypt in place)**

Generate values:

```bash
cd ~/Sync/code/k8s
STAGING_PG=$(openssl rand -base64 30 | tr -d '/+=' | cut -c1-32)
PROD_PG=$(openssl rand -base64 30 | tr -d '/+=' | cut -c1-32)
STAGING_RESTIC=$(openssl rand -base64 45 | tr -d '/+=' | cut -c1-48)
PROD_RESTIC=$(openssl rand -base64 45 | tr -d '/+=' | cut -c1-48)
# The k8s-home file holds two Secret documents (phenoform-staging, phenoform); take .dockerconfigjson from the one named ghcr-pull in namespace phenoform.
GHCR_DOCKERCONFIG=$(sops -d ~/Sync/code/k8s-home/cluster-secrets-ghcr-pull.yaml | python3 -c 'import sys,yaml; docs=[d for d in yaml.safe_load_all(sys.stdin) if d and d["metadata"]["namespace"]=="phenoform"]; print(docs[0]["data"][".dockerconfigjson"])')
GHCR_PAT=$(echo "$GHCR_DOCKERCONFIG" | base64 -d | python3 -c 'import json,sys,base64; a=json.load(sys.stdin)["auths"]["ghcr.io"]["auth"]; print(base64.b64decode(a).decode().split(":",1)[1])')
```

Write each file below, then `sops -e -i <file>` (the repository's `.sops.yaml` rule covers `clusters/main-ha/secrets/*.yaml`). Before committing: `grep -L '^sops:' clusters/main-ha/secrets/taldro-*.yaml clusters/main-ha/secrets/argocd-taldro-charts.yaml` prints nothing, and `git diff --cached` shows only `ENC[` values.

`taldro-staging-secrets.yaml`:

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: taldro-staging
  namespace: taldro-staging
type: Opaque
stringData:
  POSTGRES_PASSWORD: "<STAGING_PG>"
  DATABASE_URL: "postgres://taldro:<STAGING_PG>@taldro-staging-postgresql:5432/taldro"
```

`taldro-prod-secrets.yaml`: the same with `taldro-prod` names and `<PROD_PG>`.

`taldro-staging-ghcr-pull.yaml` (and `-prod-` with its namespace):

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: ghcr-pull
  namespace: taldro-staging
type: kubernetes.io/dockerconfigjson
data:
  .dockerconfigjson: <GHCR_DOCKERCONFIG>
```

`taldro-staging-backup-repo.yaml` (and `-prod-`):

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: backup-repo
  namespace: taldro-staging
type: Opaque
stringData:
  password: "<STAGING_RESTIC>"
```

`taldro-staging-sftp-config.yaml` (and `-prod-`): `sops -d clusters/main-ha/secrets/schautrack-staging-sftp-config.yaml`, change only `metadata.namespace` (the storage box key and known_hosts are shared by every app), write, encrypt.

`argocd-taldro-charts.yaml` (ArgoCD 3.3 still accepts `type: helm` with `enableOCI` for Helm OCI registries; verify in Step 5 that the app resolves, and if the UI shows the repository as unsupported, change to `type: oci` and record it):

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: taldro-charts
  namespace: argocd
  labels:
    argocd.argoproj.io/secret-type: repository
type: Opaque
stringData:
  name: taldro-charts
  type: helm
  url: ghcr.io/schaurian/charts
  enableOCI: "true"
  username: schaurian
  password: "<GHCR_PAT>"
```

Bitwarden, one item each, in the AI Access collection of the Lobster organisation (`bw create item` with `organizationId` and `collectionIds`): "taldro staging postgres" (`STAGING_PG`), "taldro prod postgres" (`PROD_PG`), "taldro staging restic" (`STAGING_RESTIC`), "taldro prod restic" (`PROD_RESTIC`). Confirm with `bw list items --search taldro`. The PAT is already stored as "GitHub PAT — k8s-home ghcr pull"; confirm it is there, do not add a copy.

Commit: `taldro: staging and prod secrets` (secrets files only).

- [ ] **Step 2: ArgoCD applications**

`clusters/main-ha/apps/taldro-staging/application.yaml`. The values are a raw `helm.values` string rather than `valuesObject` on purpose: the GitLab CI guard `scripts/ci/check-helm-values-render.py` resolves `valuesObject` charts over the network and would fail on this private registry; it skips raw `values` with an explicit reason.

```yaml
apiVersion: argoproj.io/v1alpha1
kind: Application
metadata:
  name: taldro-staging
  namespace: argocd
  finalizers:
    - resources-finalizer.argocd.argoproj.io
spec:
  project: default
  source:
    # Private OCI chart on ghcr; credentials in the taldro-charts repository secret.
    repoURL: ghcr.io/schaurian/charts
    chart: taldro-staging
    # Every merge to main publishes 0.0.0-main.<run>; the -0 suffix admits prereleases.
    targetRevision: ">=0.0.0-0"
    helm:
      # Raw values on purpose: scripts/ci/check-helm-values-render.py skips these (private registry).
      values: |
        image:
          repository: ghcr.io/schaurian/taldro-api
        imagePullSecrets:
          - name: ghcr-pull
        existingSecret: taldro-staging
        config:
          trashRetentionDays: 7
          rustLog: "info,taldro=debug"
        ingress:
          enabled: true
          className: traefik
          annotations:
            traefik.ingress.kubernetes.io/router.entrypoints: websecure
            cert-manager.io/cluster-issuer: letsencrypt-prod
          hosts:
            - host: staging.api.taldro.com
              paths:
                - path: /
                  pathType: Prefix
          tls:
            - hosts:
                - staging.api.taldro.com
              secretName: taldro-staging-tls
        resources:
          requests:
            cpu: 50m
            memory: 64Mi
          limits:
            cpu: 500m
            memory: 256Mi
        postgresql:
          persistence:
            size: 5Gi
            storageClass: longhorn
            annotations:
              k8up.io/backup: "false"
          podAnnotations:
            k8up.io/backupcommand: pg_dump -U taldro -d taldro
            k8up.io/file-extension: .sql
  destination:
    server: https://kubernetes.default.svc
    namespace: taldro-staging
  syncPolicy:
    automated:
      prune: true
      selfHeal: true
    syncOptions:
      - CreateNamespace=true
```

`clusters/main-ha/apps/taldro-prod/application.yaml`: same shape with `chart: taldro`, `targetRevision: ">=0.1.0 <100.0.0"`, namespace `taldro-prod`, `existingSecret: taldro-prod`, `trashRetentionDays: 30`, `rustLog: info`, host `api.taldro.com`, TLS secret `taldro-prod-tls`, `size: 10Gi`, and a comment that the app stays Unknown until the first release publishes chart `taldro`.

In `clusters/main-ha/apps/kustomization.yaml` add `- taldro-staging/application.yaml` and `- taldro-prod/application.yaml` after `- schautrack-staging/application.yaml` (entries are files; no per-app kustomization files).

Commit: `taldro: staging and prod applications`.

- [ ] **Step 3: k8up schedules and the minute table**

Copy the four `schautrack-staging-*.yaml` files in `clusters/main-ha/apps/k8up-schedules/` to `taldro-staging-*.yaml` and change: every `namespace:` to `taldro-staging`, resource names to `taldro-staging-backup`, the repo path to `sftp:u509411-sub7.your-storagebox.de:./taldro-staging`, the schedules to `50 * * * *` (backup), `50 3 * * 0` (check), `50 5 * * 0` (prune). Same for prod with `taldro-prod`, `./taldro-prod`, minute `55`. Keep the retention block (24 hourly, 7 daily, 4 weekly, 12 monthly). Do not create a `kustomization.yaml` in that directory.

Add two rows to the "Current Backup Targets" table in `CLAUDE.md`: `taldro-staging | :50 | taldro-staging-schedule.yaml` and `taldro-prod | :55 | taldro-prod-schedule.yaml`.

Commit: `taldro: k8up schedules for staging and prod`.

- [ ] **Step 4: VictoriaMetrics scrape job**

In `clusters/main-ha/apps/victoria-metrics/values.yaml`, add to `scrape_configs` after the `monitoring-pods` job:

```yaml
        - job_name: taldro
          kubernetes_sd_configs:
            - role: endpoints
              namespaces:
                names: [taldro-staging, taldro-prod]
          relabel_configs:
            - source_labels: [__meta_kubernetes_service_label_app_kubernetes_io_component]
              action: keep
              regex: api
            - source_labels: [__meta_kubernetes_endpoint_port_name]
              action: keep
              regex: http
            - source_labels: [__meta_kubernetes_namespace]
              target_label: namespace
            - source_labels: [__meta_kubernetes_pod_name]
              target_label: pod
          metrics_path: /metrics
```

The chart's NetworkPolicy already admits the `monitoring` namespace on the API port. Commit: `victoria-metrics: scrape taldro`.

- [ ] **Step 5: Validate and hand over**

From the k8s repo root: `scripts/ci/validate-manifests.sh` passes (the taldro apps are reported as skipped by the helm render guard, with the raw-values reason). Report the four commit SHAs and `git diff origin/main..HEAD --stat`. Do not push.

- [ ] **Step 6: Verify on the cluster (after the controller has pushed; read-only kubectl)**

```bash
kubectl --context admin@k8s -n argocd get app taldro-staging taldro-prod secrets k8up-schedules victoria-metrics
kubectl --context admin@k8s -n taldro-staging get pods,svc,ingress,pvc,networkpolicy
kubectl --context admin@k8s -n taldro-staging logs deploy/taldro-staging --tail=20
kubectl --context admin@k8s -n taldro-staging get certificate
curl -sS https://staging.api.taldro.com/readyz
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $(bw get password 'taldro ArgoCD CI token')" https://argocd.schauer.to/api/v1/applications/taldro-staging
```

Expected: `taldro-staging` Synced and Healthy on the newest `0.0.0-main.N`; API pod Running with `migrations applied` and `listening` in the log; Postgres Running; the certificate Ready and `/readyz` returning `{"status":"ready"}` over TLS (DNS is delegated); the ArgoCD check 200; `taldro-prod` Unknown/OutOfSync until a release exists (say so). Metrics: `kubectl --context admin@k8s -n monitoring port-forward svc/victoria-metrics-victoria-metrics-single-server 8428` (adjust the service name from `kubectl get svc -n monitoring`) then `curl -s 'localhost:8428/api/v1/query?query=up{job="taldro"}'` shows the staging target with value 1.

Prerelease resolution (spec verification item 1): if `taldro-staging` reports that no version matches `>=0.0.0-0`, or stays pinned to an old version after a new `0.0.0-main.N` exists, execute Task 8; do not hand-pin.

Rollback rehearsal (spec section 6): with two `0.0.0-main.N` versions published, pin `targetRevision` to the older one, commit locally, hand to the controller to push, confirm the pod rolls back (`kubectl get deploy -o jsonpath` shows the older image tag), then restore `">=0.0.0-0"` the same way. Record both observations.

Backups: nothing to trigger; the next day `kubectl --context admin@k8s -n taldro-staging get backups` shows a completed Backup. Record this as deferred.

- [ ] **Step 7: Report**

The report names every secret created (names, not values), the Bitwarden items, the exact ArgoCD status lines, the metrics query result, and which verifications are pending on the first release or the next backup run.
