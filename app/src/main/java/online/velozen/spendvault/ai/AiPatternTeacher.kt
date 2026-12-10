package online.velozen.spendvault.ai

import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.data.db.RawStatus
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.privacy.MaskedSms
import online.velozen.spendvault.util.AppLog
import online.velozen.spendvault.work.PatternApplyWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Orchestrates the AI "Teach" flow that turns unparsed SMS into regex parsing patterns.
 *
 * **Privacy (SPEC §5.7):** the AI only ever sees masked SMS ([PromptGenerator], PRIV-2/6). It
 * answers with a field map over the masked placeholders; the body regex is built on the device
 * from the masked template ([AiBatchResult]) and validated against the real SMS here.
 *
 * **Responsibility split:**
 * - AI is responsible for: which placeholder holds which field, senderRegex. Nothing else.
 * - The system (MerchantExtractor → MerchantResolver → pattern `party` group → Categoriser) is
 *   responsible for determining the merchant name, category, and emoji from the matched SMS body.
 *   The AI's `cleanMerchant`, `categoryName`, `logoEmoji` fields are intentionally ignored.
 *
 * **Execution phases:**
 * 1. **Fast (inline):** OpenRouter API call + regex normalisation + [saveAiPattern] DB write.
 *    Returns to the caller immediately so the UI can unblock.
 * 2. **Immediate reparse:** The specific SMS from the teaching session are re-parsed synchronously
 *    with the new pattern so the user sees the updated transaction card right away.
 * 3. **Background (WorkManager [PatternApplyWorker]):** [reprocessAllSms] over the full SMS
 *    backlog. Continues even after the user closes the screen.
 */
class AiPatternTeacher(private val container: AppContainer) {

    /** Outcome of the flag-gated AI "Teach" action. */
    sealed interface TeachResult {
        /** AI is off or no API key is configured — the caller must use the clipboard flow. */
        data object Fallback : TeachResult

        /**
         * AI ran and saved [patternCount] patterns. The specific teaching SMS are re-parsed
         * immediately; the full inbox reprocess runs in the background via [PatternApplyWorker].
         */
        data class Applied(val patternCount: Int) : TeachResult

        /** AI was attempted but failed (network/model error). */
        data class Error(val message: String) : TeachResult
    }

    /** True when the AI flag is on and a usable key exists (so the direct API path can run). */
    fun aiUsable(): Boolean = container.aiConfigStore.isUsable()

    /**
     * Build the masked "Teach with AI" prompt text for [smsList], for the clipboard flow. The
     * masked items are remembered so a reply pasted back later can be resolved
     * ([applyAiPatterns] without a list, [clipboardRegex]).
     */
    fun generatePrompt(smsList: List<RawSmsEntity>): String = PromptGenerator.generate(smsList)

    /**
     * Flag-gated AI pattern generation.
     *
     * When AI is enabled with a key, sends the prompt to OpenRouter, saves each valid pattern
     * (regex only — merchant/category is determined by the system, not the AI), immediately
     * re-parses the teaching SMS, and enqueues [PatternApplyWorker] for the full inbox.
     *
     * Otherwise returns [TeachResult.Fallback].
     */
    suspend fun teach(smsList: List<RawSmsEntity>): TeachResult {
        val store = container.aiConfigStore
        if (!store.isUsable()) {
            AppLog.aiSkipped("pattern_teach", "ai_disabled_or_no_key_or_not_premium")
            return TeachResult.Fallback
        }
        val key = store.effectiveKey() ?: return TeachResult.Fallback
        AppLog.aiProcessing("pattern_teach", "generating_prompt", mapOf("sms_count" to smsList.size))
        val prepared = PromptGenerator.prepare(smsList)
        val prompt = prepared.payload ?: run {
            AppLog.aiSkipped("pattern_teach", "no_sendable_sms (personal/otp/unknown are never sent)")
            return TeachResult.Error(PromptGenerator.NOTHING_SENDABLE)
        }
        return when (
            val r = container.openRouterClient.complete(
                key,
                store.effectiveModel(),
                prompt,
                operation = "pattern_teach",
            )
        ) {
            is OpenRouterClient.Result.Success -> {
                AppLog.aiProcessing("pattern_teach", "saving_patterns")
                smsList.forEach { container.rawSmsDao.updateAiDebug(it.id, prompt.text, r.content) }
                // Pass the specific teaching SMS so they are re-parsed immediately.
                val patternCount = applyAiPatterns(r.content, teachingSmsList = smsList, maskedItems = prepared.items)
                AppLog.aiApplied("pattern_teach", "patterns_saved=$patternCount reprocess_enqueued=true")
                TeachResult.Applied(patternCount)
            }
            is OpenRouterClient.Result.Failure -> {
                smsList.forEach { container.rawSmsDao.updateAiDebug(it.id, prompt.text, "ERROR: ${r.message}") }
                TeachResult.Error(r.message)
            }
        }
    }

