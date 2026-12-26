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
# The postgresql-* templates are deliberately absent: the examples describe the CloudNativePG
# environments, where they render nothing, and `--show-only` on an empty template is a hard error.
# The bundled mode has its own render and its own golden further down.
ANCHORED=(service deployment ingress networkpolicy configmap ui-deployment ui-service ui-ingress)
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

# The only place the render says which Secret an environment reads its DATABASE_URL from, and from
# which KEY. The key matters more than the name: CloudNativePG's <cluster>-app Secret carries eleven
# keys and only `uri` is a connection string -- `host`, `user` and `password` are all schema-valid
# strings that would leave the pool unable to connect.
want_secret_ref() { # env
  local env=$1 name="taldro-$1-postgresql-app" block
  block=$(grep -E -A4 '^ {12}- name: DATABASE_URL$' "$tmp/$env.deployment.yaml") || true
  if grep -qE '^ {14}valueFrom:$' <<<"$block" \
    && grep -qE '^ {16}secretKeyRef:$' <<<"$block" \
    && grep -qE "^ {18}name: $name\$" <<<"$block" \
    && grep -qE '^ {18}key: uri$' <<<"$block"; then
    return
  fi
  echo "chart-lint: deployment in the $env render does not read DATABASE_URL from key uri of the $name Secret" >&2
  exit 1
}

