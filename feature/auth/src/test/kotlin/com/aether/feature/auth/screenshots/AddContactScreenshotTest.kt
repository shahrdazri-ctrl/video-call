package com.aether.feature.auth.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.auth.contacts.AddContactScreen
import com.aether.feature.auth.contacts.AddContactUiState
import com.aether.feature.auth.testing.ContactSamples
import com.aether.feature.auth.testing.SnapshotVariant
import com.aether.feature.auth.testing.captureVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class AddContactSample(val state: AddContactUiState) {
    Empty(ContactSamples.empty),
    Found(ContactSamples.found),
    PermissionDenied(ContactSamples.denied),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class AddContactScreenshotTest(private val sample: AddContactSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() = rule.captureVariant(variant, "src/test/snapshots/${variant.name}/AddContact_${sample.name}.png") {
        AddContactScreen(sample.state, ContactSamples.actions())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = AddContactSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
