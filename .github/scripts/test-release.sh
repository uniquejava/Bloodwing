#!/usr/bin/env bash
set -euo pipefail

release="$(cd "$(dirname "$0")" && pwd)/release-version.sh"
repo=$(mktemp -d)
trap 'rm -rf "$repo"' EXIT
cd "$repo"
git init -q
git config user.name Test
git config user.email test@example.org
git config commit.gpgsign false
git config tag.gpgsign false

reject() {
  local expected=$1
  shift
  if "$release" "$@" </dev/null >log 2>&1 || ! grep -Fq "$expected" log; then
    echo "Expected '$expected' when running $*" >&2
    cat log >&2
    exit 1
  fi
}

echo 'version = 1.2.3' > gradle.properties
echo '## [Unreleased]' > CHANGELOG.md
git add gradle.properties CHANGELOG.md
git commit -qm release
reject patchChangelog tag
printf '## [1.2.3] - 2026-01-01\n\n- Example change\n' >> CHANGELOG.md
git commit -qam notes
test "$("$release" tag)" = 1.2.3
test "$(git tag --points-at HEAD)" = v1.2.3
test "$("$release" check v1.2.3)" = 1.2.3
reject 'Expected v1.2.3' check v1.2.4

reject 'choose minor' next
echo invalid | "$release" next 2>/dev/null && exit 1
git diff --exit-code
echo minor | "$release" next 2>/dev/null
grep -Fx 'version = 1.3.0-beta' gradle.properties
git restore gradle.properties
echo patch | "$release" next 2>/dev/null
grep -Fx 'version = 1.2.4-beta' gradle.properties
reject 'Commit gradle.properties' tag
git commit -qam development
reject 'Expected a stable version' tag

git tag v1.2.4
git restore --source=v1.2.3 gradle.properties
git commit -qam stale
reject 'v1.2.4' next
