"""Print golden test vectors for :core's AirPlay/MRP unit tests.

Run in the pyatv venv (see README.md). Every value comes from pyatv's own classes
(protobuf, plistlib, HAPSession, DataStreamChannel, opack) so the Kotlin codecs are
checked against the reference implementation, not against themselves.
"""

import plistlib

from pyatv.auth.hap_session import HAPSession
from pyatv.auth.hap_srp import hkdf_expand
from pyatv.protocols.airplay.channels import BaseDataStreamChannel, DataStreamMessage
from pyatv.protocols.mrp import messages, protobuf
from pyatv.protocols.mrp.protobuf import CommandInfo_pb2 as cmd
from pyatv.settings import InfoSettings
from pyatv.support import opack
from pyatv.support.http import _format_message, format_response, HttpResponse

COCOA = 978307200.0


def out(name, value):
    if isinstance(value, (bytes, bytearray)):
        value = value.hex()
    print(f"{name}={value}")


def fixed(msg, uid="UID-1", identifier=None):
    msg.uniqueIdentifier = uid
    if identifier:
        msg.identifier = identifier
    return msg


# --- MRP messages we send (Kotlin must produce identical bytes) ---
info = InfoSettings()
info.name = "Hearth Remote"
info.os_build = "18G82"
m = fixed(messages.device_information(info, "CLIENT-ID"), identifier="REQ-1")
out("pb_device_info", m.SerializeToString())
out("pb_set_connection_state", fixed(messages.set_connection_state()).SerializeToString())
out(
    "pb_client_updates_config",
    fixed(messages.client_updates_config(), identifier="REQ-2").SerializeToString(),
)
out(
    "pb_playback_queue_request",
    fixed(messages.playback_queue_request(0, 600, -1), identifier="REQ-3").SerializeToString(),
)
out("pb_seek", fixed(messages.seek_to_position(42.5), identifier="REQ-4").SerializeToString())

# --- MRP messages we receive (Kotlin must decode them) ---
ss = fixed(messages.create(protobuf.SET_STATE_MESSAGE))
inner = protobuf.extract_inner(ss)
inner.playbackState = protobuf.PlaybackState.Playing
inner.displayName = "Fake Player"
c = inner.supportedCommands.supportedCommands.add()  # unknown to Kotlin: must be skipped
c.command = cmd.Play
c.enabled = True
inner.nowPlayingInfo.title = "ignored-npi"  # field 1, unknown to Kotlin
q = inner.playbackQueue
q.location = 0
item = q.contentItems.add()
item.identifier = "item-1"
md = item.metadata
md.title = "Song Ünïcode"
md.trackArtistName = "Artist"
md.albumName = "Album"
md.genre = "Rock"  # unknown to Kotlin
md.duration = 245.5
md.elapsedTime = 12.25
md.playbackRate = 1.0
md.elapsedTimeTimestamp = 1797000000.0 - COCOA
md.artworkAvailable = True
md.artworkMIMEType = "image/png"
md.artworkIdentifier = "art-1"
md.contentIdentifier = "content-1"
md.mediaType = protobuf.ContentItemMetadata.Audio
inner.playerPath.client.processIdentifier = 123
inner.playerPath.client.bundleIdentifier = "com.example.music"
inner.playerPath.client.displayName = "Music"
inner.playerPath.player.identifier = "MediaRemote-DefaultPlayer"
inner.playerPath.player.displayName = "Default Player"
out("pb_set_state", ss.SerializeToString())

upd = fixed(messages.create(protobuf.UPDATE_CONTENT_ITEM_MESSAGE))
ui = protobuf.extract_inner(upd)
it = ui.contentItems.add()
it.identifier = "item-1"
it.metadata.elapsedTime = 99.0
it.metadata.playbackRate = 0.0
it.metadata.artworkIdentifier = "art-2"
ui.playerPath.client.bundleIdentifier = "com.example.music"
ui.playerPath.player.identifier = "MediaRemote-DefaultPlayer"
out("pb_update_content_item", upd.SerializeToString())

