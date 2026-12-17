package com.aether.feature.groups.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.aether.core.database.model.GroupRole
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.LocalAetherWallpaper
import com.aether.core.designsystem.theme.prefs.WallpaperSettings
import com.aether.feature.groups.common.GroupAvatarUi
import com.aether.feature.groups.create.ContactUi
import com.aether.feature.groups.info.GroupHeaderUi
import com.aether.feature.groups.info.MemberUi
import kotlinx.collections.immutable.persistentListOf

/** Theme × direction variants used by every `:feature:groups` golden. */
enum class GroupsVariant(val palette: AetherPalette, val rtl: Boolean) {
    Light(AetherPalette.PorcelainStudio, false),
    Dark(AetherPalette.ObsidianVelvet, false),
    Rtl(AetherPalette.ObsidianVelvet, true),
}

/** Wraps screens under test in the Aether theme with a static (low-power) wallpaper so Compose reaches idle. */
@Composable
fun GroupsUnderTest(variant: GroupsVariant = GroupsVariant.Dark, content: @Composable () -> Unit) {
    AetherTheme(palette = variant.palette) {
        CompositionLocalProvider(
            LocalAetherWallpaper provides WallpaperSettings(lowPower = true),
            LocalLayoutDirection provides if (variant.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            content = content,
        )
    }
}

/** Deterministic sample people (ULID-shaped ids) shared by the screen tests. */
object GroupSamples {
    const val GROUP_ID = "01J9Z3K4M5N6P7Q8R9S0T1V2W3"
    val names = listOf("Amara Okafor", "Björn Lindqvist", "Chen Wei", "Dalia Haddad", "Emeka Nwosu", "Farah Siddiqui")

    fun userId(index: Int): String = "01J9Z3K4M5N6P7Q8R9S0T1V2" + ('A' + index) + "Z"

    val contacts = names.mapIndexed { i, name -> ContactUi(userId(i), name, name.substringBefore(' ').lowercase(), null) }

    val members = listOf(
        MemberUi("self", "You", "me", null, GroupRole.OWNER, isSelf = true),
        MemberUi(userId(0), names[0], "amara", null, GroupRole.ADMIN, isSelf = false),
        MemberUi(userId(1), names[1], "bjorn", null, GroupRole.MODERATOR, isSelf = false),
        MemberUi(userId(2), names[2], null, null, GroupRole.MEMBER, isSelf = false),
        MemberUi(userId(3), names[3], "dalia", null, GroupRole.MEMBER, isSelf = false),
    )

    fun header(role: GroupRole = GroupRole.OWNER, pending: Int = 0) = GroupHeaderUi(
        id = GROUP_ID,
        name = "Lisbon trip",
        description = "Flights, hotels and the dinner plan",
        avatar = GroupAvatarUi(
            GROUP_ID,
            "Lisbon trip",
            null,
            persistentListOf(*names.take(4).map { AvatarUiModel(it, it, null) }.toTypedArray()),
        ),
        memberCount = 5,
        isMember = true,
        selfRole = role,
        canEditInfo = role == GroupRole.OWNER || role == GroupRole.ADMIN,
        canAddMembers = role == GroupRole.OWNER || role == GroupRole.ADMIN,
        isAdmin = role == GroupRole.OWNER || role == GroupRole.ADMIN,
        isStaff = role != GroupRole.MEMBER,
        pendingJoinRequests = pending,
        isAnnouncement = false,
        communityId = null,
    )
}
