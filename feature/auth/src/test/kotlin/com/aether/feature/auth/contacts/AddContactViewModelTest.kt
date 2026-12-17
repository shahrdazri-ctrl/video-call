package com.aether.feature.auth.contacts

import com.aether.core.sync.discovery.ContactLink
import com.aether.feature.auth.testing.ContactSamples
import com.aether.feature.auth.testing.FakeContactsRepository
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
class AddContactViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = FakeContactsRepository()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun test(block: suspend TestScope.(AddContactViewModel) -> Unit) = runTest(dispatcher) {
        val vm = AddContactViewModel(repository)
        val collector = backgroundScope.launch { vm.state.collect {} }
        block(vm)
        collector.cancel()
    }

    @Test
    fun `discovery runs only after the permission grant and the list follows the database`() = test { vm ->
        repository.onAether += ContactSamples.ada
        assertEquals(ContactLink(FakeContactsRepository.SELF_ID, "ada_l").encode(), vm.state.value.selfCode)

        vm.onContactsPermission(false)
        assertEquals(DiscoveryStatus.PermissionDenied, vm.state.value.discovery)
        assertEquals(0, repository.discoveries)

        val gate = CompletableDeferred<Unit>()
        repository.discoveryGate = gate
        vm.onContactsPermission(true)
        assertEquals(DiscoveryStatus.Running, vm.state.value.discovery)
        vm.onContactsPermission(true)
        assertEquals(1, repository.discoveries)
        gate.complete(Unit)
        assertEquals(DiscoveryStatus.Done(checked = 42, found = 1), vm.state.value.discovery)
        assertEquals(listOf(ContactSamples.ada), vm.state.value.contacts)
    }

    @Test
    fun `offline discovery reports a failure`() = test { vm ->
        repository.discoveryFailure = IOException("offline")
        vm.onContactsPermission(true)
        assertEquals(DiscoveryStatus.Failed, vm.state.value.discovery)
    }

    @Test
    fun `usernames are validated, looked up and cleared once added`() = test { vm ->
        repository.usernames["grace"] = ContactSamples.grace.id
        vm.onUsernameChanged("x")
        assertFalse(vm.state.value.canAddUsername)
        vm.addUsername()
        assertEquals(AddStatus.Idle, vm.state.value.addStatus)

        vm.onUsernameChanged("@nobody")
        vm.addUsername()
        assertEquals(AddStatus.NotFound, vm.state.value.addStatus)
        assertEquals("@nobody", vm.state.value.username)

        vm.onUsernameChanged("@Grace")
        assertTrue(vm.state.value.canAddUsername)
        vm.addUsername()
        assertEquals(AddStatus.Added, vm.state.value.addStatus)
        assertEquals("", vm.state.value.username)
        assertEquals(listOf(ContactSamples.grace.id), vm.state.value.contacts.map { it.id })
    }

    @Test
    fun `scanning accepts only Aether contact codes`() = test { vm ->
        vm.setScanning(true)
        assertFalse(vm.onScanned("https://example.com"))
        assertEquals(AddStatus.InvalidCode, vm.state.value.addStatus)
        assertTrue(vm.state.value.scanning)

        val link = ContactLink(ContactSamples.ada.id, "ada_l")
        assertTrue(vm.onScanned(link.encode()))
        assertFalse(vm.state.value.scanning)
        assertEquals(listOf(link), repository.links)
        assertEquals(AddStatus.Added, vm.state.value.addStatus)
    }
}
