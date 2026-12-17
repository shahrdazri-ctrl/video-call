package com.aether.feature.groups.testing

import com.aether.core.database.model.GroupRole
import com.aether.core.sync.groups.GroupAction
import com.aether.core.sync.groups.SlowMode
import com.aether.core.sync.location.LiveDuration
import com.aether.feature.groups.channel.ChannelActions
import com.aether.feature.groups.community.CommunityActions
import com.aether.feature.groups.community.CreateCommunityActions
import com.aether.feature.groups.create.ContactUi
import com.aether.feature.groups.create.CreateGroupActions
import com.aether.feature.groups.info.GroupInfoActions
import com.aether.feature.groups.info.GroupInfoNavigation
import com.aether.feature.groups.info.MemberUi
import com.aether.feature.groups.invite.GroupInviteActions
import com.aether.feature.groups.location.ShareLocationActions
import com.aether.feature.groups.permissions.GroupPermissionsActions

/** Records every call as a readable string ("toggle:<id>") so tests can assert interaction order. */
open class Recorder {
    val calls = mutableListOf<String>()

    protected fun record(call: String) {
        calls += call
    }
}

class RecordingCreateActions : Recorder(), CreateGroupActions {
    override fun onBack() = record("back")

    override fun onQueryChange(query: String) = record("query:$query")

    override fun onToggle(contact: ContactUi) = record("toggle:${contact.userId}")

    override fun onNext() = record("next")

    override fun onNameChange(name: String) = record("name:$name")

    override fun onDescriptionChange(text: String) = record("description:$text")

    override fun onPickIcon() = record("pickIcon")

    override fun onRemoveIcon() = record("removeIcon")

    override fun onCreate() = record("create")
}

class RecordingInfoActions : Recorder(), GroupInfoActions {
    override fun onMemberClick(member: MemberUi) = record("member:${member.userId}")

    override fun onDismissMember() = record("dismissMember")

    override fun onMessageMember(member: MemberUi) = record("message:${member.userId}")

    override fun onSetRole(member: MemberUi, role: GroupRole) = record("role:${member.userId}:$role")

    override fun onRemoveMember(member: MemberUi) = record("remove:${member.userId}")

    override fun onSaveInfo(name: String, description: String) = record("save:$name")

    override fun onAddMembers(userIds: List<String>) = record("add:${userIds.joinToString()}")

    override fun onLeave() = record("leave")
}

fun recordingNavigation(log: MutableList<String>) = GroupInfoNavigation(
    onBack = { log += "back" },
    onOpenChat = { log += "chat:$it" },
    onLeft = { log += "left" },
    onPermissions = { log += "permissions" },
    onInvite = { log += "invite" },
    onCommunity = { log += "community:$it" },
)

class RecordingPermissionsActions : GroupPermissionsActions {
    val calls = mutableListOf<String>()

    override fun onToggle(action: GroupAction, enabled: Boolean) {
        calls += "toggle:${action.name}:$enabled"
    }

    override fun onSlowMode(mode: SlowMode) {
        calls += "slow:${mode.name}"
    }

    override fun onJoinApproval(enabled: Boolean) {
        calls += "approval:$enabled"
    }
}

class RecordingInviteActions : GroupInviteActions {
    val calls = mutableListOf<String>()

    override fun onResetLink() {
        calls += "reset"
    }

    override fun onRevokeLink() {
        calls += "revoke"
    }

    override fun onApprove(userId: String) {
        calls += "approve:$userId"
    }

    override fun onDecline(userId: String) {
        calls += "decline:$userId"
    }
}

class RecordingCommunityActions : CommunityActions, CreateCommunityActions {
    val calls = mutableListOf<String>()

    override fun onAddTopic(name: String) {
        calls += "topic:$name"
    }

    override fun onName(value: String) {
        calls += "name:$value"
    }

    override fun onDescription(value: String) {
        calls += "description:$value"
    }

    override fun onToggleMember(userId: String) {
        calls += "member:$userId"
    }

    override fun onToggleTopic(topic: String) {
        calls += "chip:$topic"
    }

    override fun onCreate() {
        calls += "create"
    }
}

class RecordingChannelActions : ChannelActions {
    val calls = mutableListOf<String>()

    override fun onSubscribe() {
        calls += "subscribe"
    }

    override fun onUnsubscribe() {
        calls += "unsubscribe"
    }

    override fun onDraft(text: String) {
        calls += "draft:$text"
    }

    override fun onPublish() {
        calls += "publish"
    }

    override fun onReact(postId: String, emoji: String) {
        calls += "react:$postId:$emoji"
    }

    override fun onComments(postId: String) {
        calls += "comments:$postId"
    }
}

class RecordingLocationActions : ShareLocationActions {
    val calls = mutableListOf<String>()

    override fun onPermissionResult(granted: Boolean) {
        calls += "permission:$granted"
    }

    override fun onRefresh() {
        calls += "refresh"
    }

    override fun onLabel(value: String) {
        calls += "label:$value"
    }

    override fun onDuration(duration: LiveDuration) {
        calls += "duration:${duration.name}"
    }

    override fun onSendPin() {
        calls += "pin"
    }

    override fun onStartLive() {
        calls += "live"
    }

    override fun onStopLive() {
        calls += "stop"
    }
}
