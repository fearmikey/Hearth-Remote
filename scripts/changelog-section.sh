#!/usr/bin/env bash
# Prints one version's section of CHANGELOG.md (without its "## [X.Y.Z]" heading), for
# `gh release create ... --notes-file`. Fails if the section is missing or empty.
#
#   scripts/changelog-section.sh 0.1.0 > /tmp/notes.md
set -euo pipefail
VERSION=${1:?usage: $0 X.Y.Z}
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
V=${VERSION//./\\.}
out=$(awk -v re="^## \\\\[$V\\\\]" '
  $0 ~ re { on = 1; next }
  on && /^## \[/ { exit }
  on { print }
' "$ROOT/CHANGELOG.md" | sed -e '/./,$!d' | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}')
[[ -n ${out//[[:space:]]/} ]] || { echo "error: no CHANGELOG.md section for $VERSION" >&2; exit 1; }
printf '%s\n' "$out"
