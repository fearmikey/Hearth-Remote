# Changelog

All notable changes to Hearth Remote are documented here.

Conventions: every bullet under Added and Changed starts with a short bold title, `- **Title In Title Case:** what changed, in user words.` The first sentence should stand on its own: `scripts/whatsnew_from_changelog.py` turns the titles and first sentences into the in-app "What's new" popup at release time (at most 6, Added first). Add `<!-- whatsnew: skip -->` to a bullet to keep it out of the popup, or `<!-- whatsnew: headline -->` to always include it (also from Fixed). Fixed bullets may stay plain.

## [Unreleased]

### Added
- **What's New Popup:** The first time you open the app after an update, a short "What's new" popup lists the highlights of the new version (once, over the home screen; never on a fresh install). Settings › About › What's new shows it again.

### Changed
- **Clearer Volume Buttons:** On an Apple TV that can't change the volume (volume set to infrared because the TV or sound bar has no HDMI-CEC; only the Siri Remote can send infrared), the volume buttons are now greyed out with a "Why?" explanation of the Apple TV setting to change, instead of silently doing nothing. The phone's volume keys then control the phone.

## [0.1.0] - 2026-12-20

First release.

### Added
- Finds the Apple TVs on your Wi-Fi automatically, or add one by IP address (for TVs on another VLAN).
- PIN pairing straight from the app; selecting a sleeping TV wakes it to show the PIN.
- Remote: touchpad with adjustable speed (or arrow swipes) and a d-pad, Back, Home, Play/Pause, Control Center, volume, sleep and wake.
- Phone volume keys control the TV's volume while the remote is open.
- App launcher with search, and keyboard text entry that opens when the TV asks for text.
- Optional "Show what's playing": title, artist, artwork, progress and a scrubber (needs AirPlay turned on on the TV).
- Reconnects automatically when you unlock the phone or come back to the app.
- Settings: system, light or dark theme, dynamic color (on by default), pure black, haptics, keep screen on, rename or forget paired TVs.
- Local network only: no account, no cloud, no tracking.
