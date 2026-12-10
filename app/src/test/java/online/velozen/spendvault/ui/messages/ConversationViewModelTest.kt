package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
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
