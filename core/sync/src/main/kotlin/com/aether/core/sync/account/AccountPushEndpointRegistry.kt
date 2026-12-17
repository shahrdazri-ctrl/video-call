package com.aether.core.sync.account

import com.aether.core.sync.push.PushEndpointRegistry
import com.aether.core.sync.push.PushKind
import com.aether.core.sync.push.PushRegistration

/**
 * Publishes the device's push wake-up address to the gateway (`PUT/DELETE /v1/devices/self/push`). A null
 * registration (no push transport available, e.g. no Firebase config and no UnifiedPush distributor) withdraws any
 * previous address; the device then relies on its persistent relay connection and periodic sync.
 */
class AccountPushEndpointRegistry(private val store: AccountStore, private val api: HttpAccountApi) : PushEndpointRegistry {
    override suspend fun publish(registration: PushRegistration?) {
        if (store.current() == null) return
        if (registration == null) {
            api.clearPushEndpoint()
        } else {
            api.setPushEndpoint(registration.kind.wireName(), registration.address)
        }
    }

    private fun PushKind.wireName(): String = when (this) {
        PushKind.FCM -> "fcm"
        PushKind.UNIFIED_PUSH -> "unifiedpush"
    }
}
