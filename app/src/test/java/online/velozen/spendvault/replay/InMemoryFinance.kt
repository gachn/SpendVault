package online.velozen.spendvault.replay

import online.velozen.spendvault.ai.HeuristicPatternGenerator
import online.velozen.spendvault.ai.NoNetworkMerchantResolver
import online.velozen.spendvault.data.db.BalanceSnapshotDao
import online.velozen.spendvault.data.db.BalanceSnapshotEntity
import online.velozen.spendvault.data.db.CardBillDao
import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.CategoryDao
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.CategoryRuleEntity
import online.velozen.spendvault.data.db.MerchantAliasEntity
import online.velozen.spendvault.data.db.MerchantDao
import online.velozen.spendvault.data.db.PatternDao
import online.velozen.spendvault.data.db.RawSmsDao
import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.data.db.SenderClassificationDao
import online.velozen.spendvault.data.db.SenderClassificationEntity
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.data.db.TransactionDao
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.db.TransactionSplitDao
import online.velozen.spendvault.data.fx.FxRepository
import online.velozen.spendvault.data.repository.CategoryRepository
import online.velozen.spendvault.data.repository.MerchantRepository
import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.data.repository.TransactionRepository
import online.velozen.spendvault.sms.SmsProcessor
import java.lang.reflect.Proxy

/**
 * The real [SmsProcessor] and repositories over in-memory DAOs, so whole-pipeline behaviour can be
 * tested on the JVM without Room. Each DAO is a proxy that answers only the calls the pipeline
 * makes and fails loudly on anything else.
 */
class InMemoryFinance {
    val raws = LinkedHashMap<Long, RawSmsEntity>()
    val txns = LinkedHashMap<Long, TransactionEntity>()
    val bills = LinkedHashMap<String, CardBillEntity>()
    val balances = LinkedHashMap<String, BalanceSnapshotEntity>()
    val categories = LinkedHashMap<Long, CategoryEntity>()
    val rules = ArrayList<CategoryRuleEntity>()
    private val aliases = HashMap<String, MerchantAliasEntity>()
    private val patterns = ArrayList<SmsPatternEntity>()
    private val senders = HashMap<String, SenderClassificationEntity>()
    private val hashes = HashSet<String>()
    private var nextId = 1L

    private val txnDao = dao<TransactionDao> { name, a ->
        when (name) {
            "insert" -> nextId++.also { id -> txns[id] = (a[0] as TransactionEntity).copy(id = id) }
            "update" -> (a[0] as TransactionEntity).let { txns[it.id] = it }
            "delete" -> txns.remove(a[0] as Long).let { }
            "getByRawSmsId" -> txns.values.firstOrNull { it.rawSmsId == a[0] }
            "deleteByRawSmsId" -> txns.values.removeAll { it.rawSmsId == a[0] }.let { }
            "getById" -> txns[a[0] as Long]
            "getAllTransactions" -> txns.values.toList()
            "findCandidates" -> txns.values.filter {
                it.amountMinor == a[0] && it.accountKey == a[1] && it.direction == a[2] &&
                    it.occurredAt in (a[3] as Long)..(a[4] as Long)
            }
            "findByAmountDirection" -> txns.values.filter {
                it.amountMinor == a[0] && it.direction == a[1] && !it.isDuplicate &&
                    it.occurredAt in (a[2] as Long)..(a[3] as Long)
            }
            "findTransferCounterpart" -> txns.values.firstOrNull {
                it.amountMinor == a[0] && it.direction == a[1] && it.accountKey != a[2] && !it.isDuplicate &&
                    it.occurredAt in (a[3] as Long)..(a[4] as Long)
            }
            "countIncomeTransactions" -> txns.values.count {
                it.counterparty == a[0] && it.categoryId == a[1] && it.direction == "CREDIT" && !it.isDuplicate
            }
            else -> error("TransactionDao.$name")
        }
    }

    private val rawDao = dao<RawSmsDao> { name, a ->
        when (name) {
            "insertIgnore" -> (a[0] as RawSmsEntity).let { r ->
                if (!hashes.add(r.contentHash)) -1L else nextId++.also { raws[it] = r.copy(id = it) }
            }
            "updateStatus" -> (a[0] as Long).let { raws[it] = raws.getValue(it).copy(status = a[1] as String, patternId = a[2] as Long?) }
            "getById" -> raws[a[0] as Long]
            "listByStatus" -> raws.values.filter { it.status == a[0] }
            "ignoredBodiesSince" -> raws.values.filter { it.status == "IGNORED" && it.receivedAt >= a[0] as Long }.map { it.body }
            "all" -> raws.values.sortedBy { it.receivedAt }
            else -> error("RawSmsDao.$name")
        }
    }

