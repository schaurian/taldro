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

{{- /* The Secret the API reads DATABASE_URL from, and the key inside it. externalDatabase wins;
the bundled and development paths keep reading DATABASE_URL from taldro.secretName. */ -}}
{{- define "taldro.databaseSecretName" -}}
{{- .Values.externalDatabase.secretName | default (include "taldro.secretName" .) }}
{{- end }}

{{- define "taldro.databaseSecretKey" -}}
{{- if .Values.externalDatabase.secretName }}
{{- required "externalDatabase.secretKey must not be empty when externalDatabase.secretName is set" .Values.externalDatabase.secretKey }}
{{- else }}
{{- "DATABASE_URL" }}
{{- end }}
{{- end }}

{{- /* Two databases in one release is not a configuration, it is an accident. Rendering both a
bundled Postgres and an external one produces an API bound to exactly one of them and a second,
fully working database that silently diverges. Refuse the render instead. */ -}}
{{- define "taldro.validateDatabase" -}}
{{- if and .Values.externalDatabase.secretName .Values.postgresql.enabled -}}
{{- fail "externalDatabase.secretName is set, so postgresql.enabled must be false" -}}
{{- end -}}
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

{{- define "taldro.metricsPort" -}}
{{- (splitList ":" .Values.config.metricsBind) | last }}
{{- end }}

{{- define "taldro.ui.fullname" -}}
{{- printf "%s-ui" (include "taldro.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "taldro.ui.selectorLabels" -}}
app.kubernetes.io/name: {{ include "taldro.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: ui
{{- end }}

{{- define "taldro.ui.imageTag" -}}
{{- .Values.ui.image.tag | default .Values.image.tag | default .Chart.AppVersion }}
{{- end }}

{{- define "taldro.ui.labels" -}}
helm.sh/chart: {{ include "taldro.chart" . }}
{{ include "taldro.ui.selectorLabels" . }}
app.kubernetes.io/version: {{ include "taldro.ui.imageTag" . | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "taldro.ui.httpPort" -}}
{{- (splitList ":" .Values.ui.config.bind) | last }}
{{- end }}

{{- /* The in-cluster API this release's UI talks to, unless values name another. */ -}}
{{- define "taldro.ui.apiUrl" -}}
{{- if .Values.ui.config.apiUrl }}
{{- .Values.ui.config.apiUrl }}
{{- else }}
{{- printf "http://%s:%v" (include "taldro.fullname" .) .Values.service.port }}
{{- end }}
{{- end }}

{{/* The scheduled backups' claim: the operator's own, or the chart's `<fullname>-backups`. */}}
{{- define "taldro.backupClaim" -}}
{{- .Values.backup.persistence.existingClaim | default (printf "%s-backups" (include "taldro.fullname" .)) }}
{{- end }}