for env in staging prod; do
  name="taldro-$env"
  case "$env" in
    staging) host=staging.api.taldro.com; ui_host=staging.taldro.com ;;
    prod) host=api.taldro.com; ui_host=production.taldro.com ;;
  esac
  # The Service names are the contract the chart package and the cluster manifests are written
  # against, and the Ingress backend has to keep pointing at the API one.
  want_in "$env" service "^  name: $name\$" "the API Service named $name"
  want_in "$env" deployment "^  name: $name\$" "the API Deployment named $name"
  # `$host` is a hostname interpolated into an ERE, so its dots have to be escaped or they match
  # any character: the unescaped pattern accepted `stagingXapiXtaldroXcom` as the staging rule.
  want_in "$env" ingress "^ {4}- host: \"${host//./\\.}\"\$" "the $host rule"
  want_in "$env" ingress "^ {16}name: $name\$" 'an ingress backend pointing at the API Service'
  # The UI is a second workload in the same chart. Its Service name is the contract the UI
  # Ingress is written against, and its Ingress must point at the UI Service and not the API's --
  # ingress.yaml hardcodes the API Service as every backend, which is why the UI has its own.
  want_in "$env" ui-service "^  name: $name-ui\$" "the UI Service named $name-ui"
  want_in "$env" ui-deployment "^  name: $name-ui\$" "the UI Deployment named $name-ui"
  want_in "$env" ui-ingress "^ {4}- host: \"${ui_host//./\\.}\"\$" "the $ui_host rule"
  want_in "$env" ui-ingress "^ {16}name: $name-ui\$" 'a UI ingress backend pointing at the UI Service'
  # Indent 12 is the UI container's own securityContext, the same anchoring the API assertions
  # use: the pod-level one at indent 8 does not constrain the container.
  want_in "$env" ui-deployment '^ {12}readOnlyRootFilesystem: true$' 'a read-only root filesystem on the UI container'
  want_in "$env" ui-deployment '^ {12}runAsUser: 65532$' 'the UI container running as uid 65532'
  # The UI writes nothing at runtime; a volume here means someone copied the API Deployment.
  # `deny` would be the natural spelling and is wrong: it greps the whole-environment render,
  # where the API Deployment legitimately mounts /tmp. Anchor it to the UI render instead.
  ! grep -qE '^      volumes:$' "$tmp/$env.ui-deployment.yaml" \
    || { echo "chart-lint: the UI Deployment in the $env render declares volumes; it writes nothing" >&2; exit 1; }
  want_in "$env" ui-deployment '^ {14}value: "0\.0\.0\.0:8080"$' 'TALDRO_UI_BIND on the UI container'
  # The UI peer inside the -api policy. Without it the namespace default-deny drops ui -> api
  # and every page 502s -- and the render still looks plausible, which is why it is asserted.
  # 30 lines of context: the peer sits 23 lines below the name, past the labels, the podSelector
  # and the two namespaceSelector peers, and still well inside this policy (the -postgresql
  # egress peer, the next `- podSelector:` in the file, is 45 lines down and out of the window).
  # Two greps on the same window, because either one alone passes on a broken render:
  #   - the label proves the UI peer is there at all;
  #   - `^ {8}- podSelector:` proves it is its OWN list entry, which is an OR. Written as a
  #     sibling key under the monitoring namespaceSelector it ANDs with it, matches nothing and
  #     renders the same label at the same indent 14, so the label check alone cannot see it.
  np_window=$(grep -A30 -E "^  name: $name-api\$" "$tmp/$env.networkpolicy.yaml")
  grep -qE '^ {14}app\.kubernetes\.io/component: ui$' <<<"$np_window" \
    || { echo "chart-lint: the $env -api NetworkPolicy has no UI podSelector peer" >&2; exit 1; }
  grep -qE '^ {8}- podSelector:$' <<<"$np_window" \
    || { echo "chart-lint: the $env -api NetworkPolicy's UI peer is not its own list entry" >&2; exit 1; }
  want_secret_ref "$env"
  want_in "$env" configmap '^  TALDRO_REGISTRATION: "invite"$' 'invite-only registration'
  want_in "$env" configmap "^  TALDRO_PUBLIC_UI_URL: \"https://${ui_host//./\\.}\"\$" "the mail links pointing at $ui_host"
  want_in "$env" configmap '^  TALDRO_SMTP_PORT: "587"$' 'a literal TALDRO_SMTP_PORT'
  # The SMTP credentials come from the same SOPS Secret as DATABASE_URL, under their own keys.
  block=$(grep -E -A4 '^ {12}- name: TALDRO_SMTP_PASSWORD$' "$tmp/$env.deployment.yaml") || true
  grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: smtp-password$' <<<"$block" \
    || { echo "chart-lint: deployment in the $env render does not read TALDRO_SMTP_PASSWORD from key smtp-password of the $name Secret" >&2; exit 1; }
  # Without this rule the API pod's egress is DNS and Postgres only, and every mail times out.
  grep -A6 -E '^ {8}- ipBlock:$' "$tmp/$env.networkpolicy.yaml" | grep -qE '^ {10}port: 587$' \
    || { echo "chart-lint: the $env -api NetworkPolicy has no SMTP egress rule on port 587" >&2; exit 1; }
  # The one place the render says where the UI reads its AEAD key from. Without it the pod
  # sits in CreateContainerConfigError and ArgoCD reports the app Progressing for ever.
  block=$(grep -E -A4 '^ {12}- name: TALDRO_UI_COOKIE_KEY$' "$tmp/$env.ui-deployment.yaml") || true
  grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: TALDRO_UI_COOKIE_KEY$' <<<"$block" \
    || { echo "chart-lint: the UI Deployment in the $env render does not read TALDRO_UI_COOKIE_KEY from the $name Secret" >&2; exit 1; }
  # Anchored to its own name, not to the bare value: `value: "30"` alone would be satisfied by
  # any other env var that happened to be 30.
  grep -A1 -E '^ {12}- name: TALDRO_UI_COOKIE_TTL_DAYS$' "$tmp/$env.ui-deployment.yaml" | grep -qE '^ {14}value: "30"$' \
    || { echo "chart-lint: the UI Deployment in the $env render has no TALDRO_UI_COOKIE_TTL_DAYS: \"30\"" >&2; exit 1; }
  # No bundled Postgres survives into a CloudNativePG environment. `deny` greps the whole render,
  # which is what makes this bite: a Service, a Deployment and a PVC all carry that name.
  deny "$env" "^  name: $name-postgresql\$" "a bundled Postgres object named $name-postgresql"
  np_egress=$(sed -n "/^  name: $name-api\$/,\$p" "$tmp/$env.networkpolicy.yaml" | sed -n '/^  egress:$/,$p')
  grep -qE "^ {14}cnpg\.io/cluster: $name-postgresql\$" <<<"$np_egress" \
    || { echo "chart-lint: the $env -api NetworkPolicy has no egress peer for the CNPG cluster $name-postgresql" >&2; exit 1; }
  grep -A4 -E "^ {14}cnpg\.io/cluster: $name-postgresql\$" <<<"$np_egress" | grep -qE '^ {10}port: 5432$' \
    || { echo "chart-lint: the $env -api CNPG egress peer does not open TCP 5432" >&2; exit 1; }

  # AI is on in staging and NOT in prod: this slice touches staging only, and the pair of
  # assertions is also the chart's proof that an unset provider changes nothing at all.
  case "$env" in
    staging)
      want_in "$env" configmap '^  TALDRO_AI_PROVIDER: "anthropic"$' 'the anthropic provider'
      want_in "$env" configmap '^  TALDRO_AI_MODEL: "claude-sonnet-5"$' 'the configured model'
      want_in "$env" configmap '^  TALDRO_AI_ACCESS: "taste"$' 'the taste allowance'
      want_in "$env" configmap '^  TALDRO_AI_TASTE_ACTIONS: "25"$' 'a literal TALDRO_AI_TASTE_ACTIONS'
      want_in "$env" configmap '^  TALDRO_AI_TASTE_DAILY_CAP: "500"$' 'a literal TALDRO_AI_TASTE_DAILY_CAP'
      want_in "$env" configmap '^  TALDRO_AI_DRAFTS_PER_MIN: "20"$' 'a literal TALDRO_AI_DRAFTS_PER_MIN'
      want_in "$env" configmap '^  TALDRO_AI_ASKS_PER_MIN: "10"$' 'a literal TALDRO_AI_ASKS_PER_MIN'
      want_in "$env" configmap '^  TALDRO_AI_THREAD_RETENTION_DAYS: "30"$' 'the ask thread retention'
      # The UI proxy derives its deadline for the three AI routes from the API's provider timeout
      # (#379): one value, two readers, so a raised timeout cannot leave the proxy answering 504.
      block=$(grep -E -A1 '^ {12}- name: TALDRO_AI_TIMEOUT$' "$tmp/$env.ui-deployment.yaml") || true
      grep -qE '^ {14}value: "25s"$' <<<"$block" \
        || { echo "chart-lint: ui-deployment in the $env render does not hand the proxy TALDRO_AI_TIMEOUT" >&2; exit 1; }
      # The key comes from the same SOPS Secret as DATABASE_URL, under its own key. Without this
      # the pod sits in CreateContainerConfigError and ArgoCD reports Progressing for ever.
      block=$(grep -E -A4 '^ {12}- name: TALDRO_AI_API_KEY$' "$tmp/$env.deployment.yaml") || true
      grep -qE "^ {18}name: $name\$" <<<"$block" && grep -qE '^ {18}key: ai-api-key$' <<<"$block" \
        || { echo "chart-lint: deployment in the $env render does not read TALDRO_AI_API_KEY from key ai-api-key of the $name Secret" >&2; exit 1; }
      # Without this rule the API pod's egress is DNS, Postgres and SMTP only, and every draft
      # times out -- with the only symptom a 502 whose cause is in the provider client's error,
      # not the log of anything in this cluster. Anchored on port 443, because the SMTP rule
      # already renders an ipBlock with the same default CIDR.
      grep -A6 -E '^ {8}- ipBlock:$' "$tmp/$env.networkpolicy.yaml" | grep -qE '^ {10}port: 443$' \
        || { echo "chart-lint: the $env -api NetworkPolicy has no AI egress rule on port 443" >&2; exit 1; }
      ;;
    prod)
      # Prod is deliberately untouched by the first AI slice, and this is what says so: with no
      # provider set the render carries no TALDRO_AI_ key at all and no egress on 443.
      deny "$env" '^  TALDRO_AI_[A-Z_]+:' 'any TALDRO_AI_ key (prod has no provider in this slice)'
      deny "$env" '^ {10}port: 443$' 'an AI egress rule on port 443'
      ;;
  esac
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
    || { echo "chart-lint: $env: expected 3 NetworkPolicies (default-deny, api, ui)" >&2; exit 1; }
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

