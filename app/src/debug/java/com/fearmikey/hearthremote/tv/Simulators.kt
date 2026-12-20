package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.tv.sim.DemoAppleTv

/**
 * Debug-only Apple TV simulator registry. A device whose host is [HOST] is backed by the in-process
 * [DemoAppleTv] instead of the network. `.invalid` is a reserved TLD, so the host can never resolve
 * to a real machine. One demo TV lives for the process lifetime (now playing keeps going across
 * reconnects). Release builds get a stub with the same API that returns null everywhere.
 */
object Simulators {
    const val HOST = "demo-apple-tv.invalid"
    const val PIN = "1111"

    private val demo by lazy { DemoAppleTv() }

    fun backendFor(host: String): TvBackend? = if (host.equals(HOST, ignoreCase = true)) demo else null

    /** The demo device for the home list; null in release builds. */
    fun demoDevice(): AppleTv? = AppleTv(
        id = "demo-apple-tv",
        name = "Demo Apple TV",
        host = HOST,
        companionPort = DEFAULT_COMPANION_PORT,
        airPlayPort = DEFAULT_AIRPLAY_PORT,
        model = "AppleTV14,1",
    )

    /** Debug hint on the PIN step (the demo TV has no screen to show its PIN on). */
    fun pinHint(host: String): String? = if (host.equals(HOST, ignoreCase = true)) "Demo Apple TV: the PIN is $PIN" else null
}
