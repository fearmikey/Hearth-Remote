<h1 align="center"><img src="docs/readme/header.svg" width="100%" alt="Hearth Remote"></h1>

<p align="center">
  <a href="https://github.com/fearmikey/Hearth-Remote/releases/latest"><img src="https://img.shields.io/github/v/release/fearmikey/Hearth-Remote?style=flat-square&color=B5541B&labelColor=2A130A&label=release" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-B5541B?style=flat-square&labelColor=2A130A" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/tvOS-15%2B-B5541B?style=flat-square&labelColor=2A130A" alt="tvOS 15+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-B5541B?style=flat-square&labelColor=2A130A" alt="license GPL-3.0-or-later"></a>
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#in-your-hand">In your hand</a> ·
  <a href="#features">Features</a> ·
  <a href="#license">License</a>
</p>

A privacy-friendly Android remote for Apple TV. Finds the Apple TVs on your Wi-Fi, pairs with the
PIN the TV shows, and controls them over your local network only.

Requires an Apple TV with tvOS 15 or later on the same network. Design notes: [docs/DESIGN.md](docs/DESIGN.md).

<table align="center">
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="190" alt="Touchpad"><br><sub>Touchpad</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="190" alt="D-pad"><br><sub>D-pad</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="190" alt="Apps"><br><sub>Apps</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="190" alt="Settings"><br><sub>Settings</sub></td>
  </tr>
</table>

<p align="center"><img src="docs/readme/divider.svg" width="100%" alt=""></p>

## Install
Download the APK from [Releases](https://github.com/fearmikey/Hearth-Remote/releases). F-Droid is planned.

## In your hand

| | |
|:---:|---|
| <kbd>Touchpad</kbd> <kbd>D-pad</kbd> | Swipe around, or press arrows and OK |
| <kbd>Back</kbd> <kbd>Home</kbd> <kbd>Play/Pause</kbd> | The buttons you reach for most |
| <kbd>Vol −</kbd> <kbd>Vol +</kbd> | On screen, or the phone's own volume keys |
| <kbd>Keyboard</kbd> | Type on the phone, and the text appears on the TV |
| <kbd>Apps</kbd> | Search, launch, and pin up to six favorites per TV |
| <kbd>Sleep</kbd> <kbd>Wake</kbd> | Turn the TV off or on from the couch |

<p align="center"><img src="docs/readme/divider.svg" width="100%" alt=""></p>

## Features
- Finds the Apple TVs on your Wi-Fi automatically, or add one by IP address (for TVs on another VLAN)
- Pairs with the PIN shown on the TV; a second, optional pairing shows what's playing
- Touchpad (adjustable speed) or d-pad, Back, Home, Play/Pause, Control Center, volume, sleep and wake
- App launcher with search, and keyboard text entry synced to the TV's text field
- Now playing with artwork, progress and a scrubber (needs AirPlay turned on on the TV: Settings → AirPlay and HomeKit)
- Phone volume keys control the TV while the remote is open (optional), haptic feedback, keep screen on
- Remote in the notification and on the lock screen while something is playing (needs "Show what's playing")
- Quick Settings tile, home-screen widget with Play/Pause and volume, and app-icon shortcuts to each TV
- Pin up to six favorite apps per TV to the remote screen; Apple's own apps have built-in icons
- Quick TV switcher in the remote's title bar, and a volume slider for TVs that report a real volume level
- Full-screen setup guide on first launch, and a short "What's new" popup after updates
- Light, dark and pure black themes, Material You colors on Android 12+
- Local network only: no account, no cloud, no tracking; pairing keys stay on the phone and are excluded from backups. The one exception is opt-in: if you turn on Settings → Apps → Show app icons, the app looks up icons for your TV's apps on Apple's App Store servers (itunes.apple.com), which see your IP address and the app ids being looked up

Not affiliated with or endorsed by Apple. Apple TV is a trademark of Apple Inc.

<p align="center"><img src="docs/readme/divider.svg" width="100%" alt=""></p>

## License
GPL-3.0-or-later. Protocol behavior is modeled on the documentation and tests of
[pyatv](https://github.com/postlund/pyatv) (MIT).
