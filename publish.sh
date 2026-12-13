#!/usr/bin/env bash
# Creates a GitHub repo for RoomSweep, pushes the code, and tags v1.0.0 so
# GitHub Actions builds the APK and attaches it to a Release.
# Requires: git and the GitHub CLI (gh), logged in with `gh auth login`.
set -euo pipefail

REPO_NAME="${1:-roomsweep}"
VISIBILITY="${2:-public}"   # or: private

cd "$(dirname "$0")"

command -v gh >/dev/null || { echo "GitHub CLI not found. Install it: brew install gh"; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "Not logged in. Run: gh auth login"; exit 1; }

if [ ! -d .git ]; then
  git init -q -b main
fi
git add -A
git commit -q -m "RoomSweep: hidden camera detector for Android" || true

if ! git remote get-url origin >/dev/null 2>&1; then
  gh repo create "$REPO_NAME" --"$VISIBILITY" --source=. --remote=origin \
    --description "Android app that helps travelers find hidden cameras in hotel rooms" --push
else
  git push -u origin main
fi

git tag -f v1.0.0
git push -f origin v1.0.0

URL="$(gh repo view --json url -q .url)"
echo
echo "Repo:     $URL"
echo "Build:    $URL/actions"
echo "APK:      $URL/releases   (ready in ~5 minutes)"
echo
echo "Watching the build (Ctrl+C to stop watching; the build keeps going)…"
sleep 8
gh run watch --exit-status "$(gh run list --limit 1 --json databaseId -q '.[0].databaseId')" || true
