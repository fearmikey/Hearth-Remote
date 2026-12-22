# Changelog

All notable changes to Hearth Remote are documented here.

## [Unreleased]

### Added
- Pin up to six favorite apps to the remote screen: long-press an app in the Apps list and choose "Pin to remote". The pinned apps appear as a row of tiles above the touchpad, one tap opens them; long-press a tile to unpin. Pins are kept per Apple TV.
- Optional real app icons in the Apps list and the pinned row (Settings → Apps → Show app icons, off by default). Icons are looked up on Apple's App Store servers (itunes.apple.com), which see your IP address and the apps being looked up; with the setting off the app shows letter tiles and nothing leaves your network. Turning it off deletes the downloaded icons.
- **Icons for Apple TV Apps:** Apple's built-in apps (TV, Music, Photos, Settings, Search, App Store, Arcade, Computers, Movies, TV Shows, Podcasts, Fitness, FaceTime, Sing, Apple Events) now get their own Hearth-designed icons in the Apps list and the pinned row instead of letter tiles. They are part of the app, so they show even with "Show app icons" off and are never looked up online.

### Changed
- On an Apple TV that can't change the volume (volume set to infrared because the TV or sound bar has no HDMI-CEC; only the Siri Remote can send infrared), the volume buttons are now greyed out with a "Why?" explanation of the Apple TV setting to change, instead of silently doing nothing. The phone's volume keys then control the phone.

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
