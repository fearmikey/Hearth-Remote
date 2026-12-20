package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.PairingSession
import com.fearmikey.hearthremote.core.api.RemoteControl
import com.fearmikey.hearthremote.core.hap.HapCredentials

/**
 * The four sessions the app opens, behind one seam: [HearthCoreBackend] for real TVs, the debug
 * simulator ([Simulators]) for the Demo Apple TV. Every call may throw (including
 * NotImplementedError while a protocol isn't built yet); callers classify with [classifyError].
 */
interface TvBackend {
    fun companionPairing(host: String, port: Int, clientName: String): PairingSession
    suspend fun connectRemote(host: String, port: Int, credentials: HapCredentials, clientName: String): RemoteControl
    fun airPlayPairing(host: String, port: Int, clientName: String): PairingSession
    suspend fun connectNowPlaying(host: String, port: Int, credentials: HapCredentials, clientName: String): NowPlayingSource
}

object HearthCoreBackend : TvBackend {
    override fun companionPairing(host: String, port: Int, clientName: String) =
        HearthCore.companionPairing(host, port, clientName)

    override suspend fun connectRemote(host: String, port: Int, credentials: HapCredentials, clientName: String) =
        HearthCore.connectRemote(host, port, credentials, clientName)

    override fun airPlayPairing(host: String, port: Int, clientName: String) =
        HearthCore.airPlayPairing(host, port, clientName)

    override suspend fun connectNowPlaying(host: String, port: Int, credentials: HapCredentials, clientName: String) =
        HearthCore.connectNowPlaying(host, port, credentials, clientName)
}

/** The backend for a device at [host]: the simulator for the demo host (debug builds), else the real core. */
fun backendFor(host: String): TvBackend = Simulators.backendFor(host) ?: HearthCoreBackend

/** Default ports when an address is entered by hand (tvOS uses these on every model seen so far). */
const val DEFAULT_COMPANION_PORT = 49153
const val DEFAULT_AIRPLAY_PORT = 7000
