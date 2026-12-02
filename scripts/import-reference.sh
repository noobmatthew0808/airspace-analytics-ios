#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
git init -q "$tmp/upstream"
git -C "$tmp/upstream" fetch -q --depth=1 https://github.com/ap-andersson/sky-app.git 75e0e3b6131dc254c7aee49edcf3f992b2b43026
test "$(git -C "$tmp/upstream" rev-parse FETCH_HEAD^{tree})" = 3aee0e29477015899e002f2c1abbc5930a56aded
mkdir -p reference/sky-app
git -C "$tmp/upstream" archive FETCH_HEAD | tar -x -C reference/sky-app
python3 scripts/verify-reference.py
