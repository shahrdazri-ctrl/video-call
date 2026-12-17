package com.aether.feature.home

import com.aether.feature.home.data.HomeData
import com.aether.feature.home.data.HomeRepository
import com.aether.feature.home.testing.HomeSamples
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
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
class HomeViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val data = MutableStateFlow<HomeData?>(null)
    private val repository = object : HomeRepository {
        override fun observeHome(): Flow<HomeData> = data.filterNotNull()
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `pinned chats are split out and the list follows the repository`() = runTest(dispatcher) {
        val vm = HomeViewModel(repository)
        backgroundScope.launch { vm.state.collect {} }
        assertTrue(vm.state.value.loading)
        assertFalse(vm.state.value.isEmpty)

        val rows = listOf(HomeSamples.ada, HomeSamples.grace, HomeSamples.design)
        data.value = HomeData(rows, emptyList(), archivedCount = 2, totalUnread = 15)
        assertEquals(listOf("c-ada", "c-design"), vm.state.value.pinned.map { it.id })
        assertEquals(listOf("c-grace"), vm.state.value.chats.map { it.id })
        assertEquals(2, vm.state.value.archivedCount)
        assertEquals(15, vm.state.value.totalUnread)

        data.value = HomeData(emptyList(), emptyList(), 0, 0)
        assertTrue(vm.state.value.isEmpty)
    }
}
