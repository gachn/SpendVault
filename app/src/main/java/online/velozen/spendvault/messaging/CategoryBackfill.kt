package online.velozen.spendvault.messaging

import online.velozen.spendvault.util.AppLog

/**
 * Classifies messages that reached `messages` without going through the incoming pipeline —
 * the 1.x raw_sms backfill and the Telephony import (SPEC MSG-3) — and resolves contact names
 * for their threads. Idempotent: only rows with a null category are touched.
 */
class CategoryBackfill(
    private val repository: MessageRepository,
    private val classifier: InboxClassifierAdapter,
    private val contactName: suspend (address: String) -> String?,
) {

    /** Returns the number of messages classified. */
    suspend fun run(batchSize: Int = 500, onProgress: suspend (classified: Int) -> Unit = {}): Int {
        var afterId = 0L
        var total = 0
        while (true) {
            val batch = repository.unclassified(afterId, batchSize)
            if (batch.isEmpty()) break
            val updates = HashMap<Long, String>(batch.size)
            batch.forEach { m -> updates[m.id] = classifier.classify(m.address, m.body) }
            repository.updateCategories(updates)
            total += batch.size
            afterId = batch.last().id
            onProgress(total)
        }
        if (total > 0) repository.refreshAllCategories()
        resolveNames()
        if (total > 0) AppLog.i("CategoryBackfill: classified $total messages")
        return total
    }

    private suspend fun resolveNames() {
        repository.conversationsWithoutName().forEach { c ->
            val address = c.addresses.substringBefore(online.velozen.spendvault.data.db.ConversationEntity.ADDRESS_SEPARATOR)
            if (!address.any { it.isDigit() } || address.any { it.isLetter() }) return@forEach
            val name = runCatching { contactName(address) }.getOrNull() ?: return@forEach
            repository.setDisplayName(c.threadId, name)
        }
    }
}