    private val categoryDao = dao<CategoryDao> { name, a ->
        when (name) {
            "categoryCount" -> categories.size
            "insertCategories" -> (a[0] as List<*>).map { it as CategoryEntity; categories.putIfAbsent(it.id, it); it.id }
            "insertRule" -> (a[0] as CategoryRuleEntity).let { r ->
                if (rules.any { it.matcher == r.matcher }) -1L else nextId++.also { rules += r.copy(id = it) }
            }
            "deleteUserRule" -> rules.removeAll { it.matcher == a[0] && it.source == "USER" }.let { }
            "deleteAutoRule" -> rules.removeAll { it.matcher == a[0] && it.source != "USER" }.let { }
            "deleteBuiltinRules" -> rules.removeAll { it.source == "BUILTIN" }.let { }
            "allRules" -> rules.toList()
            "allCategories" -> categories.values.toList()
            else -> error("CategoryDao.$name")
        }
    }

    private val merchantDao = dao<MerchantDao> { name, a ->
        when (name) {
            "getByKey" -> aliases[a[0]]
            "observeAll" -> kotlinx.coroutines.flow.flowOf(aliases.values.toList())
            "deleteByKey" -> aliases.remove(a[0]).let { }
            "upsert" -> (a[0] as MerchantAliasEntity).let { aliases[it.rawKey] = it }
            else -> error("MerchantDao.$name")
        }
    }

    private val patternDao = dao<PatternDao> { name, a ->
        when (name) {
            "names" -> patterns.map { it.name }
            "insert" -> nextId++.also { patterns += (a[0] as SmsPatternEntity).copy(id = it) }
            "enabledOrdered" -> patterns.filter { it.enabled }.sortedByDescending { it.priority }
            "incrementMatch" -> Unit
            else -> error("PatternDao.$name")
        }
    }

    private val billDao = dao<CardBillDao> { name, a ->
        when (name) {
            "get" -> bills[a[0]]
            "all" -> bills.values.toList()
            "delete" -> bills.remove(a[0]).let { }
            "upsert" -> (a[0] as CardBillEntity).let { bills[it.cardKey] = it }
            "markPaid" -> bills[a[0] as String]?.let { bills[it.cardKey] = it.copy(paidAt = a[1] as Long, paidAmountMinor = a[2] as Long) }
            else -> error("CardBillDao.$name")
        }
    }

    private val balanceDao = dao<BalanceSnapshotDao> { name, a ->
        when (name) {
            "get" -> balances[a[0]]
            "upsert" -> (a[0] as BalanceSnapshotEntity).let { balances[it.accountKey] = it }
            else -> error("BalanceSnapshotDao.$name")
        }
    }

    private val senderDao = dao<SenderClassificationDao> { name, a ->
        when (name) {
            "get" -> senders[a[0]]
            "insertIgnore" -> (a[0] as SenderClassificationEntity).let { senders.putIfAbsent(it.sender, it) }
            else -> error("SenderClassificationDao.$name")
        }
    }

    val txnRepo = TransactionRepository(txnDao, dao<TransactionSplitDao> { name, _ -> error("TransactionSplitDao.$name") })
    val categoryRepo = CategoryRepository(categoryDao)
    val merchantRepo = MerchantRepository(merchantDao, NoNetworkMerchantResolver())
    val patternRepo = PatternRepository(patternDao)
    val rawSmsDao get() = rawDao
    val cardBillDao get() = billDao

    val processor = SmsProcessor(
        rawDao = rawDao,
        txnRepo = txnRepo,
        patternRepo = patternRepo,
        categoryRepo = categoryRepo,
        merchantRepo = merchantRepo,
        fxRepo = bundledFx(),
        cardBillDao = billDao,
        balanceSnapshotDao = balanceDao,
        generator = HeuristicPatternGenerator(),
        senderClassificationDao = senderDao,
    )

    suspend fun seed() {
        patternRepo.seedIfEmpty()
        categoryRepo.seedIfEmpty()
        categoryRepo.syncBuiltins()
    }

    private inline fun <reified T> dao(crossinline answer: (String, List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            // One call at a time, like SQLite; tests may drive the pipeline from several threads.
            synchronized(raws) { answer(method.name, args.orEmpty().toList()) }
        } as T

    /** [FxRepository] reads SharedPreferences in its constructor; skip it and use the bundled rates. */
    private fun bundledFx(): FxRepository {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val fx = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, FxRepository::class.java) as FxRepository
        FxRepository::class.java.getDeclaredField("rates").apply { isAccessible = true }.set(fx, FxRepository.BUNDLED)
        return fx
    }
}
