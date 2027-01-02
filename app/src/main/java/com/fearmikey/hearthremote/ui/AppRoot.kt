package com.fearmikey.hearthremote.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.pairing.PairingViewModel
import com.fearmikey.hearthremote.remote.RemoteViewModel
import com.fearmikey.hearthremote.remote.SwitchAction
import com.fearmikey.hearthremote.ui.home.HomeScreen
import com.fearmikey.hearthremote.ui.home.PairNewScreen
import com.fearmikey.hearthremote.ui.pairing.PairingScreen
import com.fearmikey.hearthremote.ui.remote.RemoteScreen
import com.fearmikey.hearthremote.ui.settings.SettingsScreen
import com.fearmikey.hearthremote.ui.setup.OnboardingScreen
import com.fearmikey.hearthremote.ui.setup.rememberLocalNetworkAccess
import com.fearmikey.hearthremote.ui.whatsnew.WhatsNewHost
import com.fearmikey.hearthremote.ui.whatsnew.WhatsNewPolicy
import com.fearmikey.hearthremote.ui.whatsnew.appVersion

/** Routes of the tiny back stack: "home", "add", "settings", "setup", "pair:<id>", "pairnp:<id>", "remote:<id>". */
private object Routes {
    const val HOME = "home"
    /** Scan for TVs that aren't saved yet. */
    const val PAIR_NEW = "add"
    const val SETTINGS = "settings"
    /** The setup guide reopened from home (first run shows it instead of the stack). */
    const val SETUP = "setup"
    const val PAIR = "pair:"
    const val PAIR_NOW_PLAYING = "pairnp:"
    const val REMOTE = "remote:"
}

/** Pure back-stack operations (unit tested). */
object BackStack {
    fun push(stack: List<String>, route: String): List<String> = if (stack.lastOrNull() == route) stack else stack + route
    fun pop(stack: List<String>): List<String> = if (stack.size > 1) stack.dropLast(1) else stack
    /** Replaces the top (pairing done -> remote), so Back from the remote goes home. */
    fun replaceTop(stack: List<String>, route: String): List<String> = stack.dropLast(1) + route

    /**
     * Stack for an intent that asks for the remote of [deviceId] (notification tap, tile, widget,
     * shortcut): home with that remote on top, so Back goes home. An unknown, forgotten or unpaired
     * id opens just home.
     */
    fun forLaunch(deviceId: String, isPaired: (String) -> Boolean): List<String> =
        if (isPaired(deviceId)) listOf(Routes.HOME, Routes.REMOTE + deviceId) else listOf(Routes.HOME)
}

/**
 * Single-activity shell with a hand-rolled back stack (only the top screen is composed). Each
 * entry keeps its saveable state while covered, and the activity-scoped ViewModels are opened and
 * reset by their screens (they outlive them).
 */
