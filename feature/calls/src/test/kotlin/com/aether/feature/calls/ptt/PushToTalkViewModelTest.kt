package com.aether.feature.calls.ptt

import com.aether.core.webrtc.ptt.PttUiState
import com.aether.feature.calls.engine.CallTarget
import com.aether.feature.calls.testing.FakePttEngine
import com.aether.feature.calls.testing.FakeTargets
import com.aether.feature.calls.testing.MainDispatcherExtension
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class PushToTalkViewModelTest {
    @JvmField
    @RegisterExtension
    val main = MainDispatcherExtension()

    private val engine = FakePttEngine()
    private val group = CallTarget.Group(ByteArray(16) { 3 }, "Crew", "Me")

    @Test
    fun joinsTheChatRoomAndMapsFloorStates() = runTest(main.dispatcher) {
        val vm = PushToTalkViewModel(engine, FakeTargets(mapOf("chat" to group), mapOf("bb:2" to "Bea")))
        backgroundScope.launch { vm.state.collect {} }
        vm.join("chat")
        vm.join("chat")
        runCurrent()
        assertEquals(1, engine.calls.count { it.startsWith("join:") })
        assertEquals(PttPhase.JOINING, vm.state.value.phase)
        engine.state.value = PttUiState(connected = true)
        runCurrent()
        assertEquals(PttPhase.IDLE, vm.state.value.phase)
        engine.state.value = PttUiState(connected = true, talkerId = "bb:2")
        runCurrent()
        assertEquals(PttPhase.REMOTE_TALKING, vm.state.value.phase)
        assertEquals("Bea", vm.state.value.talkerName)
        engine.state.value = PttUiState(connected = true, talkerId = "bb:2", busy = true)
        runCurrent()
        assertTrue(vm.state.value.busy)
        engine.state.value = PttUiState(connected = true, talkerId = "aa:1", localTalking = true)
        runCurrent()
        assertEquals(PttPhase.LOCAL_TALKING, vm.state.value.phase)
        vm.press()
        vm.release()
        assertEquals(listOf("press", "release"), engine.calls.drop(1))
    }

    @Test
    fun aChatWithoutARoomIsUnavailable() = runTest(main.dispatcher) {
        val vm = PushToTalkViewModel(engine, FakeTargets())
        backgroundScope.launch { vm.state.collect {} }
        vm.join("nope")
        runCurrent()
        assertEquals(PttPhase.UNAVAILABLE, vm.state.value.phase)
        assertTrue(engine.calls.isEmpty())
    }
}
