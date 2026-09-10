# Task 3: Helm chart

**Files:**
- Create: `deploy/helm/taldro/Chart.yaml`, `deploy/helm/taldro/values.yaml`, `deploy/helm/taldro/templates/{_helpers.tpl,configmap.yaml,secret.yaml,serviceaccount.yaml,deployment.yaml,service.yaml,ingress.yaml,postgresql-pvc.yaml,postgresql-deployment.yaml,postgresql-service.yaml,networkpolicy.yaml,servicemonitor.yaml,NOTES.txt}`
- Create: `deploy/helm/examples/staging.yaml`, `deploy/helm/examples/prod.yaml`, `scripts/chart-lint.sh`
- Modify: `.github/workflows/ci.yml` (add `chart` job)

**Interfaces:**
- Consumes: image `ghcr.io/schaurian/taldro-api`, binary env vars from the API spec, `/healthz`, `/readyz`, `/metrics`.
- Produces: chart `taldro` whose release names `taldro-staging` and `taldro-prod` yield Service names `taldro-staging` / `taldro-prod` and Postgres Services `taldro-staging-postgresql` / `taldro-prod-postgresql`; values keys used by Task 6; CI job `chart`. Resource names and labels come from `nameOverride` (default `taldro`), so the `taldro-staging` chart name Task 4 packages renders identical objects.

- [ ] **Step 1: Chart.yaml and values**

`deploy/helm/taldro/Chart.yaml` (release-please updates `version` and `appVersion` through jsonpath; no marker comments):

```yaml
apiVersion: v2
name: taldro
description: taldro home inventory API with an in-cluster PostgreSQL
type: application
version: 0.0.0
appVersion: "0.0.0"
home: https://github.com/schaurian/taldro
sources:
  - https://github.com/schaurian/taldro
maintainers:
  - name: schaurian
    url: https://github.com/schaurian
```

`deploy/helm/taldro/values.yaml`:

```yaml
replicaCount: 1

image:
  repository: ghcr.io/schaurian/taldro-api
  pullPolicy: IfNotPresent
  # Defaults to the chart's appVersion, which the pipelines set to the exact image tag.
  tag: ""

imagePullSecrets: []
# Resource names and selector labels derive from this, never from the chart name, so the
# taldro-staging package renders the same objects as taldro.
nameOverride: taldro
fullnameOverride: ""

# Existing Secret with keys DATABASE_URL and POSTGRES_PASSWORD. When empty, the chart
# renders its own Secret from postgresql.auth.password (development only).
existingSecret: ""

config:
  bind: "0.0.0.0:8080"
  dbMaxConnections: 10
  maxImageBytes: 10485760
  trashRetentionDays: 30
  docs: true
  logFormat: json
  rustLog: info

serviceAccount:
  create: true
  automount: false
  annotations: {}
  name: ""

podAnnotations: {}

podSecurityContext:
  runAsNonRoot: true
  runAsUser: 65532
  runAsGroup: 65532
  fsGroup: 65532
  seccompProfile:
    type: RuntimeDefault

securityContext:
  allowPrivilegeEscalation: false
  readOnlyRootFilesystem: true
  runAsNonRoot: true
  runAsUser: 65532
  capabilities:
    drop: [ALL]

service:
  type: ClusterIP
  port: 80

ingress:
  enabled: false
  className: ""
  annotations: {}
  hosts: []
  tls: []

resources:
  requests:
    cpu: 50m
    memory: 64Mi
  limits:
    cpu: 500m
    memory: 256Mi

# Migrations run before the listener opens, so startup waits generously before liveness applies.
startupProbe:
  httpGet:
    path: /healthz
    port: http
  periodSeconds: 5
  failureThreshold: 60
livenessProbe:
  httpGet:
    path: /healthz
    port: http
  periodSeconds: 30
readinessProbe:
  httpGet:
    path: /readyz
    port: http
  periodSeconds: 10

nodeSelector: {}
tolerations: []
affinity: {}

postgresql:
  enabled: true
  image:
    repository: postgres
    tag: 18-alpine
    pullPolicy: IfNotPresent
  auth:
    username: taldro
    database: taldro
    # Only used when existingSecret is empty.
    password: ""
  persistence:
    enabled: true
    size: 5Gi
    storageClass: ""
    existingClaim: ""
    annotations: {}
  podAnnotations: {}
  podSecurityContext:
    runAsNonRoot: true
    runAsUser: 70
    runAsGroup: 70
    fsGroup: 70
    seccompProfile:
      type: RuntimeDefault
  securityContext:
    allowPrivilegeEscalation: false
    capabilities:
      drop: [ALL]
  resources:
    requests:
      cpu: 25m
      memory: 96Mi
    limits:
      cpu: 500m
      memory: 256Mi

networkPolicy:
  enabled: true
  # Namespace that may reach the API on its http port (the ingress controller).
  ingressNamespace: traefik
  # Namespace whose pods may scrape /metrics.
  monitoringNamespace: monitoring
  # k8up backup jobs run in this namespace and reach the Postgres pod; they carry the k8upjob label.
  k8up: true
  # Extra ingress peers for the Postgres pod, e.g. an sql-exporter pod selector.
  postgresExtraFrom: []

metrics:
  # Off by default: main-ha scrapes through VictoriaMetrics static config (Task 6), not the operator.
  serviceMonitor:
    enabled: false
    labels: {}
    interval: 30s
```

