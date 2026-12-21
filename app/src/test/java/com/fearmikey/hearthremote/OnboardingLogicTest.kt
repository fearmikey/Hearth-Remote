package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.ui.setup.OnboardingPage.LOCAL_NETWORK
import com.fearmikey.hearthremote.ui.setup.OnboardingPage.NOTIFICATIONS
import com.fearmikey.hearthremote.ui.setup.OnboardingPage.READY
import com.fearmikey.hearthremote.ui.setup.OnboardingPage.WELCOME
import com.fearmikey.hearthremote.ui.setup.onboardingPages
import com.fearmikey.hearthremote.ui.setup.onboardingStartPage
import com.fearmikey.hearthremote.ui.setup.showSetupBanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingLogicTest {
    @Test
    fun pagesPerApiLevel() {
        assertEquals(listOf(WELCOME, LOCAL_NETWORK, NOTIFICATIONS, READY), onboardingPages(37, notificationRemote = true))
        assertEquals(listOf(WELCOME, LOCAL_NETWORK, NOTIFICATIONS, READY), onboardingPages(38, notificationRemote = true))
        // Android 13-16: notifications are a runtime permission, local network isn't.
        assertEquals(listOf(WELCOME, NOTIFICATIONS, READY), onboardingPages(36, notificationRemote = true))
        assertEquals(listOf(WELCOME, NOTIFICATIONS, READY), onboardingPages(33, notificationRemote = true))
        // Android 8-12: nothing to ask.
        assertEquals(listOf(WELCOME, READY), onboardingPages(32, notificationRemote = true))
        assertEquals(listOf(WELCOME, READY), onboardingPages(26, notificationRemote = true))
    }

    @Test
    fun noNotificationsPageWhileTheSettingIsOff() {
        assertEquals(listOf(WELCOME, LOCAL_NETWORK, READY), onboardingPages(37, notificationRemote = false))
        assertEquals(listOf(WELCOME, READY), onboardingPages(34, notificationRemote = false))
    }

    @Test
    fun firstRunAlwaysStartsAtWelcome() {
        val pages = onboardingPages(37, true)
        assertEquals(0, onboardingStartPage(pages, firstRun = true, networkGranted = false, notificationsGranted = false))
    }

    @Test
    fun reopenedStartsAtTheFirstPageThatNeedsAction() {
        val pages = onboardingPages(37, true)
        assertEquals(1, onboardingStartPage(pages, firstRun = false, networkGranted = false, notificationsGranted = false))
        assertEquals(1, onboardingStartPage(pages, firstRun = false, networkGranted = false, notificationsGranted = true))
        assertEquals(2, onboardingStartPage(pages, firstRun = false, networkGranted = true, notificationsGranted = false))
        // All done: Welcome.
        assertEquals(0, onboardingStartPage(pages, firstRun = false, networkGranted = true, notificationsGranted = true))
        // Android 14: only notifications can be missing.
        val p34 = onboardingPages(34, true)
        assertEquals(1, onboardingStartPage(p34, firstRun = false, networkGranted = true, notificationsGranted = false))
        assertEquals(0, onboardingStartPage(onboardingPages(30, true), firstRun = false, networkGranted = true, notificationsGranted = false))
        // Setting off: a missing notification permission doesn't count.
        assertEquals(0, onboardingStartPage(onboardingPages(37, false), firstRun = false, networkGranted = true, notificationsGranted = false))
    }

    @Test
    fun finishSetupCardOnlyForTheMissingRequiredPermissionAfterTheGuide() {
        assertTrue(showSetupBanner(networkRequired = true, networkGranted = false, guideShown = true, bannerDismissed = false))
        // First run shows the guide itself; upgraders who saw the old guide get the card instead.
        assertFalse(showSetupBanner(networkRequired = true, networkGranted = false, guideShown = false, bannerDismissed = false))
        assertFalse(showSetupBanner(networkRequired = true, networkGranted = true, guideShown = true, bannerDismissed = false))
        assertFalse(showSetupBanner(networkRequired = true, networkGranted = false, guideShown = true, bannerDismissed = true))
        assertFalse(showSetupBanner(networkRequired = false, networkGranted = false, guideShown = true, bannerDismissed = false))
    }
}
