package online.velozen.spendvault.ui.txn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.ui.messages.ConversationViewModel
import online.velozen.spendvault.ui.messages.FakeSms
import online.velozen.spendvault.ui.messages.FakeStore
import online.velozen.spendvault.ui.messages.conv
import online.velozen.spendvault.ui.messages.msg
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationSmartBubblesTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun linkedMessages_becomeTxnBubbles() = runTest(dispatcher) {
        val store = FakeStore()
        store.conversations.value = listOf(conv(1, address = "VM-HDFCBK"))
        store.messages.value = listOf(
            msg(1, address = "VM-HDFCBK", body = "Rs 2340 debited").copy(transactionId = 10),
            msg(2, address = "VM-HDFCBK", body = "Thank you for banking with us"),
        )
        val txns = FakeTxnStore().apply { this.txns.value = listOf(row(txn(10))) }
        val vm = ConversationViewModel(1, store, FakeSms(), txns)
        val map = vm.smartBubbles.filter { it.isNotEmpty() }.first()
        assertEquals(setOf(1L), map.keys)
        assertTrue(map[1] is SmartBubble.Txn)
    }

    @Test fun withoutStore_noBubbles() {
        val vm = ConversationViewModel(1, FakeStore(), FakeSms())
        assertTrue(vm.smartBubbles.value.isEmpty())
    }
}
