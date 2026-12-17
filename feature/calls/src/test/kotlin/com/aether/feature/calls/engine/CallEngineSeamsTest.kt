package com.aether.feature.calls.engine

import android.Manifest
import android.media.AudioDeviceInfo
import com.aether.core.common.toHex
import com.aether.core.webrtc.audio.AudioRoute
import com.aether.feature.calls.active.CallPermissions
import com.aether.feature.calls.testing.PeerId
import com.aether.feature.calls.testing.SelfId
import com.aether.feature.calls.watch.WatchMediaIds
import java.io.ByteArrayInputStream
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CallEngineSeamsTest {
    @Test
    fun directPushToTalkRoomIsTheSameFromBothEnds() {
        val ours = CallRoomIds.directRoom(SelfId, PeerId)
        val theirs = CallRoomIds.directRoom(PeerId, SelfId)
        assertArrayEquals(ours, theirs)
        assertEquals(16, ours.size)
        assertNotEquals(ours.toHex(), CallRoomIds.directRoom(SelfId, SelfId).toHex())
    }

    @Test
    fun userIdsParseFromHexAndUlidForms() {
        assertArrayEquals(PeerId, CallRoomIds.userBytes(PeerId.toHex()))
        assertEquals(16, CallRoomIds.userBytes("01ARZ3NDEKTSV4RRFFQ69G5FAV")?.size)
        assertNull(CallRoomIds.userBytes("not-an-id"))
    }

    @Test
    fun spatialAudioNeedsStereoHeadphones() {
        val route = HeadphoneMonitor.routeOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertEquals(AudioRoute.BLUETOOTH, route)
        assertTrue(HeadphoneMonitor.headphones(listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)))
        assertTrue(HeadphoneMonitor.headphones(listOf(AudioDeviceInfo.TYPE_USB_HEADSET)))
        assertFalse(HeadphoneMonitor.headphones(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)))
    }

    @Test
    fun cameraRefusalDegradesVideoToVoiceButMicRefusalStopsTheCall() {
        val mic = Manifest.permission.RECORD_AUDIO
        val cam = Manifest.permission.CAMERA
        assertEquals(true, CallPermissions.outcome(true, mapOf(mic to true, cam to true), emptySet()))
        assertEquals(false, CallPermissions.outcome(true, mapOf(mic to true, cam to false), emptySet()))
        assertEquals(false, CallPermissions.outcome(false, emptyMap(), setOf(mic)))
        assertNull(CallPermissions.outcome(true, mapOf(mic to false, cam to true), emptySet()))
        assertEquals(listOf(mic, cam), CallPermissions.required(video = true))
    }

    @Test
    fun watchMediaIdDependsOnlyOnContent() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val a = WatchMediaIds.of(ByteArrayInputStream(bytes))
        val b = WatchMediaIds.of(ByteArrayInputStream(bytes.copyOf()))
        bytes[100_000] = 0x7f
        val c = WatchMediaIds.of(ByteArrayInputStream(bytes))
        assertEquals(a, b)
        assertNotEquals(a, c)
    }
}