# externalDatabase and the bundled Postgres are mutually exclusive. Without an explicit refusal the
# chart renders BOTH a Postgres Deployment and an API pointing at a CNPG Secret, which looks healthy
# right up to the moment somebody writes to the wrong one.
if err=$(helm template taldro "$CHART" --set postgresql.auth.password=devpw \
  --set externalDatabase.secretName=taldro-staging-postgresql-app 2>&1); then
  echo "chart-lint: rendering with externalDatabase.secretName and postgresql.enabled=true must fail" >&2
  exit 1
fi
grep -q 'externalDatabase.secretName is set, so postgresql.enabled must be false' <<<"$err" \
  || { echo "chart-lint: the externalDatabase/postgresql conflict failed for the wrong reason: $err" >&2; exit 1; }

# The external path: the API must read DATABASE_URL from the named Secret and the named KEY. The key
# is the whole point -- CNPG's <cluster>-app Secret has eleven of them and only `uri` is a
# connection string.
helm template taldro "$CHART" --namespace taldro \
  --set existingSecret=taldro-staging --set postgresql.enabled=false \
  --set externalDatabase.secretName=taldro-staging-postgresql-app \
  --show-only templates/deployment.yaml > "$tmp/external.deployment.yaml"
block=$(grep -E -A4 '^ {12}- name: DATABASE_URL$' "$tmp/external.deployment.yaml") || true
grep -qE '^ {18}name: taldro-staging-postgresql-app$' <<<"$block" \
  && grep -qE '^ {18}key: uri$' <<<"$block" \
  || { echo "chart-lint: with externalDatabase set, the API does not read DATABASE_URL from key uri of taldro-staging-postgresql-app" >&2; exit 1; }

