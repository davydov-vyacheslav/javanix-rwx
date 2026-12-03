#!/bin/sh
# rwx-specific chart checks: the values schema must hold the app's contract. Generic checks (lint, kubeconform,
# forbidden kinds) are the portal's reusable workflow, or chart-static.sh locally.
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
