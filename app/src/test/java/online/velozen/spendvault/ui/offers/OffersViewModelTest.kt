package online.velozen.spendvault.ui.offers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.ui.messages.FakeStore
import online.velozen.spendvault.ui.messages.conv
import online.velozen.spendvault.ui.messages.msg
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class OffersViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FakeStore()
    private val ist = ZoneId.of("Asia/Kolkata")

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun offer(id: Long, threadId: Long = 1, body: String = "Flat $id% off", at: Long = id * 1000, read: Boolean = true) =
        msg(id, threadId = threadId, body = body, at = at, read = read, address = "VM-MYNTRA-P", category = MessageCategory.OFFERS)

    private fun TestScope.start(): OffersViewModel {
        val vm = OffersViewModel(store, dispatcher, ist)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    @Test fun newestFirst_onlyOffersOfVisibleThreads() = runTest(dispatcher) {
        store.conversations.value = listOf(
            conv(1, category = MessageCategory.OFFERS),
            conv(2, category = MessageCategory.OFFERS, archived = true),
            conv(3, category = MessageCategory.OFFERS, blocked = true),
            conv(4, category = MessageCategory.SPAM),
            // Newest message is a delivery update; its older offer still counts.
            conv(5, category = MessageCategory.BILLS),
        )
        store.messages.value = listOf(
            offer(1), offer(6), offer(2, threadId = 2), offer(3, threadId = 3), offer(4, threadId = 4), offer(5, threadId = 5),
            msg(7, threadId = 5, category = MessageCategory.BILLS),
            msg(8, threadId = 1, direction = MessageDirection.OUT, category = MessageCategory.OFFERS),
        )
        val vm = start()
        assertTrue(vm.state.value.loaded)
        assertEquals(listOf(6L, 5L, 1L), vm.state.value.cards.map { it.messageId })
        assertEquals("Flat 6% off", vm.state.value.cards.first().brief.headline)
    }

    @Test fun notLoadedUntilTheStoreAnswers_thenEmpty() = runTest(dispatcher) {
        val vm = OffersViewModel(store, dispatcher, ist)
        assertFalse(vm.state.value.loaded)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        assertTrue(vm.state.value.loaded && vm.state.value.cards.isEmpty())
    }

    @Test fun readingAThread_updatesTheMarkWithoutParsingAgain() = runTest(dispatcher) {
        store.conversations.value = listOf(conv(1, category = MessageCategory.OFFERS))
        store.messages.value = listOf(offer(1, read = false))
        val vm = start()
        val before = vm.state.value.cards.single()
        assertTrue(before.isUnread)

        store.messages.value = listOf(offer(1, read = true))
        runCurrent()
        val after = vm.state.value.cards.single()
        assertFalse(after.isUnread)
        assertSame(before.brief, after.brief)
    }

    @Test fun expiry_isReadFromTheReceiveDateInLocalTime() = runTest(dispatcher) {
        store.conversations.value = listOf(conv(1, category = MessageCategory.OFFERS))
        // 2026-12-20T20:00Z is already the 21st in India.
        store.messages.value = listOf(offer(1, body = "Flat 50% off ends tonight", at = 1_797_796_800_000L))
        val vm = start()
        assertEquals(LocalDate.of(2026, 12, 21), vm.state.value.cards.single().brief.expiresOn)
    }

    @Test fun feedIsLimited() = runTest(dispatcher) {
        store.conversations.value = listOf(conv(1, category = MessageCategory.OFFERS))
        store.messages.value = (1L..OffersViewModel.MAX_OFFERS + 20).map { offer(it) }
        assertEquals(OffersViewModel.MAX_OFFERS, start().state.value.cards.size)
    }
}
