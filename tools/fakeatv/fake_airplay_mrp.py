#!/usr/bin/env python3
"""Fake AirPlay 2 receiver with a media-remote (MRP) tunnel, for Hearth Remote's e2e tests.

Implements the receiver side of what pyatv's AirPlay remote-control tunnel does as a client
(pyatv/protocols/airplay/ap2_session.py, channels.py): HAP pair-setup / pair-verify over HTTP
(pyatv's server_auth, plus a check of the client's pair-verify signature), the encrypted RTSP
control connection (SETUP / RECORD / POST /feedback), the event channel and the type-130 data
stream carrying MRP protobufs, with scripted now-playing state.

Runs in the pyatv venv (it imports pyatv's server helpers and protobuf classes). See README.md.
"""

import argparse
import binascii
import asyncio
import json
import logging
import os
import struct
import sys
import time
import zlib
from typing import Dict, List, Optional, Set

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey

from pyatv.auth.hap_srp import hkdf_expand
from pyatv.auth.hap_tlv8 import ErrorCode, TlvValue, read_tlv, write_tlv
from pyatv.auth.hap_session import HAPSession
from pyatv.protocols.airplay.channels import (
    BaseDataStreamChannel,
    BaseEventChannel,
    DataStreamMessage,
)
from pyatv.protocols.airplay.server_auth import BaseAirPlayServerAuth
from pyatv.protocols.airplay.utils import decode_plist_body, encode_plist_body
from pyatv.protocols.mrp import messages, protobuf
from pyatv.protocols.mrp.protobuf import CommandInfo_pb2 as cmd
from pyatv.settings import InfoSettings
from pyatv.support import chacha20
from pyatv.support.http import BasicHttpServer, HttpRequest, HttpResponse, format_request

LOG = logging.getLogger("fake_airplay_mrp")

COCOA_OFFSET = 978307200.0
DEVICE_NAME = "Fake AirPlay MRP"
DEVICE_UID = "E510C430-B01D-45DF-B558-6EA6F8251069"
DEFAULT_PLAYER_ID = "MediaRemote-DefaultPlayer"

EVENTS_SALT = "Events-Salt"
EVENTS_WRITE_INFO = "Events-Write-Encryption-Key"
EVENTS_READ_INFO = "Events-Read-Encryption-Key"
DATASTREAM_SALT = "DataStream-Salt"
DATASTREAM_OUTPUT_INFO = "DataStream-Output-Encryption-Key"
DATASTREAM_INPUT_INFO = "DataStream-Input-Encryption-Key"

STATES = {
    "playing": protobuf.PlaybackState.Playing,
    "paused": protobuf.PlaybackState.Paused,
    "stopped": protobuf.PlaybackState.Stopped,
    "loading": protobuf.PlaybackState.Interrupted,
}
VOLUME_CAPABILITIES = {
    "none": getattr(protobuf.VolumeCapabilities, "None"),  # "None" is a Python keyword
    "relative": protobuf.VolumeCapabilities.Relative,
    "absolute": protobuf.VolumeCapabilities.Absolute,
    "both": protobuf.VolumeCapabilities.Both,
}
COLORS = {"red": (220, 40, 40), "green": (40, 200, 60), "blue": (40, 80, 220), "yellow": (230, 210, 40)}


def log(direction: str, text: str) -> None:
    """Print one protocol event (stdout, flushed, so tests and humans can follow along)."""
    print(f"{time.strftime('%H:%M:%S')} {direction} {text}", flush=True)


def png(width: int, height: int, rgb) -> bytes:
    """Solid-color PNG without external libraries."""
    raw = b"".join(b"\x00" + bytes(rgb) * width for _ in range(height))

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(raw))
        + chunk(b"IEND", b"")
    )


