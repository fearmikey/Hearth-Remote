# Changelog

All notable changes to Hearth Remote are documented here.

## [Unreleased]

### Added
- **Remote in the Notification:** when you leave the app while something is playing on the TV, the notification and lock screen show what's playing (title, artist, artwork) with Play/Pause, Previous, Next and Disconnect, and the phone's volume keys keep changing the TV's volume. It never shows while the app is open, and not when the TV is asleep or nothing is playing. It goes away as soon as playback stops or the TV sleeps, or after 10 minutes paused, and comes back the next time you leave the app while something plays. Needs "Show what's playing" for that TV. Turn it off in Settings → Remote in notification (needs notification permission on Android 13+).

### Changed
- First launch now opens a full-screen setup guide instead of a popup: a welcome page, local network access (Android 17+) and notifications for the remote in the notification (Android 13+), each with Allow or Not now, then tips for finding and pairing your TV. Reopen it any time from the home menu → Setup guide; it starts at whatever still needs your OK. If you already went through the old guide, nothing changes.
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
