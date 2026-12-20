package com.fearmikey.hearthremote.pairing

import com.fearmikey.hearthremote.tv.AirPlayNotAnnouncedException
import com.fearmikey.hearthremote.tv.classifyAirPlayError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.core.api.PairingSession
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.Simulators
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.backendFor
import com.fearmikey.hearthremote.tv.classifyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Wizard steps: Companion (required), then the optional AirPlay "Show what's playing" pairing. */
enum class PairStep { COMPANION, AIRPLAY_INTRO, AIRPLAY, DONE }

enum class PairPhase { IDLE, STARTING, ENTER_PIN, SUBMITTING, FAILED }

data class PairUiState(
    val deviceId: String? = null,
    val deviceName: String = "",
    val step: PairStep = PairStep.COMPANION,
    val phase: PairPhase = PairPhase.IDLE,
    val error: CoreError? = null,
    /** Debug builds: the demo TV's PIN (it has no screen). */
    val pinHint: String? = null,
    /** The TV advertises AirPlay, so step 2 is offered. */
    val airPlayAvailable: Boolean = true,
)

/**
 * Drives the pairing wizard. Each PIN step: [PairingSession.begin] makes the TV show a PIN, then
 * [PairingSession.finish] submits it. A wrong PIN ends the HAP session, so Try again starts a new
 * one (the TV shows a new PIN). Credentials are stored as soon as each step succeeds.
 */
class PairingViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.appContainer
    private val _state = MutableStateFlow(PairUiState())
    val state: StateFlow<PairUiState> = _state.asStateFlow()

    private var entry: TvEntry? = null
    private var session: PairingSession? = null
    private var job: Job? = null
    private var openedFor: Pair<String, Boolean>? = null

    /** Resets the wizard for [deviceId]; [nowPlayingOnly] starts at step 2 (from the remote screen). */
    fun open(deviceId: String, nowPlayingOnly: Boolean) {
        // Same wizard still open (the activity was recreated): keep its progress.
        if (openedFor == deviceId to nowPlayingOnly) return
        reset()
        openedFor = deviceId to nowPlayingOnly
        val e = container.entry(deviceId)
        entry = e
        _state.value = PairUiState(
            deviceId = deviceId,
            deviceName = e?.name.orEmpty(),
            step = if (nowPlayingOnly) PairStep.AIRPLAY_INTRO else PairStep.COMPANION,
            pinHint = e?.let { Simulators.pinHint(it.host) },
            // Every tvOS Apple TV has AirPlay; discovery may just not have resolved its record yet
            // (it often comes in after the Companion one), so step 2 is always offered (with Skip).
            airPlayAvailable = e != null,
        )
        if (e == null) {
            _state.update { it.copy(phase = PairPhase.FAILED, error = CoreError.UNREACHABLE) }
        } else if (!nowPlayingOnly) {
            startCompanion()
        }
    }

    fun startCompanion() = begin(PairStep.COMPANION)

    fun startAirPlay() = begin(PairStep.AIRPLAY)

    /** Skip step 2: the remote works without now playing. */
    fun skipAirPlay() {
        closeSession()
        _state.update { it.copy(step = PairStep.DONE, phase = PairPhase.IDLE, error = null) }
    }

    /** Try again after an error: a fresh session for the current step. */
    fun retry() = when (_state.value.step) {
        PairStep.COMPANION -> startCompanion()
        PairStep.AIRPLAY, PairStep.AIRPLAY_INTRO -> startAirPlay()
        PairStep.DONE -> Unit
    }

    private fun begin(step: PairStep) {
        val first = entry ?: return
        job?.cancel()
        closeSession()
        _state.update { it.copy(step = step, phase = PairPhase.STARTING, error = null) }
        job = viewModelScope.launch {
            // Latest discovery data (the AirPlay record may have arrived since the wizard opened).
            var e = container.entry(first.id) ?: first
            try {
                if (step == PairStep.AIRPLAY) e = awaitAirPlay(e)
                entry = e
                val backend = backendFor(e.host)
                val s = if (step == PairStep.COMPANION) {
                    backend.companionPairing(e.host, e.companionPort ?: DEFAULT_COMPANION_PORT, container.clientName)
                } else {
                    backend.airPlayPairing(e.host, e.airPlayPort ?: DEFAULT_AIRPLAY_PORT, container.clientName)
                }
                session = s
                withTimeout(TIMEOUT_MS) { s.begin() }
                _state.update { it.copy(phase = PairPhase.ENTER_PIN) }
            } catch (t: Throwable) {
                val port = if (step == PairStep.COMPANION) e.companionPort ?: DEFAULT_COMPANION_PORT else e.airPlayPort ?: DEFAULT_AIRPLAY_PORT
                android.util.Log.w("HearthRemote", "pairing $step: begin at ${e.host}:$port failed", t)
                fail(t, step)
            }
        }
    }

    fun submitPin(pin: String) {
        val s = session ?: return
        val e = entry ?: return
        if (_state.value.phase != PairPhase.ENTER_PIN) return
        val step = _state.value.step
        _state.update { it.copy(phase = PairPhase.SUBMITTING, error = null) }
        job = viewModelScope.launch {
            try {
                val creds = withTimeout(TIMEOUT_MS) { s.finish(pin) }
                closeSession()
                if (step == PairStep.COMPANION) {
                    saveCompanion(e, creds)
                    _state.update {
                        it.copy(step = if (it.airPlayAvailable) PairStep.AIRPLAY_INTRO else PairStep.DONE, phase = PairPhase.IDLE)
                    }
                } else {
                    container.store.update(e.id) { it.copy(airPlayCredentials = creds.serialize(), airPlayPort = e.airPlayPort ?: it.airPlayPort) }
                    _state.update { it.copy(step = PairStep.DONE, phase = PairPhase.IDLE) }
                }
            } catch (t: Throwable) {
                fail(t, step)
            }
        }
    }

    /**
     * For a TV discovery can see, waits briefly for its `_airplay._tcp` record. None means AirPlay is
     * off on the TV, so this fails with a clear message instead of trying a closed default port.
     * Manual and currently unseen TVs use the saved or default port.
     */
    private suspend fun awaitAirPlay(e: TvEntry): TvEntry {
        if (e.airPlayPort != null || e.manual || !e.online) return e
        val found = withTimeoutOrNull(AIRPLAY_WAIT_MS) {
            container.entries.map { list -> list.firstOrNull { it.id == e.id } }.first { it?.airPlayPort != null }
        }
        return found ?: throw AirPlayNotAnnouncedException()
    }

    private fun saveCompanion(e: TvEntry, creds: HapCredentials) {
        val old = e.saved
        container.store.upsert(
            SavedDevice(
                id = e.id,
                name = old?.name ?: e.name,
                host = e.host,
                companionPort = e.companionPort,
                airPlayPort = e.airPlayPort,
                model = e.model,
                companionCredentials = creds.serialize(),
                airPlayCredentials = old?.airPlayCredentials,
                customName = old?.customName,
                manual = old?.manual == true,
            )
        )
    }

    private fun fail(t: Throwable, step: PairStep) {
        if (t is CancellationException && t !is TimeoutCancellationException) throw t
        closeSession()
        val error = if (step == PairStep.COMPANION) classifyError(t) else classifyAirPlayError(t)
        _state.update { it.copy(phase = PairPhase.FAILED, error = error) }
    }

    private fun closeSession() {
        session?.let { runCatching { it.close() } }
        session = null
    }

    fun reset() {
        job?.cancel()
        closeSession()
        entry = null
        openedFor = null
        _state.value = PairUiState()
    }

    override fun onCleared() {
        closeSession()
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val AIRPLAY_WAIT_MS = 4_000L
    }
}
