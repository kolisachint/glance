#!/usr/bin/env bash
# Bump the Android version and create a local release commit/tag. Never pushes.
# Usage: scripts/release.sh [patch|minor|major|X.Y.Z]
set -euo pipefail
cd "$(dirname "$0")/.."

bump=${1:-patch}
if ! git diff --quiet || ! git diff --cached --quiet; then
  echo 'release: commit or stash your changes first' >&2
  exit 1
fi
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo 'release: tracked working tree must be clean' >&2
  exit 1
fi
if [[ "$bump" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  version=$(python3 scripts/bump-version.py set app/AndroidManifest.xml "$bump")
elif [[ "$bump" =~ ^(patch|minor|major)$ ]]; then
  version=$(python3 scripts/bump-version.py bump app/AndroidManifest.xml "$bump")
else
  echo 'usage: scripts/release.sh [patch|minor|major|X.Y.Z]' >&2
  exit 2
fi
tag="v$version"
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then
  git checkout -- app/AndroidManifest.xml
  echo "release: tag $tag already exists" >&2
  exit 1
fi
git add app/AndroidManifest.xml
git commit -m "chore: release $version"
git tag -a "$tag" -m "Free My TV $version"
printf '\nCreated local release %s. Nothing was pushed.\n' "$tag"
printf 'Review, then push with: git push origin HEAD:main %s\n' "$tag"