class NowPlaying:
    """Scripted now-playing state of the fake."""

    def __init__(self, args) -> None:
        self.title = args.title
        self.artist = args.artist
        self.album = args.album
        self.bundle = args.app_bundle
        self.app_name = args.app_name
        self.duration = args.duration
        self.state = args.state
        self.rate = 1.0
        self.position = args.position
        self.position_ts = time.time()
        self.artwork = args.artwork if args.artwork != "none" else None
        self.artwork_seq = 1
        self.item_seq = 1

    def current_position(self) -> float:
        if self.state == "playing":
            return self.position + (time.time() - self.position_ts) * self.rate
        return self.position

    def set_position(self, pos: float) -> None:
        self.position = pos
        self.position_ts = time.time()

    def apply(self, update: Dict) -> None:
        # Freeze the clock before changing state or rate.
        self.set_position(self.current_position())
        for key in ("title", "artist", "album", "bundle", "app_name", "duration", "rate"):
            if key in update:
                setattr(self, key, update[key])
        if "state" in update:
            self.state = update["state"]
        if "position" in update:
            self.set_position(float(update["position"]))
        if "artwork" in update:
            self.artwork = update["artwork"]
            self.artwork_seq += 1
        if update.get("new_item"):
            self.item_seq += 1

    @property
    def item_id(self) -> str:
        return f"item-{self.item_seq}"

    @property
    def artwork_id(self) -> str:
        return f"art-{self.artwork_seq}"

    def as_dict(self) -> Dict:
        return {
            "title": self.title,
            "artist": self.artist,
            "album": self.album,
            "bundle": self.bundle,
            "app_name": self.app_name,
            "duration": self.duration,
            "state": self.state,
            "rate": self.rate,
            "position": self.current_position(),
            "artwork": self.artwork,
            "artwork_id": self.artwork_id if self.artwork else None,
            "item_id": self.item_id,
        }

    def fill_metadata(self, md) -> None:
        if self.title is not None:
            md.title = self.title
        if self.artist is not None:
            md.trackArtistName = self.artist
        if self.album is not None:
            md.albumName = self.album
        if self.duration is not None:
            md.duration = float(self.duration)
        md.elapsedTime = self.position
        md.elapsedTimeTimestamp = self.position_ts - COCOA_OFFSET
        md.playbackRate = self.rate if self.state == "playing" else 0.0
        md.mediaType = protobuf.ContentItemMetadata.Audio
        if self.artwork:
            md.artworkAvailable = True
            md.artworkMIMEType = "image/png"
            md.artworkIdentifier = self.artwork_id

    def player_path(self, path) -> None:
        path.client.processIdentifier = 4242
        path.client.bundleIdentifier = self.bundle
        if self.app_name:
            path.client.displayName = self.app_name
        path.player.identifier = DEFAULT_PLAYER_ID
        path.player.displayName = "Default Player"

    def set_state_message(self, identifier: Optional[str] = None):
        msg = messages.create(protobuf.SET_STATE_MESSAGE, identifier=identifier)
        inner = protobuf.extract_inner(msg)
        inner.playbackState = STATES.get(self.state, protobuf.PlaybackState.Paused)
        inner.displayName = self.app_name or ""
        for command in (cmd.Play, cmd.Pause, cmd.SeekToPlaybackPosition):
            item = inner.supportedCommands.supportedCommands.add()
            item.command = command
            item.enabled = True
        queue = inner.playbackQueue
        queue.location = 0
        item = queue.contentItems.add()
        item.identifier = self.item_id
        self.fill_metadata(item.metadata)
        self.player_path(inner.playerPath)
        return msg

    def now_playing_client_message(self):
        msg = messages.create(protobuf.SET_NOW_PLAYING_CLIENT_MESSAGE)
        client = protobuf.extract_inner(msg).client
        client.bundleIdentifier = self.bundle
        if self.app_name:
            client.displayName = self.app_name
        return msg

    def update_item_message(self, fields: Dict):
        msg = messages.create(protobuf.UPDATE_CONTENT_ITEM_MESSAGE)
        inner = protobuf.extract_inner(msg)
        item = inner.contentItems.add()
        item.identifier = self.item_id
        md = item.metadata
        if "title" in fields:
            md.title = self.title
        if "artist" in fields:
            md.trackArtistName = self.artist
        if "position" in fields or "state" in fields or "rate" in fields:
            md.elapsedTime = self.position
            md.elapsedTimeTimestamp = self.position_ts - COCOA_OFFSET
            md.playbackRate = self.rate if self.state == "playing" else 0.0
        if "artwork" in fields and self.artwork:
            md.artworkAvailable = True
            md.artworkIdentifier = self.artwork_id
        self.player_path(inner.playerPath)
        return msg


