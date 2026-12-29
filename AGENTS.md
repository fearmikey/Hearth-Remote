# Hearth Remote - Guidelines for AI Agents & Developers

## AGENT WORKFLOW & CODE MAP (.agent_manifest.json)

### MANDATORY CODE MAP CONSULTATION
Before attempting any code modification, agents **MUST** consult `.agent_manifest.json` to identify the architectural pattern, data flow and the specific files responsible for the feature. Do not guess file paths.

### MANIFEST MUST BE UPDATED WITH EVERY CHANGE
Any change to the app **MUST** include a matching update to `.agent_manifest.json` in the same change (same edit session and same commit). This applies whenever you:
* Add, rename, move, or delete a source file, asset, or native (C++/JNI) file.
* Add, remove, or change a feature, preference, or UI screen.
* Change data flow, interfaces between layers, or DI/object-graph construction.
* Change build configuration (Gradle, version catalog, CMake, SDK levels, dependencies) or the app version.
* Fix or introduce an item listed under `known_gaps_and_stubs`.

When updating, also bump `manifest_meta.last_updated` (and `manifest_meta.app_version` on releases). Keep paths repo-relative and accurate. A change is not complete until the manifest reflects it. If a change truly has no effect on the map (e.g., a pure logic fix inside an existing function), still bump `last_updated` and update any description that changed.

### GIT COMMIT ATTRIBUTION
Do **NOT** add AI attribution to commits or PRs: no `Co-Authored-By: Claude ...` (or any AI co-author) trailers and no "Generated with Claude Code" lines. Commits are authored by the repository owner only.

## PROJECT CONVENTIONS

* **Distribution:** F-Droid. No Google Play Services, Firebase, ML Kit, proprietary or telemetry libraries, and no prebuilt binaries checked into the repo. Dependencies must be GPLv3-compatible and come from Maven Central / Google Maven. Ask the owner before adding any dependency or binary data file.
* **LAN only (except opt-in app icons):** The app never contacts Apple or any other internet service, except that the off-by-default "Show app icons" setting looks icons up on itunes.apple.com and downloads them from Apple's image servers (*.mzstatic.com). All other traffic goes to Apple TVs on the local network: mDNS discovery (`_companion-link._tcp`, `_airplay._tcp`), the Companion link (TCP, usually 49153) and AirPlay 2 (TCP 7000 plus the media-remote data channel the TV opens). Pairing credentials are stored only on the phone and excluded from backup.
* **App name:** The display name is "Hearth Remote" (with a space): `app_name`, UI text, fastlane `title.txt`, README, release titles. GitHub repo is `fearmikey/Hearth-Remote`. Other identifiers that can't contain spaces stay `HearthRemote`: `rootProject.name`, APK file names (`HearthRemote-X.Y.Z.apk`), `APP_NAME` in `scripts/build-release.sh`, class/theme names. Package `com.fearmikey.hearthremote`.
* **Branding:** Original UI, icon and wording. Don't copy Apple's artwork, icons, remote layout graphics or text; "Apple TV" only to describe compatibility. Not affiliated with Apple.
* **Architecture:** Two Gradle modules.
  * `:core` (pure Kotlin/JVM 17, no Android imports): `crypto/` (SRP-6a, HKDF, ChaCha20-Poly1305, Ed25519/X25519 via BouncyCastle lightweight API), `hap/` (TLV8, transport-independent HAP pair-setup/pair-verify, `HapCredentials`), `companion/` (OPACK, Companion frames, `RemoteControl` implementation), `airplay/` + `mrp/` (AirPlay 2 pairing + RTSP session, media-remote tunnel, hand-written protobuf codec, `NowPlayingSource`), `discovery/` (TXT parsing, record merge), `api/Api.kt` (the public types and the `HearthCore` factories the app calls). Everything protocol-level is unit tested on the JVM; opt-in end-to-end tests run against pyatv's fake Apple TV.
  * `:app` (Compose, Material 3): NsdManager discovery -> `HearthCore.mergeRecords` -> device list; pairing wizard; remote screen. AndroidViewModels hold sessions from `HearthCore`.
