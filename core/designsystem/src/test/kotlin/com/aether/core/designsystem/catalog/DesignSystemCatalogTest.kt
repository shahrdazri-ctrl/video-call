package com.aether.core.designsystem.catalog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignSystemCatalogTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun catalogRendersRequestedSectionsWithLocalisedSamples() {
        rule.setContent {
            AetherTheme {
                DesignSystemCatalog(components = persistentListOf(CatalogComponent.MessageBubbles, CatalogComponent.Typography))
            }
        }
        rule.onNodeWithText(CatalogComponent.MessageBubbles.title).assertIsDisplayed()
        rule.onNodeWithText(CatalogSamples.English.outgoingShort, substring = true).assertIsDisplayed()
    }

    @Test
    fun samplesFollowLanguage() {
        assertEquals(CatalogSamples.Arabic, CatalogSamples.forLanguage("ar"))
        assertEquals(CatalogSamples.English, CatalogSamples.forLanguage("de"))
    }
}
