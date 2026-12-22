#!/usr/bin/env bash
# Release guard for the "What's new" popup:
#
#   scripts/check-whatsnew.sh X.Y.Z [repo-dir]
#
# Fails unless WhatsNew.kt has an entry for X.Y.Z (a "// whatsnew:begin X.Y.Z" block) or lists
# X.Y.Z in WhatsNew.silent, and unless strings_whatsnew.xml is free of TODO markers (the
# TODO(whatsnew) review comment scripts/whatsnew_from_changelog.py writes above new strings).
# A cheap grep, so scripts/build-release.sh runs it before the long build. WhatsNewEntriesTest
# checks the same (and more) in the unit tests.
set -euo pipefail

VERSION=${1:-}
[[ $VERSION =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "usage: $0 X.Y.Z [repo-dir]" >&2; exit 2; }
ROOT=${2:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}
KT=$ROOT/app/src/main/java/com/fearmikey/hearthremote/ui/whatsnew/WhatsNew.kt
XML=$ROOT/app/src/main/res/values/strings_whatsnew.xml
[[ -f $KT ]] || { echo "error: $KT not found" >&2; exit 1; }
[[ -f $XML ]] || { echo "error: $XML not found" >&2; exit 1; }

V=${VERSION//./\\.}
if ! grep -Eq "^[[:space:]]*// whatsnew:begin $V\$" "$KT" \
   && ! grep -Eq "^[[:space:]]*\"$V\",[[:space:]]*\$" "$KT"; then
  cat >&2 <<EOF
error: WhatsNew.kt has no "What's new" entry for $VERSION and doesn't list it in WhatsNew.silent.
  Generate it from the CHANGELOG:  scripts/whatsnew_from_changelog.py $VERSION
  (then review the strings and delete the TODO(whatsnew) comment), or, for a release without a popup:
  scripts/whatsnew_from_changelog.py $VERSION --silent
  See AGENTS.md, RELEASE WORKFLOW > Steps.
EOF
  exit 1
fi

if grep -q "TODO" "$XML"; then
  echo "error: unreviewed \"What's new\" strings (TODO marker) in ${XML#"$ROOT"/}:" >&2
  grep -n "TODO" "$XML" | sed 's/^/  /' >&2
  echo "  Review and trim the strings, then delete the TODO(whatsnew) comment." >&2
  exit 1
fi
echo "What's new: OK for $VERSION"
