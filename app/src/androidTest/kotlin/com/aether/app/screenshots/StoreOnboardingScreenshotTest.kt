package com.aether.app.screenshots

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.app.MainActivity
import com.aether.feature.auth.onboarding.OnboardingTestTags
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Store screenshot of the real app: a fresh install launched through `MainActivity` with the production Hilt graph
 * lands on the cinematic onboarding. `scripts/capture_store_screenshots.sh` clears the app's data first so this is
 * always the first-run experience.
 */
@RunWith(AndroidJUnit4::class)
class StoreOnboardingScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun onboarding() {
        rule.waitUntilAtLeastOneExists(hasTestTag(OnboardingTestTags.ROOT), timeoutMillis = LAUNCH_TIMEOUT_MILLIS)
        rule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        rule.waitForIdle()
        assertTrue(StoreScreenshots.capture(rule, NAME).length() > 0)
    }

    private companion object {
        const val NAME = "01_onboarding"
        const val LAUNCH_TIMEOUT_MILLIS = 15_000L

        /** Lets the hero typography finish its entrance before the capture. */
        const val SETTLE_MILLIS = 1_500L
    }
}
