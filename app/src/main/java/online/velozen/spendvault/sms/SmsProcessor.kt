package online.velozen.spendvault.sms

import online.velozen.spendvault.ai.AiSmsResult
import online.velozen.spendvault.ai.PatternGenerator
import online.velozen.spendvault.ai.PromotionalChecker
import online.velozen.spendvault.data.Hashing
import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.CardBillDao
import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.RawSmsDao
import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.data.db.RawStatus
import online.velozen.spendvault.data.db.SenderClassificationDao
import online.velozen.spendvault.data.db.SenderClassificationEntity
import online.velozen.spendvault.data.db.SenderSource
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.fx.FxRepository
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import online.velozen.spendvault.util.AppLog
import kotlinx.coroutines.Dispatchers
import online.velozen.spendvault.parser.BalanceUpdateParser
import online.velozen.spendvault.parser.CardBillParser
import online.velozen.spendvault.data.repository.CategoryRepository
import online.velozen.spendvault.data.db.BalanceSnapshotDao
import online.velozen.spendvault.data.db.BalanceSnapshotEntity
import online.velozen.spendvault.data.repository.MerchantRepository
import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.data.repository.TransactionRepository
import online.velozen.spendvault.parser.AccountExtractor
import online.velozen.spendvault.parser.BalanceExtractor
import online.velozen.spendvault.parser.DuplicateDetector
import online.velozen.spendvault.parser.FinancialSenderFilter
import online.velozen.spendvault.parser.FinancialSmsFilter
import online.velozen.spendvault.parser.PatternRegex
import org.json.JSONObject
import online.velozen.spendvault.parser.SenderPattern
import online.velozen.spendvault.privacy.PatternTemplate
import online.velozen.spendvault.parser.MerchantEchoDetector
import online.velozen.spendvault.parser.MerchantExtractor
import online.velozen.spendvault.parser.MerchantNormalizer
import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.BankSmsReader
import online.velozen.spendvault.parser.CardPayments
import online.velozen.spendvault.parser.FlowInput
import online.velozen.spendvault.parser.InvestmentPayee
import online.velozen.spendvault.parser.MerchantReceipt
import online.velozen.spendvault.parser.MoneyFlowLinker
import online.velozen.spendvault.parser.OwnIdentity
import online.velozen.spendvault.parser.SmsKind
import online.velozen.spendvault.parser.model.ParsedTransaction
import online.velozen.spendvault.data.DefaultCategories
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.MatchResult
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.parser.model.TxnDirection
import online.velozen.spendvault.parser.model.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SmsProcessingProgress(
    val current: Int = 0,
    val total: Int = 0,
    val isProcessing: Boolean = false
)

/**
 * In-memory pipeline telemetry surfaced on the Developer-options screen. Resets every process
 * start — these are runtime/session metrics, not historical stats (those are queried from the DB).
 */
data class SmsProcessingStats(
    /** Number of Premium AI batch runs ([online.velozen.spendvault.work.AiSmsBatchWorker] completions) this session. */
    val aiBatchCount: Int = 0,
    /** Cumulative wall-clock time spent in AI batch runs this session (ms). */
    val aiBatchTotalMs: Long = 0L,
    /** Wall-clock time of the most recent AI batch run (ms). */
    val aiBatchLastMs: Long = 0L,
    /** SMS rows resolved in the most recent AI batch run. */
    val aiBatchLastSmsCount: Int = 0,
    /** Epoch millis when the last AI batch run completed. */
    val aiBatchLastAt: Long = 0L,

    /** Number of regex-pipeline batch runs (reprocess*) this session. */
    val regexRunCount: Int = 0,
    /** Cumulative wall-clock time spent in regex batch runs this session (ms). */
    val regexTotalMs: Long = 0L,
    val regexLastMs: Long = 0L,
    val regexLastSmsCount: Int = 0,
    val regexLastAt: Long = 0L,
)


/**
 * Orchestrates the full pipeline for one SMS: idempotent insert → financial filter →
 * pattern match → (AI/heuristic pattern generation) → duplicate detection →
 * categorisation → persist. docs/DESIGN.md §3. A single bad SMS never throws out of
 * here — failures are recorded as UNPARSED for the Review queue.
 */
