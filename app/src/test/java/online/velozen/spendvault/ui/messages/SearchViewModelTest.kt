package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.messaging.ContactInfo
import online.velozen.spendvault.messaging.MessageCategory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FakeStore()
    private val contacts = FakeContacts(book = listOf(ContactInfo("Hari", "9000000001")))

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        store.conversations.value = listOf(
            conv(1, address = "VM-HDFCBK", name = "HDFC Bank", category = MessageCategory.TRANSACTIONS),
            conv(2, address = "+919000000001", name = "Hari", category = MessageCategory.PERSONAL),
            conv(3, address = "+919000000003", name = "Blocked guy", blocked = true),
        )
        store.searchResults = listOf(
            msg(10, threadId = 1, body = "Rs 500 debited at hari stores", category = MessageCategory.TRANSACTIONS),
            msg(11, threadId = 2, body = "see you, hari here", category = MessageCategory.PERSONAL),
            msg(12, threadId = 3, body = "hari spam", category = MessageCategory.PERSONAL),
        )
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun settle() { dispatcher.scheduler.advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1); dispatcher.scheduler.runCurrent() }

    @Test fun blankQuery_isEmpty() = runTest(dispatcher) {
        val vm = SearchViewModel(store, contacts)
        settle()
        assertTrue(vm.state.value.isEmpty)
    }

    @Test fun query_findsConversationsMessagesContacts_skipsBlocked() = runTest(dispatcher) {
        val vm = SearchViewModel(store, contacts)
        vm.onQueryChange("hari")
        settle()
        val s = vm.state.value
        assertEquals(listOf(2L), s.conversations.map { it.threadId })
        assertEquals(listOf(10L, 11L), s.messages.map { it.message.id })
        assertEquals("HDFC Bank", s.messages.first().threadTitle)
        assertEquals(listOf("Hari"), s.contacts.map { it.name })
    }

    @Test fun categoryFilter_narrowsAndDropsContacts() = runTest(dispatcher) {
        val vm = SearchViewModel(store, contacts)
        vm.onQueryChange("hari")
        vm.setCategory(MessageCategory.TRANSACTIONS)
        settle()
        val s = vm.state.value
        assertEquals(listOf(10L), s.messages.map { it.message.id })
        assertTrue(s.conversations.isEmpty())
        assertTrue(s.contacts.isEmpty())
    }

    @Test fun typing_isDebounced() = runTest(dispatcher) {
        val vm = SearchViewModel(store, contacts)
        vm.onQueryChange("ha")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS / 2)
        runCurrent()
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("ha", vm.state.value.query)
        vm.onQueryChange("hari")
        settle()
        assertEquals(2, vm.state.value.messages.size)
    }
}
