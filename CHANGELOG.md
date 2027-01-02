# Changelog

All notable changes to Hearth Remote are documented here.

Conventions: every bullet under Added and Changed starts with a short bold title, `- **Title In Title Case:** what changed, in user words.` The first sentence should stand on its own: `scripts/whatsnew_from_changelog.py` turns the titles and first sentences into the in-app "What's new" popup at release time (at most 6, Added first). Add `<!-- whatsnew: skip -->` to a bullet to keep it out of the popup, or `<!-- whatsnew: headline -->` to always include it (also from Fixed). Fixed bullets may stay plain.

## [Unreleased]

## [0.2.3] - 2027-01-01

### Changed
- **Touchpad Swipe Settings Renamed:** Settings → Touchpad swipes now offers "By distance" (was Touch) and "One step" (was Arrows). <!-- whatsnew: skip -->

### Fixed
- **Reliable Touchpad:** Swipes no longer move the TV at random or in the opposite direction. The touchpad now sends arrow presses: the farther you swipe, the more steps the TV moves. <!-- whatsnew: headline -->
- The "What's new" popup no longer appears right after setup on a new install.

## [0.2.2] - 2027-01-01

### Changed
- **Pair Button:** "Pair new Apple TV" on the home screen opens its own screen that looks for TVs. The home screen now lists only your saved TVs, without the scanning bar; Add by address moved to the new screen.

### Fixed
- TVs that are on no longer show as Offline when Wi-Fi discovery misses them. The app now asks each saved TV directly and shows "Checking…" until it knows.
- "Can't reach the Apple TV" after the TV changed its port or address: the app now remembers the new one, and looks it up again when a connection fails.
- **Steadier Touchpad:** The same swipe now always moves the TV by about the same amount, however fast you make it. Long swipes no longer jump the wrong way halfway through, and a fast swipe no longer sends the TV flying. The movement stays on one line even when your thumb swipes in an arc, and turns when you clearly change direction. For bigger moves, swipe farther or raise Touchpad speed in Settings. <!-- whatsnew: headline -->

## [0.2.1] - 2026-12-29

### Fixed
- **Skipping Keeps the Notification:** Tapping Next or Previous on the notification or lock-screen player no longer makes the player disappear. The Apple TV reports nothing playing for a moment while it switches to the next episode; the player now waits, shows "Loading…" and picks up the new title. It still goes away right away when the TV goes to sleep, and about 15 seconds after playback really stops.

## [0.2.0] - 2026-12-23

### Added
- **Remote in the Notification:** Leave the app while something plays and the notification and lock screen show it with playback controls. They show the title, artist and artwork with Play/Pause, Previous, Next and Disconnect, and the phone's volume keys keep changing the TV's volume. It never shows while the app is open, and not when the TV is asleep or nothing is playing. It goes away as soon as playback stops or the TV sleeps, or after 10 minutes paused, and comes back the next time you leave the app while something plays. Needs "Show what's playing" for that TV. Turn it off in Settings → Remote in notification (needs notification permission on Android 13+).
- **Home Screen Widget:** The TV you used last with Play/Pause and volume buttons that work without opening the app; tap the name to open the remote. Follows your wallpaper colors on Android 12+.
- **Quick Settings Tile:** A "Hearth Remote" tile shows the TV you used last and opens its remote.
- **Favorite Apps:** Pin up to six apps to the remote screen: long-press an app in the Apps list and choose "Pin to remote". One tap opens them; long-press a tile to unpin. Pins are kept per Apple TV.
- **Quick TV Switcher:** With more than one TV saved, tap the TV's name at the top of the remote to switch to another one (shows each TV's model and whether it's online; an unpaired TV opens pairing). Back still goes to the home screen.
- **Icons for Apple TV Apps:** Apple's built-in apps now have their own Hearth-designed icons instead of letter tiles. That covers TV, Music, Photos, Settings, Search, App Store, Arcade, Computers, Movies, TV Shows, Podcasts, Fitness, FaceTime, Sing and Apple Events, in the Apps list and the pinned row. They are part of the app, so they show even with "Show app icons" off and are never looked up online.
- **Shortcuts to Your TVs:** Long-press the app icon to jump straight to the remote of any of your paired TVs (up to 4). <!-- whatsnew: skip -->
- **Volume Slider:** When the Apple TV reports a real volume level, the remote shows a slim volume slider with the level in percent under the buttons. Drag it and the app presses Volume −/+ for you until the TV reaches the level you picked; the percentage shows the TV's real level. The app decides up front whether a TV gets the slider, so it never shows up and then disappears: with the "Show what's playing" link paired, the Apple TV says whether its volume is a real level (most AirPlay speakers and TVs) or only steps (TVs controlled over HDMI-CEC, which report a level that never changes). Without that link the slider appears only once the level is seen to follow a Volume −/+ press, and the app remembers it for that TV. TVs that only take steps keep the plain −/+ buttons. <!-- whatsnew: skip -->
- **App Icons (Optional):** Real app icons in the Apps list and the pinned row (Settings › Apps › Show app icons, off by default). Icons are looked up on Apple's App Store servers, which see your IP address and the apps being looked up; with the setting off the app shows letter tiles and nothing leaves your network. <!-- whatsnew: skip -->
- **What's New Popup:** The first time you open the app after an update, a short "What's new" popup lists the highlights of the new version (once, over the home screen; never on a fresh install). Settings › About › What's new shows it again. <!-- whatsnew: skip -->

### Changed
- **Full-Screen Setup Guide:** First launch now opens a full-screen setup guide instead of a popup: a welcome page, local network access (Android 17+) and notifications (Android 13+), each with Allow or Not now, then tips for finding and pairing your TV. Reopen it any time from the home menu › Setup guide. If you already went through the old guide, nothing changes. <!-- whatsnew: skip -->
- **Clearer Volume Buttons:** On an Apple TV that can't change the volume (volume set to infrared because the TV or sound bar has no HDMI-CEC; only the Siri Remote can send infrared), the volume buttons are now greyed out with a "Why?" explanation of the Apple TV setting to change, instead of silently doing nothing. The phone's volume keys then control the phone. <!-- whatsnew: skip -->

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
