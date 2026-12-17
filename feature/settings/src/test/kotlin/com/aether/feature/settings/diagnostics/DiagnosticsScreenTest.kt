package com.aether.feature.settings.diagnostics

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiagnosticsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val item = CrashReportItem(
        id = "r1",
        exceptionType = "IllegalStateException",
        occurredAtEpochMillis = 1_700_000_000_000L,
        json = "{\n  \"schema\": 1,\n  \"id\": \"r1\"\n}",
    )

    @Test
    fun inspectedReportShowsTheExactJsonThatIsShared() {
        val shared = mutableListOf<CrashReportItem>()
        rule.setContent {
            AetherTheme {
                DiagnosticsScreen(
                    state = DiagnosticsUiState(loaded = true, optedIn = true, reports = persistentListOf(item), inspecting = item),
                    onBack = {},
                    actions = DiagnosticsActions({}, {}, {}, {}, {}, { shared += it }),
                )
            }
        }
        rule.onNodeWithTag(DiagnosticsTestTags.JSON).assertTextEquals(item.json)
        rule.onNodeWithTag(DiagnosticsTestTags.SHARE).performClick()
        assertEquals(listOf(item), shared)
    }

    @Test
    fun listOpensAReportAndTogglesOptIn() {
        val inspected = mutableListOf<String>()
        val toggles = mutableListOf<Boolean>()
        rule.setContent {
            AetherTheme {
                DiagnosticsScreen(
                    state = DiagnosticsUiState(loaded = true, optedIn = true, reports = persistentListOf(item)),
                    onBack = {},
                    actions = DiagnosticsActions({ toggles += it }, { inspected += it }, {}, {}, {}, {}),
                )
            }
        }
        rule.onNodeWithTag(DiagnosticsTestTags.report("r1")).assertIsDisplayed().performClick()
        rule.onNodeWithTag(DiagnosticsTestTags.OPT_IN).performClick()
        assertEquals(listOf("r1"), inspected)
        assertEquals(listOf(false), toggles)
    }
}
