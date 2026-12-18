package com.aether.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 181. Generates the profiles AGP compiles into release builds:
 * - [startup] also feeds the startup profile (`startup-prof.txt`, DEX layout: startup classes in the primary DEX).
 * - [criticalJourneys] covers Home scroll, opening the 1,000-message chat, sending a message and the call screen.
 *
 * Run with `./gradlew :app:generateBaselineProfile` on an API 33+ device or emulator (CI: benchmark.yml); the plugin
 * writes the result to `app/src/main/generated/baselineProfiles/`.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Before
    fun seed() = BenchmarkFixture.prepare()

    @Test
    fun startup() = rule.collect(packageName = BenchmarkFixture.PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        waitForHome()
    }

    @Test
    fun criticalJourneys() = rule.collect(packageName = BenchmarkFixture.PACKAGE) {
        pressHome()
        startActivityAndWait()
        waitForHome()
        scrollHome()
        openChat(BenchmarkFixture.PROFILE_CHAT_ID)
        scrollConversation()
        sendMessage("Baseline profile journey")
        openCallScreenAndBack()
        backToHome()
    }
}