class Fake:
    """Shared state across connections."""

    def __init__(self, args) -> None:
        self.args = args
        self.np = NowPlaying(args)
        self.pairings: Dict[bytes, bytes] = {}  # client pairing id -> Ed25519 public key
        self.data_channels: Set["DataChannel"] = set()
        self.transports: Set[asyncio.BaseTransport] = set()
        self.received: List[str] = []
        self.seeks: List[float] = []
        self.artwork_requests: List[float] = []
        self.feedback_count = 0
        self.event_replies = 0
        self.ports = list(range(args.channel_ports[0], args.channel_ports[1] + 1))
        self.skips: List[str] = []
        self.next_titles = [t for t in (args.next_titles or "").split(",") if t.strip()]

    def start_skip(self, update: Dict) -> None:
        """Simulates the TV switching items, as after Next / Previous (runs in the background)."""
        asyncio.get_running_loop().create_task(self.skip(update))

    async def skip(self, update: Dict) -> None:
        np = self.np
        title = update.get("title")
        if not title:
            n = len(self.skips)
            title = self.next_titles[n % len(self.next_titles)] if self.next_titles else f"Next Item {n + 1}"
        self.skips.append(title)
        artist, artwork = np.artist, np.artwork or "blue"
        stopped_s = float(update.get("stopped_s", self.args.skip_stopped))
        loading_s = float(update.get("loading_s", self.args.skip_loading))
        log("**", f"skip -> stopped (no title) {stopped_s}s, loading {loading_s}s, then playing {title!r}")
        # Between items the TV reports stopped with no title, then loading, then the new item.
        np.apply({"state": "stopped", "title": None, "artist": None, "album": None, "artwork": None,
                  "position": 0, "new_item": True})
        self.broadcast(np.set_state_message())
        await asyncio.sleep(stopped_s)
        np.apply({"state": "loading"})
        self.broadcast(np.set_state_message())
        await asyncio.sleep(loading_s)
        np.apply({"state": "playing", "title": title, "artist": artist, "artwork": artwork, "position": 0,
                  "new_item": True})
        self.broadcast(np.set_state_message())

    def record(self, what: str) -> None:
        self.received.append(what)
        if len(self.received) > 500:
            del self.received[:100]

    def broadcast(self, message) -> None:
        for channel in list(self.data_channels):
            channel.send_protobuf(message)

    async def open_channel_server(self, factory) -> asyncio.AbstractServer:
        loop = asyncio.get_running_loop()
        for port in self.ports:
            try:
                return await loop.create_server(factory, self.args.host, port)
            except OSError:
                continue
        raise RuntimeError("no free channel port in range")


class EventChannel(BaseEventChannel):
    """Receiver side of the event channel: sends one updateInfo request, logs the reply."""

    def __init__(self, fake: Fake, output_key: bytes, input_key: bytes) -> None:
        super().__init__(output_key, input_key)
        self.fake = fake

    def connection_made(self, transport) -> None:
        super().connection_made(transport)
        self.fake.transports.add(transport)
        log("**", "event channel connected")
        body = encode_plist_body({"type": "updateInfo", "value": {"name": DEVICE_NAME}})
        self.send(
            format_request(
                HttpRequest(
                    "POST",
                    "/command",
                    "RTSP",
                    "1.0",
                    {"CSeq": "1", "Content-Type": "application/x-apple-binary-plist", "Server": "AirTunes/700.0"},
                    body,
                )
            )
        )
        log(">>", "event POST /command updateInfo")

    def handle_received(self) -> None:
        while self.buffer:
            response, _, self.buffer = self.parse_response(self.buffer)
            if response is None:
                break
            self.fake.event_replies += 1
            self.fake.record("EVENT_REPLY")
            log("<<", f"event reply {response.code} {dict(response.headers)}")

    def connection_lost(self, exc) -> None:
        log("**", f"event channel closed ({exc})")
        self.fake.transports.discard(self.transport)


