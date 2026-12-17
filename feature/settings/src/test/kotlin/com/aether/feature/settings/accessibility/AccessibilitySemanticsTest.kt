package com.aether.feature.settings.accessibility

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aether.core.database.prefs.AccessibilityPreferences
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.settings.notifications.NotificationTestTags
import com.aether.feature.settings.testing.Render
import com.aether.feature.settings.testing.SettingsScreenSample
import com.aether.feature.settings.ui.SettingsTestTags
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Walks every settings screen (scrolling through each lazy list) and asserts the phase-177 accessibility contract:
 * minimum touch targets, labelled controls, switch semantics with state descriptions, and custom actions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp-xhdpi")
class AccessibilitySemanticsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun everyClickableMeetsTheDefaultTouchTargetAndIsLabelled() {
        val violations = mutableListOf<String>()
        for (sample in SettingsScreenSample.entries) {
            violations += auditSample(sample, AccessibilityPreferences(), 48.dp)
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }

    @Test
    fun largeTouchTargetsGrowEveryControlTo56dp() {
        val violations = mutableListOf<String>()
        val prefs = AccessibilityPreferences(largeTouchTargets = true)
        for (sample in listOf(SettingsScreenSample.Root, SettingsScreenSample.Accessibility, SettingsScreenSample.Privacy)) {
            violations += auditSample(sample, prefs, 56.dp)
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
    }

    @Test
    fun switchRowsExposeRoleAndStateDescription() {
        render(SettingsScreenSample.Accessibility, AccessibilityPreferences())
        val toggles = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).fetchSemanticsNodes()
        assertTrue("expected switch rows", toggles.size >= 3)
        toggles.forEach { node ->
            assertTrue("switch role on ${node.label()}", node.config.getOrNull(SemanticsProperties.Role) == Role.Switch)
            assertTrue("state description on ${node.label()}", !node.config.getOrNull(SemanticsProperties.StateDescription).isNullOrBlank())
        }
    }

    @Test
    fun customChatRowsOfferARemoveCustomAction() {
        render(SettingsScreenSample.Notifications, AccessibilityPreferences())
        scrollEverywhere()
        val rows = rule.onAllNodesWithTag(NotificationTestTags.chat("chat1")).fetchSemanticsNodes()
        assertTrue("expected custom chat rows", rows.isNotEmpty())
        rows.forEach { node ->
            val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
            assertTrue("remove action on ${node.label()}", actions.isNotEmpty())
        }
    }

    @Test
    fun headingsMarkEverySection() {
        render(SettingsScreenSample.Accessibility, AccessibilityPreferences())
        val headings = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        // Top bar title plus the three sections.
        assertTrue("headings: ${headings.size}", headings.size >= 4)
    }

    private var shown: MutableState<Pair<SettingsScreenSample, AccessibilityPreferences>>? = null

    /** Shows [sample]; later calls swap the content in place (a compose rule allows only one setContent). */
    private fun render(sample: SettingsScreenSample, prefs: AccessibilityPreferences) {
        val holder = shown
        if (holder == null) {
            val state = mutableStateOf(sample to prefs)
            shown = state
            // Some screens run endless ambient animations; drive the clock manually so Compose can idle.
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val (screen, preferences) = state.value
                AetherTheme { ProvideSettingsAccessibility(preferences) { screen.Render() } }
            }
        } else {
            holder.value = sample to prefs
        }
        settle()
    }

    private fun auditSample(sample: SettingsScreenSample, prefs: AccessibilityPreferences, min: Dp): List<String> {
        render(sample, prefs)
        val violations = linkedSetOf<String>()
        forEachScrollPosition { violations += auditVisible(sample, min) }
        return violations.toList()
    }

    private fun forEachScrollPosition(block: () -> Unit) {
        block()
        val lists = rule.onAllNodesWithTag(SettingsTestTags.LIST).fetchSemanticsNodes()
        if (lists.isEmpty()) return
        val count = lists.first().config.getOrNull(SemanticsProperties.CollectionInfo)?.rowCount ?: 0
        for (index in 0 until count) {
            rule.onNodeWithTag(SettingsTestTags.LIST).performScrollToIndex(index)
            settle()
            block()
        }
        if (count > 0) rule.onNodeWithTag(SettingsTestTags.LIST).performScrollToIndex(0)
    }

    private fun settle() {
        rule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        rule.waitForIdle()
    }

    private fun scrollEverywhere() = forEachScrollPosition {}

    private fun auditVisible(sample: SettingsScreenSample, min: Dp): List<String> {
        val density = rule.density
        val minPx = with(density) { min.toPx() } - 1f
        val viewport = rule.onRoot().fetchSemanticsNode().boundsInRoot
        return rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().mapNotNull { node ->
            val bounds = node.boundsInRoot
            // Only judge nodes fully on screen (vertical list and horizontal carousels); clipped ones are judged elsewhere.
            val fullyVisible = bounds.height >= node.size.height - 1 &&
                bounds.width >= node.size.width - 1 &&
                bounds.top >= viewport.top &&
                bounds.bottom <= viewport.bottom
            if (!fullyVisible) return@mapNotNull null
            val touch = node.touchBoundsInRoot
            val size = with(density) { "${touch.width.toDp()}x${touch.height.toDp()}" }
            when {
                touch.width < minPx || touch.height < minPx -> "$sample: '${node.label()}' touch $size < $min"
                node.label().isBlank() -> "$sample: clickable without text or contentDescription at $bounds"
                else -> null
            }
        }
    }

    private fun SemanticsNode.label(): String {
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ")
        val descriptions = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        val merged = "$texts $descriptions".trim()
        if (merged.isNotEmpty()) return merged
        return children.joinToString(" ") { it.label() }.trim()
    }

    private companion object {
        const val SETTLE_MILLIS = 1_000L
    }
}
