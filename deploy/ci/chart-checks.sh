#!/bin/sh
# rwx-specific chart checks: the values schema must hold the app's contract. Generic checks (lint, kubeconform,
# forbidden kinds) are the portal's reusable workflow, or ../infrastructure/scripts/ci/chart-static.sh locally.
# Usage: deploy/ci/chart-checks.sh [chart dir] [values file]
set -eu
root=$(cd "$(dirname "$0")/../.." && pwd)
chart=${1:-$root/deploy/chart}
values=${2:-$chart/ci/values-ci.yaml}

# the schema must reject a second replica and a missing required value
if helm template rwx "$chart" -f "$values" --set replicaCount=2 >/dev/null 2>&1; then
  echo "values schema accepted replicaCount=2" >&2
  exit 1
fi
echo "rejected as expected: replicaCount=2"
if helm template rwx "$chart" -f "$values" --set datasourceContact= >/dev/null 2>&1; then
  echo "values schema accepted an empty datasourceContact" >&2
  exit 1
fi
echo "rejected as expected: empty datasourceContact"
if helm template rwx "$chart" -f "$values" --set auth.idp.issuer=https://idp.example.com/ >/dev/null 2>&1; then
  echo "values schema accepted an issuer with a trailing slash" >&2
  exit 1
fi
echo "rejected as expected: issuer with a trailing slash"
if helm template rwx "$chart" -f "$values" --set auth.idp.internalUrl=http://idp.example.com/ >/dev/null 2>&1; then
  echo "values schema accepted an internalUrl with a trailing slash" >&2
  exit 1
fi
echo "rejected as expected: internalUrl with a trailing slash"

# the keys of the shared libraries (javanix-common-identity): the IdP settings are portal.auth.idp.*, the client secret
# is a mounted file of that name, and nothing of it is an env var or in the ConfigMap
rendered=$(helm template rwx "$chart" -f "$values")
printf '%s\n' "$rendered" | grep -q 'path: portal.auth.idp.client-secret' || { echo "the client secret is not mounted as the file portal.auth.idp.client-secret" >&2; exit 1; }
printf '%s\n' "$rendered" | grep -qE 'rwx\.(auth|portal)|RWX_(AUTH|PORTAL)' && { echo "an old rwx.auth or rwx.portal key is still rendered" >&2; exit 1; }
printf '%s\n' "$rendered" | grep -qiE 'client-secret:|CLIENT_SECRET' && { echo "the client secret appears as a value or an env var" >&2; exit 1; }
echo "ok: shared-library keys rendered, secret only as a file"