# The egress peer for an external database. Anchored to the -api policy's own render and to the
# port, because a peer at the right indent under the wrong policy is invisible in a flat grep.
helm template taldro "$CHART" --namespace taldro \
  --set existingSecret=taldro-staging --set postgresql.enabled=false \
  --set externalDatabase.secretName=taldro-staging-postgresql-app \
  --set networkPolicy.databasePodSelector."cnpg\.io/cluster"=taldro-staging-postgresql \
  --show-only templates/networkpolicy.yaml > "$tmp/external.networkpolicy.yaml"
np_egress=$(sed -n '/^  name: taldro-api$/,$p' "$tmp/external.networkpolicy.yaml" | sed -n '/^  egress:$/,$p')
grep -qE '^ {14}cnpg\.io/cluster: taldro-staging-postgresql$' <<<"$np_egress" \
  || { echo "chart-lint: the -api NetworkPolicy has no egress peer selecting the CNPG cluster" >&2; exit 1; }
grep -A4 -E '^ {14}cnpg\.io/cluster: taldro-staging-postgresql$' <<<"$np_egress" | grep -qE '^ {10}port: 5432$' \
  || { echo "chart-lint: the -api CNPG egress peer does not open TCP 5432" >&2; exit 1; }

# Three lines carry the chart name and are expected to move with it: the helm.sh/chart label
# itself, helm's `# Source:` provenance comment (a YAML comment, part of no object) and the
# checksum/config annotation, which is a sha256 of the rendered ConfigMap and therefore of that
# same label. Everything else must be byte-identical.
without_chart_name() { grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):'; }

# The bundled Postgres is still a supported mode -- compose and `mise run db` use it -- but no
# environment renders it any more, so nothing above exercises it. One render, one golden. Without
# this the bundled templates could rot for months and only a developer's laptop would notice.
helm template taldro "$CHART" --namespace taldro --set postgresql.auth.password=devpw \
  > "$tmp/bundled.yaml"
kubeconform -strict -summary -kubernetes-version "$KUBE_VERSION" \
  -schema-location default -schema-location "$CRDS" "$tmp/bundled.yaml"
for t in postgresql-service postgresql-deployment postgresql-pvc networkpolicy deployment; do
  helm template taldro "$CHART" --namespace taldro --set postgresql.auth.password=devpw \
    --show-only "templates/$t.yaml" > "$tmp/bundled.$t.yaml"
done
grep -qE '^  name: taldro-postgresql$' "$tmp/bundled.postgresql-service.yaml" \
  || { echo "chart-lint: the bundled render has no Postgres Service named taldro-postgresql" >&2; exit 1; }
grep -qE '^  name: taldro-postgresql$' "$tmp/bundled.postgresql-deployment.yaml" \
  || { echo "chart-lint: the bundled render has no Postgres Deployment named taldro-postgresql" >&2; exit 1; }
