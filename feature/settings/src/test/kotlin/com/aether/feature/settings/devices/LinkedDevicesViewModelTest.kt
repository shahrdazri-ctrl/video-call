package com.aether.feature.settings.devices

import com.aether.core.common.time.FakeClock
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.model.DevicePlatform
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkedDevicesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FakeClock(Instant.parse("2026-12-17T15:00:00Z").toEpochMilli())
    private val now = Instant.ofEpochMilli(clock.nowMillis())

    private inner class FakeGateway : LinkedDevicesGateway {
        override val devices = MutableStateFlow(
            listOf(
                DeviceEntity("me", 1, "Pixel", DevicePlatform.ANDROID, 1, isCurrentDevice = true, linkedAt = now),
                DeviceEntity("me", 2, "Tablet", DevicePlatform.ANDROID, 2, linkedAt = now, lastActiveAt = now, lastLocationHint = "Lisbon"),
                DeviceEntity("me", 3, "Old laptop", DevicePlatform.DESKTOP, 3, linkedAt = now, revokedAt = now),
            ),
        )
        override val isPrimary = MutableStateFlow(true)
        var refreshes = 0
        var fail = false
        val revoked = mutableListOf<Int>()

        override suspend fun refresh() {
            refreshes++
            if (fail) throw IOException("offline")
        }

        override suspend fun revoke(deviceId: Int) {
            if (fail) throw IOException("offline")
            revoked += deviceId
            devices.value = devices.value.map { if (it.deviceId == deviceId) it.copy(revokedAt = now) else it }
        }
    }

    private val gateway = FakeGateway()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `opening refreshes from the gateway and lists live devices from Room`() = runTest(dispatcher) {
        val vm = LinkedDevicesViewModel(gateway, clock)
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(1, gateway.refreshes)
        assertEquals(listOf(1, 2), state.devices.map { it.deviceId })
        assertEquals("Lisbon", state.devices[1].city)
        assertTrue(state.isPrimary)
        assertFalse(state.refreshing)
        assertFalse(state.offline)
    }

    @Test
    fun `one tap logs a companion out`() = runTest(dispatcher) {
        val vm = LinkedDevicesViewModel(gateway, clock)
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        vm.logOut(2)
        vm.logOut(2)
        advanceUntilIdle()
        assertEquals(listOf(2), gateway.revoked)
        assertEquals(listOf(1), vm.state.value.devices.map { it.deviceId })
    }

    @Test
    fun `offline keeps the last known list and says so`() = runTest(dispatcher) {
        gateway.fail = true
        val vm = LinkedDevicesViewModel(gateway, clock)
        backgroundScope.launch { vm.state.collect {} }
        advanceUntilIdle()
        assertTrue(vm.state.value.offline)
        assertEquals(2, vm.state.value.devices.size)
        vm.logOut(2)
        advanceUntilIdle()
        assertEquals(2, vm.state.value.devices.size)
        gateway.fail = false
        vm.refresh()
        advanceUntilIdle()
        assertFalse(vm.state.value.offline)
    }
}
