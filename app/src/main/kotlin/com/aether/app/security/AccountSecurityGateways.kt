package com.aether.app.security

import com.aether.app.BuildConfig
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.sync.account.AccountManager
import com.aether.core.sync.account.AccountPasskey
import com.aether.core.sync.account.HttpAccountApi
import com.aether.core.sync.account.PasskeyCreationOptions
import com.aether.core.sync.account.WebAuthnJson
import com.aether.feature.settings.backup.BackupRelyingParty
import com.aether.feature.settings.security.PasskeyGateway
import com.aether.feature.settings.security.PasskeyRecord
import com.aether.feature.settings.security.TwoStepVerificationGateway
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Two-Step Verification registration lock on the gateway (`/v1/account/registration-lock`). */
@Singleton
class AccountTwoStepGateway @Inject constructor(
    private val api: HttpAccountApi,
    private val accounts: AccountManager,
    private val dispatchers: AetherDispatchers,
) : TwoStepVerificationGateway {
    override suspend fun setRegistrationLock(token: ByteArray?) = withContext(dispatchers.io) { api.setRegistrationLock(token) }

    override suspend fun accountPhoneNumber(): String? = accounts.phoneNumber()
}

/** WebAuthn relying party of the account (and of the backup PRF passkeys): the gateway's configured RP ID. */
@Singleton
class BuildConfigRelyingParty @Inject constructor() : BackupRelyingParty {
    override val rpId: String = BuildConfig.AETHER_RP_ID
}

/**
 * Account passkeys live on the gateway. The list is refreshed from the server whenever someone starts observing it
 * and after every change; registration builds the WebAuthn creation options from the server challenge and returns
 * the authenticator's attestation for server-side verification.
 */
@Singleton
class AccountPasskeyGateway @Inject constructor(
    private val api: HttpAccountApi,
    private val dispatchers: AetherDispatchers,
) : PasskeyGateway {
    private val records = MutableStateFlow<List<PasskeyRecord>>(emptyList())
    private val pending = Mutex()
    private var options: PasskeyCreationOptions? = null

    override val passkeys: Flow<List<PasskeyRecord>> = records.asStateFlow().onStart { refresh() }

    override suspend fun registrationOptionsJson(): String = withContext(dispatchers.io) {
        val fresh = api.startPasskeyAdd()
        pending.withLock { options = fresh }
        WebAuthnJson.creationOptions(fresh)
    }

    override suspend fun completeRegistration(registrationResponseJson: String) = withContext(dispatchers.io) {
        val started = pending.withLock { options.also { options = null } } ?: throw IOException("no passkey registration in progress")
        api.finishPasskeyAdd(started.challenge, WebAuthnJson.attestation(registrationResponseJson))
        refresh()
    }

    override suspend fun revoke(credentialId: String) = withContext(dispatchers.io) {
        api.removePasskey(WebAuthnJson.decode(credentialId))
        refresh()
    }

    private suspend fun refresh() {
        records.value = withContext(dispatchers.io) { api.listPasskeys() }.map(::toRecord)
    }

    private fun toRecord(passkey: AccountPasskey): PasskeyRecord {
        val id = WebAuthnJson.encode(passkey.credentialId)
        return PasskeyRecord(
            credentialId = id,
            label = id.take(LABEL_CHARS),
            createdAtMillis = epochMillis(passkey.createdAtIso) ?: 0L,
            lastUsedAtMillis = passkey.lastUsedAtIso?.let(::epochMillis),
        )
    }

    private fun epochMillis(iso: String): Long? = try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

    private companion object {
        const val LABEL_CHARS = 8
    }
}
