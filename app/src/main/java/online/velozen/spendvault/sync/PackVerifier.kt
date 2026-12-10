package online.velozen.spendvault.sync

import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.PatternRegex
import online.velozen.spendvault.parser.SenderPattern
import online.velozen.spendvault.parser.model.CompiledPattern
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.privacy.PatternTemplate
import online.velozen.spendvault.privacy.TokenType
import online.velozen.spendvault.privacy.Unmasker
import org.json.JSONObject

/**
 * Turns a downloaded [PatternPack] into pattern rows, keeping only templates that pass the same
 * checks a locally learned pattern does. Each template is filled with stand-in values and must
 * parse back to the stand-in amount with a direction; anything that does not is dropped.
 */
object PackVerifier {

    /** Above the broad built-ins (≤ 50), below patterns learned or written on this device (60). */
    const val CLOUD_PRIORITY = 55

    private const val MAX_TOKENS = 24
    private const val SAMPLE_AMOUNT = "1,234.50"
    private const val SAMPLE_AMOUNT_MINOR = 123450L

    private val engine = PatternEngine()

    data class Result(val accepted: List<SmsPatternEntity>, val rejected: Int)

    fun verify(pack: PatternPack): Result {
        val senderRegex = SenderPattern.keyRegex(pack.senderKey)
        val seen = HashSet<String>()
        val accepted = mutableListOf<SmsPatternEntity>()
        var rejected = 0
        for (p in pack.patterns) {
            val entity = toEntity(pack, p, senderRegex)
            if (entity == null || !seen.add(entity.bodyRegex)) rejected++ else accepted += entity
        }
        return Result(accepted, rejected)
    }

    private fun toEntity(pack: PatternPack, p: PackPattern, senderRegex: String): SmsPatternEntity? {
        // fromEcho refuses templates that still hold a digit run of 4+ or an '@'.
        val template = PatternTemplate.fromEcho(pack.senderKey, p.template, p.fields) ?: return null
        if ("amount" !in template.fieldMap) return null
        if (template.tokenIds.size > MAX_TOKENS) return null
        val bodyRegex = template.toBodyRegex()
        if (!bodyRegex.contains("(?<dir>")) return null

        val compiled = runCatching {
            CompiledPattern(0, CLOUD_PRIORITY, PatternRegex.compile(bodyRegex), Regex(senderRegex))
        }.getOrNull() ?: return null
        val sample = fill(template.template)
        val r = engine.match(SmsMessage(pack.senderKey, sample, 0L), listOf(compiled)) ?: return null
        if (r.transaction.amountMinor != SAMPLE_AMOUNT_MINOR) return null

        return SmsPatternEntity(
            name = p.name,
            senderRegex = senderRegex,
            bodyRegex = bodyRegex,
            priority = CLOUD_PRIORITY,
            source = PatternSource.CLOUD,
            template = template.template,
            fieldMapJson = JSONObject(template.fieldMap as Map<*, *>).toString(),
            senderKey = pack.senderKey,
            cloudVersion = pack.version,
        )
    }

    /** Replace every placeholder with a plausible value of its type. */
    internal fun fill(template: String): String = Unmasker.PLACEHOLDER.replace(template) { m ->
        when (TokenType.fromTag(m.groupValues[1].substringBefore('_'))) {
            TokenType.AMOUNT -> SAMPLE_AMOUNT
            TokenType.BAL -> "9,876.00"
            TokenType.ACCT -> "XX1234"
            TokenType.DATE -> "01-Jan-26"
            TokenType.TIME -> "10:30"
            TokenType.REF, TokenType.NUM -> "AB12CD34EF"
            TokenType.OTP -> "482913"
            TokenType.UPI -> "shop.pay@okbank"
            TokenType.EMAIL -> "help@bank.example"
            TokenType.PHONE -> "18001234567"
            TokenType.URL -> "https://bank.example/x"
            TokenType.NAME -> "ASHA RAO"
            TokenType.MERCHANT -> "ACME STORE"
            TokenType.ADDRESS -> "MG ROAD"
            null -> "X"
        }
    }
}
