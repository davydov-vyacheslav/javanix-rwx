#!/bin/sh
# Run: sh deploy/ci/version-test.sh
set -eu
script=$(cd "$(dirname "$0")" && pwd)/version.sh
repo=$(mktemp -d)
trap 'rm -rf "$repo"' EXIT
cd "$repo"
git init -q
git config user.email t@t
git config user.name t
git config commit.gpgsign false
git config tag.gpgsign false

check() {
  actual=$(sh "$script")
  case $actual in $1) echo "ok: $actual" ;; *) echo "FAIL: expected $1, got $actual" >&2; exit 1 ;; esac
}

git commit -q --allow-empty -m one
git commit -q --allow-empty -m two
check '0.0.0-2-g[0-9a-f]*'

git tag v1.2.3
check '1.2.3'

git commit -q --allow-empty -m three
git commit -q --allow-empty -m four
check '1.2.3-2-g[0-9a-f]*'