@Composable
fun AppRoot(launchDeviceId: String? = null, onLaunchHandled: () -> Unit = {}) {
    var stack by rememberSaveable(stateSaver = listSaver(save = { it }, restore = { it })) { mutableStateOf(listOf(Routes.HOME)) }
    val holder = rememberSaveableStateHolder()
    val pairVm: PairingViewModel = viewModel()
    val remoteVm: RemoteViewModel = viewModel()
    val activity = LocalActivity.current

    fun push(route: String) { stack = BackStack.push(stack, route) }
    fun pop() {
        val top = stack.last()
        stack = BackStack.pop(stack)
        holder.removeState("${stack.size}:$top")
    }
    fun replaceTop(route: String) {
        val top = stack.last()
        stack = BackStack.replaceTop(stack, route)
        holder.removeState("${stack.size - 1}:$top")
    }

    fun show(next: List<String>) {
        stack.forEachIndexed { i, route -> if (next.getOrNull(i) != route) holder.removeState("$i:$route") }
        stack = next
    }
    /** Paired: its remote right on top of home, so Back doesn't return to the scan. */
    fun showRemote(id: String) = show(listOf(Routes.HOME, Routes.REMOTE + id))

    BackHandler(enabled = stack.size > 1) { pop() }

    // While the app is visible, whatever screen is open. Android 17+: discovering without local
    // network access opens the system's device picker instead, so it waits for the permission.
    val container = LocalContext.current.appContainer
    val access = rememberLocalNetworkAccess()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(access.granted, lifecycle) {
        if (access.granted) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { container.watchNetwork() }
    }

    // First launch: the full-screen setup guide instead of home; Back on its first page leaves the app.
    val settings by LocalContext.current.appContainer.store.settings.collectAsState()
    if (!settings.setupGuideShown) {
        val context = LocalContext.current
        val store = context.appContainer.store
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            OnboardingScreen(firstRun = true, onDone = {
                store.updateSettings { WhatsNewPolicy.setupFinished(it, store.devices.value.isNotEmpty(), context.appVersion()) }
            })
        }
        return
    }

    // Opened for one TV (notification, tile, widget, shortcut): that remote on top of home.
    val context = LocalContext.current
    LaunchedEffect(launchDeviceId) {
        val id = launchDeviceId ?: return@LaunchedEffect
        val next = BackStack.forLaunch(id) { context.appContainer.store.get(it)?.paired == true }
        if (next != stack) show(next)
        onLaunchHandled()
    }

    val top = stack.last()
    val depth = stack.size
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(
            targetState = depth to top,
            transitionSpec = {
                val forward = targetState.first >= initialState.first
                (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { w -> if (forward) w / 6 else -w / 6 })
                    .togetherWith(fadeOut(tween(160)) + slideOutHorizontally(tween(260)) { w -> if (forward) -w / 6 else w / 6 })
            },
            label = "route",
        ) { (d, route) ->
            // Wide screens: keep the phone-shaped layout centered instead of stretching it.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                    holder.SaveableStateProvider("${d - 1}:$route") {
                        when {
                            route == Routes.HOME -> HomeScreen(
                                onOpen = { entry ->
                                    push(if (entry.paired) Routes.REMOTE + entry.id else Routes.PAIR + entry.id)
                                },
                                onPairNew = { push(Routes.PAIR_NEW) },
                                onSettings = { push(Routes.SETTINGS) },
                                onSetupGuide = { push(Routes.SETUP) },
                            )
                            route == Routes.PAIR_NEW -> PairNewScreen(
                                onPair = { entry -> push(Routes.PAIR + entry.id) },
                                onBack = ::pop,
                                onSetupGuide = { push(Routes.SETUP) },
                            )
                            route == Routes.SETUP -> OnboardingScreen(firstRun = false, onDone = ::pop)
                            route == Routes.SETTINGS -> SettingsScreen(
                                onBack = ::pop,
                                onPairNowPlaying = { id -> push(Routes.PAIR_NOW_PLAYING + id) },
                            )
                            route.startsWith(Routes.PAIR_NOW_PLAYING) -> {
                                val id = route.removePrefix(Routes.PAIR_NOW_PLAYING)
                                ResetOnLeave(activity) { pairVm.reset() }
                                PairingScreen(pairVm, id, nowPlayingOnly = true, onBack = ::pop, onDone = { pop() })
                            }
                            route.startsWith(Routes.PAIR) -> {
                                val id = route.removePrefix(Routes.PAIR)
                                ResetOnLeave(activity) { pairVm.reset() }
                                PairingScreen(pairVm, id, nowPlayingOnly = false, onBack = ::pop, onDone = { showRemote(id) })
                            }
                            route.startsWith(Routes.REMOTE) -> {
                                val id = route.removePrefix(Routes.REMOTE)
                                // Leaving the remote closes its session, but only if it is still this screen's
                                // (a TV switch replaces this route while the new TV's session is already open)
                                // and not because the activity is going away (the session manager closes it
                                // later, or the notification keeps it).
                                ResetOnLeave(activity) {
                                    val mine = remoteVm.deviceId == null || remoteVm.deviceId == id
                                    if (mine && activity?.isFinishing != true && activity?.isDestroyed != true) remoteVm.close()
                                }
                                RemoteScreen(
                                    vm = remoteVm,
                                    deviceId = id,
                                    onBack = ::pop,
                                    onPair = { replaceTop(Routes.PAIR + id) },
                                    onPairNowPlaying = { push(Routes.PAIR_NOW_PLAYING + id) },
                                    onSettings = { push(Routes.SETTINGS) },
                                    // Quick TV switch: replace this remote, so Back still goes home.
                                    onSwitch = { action ->
                                        when (action) {
                                            is SwitchAction.OpenRemote -> replaceTop(Routes.REMOTE + action.id)
                                            is SwitchAction.Pair -> replaceTop(Routes.PAIR + action.id)
                                            SwitchAction.Stay -> Unit
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    // "What's new" after an update: over the home screen only, once.
    WhatsNewHost(onHome = top == Routes.HOME)
}

/** Runs [onLeave] when the screen leaves composition for real (not on an activity recreation). */
@Composable
private fun ResetOnLeave(activity: Activity?, onLeave: () -> Unit) {
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true) onLeave() }
    }
}
