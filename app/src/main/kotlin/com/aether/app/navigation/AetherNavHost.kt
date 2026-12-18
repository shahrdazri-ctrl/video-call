package com.aether.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.aether.core.common.navigation.AetherDestination
import com.aether.feature.auth.navigation.authGraph
import com.aether.feature.calls.navigation.callsGraph
import com.aether.feature.chat.navigation.chatGraph
import com.aether.feature.groups.navigation.groupsGraph
import com.aether.feature.home.navigation.homeGraph
import com.aether.feature.settings.navigation.settingsGraph
import com.aether.feature.stories.navigation.storiesGraph

/**
 * Root navigation graph: every feature registers its destinations through its `*Graph(navigator)` extension.
 * [start] is decided by the caller from the account state (onboarding before registration, Home after). [deepLink]
 * (notification, call, share or app-link target) is pushed on top of [start] so Back returns into the app.
 */
@Composable
fun AetherNavHost(start: AetherDestination, deepLink: DeepLinkRequest?, modifier: Modifier = Modifier) {
    val controller = rememberNavController()
    val navigator = remember(controller) { AppNavigator(controller) }
    NavHost(navController = controller, startDestination = start, modifier = modifier) {
        authGraph(navigator)
        homeGraph(navigator)
        chatGraph(navigator)
        callsGraph(navigator)
        groupsGraph(navigator)
        storiesGraph(navigator)
        settingsGraph(navigator)
        platformGraph(navigator)
    }
    LaunchedEffect(deepLink) {
        if (deepLink != null && start != AetherDestination.Onboarding) navigator.navigate(deepLink.destination)
    }
}

/** A one-shot navigation request from an Intent; [id] makes repeated taps on the same target distinct. */
class DeepLinkRequest(val destination: AetherDestination, val id: Long)
