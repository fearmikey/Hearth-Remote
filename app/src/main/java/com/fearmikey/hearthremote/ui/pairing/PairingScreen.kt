package com.fearmikey.hearthremote.ui.pairing

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Password
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.pairing.PairPhase
import com.fearmikey.hearthremote.pairing.PairStep
import com.fearmikey.hearthremote.pairing.PairUiState
import com.fearmikey.hearthremote.pairing.PairingViewModel
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.common.errorText
import com.fearmikey.hearthremote.ui.theme.StatusColors

const val PIN_LENGTH = 4

/** Keeps digits only, at most [PIN_LENGTH]. */
fun sanitizePin(input: String): String = input.filter(Char::isDigit).take(PIN_LENGTH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(
    vm: PairingViewModel,
    deviceId: String,
    nowPlayingOnly: Boolean,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    LaunchedEffect(deviceId, nowPlayingOnly) { vm.open(deviceId, nowPlayingOnly) }
    val state by vm.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pair_title, state.deviceName), maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StepHeader(state, nowPlayingOnly)
            Spacer(Modifier.height(24.dp))
            when (state.step) {
                PairStep.COMPANION, PairStep.AIRPLAY -> PinStep(state, onSubmit = vm::submitPin, onRetry = vm::retry)
                PairStep.AIRPLAY_INTRO -> AirPlayIntro(state, nowPlayingOnly, onPair = vm::startAirPlay, onSkip = {
                    vm.skipAirPlay()
                    if (nowPlayingOnly) onDone()
                })
                PairStep.DONE -> Done(state, nowPlayingOnly, onDone)
            }
        }
    }
}

@Composable
private fun StepHeader(state: PairUiState, nowPlayingOnly: Boolean) {
    val total = if (nowPlayingOnly || !state.airPlayAvailable) 1 else 2
    val index = when (state.step) {
        PairStep.COMPANION -> 1
        else -> if (nowPlayingOnly) 1 else 2
    }
    val label = when (state.step) {
        PairStep.COMPANION -> R.string.pair_step_remote
        PairStep.DONE -> R.string.pair_step_done
        else -> R.string.pair_step_now_playing
    }
    Column(Modifier.fillMaxWidth()) {
        if (total > 1) {
            Text(
                stringResource(R.string.pair_step_of, index, total),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(stringResource(label), style = MaterialTheme.typography.headlineSmall)
        if (total > 1) {
            Spacer(Modifier.height(10.dp))
            val done = if (state.step == PairStep.DONE) 1f else index.toFloat() / total
            LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PinStep(state: PairUiState, onSubmit: (String) -> Unit, onRetry: () -> Unit) {
    // A new session (Try again) gets an empty field.
    var pin by rememberSaveable(state.step, state.phase == PairPhase.STARTING) { mutableStateOf("") }
    when (state.phase) {
        PairPhase.IDLE, PairPhase.STARTING -> Busy(stringResource(R.string.pair_asking))
        PairPhase.SUBMITTING -> Busy(stringResource(R.string.pair_submitting))
        PairPhase.FAILED -> ErrorBox(state.error ?: CoreError.UNKNOWN, onRetry)
        PairPhase.ENTER_PIN -> {
            IconBadge(Icons.Default.Password, size = 72.dp)
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.pair_enter_pin, state.deviceName),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            PinField(pin, onChange = {
                pin = sanitizePin(it)
                if (pin.length == PIN_LENGTH) onSubmit(pin)
            }, onDone = { if (pin.length == PIN_LENGTH) onSubmit(pin) })
            state.pinHint?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            Spacer(Modifier.height(20.dp))
            Button(onClick = { onSubmit(pin) }, enabled = pin.length == PIN_LENGTH, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pair_action))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.pair_pin_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Four digit boxes over one hidden text field (system number keyboard, paste works). */
@Composable
private fun PinField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.focusRequester(focus),
        decorationBox = { _ ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(PIN_LENGTH) { i ->
                    val active = i == value.length
                    Box(
                        Modifier
                            .size(width = 56.dp, height = 64.dp)
                            .border(
                                width = if (active) 2.dp else 1.dp,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                shape = MaterialTheme.shapes.medium,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(value.getOrNull(i)?.toString() ?: "", style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        },
    )
}

@Composable
private fun Busy(text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ErrorBox(error: CoreError, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ErrorOutline, null)
                Spacer(Modifier.size(10.dp))
                Text(stringResource(R.string.pair_failed), style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(6.dp))
            Text(errorText(error), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(16.dp))
    if (error != CoreError.NOT_AVAILABLE) {
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_try_again)) }
    }
}

@Composable
private fun AirPlayIntro(state: PairUiState, nowPlayingOnly: Boolean, onPair: () -> Unit, onSkip: () -> Unit) {
    IconBadge(Icons.Default.MusicNote, size = 72.dp)
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.pair_np_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.pair_np_optional),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    if (state.error != null) {
        Spacer(Modifier.height(12.dp))
        Text(errorText(state.error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(24.dp))
    Button(onClick = onPair, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pair_np_action)) }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (nowPlayingOnly) R.string.action_not_now else R.string.action_skip))
    }
}

@Composable
private fun Done(state: PairUiState, nowPlayingOnly: Boolean, onDone: () -> Unit) {
    Icon(Icons.Default.CheckCircle, null, Modifier.size(72.dp), tint = StatusColors.ok)
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(if (nowPlayingOnly) R.string.pair_np_done else R.string.pair_done, state.deviceName),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(24.dp))
    Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (nowPlayingOnly) R.string.action_done else R.string.pair_open_remote))
    }
}