grep -qE '^      storage: 5Gi$' "$tmp/bundled.postgresql-pvc.yaml" \
  || { echo "chart-lint: the bundled render has no 5Gi Postgres data volume" >&2; exit 1; }
grep -qE '^ +- key: k8upjob$' "$tmp/bundled.networkpolicy.yaml" \
  || { echo "chart-lint: the bundled render has no k8up peer in the Postgres NetworkPolicy" >&2; exit 1; }
block=$(grep -E -A4 '^ {12}- name: DATABASE_URL$' "$tmp/bundled.deployment.yaml") || true
grep -qE '^ {18}name: taldro$' <<<"$block" && grep -qE '^ {18}key: DATABASE_URL$' <<<"$block" \
  || { echo "chart-lint: the bundled render does not read DATABASE_URL from key DATABASE_URL of the taldro Secret" >&2; exit 1; }
# Regenerate deliberately, never to make this pass:
#   helm template taldro deploy/helm/taldro --namespace taldro --set postgresql.auth.password=devpw \
#     | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' > deploy/helm/goldens/bundled.yaml
without_chart_name < "$tmp/bundled.yaml" > "$tmp/bundled.stripped.yaml"
diff deploy/helm/goldens/bundled.yaml "$tmp/bundled.stripped.yaml" \
  || { echo "chart-lint: the bundled render is no longer the committed golden" >&2; exit 1; }

# Open registration's three knobs reach the ConfigMap when set, and only then (the goldens above
# prove "only then": none of them names any of the three).
helm template taldro "$CHART" --set postgresql.auth.password=devpw --show-only templates/configmap.yaml \
  --set config.registration=open --set config.blockDisposableEmail=false \
  --set config.signupDailyCap=50 --set-string config.signupIpLimit=5/1h > "$tmp/open-signup.yaml"
for want in 'TALDRO_REGISTRATION: "open"' 'TALDRO_BLOCK_DISPOSABLE_EMAIL: "false"' \
  'TALDRO_SIGNUP_DAILY_CAP: "50"' 'TALDRO_SIGNUP_IP_LIMIT: "5/1h"'; do
  grep -qF "  $want" "$tmp/open-signup.yaml" \
    || { echo "chart-lint: the open-signup render lacks $want" >&2; exit 1; }
done

cp -r "$CHART" "$tmp/renamed"
sed -i 's/^name: taldro$/name: taldro-staging/' "$tmp/renamed/Chart.yaml"
helm template taldro-staging "$tmp/renamed" -f deploy/helm/examples/staging.yaml --namespace taldro-staging \
  | without_chart_name > "$tmp/renamed.yaml"
without_chart_name < "$tmp/staging.yaml" | diff - "$tmp/renamed.yaml"

# The single most important assertion in this file. taldro-prod adopts every released chart in
# ">=0.1.0 <1.0.0" unattended (prune: true, selfHeal: true), so a chart that grows a second
# workload must still render exactly today's API-only objects whenever ui.enabled is false.
# Regenerate the goldens deliberately, never to make this pass:
#   for env in staging prod; do
#     helm template "taldro-$env" deploy/helm/taldro -f "deploy/helm/examples/$env.yaml" \
#       --namespace "taldro-$env" --set ui.enabled=false \
#       | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' \
#       > "deploy/helm/goldens/$env-no-ui.yaml"
#   done
for env in staging prod; do
  render "$env" --set ui.enabled=false | without_chart_name > "$tmp/$env.no-ui.yaml"
  diff "deploy/helm/goldens/$env-no-ui.yaml" "$tmp/$env.no-ui.yaml" \
    || { echo "chart-lint: with ui.enabled=false the $env render is no longer the committed API-only golden" >&2; exit 1; }
done

# ---- the self-hosting mode: the bundled database and the web UI, together, which no environment
# renders and which is therefore the one mode with no other cover. deploy/helm/examples/selfhost.yaml
# is what docs/self-hosting.md tells a reader to copy, so it is rendered here and diffed against its
# own golden, exactly as the bundled mode is.
#
# Both secrets are supplied on the command line rather than in the example file: a committed values
# file must never carry a password or an AEAD key, and this is the same shape the development
# render above uses for postgresql.auth.password.
selfhost() {
  helm template taldro "$CHART" -f deploy/helm/examples/selfhost.yaml --namespace taldro \
    --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey "$@"
}
selfhost > "$tmp/selfhost.yaml"
kubeconform -strict -summary -kubernetes-version "$KUBE_VERSION" \
  -schema-location default -schema-location "$CRDS" "$tmp/selfhost.yaml"
