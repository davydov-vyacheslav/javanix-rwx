#!/bin/sh
# The one definition of the build version, used by CI and local builds (needs full tag history).
# Tag vX.Y.Z -> X.Y.Z; n commits after it -> X.Y.Z-n-g<sha>; no tag -> 0.0.0-<count>-g<sha>.
set -eu
if described=$(git describe --tags --long --match 'v[0-9]*.[0-9]*.[0-9]*' 2>/dev/null); then
  version=${described#v}
  case $version in *-0-g*) version=${version%-0-g*} ;; esac
  echo "$version"
else
  echo "0.0.0-$(git rev-list --count HEAD)-g$(git rev-parse --short HEAD)"
fi
