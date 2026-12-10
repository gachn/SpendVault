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
import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.SelfTransferDetector
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.MatchResult
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.parser.model.TxnDirection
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

    suspend fun process(msg: SmsMessage): TransactionEntity? {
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
        if (rawId == -1L) return null // identical SMS already ingested
        return classifyAndParse(rawId, msg)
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
                classifyAndParse(raw.id, SmsMessage(sender = raw.sender, body = raw.body, receivedAt = raw.receivedAt))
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

    /** Free (and AI-fallback) path: body filter → promo guard → regex match → persist. */
    private suspend fun runRegexPipeline(rawId: Long, msg: SmsMessage): TransactionEntity? {
        if (!FinancialSmsFilter.isFinancial(msg)) {
            rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
            return null
        }

        // Fast promotional guard: check the in-memory cache of saved exclusion regexes.
        // The AI-backed batch check runs later in PromotionalCheckWorker so it never blocks here.
        if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
            rawDao.updateStatus(rawId, RawStatus.IGNORED, null)
            return null
        }

        var result = engine.match(msg, patternRepo.compiled(), primaryCurrency())
        var patternId = result?.patternId

        if (result == null) {
            patternId = tryLearnPattern(rawId, msg)
            if (patternId != null) {
                result = engine.match(msg, patternRepo.compiled(), primaryCurrency())
            }
        }

        if (result == null) {
            rawDao.updateStatus(rawId, RawStatus.UNPARSED, null)
            return null
        }

        patternId?.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
        val txn = persistTransaction(rawId, msg, result)
        rawDao.updateStatus(rawId, RawStatus.PARSED, patternId)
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

        var matchResult = engine.match(msg, patternRepo.compiled(), primaryCurrency())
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
        rawDao.updateStatus(raw.id, RawStatus.PARSED, patternId)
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
            val result = engine.match(msg, patterns, primaryCurrency()) ?: continue
            result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
            txnRepo.deleteByRawSmsId(raw.id)
            persistTransaction(raw.id, msg, result)
            rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId)
            changed++
        }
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
            if (!FinancialSmsFilter.isFinancial(msg)) {
                rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                changed++
                continue
            }
            if (promotionalChecker?.isKnownPromotional(msg.body) == true) {
                rawDao.updateStatus(raw.id, RawStatus.IGNORED, null)
                changed++
                continue
            }
            val result = engine.match(msg, patterns, primaryCurrency()) ?: continue
            result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
            persistTransaction(raw.id, msg, result)
            rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId)
            changed++
        }
        recordRegexRun(System.currentTimeMillis() - startedAt, changed)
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

            if (!FinancialSmsFilter.isFinancial(msg)) {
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

            val result = engine.match(msg, patterns, primaryCurrency())
            if (result != null) {
                val matchedPattern = patterns.firstOrNull { it.id == result.patternId }
                val isUserPattern = matchedPattern != null && matchedPattern.priority >= LEARNED_PRIORITY
                if (existing != null && existing.userVerified && !isUserPattern) continue
                txnRepo.deleteByRawSmsId(raw.id)
                result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                persistTransaction(raw.id, msg, result)
                rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId)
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
            if (!FinancialSmsFilter.isFinancial(msg)) {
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

            val result = engine.match(msg, patterns, primaryCurrency())
            if (result != null) {
                val matchedPattern = patterns.firstOrNull { it.id == result.patternId }
                val isUserPattern = matchedPattern != null && matchedPattern.priority >= LEARNED_PRIORITY
                if (existing != null && existing.userVerified && !isUserPattern) {
                    continue
                }
                txnRepo.deleteByRawSmsId(raw.id)
                result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                persistTransaction(raw.id, msg, result)
                rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId)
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
                if (!FinancialSmsFilter.isFinancial(msg)) continue
                val result = engine.match(msg, patterns, primaryCurrency())
                if (result != null) {
                    result.patternId.takeIf { it > 0 }?.let { patternRepo.incrementMatch(it) }
                    txnRepo.deleteByRawSmsId(raw.id)
                    persistTransaction(raw.id, msg, result)
                    rawDao.updateStatus(raw.id, RawStatus.PARSED, result.patternId)
                    recovered++
                } else {
                    rawDao.updateStatus(raw.id, RawStatus.UNPARSED, null)
                    recovered++
                }
            }
        }
        return@withContext recovered
    }

    /**
     * Tries three side-effect paths on every inbound SMS:
     * 1. Card-bill statement → upsert newest [CardBillEntity].
     * 2. Card-payment confirmation → mark the current bill as paid.
     * 3. Standalone balance notification → upsert [BalanceSnapshotEntity].
     */
    private suspend fun captureCardBill(rawId: Long, msg: SmsMessage) {
        // Path 1: statement
        val bill = CardBillParser.parse(msg.sender, msg.body, msg.receivedAt)
        if (bill != null) {
            val existing = cardBillDao.get(bill.cardKey)
            if (existing == null || bill.statementAt >= existing.statementAt) {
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

        // Path 2: payment confirmation
        val payment = CardBillParser.parsePayment(msg.sender, msg.body, msg.receivedAt)
        if (payment != null) {
            val existingBill = cardBillDao.get(payment.cardKey)
            if (existingBill != null && existingBill.paidAt == null) {
                val billAge = payment.paidAt - existingBill.statementAt
                // Only mark paid if within 60 days of the statement date
                if (billAge in 0L..60L * 86_400_000L) {
                    cardBillDao.markPaid(payment.cardKey, payment.paidAt, payment.amountMinor)
                }
            }
            return
        }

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
        // Enrich the pattern output: better card/account tail and a resolved merchant name.
        val raw = result.transaction
        val betterAccount = AccountExtractor.extract(msg.body)
        val rawMerchant = MerchantExtractor.extract(msg.body)
        // Use sender as a fallback whenever body extraction found nothing — the sender brand
        // is more reliable than a pattern-captured counterparty (which may be a phone number
        // or aggregator code like "CAS" from "CAS*Swiggy").
        val senderHint = if (rawMerchant == null) MerchantExtractor.extractFromSender(msg.sender) else null
        val merchantName = when {
            rawMerchant != null -> merchantRepo.resolveDisplay(rawMerchant)
            senderHint != null -> merchantRepo.resolveDisplay(senderHint)
            raw.counterparty != "Unknown" -> merchantRepo.resolveDisplay(raw.counterparty)
            else -> raw.counterparty
        }
        val p = raw.copy(
            accountKey = betterAccount ?: raw.accountKey,
            counterparty = merchantName,
        )
        val amountBaseMinor = fxRepo.convert(p.amountMinor, p.currency, primaryCurrency())

        val candidates = txnRepo.findCandidates(
            amount = p.amountMinor,
            account = p.accountKey,
            direction = p.direction.name,
            from = p.occurredAt - DAY,
            to = p.occurredAt + DAY,
        )
        val verdict = DuplicateDetector.classify(p, candidates)
        val isDuplicate = verdict is DuplicateDetector.Verdict.Duplicate

        // Self-transfer: opposite leg on another own account within the window → exclude both.
        val opposite = if (p.direction == TxnDirection.DEBIT) "CREDIT" else "DEBIT"
        val counterLeg = if (!isDuplicate) {
            txnRepo.findTransferCounterpart(
                amount = p.amountMinor,
                oppositeDirection = opposite,
                account = p.accountKey,
                from = p.occurredAt - SelfTransferDetector.WINDOW_MS,
                to = p.occurredAt + SelfTransferDetector.WINDOW_MS,
            )
        } else {
            null
        }
        val isSelfTransfer = counterLeg != null
        if (counterLeg != null) {
            txnRepo.update(
                counterLeg.copy(excludedFromExpense = true, categoryId = CATEGORY_TRANSFERS),
            )
        }

        // Merchant echo: a CREDIT the user never received — the merchant (e.g. Jio) acknowledging
        // a payment you already made. Suppress it so the real debit stands as the spend.
        val echoedDebit = if (!isDuplicate && !isSelfTransfer && p.direction == TxnDirection.CREDIT) {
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

        val isSalary = p.direction == TxnDirection.CREDIT && (
            SALARY_RE.containsMatchIn(msg.body) ||
            (p.counterparty.isNotBlank() && p.counterparty != "Unknown" && txnRepo.hasHistoricalIncome(p.counterparty, CATEGORY_INCOME))
        )
        // Mutual-fund / brokerage movements are not spend — file under Transfers and exclude,
        // same as self-transfers.
        val isInvestment = INVESTMENT_RE.containsMatchIn(msg.body)
        val categoryId = when {
            isSelfTransfer -> CATEGORY_TRANSFERS
            isInvestment -> CATEGORY_TRANSFERS
            isSalary -> CATEGORY_INCOME
            else -> categoryRepo.categorizer().categorize(p.counterparty)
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
        if (groupId != null && originalId != null) {
            candidates.firstOrNull { it.id == originalId && it.dupGroupId == null }
                ?.let { txnRepo.update(it.copy(dupGroupId = groupId)) }
        }

        val entity = TransactionEntity(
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
            excludedFromExpense = isSelfTransfer || isInvestment || isEcho ||
                merchantRepo.isExcluded(p.counterparty),
        )
        val id = txnRepo.insert(entity)
        return entity.copy(id = id)
    }

    internal companion object {
        const val DAY = 86_400_000L
        const val LEARNED_PRIORITY = 60 // above broad built-ins, learned-format specific
        const val CATEGORY_TRANSFERS = 10L // DefaultCategories "Transfers"
        const val CATEGORY_INCOME = 9L // DefaultCategories "Income"
        val SALARY_RE = Regex("(?i)\\b(salary|payroll|wages|stipend|sal|pension|allowance|reimbursement|reimb|payout|direct deposit|direct dep|nach|ecs|ach)\\b")
        val INVESTMENT_RE = Regex("(?i)\\b(sip|folio|elss|redemption|settlement|mutual fund)\\b")
    }
}
