package com.aether.app.platform

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf

/**
 * `createComposeRule()` launches a bare [ComponentActivity], which only the debug-only ui-test-manifest declares. An
 * application module's unit tests run against its own merged manifest, so for the release variant the activity is
 * registered with Robolectric's package manager instead. Chain it outside the compose rule.
 */
class ComposeHostActivityRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            base.evaluate()
        }
    }
}