- [ ] **Step 2: Helpers, config, secret, service account**

`templates/_helpers.tpl`:

```
{{- define "taldro.name" -}}
{{- default "taldro" .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "taldro.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := include "taldro.name" . }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{- define "taldro.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "taldro.imageTag" -}}
{{- .Values.image.tag | default .Chart.AppVersion }}
{{- end }}

{{- define "taldro.labels" -}}
helm.sh/chart: {{ include "taldro.chart" . }}
{{ include "taldro.selectorLabels" . }}
app.kubernetes.io/version: {{ include "taldro.imageTag" . | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "taldro.selectorLabels" -}}
app.kubernetes.io/name: {{ include "taldro.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: api
{{- end }}

{{- define "taldro.postgresql.fullname" -}}
{{- printf "%s-postgresql" (include "taldro.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "taldro.postgresql.selectorLabels" -}}
app.kubernetes.io/name: {{ include "taldro.name" . }}-postgresql
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: database
{{- end }}

{{- define "taldro.secretName" -}}
{{- .Values.existingSecret | default (include "taldro.fullname" .) }}
{{- end }}

{{- define "taldro.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "taldro.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{- define "taldro.httpPort" -}}
{{- (splitList ":" .Values.config.bind) | last }}
{{- end }}
```

`templates/configmap.yaml`:

```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
data:
  TALDRO_BIND: {{ .Values.config.bind | quote }}
  TALDRO_DB_MAX_CONNECTIONS: {{ .Values.config.dbMaxConnections | quote }}
  TALDRO_MAX_IMAGE_BYTES: {{ .Values.config.maxImageBytes | quote }}
  TALDRO_TRASH_RETENTION_DAYS: {{ .Values.config.trashRetentionDays | quote }}
  TALDRO_DOCS: {{ .Values.config.docs | quote }}
  TALDRO_LOG_FORMAT: {{ .Values.config.logFormat | quote }}
  RUST_LOG: {{ .Values.config.rustLog | quote }}
  TMPDIR: /tmp
```

`TALDRO_DOCS` must render as the literal strings `true` or `false`; `quote` on a YAML bool does exactly that (the binary parses only those two).

`templates/secret.yaml` (development fallback only):

```yaml
{{- if not .Values.existingSecret }}
{{- if not .Values.postgresql.auth.password }}
{{- fail "set existingSecret, or postgresql.auth.password for a development install" }}
{{- end }}
apiVersion: v1
kind: Secret
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
type: Opaque
stringData:
  POSTGRES_PASSWORD: {{ .Values.postgresql.auth.password | quote }}
  DATABASE_URL: {{ printf "postgres://%s:%s@%s:5432/%s" .Values.postgresql.auth.username .Values.postgresql.auth.password (include "taldro.postgresql.fullname" .) .Values.postgresql.auth.database | quote }}
{{- end }}
```

`templates/serviceaccount.yaml`:

```yaml
{{- if .Values.serviceAccount.create }}
apiVersion: v1
kind: ServiceAccount
metadata:
  name: {{ include "taldro.serviceAccountName" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
  {{- with .Values.serviceAccount.annotations }}
  annotations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
automountServiceAccountToken: {{ .Values.serviceAccount.automount }}
{{- end }}
```

- [ ] **Step 3: API deployment, service, ingress**

