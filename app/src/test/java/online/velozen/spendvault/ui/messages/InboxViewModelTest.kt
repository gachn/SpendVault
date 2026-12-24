package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.messaging.MessageCategory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FakeStore()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun seed() {
        store.conversations.value = listOf(
            conv(1, category = MessageCategory.PERSONAL, unread = 2, at = 100),
            conv(2, category = MessageCategory.TRANSACTIONS, unread = 1, at = 300),
            conv(3, category = MessageCategory.SPAM, unread = 1, at = 400),
            conv(4, category = null, at = 50, pinned = true),
            conv(5, category = MessageCategory.OFFERS, archived = true, at = 500),
            conv(6, category = MessageCategory.PERSONAL, blocked = true, at = 600),
        )
    }

    @Test fun allTab_hidesSpamArchivedBlocked_pinnedFirstThenNewest() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        assertEquals(listOf(4L, 2L, 1L), vm.state.value.rows.map { it.threadId })
        assertTrue(vm.state.value.loaded)
    }

    @Test fun personalTab_includesUnclassified() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        vm.selectTab(InboxTab.PERSONAL)
        runCurrent()
        assertEquals(listOf(4L, 1L), vm.state.value.rows.map { it.threadId })
    }

    @Test fun spamTab_showsOnlySpam() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        vm.selectTab(InboxTab.SPAM)
        runCurrent()
        assertEquals(listOf(3L), vm.state.value.rows.map { it.threadId })
    }

    @Test fun tabCounts_countUnreadConversationsPerTab() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        val counts = vm.state.value.tabs.associate { it.tab to it.unread }
        assertEquals(2, counts[InboxTab.ALL])
        assertEquals(1, counts[InboxTab.PERSONAL])
        assertEquals(1, counts[InboxTab.TRANSACTIONS])
        assertEquals(1, counts[InboxTab.SPAM])
        assertEquals(0, counts[InboxTab.OFFERS])
    }

    @Test fun archivedFolder_listsArchivedOnly() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store, InboxFolder.ARCHIVED)
        runCurrent()
        assertEquals(listOf(5L), vm.state.value.rows.map { it.threadId })
    }

    @Test fun spamBlockedFolder_splitsSections() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store, InboxFolder.SPAM_BLOCKED)
        runCurrent()
        assertEquals(listOf(3L), vm.state.value.rows.map { it.threadId })
        assertEquals(listOf(6L), vm.state.value.blockedRows.map { it.threadId })
    }

    @Test fun threadActions_reachStore() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        vm.setPinned(1, true)
        vm.setMuted(1, true)
        vm.setArchived(2, true)
        vm.markRead(1)
        vm.markUnread(4)
        runCurrent()
        assertEquals(listOf("pin 1 true", "mute 1 true", "archive 2 true", "read 1", "unread 4"), store.calls)
        assertFalse(vm.state.value.rows.any { it.threadId == 2L })
    }

    @Test fun unreadOnly_combinesWithTab() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        vm.setUnreadOnly(true)
        runCurrent()
        assertEquals(listOf(2L, 1L), vm.state.value.rows.map { it.threadId })
        vm.selectTab(InboxTab.PERSONAL)
        runCurrent()
        assertEquals(listOf(1L), vm.state.value.rows.map { it.threadId })
        vm.setUnreadOnly(false)
        runCurrent()
        assertEquals(listOf(4L, 1L), vm.state.value.rows.map { it.threadId })
    }

    @Test fun markAllRead_marksUnreadOfCurrentTabOnly() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        assertEquals(2, vm.state.value.unreadInView)
        vm.markAllRead()
        runCurrent()
        // Spam (3) is outside the All tab and stays unread.
        assertEquals(setOf("read 1", "read 2"), store.calls.toSet())
        assertEquals(0, vm.state.value.unreadInView)
    }

    @Test fun notSpam_movesSenderToPersonal() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store, InboxFolder.SPAM_BLOCKED)
        runCurrent()
        vm.notSpam(vm.state.value.rows.single())
        runCurrent()
        assertEquals("move 3 +91987654323 ${MessageCategory.PERSONAL}", store.calls.single())
        assertTrue(vm.state.value.rows.isEmpty())
    }

    @Test fun delete_hidesImmediately_deletesAfterUndoWindow() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        vm.requestDelete(1)
        runCurrent()
        assertEquals(1L, vm.state.value.pendingDeleteThreadId)
        assertFalse(vm.state.value.rows.any { it.threadId == 1L })
        assertTrue(store.calls.isEmpty())

        advanceTimeBy(InboxViewModel.UNDO_WINDOW_MS + 1)
        runCurrent()
        assertEquals(listOf("delete 1"), store.calls)
        assertNull(vm.state.value.pendingDeleteThreadId)
    }

    @Test fun undo_restoresRowAndSkipsDelete() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        vm.requestDelete(1)
        runCurrent()
        vm.undoDelete()
        advanceTimeBy(InboxViewModel.UNDO_WINDOW_MS + 1)
        runCurrent()
        assertTrue(store.calls.isEmpty())
        assertTrue(vm.state.value.rows.any { it.threadId == 1L })
    }

    @Test fun otpCode_highlightedInEveryTab() = runTest(dispatcher) {
        store.conversations.value = listOf(
            conv(1, address = "VM-HDFCBK", category = MessageCategory.OTP).copy(snippet = "482913 is your OTP for login."),
            conv(2, category = MessageCategory.PERSONAL).copy(snippet = "482913 is your OTP for login."),
        )
        val vm = InboxViewModel(store, otpDispatcher = dispatcher)
        runCurrent()
        assertEquals(mapOf(1L to "482913", 2L to null), vm.state.value.rows.associate { it.threadId to it.otpCode })
        vm.selectTab(InboxTab.OTP)
        runCurrent()
        assertEquals("482913", vm.state.value.rows.single().otpCode)
    }

    @Test fun toRow_takesTheJoinedCode() {
        val c = ConversationWithTxn(conv(1), null, null, null, otpId = 5, otpCode = "482913")
        assertEquals("482913", InboxFilter.toRow(c).otpCode)
        assertNull(InboxFilter.toRow(c.copy(otpCode = null)).otpCode)
    }

    @Test fun secondDelete_commitsFirstImmediately() = runTest(dispatcher) {
        seed()
        val vm = InboxViewModel(store)
        runCurrent()
        vm.requestDelete(1)
        vm.requestDelete(2)
        runCurrent()
        assertEquals(listOf("delete 1"), store.calls)
        assertEquals(2L, vm.state.value.pendingDeleteThreadId)
    }
}
