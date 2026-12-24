# Fake AirPlay 2 receiver with MRP tunnel

`fake_airplay_mrp.py` is a test peer for Hearth Remote's now-playing code (`core/airplay`, `core/mrp`).
It plays the Apple TV side of what pyatv's AirPlay remote-control tunnel does as a client:

1. HAP PIN pairing over HTTP on the AirPlay port: `POST /pair-pin-start`, `/pair-setup` (M1-M6, PIN 2271
   by default), using pyatv's `BaseAirPlayServerAuth`. It remembers each client's Ed25519 key from M5.
2. `POST /pair-verify` (M1-M4). Unlike pyatv's fake it checks the client's M3 signature against the
   remembered key and answers with a TLV error for unknown clients. Afterwards the connection is HAP
   encrypted (Control-Salt keys).
3. Encrypted RTSP: `SETUP` (event channel, replies `eventPort`), `RECORD`, `SETUP` with a type-130 stream
   (replies `dataPort`), `POST /feedback`, `TEARDOWN`. Channel ports come from 18960-18999.
4. Event channel (Events-Salt keys, roles as in pyatv's `ap2_session.py`): sends one
   `POST /command` `updateInfo` request and logs the client's reply.
5. Data channel (`DataStream-Salt<seed>` keys): `sync`/`comm` frames with a binary plist
   `{"params": {"data": ...}}` of varint-prefixed MRP protobufs, `rply` for every `sync`. Handles
   DEVICE_INFO, SET_CONNECTION_STATE, CLIENT_UPDATES_CONFIG (answers with SET_STATE + SET_NOW_PLAYING_CLIENT),
   GET_KEYBOARD_SESSION, GENERIC, PLAYBACK_QUEUE_REQUEST (solid-color PNG artwork of the requested width)
   and SEND_COMMAND SeekToPlaybackPosition, NextTrack and PreviousTrack (an item switch, see `skip` below).

Every request, frame and MRP message is printed to stdout.

It is a fake: it accepts what pyatv's client sends and what the Kotlin client sends. A real Apple TV can
behave differently (extra messages, other timing, stricter checks).

## Run

Use pyatv's venv (it imports pyatv's server helpers and protobuf classes):

```sh
cd /opt/data/tools/pyatv-test/pyatv
env -u PYTHONPATH ../venv/bin/python /path/to/HearthRemote/tools/fakeatv/fake_airplay_mrp.py --port 18950
```

Options: `--host`, `--port` (18950), `--control-port` (port + 1), `--channel-ports 18960-18999`,
`--pin 2271`, `--title`, `--artist`, `--album`, `--app-bundle`, `--app-name`, `--duration`, `--position`,
`--state playing|paused|stopped|loading`, `--artwork red|green|blue|yellow|none`,
`--next-titles "A,B"` (titles a skip moves to, cycling; default `Next Item N`), `--skip-stopped 3` and
`--skip-loading 1` (seconds of each skip phase), `--volume-capabilities off|none|relative|absolute|both` (default `off`: not sent; otherwise a
VolumeControlAvailability and a VolumeControlCapabilitiesDidChange message for the TV's own output device
follow CLIENT_UPDATES_CONFIG, as pyatv's fake MRP device sends them; `relative` is what an HDMI-CEC
setup is expected to announce), `--debug` (pyatv debug logging with decoded protobufs). Stop it with
Ctrl-C or `kill <pid>`.

## Control port

JSON lines on `127.0.0.1:<control-port>`; every reply is one JSON line with the current state, the last
received messages, seeks, artwork requests, feedback count, event replies and paired client ids.

```sh
echo '{"cmd":"state"}' | nc -q1 127.0.0.1 18951
echo '{"cmd":"set","title":"Second Song","state":"paused","artwork":"blue"}' | nc -q1 127.0.0.1 18951
echo '{"cmd":"update_item","title":"Merged Title"}' | nc -q1 127.0.0.1 18951   # UPDATE_CONTENT_ITEM
echo '{"cmd":"skip"}' | nc -q1 127.0.0.1 18951   # item switch, as after Next (optional title, stopped_s, loading_s)
echo '{"cmd":"skip_config","stopped_s":40}' | nc -q1 127.0.0.1 18951   # phase lengths for later skips
echo '{"cmd":"drop"}' | nc -q1 127.0.0.1 18951   # abort all client connections
echo '{"cmd":"exit"}' | nc -q1 127.0.0.1 18951   # simulate the receiver going away
```

`set` accepts `title`, `artist`, `album`, `bundle`, `app_name`, `duration`, `rate`, `state`, `position`,
`artwork` (a color or null) and `new_item: true` (new content item id); it pushes a fresh SET_STATE (and
SET_NOW_PLAYING_CLIENT when the app changes).

`skip` simulates the TV switching to the next item the way it does between two episodes: stopped with no
title (and no artwork) for `--skip-stopped` seconds, then loading for `--skip-loading` seconds, then playing
the next title (from the request's `title`, else `--next-titles`, else `Next Item N`) as a new content item.
MRP NextTrack / PreviousTrack commands start the same sequence. Hearth Remote sends Next / Previous over the
Companion link, so for app tests run a Companion fake that forwards its `_mcc` Next / Previous to this
control port. The reply's `skips` lists the titles skipped to.

## Kotlin end-to-end test

With a freshly started fake (default state):

```sh
HEARTH_FAKE_AIRPLAY=127.0.0.1:18950 ./gradlew :core:test --rerun --tests '*NowPlayingE2ETest*'
```

The test pairs (wrong PIN first, then 2271), checks that unknown credentials are refused, connects, checks
now playing, artwork, seek, a state change, an item update, feedback and event replies, then sends `exit`
and expects `ConnectionState.Disconnected(error)`. The fake is gone afterwards; restart it for another run.

## Cross-check with pyatv's own client

```sh
env -u PYTHONPATH ../venv/bin/python /path/to/HearthRemote/tools/fakeatv/pyatv_client_check.py 127.0.0.1 18950 2271
```

pyatv pairs, connects through the tunnel and prints now playing, artwork and the position after a seek.
That shows the fake speaks what pyatv's client speaks. (pyatv logs "failed to process data frame" for each
empty `rply` frame; that is pyatv's normal behavior.)

## Golden vectors

`golden_vectors.py` prints the vectors in `core/src/test/resources/golden/nowplaying_vectors.txt` using
pyatv's protobuf classes, plistlib, HAPSession, DataStreamChannel, opack and HTTP formatting:

```sh
env -u PYTHONPATH ../venv/bin/python /path/to/HearthRemote/tools/fakeatv/golden_vectors.py > /path/to/HearthRemote/core/src/test/resources/golden/nowplaying_vectors.txt
```