`templates/deployment.yaml`:

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
spec:
  replicas: {{ .Values.replicaCount }}
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  selector:
    matchLabels:
      {{- include "taldro.selectorLabels" . | nindent 6 }}
  template:
    metadata:
      annotations:
        checksum/config: {{ include (print $.Template.BasePath "/configmap.yaml") . | sha256sum }}
        {{- with .Values.podAnnotations }}
        {{- toYaml . | nindent 8 }}
        {{- end }}
      labels:
        {{- include "taldro.selectorLabels" . | nindent 8 }}
    spec:
      serviceAccountName: {{ include "taldro.serviceAccountName" . }}
      automountServiceAccountToken: {{ .Values.serviceAccount.automount }}
      {{- with .Values.imagePullSecrets }}
      imagePullSecrets:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      securityContext:
        {{- toYaml .Values.podSecurityContext | nindent 8 }}
      containers:
        - name: api
          image: "{{ .Values.image.repository }}:{{ include "taldro.imageTag" . }}"
          imagePullPolicy: {{ .Values.image.pullPolicy }}
          args: ["serve"]
          securityContext:
            {{- toYaml .Values.securityContext | nindent 12 }}
          ports:
            - name: http
              containerPort: {{ include "taldro.httpPort" . }}
              protocol: TCP
          envFrom:
            - configMapRef:
                name: {{ include "taldro.fullname" . }}
          env:
            - name: DATABASE_URL
              valueFrom:
                secretKeyRef:
                  name: {{ include "taldro.secretName" . }}
                  key: DATABASE_URL
          volumeMounts:
            - name: tmp
              mountPath: /tmp
          startupProbe:
            {{- toYaml .Values.startupProbe | nindent 12 }}
          livenessProbe:
            {{- toYaml .Values.livenessProbe | nindent 12 }}
          readinessProbe:
            {{- toYaml .Values.readinessProbe | nindent 12 }}
          resources:
            {{- toYaml .Values.resources | nindent 12 }}
      volumes:
        - name: tmp
          emptyDir:
            sizeLimit: 256Mi
      {{- with .Values.nodeSelector }}
      nodeSelector:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      {{- with .Values.affinity }}
      affinity:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      {{- with .Values.tolerations }}
      tolerations:
        {{- toYaml . | nindent 8 }}
      {{- end }}
```

`templates/service.yaml`:

```yaml
apiVersion: v1
kind: Service
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
spec:
  type: {{ .Values.service.type }}
  ports:
    - port: {{ .Values.service.port }}
      targetPort: http
      protocol: TCP
      name: http
  selector:
    {{- include "taldro.selectorLabels" . | nindent 4 }}
```

`templates/ingress.yaml`:

```yaml
{{- if .Values.ingress.enabled }}
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
  {{- with .Values.ingress.annotations }}
  annotations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
spec:
  {{- with .Values.ingress.className }}
  ingressClassName: {{ . }}
  {{- end }}
  {{- with .Values.ingress.tls }}
  tls:
    {{- toYaml . | nindent 4 }}
  {{- end }}
  rules:
    {{- range .Values.ingress.hosts }}
    - host: {{ .host | quote }}
      http:
        paths:
          {{- range .paths }}
          - path: {{ .path }}
            pathType: {{ .pathType }}
            backend:
              service:
                name: {{ include "taldro.fullname" $ }}
                port:
                  name: http
          {{- end }}
    {{- end }}
{{- end }}
```

- [ ] **Step 4: Postgres**

`templates/postgresql-pvc.yaml`:

```yaml
{{- if and .Values.postgresql.enabled .Values.postgresql.persistence.enabled (not .Values.postgresql.persistence.existingClaim) }}
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: {{ include "taldro.postgresql.fullname" . }}
  labels:
    {{- include "taldro.postgresql.selectorLabels" . | nindent 4 }}
  {{- with .Values.postgresql.persistence.annotations }}
  annotations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
spec:
  accessModes: [ReadWriteOnce]
  {{- with .Values.postgresql.persistence.storageClass }}
  storageClassName: {{ . }}
  {{- end }}
  resources:
    requests:
      storage: {{ .Values.postgresql.persistence.size }}
{{- end }}
```

`templates/postgresql-deployment.yaml`:

```yaml
{{- if .Values.postgresql.enabled }}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "taldro.postgresql.fullname" . }}
  labels:
    {{- include "taldro.postgresql.selectorLabels" . | nindent 4 }}