* **API stability:** `core/api/Api.kt` is the contract between the protocol code and the UI; change it only additively and update the app's debug simulator in the same change.
* **Dependency wiring:** Manual. `HearthRemoteApp` creates one `AppContainer`; reach it with `context.appContainer`.
* **Strings:** all UI text goes in string resources, never inline: `strings_common.xml` (shared action labels), `strings_app.xml` (screens, settings, setup), `strings.xml` (app name, channel names), `strings_whatsnew.xml` ("What's new" popup; release entries are generated, see RELEASE WORKFLOW step 4). Use `stringResource` in composables, `getApplication<Application>().getString` in ViewModels. Positional format args (`%1$s`), plurals for counts.
* **Reproducible builds:** keep the `ArtProfile` task disabling, the `dependenciesInfo` block and `vcsInfo { include = false }` in `app/build.gradle.kts`, keep the release build type without a `signingConfig`, and never add path-, time- or machine-dependent build inputs.
* **US English** in all text, code comments and docs.

## RELEASE WORKFLOW (GITHUB + F-DROID REPRODUCIBLE BUILDS)

Releases are cut on the owner's PC (Tower) by the agent in Android Studio, the same way as Vectura Garage: the owner says "cut a release" and the agent does every step below. The signing key never leaves Tower.

### F-Droid state: inclusion MR open. Last checked 2026-12-29.
* Inclusion MR: <https://gitlab.com/fdroid/fdroiddata/-/merge_requests/64900> (branch `com.fearmikey.hearthremote`, worktree `~/fdroid/fdroiddata-hearthremote`). A copy of the recipe is `fdroid/com.fearmikey.hearthremote.yml` in this repo (one universal APK, `subdir: app`, `gradle: yes`, plus the `sudo`/`rm` lines for `gradle/gradle-daemon-jvm.properties`).
* `Binaries: https://github.com/fearmikey/Hearth-Remote/releases/download/v%v/HearthRemote-%v.apk`
* `AllowedAPKSigningKeys`: `18bf875f2b1905755f0a4bfb81f63494090e2933b719258b624dd285b566564c` (pinned from the 0.1.0 release; = `EXPECTED_CERT` in `scripts/build-release.sh`). Keystore: `~/Documents/Keystores/HearthRemote-Release.jks`.
* How it works once included: F-Droid's checkupdates bot adds a build entry for each new `vX.Y.Z` tag, builds it, checks that its build equals our GitHub APK apart from the signature, and ships **our** signed APK. A missing, misnamed or differently built GitHub asset fails the F-Droid build.

