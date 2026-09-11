#!/usr/bin/env bash
# Lints the chart, validates both example renders against the Kubernetes schemas, asserts the
# properties the deployment depends on in both environments, and proves that the taldro-staging
# package renders the same objects as taldro.
set -euo pipefail
cd "$(dirname "$0")/.."
CHART=deploy/helm/taldro
CRDS='https://raw.githubusercontent.com/datreeio/CRDs-catalog/main/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json'
# The cluster these renders are destined for. Without it kubeconform validates against master,
# whose schemas drift away from what main-ha actually admits.
KUBE_VERSION=1.36.3

helm lint "$CHART" --set postgresql.auth.password=devpw
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

render() { # env [extra helm flags...]
  local env=$1; shift
  helm template "taldro-$env" "$CHART" -f "deploy/helm/examples/$env.yaml" --namespace "taldro-$env" "$@"
}

# The whole render goes to kubeconform; every template that carries a property kubeconform cannot
# see -- each one is a schema-valid string -- is also rendered on its own, so the assertions below
# are anchored to the object that has to hold them. A grep over the flattened render is satisfied
# by any object in it, so `name: taldro-staging` would still match the ConfigMap after both
# Services had been renamed.
ANCHORED=(service deployment postgresql-service postgresql-deployment postgresql-pvc ingress networkpolicy configmap)
for env in staging prod; do
  render "$env" | tee "$tmp/$env.yaml" \
    | kubeconform -strict -summary -kubernetes-version "$KUBE_VERSION" \
      -schema-location default -schema-location "$CRDS"
  for t in "${ANCHORED[@]}"; do
    render "$env" --show-only "templates/$t.yaml" > "$tmp/$env.$t.yaml"
  done
done

want_in() { # env template regex description
  grep -qE "$3" "$tmp/$1.$2.yaml" \
    || { echo "chart-lint: $2 in the $1 render is missing: $4" >&2; exit 1; }
}
# grep answers 1 for "no match" and 2 for a real failure (unreadable file, bad pattern); only 1
# means the denied pattern is genuinely absent.
deny() { # env regex description
  local status=0
  grep -qE "$2" "$tmp/$1.yaml" || status=$?
  case "$status" in
    0) echo "chart-lint: the $1 render must not contain: $3" >&2; exit 1 ;;
    1) ;;
    *) echo "chart-lint: grep failed with $status while checking the $1 render for: $3" >&2; exit 1 ;;
  esac
}

# The only place the render says which SOPS-managed Secret an environment reads its DATABASE_URL
# from. The whole env entry is matched, so the assertion names the variable and the Secret key
# instead of resting on indent width alone: `name: taldro-staging` at indent 18 is satisfied by
# any secretKeyRef the template might grow, and says nothing about which key is read.
want_secret_ref() { # env
  local env=$1 name="taldro-$1" block
  block=$(grep -E -A4 '^ {12}- name: DATABASE_URL$' "$tmp/$env.deployment.yaml") || true
  if grep -qE '^ {14}valueFrom:$' <<<"$block" \
    && grep -qE '^ {16}secretKeyRef:$' <<<"$block" \
    && grep -qE "^ {18}name: $name\$" <<<"$block" \
    && grep -qE '^ {18}key: DATABASE_URL$' <<<"$block"; then
    return
  fi
  echo "chart-lint: deployment in the $env render does not read DATABASE_URL from key DATABASE_URL of the $name Secret" >&2
  exit 1
}

for env in staging prod; do
  name="taldro-$env"
  case "$env" in
    staging) host=staging.api.taldro.com; storage=5Gi ;;
    prod) host=api.taldro.com; storage=10Gi ;;
  esac
  # The Service names are the contract the chart package and the cluster manifests are written
  # against, and the Ingress backend has to keep pointing at the API one.
  want_in "$env" service "^  name: $name\$" "the API Service named $name"
  want_in "$env" deployment "^  name: $name\$" "the API Deployment named $name"
  want_in "$env" postgresql-service "^  name: $name-postgresql\$" "the Postgres Service named $name-postgresql"
  want_in "$env" postgresql-deployment "^  name: $name-postgresql\$" "the Postgres Deployment named $name-postgresql"
  # `$host` is a hostname interpolated into an ERE, so its dots have to be escaped or they match
  # any character: the unescaped pattern accepted `stagingXapiXtaldroXcom` as the staging rule.
  want_in "$env" ingress "^ {4}- host: \"${host//./\\.}\"\$" "the $host rule"
  want_in "$env" ingress "^ {16}name: $name\$" 'an ingress backend pointing at the API Service'
  want_secret_ref "$env"
  want_in "$env" postgresql-pvc "^ {6}storage: $storage\$" "a $storage Postgres data volume"
  want_in "$env" networkpolicy '^ +- key: k8upjob$' 'the k8up peer in the Postgres NetworkPolicy'
  want_in "$env" deployment '^ {10}startupProbe:$' 'a startupProbe on the API container'
  # The readiness probe's timeout has to cover the 2 s /readyz gives its database check; the
  # kubelet's default of 1 s does not. Anchored to the readinessProbe block, not to any probe.
  grep -A8 -E '^ {10}readinessProbe:$' "$tmp/$env.deployment.yaml" | grep -qE '^ {12}timeoutSeconds: 3$' \
    || { echo "chart-lint: deployment in the $env render has no readinessProbe timeoutSeconds: 3" >&2; exit 1; }
  want_in "$env" deployment '^ {14}mountPath: /tmp$' 'the writable /tmp emptyDir'
  # Indent 12 is the API container's own securityContext; the pod-level one at indent 8 does not
  # constrain the container, so anchoring the width is what makes these two assertions bite.
  want_in "$env" deployment '^ {12}readOnlyRootFilesystem: true$' 'a read-only root filesystem on the API container'
  want_in "$env" deployment '^ {12}runAsUser: 65532$' 'the API container running as uid 65532'
  # Helm renders numbers from a values file as float64, so a large one reaches the ConfigMap in
  # scientific notation and the binary's usize parse rejects it at startup. `int64` in the template
  # is what keeps these literal digits.
  want_in "$env" configmap '^  TALDRO_MAX_IMAGE_BYTES: "10485760"$' 'a literal TALDRO_MAX_IMAGE_BYTES'
  deny "$env" '^kind: ServiceMonitor$' 'a ServiceMonitor (main-ha scrapes through static config)'
  deny "$env" '^  [A-Z_]+: "[0-9.]+e[+-][0-9]+"$' 'a ConfigMap value in scientific notation'
  [ "$(grep -c '^kind: NetworkPolicy$' "$tmp/$env.yaml")" = 3 ] \
    || { echo "chart-lint: $env: expected 3 NetworkPolicies (default-deny, api, postgresql)" >&2; exit 1; }
done

# Neither an existingSecret nor a development password: the chart must refuse outright rather than
# render a Deployment that reads a Secret nobody creates.
if err=$(helm template taldro "$CHART" 2>&1); then
  echo "chart-lint: rendering without existingSecret or postgresql.auth.password must fail" >&2
  exit 1
fi
grep -q 'set existingSecret, or postgresql.auth.password' <<<"$err" \
  || { echo "chart-lint: rendering without credentials failed for the wrong reason: $err" >&2; exit 1; }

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
echo "chart ok (staging and prod assertions pass; taldro and taldro-staging render identically apart from helm.sh/chart)"
