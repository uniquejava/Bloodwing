#!/usr/bin/env bash
set -euo pipefail

git diff --quiet HEAD -- gradle.properties || { echo "Commit gradle.properties first" >&2; exit 1; }
version=$(sed -n 's/^version *= *//p' gradle.properties)
if [[ ! $version =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]; then
  echo "Expected a stable version (X.Y.Z) in gradle.properties, got $version" >&2
  exit 1
fi

case "${1:-}" in
  tag|check)
    if [[ $1 == check && ${2:-} != "v$version" ]]; then
      echo "Expected v$version from gradle.properties, got ${2:-no tag}" >&2
      exit 1
    fi
    git show HEAD:CHANGELOG.md | awk -v section="[$version]" '
      /^## / { active = ($2 == section); next }
      active && /^[-*] / { found = 1 }
      END { exit !found }
    ' || { echo "Run ./gradlew patchChangelog and commit the notes for $version" >&2; exit 1; }
    if [[ $1 == tag ]]; then git tag "v$version"; fi
    ;;
  next)
    major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
    latest=$(git tag --merged HEAD --sort=-version:refname | awk '/^v[0-9]+\.[0-9]+\.[0-9]+$/ && !found { print; found=1 }')
    if [[ $latest != "v$version" ]]; then
      echo "Expected v$version, latest local release tag on this branch is ${latest:-missing}" >&2
      exit 1
    fi
    minor_version="$major.$((minor + 1)).0-beta"
    patch_version="$major.$minor.$((patch + 1))-beta"
    printf 'After %s, choose minor (%s) or patch (%s): ' "$version" "$minor_version" "$patch_version" >&2
    read -r choice
    case "$choice" in
      minor) version=$minor_version ;;
      patch) version=$patch_version ;;
      *) echo "Expected minor or patch" >&2; exit 1 ;;
    esac
    sed "s/^version *=.*/version = $version/" gradle.properties > gradle.properties.tmp
    mv gradle.properties.tmp gradle.properties ;;
  *) echo "Usage: $0 tag | check <tag> | next" >&2; exit 1 ;;
esac
echo "$version"
