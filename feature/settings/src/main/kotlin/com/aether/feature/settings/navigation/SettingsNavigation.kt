package com.aether.feature.settings.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator
import com.aether.feature.settings.appearance.ChatAppearanceRoute
import com.aether.feature.settings.backup.BackupRoute
import com.aether.feature.settings.language.LanguageRoute
import com.aether.feature.settings.notifications.NotificationStudioRoute
import com.aether.feature.settings.privacy.PrivacyDashboardRoute
import com.aether.feature.settings.root.SettingsRootRoute
import com.aether.feature.settings.security.SecurityCenterRoute
import com.aether.feature.settings.storage.StorageDashboardRoute
import com.aether.feature.settings.theme.ThemeStudioRoute

/**
 * Registers every `:feature:settings` destination. `:app` calls this inside its `NavHost`; cross-feature targets
 * (e.g. [AetherDestination.LinkedDevices], [AetherDestination.NetworkLab]) are routed through [navigator].
 */
fun NavGraphBuilder.settingsGraph(navigator: AetherNavigator) {
    composable<AetherDestination.Settings> {
        SettingsRootRoute(onNavigate = { navigator.navigate(it) }, onBack = navigator::back)
    }
    composable<AetherDestination.PrivacyDashboard> {
        PrivacyDashboardRoute(onBack = navigator::back)
    }
    composable<AetherDestination.SecurityCenter> {
        SecurityCenterRoute(onBack = navigator::back, onManageDevices = { navigator.navigate(AetherDestination.LinkedDevices) })
    }
    composable<AetherDestination.ThemeStudio> {
        ThemeStudioRoute(onBack = navigator::back)
    }
    composable<AetherDestination.ChatAppearance> {
        ChatAppearanceRoute(onBack = navigator::back)
    }
    composable<AetherDestination.Notifications> {
        NotificationStudioRoute(onBack = navigator::back)
    }
    composable<AetherDestination.StorageAndData> {
        StorageDashboardRoute(onBack = navigator::back)
    }
    composable<AetherDestination.Backup> {
        BackupRoute(onBack = navigator::back)
    }
    composable<AetherDestination.Language> {
        LanguageRoute(onBack = navigator::back)
    }
}
