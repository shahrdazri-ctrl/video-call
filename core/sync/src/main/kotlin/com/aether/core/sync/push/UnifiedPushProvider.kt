package com.aether.core.sync.push

import android.content.Context
import org.unifiedpush.android.connector.UnifiedPush

/**
 * UnifiedPush transport for de-Googled devices (ntfy, NextPush, Conversations...). The distributor delivers the
 * endpoint to [AetherUnifiedPushService], which reports it through [PushTokens].
 */
class UnifiedPushProvider(private val context: Context) : PushProvider {
    override val kind = PushKind.UNIFIED_PUSH

    override fun isAvailable(): Boolean = UnifiedPush.getDistributors(context).isNotEmpty()

    override suspend fun register(): PushRegistration? {
        if (!isAvailable()) return null
        val saved = UnifiedPush.getSavedDistributor(context)
        if (saved == null) UnifiedPush.saveDistributor(context, UnifiedPush.getDistributors(context).first())
        UnifiedPush.register(context, INSTANCE, MESSAGE_FOR_DISTRIBUTOR, null)
        return null
    }

    override fun unregister() {
        UnifiedPush.unregister(context, INSTANCE)
    }

    companion object {
        const val INSTANCE = "aether"
        private const val MESSAGE_FOR_DISTRIBUTOR = "Aether: wake-ups for new messages"
    }
}
