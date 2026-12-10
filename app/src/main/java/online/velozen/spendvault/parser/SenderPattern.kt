package online.velozen.spendvault.parser

import online.velozen.spendvault.inbox.SenderId
import java.util.regex.Pattern

/**
 * Sender regex for a learned pattern.
 *
 * Banks send the same template from many carrier headers: `VM-HDFCBK`, `JD-HDFCBK-S`,
 * `AX-HDFCBK-T`. Quoting the one raw sender a pattern was learned from tied it to that single
 * header. For DLT / alphanumeric senders this regex accepts exactly the senders whose
 * [SenderId.key] equals the learned one; phone numbers, short codes and anything unusual keep
 * the old exact-match behaviour.
 */
object SenderPattern {

    class Result(val regex: String, val key: String?)

    fun forSender(sender: String): Result? {
        if (sender.isBlank()) return null
        val id = SenderId.parse(sender)
        val keyable = id.kind == SenderId.Kind.ALPHANUMERIC && id.key.isNotEmpty() &&
            (id.isDltRegistered || sender.trim().uppercase() == id.key)
        return if (keyable) {
            Result(keyRegex(id.key), id.key)
        } else {
            Result(Pattern.quote(sender), null)
        }
    }

    /** Matches `KEY`, `XX-KEY`, `KEY-S`, `XX-KEY-T`, … case-insensitively, nothing else. */
    fun keyRegex(key: String): String = "(?i)^(?:[A-Z]{2}-)?${Pattern.quote(key)}(?:-[SPTG])?$"

    private val QUOTED = Regex("""^\\Q(.*)\\E$""")

    /**
     * Widen a legacy exact-sender regex (`\QVM-HDFCBK\E`, as old heuristics stored) to the key
     * form. Returns null when [senderRegex] is not such a quote or the sender is not keyable.
     */
    fun widenLegacy(senderRegex: String): Result? {
        val raw = QUOTED.matchEntire(senderRegex)?.groupValues?.get(1) ?: return null
        if (raw.contains("\\E")) return null
        return forSender(raw)?.takeIf { it.key != null }
    }
}