for t in deployment ui-deployment secret ingress ui-ingress postgresql-deployment; do
  selfhost --show-only "templates/$t.yaml" > "$tmp/selfhost.$t.yaml"
done
# The key the chart used to forget. Without it the UI pod sits in CreateContainerConfigError and
# nothing in the render says why.
grep -qE '^  TALDRO_UI_COOKIE_KEY: "devkey"$' "$tmp/selfhost.secret.yaml" \
  || { echo "chart-lint: the self-hosted Secret does not carry TALDRO_UI_COOKIE_KEY" >&2; exit 1; }
block=$(grep -E -A4 '^ {12}- name: TALDRO_UI_COOKIE_KEY$' "$tmp/selfhost.ui-deployment.yaml") || true
grep -qE '^ {18}name: taldro$' <<<"$block" && grep -qE '^ {18}key: TALDRO_UI_COOKIE_KEY$' <<<"$block" \
  || { echo "chart-lint: the self-hosted UI Deployment does not read the key from the chart's own Secret" >&2; exit 1; }
# The bundled database is on in this mode, and the API reads its URL from the same Secret.
grep -qE '^  name: taldro-postgresql$' "$tmp/selfhost.postgresql-deployment.yaml" \
  || { echo "chart-lint: the self-hosted render has no bundled Postgres" >&2; exit 1; }
# Two Ingress hosts, one per workload: ingress.yaml hardcodes the API as every backend, so a self
# hoster who added the UI host to that list would route the browser at the API and see JSON.
grep -qE '^ {16}name: taldro$' "$tmp/selfhost.ingress.yaml" \
  || { echo "chart-lint: the self-hosted API Ingress does not point at the API Service" >&2; exit 1; }
grep -qE '^ {16}name: taldro-ui$' "$tmp/selfhost.ui-ingress.yaml" \
  || { echo "chart-lint: the self-hosted UI Ingress does not point at the UI Service" >&2; exit 1; }

# One tag for both images: the example tells a self hoster that `image.tag` names both, so the UI must follow
# it, and an explicit `ui.image.tag` must still win.
selfhost --set image.tag=v9.9.9 --show-only templates/ui-deployment.yaml \
  | grep -qE '^ +image: "ghcr.io/schaurian/taldro-ui:v9.9.9"$' \
  || { echo "chart-lint: the UI image does not follow image.tag" >&2; exit 1; }
selfhost --set image.tag=v9.9.9 --set ui.image.tag=v8.8.8 --show-only templates/ui-deployment.yaml \
  | grep -qE '^ +image: "ghcr.io/schaurian/taldro-ui:v8.8.8"$' \
  || { echo "chart-lint: ui.image.tag no longer overrides image.tag" >&2; exit 1; }

# `ui.enabled` with no key anywhere must be refused at render time, by name. The alternative is a
# Deployment that applies cleanly and a pod that never starts.
if err=$(helm template taldro "$CHART" -f deploy/helm/examples/selfhost.yaml \
  --set postgresql.auth.password=devpw 2>&1); then
  echo "chart-lint: ui.enabled with no cookie key must fail the render" >&2
  exit 1
fi
grep -q 'ui.config.cookieKey is required' <<<"$err" \
  || { echo "chart-lint: the missing cookie key failed for the wrong reason: $err" >&2; exit 1; }

# Regenerate deliberately, never to make this pass:
#   helm template taldro deploy/helm/taldro -f deploy/helm/examples/selfhost.yaml --namespace taldro \
#     --set postgresql.auth.password=devpw --set ui.config.cookieKey=devkey \
#     | grep -vE '^# Source: |^ *(helm\.sh/chart|checksum/config):' > deploy/helm/goldens/selfhost.yaml
without_chart_name < "$tmp/selfhost.yaml" > "$tmp/selfhost.stripped.yaml"
diff deploy/helm/goldens/selfhost.yaml "$tmp/selfhost.stripped.yaml" \
  || { echo "chart-lint: the self-hosted render is no longer the committed golden" >&2; exit 1; }

