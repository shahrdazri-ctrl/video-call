package com.aether.feature.auth.link

import androidx.lifecycle.SavedStateHandle
import com.aether.core.crypto.MalformedDataException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkDeviceViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private class FakeFlow : LinkFlow {
        val scanned = mutableListOf<String>()
        var qrs = 0
        var confirmed = 0
        var approveError: Exception? = null
        var code = CompletableDeferred<String?>()

        override suspend fun approve(qr: String): String {
            scanned += qr
            approveError?.let { throw it }
            return "123456"
        }

        override fun newCompanionQr() = "aether-link:qr${++qrs}"

        override suspend fun awaitCode(): String? = code.await()

        override suspend fun confirm() {
            confirmed++
        }
    }

    private val flow = FakeFlow()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun primary() = LinkDeviceViewModel(flow, SavedStateHandle(mapOf("fromSettings" to true)))

    @Test
    fun `the primary approves one scan and shows the verification code`() = runTest(dispatcher) {
        val vm = primary()
        assertEquals(LinkStep.Scanning, vm.state.value.step)
        assertTrue(vm.onScanned("aether-link:abc"))
        assertTrue(vm.onScanned("aether-link:second"))
        advanceUntilIdle()
        assertEquals(listOf("aether-link:abc"), flow.scanned)
        assertEquals(LinkStep.Approved("123456"), vm.state.value.step)
    }

    @Test
    fun `foreign codes and network errors fail and can be retried`() = runTest(dispatcher) {
        val vm = primary()
        flow.approveError = MalformedDataException("not a link QR code")
        vm.onScanned("https://example.org")
        advanceUntilIdle()
        assertEquals(LinkStep.Failed(LinkFailure.NotALinkCode), vm.state.value.step)
        vm.onRetry()
        flow.approveError = IOException("offline")
        vm.onScanned("aether-link:abc")
        advanceUntilIdle()
        assertEquals(LinkStep.Failed(LinkFailure.Network), vm.state.value.step)
    }

    @Test
    fun `the companion shows its QR, then registers only after the codes are confirmed`() = runTest(dispatcher) {
        val vm = LinkDeviceViewModel(flow, SavedStateHandle())
        assertEquals(LinkStep.ShowQr("aether-link:qr1"), vm.state.value.step)
        vm.onConfirm()
        assertEquals(0, flow.confirmed)
        flow.code.complete("654321")
        advanceUntilIdle()
        assertEquals(LinkStep.Confirm("654321"), vm.state.value.step)
        vm.onConfirm()
        advanceUntilIdle()
        assertEquals(1, flow.confirmed)
        assertEquals(LinkStep.Linked, vm.state.value.step)
    }

    @Test
    fun `a mismatch registers nothing and an expired code offers a fresh QR`() = runTest(dispatcher) {
        val vm = LinkDeviceViewModel(flow, SavedStateHandle())
        flow.code.complete("654321")
        advanceUntilIdle()
        vm.onMismatch()
        assertEquals(LinkStep.Failed(LinkFailure.Rejected), vm.state.value.step)
        assertEquals(0, flow.confirmed)

        flow.code = CompletableDeferred<String?>().apply { complete(null) }
        vm.onRetry()
        assertEquals(LinkStep.ShowQr("aether-link:qr2"), vm.state.value.step)
        advanceUntilIdle()
        assertEquals(LinkStep.Failed(LinkFailure.Expired), vm.state.value.step)
    }
}