npc = fixed(messages.create(protobuf.SET_NOW_PLAYING_CLIENT_MESSAGE))
protobuf.extract_inner(npc).client.bundleIdentifier = "com.example.music"
protobuf.extract_inner(npc).client.displayName = "Music"
out("pb_set_now_playing_client", npc.SerializeToString())

npp = fixed(messages.create(protobuf.SET_NOW_PLAYING_PLAYER_MESSAGE))
protobuf.extract_inner(npp).playerPath.client.bundleIdentifier = "com.example.music"
protobuf.extract_inner(npp).playerPath.player.identifier = "player-2"
protobuf.extract_inner(npp).playerPath.player.displayName = "Second"
out("pb_set_now_playing_player", npp.SerializeToString())

art = fixed(messages.create(protobuf.SET_STATE_MESSAGE, identifier="REQ-3"))
aq = protobuf.extract_inner(art).playbackQueue
aq.location = 0
ai = aq.contentItems.add()
ai.artworkData = bytes(range(256)) * 2
ai.artworkDataWidth = 600
ai.artworkDataHeight = 600
out("pb_artwork_response", art.SerializeToString())

res = messages.command_result("REQ-4")
res.uniqueIdentifier = "UID-1"
out("pb_command_result", res.SerializeToString())

# Negative int32 and a group-free unknown fixed32/fixed64 field
neg = protobuf.PlaybackQueueRequestMessage()
neg.location = -5
neg.artworkWidth = -1.0
out("pb_negative_location", neg.SerializeToString())

# Volume capabilities, as pyatv's fake MRP device sends them (tests/fake_device/mrp.py volume_control)
va = fixed(messages.create(protobuf.VOLUME_CONTROL_AVAILABILITY_MESSAGE))
protobuf.extract_inner(va).volumeControlAvailable = True
protobuf.extract_inner(va).volumeCapabilities = protobuf.VolumeCapabilities.Relative
out("pb_volume_availability_relative", va.SerializeToString())
vc = fixed(messages.create(protobuf.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE_MESSAGE))
vci = protobuf.extract_inner(vc)
vci.capabilities.volumeControlAvailable = True
vci.capabilities.volumeCapabilities = protobuf.VolumeCapabilities.Absolute
vci.outputDeviceUID = "OUT-1"
out("pb_volume_capabilities_changed_absolute", vc.SerializeToString())
vn = fixed(messages.create(protobuf.VOLUME_CONTROL_AVAILABILITY_MESSAGE))
protobuf.extract_inner(vn).volumeControlAvailable = False
out("pb_volume_availability_unavailable", vn.SerializeToString())
di = fixed(messages.create(protobuf.DEVICE_INFO_MESSAGE, identifier="REQ-1"))
protobuf.extract_inner(di).uniqueIdentifier = "TV-ID"
protobuf.extract_inner(di).name = "Living Room"
protobuf.extract_inner(di).deviceUID = "DEV-UID"
protobuf.extract_inner(di).clusterID = "CLUSTER-1"
out("pb_device_info_reply_cluster", di.SerializeToString())