class DataChannel(BaseDataStreamChannel):
    """Receiver side of the type-130 data stream: MRP protobufs in sync/comm frames."""

    def __init__(self, fake: Fake, output_key: bytes, input_key: bytes) -> None:
        super().__init__(output_key, input_key)
        self.fake = fake
        self.seqno = 0x200000000

    def connection_made(self, transport) -> None:
        super().connection_made(transport)
        self.fake.transports.add(transport)
        self.fake.data_channels.add(self)
        log("**", "data channel connected")

    def connection_lost(self, exc) -> None:
        log("**", f"data channel closed ({exc})")
        self.fake.data_channels.discard(self)
        self.fake.transports.discard(self.transport)

    def handle_received(self) -> None:
        while len(self.buffer) >= 32:
            message, _, self.buffer = self.decode_message(self.buffer)
            if not message:
                break
            kind = message.message_type.rstrip(b"\x00").decode()
            if message.payload:
                payload = self.decode_payload(message.payload)
                data = (payload or {}).get("params", {}).get("data")
                if data is None:
                    log("<<", f"data {kind} with unsupported payload {payload}")
                else:
                    for pb in self.decode_protobufs(data):
                        self.handle_protobuf(pb)
            else:
                log("<<", f"data {kind} seq={message.seqno:#x} (empty)")
            if message.message_type.startswith(b"sync"):
                self.send(self.encode_reply(message.seqno))

    def send_protobuf(self, message) -> None:
        if self.transport is None:
            return
        self.seqno += 1
        self.send(
            self.encode_message(
                DataStreamMessage(
                    b"sync" + 8 * b"\x00",
                    b"comm",
                    self.seqno,
                    0,
                    self.encode_payload({"params": {"data": self.encode_protobufs([message])}}),
                )
            )
        )
        log(">>", f"MRP {protobuf.ProtocolMessage.Type.Name(message.type)} id={message.identifier or '-'}")

    def handle_protobuf(self, message) -> None:
        name = protobuf.ProtocolMessage.Type.Name(message.type)
        self.fake.record(name)
        log("<<", f"MRP {name} id={message.identifier or '-'}")
        LOG.debug("%s", message)
        handler = getattr(self, "on_" + name.lower(), None)
        if handler:
            handler(message, protobuf.extract_inner(message))

    def reply(self, message, msg_type=protobuf.ProtocolMessage.UNKNOWN_MESSAGE) -> None:
        self.send_protobuf(messages.create(msg_type, identifier=message.identifier))

    def on_device_info_message(self, message, inner) -> None:
        log("  ", f"client name={inner.name!r} uid={inner.uniqueIdentifier} bundle={inner.applicationBundleIdentifier}")
        info = InfoSettings()
        info.name = DEVICE_NAME
        info.os_build = "21K69"
        resp = messages.device_information(info, DEVICE_UID)
        resp.identifier = message.identifier
        inner_resp = protobuf.extract_inner(resp)
        inner_resp.deviceUID = DEVICE_UID
        inner_resp.modelID = "AppleTV14,1"
        inner_resp.deviceClass = protobuf.DeviceClass.AppleTV
        self.send_protobuf(resp)

    def on_set_connection_state_message(self, message, inner) -> None:
        log("  ", f"connection state {inner.state}")

    def on_client_updates_config_message(self, message, inner) -> None:
        np = self.fake.np
        self.send_protobuf(np.set_state_message())
        self.send_protobuf(np.now_playing_client_message())
        caps = self.fake.args.volume_capabilities
        if caps != "off":
            self.send_volume_capabilities(caps)
        self.reply(message)

    def send_volume_capabilities(self, caps: str) -> None:
        """Volume capabilities as pyatv's fake MRP device sends them (tests/fake_device/mrp.py volume_control)."""
        value = VOLUME_CAPABILITIES[caps]
        available = caps != "none"
        msg = messages.create(protobuf.VOLUME_CONTROL_AVAILABILITY_MESSAGE)
        protobuf.extract_inner(msg).volumeControlAvailable = available
        protobuf.extract_inner(msg).volumeCapabilities = value
        self.send_protobuf(msg)
        msg = messages.create(protobuf.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE_MESSAGE)
        inner = protobuf.extract_inner(msg)
        inner.capabilities.volumeControlAvailable = available
        inner.capabilities.volumeCapabilities = value
        inner.outputDeviceUID = DEVICE_UID
        self.send_protobuf(msg)
        log("  ", f"volume capabilities {caps}")

    def on_get_keyboard_session_message(self, message, inner) -> None:
        self.reply(message, protobuf.KEYBOARD_MESSAGE)

    def on_generic_message(self, message, inner) -> None:
        self.reply(message)

    def on_playback_queue_request_message(self, message, inner) -> None:
        np = self.fake.np
        self.fake.artwork_requests.append(inner.artworkWidth)
        resp = messages.create(protobuf.SET_STATE_MESSAGE, identifier=message.identifier)
        queue = protobuf.extract_inner(resp).playbackQueue
        queue.location = 0
        item = queue.contentItems.add()
        item.identifier = np.item_id
        if np.artwork:
            width = int(inner.artworkWidth) if inner.artworkWidth > 0 else 300
            width = max(1, min(width, 2000))
            item.artworkData = png(width, width, COLORS.get(np.artwork, (128, 128, 128)))
            item.artworkDataWidth = width
            item.artworkDataHeight = width
        log("  ", f"artwork request width={inner.artworkWidth} location={inner.location}")
        self.send_protobuf(resp)

    def on_send_command_message(self, message, inner) -> None:
        np = self.fake.np
        if inner.command == cmd.SeekToPlaybackPosition:
            pos = inner.options.playbackPosition
            self.fake.seeks.append(pos)
            np.set_position(pos)
            log("  ", f"seek to {pos}")
            self.send_protobuf(messages.command_result(message.identifier))
            self.fake.broadcast(np.set_state_message())
        elif inner.command in (cmd.NextTrack, cmd.PreviousTrack):
            log("  ", f"command {inner.command}: item switch")
            self.send_protobuf(messages.command_result(message.identifier))
            self.fake.start_skip({})
        else:
            log("  ", f"unhandled command {inner.command}")
            self.send_protobuf(
                messages.command_result(message.identifier, send_error=protobuf.SendError.NoCommandHandlers)
            )


