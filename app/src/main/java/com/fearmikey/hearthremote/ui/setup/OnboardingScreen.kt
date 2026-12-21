package com.fearmikey.hearthremote.ui.setup

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.theme.StatusColors
import kotlinx.coroutines.launch

/**
 * Full-screen setup guide: Welcome, local network access (Android 17+), notifications (Android 13+,
 * while "Remote in notification" is on), Ready. Shown instead of home on first launch ([firstRun]:
 * starts at Welcome, system Back on the first page leaves the app); reopened from home it starts at
 * the first page that still needs action. Each permission page asks with the system prompt, then
 * opens the app's settings once Android stops asking; both can be skipped with Not now.
 */
@Composable
fun OnboardingScreen(firstRun: Boolean, onDone: () -> Unit) {
    val container = LocalContext.current.appContainer
    val settings by container.store.settings.collectAsState()
    val network = rememberLocalNetworkAccess(onGranted = { container.discovery.restart() })
    val notifications = rememberNotificationAccess()
    // The page list is fixed for this visit, so pages don't jump when a permission changes.
    val pages = remember { onboardingPages(Build.VERSION.SDK_INT, settings.notificationRemote) }
    val start = remember { onboardingStartPage(pages, firstRun, network.granted, notifications.granted) }
    val pager = rememberPagerState(initialPage = start) { pages.size }
    val scope = rememberCoroutineScope()
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page.coerceIn(0, pages.lastIndex)) } }
    fun next() = if (pager.currentPage == pages.lastIndex) onDone() else go(pager.currentPage + 1)

    // Back between pages; on the first page Back goes to whatever is underneath (home, or out of the app).
    BackHandler(enabled = pager.currentPage > 0) { go(pager.currentPage - 1) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            beyondViewportPageCount = 0,
        ) { index ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (pages[index]) {
                        OnboardingPage.WELCOME -> WelcomePage()
                        OnboardingPage.LOCAL_NETWORK -> PermissionPage(
                            icon = Icons.Default.Lan,
                            title = stringResource(R.string.onboarding_network_title),
                            body = stringResource(R.string.onboarding_network_body),
                            note = stringResource(
                                if (network.needsSettings) R.string.onboarding_network_settings_hint else R.string.onboarding_network_denied
                            ),
                            access = network,
                        )
                        OnboardingPage.NOTIFICATIONS -> PermissionPage(
                            icon = Icons.Default.NotificationsActive,
                            title = stringResource(R.string.onboarding_notifications_title),
                            body = stringResource(R.string.onboarding_notifications_body),
                            note = stringResource(
                                if (notifications.needsSettings) R.string.onboarding_notifications_settings_hint else R.string.onboarding_notifications_optional
                            ),
                            access = notifications,
                        )
                        OnboardingPage.READY -> ReadyPage()
                    }
                }
            }
        }

        // Bottom bar: Back | progress dots | the page's main action.
        val page = pages[pager.currentPage]
        val access = when (page) {
            OnboardingPage.LOCAL_NETWORK -> network
            OnboardingPage.NOTIFICATIONS -> notifications
            else -> null
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (access != null && !access.granted) {
                Button(onClick = access.request, modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).heightIn(min = 52.dp)) {
                    Text(stringResource(if (access.needsSettings) R.string.onboarding_open_settings else R.string.onboarding_allow))
                }
                TextButton(onClick = ::next, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.onboarding_not_now)) }
            } else {
                Button(onClick = ::next, modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).heightIn(min = 52.dp)) {
                    Text(stringResource(if (page == OnboardingPage.READY) R.string.onboarding_get_started else R.string.onboarding_continue))
                }
                Spacer(Modifier.heightIn(min = 48.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (pager.currentPage > 0) TextButton(onClick = { go(pager.currentPage - 1) }) { Text(stringResource(R.string.action_back)) }
                }
                ProgressDots(pager.currentPage, pages.size)
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ColumnScope.WelcomePage() {
    Box(
        Modifier.size(120.dp).clip(CircleShape).background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(180.dp))
    }
    Spacer(Modifier.size(28.dp))
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
    Spacer(Modifier.size(12.dp))
    Text(stringResource(R.string.onboarding_welcome_tagline), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.size(20.dp))
    Text(
        stringResource(R.string.onboarding_welcome_privacy),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ColumnScope.PermissionPage(icon: ImageVector, title: String, body: String, note: String, access: PermissionAccess) {
    IconBadge(icon, size = 96.dp)
    Spacer(Modifier.size(28.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.size(16.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    Spacer(Modifier.size(20.dp))
    if (access.granted) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CheckCircle, null, tint = StatusColors.ok, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_allowed), style = MaterialTheme.typography.titleMedium, color = StatusColors.ok)
        }
    } else {
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ColumnScope.ReadyPage() {
    IconBadge(Icons.Default.Tv, size = 96.dp)
    Spacer(Modifier.size(28.dp))
    Text(stringResource(R.string.onboarding_ready_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.size(24.dp))
    Tip(Icons.Default.Wifi, stringResource(R.string.onboarding_ready_wifi_title), stringResource(R.string.onboarding_ready_wifi_body))
    Spacer(Modifier.size(20.dp))
    Tip(Icons.Default.Dialpad, stringResource(R.string.onboarding_ready_pair_title), stringResource(R.string.onboarding_ready_pair_body))
}

@Composable
private fun Tip(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth()) {
        IconBadge(icon, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProgressDots(current: Int, count: Int) {
    val label = stringResource(R.string.onboarding_progress, current + 1, count)
    Row(Modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) { i ->
            Box(
                Modifier
                    .size(if (i == current) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
            )
        }
    }
}