**Agents MUST re-run these checks at the start of every release, because the state can change:**
1. Read the state line above. If it says an MR is open or merged, check the recipe on fdroiddata (`git -C ~/fdroid/fdroiddata fetch origin master`, then `git -C ~/fdroid/fdroiddata show origin/master:metadata/com.fearmikey.hearthremote.yml`; fetch only, never switch that shared checkout's branch): `Binaries:` and `AllowedAPKSigningKeys` unchanged, no new build steps.
2. `curl -s "https://gitlab.com/api/v4/projects/fdroid%2Ffdroiddata/merge_requests?state=opened&search=com.fearmikey.hearthremote&in=title,description"`: if a bot update or any other MR for this app is open, stop and tell the owner.
3. Once published: `curl -s https://f-droid.org/api/v1/packages/com.fearmikey.hearthremote`, download the newest APK and run `apksigner verify --print-certs` on it; the signer must equal `AllowedAPKSigningKeys`.

If anything differs from the above, stop and ask the owner before releasing, and update this section.

### Trigger
The owner saying "cut a release", "do a release" or "new release build" approves committing, pushing the `release/vX.Y.Z` branch, opening and merging its release PR into `master`, tagging and pushing the tag, running the build script and creating the GitHub release. It does **not** approve pushing anything to fdroiddata or GitLab.

### Steps
1. Re-check the F-Droid state (above).
2. Version: bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts` (patch bump unless told otherwise). **First release (0.1.0):** the version is already set; don't bump. Keep the `dependenciesInfo` block, `vcsInfo { include = false }` and the ArtProfile task disabling.
3. Add `## [X.Y.Z] - YYYY-MM-DD` at the top of `CHANGELOG.md` (Added / Changed / Fixed), moving everything under `[Unreleased]` into it. Never add to an already released section. **First release:** the 0.1.0 section exists; update its date to today.
4. **"What's new" popup:** run `python3 scripts/whatsnew_from_changelog.py X.Y.Z` (after step 3, so the `[X.Y.Z]` section exists; preview first with `--unreleased --dry-run`). It turns the section's bold `- **Title:** text` bullets under Added and Changed (at most 6, Added first; `<!-- whatsnew: skip -->` in a bullet drops it, `<!-- whatsnew: headline -->` forces it in from any subsection, e.g. Fixed) into the `X.Y.Z` entry in `app/.../ui/whatsnew/WhatsNew.kt` and its strings in `values/strings_whatsnew.xml`, under a `TODO(whatsnew)` review comment. App users see it once, over the home screen, the first time they open the new version (never on a fresh install). Then:
   * **Plain bullets:** the script refuses any Added/Changed bullet without a bold title and lists them. Give each a short Title Case `**Title:**` (2-5 words, what the user gets; see the conventions at the top of `CHANGELOG.md`) or mark it `<!-- whatsnew: skip -->`, then rerun. It never guesses titles.
   * Review and trim the generated strings: a title of about 40 characters and one plain sentence per item (the script cuts each bullet to its first sentence, at most 120 characters, and marks a hard cut with "…"). Swap the icon in `WhatsNew.kt` if the keyword guess is off (any `Icons.Filled` icon from material-icons-extended). Re-running the script regenerates the entry, so edit after the last run. Then delete the `TODO(whatsnew)` comment.
   * A release that shouldn't pop up (a fix-only patch release, for example): `python3 scripts/whatsnew_from_changelog.py X.Y.Z --silent` lists it in `WhatsNew.silent` instead. Users who skip it still get the earlier versions' headlines on their next update.
   * Step 7's `testDebugUnitTest` fails while the running versionName has no entry (and isn't silent) or the `TODO(whatsnew)` comment is left (`WhatsNewEntriesTest`), and runs the script's own tests (`WhatsNewScriptTest` -> `python3 -m unittest discover -s scripts/tests`).
   * `scripts/build-release.sh` runs `scripts/check-whatsnew.sh X.Y.Z` on the cloned tag before building and refuses a tag without a reviewed entry or silent listing, so do this before tagging.
5. Create `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`: short `•` bullets, plain text, 500 characters max.
6. Update `README.md` if user-visible behavior changed, and `.agent_manifest.json` (`manifest_meta.app_version`, `last_updated`, any affected entries).
7. Run `./gradlew --no-daemon testDebugUnitTest lintDebug :core:test` and fix anything that fails before committing.
8. Make **one** commit, `Release X.Y.Z: <short summary>` (no AI attribution), then an annotated tag on it: `git tag -a vX.Y.Z -m "Hearth Remote X.Y.Z"`. Don't push the tag yet.
9. **Get the commit into `master` through a PR**, so every release goes through the same path as Vectura Garage (whose `master` has a PR-required ruleset):
   * `git push origin <release commit>:refs/heads/release/vX.Y.Z`
   * `gh pr create --base master --head release/vX.Y.Z --title "Release X.Y.Z" --body "<what the commit changes>"`
   * `gh pr merge <number> --merge --delete-branch` (**merge commit only, never squash or rebase**: those rewrite the commit, and the tag must stay on the release commit that `master` contains)
   * `git fetch origin && git merge --ff-only origin/master`, then confirm `git merge-base --is-ancestor <release commit> origin/master`
   * Only then `git push origin vX.Y.Z`, so a tag never exists for a commit that didn't reach `master`.
   * If the PR can't be merged (conflicts, required checks), stop and tell the owner. Don't push the tag.