class ControlConnection(BasicHttpServer, BaseAirPlayServerAuth):
    """The AirPlay port: HTTP pairing, then HAP-encrypted RTSP."""

    def __init__(self, fake: Fake) -> None:
        BaseAirPlayServerAuth.__init__(self, DEVICE_NAME, pin=fake.args.pin)
        BasicHttpServer.__init__(self, self)
        self.fake = fake
        self.hap: Optional[HAPSession] = None
        self.encrypted = False
        self.client_verify_pub: Optional[bytes] = None
        self.servers: List[asyncio.AbstractServer] = []
        self.add_route("SETUP", ".*", self.handle_setup)
        self.add_route("RECORD", ".*", self.handle_ok)
        self.add_route("TEARDOWN", ".*", self.handle_ok)
        self.add_route("POST", "^/feedback$", self.handle_feedback)

    # --- connection plumbing (as pyatv's scripts/atvproxy.py) ---
    def connection_made(self, transport) -> None:
        super().connection_made(transport)
        self.fake.transports.add(transport)
        log("**", f"control connection from {transport.get_extra_info('peername')}")

    def connection_lost(self, exc) -> None:
        log("**", f"control connection closed ({exc})")
        self.fake.transports.discard(self.transport)
        for server in self.servers:
            server.close()

    def enable_encryption(self, output_key: bytes, input_key: bytes) -> None:
        self.hap = HAPSession()
        self.hap.enable(output_key, input_key)

    def process_received(self, data: bytes) -> bytes:
        if self.hap:
            self.encrypted = True  # start encrypting with the first request after pair-verify
            data = self.hap.decrypt(data)
        return data

    def process_sent(self, data: bytes) -> bytes:
        if self.encrypted and self.hap:
            data = self.hap.encrypt(data)
        return data

    def handle_request(self, request: HttpRequest):
        headers = {k: v for k, v in request.headers.items()}
        log("<<", f"{request.method} {request.path} {request.protocol}/{request.version} {headers}")
        self.fake.record(f"{request.method} {request.path}")
        return super().handle_request(request)

    def _ok(self, request: HttpRequest, body=b"", content_type=None) -> HttpResponse:
        headers = {"CSeq": request.headers.get("CSeq", "0")}
        if content_type:
            headers["Content-Type"] = content_type
        return HttpResponse(request.protocol, request.version, 200, "OK", headers, body)

    def handle_ok(self, request: HttpRequest) -> HttpResponse:
        return self._ok(request)

    def handle_feedback(self, request: HttpRequest) -> HttpResponse:
        self.fake.feedback_count += 1
        return self._ok(request)

    # --- pairing: remember clients from pair-setup M5, check their pair-verify M3 signature ---
    def _m5_setup(self, pairing_data, transient: bool):
        session_key = hkdf_expand(
            "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", binascii.unhexlify(self.session.key)
        )
        chacha = chacha20.Chacha20Cipher8byteNonce(session_key, session_key)
        inner = read_tlv(chacha.decrypt(pairing_data[TlvValue.EncryptedData], nonce=b"PS-Msg05"))
        client_id = inner[TlvValue.Identifier]
        client_ltpk = inner[TlvValue.PublicKey]
        log("  ", f"pair-setup M5 from {client_id.decode(errors='replace')} name TLV={inner.get(TlvValue.Name, b'').hex()}")
        self.fake.pairings[client_id] = client_ltpk
        return super()._m5_setup(pairing_data, transient)

    def _m1_verify(self, pairing_data):
        self.client_verify_pub = pairing_data[TlvValue.PublicKey]
        return super()._m1_verify(pairing_data)

    def _m3_verify(self, pairing_data):
        session_key = hkdf_expand("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", self.shared_key)
        chacha = chacha20.Chacha20Cipher8byteNonce(session_key, session_key)
        try:
            inner = read_tlv(chacha.decrypt(pairing_data[TlvValue.EncryptedData], nonce=b"PV-Msg03"))
            client_id = inner[TlvValue.Identifier]
            signature = inner[TlvValue.Signature]
            ltpk = self.fake.pairings.get(client_id)
            if ltpk is None:
                raise ValueError(f"unknown client {client_id!r}")
            server_pub = self.keys.verify_pub.public_bytes_raw()
            Ed25519PublicKey.from_public_bytes(ltpk).verify(signature, self.client_verify_pub + client_id + server_pub)
        except Exception as ex:  # pylint: disable=broad-except
            log("  ", f"pair-verify M3 rejected: {ex}")
            return write_tlv({TlvValue.SeqNo: b"\x04", TlvValue.Error: bytes([ErrorCode.Authentication])})
        log("  ", f"pair-verify OK for {client_id.decode(errors='replace')}")
        return super()._m3_verify(pairing_data)

    # --- RTSP SETUP: event channel or data stream ---
    def handle_setup(self, request: HttpRequest):
        return asyncio.get_running_loop().create_task(self._setup(request))

    async def _setup(self, request: HttpRequest) -> HttpResponse:
        body = decode_plist_body(request.body) or {}
        log("  ", f"SETUP body {body}")
        if not self.encrypted:
            return HttpResponse(request.protocol, request.version, 470, "Connection Authorization Required", {"CSeq": request.headers.get("CSeq", "0")}, b"")
        if "streams" in body:
            stream = body["streams"][0]
            seed = stream["seed"]
            salt = DATASTREAM_SALT + str(seed & 0xFFFFFFFFFFFFFFFF)
            out_key = hkdf_expand(salt, DATASTREAM_INPUT_INFO, self.shared_key)
            in_key = hkdf_expand(salt, DATASTREAM_OUTPUT_INFO, self.shared_key)
            server = await self.fake.open_channel_server(lambda: DataChannel(self.fake, out_key, in_key))
            self.servers.append(server)
            port = server.sockets[0].getsockname()[1]
            log("  ", f"data stream type={stream.get('type')} on port {port}")
            reply = {"streams": [{"dataPort": port, "streamID": 1, "type": stream.get("type", 130)}]}
        else:
            out_key = hkdf_expand(EVENTS_SALT, EVENTS_WRITE_INFO, self.shared_key)
            in_key = hkdf_expand(EVENTS_SALT, EVENTS_READ_INFO, self.shared_key)
            server = await self.fake.open_channel_server(lambda: EventChannel(self.fake, out_key, in_key))
            self.servers.append(server)
            port = server.sockets[0].getsockname()[1]
            log("  ", f"event channel on port {port}")
            reply = {"eventPort": port, "timingPort": 0}
        return self._ok(request, encode_plist_body(reply), "application/x-apple-binary-plist")


