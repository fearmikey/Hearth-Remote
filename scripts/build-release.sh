#!/usr/bin/env bash
# Build and sign the Hearth Remote release APK for a pushed tag, exactly the way F-Droid builds
# it, so F-Droid's reproducible-build check can copy this APK's signature onto its own build and
# ship it with the owner's key.
#
#   scripts/build-release.sh v0.1.0
#
# Output: dist/<tag>/HearthRemote-<version>.apk. The file name is fixed: the F-Droid recipe
# downloads https://github.com/fearmikey/Hearth-Remote/releases/download/v%v/HearthRemote-%v.apk
# (renaming it needs the recipe changed first).
#
# Secrets come from ~/.config/hearthremote-release/release.env (chmod 600):
#   KEYSTORE=...  KS_PASS=...  KEY_PASS=... (optional)  KEY_ALIAS=... (optional)
# KEYSTORE defaults to ~/Documents/Keystores/HearthRemote-Release.jks. Missing passwords are
# prompted for. They reach keytool/apksigner through environment variables only, never on the
# command line. Agents never read this file.
#
# Overrides (for testing): REPO_URL, DIST_DIR, RELEASE_ENV, EXPECTED_CERT, KEEP_WORK=1,
# JAVA_HOME, ANDROID_HOME, SKIP_WHATSNEW_CHECK=1 (only for tags older than the What's new guard,
# e.g. rebuilding v0.1.0).
set -euo pipefail

die()  { echo "error: $*" >&2; exit 1; }
warn() { echo "warning: $*" >&2; }

APP_NAME='HearthRemote'
APP_SLUG='hearthremote'
ABIS=()   # () = one universal APK; per-ABI builds: (armeabi-v7a arm64-v8a x86 x86_64)

TAG=${1:-}
[[ $TAG =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]] || die "usage: $0 vX.Y.Z"
VERSION=${BASH_REMATCH[1]}

