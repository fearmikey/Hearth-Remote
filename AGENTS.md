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
* **LAN only:** The app never contacts Apple or any other internet service. All traffic goes to Apple TVs on the local network: mDNS discovery (`_companion-link._tcp`, `_airplay._tcp`), the Companion link (TCP, usually 49153) and AirPlay 2 (TCP 7000 plus the media-remote data channel the TV opens). Pairing credentials are stored only on the phone and excluded from backup.
* **App name:** The display name is "Hearth Remote" (with a space): `app_name`, UI text, fastlane `title.txt`, README, release titles. GitHub repo is `fearmikey/Hearth-Remote`. Other identifiers that can't contain spaces stay `HearthRemote`: `rootProject.name`, APK file names (`HearthRemote-X.Y.Z.apk`), `APP_NAME` in `scripts/build-release.sh`, class/theme names. Package `com.fearmikey.hearthremote`.
* **Branding:** Original UI, icon and wording. Don't copy Apple's artwork, icons, remote layout graphics or text; "Apple TV" only to describe compatibility. Not affiliated with Apple.
* **Architecture:** Two Gradle modules.
  * `:core` (pure Kotlin/JVM 17, no Android imports): `crypto/` (SRP-6a, HKDF, ChaCha20-Poly1305, Ed25519/X25519 via BouncyCastle lightweight API), `hap/` (TLV8, transport-independent HAP pair-setup/pair-verify, `HapCredentials`), `companion/` (OPACK, Companion frames, `RemoteControl` implementation), `airplay/` + `mrp/` (AirPlay 2 pairing + RTSP session, media-remote tunnel, hand-written protobuf codec, `NowPlayingSource`), `discovery/` (TXT parsing, record merge), `api/Api.kt` (the public types and the `HearthCore` factories the app calls). Everything protocol-level is unit tested on the JVM; opt-in end-to-end tests run against pyatv's fake Apple TV.
  * `:app` (Compose, Material 3): NsdManager discovery -> `HearthCore.mergeRecords` -> device list; pairing wizard; remote screen. AndroidViewModels hold sessions from `HearthCore`.
* **API stability:** `core/api/Api.kt` is the contract between the protocol code and the UI; change it only additively and update the app's debug simulator in the same change.
* **Dependency wiring:** Manual. `HearthRemoteApp` creates one `AppContainer`; reach it with `context.appContainer`.
* **Strings:** all UI text goes in string resources, never inline: `strings_common.xml` (shared action labels), `strings_app.xml` (screens, settings, setup), `strings.xml` (app name, channel names). Use `stringResource` in composables, `getApplication<Application>().getString` in ViewModels. Positional format args (`%1$s`), plurals for counts.
* **Reproducible builds:** keep the `ArtProfile` task disabling and `dependenciesInfo` block in `app/build.gradle.kts`, keep the release build type without a `signingConfig`, and never add path-, time- or machine-dependent build inputs.
* **US English** in all text, code comments and docs.

## RELEASE WORKFLOW

When the owner asks for a new release / release build ("do a release", "cut 1.0.1", "new release build"), the agent runs **all** of these steps itself. That request is the approval to commit, tag, push `master` + the tag to GitHub, build, and publish the GitHub release. It is **not** approval to push to the fdroiddata fork (step 8 asks first).

The app ships on F-Droid with **reproducible builds**: F-Droid builds the tag from source and publishes it with the owner's signature only if its unsigned APK is byte-identical to the signed APK on the GitHub release (`Binaries:`/`binary:` URL + `AllowedAPKSigningKeys` in the recipe). Every release therefore needs the signed APKs from `scripts/build-release.sh` on GitHub.

1. **Version**: never add to an already released `CHANGELOG.md` section; every new change set is a new version. Bump the patch version unless told otherwise.
   Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
2. **Changelogs**: add `## [X.Y.Z] - YYYY-MM-DD` to `CHANGELOG.md` (Added / Improved / Fixed), and `fastlane/metadata/android/en-US/changelogs/<code>.txt` (short `•` bullets, plain text, under 500 characters). `<code>` is the recipe's `CurrentVersionCode`, i.e. the `versionCode`.
3. **README.md**: update features if user-visible behavior changed.
4. **Manifest**: update `.agent_manifest.json` (`manifest_meta.app_version`, `last_updated`, and any affected entries).
5. **Commit and tag**: one commit `Release X.Y.Z: <summary>` (no AI attribution), then an annotated tag `git tag -a vX.Y.Z -m "Hearth Remote X.Y.Z"`. Push `master` and the tag (`git push origin master vX.Y.Z`). If the tag has been pushed, never move or re-create it: fix forward with a new version.
6. **Build the signed APKs**: `scripts/build-release.sh vX.Y.Z` (several minutes, run it in the background). It reads the keystore and passwords from `~/.config/hearthremote-release/release.env`. **Never read, print, cat or grep that file, and never ask for the password in chat.** If the file is missing, stop and ask the owner to create it (format at the top of the script). The script ends by printing the certificate SHA-256: record it in the manifest and the F-Droid recipe on the first release; on later releases it must equal that value. If it differs, stop and tell the owner.
   Output: `dist/vX.Y.Z/HearthRemote-X.Y.Z.apk`.
   Never build release APKs from the working tree or Android Studio: only a fresh clean build of the tag reproduces, and the script's signing flags (v2+v3 only, `--alignment-preserved`) are required for F-Droid's signature copy.
7. **GitHub release**: `gh release create vX.Y.Z dist/vX.Y.Z/*.apk --title "Hearth Remote X.Y.Z" --notes "<the CHANGELOG section>"`. If `gh` is missing or not authenticated, tell the owner to create the release for the tag in the browser and upload the APKs. The asset names must stay exactly as built: the recipe downloads `https://github.com/fearmikey/Hearth-Remote/releases/download/v%v/HearthRemote-%v.apk`.
8. **F-Droid**: inclusion MR: none yet. Before an MR exists and after it is merged there is nothing to do here (once merged, F-Droid's checkupdates picks up the new tag and verifies against the GitHub APKs). While the MR is open, update `metadata/com.fearmikey.hearthremote.yml` on the `com.fearmikey.hearthremote` branch (worktree `~/fdroid/fdroiddata-hearthremote`): every build entry's `versionName`/`versionCode`/`commit` (full hash of the release commit) and `CurrentVersion`/`CurrentVersionCode`. Ask before pushing to the fork, and only push after the GitHub release has its APKs (the MR pipeline downloads them).
