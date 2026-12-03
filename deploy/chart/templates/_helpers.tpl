{{/* Container environment: the pointer to the mounted config (portal-lib) and, only when javaOpts is set, the JVM flags (not secret; empty keeps the image's). */}}
{{- define "rwx.env" -}}
{{ include "portal-lib.springEnv" . }}
{{- range .Values.extraPorts }}
{{- if eq .name "management" }}
- name: MANAGEMENT_SERVER_PORT
  value: {{ .port | quote }}
{{- end }}
{{- end }}
{{- if .Values.javaOpts }}
- name: JAVA_TOOL_OPTIONS
  value: {{ .Values.javaOpts | quote }}
{{- end }}
{{- end }}

{{/* Secrets are projected as files named after the Spring property (portal-lib.springVolumes). */}}
{{- define "rwx.volumes" -}}
{{ include "portal-lib.springVolumes" (dict "context" . "secrets" (list
    (dict "name" .Values.database.existingSecret
          "files" (list (list "username" "spring.datasource.username") (list "password" "spring.datasource.password")))
    (dict "name" .Values.auth.idp.existingSecret
          "files" (list (list "client-secret" "rwx.auth.idp.client-secret"))))) }}
{{- end }}