# Release signing certificate (lowercase hex, no colons) = AllowedAPKSigningKeys in the F-Droid
# recipe. Empty until the first release prints it; from then on every build must match it.
EXPECTED_CERT=${EXPECTED_CERT:-18bf875f2b1905755f0a4bfb81f63494090e2933b719258b624dd285b566564c}
REPO_URL=${REPO_URL:-https://github.com/fearmikey/Hearth-Remote.git}
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
DIST_DIR=${DIST_DIR:-$ROOT/dist/$TAG}
RELEASE_ENV=${RELEASE_ENV:-$HOME/.config/$APP_SLUG-release/release.env}

export JAVA_HOME=${JAVA_HOME:-$HOME/android-studio/jbr}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
export PATH="$JAVA_HOME/bin:$PATH"   # apksigner and keytool need java on PATH
[[ -x $JAVA_HOME/bin/java ]] || die "no java at JAVA_HOME=$JAVA_HOME"
BUILD_TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/*/ 2>/dev/null | sort -V | tail -1)
APKSIGNER=${BUILD_TOOLS%/}/apksigner
[[ -x $APKSIGNER ]] || die "apksigner not found under $ANDROID_HOME/build-tools"

# --- Secrets ---------------------------------------------------------------
if [[ -f $RELEASE_ENV ]]; then
  perms=$(stat -c %a "$RELEASE_ENV")
  [[ $perms =~ ^[4-7]00$ ]] || warn "$RELEASE_ENV is readable by others (mode $perms); run: chmod 600 '$RELEASE_ENV'"
  set -a
  # shellcheck disable=SC1090
  source "$RELEASE_ENV"
  set +a
else
  warn "$RELEASE_ENV not found; prompting for secrets"
fi
KEYSTORE=${KEYSTORE:-$HOME/Documents/Keystores/$APP_NAME-Release.jks}
[[ -f $KEYSTORE ]] || die "keystore not found: $KEYSTORE"
if [[ -z ${KS_PASS:-} ]]; then
  read -rsp "Keystore password: " KS_PASS; echo >&2
fi
export KS_PASS
SIGN_ARGS=(--ks "$KEYSTORE" --ks-pass env:KS_PASS)
if [[ -n ${KEY_ALIAS:-} ]]; then SIGN_ARGS+=(--ks-key-alias "$KEY_ALIAS"); fi
if [[ -n ${KEY_PASS:-} ]]; then export KEY_PASS; SIGN_ARGS+=(--key-pass env:KEY_PASS); fi

# Fail on a wrong password now, not after a several-minute build.
keytool -list -keystore "$KEYSTORE" -storepass:env KS_PASS >/dev/null 2>&1 \
  || die "cannot open $KEYSTORE (wrong KS_PASS?)"

# --- Build from a fresh clone of the pushed tag (mirrors F-Droid) ----------
WORK=$(mktemp -d "${TMPDIR:-/tmp}/$APP_SLUG-release.XXXXXX")
cleanup() { if [[ ${KEEP_WORK:-0} == 1 ]]; then echo "work dir kept: $WORK"; else rm -rf "$WORK"; fi; }
trap cleanup EXIT

echo "==> Cloning $REPO_URL at $TAG"
git clone --quiet "$REPO_URL" "$WORK/src" || die "clone of $REPO_URL failed"
cd "$WORK/src"
git -c advice.detachedHead=false checkout --quiet "refs/tags/$TAG" \
  || die "tag $TAG is not on $REPO_URL (push it after the release PR is merged)"
COMMIT=$(git rev-parse HEAD)
grep -q "versionName = \"$VERSION\"" app/build.gradle.kts \
  || die "app/build.gradle.kts at $TAG does not have versionName \"$VERSION\""
# Every release ships a reviewed "What's new" entry (or is listed as silent).
if [[ ${SKIP_WHATSNEW_CHECK:-0} == 1 ]]; then
  warn "SKIP_WHATSNEW_CHECK=1: not checking the What's new entry"
else
  bash "$ROOT/scripts/check-whatsnew.sh" "$VERSION" "$WORK/src" \
    || die "$TAG has no complete What's new entry for $VERSION (see above); fix it in a new version, never move the tag"
fi

# The F-Droid recipe deletes gradle/gradle-daemon-jvm.properties and builds with the system JDK;
# here Gradle uses JAVA_HOME (Android Studio's JBR) instead, which gives the same output.

mkdir -p "$DIST_DIR"
LAST=
build_one() {   # $1 = ABI, or empty for a universal APK
  local abi=${1:-} out unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
  echo "==> Building $TAG ($COMMIT) ${abi:-universal}"
  git reset --quiet --hard
  git clean -dffxq
  ./gradlew --quiet --no-daemon assembleRelease ${abi:+-PabiFilter="$abi"}
  [[ -f $unsigned ]] || die "build produced no $unsigned"
  out=$DIST_DIR/$APP_NAME-$VERSION${abi:+-$abi}.apk
  rm -f "$out"
  echo "==> Signing"
  # F-Droid copies our signature onto its own unsigned build, so signing may only add the APK
  # Signing Block: no v1 JAR signature (rewrites META-INF) and no re-alignment of entries.
  "$APKSIGNER" sign "${SIGN_ARGS[@]}" \
    --alignment-preserved true \
    --v1-signing-enabled false --v2-signing-enabled true \
    --v3-signing-enabled true --v4-signing-enabled false \
    --out "$out" "$unsigned"
  LAST=$out
}

if (( ${#ABIS[@]} )); then
  for abi in "${ABIS[@]}"; do build_one "$abi"; done
else
  build_one
fi

VERIFY=$("$APKSIGNER" verify --print-certs -v "$LAST")
CERT=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<<"$VERIFY" | head -1)
[[ -z $CERT ]] && CERT=$(sed -n 's/^.*Signer: certificate SHA-256 digest: //p' <<<"$VERIFY" | head -1)
grep -q 'Verified using v2 scheme (APK Signature Scheme v2): true' <<<"$VERIFY" || die "APK is not v2-signed"

echo
echo "Tag:     $TAG"
echo "Commit:  $COMMIT"
for f in "$DIST_DIR"/*.apk; do echo "APK:     $f  (sha256 $(sha256sum "$f" | cut -d' ' -f1))"; done
echo "Certificate SHA-256: $CERT"
if [[ -z $EXPECTED_CERT ]]; then
  echo "FIRST RELEASE: no certificate pinned yet. Pin $CERT in the next commit:"
  echo "  EXPECTED_CERT in scripts/build-release.sh, AGENTS.md (F-Droid state) and"
  echo "  AllowedAPKSigningKeys in fdroid/com.fearmikey.$APP_SLUG.yml."
elif [[ $CERT != "$EXPECTED_CERT" ]]; then
  rm -f "$DIST_DIR"/*.apk
  die "certificate does not match the expected $EXPECTED_CERT; APKs deleted"
else
  echo "Certificate matches AllowedAPKSigningKeys."
fi
