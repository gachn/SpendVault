package online.velozen.spendvault.ui.txn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.db.TxnWithCategory
import online.velozen.spendvault.ui.messages.msg
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FakeTxnStore : SmartTxnStore {
    val txns = MutableStateFlow<List<TxnWithCategory>>(emptyList())
    val categories = MutableStateFlow(listOf(CategoryEntity(3, "Food", "🍔", 0xFFFFA000), CategoryEntity(4, "Travel", "✈", 0xFF2196F3)))
    var source: MessageEntity? = null
    val setCalls = mutableListOf<Pair<Long, Long?>>()

    override fun observeThreadTxns(threadId: Long): Flow<List<TxnWithCategory>> = txns
    override fun observeCardBills(): Flow<List<CardBillEntity>> = MutableStateFlow(emptyList())
    override fun observeTransaction(id: Long): Flow<TxnWithCategory?> = txns.map { l -> l.firstOrNull { it.txn.id == id } }
    override fun observeCategories(): Flow<List<CategoryEntity>> = categories
    override suspend fun sourceMessage(txn: TransactionEntity): MessageEntity? = source
    override suspend fun setCategory(txn: TransactionEntity, categoryId: Long?) {
        setCalls += txn.id to categoryId
        val cat = categories.value.firstOrNull { it.id == categoryId }
        txns.value = txns.value.map {
            if (it.txn.id == txn.id) TxnWithCategory(it.txn.copy(categoryId = categoryId, userVerified = true), cat?.name, cat?.icon, cat?.color) else it
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FakeTxnStore()
    private lateinit var saved: Locale

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        saved = Locale.getDefault(); Locale.setDefault(Locale.US)
    }
    @After fun tearDown() { Dispatchers.resetMain(); Locale.setDefault(saved) }

    @Test fun state_buildsModelAndSource() = runTest(dispatcher) {
        store.txns.value = listOf(row(txn(10, balance = 500_000)))
        store.source = msg(42, threadId = 7, body = "Rs 2340 debited to Swiggy")
        val vm = TransactionDetailViewModel(10, store)
        advanceUntilIdle()
        val s = vm.state.value
        assertTrue(s.loaded)
        val m = s.model!!
        assertEquals("\u2212 ₹2,340", m.amountText)
        assertEquals("Swiggy", m.title)
        assertEquals("Debited", m.label)
        assertEquals("₹5,000", m.balanceText)
        assertEquals("Food", m.categoryName)
        assertFalse(m.isManual)
        assertEquals(42L, s.source!!.id)
        assertEquals(2, s.categories.size)
    }

    @Test fun missingTransaction_loadedWithoutModel() = runTest(dispatcher) {
        val vm = TransactionDetailViewModel(99, store)
        advanceUntilIdle()
        assertTrue(vm.state.value.loaded)
        assertNull(vm.state.value.model)
    }

    @Test fun setCategory_updatesOnceAndRefreshes() = runTest(dispatcher) {
        store.txns.value = listOf(row(txn(10)))
        val vm = TransactionDetailViewModel(10, store)
        advanceUntilIdle()
        vm.setCategory(3) // unchanged → no write
        vm.setCategory(4)
        advanceUntilIdle()
        assertEquals(listOf(10L to 4L), store.setCalls)
        assertEquals("Travel", vm.state.value.model!!.categoryName)
    }

    @Test fun manualTxn_flagged() {
        val m = TxnDetailModel.from(row(txn(1, rawSmsId = null), null), null)
        assertTrue(m.isManual)
        assertNull(m.categoryName)
    }
}
