package com.aether.feature.home.vault

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.crypto.vault.ProfileSession
import com.aether.core.crypto.vault.VaultManager
import com.aether.core.crypto.vault.VaultState
import com.aether.core.crypto.vault.VaultUnlockResult
import javax.inject.Inject
import kotlinx.coroutines.withContext

/** Result of a Vault PIN attempt: the opaque profile that opened, or how long to wait before the next try. */
sealed interface VaultAttempt {
    data class Opened(val profileId: String) : VaultAttempt

    data class Refused(val retryAfterMillis: Long) : VaultAttempt
}

/** The Home hub's view of the Hidden Vault (Phase 054): configure, unlock with a PIN, lock again. */
interface VaultGateway {
    suspend fun isConfigured(): Boolean

    /** Creates the vault with [pin] and opens it. The PIN array is wiped. */
    suspend fun create(pin: CharArray): VaultAttempt

    /** The PIN array is wiped whatever the outcome. */
    suspend fun unlock(pin: CharArray): VaultAttempt

    fun lock()
}

/**
 * [VaultManager]-backed gateway. The Argon2id stretch runs on the default dispatcher; the open [ProfileSession]'s
 * key is wiped on [lock]. Real and decoy profiles are indistinguishable here: both just yield an opaque profile id.
 */
class ManagedVaultGateway @Inject constructor(
    private val vault: VaultManager,
    private val dispatchers: AetherDispatchers,
) : VaultGateway {
    @Volatile
    private var session: ProfileSession? = null

    override suspend fun isConfigured(): Boolean = withContext(dispatchers.io) {
        vault.refreshState()
        vault.state.value != VaultState.NotConfigured
    }

    override suspend fun create(pin: CharArray): VaultAttempt = withContext(dispatchers.default) {
        val copy = pin.copyOf()
        try {
            vault.setup(copy)
        } finally {
            copy.fill('\u0000')
        }
        unlock(pin)
    }

    override suspend fun unlock(pin: CharArray): VaultAttempt = withContext(dispatchers.default) {
        try {
            when (val result = vault.unlock(pin)) {
                is VaultUnlockResult.Unlocked -> {
                    session?.let(vault::lock)
                    session = result.session
                    VaultAttempt.Opened(result.session.profileId.value)
                }
                is VaultUnlockResult.Failed -> VaultAttempt.Refused(result.retryAfterMillis)
            }
        } finally {
            pin.fill('\u0000')
        }
    }

    override fun lock() {
        val open = session
        session = null
        vault.lock(open)
    }
}
