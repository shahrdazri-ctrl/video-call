package com.aether.feature.home.accessibility

import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.archived.ArchivedScreen
import com.aether.feature.home.archived.ArchivedState
import com.aether.feature.home.archived.ArchivedTestTags
import com.aether.feature.home.testing.HomeSamples
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 180 — Accessibility Test Framework gate: every check (touch-target size, contrast, labels, duplicate
 * clickable bounds) runs on the rendered screens and any error fails the test.
 */
@RunWith(RobolectricTestRunner::class)
class HomeAccessibilityChecksTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @Test
    fun archivedListPassesAtf() {
        val rows = listOf(HomeSamples.linus, HomeSamples.margaret).map { it.copy(archived = true) }.toImmutableList()
        compose.setContent {
            AetherTheme {
                ArchivedScreen(
                    ArchivedState(rows, loaded = true),
                    onOpenChat = {},
                    onSwipe = { _, _ -> },
                    onBack = {},
                )
            }
        }
        compose.onNodeWithTag(ArchivedTestTags.LIST).tryPerformAccessibilityChecks()
    }

    @Test
    fun emptyArchivePassesAtf() {
        compose.setContent {
            AetherTheme {
                ArchivedScreen(ArchivedState(persistentListOf(), loaded = true), onOpenChat = {}, onSwipe = { _, _ -> }, onBack = {})
            }
        }
        compose.onNodeWithTag(ArchivedTestTags.EMPTY).tryPerformAccessibilityChecks()
    }
}
