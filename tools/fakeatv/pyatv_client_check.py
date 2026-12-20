"""Cross-check the fake with pyatv's own client (run in the pyatv venv while the fake runs).

    python pyatv_client_check.py 127.0.0.1 18950 2271

Pairs over AirPlay with the PIN, connects (model AppleTV14,1 + tvOS 17 + HAP credentials enable the MRP tunnel) and prints what pyatv
sees (now playing, artwork, seek). If this works, the fake speaks what pyatv's client speaks.
"""

import asyncio
import sys

import pyatv
from pyatv import conf
from pyatv.const import Protocol


async def main(host: str, port: int, pin: int) -> None:
    loop = asyncio.get_running_loop()
    config = conf.AppleTV(host, "Fake")
    props = {"model": "AppleTV14,1", "osvers": "17.0", "features": "0x4A7FDFD5,0xBC157FDE"}
    config.add_service(conf.ManualService("airplay-fake", Protocol.AirPlay, port, props))

    pairing = await pyatv.pair(config, Protocol.AirPlay, loop, name="pyatv check")
    await pairing.begin()
    pairing.pin(pin)
    await pairing.finish()
    print("paired:", pairing.has_paired)
    credentials = pairing.service.credentials
    await pairing.close()

    config.get_service(Protocol.AirPlay).credentials = credentials
    atv = await pyatv.connect(config, loop, protocol=Protocol.AirPlay)
    try:
        await asyncio.sleep(1)
        playing = await atv.metadata.playing()
        print("playing:", playing.title, "/", playing.artist, "/", playing.album, playing.device_state, playing.position, playing.total_time)
        print("app:", atv.metadata.app)
        artwork = await atv.metadata.artwork(width=200)
        print("artwork:", artwork.mimetype if artwork else None, len(artwork.bytes) if artwork else 0)
        await atv.remote_control.set_position(100)
        await asyncio.sleep(0.5)
        print("after seek:", (await atv.metadata.playing()).position)
    finally:
        atv.close()


if __name__ == "__main__":
    asyncio.run(main(sys.argv[1], int(sys.argv[2]), int(sys.argv[3])))
