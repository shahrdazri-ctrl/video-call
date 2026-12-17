package com.aether.feature.home.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.home.search.SearchScreen
import com.aether.feature.home.search.SearchUiState
import com.aether.feature.home.testing.SearchSamples
import com.aether.feature.home.testing.SnapshotVariant
import com.aether.feature.home.testing.captureVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class SearchSample(val state: SearchUiState) {
    Idle(SearchSamples.idle),
    Results(SearchSamples.results),
    PhotosInChat(SearchSamples.photos),
    Empty(SearchSamples.empty),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SearchScreenshotTest(private val sample: SearchSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() = rule.captureVariant(variant, "src/test/snapshots/${variant.name}/Search_${sample.name}.png") {
        SearchScreen(sample.state, SearchSamples.actions(), autoFocus = false)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = SearchSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
