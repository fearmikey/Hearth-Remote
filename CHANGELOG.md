# Changelog

All notable changes to Hearth Remote are documented here.

## [Unreleased]

### Added
- Quick TV switcher: with more than one TV saved, tap the TV's name at the top of the remote to switch to another one (shows each TV's model and whether it's online; an unpaired TV opens pairing). Back still goes to the home screen.
- **Volume Slider:** when the Apple TV reports a real volume level, the remote shows a slim volume slider with the level in percent under the buttons. Drag it and the app presses Volume −/+ for you until the TV reaches the level you picked; the percentage shows the TV's real level. The app decides up front whether a TV gets the slider, so it never shows up and then disappears: with the "Show what's playing" link paired, the Apple TV says whether its volume is a real level (most AirPlay speakers and TVs) or only steps (TVs controlled over HDMI-CEC, which report a level that never changes). Without that link the slider appears only once the level is seen to follow a Volume −/+ press, and the app remembers it for that TV. TVs that only take steps keep the plain −/+ buttons.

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
