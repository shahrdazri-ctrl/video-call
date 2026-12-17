package com.aether.feature.groups.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator
import com.aether.feature.groups.channel.ChannelRoute
import com.aether.feature.groups.channel.CreateChannelRoute
import com.aether.feature.groups.community.CommunityRoute
import com.aether.feature.groups.community.CreateCommunityRoute
import com.aether.feature.groups.create.CreateGroupRoute
import com.aether.feature.groups.info.GroupInfoNavigation
import com.aether.feature.groups.info.GroupInfoRoute
import com.aether.feature.groups.invite.GroupInviteRoute
import com.aether.feature.groups.invite.JoinGroupRoute
import com.aether.feature.groups.location.ShareLocationRoute
import com.aether.feature.groups.permissions.GroupPermissionsRoute
import com.aether.feature.groups.share.CreateEventRoute
import com.aether.feature.groups.share.EventRoute
import com.aether.feature.groups.share.ShareContactRoute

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
    composable<AetherDestination.GroupInvite> { GroupInviteRoute(onBack = navigator::back) }
    composable<AetherDestination.Channel>(
        deepLinks = listOf(navDeepLink<AetherDestination.Channel>(basePath = CHANNEL_DEEP_LINK)),
    ) {
        ChannelRoute(
            onBack = navigator::back,
            onOpenThread = { chatId, rootId -> navigator.navigate(AetherDestination.Thread(chatId, rootId)) },
            onJoinDiscussion = { code -> navigator.navigate(AetherDestination.JoinGroup(code)) },
        )
    }
    composable<AetherDestination.CreateChannel> {
        CreateChannelRoute(
            onBack = navigator::back,
            onCreated = { id -> navigator.navigate(AetherDestination.Channel(id), popUpToHome = true) },
        )
    }
    composable<AetherDestination.ShareLocation> {
        ShareLocationRoute(onBack = navigator::back)
    }
    composable<AetherDestination.ShareContact> {
        ShareContactRoute(onBack = navigator::back)
    }
    composable<AetherDestination.CreateEvent> {
        CreateEventRoute(onBack = navigator::back)
    }
    composable<AetherDestination.CalendarEvent> {
        EventRoute(onBack = navigator::back)
    }
    composable<AetherDestination.Community> {
        CommunityRoute(onBack = navigator::back, onOpenChat = { chatId -> navigator.navigate(AetherDestination.Chat(chatId)) })
    }
    composable<AetherDestination.CreateCommunity> {
        CreateCommunityRoute(
            onBack = navigator::back,
            onCreated = { id -> navigator.navigate(AetherDestination.Community(id), popUpToHome = true) },
        )
    }
    composable<AetherDestination.JoinGroup>(
        deepLinks = listOf(navDeepLink<AetherDestination.JoinGroup>(basePath = JOIN_DEEP_LINK)),
    ) {
        JoinGroupRoute(
            onBack = navigator::back,
            onOpenGroup = { groupId -> navigator.navigate(AetherDestination.Chat(groupId), popUpToHome = true) },
        )
    }
}

/** `aether://join/<code>` (see `GroupInvite.uri`); the manifest's VIEW filter delivers it to the nav host. */
private const val JOIN_DEEP_LINK = "aether://join"

/** `aether://channel/<code>` (see `ChannelInvite.uri`): opens the channel with a Subscribe button. */
private const val CHANNEL_DEEP_LINK = "aether://channel"

private fun groupInfoNavigation(navigator: AetherNavigator, groupId: String) = GroupInfoNavigation(
    onBack = navigator::back,
    onOpenChat = { chatId -> navigator.navigate(AetherDestination.Chat(chatId)) },
    onLeft = { navigator.navigate(AetherDestination.Home, popUpToHome = true) },
    onPermissions = { navigator.navigate(AetherDestination.GroupPermissions(groupId)) },
    onInvite = { navigator.navigate(AetherDestination.GroupInvite(groupId)) },
    onCommunity = { communityId -> navigator.navigate(AetherDestination.Community(communityId)) },
)