# --- binary plists ---
event_setup = {
    "isRemoteControlOnly": True,
    "osName": "iPhone OS",
    "sourceVersion": "550.10",
    "timingProtocol": "None",
    "model": "iPhone10,6",
    "deviceID": "FF:70:79:61:74:76",
    "osVersion": "14.7.1",
    "osBuildVersion": "18G82",
    "macAddress": "02:70:79:61:74:76",
    "sessionUUID": "8C5A2D3E-1111-2222-3333-444455556666",
    "name": "Hearth Remote",
}
out("bplist_event_setup", plistlib.dumps(event_setup, fmt=plistlib.FMT_BINARY))
stream_setup = {
    "streams": [
        {
            "controlType": 2,
            "channelID": "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE",
            "seed": 1234567890123456789,
            "clientUUID": "11111111-2222-3333-4444-555555555555",
            "type": 130,
            "wantsDedicatedSocket": True,
            "clientTypeUUID": "1910A70F-DBC0-4242-AF95-115DB30604E1",
        }
    ]
}
out("bplist_stream_setup", plistlib.dumps(stream_setup, fmt=plistlib.FMT_BINARY))
mixed = {
    "data": b"\x00\x01\x02" * 10,
    "real": 3.25,
    "neg": -42,
    "small": 7,
    "u16": 40000,
    "u32": 3000000000,
    "big": 2**63 + 5,
    "false": False,
    "list": [1, "two", 3.0, [True]],
    "unicode": "Wohnzimmer \u00e4\u00f6\u00fc \u2603",
    "long": "x" * 300,
    "dup": "two",
}
out("bplist_mixed", plistlib.dumps(mixed, fmt=plistlib.FMT_BINARY))
out("bplist_event_response", plistlib.dumps({"eventPort": 51234, "timingPort": 0}, fmt=plistlib.FMT_BINARY))
out(
    "bplist_stream_response",
    plistlib.dumps({"streams": [{"dataPort": 51235, "streamID": 1, "type": 130}]}, fmt=plistlib.FMT_BINARY),
)

# --- HAP framing (HAPSession, 1024-byte frames, LE16 length as AAD) ---
k1, k2 = bytes([1]) * 32, bytes([2]) * 32
plain = bytes(i % 251 for i in range(2100))
s = HAPSession()
s.enable(k1, k2)
out("hap_plain_len", len(plain))
out("hap_frames", s.encrypt(plain) + s.encrypt(b"second"))

# --- channel keys (strings from ap2_session.py / auth/__init__.py) ---
shared = bytes(range(32))
out("key_control_write", hkdf_expand("Control-Salt", "Control-Write-Encryption-Key", shared))
out("key_control_read", hkdf_expand("Control-Salt", "Control-Read-Encryption-Key", shared))
out("key_events_write", hkdf_expand("Events-Salt", "Events-Write-Encryption-Key", shared))
out("key_events_read", hkdf_expand("Events-Salt", "Events-Read-Encryption-Key", shared))
seed = 1234567890123456789
out("key_ds_output", hkdf_expand("DataStream-Salt" + str(seed), "DataStream-Output-Encryption-Key", shared))
out("key_ds_input", hkdf_expand("DataStream-Salt" + str(seed), "DataStream-Input-Encryption-Key", shared))

# --- data stream framing ---
pbm = fixed(messages.set_connection_state())
frame = BaseDataStreamChannel.encode_message(
    DataStreamMessage(
        b"sync" + 8 * b"\x00",
        b"comm",
        0x123456789,
        0,
        BaseDataStreamChannel.encode_payload({"params": {"data": BaseDataStreamChannel.encode_protobufs([pbm])}}),
    )
)
out("ds_sync_frame", frame)


class _R(BaseDataStreamChannel):
    def handle_received(self):
        pass


out("ds_reply_frame", _R(k1, k2).encode_reply(0x123456789))

# --- OPACK {"name": ...} inside pair-setup M5 ---
out("opack_name", opack.pack({"name": "Hearth Remote (Pixel 9)"}))

# --- HTTP/RTSP formatting ---
out(
    "http_pair_verify",
    _format_message(
        "POST",
        "/pair-verify",
        headers={
            "User-Agent": "AirPlay/320.20",
            "Connection": "keep-alive",
            "X-Apple-HKP": 3,
            "Content-Type": "application/octet-stream",
        },
        body=b"\x06\x01\x01",
    ),
)
out(
    "rtsp_feedback",
    _format_message(
        "POST",
        "/feedback",
        protocol="RTSP/1.0",
        user_agent="AirPlay/550.10",
        headers={"CSeq": 3, "DACP-ID": "ABCDEF", "Active-Remote": 12345, "Client-Instance": "ABCDEF"},
    ),
)
out(
    "event_reply",
    format_response(
        HttpResponse(
            "RTSP", "1.0", 200, "OK", {"Content-Length": "0", "Audio-Latency": "0", "CSeq": "7"}, b""
        )
    ),
)
