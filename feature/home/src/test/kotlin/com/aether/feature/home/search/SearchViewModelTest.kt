package com.aether.feature.home.search

import androidx.lifecycle.SavedStateHandle
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.feature.home.model.PreviewKind
import kotlinx.collections.immutable.persistentListOf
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val requests = mutableListOf<SearchRequest>()
    private var gate: CompletableDeferred<Unit>? = null
    private val search = object : GlobalSearch {
        override suspend fun search(request: SearchRequest): SearchResults {
            requests += request
            gate?.await()
            val hit = MessageResultUi(
                "m-${request.text}",
                "c1",
                "Ada",
                null,
                request.text,
                persistentListOf(0 until 1),
                PreviewKind.Text,
                "14:50",
            )
            val person = PersonResultUi("ada", "Ada", "ada", AvatarUiModel("ada", "Ada"), "c1")
            return SearchResults(people = listOf(person), messages = listOf(hit))
        }

        override suspend fun scopeTitle(chatId: String) = "Design crew".takeIf { chatId == "c9" }
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `typing coalesces keystrokes and shows the latest results`() = runTest(dispatcher) {
        val vm = SearchViewModel(search, SavedStateHandle())
        advanceUntilIdle()
        assertTrue(vm.state.value.idle)
        "tea".forEachIndexed { i, _ -> vm.onQuery("tea".take(i + 1)) }
        advanceUntilIdle()
        assertEquals(listOf(SearchRequest("tea", null, null)), requests)
        assertEquals(listOf("m-tea"), vm.state.value.messages.map { it.id })
        assertEquals(1, vm.state.value.people.size)
        assertFalse(vm.state.value.searching)

        vm.onQuery("")
        advanceUntilIdle()
        assertTrue(vm.state.value.idle)
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test
    fun `a newer query cancels the one in flight`() = runTest(dispatcher) {
        val vm = SearchViewModel(search, SavedStateHandle())
        gate = CompletableDeferred()
        vm.onQuery("slow")
        advanceUntilIdle()
        assertTrue(vm.state.value.searching)
        gate = null
        vm.onQuery("fast")
        advanceUntilIdle()
        assertEquals(listOf("m-fast"), vm.state.value.messages.map { it.id })
        assertFalse(vm.state.value.searching)
    }

    @Test
    fun `chips toggle, scope comes from the route and the query survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf("chatId" to "c9"))
        val vm = SearchViewModel(search, handle)
        advanceUntilIdle()
        assertEquals("Design crew", vm.state.value.scopedTitle)
        vm.onFilter(SearchFilter.Photos)
        advanceUntilIdle()
        assertEquals(SearchRequest("", SearchFilter.Photos, "c9"), requests.last())
        assertFalse(vm.state.value.idle)
        vm.onFilter(SearchFilter.Photos)
        advanceUntilIdle()
        assertNull(vm.state.value.filter)
        vm.onQuery("kettle")
        advanceUntilIdle()
        assertEquals("kettle", handle.get<String>("search.query"))
        val restored = SearchViewModel(search, handle)
        assertEquals("kettle", restored.state.value.query)
    }
}