spec:
  replicas: 1
  strategy:
    type: Recreate
  selector:
    matchLabels:
      {{- include "taldro.postgresql.selectorLabels" . | nindent 6 }}
  template:
    metadata:
      {{- with .Values.postgresql.podAnnotations }}
      annotations:
        {{- toYaml . | nindent 8 }}
      {{- end }}
      labels:
        {{- include "taldro.postgresql.selectorLabels" . | nindent 8 }}
    spec:
      automountServiceAccountToken: false
      securityContext:
        {{- toYaml .Values.postgresql.podSecurityContext | nindent 8 }}
      containers:
        - name: postgresql
          image: "{{ .Values.postgresql.image.repository }}:{{ .Values.postgresql.image.tag }}"
          imagePullPolicy: {{ .Values.postgresql.image.pullPolicy }}
          securityContext:
            {{- toYaml .Values.postgresql.securityContext | nindent 12 }}
          ports:
            - name: postgresql
              containerPort: 5432
              protocol: TCP
          env:
            - name: POSTGRES_DB
              value: {{ .Values.postgresql.auth.database | quote }}
            - name: POSTGRES_USER
              value: {{ .Values.postgresql.auth.username | quote }}
            - name: POSTGRES_PASSWORD
              valueFrom:
                secretKeyRef:
                  name: {{ include "taldro.secretName" . }}
                  key: POSTGRES_PASSWORD
            - name: PGDATA
              value: /var/lib/postgresql/data/pgdata
            - name: TZ
              value: UTC
          livenessProbe:
            exec:
              command: ["pg_isready", "-U", {{ .Values.postgresql.auth.username | quote }}, "-d", {{ .Values.postgresql.auth.database | quote }}]
            initialDelaySeconds: 20
            periodSeconds: 20
          readinessProbe:
            exec:
              command: ["pg_isready", "-U", {{ .Values.postgresql.auth.username | quote }}, "-d", {{ .Values.postgresql.auth.database | quote }}]
            initialDelaySeconds: 5
            periodSeconds: 5
          volumeMounts:
            - name: data
              mountPath: /var/lib/postgresql/data
            - name: run
              mountPath: /var/run/postgresql
          resources:
            {{- toYaml .Values.postgresql.resources | nindent 12 }}
      volumes:
        - name: run
          emptyDir: {}
        - name: data
          {{- if .Values.postgresql.persistence.enabled }}
          persistentVolumeClaim:
            claimName: {{ .Values.postgresql.persistence.existingClaim | default (include "taldro.postgresql.fullname" .) }}
          {{- else }}
          emptyDir: {}
          {{- end }}
{{- end }}
```

`templates/postgresql-service.yaml`:

```yaml
{{- if .Values.postgresql.enabled }}
apiVersion: v1
kind: Service
metadata:
  name: {{ include "taldro.postgresql.fullname" . }}
  labels:
    {{- include "taldro.postgresql.selectorLabels" . | nindent 4 }}
spec:
  type: ClusterIP
  ports:
    - port: 5432
      targetPort: postgresql
      protocol: TCP
      name: postgresql
  selector:
    {{- include "taldro.postgresql.selectorLabels" . | nindent 4 }}
{{- end }}
```

If the container fails on first start with a permissions error, the cause is the `runAsUser: 70` context on a fresh Longhorn volume; `fsGroup: 70` fixes ownership at mount time, so read `kubectl describe pod` before changing anything.

- [ ] **Step 5: NetworkPolicy and ServiceMonitor**

`templates/networkpolicy.yaml` (the k8up peer is the same `k8upjob` label selector `schautrack-staging-networkpolicy.yaml` uses; that repository's `CLAUDE.md` requires it for every namespace with default-deny ingress):

```yaml
{{- if .Values.networkPolicy.enabled }}
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ include "taldro.fullname" . }}-default-deny
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
spec:
  podSelector: {}
  policyTypes: [Ingress]
---
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ include "taldro.fullname" . }}-api
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      {{- include "taldro.selectorLabels" . | nindent 6 }}
  policyTypes: [Ingress, Egress]
  ingress:
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ .Values.networkPolicy.ingressNamespace }}
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ .Values.networkPolicy.monitoringNamespace }}
      ports:
        - protocol: TCP
          port: {{ include "taldro.httpPort" . }}
  egress:
    - to:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: kube-system
          podSelector:
            matchLabels:
              k8s-app: kube-dns
      ports:
        - protocol: UDP
          port: 53
        - protocol: TCP
          port: 53
    {{- if .Values.postgresql.enabled }}
    - to:
        - podSelector:
            matchLabels:
              {{- include "taldro.postgresql.selectorLabels" . | nindent 14 }}
      ports:
        - protocol: TCP
          port: 5432
    {{- end }}
{{- if .Values.postgresql.enabled }}
---
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ include "taldro.fullname" . }}-postgresql
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      {{- include "taldro.postgresql.selectorLabels" . | nindent 6 }}
  policyTypes: [Ingress]
  ingress:
    - from:
        - podSelector:
            matchLabels:
              {{- include "taldro.selectorLabels" . | nindent 14 }}
        {{- if .Values.networkPolicy.k8up }}
        - podSelector:
            matchExpressions:
              - key: k8upjob
                operator: Exists
        {{- end }}
        {{- with .Values.networkPolicy.postgresExtraFrom }}
        {{- toYaml . | nindent 8 }}
        {{- end }}
      ports:
        - protocol: TCP
          port: 5432
{{- end }}
{{- end }}
```

`templates/servicemonitor.yaml` (kept for clusters with the Prometheus operator; main-ha does not run a Prometheus CR, so it stays disabled there):

```yaml
{{- if .Values.metrics.serviceMonitor.enabled }}
apiVersion: monitoring.coreos.com/v1
kind: ServiceMonitor
metadata:
  name: {{ include "taldro.fullname" . }}
  labels:
    {{- include "taldro.labels" . | nindent 4 }}
    {{- with .Values.metrics.serviceMonitor.labels }}
    {{- toYaml . | nindent 4 }}
    {{- end }}
