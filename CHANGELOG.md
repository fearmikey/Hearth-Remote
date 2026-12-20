# Changelog

All notable changes to Hearth Remote are documented here.

## [Unreleased]

### Added
- Apple SRP / HAP pairing core (TLV8, pair-setup, pair-verify).
- Protobuf, binary plist, HAP transport encryption and RTSP codecs for the AirPlay now-playing tunnel, tested against pyatv vectors.
- AirPlay PIN pairing and now playing (title, artist, album, app, playback state, position, artwork, seek) over the AirPlay 2 media-remote tunnel.
- Fake AirPlay receiver with media-remote tunnel (tools/fakeatv) and an opt-in end-to-end test for pairing and now playing.
