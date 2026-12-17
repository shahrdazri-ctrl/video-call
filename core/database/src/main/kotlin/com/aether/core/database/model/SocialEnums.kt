package com.aether.core.database.model

import com.aether.core.database.converter.CodedEnum

/** Role hierarchy for groups and communities (Phase 110). Lower code = more privileges. */
enum class GroupRole(override val code: Int) : CodedEnum {
    OWNER(1),
    ADMIN(2),
    MODERATOR(3),
    MEMBER(4),
    UNKNOWN(0),
}

enum class MemberStatus(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    ACTIVE(1),
    PENDING_APPROVAL(2),
    INVITED(3),
    LEFT(4),
    REMOVED(5),
}

/** Local user's relation to a broadcast channel (Phase 114). */
enum class ChannelRole(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    OWNER(1),
    ADMIN(2),
    SUBSCRIBER(3),
}

enum class CallDirection(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    INCOMING(1),
    OUTGOING(2),
}

enum class CallType(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    VOICE(1),
    VIDEO(2),
    GROUP_VOICE(3),
    GROUP_VIDEO(4),
    PUSH_TO_TALK(5),
}

enum class CallOutcome(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    ANSWERED(1),
    MISSED(2),
    DECLINED(3),
    BUSY(4),
    FAILED(5),
    CANCELLED(6),

    /** "Silence Unknown Callers" logged the call without ringing (Phase 168). */
    SILENCED(7),
}

enum class StoryMediaType(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    IMAGE(1),
    VIDEO(2),
    TEXT_CARD(3),
    AUDIO(4),
}

/** Who a story is fanned out to (Phase 161). */
enum class StoryAudience(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    ALL_CONTACTS(1),
    CONTACTS_EXCEPT(2),
    CLOSE_FRIENDS(3),
    ONLY_SHARE_WITH(4),
}

/** Named audience lists persisted in `story_audience_members`. */
enum class AudienceListType(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    CLOSE_FRIENDS(1),
    EXCEPT(2),
    ONLY_SHARE_WITH(3),
}

/** Per-chunk state of a resumable media transfer. */
enum class ChunkState(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    PENDING(1),
    IN_FLIGHT(2),
    DONE(3),
    FAILED(4),
}

/** Byte-counter categories of the bandwidth meter (Phase 075). */
enum class BandwidthCategory(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    MESSAGES(1),
    VOICE_CALLS(2),
    VIDEO_CALLS(3),
    MEDIA(4),
    STORIES(5),
    BACKUP(6),
    SYNC(7),
}

/** Network class the bytes were spent on (drives the Storage & Data dashboard split). */
enum class NetworkClass(override val code: Int) : CodedEnum {
    UNKNOWN(0),
    WIFI(1),
    CELLULAR(2),
    ROAMING(3),
    MESH(4),
}
