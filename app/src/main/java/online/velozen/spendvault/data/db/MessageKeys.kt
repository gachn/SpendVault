package online.velozen.spendvault.data.db

import online.velozen.spendvault.data.Hashing

/**
 * Identity helpers for [MessageEntity]. Pure Kotlin (JVM-testable).
 *
 * The dedupe key must be reproducible in SQL too, because MIGRATION_21_22 computes it for
 * backfilled `raw_sms` rows as `sender || '|' || (receivedAt / 1000) || '|' || contentHash`.
 * Keep the two definitions identical.
 */
object MessageKeys {

    fun contentHash(address: String, body: String): String = Hashing.contentHash(address, body)

    fun dedupeKey(address: String, timestampMillis: Long, contentHash: String): String =
        "$address|${timestampMillis / 1000}|$contentHash"

    /**
     * Candidate keys a provider row may have been stored under before its `_id` was known:
     * 1.x `SmsReceiver` stored the PDU timestamp (= provider `date_sent`), `SmsImporter` stored
     * provider `date`. Ordered by preference, distinct.
     */
    fun candidateKeys(address: String, date: Long, dateSent: Long, contentHash: String): List<String> =
        listOfNotNull(
            dedupeKey(address, date, contentHash),
            dateSent.takeIf { it > 0 }?.let { dedupeKey(address, it, contentHash) },
        ).distinct()

    /**
     * Synthetic (negative) thread id for a message whose Telephony thread is unknown. Stable per
     * address so all of a sender's local-only messages group into one conversation.
     */
    fun syntheticThreadId(address: String): Long {
        val h = address.trim().lowercase().hashCode().toLong() and 0x7fffffffL
        return -(h + 1)
    }
}