    private fun cleanSenderRegex(raw: String?): String? {
        if (raw == null || raw.isBlank() || raw == "null") return null
        val trimmed = raw.trim()
        val match = Regex("^[A-Za-z]{2}-(.+)$").find(trimmed)
        val extracted = if (match != null) {
            match.groupValues[1].replace(Regex("-[A-Za-z]$"), "")
        } else {
            trimmed.replace(Regex("-[A-Za-z]$"), "")
        }
        return "(?i)$extracted"
    }

    /**
     * Save a single AI-generated regex pattern to the database.
     *
     * Only [bodyRegex] and [senderRegex] are used. The AI's merchant name, category, and emoji
     * are intentionally ignored — the system determines those from the matched SMS content when
     * the pattern is applied via [reprocessSpecificSms] or [reprocessForPatterns].
     *
     * The body regex is normalised before saving: Python-style named groups are converted to Java
     * syntax, leading `^` anchors are stripped if they prevent matching, and exact digit
     * quantifiers are relaxed when the pattern doesn't match the sample SMS.
     *
     * Returns the new pattern's database ID if the pattern was saved successfully, or null if
     * the regex is invalid. Callers collect these IDs and pass them to [PatternApplyWorker] so
     * only SMS previously matched by the affected patterns need to be reprocessed.
     */
    suspend fun saveAiPattern(
        name: String,
        bodyRegex: String,
        senderRegex: String?,
        cachedRawSmsList: List<RawSmsEntity>? = null,
    ): Long? {
        val cleanedSender = cleanSenderRegex(senderRegex)
        val compiledSender = cleanedSender?.let { runCatching { Regex(it) }.getOrNull() }

        val sampleSenderBodies = cachedRawSmsList?.map { it.sender to it.body } ?: emptyList()
        val normalizedBodyRegex = normalizeBodyRegex(bodyRegex, compiledSender, sampleSenderBodies)

        if (normalizedBodyRegex != bodyRegex) {
            AppLog.aiProcessing("saveAiPattern", "regex_normalized")
        } else if (sampleSenderBodies.isNotEmpty()) {
            val compiled = runCatching { Regex(normalizedBodyRegex, RegexOption.IGNORE_CASE) }.getOrNull()
            val matched = compiled != null && sampleSenderBodies.any { (s, b) ->
                (compiledSender == null || compiledSender.containsMatchIn(s)) && compiled.containsMatchIn(b)
            }
            if (!matched) AppLog.aiProcessing("saveAiPattern", "regex_no_sample_match — will still be saved for future SMS")
        }

        // Reject patterns whose regex doesn't compile even after normalisation.
        runCatching { Regex(normalizedBodyRegex) }.getOrNull() ?: return null

        return container.patternRepository.savePattern(
            SmsPatternEntity(
                name = name,
                senderRegex = cleanedSender,
                bodyRegex = normalizedBodyRegex,
                priority = 60, // LEARNED_PRIORITY
                source = PatternSource.USER,
            ),
        )
    }

