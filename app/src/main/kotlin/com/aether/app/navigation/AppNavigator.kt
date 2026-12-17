package com.aether.app.navigation

import androidx.navigation.NavHostController
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator

/**
 * The single [AetherNavigator] of the app: features only ever see the interface and typed [AetherDestination]s, so
 * no feature depends on another. [popUpToHome] clears everything above Home (e.g. after onboarding or a deep link).
 */
class AppNavigator(private val controller: NavHostController) : AetherNavigator {
    override fun navigate(destination: AetherDestination, popUpToHome: Boolean) {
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
}
