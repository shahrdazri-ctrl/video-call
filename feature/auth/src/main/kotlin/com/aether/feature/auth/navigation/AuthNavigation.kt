package com.aether.feature.auth.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator
import com.aether.feature.auth.contacts.AddContactRoute
import com.aether.feature.auth.onboarding.OnboardingScreen
import com.aether.feature.auth.phone.AuthExit
import com.aether.feature.auth.phone.PhoneAuthRoute
import com.aether.feature.auth.profile.ProfileSetupRoute

/**
 * Registers every `:feature:auth` destination inside `:app`'s NavHost. Cross-feature targets (Home after sign-up)
 * go through [navigator] as typed [AetherDestination]s.
 */
fun NavGraphBuilder.authGraph(navigator: AetherNavigator) {
    composable<AetherDestination.Onboarding> {
        OnboardingScreen(onGetStarted = { navigator.navigate(AetherDestination.PhoneAuth) })
    }
    composable<AetherDestination.PhoneAuth> {
        PhoneAuthRoute(onExit = { exit ->
            when (exit) {
                AuthExit.ProfileSetup -> navigator.navigate(AetherDestination.ProfileSetup)
            }
        })
    }
    composable<AetherDestination.AddContact> {
        AddContactRoute()
    }
    composable<AetherDestination.ProfileSetup> {
        ProfileSetupRoute(onDone = { navigator.navigate(AetherDestination.Home, popUpToHome = true) })
    }
}
