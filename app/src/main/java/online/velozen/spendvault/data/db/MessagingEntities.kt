package online.velozen.spendvault.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * SpendVault 2.0 messaging tables (docs/revamp/SPEC.md §8.2). Added in DB v22 by
 * AppDatabase.MIGRATION_21_22, which also backfills every pre-existing [RawSmsEntity] row
 * into [MessageEntity] so 1.x users keep their history.
 */

/**
 * One SMS (incoming or outgoing). Stored for every message the app sees — not only financial
 * ones — so it can act as the user's default SMS app.
 *
 * Identity / de-duplication:
 *  - [providerId] is the Telephony provider `_id`. Unique when known; null for rows that were
 *    backfilled from `raw_sms` or captured in companion mode before the provider row was seen.
 *  - [dedupeKey] is `address|epochSeconds|contentHash` (see [MessageKeys]). It lets the
 *    Telephony sync attach a providerId to such an orphan row instead of inserting a duplicate.
 */
@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["providerId"], unique = true),
        Index(value = ["dedupeKey"], unique = true),
        Index(value = ["threadId", "timestamp"]),
        Index(value = ["rawSmsId"]),
        Index(value = ["contentHash"]),
    ],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: Long? = null,
    val threadId: Long,
    val address: String,
    /** Resolved sender name (contact / bank brand) denormalised for FTS search. Nullable. */
    val displayName: String? = null,
    val body: String,
    /** When the message was received (IN) or created (OUT), epoch millis. Ordering key. */
    val timestamp: Long,
    /** SMSC "sent" time for incoming SMS (provider `date_sent`); 0 when unknown. */
    val dateSent: Long = 0,
    /** [MessageDirection]. */
    val direction: String,
    /** [MessageStatus]. */
    val status: String,
    /** Subscription (SIM) id; -1 when unknown / default. */
    val subId: Int = -1,
    /** [online.velozen.spendvault.messaging.MessageCategory]; null until classified. */
    val category: String? = null,
    val isRead: Boolean = false,
    val isStarred: Boolean = false,
    /** Link to the finance pipeline's `raw_sms` row, once SmsProcessor has ingested this SMS. */
    val rawSmsId: Long? = null,
    val transactionId: Long? = null,
    val otpId: Long? = null,
    /** [online.velozen.spendvault.data.Hashing.contentHash] of address+body — same as raw_sms.contentHash. */
    val contentHash: String,
    val dedupeKey: String,
)

object MessageDirection {
    const val IN = "IN"
    const val OUT = "OUT"
}

object MessageStatus {
    /** Incoming message stored normally. */
    const val RECEIVED = "RECEIVED"
    /** Outgoing message handed to SmsManager, no result yet. */
    const val PENDING = "PENDING"
    const val SENT = "SENT"
    const val DELIVERED = "DELIVERED"
    const val FAILED = "FAILED"
}

/**
 * One thread (Telephony `thread_id`). Summary columns ([lastMessageAt], [snippet],
 * [unreadCount]) are recomputed from `messages` by [ConversationDao.refreshSummary]; the
 * user flags (pinned, muted, …) are only ever written by explicit user actions.
 *
 * Threads that only exist locally (backfilled 1.x rows whose provider thread is not known yet)
 * use a negative synthetic [threadId]; the Telephony sync moves their messages to the real
 * thread and drops the empty synthetic conversation.
 */
@Entity(
    tableName = "conversations",
    indices = [Index(value = ["lastMessageAt"])],
)
data class ConversationEntity(
    @PrimaryKey val threadId: Long,
    /** Recipient address(es); multiple are joined with [ADDRESS_SEPARATOR]. */
    val addresses: String,
    val displayName: String? = null,
    val category: String? = null,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isArchived: Boolean = false,
    val isBlocked: Boolean = false,
    val lastMessageAt: Long = 0,
    val snippet: String? = null,
    val unreadCount: Int = 0,
    val bankBrandKey: String? = null,
) {
    companion object {
        const val ADDRESS_SEPARATOR = ";"
    }
}

/**
 * FTS4 index over messages (SPEC MSG-10). External-content table: Room creates triggers that
 * keep it in sync with `messages` on insert/update/delete, so callers never write to it.
 */
@Fts4(contentEntity = MessageEntity::class)
@Entity(tableName = "message_fts")
data class MessageFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val body: String,
    val address: String,
    val displayName: String?,
)
