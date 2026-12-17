package com.aether.feature.groups.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator
import com.aether.feature.groups.create.CreateGroupRoute
import com.aether.feature.groups.info.GroupInfoNavigation
import com.aether.feature.groups.info.GroupInfoRoute
import com.aether.feature.groups.permissions.GroupPermissionsRoute

/**
 * Registers every `:feature:groups` destination. `:app` calls this inside its `NavHost`; navigation out of the
 * feature goes through [navigator] (cross-feature destinations are routed by `:app`).
 */
fun NavGraphBuilder.groupsGraph(navigator: AetherNavigator) {
    composable<AetherDestination.CreateGroup> {
        CreateGroupRoute(
            onBack = navigator::back,
            onCreated = { groupId -> navigator.navigate(AetherDestination.Chat(groupId), popUpToHome = true) },
        )
    }
    composable<AetherDestination.GroupInfo> { entry ->
        GroupInfoRoute(navigation = groupInfoNavigation(navigator, entry.toRoute<AetherDestination.GroupInfo>().groupId))
    }
    composable<AetherDestination.GroupPermissions> { GroupPermissionsRoute(onBack = navigator::back) }
}

private fun groupInfoNavigation(navigator: AetherNavigator, groupId: String) = GroupInfoNavigation(
    onBack = navigator::back,
    onOpenChat = { chatId -> navigator.navigate(AetherDestination.Chat(chatId)) },
    onLeft = { navigator.navigate(AetherDestination.Home, popUpToHome = true) },
    onPermissions = { navigator.navigate(AetherDestination.GroupPermissions(groupId)) },
    onInvite = { navigator.navigate(AetherDestination.GroupInvite(groupId)) },
    onCommunity = { communityId -> navigator.navigate(AetherDestination.Community(communityId)) },
)
