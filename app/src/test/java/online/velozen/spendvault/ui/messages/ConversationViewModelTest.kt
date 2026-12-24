package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.messaging.SimInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FakeStore()
    private val address = "+919876543210"

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        store.conversations.value = listOf(conv(1, address = address, name = "Asha"))
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun grouping_insertsDayHeaders() {
        val day = 86_400_000L
        val list = listOf(msg(1, at = 1_000), msg(2, at = 2_000), msg(3, at = day + 5)).map { MessageWithTxn(it, null, null, null) }
        val items = ThreadGrouping.group(list, ZoneOffset.UTC)
        assertEquals(5, items.size)
        assertEquals(ThreadItem.DayHeader(LocalDate.of(1970, 1, 1)), items[0])
        assertTrue(items[1] is ThreadItem.Bubble && items[2] is ThreadItem.Bubble)
        assertEquals(ThreadItem.DayHeader(LocalDate.of(1970, 1, 2)), items[3])
    }

    @Test fun state_titleAddressAndReplyability() = runTest(dispatcher) {
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        assertEquals("Asha", vm.state.value.title)
        assertEquals(address, vm.state.value.address)
        assertTrue(vm.state.value.canReply)
        store.conversations.value = listOf(conv(1, address = "VM-HDFCBK"))
        runCurrent()
        assertFalse(vm.state.value.canReply)
    }

    @Test fun opening_marksUnreadIncomingRead() = runTest(dispatcher) {
        store.messages.value = listOf(msg(1, read = false))
        ConversationViewModel(1, store, FakeSms())
        runCurrent()
        assertEquals(listOf("read 1"), store.calls)
    }

    @Test fun unreadOnOpen_isCountedBeforeThreadIsMarkedRead() = runTest(dispatcher) {
        store.messages.value = listOf(
            msg(1), msg(2, read = false), msg(3, read = false), msg(4, read = false),
            msg(5, direction = MessageDirection.OUT, read = false), msg(6, threadId = 2, read = false),
        )
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        assertEquals(3, vm.unreadOnOpen.value)
        assertEquals(listOf("read 1"), store.calls)
        assertTrue(store.messages.value.filter { it.threadId == 1L }.all { it.isRead })
    }

    @Test fun unreadOnOpen_clearsAfterFiveSeconds() = runTest(dispatcher) {
        store.messages.value = listOf(msg(1, read = false))
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(1, vm.unreadOnOpen.value)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(0, vm.unreadOnOpen.value)
    }

    @Test fun unreadOnOpen_staysZeroWhenEverythingWasRead() = runTest(dispatcher) {
        store.messages.value = listOf(msg(1), msg(2))
        val vm = ConversationViewModel(1, store, FakeSms())
        val seen = mutableListOf<Int>()
        backgroundScope.launch { vm.unreadOnOpen.collect { seen += it } }
        runCurrent()
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(listOf(0), seen)
    }

    @Test fun unreadOnOpen_ignoresMessagesArrivingLater() = runTest(dispatcher) {
        store.messages.value = listOf(msg(1, read = false), msg(2, read = false))
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        store.messages.value += msg(3, read = false)
        runCurrent()
        assertEquals(2, vm.unreadOnOpen.value)
        advanceTimeBy(5_000)
        runCurrent()
        store.messages.value += msg(4, read = false)
        runCurrent()
        assertEquals(0, vm.unreadOnOpen.value)
        // Each arrival is still marked read.
        assertEquals(List(3) { "read 1" }, store.calls)
    }

    @Test fun unreadOnOpen_doesNotComeBackAfterLeavingTheScreen() = runTest(dispatcher) {
        store.messages.value = listOf(msg(1, read = false))
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        vm.dismissUnreadOnOpen()
        runCurrent()
        assertEquals(0, vm.unreadOnOpen.value)
    }

    @Test fun unreadDescription_singularAndPlural() {
        assertEquals("1 unread message", unreadDescription(1))
        assertEquals("12 unread messages", unreadDescription(12))
    }

    private fun rows(vararg ids: Long, at: (Long) -> Long = { it }) = ThreadScroll.newestFirst(
        ThreadGrouping.group(ids.map { MessageWithTxn(msg(it, at = at(it)), null, null, null) }, ZoneOffset.UTC),
    )

    private fun arrival(rows: List<ThreadItem>, lastNewest: String?, row: Int, offset: Int = 0, laidOut: Boolean = true) =
        ThreadScroll.rowAfterArrival(rows, lastNewest, row, offset, bottomSlop = 24, laidOut = laidOut)

    @Test fun rows_startAtLastMessageAndEndWithItsDayHeader() {
        val day = 86_400_000L
        assertEquals(
            listOf("msg-3", "day-1970-01-02", "msg-2", "msg-1", "day-1970-01-01"),
            rows(1, 2, 3) { if (it == 3L) day else it }.map { it.key },
        )
    }

    @Test fun rowOf_findsFocusedMessage() {
        assertEquals(2, ThreadScroll.rowOf(rows(1, 2, 3), 1))
        assertNull(ThreadScroll.rowOf(rows(1, 2, 3), 9))
        assertNull(ThreadScroll.rowOf(rows(1, 2, 3), null))
    }

    @Test fun arrival_atBottomShowsNewMessage() {
        assertEquals(0, arrival(rows(1, 2, 3), "msg-2", row = 0))
        assertEquals(0, arrival(rows(1, 2, 3), "msg-2", row = 0, offset = 24))
        assertEquals(0, arrival(rows(1, 2, 3), "msg-2", row = 0, laidOut = false))
    }

    @Test fun arrival_whileReadingOlderMessagesKeepsPosition() {
        assertNull(arrival(rows(1, 2, 3), "msg-2", row = 0, offset = 25))
        assertNull(arrival(rows(1, 2, 3), "msg-2", row = 1))
    }

    @Test fun arrival_whileAwayShiftsTheRestoredRow() {
        val day = 86_400_000L
        // Message 3 and its day header were added below the reader.
        assertEquals(3, arrival(rows(1, 2, 3) { if (it == 3L) day else it }, "msg-2", row = 1, laidOut = false))
    }

    @Test fun arrival_ignoresFirstLoadAndDeletedNewest() {
        assertNull(arrival(rows(1, 2), null, row = 0))
        assertNull(arrival(rows(1, 2), "msg-2", row = 0))
        assertNull(arrival(rows(1, 2), "msg-3", row = 0))
    }

    @Test fun send_fullMode_sendsAndClearsDraft() = runTest(dispatcher) {
        val sms = FakeSms(direct = true, store = store)
        val vm = ConversationViewModel(1, store, sms)
        runCurrent()
        vm.onDraftChange("  hello  ")
        vm.send()
        runCurrent()
        assertEquals(listOf(Triple(address, "hello", null as Int?)), sms.sent)
        assertEquals("", vm.state.value.draft)
        val bubble = vm.state.value.items.filterIsInstance<ThreadItem.Bubble>().single()
        assertTrue(bubble.outgoing)
        assertEquals(MessageStatus.PENDING, bubble.message.status)
    }

    @Test fun send_companionMode_handsOffToSystemApp() = runTest(dispatcher) {
        val sms = FakeSms(direct = false)
        val vm = ConversationViewModel(1, store, sms)
        runCurrent()
        vm.onDraftChange("hi")
        vm.send()
        assertEquals(ConversationEvent.SendViaSystemApp(address, "hi"), vm.eventFlow.first())
        assertTrue(sms.sent.isEmpty())
    }

    @Test fun send_failure_emitsError() = runTest(dispatcher) {
        val sms = FakeSms().apply { failFor = setOf(address) }
        val vm = ConversationViewModel(1, store, sms)
        runCurrent()
        vm.onDraftChange("hi")
        vm.send()
        runCurrent()
        assertTrue(vm.eventFlow.first() is ConversationEvent.Error)
    }

    @Test fun retry_removesFailedRowAndResendsOnSameSim() = runTest(dispatcher) {
        val failed = msg(7, direction = MessageDirection.OUT, status = MessageStatus.FAILED, body = "again", subId = 2, address = address)
        store.messages.value = listOf(failed)
        val sms = FakeSms(store = store)
        val vm = ConversationViewModel(1, store, sms)
        runCurrent()
        vm.retry(failed)
        runCurrent()
        assertEquals("deleteMessage 7", store.calls.first())
        assertEquals(Triple(address, "again", 2 as Int?), sms.sent.single())
    }

    @Test fun simPicker_onlyWithTwoSims_defaultsToThreadSim() = runTest(dispatcher) {
        val sims = listOf(SimInfo(1, "Jio", 0), SimInfo(2, "Airtel", 1))
        store.messages.value = listOf(msg(1, subId = 2))
        val vm = ConversationViewModel(1, store, FakeSms(sims = sims))
        runCurrent()
        assertTrue(vm.state.value.showSimPicker)
        assertEquals(2, vm.state.value.selectedSubId)
        vm.selectSim(1)
        runCurrent()
        assertEquals(1, vm.state.value.selectedSubId)

        val single = ConversationViewModel(1, store, FakeSms(sims = sims.take(1)))
        runCurrent()
        assertFalse(single.state.value.showSimPicker)
    }

    @Test fun defaultSub_fallsBackToFirstSim() {
        val sims = listOf(SimInfo(5, "A", 0), SimInfo(6, "B", 1))
        val messages = listOf(MessageWithTxn(msg(1, subId = 99), null, null, null))
        assertEquals(5, ConversationViewModel.defaultSub(messages, sims))
        assertNull(ConversationViewModel.defaultSub(messages, emptyList()))
    }

    @Test fun markUnread_closesAndIsNotUndoneByAutoRead() = runTest(dispatcher) {
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        vm.markUnread()
        runCurrent()
        store.messages.value = listOf(msg(9, read = false))
        runCurrent()
        assertEquals(ConversationEvent.Closed, vm.eventFlow.first())
        assertEquals(listOf("unread 1"), store.calls)
    }

    @Test fun archiveAndDelete_closeScreen() = runTest(dispatcher) {
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        vm.setArchived(true)
        runCurrent()
        assertEquals(ConversationEvent.Closed, vm.eventFlow.first())
        vm.deleteThread()
        runCurrent()
        assertEquals(ConversationEvent.Closed, vm.eventFlow.first())
        assertEquals(listOf("archive 1 true", "delete 1"), store.calls)
    }

    @Test fun moveTo_usesThreadAddress() = runTest(dispatcher) {
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        vm.moveTo(MessageCategory.OFFERS)
        runCurrent()
        assertEquals("move 1 $address ${MessageCategory.OFFERS}", store.calls.single())
    }

    @Test fun copyAndStar() = runTest(dispatcher) {
        val m = msg(3, body = "code 1234")
        store.messages.value = listOf(m)
        val vm = ConversationViewModel(1, store, FakeSms())
        runCurrent()
        vm.copy(m)
        assertEquals(ConversationEvent.Copy("code 1234"), vm.eventFlow.first())
        vm.toggleStar(m)
        runCurrent()
        assertTrue("star 3 true" in store.calls)
    }
}
