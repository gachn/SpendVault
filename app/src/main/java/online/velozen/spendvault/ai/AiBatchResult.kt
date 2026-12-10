package online.velozen.spendvault.ai

import online.velozen.spendvault.parser.Normalize
import online.velozen.spendvault.privacy.MaskedSms
import online.velozen.spendvault.privacy.PatternTemplate
import org.json.JSONArray
import org.json.JSONObject

/** One SMS's worth of the batched AI response — see [PromptGenerator]'s schema. */
data class AiSmsResult(
    val isFinancial: Boolean,
    /** True for a future-dated notice ("will be deducted", "EMI due on") — not a completed spend. */
    val isReminder: Boolean,
    val bodyRegex: String?,
    val senderRegex: String?,
    val name: String?,
    /**
     * ISO-4217 code the AI inferred from context (sender bank/country, explicit code/symbol),
     * independent of the bodyRegex's own curr capture — null when undeterminable or invalid.
     */
    val currency: String? = null,
    /**
     * PRIV-1 template the [bodyRegex] was built from: masked text, sender ID and field map. Null
     * when no pattern was learned. Safe to share; holds no real values.
     */
    val template: PatternTemplate? = null,
)

/**
 * Parses the AI's response to a (possibly batched) [PromptGenerator] prompt. Tolerant of a short,
 * truncated, or malformed array: missing/unparseable indices come back null so the caller can
 * fall back to the regex pipeline for just that item rather than discarding the whole batch,
 * mirroring how [SenderClassifier] tolerates partial answers.
 *
 * The model answers with a field map over the masked SMS, not a regex. The body regex is built
 * here, on the device, from each item's masked template ([PatternTemplate.toBodyRegex]); the
 * caller then validates it against the real SMS before saving.
 */
object AiBatchResult {

    /**
     * Parse [raw] for [items], aligned with the caller's batch. A null item (refused by the
     * category guard) was not sent and always yields null; the model's answers are matched to the
     * sent items in order.
     */
    fun parseBatch(items: List<MaskedSms?>, raw: String): List<AiSmsResult?> {
        val sent = items.filterNotNull()
        val answers = parseAnswers(sent.size, raw)
        var next = 0
        return items.map { item -> item?.let { answers.getOrNull(next++)?.let { json -> parseOne(json, it) } } }
    }

    private fun parseAnswers(count: Int, raw: String): List<JSONObject?> {
        if (count == 0) return emptyList()
        if (count == 1) {
            parseSingleObject(raw)?.let { return listOf(it) }
        }

        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start == -1 || end == -1 || end <= start) return List(count) { null }
        val array = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull()
            ?: return List(count) { null }

        return (0 until count).map { i -> array.optJSONObject(i) }
    }

    private fun parseSingleObject(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start == -1 || end == -1 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            ?.takeIf { it.has("isFinancial") }
    }

    private fun parseOne(json: JSONObject, item: MaskedSms): AiSmsResult {
        val isFinancial = json.optBoolean("isFinancial", false)
        val isReminder = json.optBoolean("isReminder", false)
        val senderRegex = json.optString("senderRegex").takeIf { it.isNotBlank() && it != "null" }
            ?.takeIf { runCatching { Regex(it) }.isSuccess }
        val name = json.optString("name").takeIf { it.isNotBlank() && it != "null" }
        val currency = json.optString("currency")
            .takeIf { it.isNotBlank() && it != "null" }
            ?.trim()?.uppercase()
            ?.takeIf { it in Normalize.CURRENCY_CODES }

        val template = if (isFinancial && !isReminder) {
            PatternTemplate.from(item, fieldMap(json.optJSONObject("fields")))
                .takeIf { "amount" in it.fieldMap }
        } else {
            null
        }
        val bodyRegex = template?.toBodyRegex()?.takeIf { runCatching { Regex(it) }.isSuccess }
        return AiSmsResult(
            isFinancial = isFinancial,
            isReminder = isReminder,
            bodyRegex = bodyRegex,
            senderRegex = senderRegex,
            name = name,
            currency = currency,
            template = template.takeIf { bodyRegex != null },
        )
    }

    private fun fieldMap(json: JSONObject?): Map<String, String>? {
        json ?: return null
        val out = LinkedHashMap<String, String>()
        for (key in json.keys()) {
            val v = json.optString(key).takeIf { it.isNotBlank() && it != "null" } ?: continue
            out[key] = v
        }
        return out
    }
}