async def control_server(fake: Fake, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    """JSON-lines test control: {"cmd": "state" | "set" | "update_item" | "skip" | "skip_config" | "drop" | "exit", ...}."""
    while True:
        line = await reader.readline()
        if not line:
            break
        try:
            req = json.loads(line)
            command = req.pop("cmd", "state")
            if command == "set":
                fake.np.apply(req)
                if "bundle" in req or "app_name" in req:
                    fake.broadcast(fake.np.now_playing_client_message())
                fake.broadcast(fake.np.set_state_message())
            elif command == "update_item":
                fake.np.apply(req)
                fake.broadcast(fake.np.update_item_message(req))
            elif command == "skip":
                fake.start_skip(req)
            elif command == "skip_config":
                # Phase lengths for later skips (also the ones MRP / Companion Next and Previous start).
                fake.args.skip_stopped = float(req.get("stopped_s", fake.args.skip_stopped))
                fake.args.skip_loading = float(req.get("loading_s", fake.args.skip_loading))
            elif command == "drop":
                for transport in list(fake.transports):
                    transport.abort()
            elif command == "exit":
                writer.write(b'{"ok": true}\n')
                await writer.drain()
                log("**", "exit requested")
                os._exit(0)
            resp = {
                "ok": True,
                "state": fake.np.as_dict(),
                "received": fake.received[-200:],
                "seeks": fake.seeks,
                "artwork_requests": fake.artwork_requests,
                "feedback_count": fake.feedback_count,
                "event_replies": fake.event_replies,
                "pairings": [k.decode(errors="replace") for k in fake.pairings],
                "data_channels": len(fake.data_channels),
                "skips": fake.skips,
            }
        except Exception as ex:  # pylint: disable=broad-except
            resp = {"ok": False, "error": str(ex)}
        writer.write((json.dumps(resp) + "\n").encode())
        await writer.drain()
    writer.close()


def parse_range(text: str):
    lo, hi = text.split("-")
    return int(lo), int(hi)


async def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", default="127.0.0.1", help="address to bind (default 127.0.0.1)")
    parser.add_argument("--port", type=int, default=18950, help="AirPlay port (default 18950)")
    parser.add_argument("--control-port", type=int, default=None, help="JSON control port (default port+1)")
    parser.add_argument("--channel-ports", type=parse_range, default=(18960, 18999), help="event/data ports (default 18960-18999)")
    parser.add_argument("--pin", type=int, default=2271, help="pairing PIN (default 2271)")
    parser.add_argument("--title", default="Fake Song")
    parser.add_argument("--artist", default="Fake Artist")
    parser.add_argument("--album", default="Fake Album")
    parser.add_argument("--app-bundle", default="com.apple.TVMusic")
    parser.add_argument("--app-name", default="Music")
    parser.add_argument("--duration", type=float, default=240.0)
    parser.add_argument("--position", type=float, default=30.0)
    parser.add_argument("--state", choices=sorted(STATES), default="playing")
    parser.add_argument("--artwork", choices=sorted(COLORS) + ["none"], default="red")
    parser.add_argument(
        "--volume-capabilities",
        choices=["off"] + sorted(VOLUME_CAPABILITIES),
        default="off",
        help="send VolumeControlAvailability + VolumeControlCapabilitiesDidChange after CLIENT_UPDATES_CONFIG (default off: not sent)",
    )
    parser.add_argument("--next-titles", default="", help="comma-separated titles a skip moves to (default Next Item N)")
    parser.add_argument("--skip-stopped", type=float, default=3.0, help="seconds a skip reports stopped with no title (default 3)")
    parser.add_argument("--skip-loading", type=float, default=1.0, help="seconds a skip then reports loading (default 1)")
    parser.add_argument("--debug", action="store_true", help="pyatv debug logging (decoded protobufs)")
    args = parser.parse_args()
    logging.basicConfig(level=logging.DEBUG if args.debug else logging.WARNING, stream=sys.stdout)

    fake = Fake(args)
    loop = asyncio.get_running_loop()
    await loop.create_server(lambda: ControlConnection(fake), args.host, args.port)
    control_port = args.control_port or args.port + 1
    await asyncio.start_server(lambda r, w: control_server(fake, r, w), "127.0.0.1", control_port)
    log("**", f"fake AirPlay receiver on {args.host}:{args.port} (PIN {args.pin}), control on 127.0.0.1:{control_port}")
    await asyncio.Event().wait()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
