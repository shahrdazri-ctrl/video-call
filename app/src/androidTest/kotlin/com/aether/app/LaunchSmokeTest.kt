package com.aether.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.feature.auth.onboarding.OnboardingTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launch smoke test on a real device/emulator with the production Hilt graph: a fresh install has no account, so the
 * splash screen hands over to the cinematic onboarding (start destination for unregistered devices).
 */
@RunWith(AndroidJUnit4::class)
class LaunchSmokeTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun freshInstallLaunchesIntoOnboarding() {
        rule.waitUntilAtLeastOneExists(hasTestTag(OnboardingTestTags.ROOT), timeoutMillis = LAUNCH_TIMEOUT_MILLIS)
        rule.onNodeWithTag(OnboardingTestTags.SKIP).assertIsDisplayed()
        rule.onNodeWithTag(OnboardingTestTags.PRIMARY).assertIsDisplayed()
    }

    private companion object {
        const val LAUNCH_TIMEOUT_MILLIS = 15_000L
    }
}