    /**
     * Parse the AI JSON response, build and save each pattern, immediately re-parse the
     * [teachingSmsList] SMS so the user sees updated transaction cards right away, then enqueue
     * [PatternApplyWorker] to reprocess the full inbox in the background.
     *
     * The response is a field map per masked SMS (see [PromptGenerator]); the body regex is built
     * locally from each item's masked template. Only `name`, `senderRegex` and `fields` are read
     * from the AI. Merchant name, category, and emoji are determined entirely by the system
     * pipeline (MerchantExtractor -> MerchantResolver -> Categoriser) when the pattern is applied.
     *
     * @param teachingSmsList the specific SMS used in the teaching session; when provided, these
     *   are re-parsed synchronously before the background worker is enqueued, giving immediate
     *   feedback on the transaction card. Null in the clipboard flow (worker handles it all).
     * @param maskedItems the masked SMS the prompt was built from, aligned with the AI's answers.
     *   Defaults to masking [teachingSmsList] again (masking is deterministic), or, in the
     *   clipboard flow, the items of the last prompt [generatePrompt] copied.
     * @return the number of patterns successfully saved.
     */
    suspend fun applyAiPatterns(
        jsonString: String,
        teachingSmsList: List<RawSmsEntity>? = null,
        maskedItems: List<MaskedSms?>? = null,
    ): Int = withContext(Dispatchers.IO) {
        val savedPatternIds = mutableListOf<Long>()
        try {
            val items = maskedItems
                ?: teachingSmsList?.let { PromptGenerator.prepare(it).items }
                ?: PromptGenerator.lastCopiedItems
            if (items.isNullOrEmpty() || items.all { it == null }) {
                AppLog.aiFailure("pattern_teach", "n/a", null, "No masked prompt to resolve the response against", 0)
                return@withContext 0
            }
            val results = AiBatchResult.parseBatch(items, jsonString)
            if (results.all { it == null }) {
                AppLog.aiFailure("pattern_teach", "n/a", null, "No JSON found in model response", 0)
                return@withContext 0
            }
            // Load full SMS list for regex normalisation validation.
            val allSms = container.rawSmsDao.listByStatus(RawStatus.UNPARSED) +
                container.rawSmsDao.listByStatus(RawStatus.PARSED)

            for (result in results) {
                val bodyRegex = result?.bodyRegex ?: continue
                val patternId = saveAiPattern(
                    name = result.name ?: "AI Pattern",
                    bodyRegex = bodyRegex,
                    senderRegex = result.senderRegex,
                    cachedRawSmsList = allSms,
                )
                if (patternId != null) savedPatternIds += patternId
            }

            if (savedPatternIds.isNotEmpty()) {
                // Immediately re-parse the specific teaching SMS so the transaction card updates
                // right away — this is a small list and fast enough to run inline.
                val smsToReparseNow = teachingSmsList ?: emptyList()
                if (smsToReparseNow.isNotEmpty()) {
                    container.smsProcessor.reprocessSpecificSms(smsToReparseNow)
                }
                // Enqueue background worker. Pass the saved pattern IDs so only SMS previously
                // matched by these patterns (plus UNPARSED) are reprocessed — not the full inbox.
                PatternApplyWorker.enqueue(container.appContext, savedPatternIds)
                AppLog.aiProcessing("pattern_teach", "reprocess_enqueued patterns=${savedPatternIds.size} ids=$savedPatternIds")
            }
        } catch (e: Exception) {
            AppLog.e("applyAiPatterns failed", AppLog.TAG_AI, e)
        }
        return@withContext savedPatternIds.size
    }

    companion object {
        /**
         * Body regex for the [index]th answer of a reply pasted from the clipboard, built locally
         * from the last copied masked prompt; null when the answer is not a learnable pattern.
         */
        fun clipboardRegex(answer: org.json.JSONObject, index: Int): String? {
            val item = PromptGenerator.lastCopiedItems?.filterNotNull()?.getOrNull(index) ?: return null
            return AiBatchResult.parseBatch(listOf(item), answer.toString()).single()?.bodyRegex
        }
        /**
         * Attempt to fix common AI regex mistakes so the pattern actually matches the sample SMS.
         *
         * Steps (applied in order, stops as soon as a match is found):
         * 1. Convert Python-style named groups `(?P<name>...)` → Java/Kotlin `(?<name>...)`.
         *    AI models often generate Python regex syntax; Java throws [java.util.regex.PatternSyntaxException]
         *    for `(?P<`, silently rejecting the pattern with no user-visible error.
         * 2. Strip a leading `^` anchor. AI models often add it when the SMS body has a bank-name
         *    prefix that the regex doesn't account for (e.g. "ICICI Bank Acct XX1234 debited…").
         * 3. Relax exact digit quantifiers `\d{N}` → `\d{N,}` to handle banks that use more
         *    digits than the AI assumed (e.g. `\d{3}` fails on ICICI's 4-digit account suffix).
         *
         * @param bodyRegex raw regex string from AI output
         * @param senderRe compiled sender filter (null = validate against all senders)
         * @param senderBodies list of (sender, body) pairs from the SMS inbox to test against
         * @return normalised regex string that compiles in Java and ideally matches a sample
         */
        internal fun normalizeBodyRegex(
            bodyRegex: String,
            senderRe: Regex?,
            senderBodies: List<Pair<String, String>>,
        ): String {
            fun matches(re: String): Boolean {
                val compiled = runCatching { Regex(re, RegexOption.IGNORE_CASE) }.getOrNull()
                    ?: return false
                return senderBodies.any { (sender, body) ->
                    (senderRe == null || senderRe.containsMatchIn(sender)) &&
                        compiled.containsMatchIn(body)
                }
            }

            // Step 1: Python → Java named group syntax.
            val javaCompat = bodyRegex.replace(Regex("""\(\?P<"""), "(?<")
            if (matches(javaCompat)) return javaCompat

            // Step 2: strip leading ^ anchor.
            val stripped = if (javaCompat.startsWith("^")) javaCompat.removePrefix("^") else javaCompat
            if (stripped != javaCompat && matches(stripped)) return stripped

            // Step 3: relax \d{N} → \d{N,}.
            val relaxed = stripped.replace(Regex("""\\d\{(\d+)\}"""), """\\d{$1,}""")
            if (relaxed != stripped && matches(relaxed)) return relaxed

            // Return the Java-compatible version even if no sample matched — it will at least
            // compile correctly and may match future SMS of the same format.
            return javaCompat
        }
    }
}
