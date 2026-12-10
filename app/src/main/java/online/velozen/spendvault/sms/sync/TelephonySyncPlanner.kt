package online.velozen.spendvault.sms.sync

import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageKeys
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.messaging.SyncSnapshot

/**
 * One row of `content://sms`, decoupled from Cursor so the mapping is JVM-testable.
 * Field meanings follow [android.provider.Telephony.TextBasedSmsColumns].
 */
data class ProviderSms(
    val providerId: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val dateSent: Long,
    val type: Int,
    val read: Boolean,
    /** Provider delivery status: -1 none, 0 complete, 32 pending, 64 failed. */
    val status: Int,
    val subId: Int,
)

/** Values of Telephony.TextBasedSmsColumns.MESSAGE_TYPE_* / STATUS_* (copied to stay Android-free). */
object ProviderSmsType {
    const val ALL = 0
    const val INBOX = 1
    const val SENT = 2
    const val DRAFT = 3
    const val OUTBOX = 4
    const val FAILED = 5
    const val QUEUED = 6

    const val STATUS_COMPLETE = 0
    const val STATUS_FAILED = 64
}

data class ProviderAttachment(val messageId: Long, val providerId: Long, val threadId: Long, val subId: Int)

data class SyncPlan(
    val inserts: List<MessageEntity>,
    val attachments: List<ProviderAttachment>,
)

/**
 * Decides, for a batch of provider rows, which become new `messages` rows and which belong to
 * an existing orphan row (1.x backfill / companion capture) that only lacks its provider ids.
 */
object TelephonySyncPlanner {

    /** Maps a provider row to a message, or null for rows we don't mirror (drafts, unknown types). */
    fun toEntity(row: ProviderSms): MessageEntity? {
        val (direction, status) = when (row.type) {
            ProviderSmsType.INBOX -> MessageDirection.IN to MessageStatus.RECEIVED
            ProviderSmsType.SENT -> MessageDirection.OUT to when (row.status) {
                ProviderSmsType.STATUS_COMPLETE -> MessageStatus.DELIVERED
                ProviderSmsType.STATUS_FAILED -> MessageStatus.FAILED
                else -> MessageStatus.SENT
            }
            ProviderSmsType.OUTBOX, ProviderSmsType.QUEUED -> MessageDirection.OUT to MessageStatus.PENDING
            ProviderSmsType.FAILED -> MessageDirection.OUT to MessageStatus.FAILED
            else -> return null
        }
        val hash = MessageKeys.contentHash(row.address, row.body)
        return MessageEntity(
            providerId = row.providerId,
            threadId = row.threadId,
            address = row.address,
            body = row.body,
            timestamp = row.date,
            dateSent = row.dateSent,
            direction = direction,
            status = status,
            subId = row.subId,
            isRead = row.read || direction == MessageDirection.OUT,
            contentHash = hash,
            // Provider-backed rows are unique by providerId; the key still has to be unique,
            // so it carries the provider id. Orphan matching uses MessageKeys.candidateKeys.
            dedupeKey = "p${row.providerId}|" + MessageKeys.dedupeKey(row.address, row.date, hash),
        )
    }

    /**
     * @param rows provider rows of this batch.
     * @param snapshot current DB state. Not mutated; orphans matched within this batch are
     *   consumed locally so one orphan is never attached to two provider rows.
     */
    fun plan(rows: List<ProviderSms>, snapshot: SyncSnapshot): SyncPlan {
        val orphans = snapshot.orphanKeys.toMutableMap()
        val inserts = ArrayList<MessageEntity>()
        val attachments = ArrayList<ProviderAttachment>()
        for (row in rows) {
            if (row.providerId in snapshot.knownProviderIds) continue
            val entity = toEntity(row) ?: continue
            val orphanId = if (entity.direction == MessageDirection.IN) {
                MessageKeys.candidateKeys(row.address, row.date, row.dateSent, entity.contentHash)
                    .firstNotNullOfOrNull { key -> orphans.remove(key) }
            } else {
                null
            }
            if (orphanId != null) {
                attachments += ProviderAttachment(orphanId, row.providerId, row.threadId, row.subId)
            } else {
                inserts += entity
            }
        }
        return SyncPlan(inserts, attachments)
    }
}
