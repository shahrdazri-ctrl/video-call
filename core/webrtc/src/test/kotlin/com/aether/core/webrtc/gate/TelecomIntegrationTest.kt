package com.aether.core.webrtc.gate

import android.Manifest
import android.app.Application
import android.content.Context
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.test.core.app.ApplicationProvider
import com.aether.core.webrtc.telecom.AetherConnection
import com.aether.core.webrtc.telecom.AetherConnectionService
import com.aether.core.webrtc.telecom.PhoneAccountRegistrar
import com.aether.core.webrtc.telecom.TelecomAudioEndpoint
import com.aether.core.webrtc.telecom.TelecomCallEvents
import com.aether.core.webrtc.telecom.TelecomCallInfo
import com.aether.core.webrtc.telecom.TelecomCallPlacer
import com.aether.core.webrtc.telecom.TelecomCallRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Phase 160 (Epoch 8 gate): Telecom integration from placement to teardown. The self-managed phone account is
 * registered, a call is handed to Telecom by [TelecomCallPlacer], Telecom's request (as Robolectric records it) is turned
 * into an [AetherConnection] the way [AetherConnectionService] does, and system actions reach the call layer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TelecomIntegrationTest {
    private class Events : TelecomCallEvents {
        val log = mutableListOf<String>()
        override fun onAnswer(callId: String, withVideo: Boolean) {
            log += "answer:$callId:$withVideo"
        }
        override fun onReject(callId: String) {
            log += "reject:$callId"
        }
        override fun onDisconnect(callId: String) {
            log += "disconnect:$callId"
        }
        override fun onHold(callId: String, held: Boolean) {
            log += "hold:$callId:$held"
        }
        override fun onMuteRequested(callId: String, muted: Boolean) {
            log += "mute:$callId:$muted"
        }
        override fun onAudioEndpoint(callId: String, endpoint: TelecomAudioEndpoint) {
            log += "endpoint:$callId"
        }
        override fun onShowIncomingCallUi(callId: String) {
            log += "showUi:$callId"
        }
        override fun onSilence(callId: String) {
            log += "silence:$callId"
        }
        override fun onTelecomFailure(callId: String, incoming: Boolean) {
            log += "failure:$callId:$incoming"
        }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val registrar = PhoneAccountRegistrar(context)
    private val registry = TelecomCallRegistry()
    private val events = Events().also { registry.events = it }
    private val placer = TelecomCallPlacer(context, registrar, registry)

    @Before
    fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.MANAGE_OWN_CALLS)
        shadowOf(telecom).setIsOutgoingCallPermitted(true)
    }

    @Test
    fun `self-managed video account is registered once and idempotently`() {
        assertTrue(registrar.ensureRegistered("Aether"))
        assertTrue(registrar.ensureRegistered("Aether"))
        val account = telecom.getPhoneAccount(registrar.handle)
        assertNotNull(account)
        assertTrue(account.hasCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED))
        assertTrue(account.hasCapabilities(PhoneAccount.CAPABILITY_VIDEO_CALLING))
        assertTrue(account.supportsUriScheme(PhoneAccountRegistrar.URI_SCHEME))
    }

    @Test
    fun `outgoing video call is placed, dialed, connected and torn down`() {
        registrar.ensureRegistered("Aether")
        val info = TelecomCallInfo("call-1", "peer-1", "Alex", video = true, incoming = false)
        assertTrue(placer.placeOutgoing(info))

        val record = shadowOf(telecom).onlyOutgoingCall
        assertEquals(PhoneAccountRegistrar.URI_SCHEME, record.address.scheme)
        assertEquals("peer-1", record.address.schemeSpecificPart)
        assertEquals(VideoProfile.STATE_BIDIRECTIONAL, record.extras.getInt(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE))

        val request = ConnectionRequest(registrar.handle, record.address, record.extras)
        val connection = AetherConnectionService.connectionFor(registry, request, incoming = false)
        assertTrue(connection is AetherConnection)
        assertEquals(Connection.STATE_DIALING, connection.state)
        assertEquals(setOf("call-1"), registry.activeCallIds)

        connection.setActive()
        connection.onHold()
        connection.onUnhold()
        connection.onDisconnect()
        (connection as AetherConnection).markDisconnected(DisconnectCause.LOCAL)
        assertEquals(listOf("hold:call-1:true", "hold:call-1:false", "disconnect:call-1"), events.log)
        assertNull(registry.connection("call-1"))
        assertTrue(registry.activeCallIds.isEmpty())
    }

    @Test
    fun `incoming audio call rings and an audio-only answer never turns on video`() {
        registrar.ensureRegistered("Aether")
        val info = TelecomCallInfo("call-2", "peer-2", "Sam", video = false, incoming = true)
        registry.prepare(info)
        val extras = android.os.Bundle().apply { putString(TelecomCallPlacer.EXTRA_CALL_ID, "call-2") }
        val connection = AetherConnectionService.connectionFor(
            registry,
            ConnectionRequest(registrar.handle, null, extras),
            incoming = true,
        )
        assertEquals(Connection.STATE_RINGING, connection.state)
        connection.onShowIncomingCallUi()
        connection.onAnswer(VideoProfile.STATE_BIDIRECTIONAL)
        assertEquals(listOf("showUi:call-2", "answer:call-2:false"), events.log)
    }

    @Test
    fun `unknown or missing call ids fail closed and failures reach the call layer`() {
        val unknown = android.os.Bundle().apply { putString(TelecomCallPlacer.EXTRA_CALL_ID, "ghost") }
        val failed = AetherConnectionService.connectionFor(registry, ConnectionRequest(registrar.handle, null, unknown), incoming = true)
        assertEquals(Connection.STATE_DISCONNECTED, failed.state)
        assertEquals(DisconnectCause.ERROR, failed.disconnectCause.code)
        val none = AetherConnectionService.connectionFor(registry, null, incoming = false)
        assertEquals(Connection.STATE_DISCONNECTED, none.state)
        assertTrue(registry.activeCallIds.isEmpty())

        AetherConnectionService.reportFailure(registry, ConnectionRequest(registrar.handle, null, unknown), incoming = false)
        assertEquals(listOf("failure:ghost:false"), events.log)
    }

    @Test
    fun `placement is refused without MANAGE_OWN_CALLS or when telecom forbids outgoing calls`() {
        registrar.ensureRegistered("Aether")
        shadowOf(telecom).setIsOutgoingCallPermitted(false)
        assertFalse(placer.placeOutgoing(TelecomCallInfo("call-3", "peer-3", "Kim", video = false, incoming = false)))
        assertTrue(shadowOf(telecom).allOutgoingCalls.isEmpty())

        shadowOf(telecom).setIsOutgoingCallPermitted(true)
        shadowOf(context as Application).denyPermissions(Manifest.permission.MANAGE_OWN_CALLS)
        assertFalse(placer.placeOutgoing(TelecomCallInfo("call-4", "peer-4", "Lee", video = false, incoming = false)))
        assertTrue(shadowOf(telecom).allOutgoingCalls.isEmpty())
    }
}