spec:
  selector:
    matchLabels:
      {{- include "taldro.selectorLabels" . | nindent 6 }}
  endpoints:
    - port: http
      path: /metrics
      interval: {{ .Values.metrics.serviceMonitor.interval }}
{{- end }}
```

`templates/NOTES.txt`:

```
taldro API deployed as release {{ .Release.Name }}.
Service: {{ include "taldro.fullname" . }}:{{ .Values.service.port }}
{{- if .Values.ingress.enabled }}
Hosts: {{ range .Values.ingress.hosts }}{{ .host }} {{ end }}
{{- end }}
Readiness: GET /readyz   Docs: GET /docs   Metrics: GET /metrics
```

- [ ] **Step 6: Example values and lint script**

`deploy/helm/examples/staging.yaml`:

```yaml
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
    - hosts: [staging.api.taldro.com]
      secretName: taldro-staging-tls
postgresql:
  persistence:
    size: 5Gi
    storageClass: longhorn
    annotations:
      k8up.io/backup: "false"
  podAnnotations:
    k8up.io/backupcommand: pg_dump -U taldro -d taldro
    k8up.io/file-extension: .sql
```

`deploy/helm/examples/prod.yaml`: same with `existingSecret: taldro-prod`, `trashRetentionDays: 30`, `rustLog: info`, host `api.taldro.com`, TLS secret `taldro-prod-tls`, `size: 10Gi`.

`scripts/chart-lint.sh` (`chmod +x`), which also renders the chart under the `taldro-staging` package name Task 4 produces to prove the rename changes nothing but the `helm.sh/chart` label:

```bash
#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
CHART=deploy/helm/taldro
CRDS='https://raw.githubusercontent.com/datreeio/CRDs-catalog/main/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json'
helm lint "$CHART" --set postgresql.auth.password=devpw
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
for env in staging prod; do
  helm template "taldro-$env" "$CHART" -f "deploy/helm/examples/$env.yaml" --namespace "taldro-$env" \
    | tee "$tmp/$env.yaml" \
    | kubeconform -strict -summary -schema-location default -schema-location "$CRDS"
done
cp -r "$CHART" "$tmp/renamed"
sed -i 's/^name: taldro$/name: taldro-staging/' "$tmp/renamed/Chart.yaml"
helm template taldro-staging "$tmp/renamed" -f deploy/helm/examples/staging.yaml --namespace taldro-staging \
  | grep -v 'helm.sh/chart:' > "$tmp/renamed.yaml"
grep -v 'helm.sh/chart:' "$tmp/staging.yaml" | diff - "$tmp/renamed.yaml"
echo "chart ok (taldro and taldro-staging render identically apart from helm.sh/chart)"
```

- [ ] **Step 7: CI job, verify, commit**

Add to `.github/workflows/ci.yml`:

```yaml
  chart:
    runs-on: arc-runner-taldro
    steps:
      - uses: actions/checkout@<sha> # v5.x
        with:
          persist-credentials: false
      - uses: jdx/mise-action@<sha> # v3.x
        with:
          install_args: helm kubeconform
      - run: mise run chart:lint
```

Verify locally: `mise run chart:lint` prints the final `chart ok` line; the staging render contains Service `taldro-staging`, Postgres Service `taldro-staging-postgresql`, three NetworkPolicies with the k8up peer, no ServiceMonitor, a `/tmp` emptyDir, a startupProbe, and the API container as user 65532 with a read-only root filesystem.

```bash
git add deploy/helm scripts/chart-lint.sh .github/workflows/ci.yml
git commit -m "chore(deploy): Helm chart with Postgres and NetworkPolicy"
```
