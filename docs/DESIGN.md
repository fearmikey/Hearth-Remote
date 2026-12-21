# Hearth Remote: design

Status: phase 1 being built (owner asked for discovery, PIN pairing, full remote and now playing).

## Goal
Find the Apple TVs on the Wi-Fi network and control them from an Android phone: d-pad and touchpad,
Back/Home/Play-Pause, volume, sleep/wake, app launcher, keyboard text entry, and a now-playing card
with artwork and a scrubber. LAN only (except the opt-in App Store icon lookup), no Apple account, F-Droid friendly.

## Protocols (what tvOS 15+ speaks)
| Feature | Protocol | Port | Pairing |
|---|---|---|---|
| Discovery | mDNS `_companion-link._tcp`, `_airplay._tcp` | 5353 | none |
| Buttons, touch, power, apps, keyboard, media commands | Companion link: 4-byte frame header, OPACK payloads, ChaCha20-Poly1305 after pair-verify | TXT/SRV, usually 49153 | HAP pair-setup with PIN (frames PS_Start/PS_Next), credentials reused via pair-verify |
| Now playing, artwork, seek | AirPlay 2 RTSP session with a media-remote (MRP) data channel; protobuf messages | usually 7000 + data port | Separate HAP pairing over HTTP `/pair-setup` (second PIN) |

The behavior is modeled on pyatv (MIT), which documents these protocols; no code is copied from
Apple. pyatv's fake Apple TV (`tests/fake_device`) is the test peer.

## Decisions
1. Two pairings: Companion first (needed for every remote feature), AirPlay second and skippable
   ("Show what's playing"). Both credential sets are stored per device in private app storage,
   excluded from backup.
2. Crypto from BouncyCastle's lightweight API (MIT), no JCE provider registration: Ed25519/X25519 and
   ChaCha20-Poly1305 aren't all available in the platform on minSdk 26.
3. Protobuf is hand-encoded/decoded for the few MRP messages needed: no protoc binary in the build
   (F-Droid scanner) and no protobuf runtime.
4. Manual add by IP for networks where mDNS doesn't cross VLANs.
5. minSdk 26, targetSdk 37, Compose + Material 3, same look and settings model as Handy Printer
   (theme mode, dynamic color on by default with the ember palette as fallback, pure black).

## Phases
1. core crypto/HAP (done), Companion client, AirPlay/MRP now playing, app UI with discovery,
   pairing wizard, remote screen, apps, keyboard, settings.
2. Later ideas: home-screen widget, quick settings tile, notification remote, volume keys mapped to
   the TV, multiple-TV quick switch, Siri/voice (needs audio streaming, out of scope for now).
