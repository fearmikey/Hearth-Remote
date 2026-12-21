package com.fearmikey.hearthremote.ui.setup

/** Pages of the full-screen setup guide (onboarding). */
enum class OnboardingPage { WELCOME, LOCAL_NETWORK, NOTIFICATIONS, READY }

/**
 * Pages for this phone: local network access only on Android 17+ (API 37, where it is a runtime
 * permission), notifications only on Android 13+ (API 33) and only while the "Remote in
 * notification" setting is on.
 */
fun onboardingPages(sdk: Int, notificationRemote: Boolean): List<OnboardingPage> = listOfNotNull(
    OnboardingPage.WELCOME,
    OnboardingPage.LOCAL_NETWORK.takeIf { sdk >= 37 },
    OnboardingPage.NOTIFICATIONS.takeIf { sdk >= 33 && notificationRemote },
    OnboardingPage.READY,
)

/**
 * Where the guide opens: on first run always at Welcome; reopened later (home menu, Finish setup
 * card) at the first page that still needs action, or Welcome when everything is done.
 */
fun onboardingStartPage(
    pages: List<OnboardingPage>,
    firstRun: Boolean,
    networkGranted: Boolean,
    notificationsGranted: Boolean,
): Int {
    if (firstRun) return 0
    val missing = pages.indexOfFirst {
        (it == OnboardingPage.LOCAL_NETWORK && !networkGranted) || (it == OnboardingPage.NOTIFICATIONS && !notificationsGranted)
    }
    return if (missing >= 0) missing else 0
}

/**
 * The "Finish setup" card on home: only after the guide was seen (first run shows the guide
 * itself), while the required local network permission is missing, until closed with Not now.
 */
fun showSetupBanner(networkRequired: Boolean, networkGranted: Boolean, guideShown: Boolean, bannerDismissed: Boolean): Boolean =
    networkRequired && !networkGranted && guideShown && !bannerDismissed