class SmsProcessor(
    private val rawDao: RawSmsDao,
    private val txnRepo: TransactionRepository,
    private val patternRepo: PatternRepository,
    private val categoryRepo: CategoryRepository,
    private val merchantRepo: MerchantRepository,
    private val fxRepo: FxRepository,
    private val cardBillDao: CardBillDao,
    private val balanceSnapshotDao: BalanceSnapshotDao,
    private val generator: PatternGenerator,
    private val senderClassificationDao: SenderClassificationDao,
    private val engine: PatternEngine = PatternEngine(),
    /**
     * When true, SMS from senders not yet in the classification DB and not matching the
     * built-in static list are IGNORED immediately. They will be re-evaluated once
     * [online.velozen.spendvault.work.SenderClassifyWorker] runs and may be recovered if the AI
     * confirms the sender is financial. Defaults to true.
     */
    private val financialSendersOnly: () -> Boolean = { true },
    private val promotionalChecker: PromotionalChecker? = null,
    /**
     * True when the Premium AI pipeline should handle every SMS (see
     * [online.velozen.spendvault.data.prefs.AiConfigStore.isUsable]). When true, [process] skips the
     * sender/body/regex pipeline entirely and defers each SMS to [enqueueAiBatch]'s debounced
     * batch call; [applyAiBatchResult] resolves it afterwards.
     */
    private val aiAlwaysUsable: () -> Boolean = { false },
    /** Schedules (or reschedules, debounced) the batched AI call — see AiSmsBatchWorker.enqueue. */
    private val enqueueAiBatch: () -> Unit = {},
    /** The user's primary currency — used as the fallback when a pattern captures no currency. */
    private val primaryCurrency: () -> String = { "INR" },
) {

    private val _progress = MutableStateFlow(SmsProcessingProgress())
    val progress: StateFlow<SmsProcessingProgress> = _progress.asStateFlow()

    private val _stats = MutableStateFlow(SmsProcessingStats())
    val stats: StateFlow<SmsProcessingStats> = _stats.asStateFlow()

    /** Drives [progress] for external batch drivers (currently [online.velozen.spendvault.work.AiSmsBatchWorker]). */
    fun beginExternalProgress(total: Int) {
        _progress.value = SmsProcessingProgress(current = 0, total = total, isProcessing = true)
    }

    fun advanceExternalProgress(current: Int) {
        _progress.value = _progress.value.copy(current = current)
    }

    fun endExternalProgress() {
        _progress.value = SmsProcessingProgress(isProcessing = false)
    }

    /** Records a completed Premium AI batch run — called by [online.velozen.spendvault.work.AiSmsBatchWorker]. */
    fun recordAiBatchRun(durationMs: Long, smsCount: Int) {
        _stats.value = _stats.value.let { s ->
            s.copy(
                aiBatchCount = s.aiBatchCount + 1,
                aiBatchTotalMs = s.aiBatchTotalMs + durationMs,
                aiBatchLastMs = durationMs,
                aiBatchLastSmsCount = smsCount,
                aiBatchLastAt = System.currentTimeMillis(),
            )
        }
    }

    /** Records a completed regex-pipeline batch run (reprocess*). */
    private fun recordRegexRun(durationMs: Long, smsCount: Int) {
        _stats.value = _stats.value.let { s ->
            s.copy(
                regexRunCount = s.regexRunCount + 1,
                regexTotalMs = s.regexTotalMs + durationMs,
                regexLastMs = durationMs,
                regexLastSmsCount = smsCount,
                regexLastAt = System.currentTimeMillis(),
            )
        }
    }

    /**
     * Held while one message is stored and parsed. The live receiver and the inbox sync run at the
     * same time, and without this the sync could pick up a row the receiver is still parsing and
     * record the same payment twice.
     */
    private val ingestLock = Mutex()

    suspend fun process(msg: SmsMessage): TransactionEntity? = ingestLock.withLock {
        val hash = Hashing.contentHash(msg.sender, msg.body)
        val rawId = rawDao.insertIgnore(
            RawSmsEntity(
                sender = msg.sender,
                body = msg.body,
                receivedAt = msg.receivedAt,
                contentHash = hash,
                status = RawStatus.PENDING,
            ),
        )
        // -1: identical SMS already ingested
        if (rawId == -1L) null else classifyAndParse(rawId, msg)
    }

    /**
     * Finishes raw rows a previous run left in PENDING: the process was killed (app update,
     * force-stop, worker stopped) or [classifyAndParse] threw before this fix. A re-import can't
     * recover them — [process] dedups on the content hash — so without this they sit in PENDING
     * forever and the sync banner never reaches 100%. Returns how many rows were resumed.
     */
    suspend fun resumeStranded(): Int = withContext(Dispatchers.IO) {
        val stranded = rawDao.listByStatus(RawStatus.PENDING)
        for (raw in stranded) {
            try {
                ingestLock.withLock {
                    // Someone else may have finished it since the list was read.
                    if (rawDao.getById(raw.id)?.status == RawStatus.PENDING) {
                        classifyAndParse(raw.id, SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // classifyAndParse already moved it to UNPARSED; keep going with the rest.
            }
        }
        if (stranded.isNotEmpty()) AppLog.i("SmsProcessor: resumed ${stranded.size} stranded PENDING rows")
        stranded.size
    }

    /**
     * Everything after the raw row exists. Any failure moves the row to UNPARSED (a final status,
     * visible in the review queue) before rethrowing, so it can never be left in PENDING.
     */
    private suspend fun classifyAndParse(rawId: Long, msg: SmsMessage): TransactionEntity? = try {
        classifyAndParseUnchecked(rawId, msg)
    } catch (e: CancellationException) {
        throw e // stopped mid-way: stays PENDING, resumeStranded finishes it next sync
    } catch (e: Exception) {
        AppLog.e("SmsProcessor: parsing raw SMS $rawId failed", throwable = e)
        runCatching { rawDao.updateStatus(rawId, RawStatus.UNPARSED, null) }
        throw e
    }

    private suspend fun classifyAndParseUnchecked(rawId: Long, msg: SmsMessage): TransactionEntity? {
        // Credit-card statement? Capture/refresh the latest bill as a side-effect — this does
        // not consume the SMS, so a payment-confirmation that also quotes a balance still parses
        // as a transaction below.
        captureCardBill(rawId, msg)

        // Sender classification gate — always checked, never skipped.
        //  • Known non-financial (DB): IGNORE immediately.
        //  • Known financial (DB): pass through.
        //  • Unknown, matches static list: save as STATIC financial and pass.
        //  • Unknown, not in static list: if financialSendersOnly=true → IGNORE (SenderClassifyWorker
        //    will classify via AI and recover the SMS if the sender turns out to be financial);
        //    otherwise pass through permissively.
        val senderClass = senderClassificationDao.get(msg.sender)
        when {
            senderClass?.isFinancial == false -> {
                rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
                return null
            }
            senderClass == null -> {
                val knownFinancial = FinancialSenderFilter.isFinancialSender(msg)
                if (knownFinancial) {
                    senderClassificationDao.insertIgnore(
                        SenderClassificationEntity(msg.sender, true, SenderSource.STATIC, System.currentTimeMillis()),
                    )
                } else if (financialSendersOnly() && !aiAlwaysUsable()) {
                    rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
                    return null
                }
            }
            // senderClass.isFinancial == true → fall through
        }

        // Premium: every SMS that survives the cheap sender-classification cache above is
        // deferred to the debounced AI batch instead of running the regex pipeline here — the
        // AI decides both "is this financial" and "what's in it". applyAiBatchResult resolves it.
        if (aiAlwaysUsable()) {
            rawDao.updateStatus(rawId, RawStatus.PENDING_AI, null)
            enqueueAiBatch()
            return null
        }

        return runRegexPipeline(rawId, msg)
    }

    /**
     * True unless the message is one that never records money moving: failed the generic body
     * filter, or a known bank layout for reminders, failures and repeat confirmations.
     */
    private fun recordsTransaction(msg: SmsMessage): Boolean {
        val read = BankSmsReader.read(msg.body) ?: return FinancialSmsFilter.isFinancial(msg) && !MerchantReceipt.matches(msg)
        return read.kind != SmsKind.NOT_A_TRANSACTION
    }

    /** Known bank layouts first (exact fields), then the learned and built-in regex patterns. */
    private fun match(msg: SmsMessage, patterns: List<CompiledPattern>): MatchResult? {
        val read = BankSmsReader.read(msg.body) ?: return engine.match(msg, patterns, primaryCurrency())
        if (read.kind == SmsKind.NOT_A_TRANSACTION) return null
        return MatchResult(
            patternId = 0,
            transaction = ParsedTransaction(
                amountMinor = read.amountMinor,
                currency = read.currency,
                direction = read.direction,
                accountKey = read.accountKey ?: "Unknown",
                counterparty = read.party ?: read.otherAccount?.let { "A/c $it" } ?: "Unknown",
                balanceMinor = null,
                referenceId = read.reference,
                occurredAt = msg.receivedAt,
                channel = read.channel,
            ),
            read = read,
        )
    }

    /** Free (and AI-fallback) path: body filter → promo guard → regex match → persist. */
    private suspend fun runRegexPipeline(rawId: Long, msg: SmsMessage): TransactionEntity? {
        if (!recordsTransaction(msg)) {
            rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
            return null
        }

        // Fast promotional guard: check the in-memory cache of saved exclusion regexes.
        // The AI-backed batch check runs later in PromotionalCheckWorker so it never blocks here.
        if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
            rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
            return null
        }

        var result = match(msg, patternRepo.compiled())
        var patternId = result?.patternId

        if (result == null) {
            patternId = tryLearnPattern(rawId, msg)
            if (patternId != null) {
                result = match(msg, patternRepo.compiled())
            }
        }

        if (result == null) {
            rawDao.updateStatus(rawId, RawStatus.UNPARSED, null)
            return null
        }

        patternId?.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
        val txn = persistTransaction(rawId, msg, result)
        rawDao.updateStatus(rawId, RawStatus.PARSED, patternId?.takeIf { it > 0 })
        return txn.takeIf { !it.isDuplicate }
    }

    /**
     * Resolves one [raw] row after the debounced AI batch call returns. [result] is null when
     * the AI call failed outright or omitted this row's index — in that case the raw SMS is run
     * through the same regex pipeline Free users use. Otherwise the AI's classification decides
     * IGNORED vs. PARSED/UNPARSED, using its regex (once validated) the same way a learned pattern
     * would be — never trusting AI-extracted field values directly.
     */
    suspend fun applyAiBatchResult(raw: RawSmsEntity, result: AiSmsResult?): TransactionEntity? {
        val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)

        if (result == null) {
            return runRegexPipeline(raw.id, msg)
        }

        if (!result.isFinancial || result.isReminder) {
            // A reminder ("Rs 129 will be deducted", "EMI due on...") describes money that
            // hasn't moved yet — recording it as a transaction would double-count once the real
            // debit/credit SMS arrives later.
            rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
            return null
        }

        val learnedPatternId = result.bodyRegex?.let {
            validateAndSavePattern(msg, it, result.senderRegex, result.name ?: "AI-learned pattern", viaAi = true)
        }

        var matchResult = match(msg, patternRepo.compiled())
        if (matchResult == null) {
            rawDao.updateStatus(raw.id, RawStatus.UNPARSED, null)
            return null
        }

        // The AI can disambiguate currency using context (sender bank/country) a bare regex
        // symbol match can't see — e.g. "$" alone doesn't say USD vs SGD vs AUD. Unlike
        // amount/party (which stay regex-only, see the class doc above), a wrong currency guess
        // doesn't fabricate money, so it's safe to prefer here when the AI offered one.
        if (result.currency != null && result.currency != matchResult.transaction.currency) {
            matchResult = matchResult.copy(transaction = matchResult.transaction.copy(currency = result.currency))
        }

        val patternId = matchResult.patternId.takeIf { it > 0 } ?: learnedPatternId
        patternId?.let { patternRepo.incrementMatch(it) }
        val txn = persistTransaction(raw.id, msg, matchResult)
        rawDao.updateStatus(raw.id, RawStatus.PARSED, patternId?.takeIf { it > 0 })
        return txn.takeIf { !it.isDuplicate }
    }

    /**
     * Immediately re-parse a specific set of raw SMS using the current pattern set and run each
     * through the full [persistTransaction] pipeline (merchant extractor, categoriser, duplicate
     * detector). Used to give the user instant feedback after AI pattern teaching — the exact SMS
     * that were submitted to the teacher update right away; the full inbox backlog is handled
     * by the background PatternApplyWorker.
     *
     * Only the SMS that MATCH a pattern are updated; unmatched rows are left unchanged.
     * Returns how many rows were updated.
     */
    suspend fun reprocessSpecificSms(rawList: List<RawSmsEntity>): Int = withContext(Dispatchers.IO) {
        val patterns = patternRepo.compiled()
        var changed = 0
        for (raw in rawList) {
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            val result = match(msg, patterns) ?: continue
            result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
            txnRepo.deleteByRawSmsId(raw.id)
            persistTransaction(raw.id, msg, result)
            rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId.takeIf { it > 0 })
            changed++
        }
        if (changed > 0) linkMoneyFlows()
        return@withContext changed
    }

    /**
     * Re-run the filter + pattern match over every SMS currently stuck in UNPARSED. Newly added
     * builtin patterns turn matches into transactions (→ PARSED); the tightened financial filter
     * turns non-transactions into IGNORED. Does NOT invoke the AI/heuristic generator — bulk
     * backlog clearing stays offline and free. Returns how many rows changed status.
     */
    suspend fun reprocessUnparsed(): Int {
        val startedAt = System.currentTimeMillis()
        val patterns = patternRepo.compiled()
        var changed = 0
        for (raw in rawDao.listByStatus(RawStatus.UNPARSED)) {
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            if (!recordsTransaction(msg)) {
                rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                changed++
                continue
            }
            if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
                rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                changed++
                continue
            }
            val result = match(msg, patterns) ?: continue
            result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
            persistTransaction(raw.id, msg, result)
            rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId.takeIf { it > 0 })
            changed++
        }
        recordRegexRun(System.currentTimeMillis() - startedAt, changed)
        if (changed > 0) linkMoneyFlows()
        return changed
    }

    /**
     * Premium-only backlog rescue. [process] only ever routes freshly-received/imported SMS to
     * the AI batch ([enqueueAiBatch]) — years of SMS already sitting UNPARSED from before Premium
     * was turned on (or from before this SMS's format had a learned pattern) never get a second
     * look, because a plain inbox re-scan is incremental and skips anything already ingested (see
     * [online.velozen.spendvault.sms.SmsImporter]'s `since` cursor) and bulk reprocessing
     * ([reprocessUnparsed]/[reprocessAllSms]) deliberately never calls the AI. This is what lets
     * "Re-scan SMS inbox" actually reach that backlog: it requeues every UNPARSED row as
     * PENDING_AI in one statement and kicks the batch once. No-op on Free (or if AI isn't
     * configured) — PENDING_AI rows would otherwise sit there forever, since only the AI batch
     * worker drains that status. Returns how many rows were requeued.
     */
    suspend fun requeueUnparsedForAi(): Int {
        if (!aiAlwaysUsable()) return 0
        val count = rawDao.requeueUnparsedForAi()
        if (count > 0) enqueueAiBatch()
        return count
    }

    /**
     * Targeted reprocess triggered when one or more patterns are created or modified.
     *
     * Only processes two narrow sets:
     * 1. SMS rows whose [RawSmsEntity.patternId] is in [patternIds] — these were previously parsed
     *    by the patterns that just changed and must be re-matched against the updated regexes.
     * 2. All [RawStatus.UNPARSED] rows — they may now match the new/updated patterns.
     *
     * Every other PARSED row is left untouched, making this vastly cheaper than [reprocessAllSms]
     * when only a handful of SMS share the affected pattern.
     *
     * Returns the number of rows whose status or transaction data changed.
     */
    suspend fun reprocessForPatterns(patternIds: List<Long>): Int = withContext(Dispatchers.IO) {
        if (patternIds.isEmpty()) return@withContext reprocessAllSms()

        val startedAt = System.currentTimeMillis()
        val patterns = patternRepo.compiled()
        var changed = 0

        val affectedByPattern: List<RawSmsEntity> = patternIds
            .flatMap { id -> rawDao.listByPatternId(id) }
            .distinctBy { it.id }

        val unparsed: List<RawSmsEntity> = rawDao.listByStatus(RawStatus.UNPARSED)

        val toProcess: List<RawSmsEntity> = (affectedByPattern + unparsed).distinctBy { it.id }

        _progress.value = SmsProcessingProgress(current = 0, total = toProcess.size, isProcessing = true)

        val existingTxnsMap = txnRepo.getAllTransactions()
            .filter { it.rawSmsId != null }
            .associateBy { it.rawSmsId!! }

        for ((index, raw) in toProcess.withIndex()) {
            _progress.value = SmsProcessingProgress(
                current = index + 1,
                total = toProcess.size,
                isProcessing = true,
            )
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            val existing = existingTxnsMap[raw.id]

            if (!recordsTransaction(msg)) {
                if (existing != null && existing.userVerified) continue
                if (existing != null || raw.status != RawStatus.IGNORED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                    changed++
                }
                continue
            }

            if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
                if (existing != null && existing.userVerified) continue
                if (existing != null || raw.status != RawStatus.IGNORED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                    changed++
                }
                continue
            }

            val result = match(msg, patterns)
            if (result != null) {
                val matchedPattern = patterns.firstOrNull { it.id == result.patternId }
                val isUserPattern = matchedPattern != null && matchedPattern.priority >= LEARNED_PRIORITY
                if (existing != null && existing.userVerified && !isUserPattern) continue
                txnRepo.deleteByRawSmsId(raw.id)
                result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                persistTransaction(raw.id, msg, result)
                rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId.takeIf { it > 0 })
                changed++
            } else {
                if (existing != null && existing.userVerified) continue
                if (existing != null || raw.status != RawStatus.UNPARSED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.UNPARSED, null)
                    changed++
                }
            }
        }

        _progress.value = SmsProcessingProgress(isProcessing = false)
        recordRegexRun(System.currentTimeMillis() - startedAt, toProcess.size)
        if (changed > 0) linkMoneyFlows()
        return@withContext changed
    }

    suspend fun reprocessAllSms(): Int = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val patterns = patternRepo.compiled()
        val userPatterns = patterns.filter { it.priority >= LEARNED_PRIORITY }
        var changed = 0
        val rawMessages = rawDao.listByStatus(RawStatus.UNPARSED) + rawDao.listByStatus(RawStatus.PARSED)
        
        _progress.value = SmsProcessingProgress(current = 0, total = rawMessages.size, isProcessing = true)

        // Fetch all transactions once and build a rawSmsId-to-transaction lookup map
        val existingTxnsMap = txnRepo.getAllTransactions()
            .filter { it.rawSmsId != null }
            .associateBy { it.rawSmsId!! }

        for ((index, raw) in rawMessages.withIndex()) {
            _progress.value = SmsProcessingProgress(current = index + 1, total = rawMessages.size, isProcessing = true)
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            val existing = existingTxnsMap[raw.id]
            if (!recordsTransaction(msg)) {
                if (existing != null && existing.userVerified) {
                    continue
                }
                if (existing != null || raw.status != RawStatus.IGNORED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                    changed++
                }
                continue
            }

            if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
                if (existing != null && existing.userVerified) continue
                if (existing != null || raw.status != RawStatus.IGNORED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                    changed++
                }
                continue
            }

            // OPTIMIZATION: If already parsed, only reprocess if it matches a user pattern
            if (raw.status == RawStatus.PARSED) {
                val matchesUserPattern = userPatterns.any { pat ->
                    (pat.sender == null || pat.sender.containsMatchIn(raw.sender)) &&
                    pat.body.containsMatchIn(raw.body)
                }
                if (!matchesUserPattern) {
                    continue
                }
            }

            val result = match(msg, patterns)
            if (result != null) {
                val matchedPattern = patterns.firstOrNull { it.id == result.patternId }
                val isUserPattern = matchedPattern != null && matchedPattern.priority >= LEARNED_PRIORITY
                if (existing != null && existing.userVerified && !isUserPattern) {
                    continue
                }
                txnRepo.deleteByRawSmsId(raw.id)
                result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                persistTransaction(raw.id, msg, result)
                rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId.takeIf { it > 0 })
                changed++
            } else {
                if (existing != null && existing.userVerified) {
                    continue
                }
                if (existing != null || raw.status != RawStatus.UNPARSED) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.UNPARSED, null)
                    changed++
                }
            }
        }
        _progress.value = SmsProcessingProgress(isProcessing = false)
        recordRegexRun(System.currentTimeMillis() - startedAt, rawMessages.size)
        if (changed > 0) linkMoneyFlows()
        return@withContext changed
    }



    /**
     * Re-run the full pipeline (body filter → pattern match → persist) for IGNORED raw SMS whose
     * senders were just confirmed as financial by the AI classifier. Skips the sender-classification
     * gate (the caller has already saved them as financial). Returns the count of rows recovered.
     */
    suspend fun reprocessIgnoredForSenders(senderNames: List<String>): Int = withContext(Dispatchers.IO) {
        val patterns = patternRepo.compiled()
        var recovered = 0
        for (senderName in senderNames) {
            for (raw in rawDao.listIgnoredForSender(senderName)) {
                val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
                if (!recordsTransaction(msg)) continue
                val result = match(msg, patterns)
                if (result != null) {
                    result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                    txnRepo.deleteByRawSmsId(raw.id)
                    persistTransaction(raw.id, msg, result)
                    rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId.takeIf { it > 0 })
                    recovered++
                } else {
                    rawDao.updateStatus(raw.id, RawStatus.UNPARSED, null)
                    recovered++
                }
            }
        }
        if (recovered > 0) linkMoneyFlows()
        return@withContext recovered
    }

    /**
     * Tries three side-effect paths on every inbound SMS:
     * 1. Card-bill statement → upsert newest [CardBillEntity].
     * 2. Card-payment confirmation → left to [linkMoneyFlows], which marks the bill paid.
     * 3. Standalone balance notification → upsert [BalanceSnapshotEntity].
     */
    private suspend fun captureCardBill(rawId: Long, msg: SmsMessage) {
        // Path 1: statement
        val bill = CardBillParser.parse(msg.sender, msg.body, msg.receivedAt)
        if (bill != null) {
            // Phone bills and loan reminders also say "total due": keep only real card tails from banks.
            if (!bill.cardKey.startsWith("••••") || !FinancialSenderFilter.isFinancialSender(msg)) return
            val existing = cardBillDao.get(bill.cardKey)
            // Due-date reminders repeat a statement. Keep the first one, or payments made between
            // the statement and the reminder would stop counting towards it.
            val sameStatement = existing?.dueDate != null && existing.dueDate == bill.dueDate
            val replaces = when {
                existing == null -> true
                sameStatement -> bill.statementAt <= existing.statementAt
                else -> bill.statementAt >= existing.statementAt
            }
            if (replaces) {
                cardBillDao.upsert(
                    CardBillEntity(
                        cardKey = bill.cardKey,
                        totalDueMinor = bill.totalDueMinor,
                        minDueMinor = bill.minDueMinor,
                        currency = bill.currency,
                        dueDate = bill.dueDate,
                        statementAt = bill.statementAt,
                        rawSmsId = rawId,
                        updatedAt = System.currentTimeMillis(),
                        statementCycleDay = bill.statementCycleDay,
                    ),
                )
            }
            return  // statement and payment are mutually exclusive
        }

        // Path 2: payment confirmation. linkMoneyFlows applies it to the bill; it quotes no balance.
        if (CardBillParser.parsePayment(msg.sender, msg.body, msg.receivedAt) != null) return

        // Path 3: standalone balance snapshot
        captureBalanceSnapshot(msg)
    }

    /**
     * Path 3 of the SMS side-effects: a standalone balance-notification SMS (no transaction) →
     * upsert the latest [BalanceSnapshotEntity] for that account, keeping only the newest
     * observation. Backed by [BalanceUpdateParser]. Returns true if a snapshot was written.
     */
    private suspend fun captureBalanceSnapshot(msg: SmsMessage): Boolean {
        val snapshot = BalanceUpdateParser.parse(msg.sender, msg.body, msg.receivedAt) ?: return false
        val existing = balanceSnapshotDao.get(snapshot.accountKey)
        if (existing == null || snapshot.observedAt >= existing.observedAt) {
            balanceSnapshotDao.upsert(
                BalanceSnapshotEntity(
                    accountKey = snapshot.accountKey,
                    balanceMinor = snapshot.balanceMinor,
                    isCard = snapshot.isCard,
                    currency = snapshot.currency,
                    observedAt = snapshot.observedAt,
                ),
            )
            return true
        }
        return false
    }

    /**
     * One-off backfill of [BalanceSnapshotEntity] rows from every stored raw SMS. The standalone
     * balance parser ([BalanceUpdateParser]) only runs in [process] for freshly-received SMS, so
     * periodic balance alerts imported before this logic existed (or before the parser recognised
     * them) are not yet reflected. Iterating oldest-first means the newest observation per account
     * wins. Returns how many snapshots were written/updated.
     */
    suspend fun backfillBalanceSnapshots(): Int = withContext(Dispatchers.IO) {
        var written = 0
        for (raw in rawDao.all()) {
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            if (captureBalanceSnapshot(msg)) written++
        }
        return@withContext written
    }

    /**
     * One-time, non-destructive balance backfill. For every transaction missing a [balanceMinor]
     * but whose source SMS quotes an "Avl Bal" / "A/c Bal", fill that balance in place — leaving
     * the category, tags, dedupe status and user edits untouched. Lets the Accounts screen show a
     * current balance for accounts parsed before balance enrichment existed, without a full reparse.
     * Returns how many rows were updated.
     */
    suspend fun backfillBalances(): Int = withContext(Dispatchers.IO) {
        var updated = 0
        for (txn in txnRepo.getAllTransactions()) {
            if (txn.balanceMinor != null) continue
            val rawId = txn.rawSmsId ?: continue
            val raw = rawDao.getById(rawId) ?: continue
            val bal = BalanceExtractor.extractMinor(raw.body) ?: continue
            txnRepo.update(txn.copy(balanceMinor = bal))
            updated++
        }
        return@withContext updated
    }

    /** Feed an unrecognised SMS to the generator; validate and store the pattern. */
    private suspend fun tryLearnPattern(rawId: Long, msg: SmsMessage): Long? {
        val gen = generator.generate(msg.body, msg.sender) ?: return null
        if (gen.viaAi) rawDao.updateAiDebug(rawId, gen.promptText, gen.responseText)
        return validateAndSavePattern(msg, gen.bodyRegex, gen.senderRegex, gen.name, gen.viaAi, gen.template)
    }

    /**
     * Validates that [bodyRegex] (optionally paired with [senderRegex]) actually extracts a
     * transaction from [msg], then persists it as a learned pattern. Shared by [tryLearnPattern]
     * (single-SMS AI/heuristic fallback) and [applyAiBatchResult] (Premium batch AI result).
     */
    private suspend fun validateAndSavePattern(
        msg: SmsMessage,
        bodyRegex: String,
        senderRegex: String?,
        name: String,
        viaAi: Boolean,
        template: PatternTemplate? = null,
    ): Long? {
        val body = runCatching { PatternRegex.compile(bodyRegex) }.getOrNull() ?: return null
        val sender = senderRegex?.let { runCatching { Regex(it) }.getOrNull() }
        // Validate: the generated pattern must actually extract a transaction from its source.
        val candidate = CompiledPattern(id = 0, priority = LEARNED_PRIORITY, body = body, sender = sender)
        engine.match(msg, listOf(candidate)) ?: return null

        return patternRepo.savePattern(
            SmsPatternEntity(
                name = name,
                senderRegex = senderRegex,
                bodyRegex = bodyRegex,
                priority = LEARNED_PRIORITY,
                source = if (viaAi) PatternSource.AI else PatternSource.HEURISTIC,
                sampleSms = msg.body,
                template = template?.template,
                fieldMapJson = template?.let { JSONObject(it.fieldMap as Map<*, *>).toString() },
                senderKey = SenderPattern.forSender(msg.sender)?.key,
            ),
        )
    }

    private suspend fun persistTransaction(rawId: Long, msg: SmsMessage, result: MatchResult): TransactionEntity {
        val entity = buildTransaction(rawId, msg, result, existingId = null)
        return entity.copy(id = txnRepo.insert(entity))
    }

    /** Turns a parse into a row ready to store. [existingId] is the row being rebuilt, if any. */
    private suspend fun buildTransaction(
        rawId: Long,
        msg: SmsMessage,
        result: MatchResult,
        existingId: Long?,
    ): TransactionEntity {
        val raw = result.transaction
        val read = result.read
        val p = if (read != null) {
            // A known layout: its fields are exact, so only tidy the name.
            val named = read.party != null && read.party != BankSmsReader.CARD_PAYMENT_PARTY
            if (named) raw.copy(counterparty = merchantRepo.resolveDisplay(raw.counterparty)) else raw
        } else {
            // Enrich the pattern output: better card/account tail and a resolved merchant name.
            // The sender is a fallback whenever body extraction found nothing: its brand is more
            // reliable than a pattern-captured counterparty (which may be a phone number or
            // aggregator code like "CAS" from "CAS*Swiggy").
            val rawMerchant = MerchantExtractor.extract(msg.body) ?: MerchantExtractor.extractFromSender(msg.sender)
            val merchantName = when {
                rawMerchant != null -> merchantRepo.resolveDisplay(rawMerchant)
                raw.counterparty != "Unknown" -> merchantRepo.resolveDisplay(raw.counterparty)
                else -> raw.counterparty
            }
            val isCash = raw.direction == TxnDirection.DEBIT && CASH_RE.containsMatchIn(msg.body)
            raw.copy(
                accountKey = AccountExtractor.extract(msg.body) ?: raw.accountKey,
                counterparty = when {
                    isCash -> CASH_NAME
                    // The bank gives no shop name, and the sender's name would read as one.
                    POS_RE.containsMatchIn(msg.body) -> "Card purchase"
                    else -> merchantName
                },
                channel = if (isCash) Channel.ATM else raw.channel,
            )
        }
        val amountBaseMinor = fxRepo.convert(p.amountMinor, p.currency, primaryCurrency())

        val candidates = txnRepo.findCandidates(
            amount = p.amountMinor,
            account = p.accountKey,
            direction = p.direction.name,
            from = p.occurredAt - DAY,
            to = p.occurredAt + DAY,
        ).filter {
            // While rebuilding, a hidden copy must not hide its own original in return.
            existingId == null || (it.id != existingId && !it.isDuplicate)
        }
        val verdict = DuplicateDetector.classify(p, candidates)
        val isDuplicate = verdict is DuplicateDetector.Verdict.Duplicate

        // Merchant echo: a CREDIT the user never received — the merchant (e.g. Jio) acknowledging
        // a payment you already made. Suppress it so the real debit stands as the spend.
        val echoedDebit = if (!isDuplicate && read == null && p.direction == TxnDirection.CREDIT) {
            val recentDebits = txnRepo.findByAmountDirection(
                amount = p.amountMinor,
                direction = TxnDirection.DEBIT.name,
                from = p.occurredAt - MerchantEchoDetector.WINDOW_MS,
                to = p.occurredAt + MerchantEchoDetector.WINDOW_MS,
            )
            MerchantEchoDetector.echoedDebit(p, msg.body, recentDebits)
        } else {
            null
        }
        val isEcho = echoedDebit != null

        val onCard = read != null && read.kind != SmsKind.BANK
        val isSalary = !onCard && p.direction == TxnDirection.CREDIT && (
            SALARY_RE.containsMatchIn(msg.body) ||
            (p.counterparty.isNotBlank() && p.counterparty != "Unknown" && txnRepo.hasHistoricalIncome(p.counterparty, CATEGORY_INCOME))
        )
        // Mutual-fund / brokerage movements are not spend: the money is still the user's.
        val isInvestment = !onCard && ((INVESTMENT_RE.containsMatchIn(msg.body) && !REWARD_RE.containsMatchIn(msg.body)) || InvestmentPayee.matches(p.counterparty))
        // Borrowed or matured money arriving is not income either.
        val isOwnFunds = !onCard && p.direction == TxnDirection.CREDIT && OWN_FUNDS_RE.containsMatchIn(msg.body)
        val byName = categoryRepo.categorizer().categorize(p.counterparty)
        val categoryId = when {
            isInvestment -> DefaultCategories.INVESTMENT_ID
            isOwnFunds -> CATEGORY_TRANSFERS
            isSalary || (p.direction == TxnDirection.CREDIT && REMITTANCE_RE.containsMatchIn(msg.body)) -> CATEGORY_INCOME
            byName == null && p.counterparty == CASH_NAME -> CATEGORY_OTHER
            byName == null && p.direction == TxnDirection.DEBIT && DUES_RE.containsMatchIn(msg.body) -> CATEGORY_BILLS
            // An unexplained NEFT/RTGS credit is nearly always someone paying the user.
            byName == null && p.direction == TxnDirection.CREDIT &&
                (p.channel == Channel.NEFT || p.channel == Channel.RTGS) -> CATEGORY_INCOME
            else -> byName
        }

        val groupId = when (verdict) {
            is DuplicateDetector.Verdict.Duplicate -> verdict.groupId
            is DuplicateDetector.Verdict.Probable -> verdict.groupId
            DuplicateDetector.Verdict.Unique -> null
        }
        // Make sure the original member also carries the group id so they cluster in Review.
        val originalId = when (verdict) {
            is DuplicateDetector.Verdict.Duplicate -> verdict.originalId
            is DuplicateDetector.Verdict.Probable -> verdict.originalId
            DuplicateDetector.Verdict.Unique -> null
        }
        // A certain duplicate is hidden already, so its original needs no question mark.
        if (verdict is DuplicateDetector.Verdict.Probable && groupId != null && originalId != null) {
            candidates.firstOrNull { it.id == originalId && it.dupGroupId == null }
                ?.let { txnRepo.update(it.copy(dupGroupId = groupId)) }
        }

        return TransactionEntity(
            id = existingId ?: 0,
            rawSmsId = rawId,
            amountMinor = p.amountMinor,
            currency = p.currency,
            amountBaseMinor = amountBaseMinor,
            direction = p.direction.name,
            accountKey = p.accountKey,
            counterparty = p.counterparty,
            balanceMinor = p.balanceMinor ?: BalanceExtractor.extractMinor(msg.body),
            referenceId = p.referenceId,
            occurredAt = p.occurredAt,
            channel = p.channel.name,
            categoryId = categoryId,
            tags = merchantRepo.tagsFor(p.counterparty),
            dupGroupId = groupId ?: echoedDebit?.let { it.dupGroupId ?: "grp-${it.id}" },
            isDuplicate = isDuplicate || isEcho,
            excludedFromExpense = isInvestment || isOwnFunds || isEcho ||
                merchantRepo.isExcluded(p.counterparty),
        )
    }

    // ── Money that only moved around ─────────────────────────────────────────────────────

    private val linkLock = Mutex()

    /** Learned once per process from the whole history, then extended as messages arrive. */
    private var identity: OwnIdentity? = null

    /** Handles one message that just arrived: store it, then link it to its other half. */
    suspend fun processAndLink(msg: SmsMessage): TransactionEntity? {
        val txn = process(msg)
        if (txn == null) {
            // "Your NEFT was credited" can arrive after the credit it explains.
            if (MoneyFlowLinker.confirmsOwnTransfer(msg.body)) linkMoneyFlows(around = msg.receivedAt)
            return null
        }
        linkMoneyFlows(around = txn.occurredAt)
        return (txnRepo.getById(txn.id) ?: txn).takeIf { !it.isDuplicate }
    }

    /**
     * Pairs self-transfers and card bill payments (see [MoneyFlowLinker]) and updates how much of
     * each card's bill is paid. Looks at the whole history, or only near [around] for one new
     * message. Returns how many transactions changed.
     */
    suspend fun linkMoneyFlows(around: Long? = null): Int = withContext(Dispatchers.IO) {
        linkLock.withLock {
            val all = txnRepo.getAllTransactions()
            val known = identity
            val nearby = around != null && known != null
            val inputs: List<FlowInput>
            val confirmations: List<String>
            if (nearby) {
                val period = (around!! - MoneyFlowLinker.LOOKBACK_MS)..(around + MoneyFlowLinker.LOOKBACK_MS)
                inputs = all.filter { it.occurredAt in period && it.rawSmsId != null && !it.isDuplicate }
                    .mapNotNull { t -> rawDao.getById(t.rawSmsId!!)?.let { FlowInput(t, it.body) } }
                confirmations = rawDao.ignoredBodiesSince(period.first)
            } else {
                val raws = rawDao.all()
                val bodies = raws.associate { it.id to it.body }
                inputs = all.filter { !it.isDuplicate }.mapNotNull { t -> bodies[t.rawSmsId]?.let { FlowInput(t, it) } }
                confirmations = raws.filter { it.status == RawStatus.IGNORED }.map { it.body }
            }
            val result = MoneyFlowLinker.link(inputs, confirmations, known ?: OwnIdentity())
            identity = result.identity
            result.changed.forEach { txnRepo.update(it) }

            val updated = result.changed.associateBy { it.id }
            refreshBillPayments(all.map { updated[it.id] ?: it })
            result.changed.size
        }
    }

    private suspend fun refreshBillPayments(txns: List<TransactionEntity>) {
        for (bill in cardBillDao.all()) {
            val payments = CardPayments.rows(txns, bill.cardKey, bill.statementAt)
            val paid = payments.sumOf { it.amountBaseMinor }
            if (paid > (bill.paidAmountMinor ?: 0L)) {
                cardBillDao.markPaid(bill.cardKey, payments.maxOf { it.occurredAt }, paid)
            }
        }
    }

    /**
     * Re-reads every stored SMS with the current parser and updates the transactions in place, so
     * improvements reach history that was parsed by an older version. Rows the user verified are
     * left alone, transactions the user deleted stay deleted, and notes, receipts and splits are
     * kept. Returns how many rows changed.
     */
    suspend fun refreshHistory(
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        merchantRepo.forgetOutdatedNames()
        val patterns = patternRepo.compiled()
        val existing = dropRepeatedRows()
        val raws = rawDao.all().filter { it.status != RawStatus.PENDING && it.status != RawStatus.PENDING_AI }
        cardBillDao.all().filter { !it.cardKey.startsWith("••••") }.forEach { cardBillDao.delete(it.cardKey) }
        var changed = 0
        for ((index, raw) in raws.withIndex()) {
            if (index % 100 == 0) onProgress(index, raws.size)
            val msg = SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt)
            captureCardBill(raw.id, msg)
            val old = existing[raw.id]
            if (old != null && (old.userVerified || old.cardPaymentKey != null)) {
                // The user's choices stay; bank wording an older version left in the name goes.
                if (MerchantNormalizer.hasUpiSuffix(old.counterparty)) {
                    txnRepo.update(old.copy(counterparty = merchantRepo.resolveDisplay(old.counterparty)))
                    changed++
                }
                continue
            }
            if (old == null && raw.status == RawStatus.PARSED) continue // deleted by the user

            if (!recordsTransaction(msg)) {
                if (old != null && old.note == null && old.receiptUri == null && !old.isSplit) {
                    txnRepo.deleteByRawSmsId(raw.id)
                    rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                    changed++
                }
                continue
            }
            val result = match(msg, patterns) ?: continue
            if (old == null) {
                // Newly readable: only from senders already trusted as financial.
                if (result.read == null) continue
                val trusted = senderClassificationDao.get(raw.sender)?.isFinancial ?: FinancialSenderFilter.isFinancialSender(msg)
                if (!trusted) continue
                persistTransaction(raw.id, msg, result)
                rawDao.updateStatus(raw.id, RawStatus.PARSED, null)
                changed++
                continue
            }
            val fresh = buildTransaction(raw.id, msg, result, existingId = old.id)
            val wasAutoLinked = old.categoryId == CATEGORY_TRANSFERS
            val merged = fresh.copy(
                categoryId = fresh.categoryId ?: old.categoryId.takeUnless { wasAutoLinked },
                excludedFromExpense = fresh.excludedFromExpense || (old.excludedFromExpense && !wasAutoLinked && !old.isDuplicate),
                balanceMinor = fresh.balanceMinor ?: old.balanceMinor,
                dupGroupId = fresh.dupGroupId ?: old.dupGroupId,
                note = old.note,
                tags = old.tags ?: fresh.tags,
                receiptUri = old.receiptUri,
                isSplit = old.isSplit,
                aiCategorizeAttempted = old.aiCategorizeAttempted,
            )
            if (merged != old) {
                txnRepo.update(merged)
                changed++
            }
        }
        identity = null
        changed += linkMoneyFlows()
        clearSettledDuplicateFlags()
        changed
    }

    /**
     * Older versions could store one SMS as two transactions. Keeps the row the user touched, else
     * the first (the one messages link to), and returns the surviving rows by raw SMS id.
     */
    private suspend fun dropRepeatedRows(): Map<Long, TransactionEntity> =
        txnRepo.getAllTransactions().filter { it.rawSmsId != null }.groupBy { it.rawSmsId!! }.mapValues { (_, rows) ->
            val keep = rows.sortedBy { it.id }.maxBy { t ->
                when {
                    t.userVerified -> 2
                    t.note != null || t.receiptUri != null || t.isSplit || t.cardPaymentKey != null -> 1
                    else -> 0
                }
            }
            rows.forEach { if (it.id != keep.id) txnRepo.delete(it.id) }
            if (keep.isDuplicate && rows.any { !it.isDuplicate }) {
                keep.copy(isDuplicate = false).also { txnRepo.update(it) }
            } else {
                keep
            }
        }

    /** "duplicate?" is a question about two visible rows; drop it where only one is left. */
    private suspend fun clearSettledDuplicateFlags() {
        txnRepo.getAllTransactions().filter { it.dupGroupId != null && !it.isDuplicate }
            .groupBy { it.dupGroupId }.values
            .filter { it.size == 1 }
            .forEach { txnRepo.update(it.single().copy(dupGroupId = null)) }
    }

    internal companion object {
        const val DAY = 86_400_000L
        const val LEARNED_PRIORITY = 60 // above broad built-ins, learned-format specific
        /** Bump when parsing improves enough that stored history should be re-read. */
        const val PARSER_VERSION = 5
        const val CATEGORY_TRANSFERS = DefaultCategories.TRANSFERS_ID
        const val CATEGORY_INCOME = DefaultCategories.INCOME_ID
        const val CATEGORY_BILLS = 5L
        const val CATEGORY_OTHER = 11L
        const val CASH_NAME = "Cash withdrawal"
        val CASH_RE = Regex("(?i)\\bcash\\s+withdraw|\\bcash\\s+wdl\\b|\\bwithdrawn\\s+(?:from|at)\\b")
        val POS_RE = Regex("(?i)\\bon\\s+account\\s+of\\s+POS\\s+transaction\\b")

        /** Money wired in from abroad: "Info IRM*USD…". */
        val REMITTANCE_RE = Regex("\\bIRM\\*")

        /** Loan and other standing mandates, and tax. */
        val DUES_RE = Regex("(?i)\\bUMRN\\b|\\bEMI\\b(?!\\s*(?:option|avail|\\?))|\\btax\\s+payment\\b|\\bCBDT\\b")
        val OWN_FUNDS_RE = Regex("(?i)\\b(?:loan|closure\\s+proc|fd\\s+(?:closure|maturity)|fixed\\s+deposit)")
        val SALARY_RE = Regex("(?i)\\b(salary|payroll|wages|stipend|sal|pension|allowance|reimbursement|reimb|payout|direct deposit|direct dep|nach|ecs|ach)\\b")
        /** "Redemption" of reward points is a fee, not a fund sale. */
        val REWARD_RE = Regex("(?i)\\breward")
        val INVESTMENT_RE = Regex("(?i)\\b(sip|folio|elss|redemption|settlement|mutual fund)\\b")
    }
}
