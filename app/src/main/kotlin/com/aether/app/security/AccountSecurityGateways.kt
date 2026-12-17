package com.aether.app.security

import com.aether.app.BuildConfig
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.sync.account.AccountPasskey
import com.aether.core.sync.account.HttpAccountApi
import com.aether.core.sync.account.PasskeyAttestation
import com.aether.core.sync.account.PasskeyCreationOptions
import com.aether.feature.settings.backup.BackupRelyingParty
import com.aether.feature.settings.security.PasskeyGateway
import com.aether.feature.settings.security.PasskeyRecord
import com.aether.feature.settings.security.TwoStepVerificationGateway
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Two-Step Verification registration lock on the gateway (`/v1/account/registration-lock`). */
@Singleton
class AccountTwoStepGateway @Inject constructor(
    private val api: HttpAccountApi,
    private val dispatchers: AetherDispatchers,
) : TwoStepVerificationGateway {
    override suspend fun setRegistrationLock(token: ByteArray?) = withContext(dispatchers.io) { api.setRegistrationLock(token) }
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

/** WebAuthn Level 3 JSON (as used by `androidx.credentials`) for passkey creation. */
internal object WebAuthnJson {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }
    private const val ES256 = -7
    private const val ED25519 = -8
    private const val TIMEOUT_MS = 120_000L

    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text.trimEnd('='))

    fun creationOptions(options: PasskeyCreationOptions): String = json.encodeToString(
        CreationOptions.serializer(),
        CreationOptions(
            challenge = encode(options.challenge),
            rp = RelyingParty(id = options.rpId, name = "Aether"),
            user = User(id = encode(options.userHandle), name = options.userId, displayName = "Aether"),
            pubKeyCredParams = listOf(CredParam(alg = ES256), CredParam(alg = ED25519)),
            timeout = TIMEOUT_MS,
            attestation = "none",
            authenticatorSelection = Selection(residentKey = "required", userVerification = "required"),
        ),
    )

    fun attestation(registrationResponseJson: String): PasskeyAttestation {
        val response = try {
            json.decodeFromString(RegistrationResponse.serializer(), registrationResponseJson)
        } catch (e: SerializationException) {
            throw IOException("malformed passkey registration response", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("malformed passkey registration response", e)
        }
        return PasskeyAttestation(
            credentialId = decode(response.rawId),
            clientDataJson = decode(response.response.clientDataJSON),
            attestationObject = decode(response.response.attestationObject),
        )
    }

    @Serializable
    class CreationOptions(
        val challenge: String,
        val rp: RelyingParty,
        val user: User,
        val pubKeyCredParams: List<CredParam>,
        val timeout: Long,
        val attestation: String,
        val authenticatorSelection: Selection,
    )

    @Serializable
    class RelyingParty(val id: String, val name: String)

    @Serializable
    class User(val id: String, val name: String, val displayName: String)

    @Serializable
    class CredParam(val type: String = "public-key", val alg: Int)

    @Serializable
    class Selection(val residentKey: String, val userVerification: String)

    @Serializable
    class RegistrationResponse(val rawId: String, val response: AttestationResponse)

    @Serializable
    class AttestationResponse(
        @SerialName("clientDataJSON") val clientDataJSON: String,
        val attestationObject: String,
    )
}
