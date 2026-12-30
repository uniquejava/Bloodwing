#!/usr/bin/env bash
# The tag and Marketplace jobs can run in either order for the same commit.
set -euo pipefail

tag="v$VERSION"
if gh release view "$tag" --repo "$GITHUB_REPOSITORY" >/dev/null; then
  gh release upload "$tag" "$1" --repo "$GITHUB_REPOSITORY"
else
  gh release create "$tag" --repo "$GITHUB_REPOSITORY" --verify-tag \
    --title "Bloodwing $tag" --notes-file build/release-notes.md "$1"
fi
