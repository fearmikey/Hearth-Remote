#!/usr/bin/env bash
# Builds the signed release APK for a tag, for upload to the GitHub release.
#
# F-Droid builds the same tag from source (reproducible builds) and only publishes it if its
# unsigned APK is byte-identical to ours, so this mirrors F-Droid's build: a fresh clone of the
# tag and a `git clean` before every build so nothing is incremental.
#
# Usage: scripts/build-release.sh <tag> [keystore.jks] [key-alias]
#   e.g. scripts/build-release.sh v1.0.0
#
# Signing settings come from a private file outside the repo, so the script (and agents running it)
# never prompt for or see the password. Default ~/.config/hearthremote-release/release.env, override
# with RELEASE_CONFIG. chmod 600 it. Contents (bash syntax; quote values):
#   KEYSTORE='/path/to/Release.jks'
#   KS_PASS='keystore password'
#   KEY_PASS='key password'   # optional, defaults to KS_PASS
#   KEY_ALIAS='alias'         # optional
# Without the file, pass the keystore as the 2nd argument and type the passwords when asked.
#
# Output: dist/<tag>/HearthRemote-<versionName>.apk (matches the F-Droid recipe's binary URL);
#         set RELEASE_OUT=<dir> to write somewhere else.
set -euo pipefail

APP_NAME='HearthRemote'
APP_SLUG='hearthremote'
ABIS=()   # () = one universal APK; per-ABI builds: (armeabi-v7a arm64-v8a x86 x86_64)

CONFIG=${RELEASE_CONFIG:-$HOME/.config/$APP_SLUG-release/release.env}
if [[ -f "$CONFIG" ]]; then
    if (( 8#$(stat -c %a "$CONFIG") & 8#077 )); then
        echo "warning: $CONFIG is readable by other users; run: chmod 600 $CONFIG" >&2
    fi
    # shellcheck source=/dev/null
    source "$CONFIG"
fi

TAG=${1:?usage: $0 <tag> [keystore.jks] [key-alias]}
KEYSTORE=${2:-${KEYSTORE:-}}
[[ -n "$KEYSTORE" ]] || { echo "No keystore: pass it as the 2nd argument or set KEYSTORE in $CONFIG" >&2; exit 1; }
KEYSTORE=$(realpath "$KEYSTORE")
ALIAS=${3:-${KEY_ALIAS:-}}

REPO=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
OUT=$(realpath -m "${RELEASE_OUT:-$REPO/dist/$TAG}")
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
if [[ -z "${JAVA_HOME:-}" && -d "$HOME/android-studio/jbr" ]]; then
    export JAVA_HOME="$HOME/android-studio/jbr"
fi
# apksigner runs `java` from PATH.
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"
APKSIGNER=$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)

git -C "$REPO" rev-parse --verify --quiet "refs/tags/$TAG" >/dev/null \
    || { echo "Tag $TAG does not exist" >&2; exit 1; }

if [[ -z "${KS_PASS:-}" ]]; then
    read -rsp "Keystore password: " KS_PASS; echo
    read -rsp "Key password (Enter if same): " KEY_PASS; echo
fi
export RELEASE_KS_PASS="$KS_PASS" RELEASE_KEY_PASS="${KEY_PASS:-$KS_PASS}"
unset KS_PASS KEY_PASS

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
git clone --quiet "$REPO" "$WORK/$APP_NAME"
cd "$WORK/$APP_NAME"
git checkout --quiet --detach "$TAG"

mkdir -p "$OUT"
apk=
build_one() {   # $1 = ABI, or empty for a universal APK
    local abi=${1:-} meta name code
    echo "==> ${abi:-universal}"
    git reset --quiet --hard
    git clean -dffxq
    # If the F-Droid recipe has a prebuild step, repeat it here.
    ./gradlew --quiet --no-daemon assembleRelease ${abi:+-PabiFilter="$abi"}

    meta=app/build/outputs/apk/release/output-metadata.json
    name=$(grep -o '"versionName": *"[^"]*"' "$meta" | cut -d'"' -f4)
    code=$(grep -o '"versionCode": *[0-9]*' "$meta" | grep -o '[0-9]*$')
    apk="$OUT/$APP_NAME-$name${abi:+-$abi}.apk"
    echo "    versionCode $code"
    # F-Droid copies our signature onto its own unsigned build, so signing may only add the
    # APK Signing Block: no v1 JAR signature (rewrites META-INF; needs minSdk >= 24) and
    # no re-alignment of entries (apksigner moves them unless --alignment-preserved).
    "$APKSIGNER" sign --ks "$KEYSTORE" ${ALIAS:+--ks-key-alias "$ALIAS"} \
        --ks-pass env:RELEASE_KS_PASS --key-pass env:RELEASE_KEY_PASS \
        --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
        --v4-signing-enabled false --alignment-preserved true \
        --out "$apk" app/build/outputs/apk/release/app-release-unsigned.apk
    echo "    $apk"
}

if (( ${#ABIS[@]} )); then
    for abi in "${ABIS[@]}"; do build_one "$abi"; done
else
    build_one
fi

echo
"$APKSIGNER" verify --print-certs "$apk" | grep -i 'SHA-256'
echo "Upload everything in $OUT to the GitHub release for $TAG."
