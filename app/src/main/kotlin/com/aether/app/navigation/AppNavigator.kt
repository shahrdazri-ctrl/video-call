package com.aether.app.navigation

import androidx.navigation.NavHostController
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator

/**
 * The single [AetherNavigator] of the app: features only ever see the interface and typed [AetherDestination]s, so
 * no feature depends on another. [popUpToHome] clears everything above Home (e.g. after onboarding or a deep link).
 * A destination whose feature graph is not registered (yet) is ignored instead of crashing: links, shortcuts and
 * widgets reach this from outside the app.
 */
class AppNavigator(private val controller: NavHostController) : AetherNavigator {
    override fun navigate(destination: AetherDestination, popUpToHome: Boolean) {
        if (controller.graph.findNode(destination) == null) {
            SafeLogger.w(TAG) { "no screen registered for ${destination::class.simpleName}" }
            return
        }
        controller.navigate(destination) {
            launchSingleTop = true
            if (popUpToHome) {
                popUpTo(controller.graph.id) { inclusive = true }
            }
        }
    }

    override fun back() {
        controller.popBackStack()
    }

    private companion object {
        const val TAG = "AppNavigator"
    }
}