10. Run `scripts/build-release.sh vX.Y.Z` in the background (a few minutes). It clones the **pushed** tag from GitHub into a temp dir, runs `git clean -dffx`, checks the versionName and the What's new entry (`scripts/check-whatsnew.sh`), builds with `./gradlew --no-daemon assembleRelease` using Android Studio's JBR, signs with `apksigner` (v2+v3, `--alignment-preserved`), and writes `dist/vX.Y.Z/HearthRemote-X.Y.Z.apk`. It checks the keystore password before the build, so a wrong password fails in seconds.
11. Check the printed `Certificate SHA-256`.
    * Once pinned, it must equal `EXPECTED_CERT` in the script (= `AllowedAPKSigningKeys`); the script deletes the APK and fails if it doesn't. Stop if anything differs.
    * **First release:** the script prints `FIRST RELEASE`. After publishing (step 12), pin that value in a follow-up PR (`Pin release signing certificate`): `EXPECTED_CERT` in `scripts/build-release.sh`, the `AllowedAPKSigningKeys` line in this section and in `fdroid/com.fearmikey.hearthremote.yml`, and the recipe's `commit:` (full hash of the release commit). Merge it the same way as step 9.
12. Create the GitHub release: `scripts/changelog-section.sh X.Y.Z > /tmp/hearth-notes.md`, then `gh release create vX.Y.Z dist/vX.Y.Z/HearthRemote-X.Y.Z.apk --title "Hearth Remote X.Y.Z" --notes-file /tmp/hearth-notes.md`. If `gh` is unavailable, ask the owner to upload the APK in the browser, keeping that exact file name.
13. F-Droid follow-up: while no MR exists, none. Once included, none either: the checkupdates bot picks up the tag. While an inclusion MR is open, update its recipe's build entry and `CurrentVersion`/`CurrentVersionCode` on the fork branch, and ask before pushing.

### Signing secrets
The script reads `KEYSTORE`, `KS_PASS`, and optionally `KEY_PASS` and `KEY_ALIAS` from `~/.config/hearthremote-release/release.env` (mode 600), and prompts for anything that's missing. `KEYSTORE` defaults to `~/Documents/Keystores/HearthRemote-Release.jks`. Passwords reach `keytool`/`apksigner` only through environment variables. Agents must **never** read, print or grep that file, and never ask for passwords in chat. If the file doesn't exist, stop and give the owner these commands:
```bash
mkdir -p ~/.config/hearthremote-release && chmod 700 ~/.config/hearthremote-release
read -rsp 'Hearth Remote keystore password: ' p; echo
( umask 077; { printf 'KEYSTORE=%q\n' "$HOME/Documents/Keystores/HearthRemote-Release.jks"; printf 'KS_PASS=%q\n' "$p"; } > ~/.config/hearthremote-release/release.env ); unset p
```
(Add `KEY_PASS=` the same way only if the key password differs from the keystore password.)

### Rules
* Never build release APKs from the working tree or Android Studio. Incremental builds can produce a different `classes.dex`.
* Never move, delete or re-point a pushed tag, and never rewrite pushed history. If a release is broken, fix forward with a new version.
* Never change the signing key, the signing flags (`--alignment-preserved true --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false`) or the asset name `HearthRemote-X.Y.Z.apk`. Renaming the asset requires the recipe changed first.
* Never add path-, time- or machine-dependent build inputs (build timestamps, absolute paths, git hashes in BuildConfig, hostnames). If you change the build setup (AGP/Kotlin major bumps, new Gradle plugins, native code), prove reproducibility before releasing: build the tag from two fresh clones at different paths and compare the unsigned APKs (`cmp`), or run F-Droid's check from `~/fdroid/fdroiddata` with `java` on `PATH`; it must print `None`:
  ```bash
  PATH=~/android-studio/jbr/bin:$PATH ~/fdroid/venv/bin/python -c "import tempfile, fdroidserver.common as c; c.read_config(); print(c.verify_apks('<signed apk>', '<independent app-release-unsigned.apk>', tempfile.mkdtemp()))"
  ```
* Only touch fdroiddata when the recipe itself must change, and ask the owner first.
* If a shell command times out, check whether it actually ran (`git reflog`, `git tag -l`, `pgrep`, `gh release view`) before retrying.