# ---- the chart's own defaults, with no example values at all. The one thing a default must never
# do is break an existing install on upgrade, and `config.embeddings: true` would: the model is
# 449 MB of weights on the heap and the default `resources.limits.memory` is 256Mi, so every install
# that did not also raise its limits would go into an OOM loop at boot (staging did exactly that on
# 2026-09-19, exit 137 right after "migrations applied"). An environment that wants smart search
# sets `config.embeddings: true` AND raises its limits -- see deploy/helm/examples/staging.yaml.
helm template taldro "$CHART" --set postgresql.auth.password=devpw \
  --show-only templates/configmap.yaml > "$tmp/default.configmap.yaml"
grep -q '^  TALDRO_EMBEDDINGS: "off"$' "$tmp/default.configmap.yaml" \
  || { echo "chart-lint: the default render must have embeddings off (it does not fit the default memory limit)" >&2; exit 1; }

# Label printers (plan 2026-09-28, decided question 2): the API's own address reaches the API as
# TALDRO_PUBLIC_API_URL when set, and renders nothing when not (so the goldens do not move).
if ! helm template taldro "$CHART" --set postgresql.auth.password=devpw \
  --set config.publicApiUrl=https://api.example.com --show-only templates/configmap.yaml \
  | grep -q 'TALDRO_PUBLIC_API_URL: "https://api.example.com"'; then
  echo "chart-lint: config.publicApiUrl does not reach TALDRO_PUBLIC_API_URL" >&2
  exit 1
fi
if grep -q 'TALDRO_PUBLIC_API_URL' "$tmp/default.configmap.yaml"; then
  echo "chart-lint: TALDRO_PUBLIC_API_URL rendered without config.publicApiUrl" >&2
  exit 1
fi

# Scheduled backups (spec 2026-12-25): off renders nothing (the goldens above prove it), on renders
# a valid claim, the mount and the three variables, and two replicas on a ReadWriteOnce claim are
# refused rather than left to hang a rollout.
helm template taldro "$CHART" --set postgresql.auth.password=devpw --set backup.enabled=true \
  --set backup.interval=6h > "$tmp/backup.yaml"
kubeconform -strict -summary -kubernetes-version "$KUBE_VERSION" \
  -schema-location default -schema-location "$CRDS" "$tmp/backup.yaml"
for want in '^  name: taldro-backups$' '^              mountPath: /var/lib/taldro/backups$' \
  '^            - name: TALDRO_BACKUP_INTERVAL$' '^              value: "6h"$' '^            claimName: taldro-backups$'; do
  grep -qE "$want" "$tmp/backup.yaml" \
    || { echo "chart-lint: the backup render lacks $want" >&2; exit 1; }
done
# A ReadWriteOnce claim cannot follow a surge pod to another node: Recreate, and no rollingUpdate
# block (the API refuses one beside Recreate). ReadWriteMany keeps the rolling update.
grep -qE '^    type: Recreate$' "$tmp/backup.yaml" \
  || { echo "chart-lint: backups on a ReadWriteOnce claim must update by Recreate" >&2; exit 1; }
if grep -q 'rollingUpdate:' "$tmp/backup.yaml"; then
  echo "chart-lint: a Recreate strategy must not carry a rollingUpdate block" >&2
  exit 1
fi
helm template taldro "$CHART" --set postgresql.auth.password=devpw --set backup.enabled=true \
  --set 'backup.persistence.accessModes={ReadWriteMany}' > "$tmp/backup-rwx.yaml"
grep -qE '^    type: RollingUpdate$' "$tmp/backup-rwx.yaml" \
  || { echo "chart-lint: a ReadWriteMany backup claim keeps the rolling update" >&2; exit 1; }
if helm template taldro "$CHART" --set postgresql.auth.password=devpw --set backup.enabled=true \
  --set replicaCount=2 > /dev/null 2>&1; then
  echo "chart-lint: two replicas on a ReadWriteOnce backup claim must not render" >&2
  exit 1
fi

echo "chart ok (staging and prod assertions pass; taldro and taldro-staging render identically apart from helm.sh/chart)"
