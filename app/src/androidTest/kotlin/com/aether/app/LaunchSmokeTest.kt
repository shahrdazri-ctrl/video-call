package com.aether.app

import android.view.View
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.feature.auth.onboarding.OnboardingTestTags
import com.aether.feature.auth.phone.PhoneAuthTestTags
import org.junit.Assert.assertEquals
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
        rule.onNodeWithText("به اتر خوش آمدید").assertIsDisplayed()
        val configuration = rule.activity.resources.configuration
        assertEquals("fa", configuration.locales[0].language)
        assertEquals(View.LAYOUT_DIRECTION_RTL, configuration.layoutDirection)
        rule.onNodeWithTag(OnboardingTestTags.SKIP).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag(PhoneAuthTestTags.NUMBER), timeoutMillis = LAUNCH_TIMEOUT_MILLIS)
        rule.onNodeWithText("شمارهٔ همراه شما").assertIsDisplayed()
        rule.onNodeWithTag(PhoneAuthTestTags.CONTINUE).assertIsNotEnabled()
    }

    private companion object {
        const val LAUNCH_TIMEOUT_MILLIS = 15_000L
    }
}
