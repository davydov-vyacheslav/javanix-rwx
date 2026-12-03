#!/bin/sh
# Static chart checks: lint, render, validate against the Kubernetes schemas, and make sure the values
# schema and the rendered objects hold the contract. Needs helm; kubeconform from PATH or via docker.
# The portal-lib dependency is pulled from the OCI repository in Chart.yaml (public, no login).
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
chart=$root/deploy/chart
values=$chart/ci/values-ci.yaml
kubeconform_image=ghcr.io/yannh/kubeconform:v0.7.0
k8s_version=1.34.0

helm dependency build "$chart"

helm lint "$chart" -f "$values"
rendered=$(helm template rwx "$chart" -f "$values")

if command -v kubeconform >/dev/null 2>&1; then
  printf '%s\n' "$rendered" | kubeconform -strict -summary -kubernetes-version "$k8s_version" -
else
  printf '%s\n' "$rendered" | docker run --rm -i "$kubeconform_image" -strict -summary -kubernetes-version "$k8s_version" -
fi

# no database, backup or secret objects: the platform owns them and secrets are mounted from existing Secrets
if printf '%s\n' "$rendered" | grep -qE '^kind: (StatefulSet|CronJob|PersistentVolumeClaim|Secret)$'; then
  echo "chart rendered a StatefulSet, CronJob, PVC or Secret" >&2
  exit 1
fi

# app-specific schema checks (the same script the portal's reusable workflow runs as its extra check)
"$root/deploy/ci/chart-checks.sh" "$chart" "$values"
