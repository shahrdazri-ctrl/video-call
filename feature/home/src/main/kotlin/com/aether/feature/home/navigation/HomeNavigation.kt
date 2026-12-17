package com.aether.feature.home.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator
import com.aether.feature.home.HomeRoute
import com.aether.feature.home.ui.HomeActions

/** Registers `:feature:home` destinations; every exit is a typed [AetherDestination] routed by `:app`. */
fun NavGraphBuilder.homeGraph(navigator: AetherNavigator) {
    composable<AetherDestination.Home> {
        HomeRoute(
            HomeActions(
                onOpenChat = { navigator.navigate(AetherDestination.Chat(it)) },
                onSearch = { navigator.navigate(AetherDestination.Search()) },
                onAddContact = { navigator.navigate(AetherDestination.AddContact) },
                onSettings = { navigator.navigate(AetherDestination.Settings) },
                onMyStory = { navigator.navigate(AetherDestination.StoryCreator) },
                onOpenStory = { navigator.navigate(AetherDestination.StoryViewer(it)) },
                onArchived = { navigator.navigate(AetherDestination.Archived) },
            ),
        )
    }
}
