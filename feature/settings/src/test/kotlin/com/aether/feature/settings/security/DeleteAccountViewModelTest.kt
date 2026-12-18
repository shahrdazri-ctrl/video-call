package com.aether.feature.settings.security

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.twostep.RegistrationLockKey
import com.aether.core.sync.account.AccountDeletionOutcome
import com.aether.feature.settings.testing.MainDispatcherExtension
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MainDispatcherExtension::class)
class DeleteAccountViewModelTest {
    private class FakeTwoStep(private val phone: String?) : TwoStepVerificationGateway {
        override suspend fun setRegistrationLock(token: ByteArray?) = Unit

        override suspend fun accountPhoneNumber(): String? = phone
    }

    private class FakeDeletion(vararg outcomes: Any) : AccountDeletionGateway {
        private val queue = ArrayDeque(outcomes.toList())
        val tokens = mutableListOf<ByteArray?>()

        override suspend fun deleteAccount(registrationLock: ByteArray?): AccountDeletionOutcome {
            tokens += registrationLock?.copyOf()
            return when (val next = queue.removeFirst()) {
                is AccountDeletionOutcome -> next
                is IOException -> throw next
                else -> error("unexpected $next")
            }
        }
    }

    private val fast = Argon2Params(iterations = 1, memoryKiB = 64, parallelism = 1)
    private val clock = FakeClock()

    private fun pins(phone: String? = PHONE) = TwoStepPinManager(
        InMemorySecureBlobStore(),
        FakeTwoStep(phone),
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
        fast,
        lockParams = fast,
    )

    private fun DeleteAccountViewModel.toConfirm() {
        start()
        assertEquals(DeleteAccountStep.Explain, state.value.step)
        proceed()
        assertEquals(DeleteAccountStep.Confirm, state.value.step)
    }

    @Test
    fun `explain then confirm deletes without a PIN when none is set`() {
        val gateway = FakeDeletion(AccountDeletionOutcome.Deleted)
        val vm = DeleteAccountViewModel(gateway, pins())
        vm.toConfirm()
        assertEquals(false, vm.state.value.pinRequired)

        vm.confirm(null)

        assertEquals(DeleteAccountStep.Deleted, vm.state.value.step)
        assertNull(gateway.tokens.single())
    }

    @Test
    fun `cancel closes the flow before deletion starts`() {
        val gateway = FakeDeletion()
        val vm = DeleteAccountViewModel(gateway, pins())
        vm.start()
        vm.cancel()
        assertEquals(DeleteAccountUiState(), vm.state.value)
        vm.confirm(null)
        assertTrue(gateway.tokens.isEmpty())
    }

    @Test
    fun `with a PIN the lock token derived from it is sent, and a wrong PIN never reaches the server`() {
        val pins = pins()
        runBlocking { pins.enable("123456".toCharArray()) }
        val gateway = FakeDeletion(AccountDeletionOutcome.Deleted)
        val vm = DeleteAccountViewModel(gateway, pins)
        vm.toConfirm()
        assertTrue(vm.state.value.pinRequired)

        vm.confirm(null)
        assertEquals(DeleteAccountError.PinRequired, vm.state.value.error)
        vm.confirm("000000".toCharArray())
        assertEquals(DeleteAccountError.WrongPin(TwoStepPinManager.FREE_ATTEMPTS - 1), vm.state.value.error)
        assertEquals(DeleteAccountStep.Confirm, vm.state.value.step)
        assertTrue(gateway.tokens.isEmpty())

        val pin = "123456".toCharArray()
        vm.confirm(pin)
        assertEquals(DeleteAccountStep.Deleted, vm.state.value.step)
        assertArrayEquals(RegistrationLockKey.derive("123456".toCharArray(), PHONE, fast), gateway.tokens.single())
        assertTrue(pin.all { it == ' ' }, "the PIN is wiped after use")
    }

    @Test
    fun `a server-side lock without a local PIN asks for the PIN and retries with its token`() {
        val gateway = FakeDeletion(
            AccountDeletionOutcome.RegistrationLockRequired,
            AccountDeletionOutcome.RegistrationLockRequired,
            AccountDeletionOutcome.Deleted,
        )
        val vm = DeleteAccountViewModel(gateway, pins())
        vm.toConfirm()

        vm.confirm(null)
        val pinNeeded = DeleteAccountUiState(DeleteAccountStep.Confirm, pinRequired = true, error = DeleteAccountError.PinRequired)
        assertEquals(pinNeeded, vm.state.value)
        vm.confirm("111111".toCharArray())
        assertEquals(DeleteAccountError.PinRejected, vm.state.value.error)
        vm.confirm("654321".toCharArray())
        assertEquals(DeleteAccountStep.Deleted, vm.state.value.step)
        assertArrayEquals(RegistrationLockKey.derive("654321".toCharArray(), PHONE, fast), gateway.tokens.last())
    }

    @Test
    fun `network, throttle and companion failures return to the confirmation with an error`() {
        val gateway = FakeDeletion(IOException("offline"), AccountDeletionOutcome.RateLimited, AccountDeletionOutcome.NotPrimary)
        val vm = DeleteAccountViewModel(gateway, pins())
        vm.toConfirm()

        vm.confirm(null)
        assertEquals(DeleteAccountUiState(DeleteAccountStep.Confirm, error = DeleteAccountError.Network), vm.state.value)
        vm.confirm(null)
        assertEquals(DeleteAccountError.RateLimited, vm.state.value.error)
        vm.confirm(null)
        assertEquals(DeleteAccountError.NotPrimary, vm.state.value.error)
        assertEquals(3, gateway.tokens.size)
    }

    private companion object {
        const val PHONE = "+15550001234"
    }
}
