#!/usr/bin/env bash
# Lints the chart, validates both example renders against the Kubernetes schemas, asserts the
# properties the deployment depends on, and proves that the taldro-staging package renders the
# same objects as taldro.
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

# Properties kubeconform cannot see, because every one of them is a schema-valid string. Each one
# is asserted inside the template that has to carry it: a grep over the flattened render is
# satisfied by any object in it, so `name: taldro-staging` still matches the ConfigMap after both
# Services have been renamed. `block` slices the render on helm's `# Source:` provenance comments.
block() { awk -v want="# Source: taldro/templates/$1" '/^# Source: /{keep = ($0 == want)} keep' "$tmp/staging.yaml"; }
# A here-string rather than a pipe into `grep -q`: under `pipefail` an early-exiting grep can leave
# the producer killed by SIGPIPE and turn a match into a failure.
want_in() { grep -qE "$2" <<<"$(block "$1")" || { echo "chart-lint: $1 in the staging render is missing: $3" >&2; exit 1; }; }
deny() { grep -qE "$1" "$tmp/staging.yaml" && { echo "chart-lint: staging render must not contain: $2" >&2; exit 1; }; true; }
# The Service names are the contract the chart package and the cluster manifests are written
# against, and the Ingress backend has to keep pointing at the API one.
want_in service.yaml '^  name: taldro-staging$' 'the API Service named taldro-staging'
want_in deployment.yaml '^  name: taldro-staging$' 'the API Deployment named taldro-staging'
want_in postgresql-service.yaml '^  name: taldro-staging-postgresql$' 'the Postgres Service named taldro-staging-postgresql'
want_in postgresql-deployment.yaml '^  name: taldro-staging-postgresql$' 'the Postgres Deployment named taldro-staging-postgresql'
want_in ingress.yaml '^ {16}name: taldro-staging$' 'an ingress backend pointing at the API Service'
want_in networkpolicy.yaml '^ +- key: k8upjob$' 'the k8up peer in the Postgres NetworkPolicy'
want_in deployment.yaml '^ {10}startupProbe:$' 'a startupProbe on the API container'
want_in deployment.yaml '^ {14}mountPath: /tmp$' 'the writable /tmp emptyDir'
# Indent 12 is the API container's own securityContext; the pod-level one at indent 8 does not
# constrain the container, so anchoring the width is what makes these two assertions bite.
want_in deployment.yaml '^ {12}readOnlyRootFilesystem: true$' 'a read-only root filesystem on the API container'
want_in deployment.yaml '^ {12}runAsUser: 65532$' 'the API container running as uid 65532'
deny '^kind: ServiceMonitor$' 'a ServiceMonitor (main-ha scrapes through static config)'
[ "$(grep -c '^kind: NetworkPolicy$' "$tmp/staging.yaml")" = 3 ] \
  || { echo "chart-lint: expected 3 NetworkPolicies (default-deny, api, postgresql)" >&2; exit 1; }
# Helm renders numbers from a values file as float64, so a large one reaches the ConfigMap in
# scientific notation and the binary's usize parse rejects it at startup. `int64` in the template
# is what keeps these literal digits.
want_in configmap.yaml '^  TALDRO_MAX_IMAGE_BYTES: "10485760"$' 'a literal TALDRO_MAX_IMAGE_BYTES'
deny '^  [A-Z_]+: "[0-9.]+e[+-][0-9]+"$' 'a ConfigMap value in scientific notation'

# staging supplies an existingSecret, so only a development install renders the Secret. Its
# DATABASE_URL host is the Postgres Service name, and nothing else in the render checks that link.
helm template taldro "$CHART" --set postgresql.auth.password=devpw --show-only templates/secret.yaml > "$tmp/dev-secret.yaml"
grep -qE '^  DATABASE_URL: "postgres://taldro:devpw@taldro-postgresql:5432/taldro"$' "$tmp/dev-secret.yaml" \
  || { echo "chart-lint: the development Secret does not point DATABASE_URL at the Postgres Service" >&2; exit 1; }

cp -r "$CHART" "$tmp/renamed"
sed -i 's/^name: taldro$/name: taldro-staging/' "$tmp/renamed/Chart.yaml"
# Three lines carry the chart name and are expected to move with it: the helm.sh/chart label
# itself, helm's `# Source:` provenance comment (a YAML comment, part of no object) and the
# checksum/config annotation, which is a sha256 of the rendered ConfigMap and therefore of that
# same label. Everything else must be byte-identical.
without_chart_name() { grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):'; }
helm template taldro-staging "$tmp/renamed" -f deploy/helm/examples/staging.yaml --namespace taldro-staging \
  | without_chart_name > "$tmp/renamed.yaml"
without_chart_name < "$tmp/staging.yaml" | diff - "$tmp/renamed.yaml"
echo "chart ok (taldro and taldro-staging render identically apart from helm.sh/chart)"
