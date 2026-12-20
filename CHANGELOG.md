# Changelog

All notable changes to Hearth Remote are documented here.

## [Unreleased]

### Added
- Apple SRP / HAP pairing core (TLV8, pair-setup, pair-verify).
- Companion link codecs: OPACK, frame encryption, RTI keyboard archives, message builders.
- Companion pairing and remote control: buttons, touch, media commands, power, apps, keyboard.
- Discovery record merging: one device per Apple TV from Companion and AirPlay announcements.
- Protobuf, binary plist, HAP transport encryption and RTSP codecs for the AirPlay now-playing tunnel, tested against pyatv vectors.
- AirPlay PIN pairing and now playing (title, artist, album, app, playback state, position, artwork, seek) over the AirPlay 2 media-remote tunnel.
- Fake AirPlay receiver with media-remote tunnel (tools/fakeatv) and an opt-in end-to-end test for pairing and now playing.
- Android app: finds Apple TVs on the local network (mDNS) or by address, with a first-run setup guide for the local network permission.
- Two-step PIN pairing: remote control first, then the optional "Show what's playing" pairing (skippable).
- Remote screen: touchpad (touch or arrow swipes) and d-pad, Back, Home (hold for Control Center), Controls (opens Control Center directly), Play/Pause, Control Center, volume, sleep/wake, app launcher with search, and keyboard text entry that opens when the TV asks for text.
- Now playing card with artwork, progress and a scrubber.
- Settings: theme (system/light/dark), dynamic color (on by default), pure black, haptics, phone volume keys control the TV, keep screen on, swipe mode, touchpad speed, rename or forget paired TVs.
- Touchpad sends relative, speed-scaled motion (default Medium) with the real touch timestamps, throttled to 60 events per second, jitter filtered, and keeps scrubbing past the pad edge (pausing before each lift so the TV never sees a flick).
- The remote disconnects cleanly 15 s after the phone locks or the app goes to the background, and reconnects (remote and now playing) when it comes back; a dropped connection is retried once automatically.
- Settings sits in the top-right corner of the home and remote screens.
