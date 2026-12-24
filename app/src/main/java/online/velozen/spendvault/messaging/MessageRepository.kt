package online.velozen.spendvault.messaging

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import online.velozen.spendvault.data.db.AppDatabase
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.data.db.ConversationDao
import online.velozen.spendvault.data.db.MessageDao
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageKeys
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.data.db.OfferMessage
import online.velozen.spendvault.sms.sync.SyncPlan

/**
 * Single entry point for the messaging store (`messages`, `conversations`, `message_fts`).
 * Keeps conversation summaries consistent with every write. SPEC §8.1 / §8.2.
 */
class MessageRepository(
    private val db: AppDatabase,
    private val messageDao: MessageDao = db.messageDao(),
    private val conversationDao: ConversationDao = db.conversationDao(),
) {

    /**
     * Stores an incoming SMS. Returns the stored row, or null when it was already present
     * (same providerId or dedupeKey) — callers then skip the hooks so they run once per SMS.
     */
    suspend fun insertIncoming(
        address: String,
        body: String,
        receivedAt: Long,
        dateSent: Long,
        threadId: Long?,
        providerId: Long?,
        subId: Int,
    ): MessageEntity? {
        val hash = MessageKeys.contentHash(address, body)
        val entity = MessageEntity(
            providerId = providerId,
            threadId = threadId ?: MessageKeys.syntheticThreadId(address),
            address = address,
            body = body,
            timestamp = receivedAt,
            dateSent = dateSent,
            direction = MessageDirection.IN,
            status = MessageStatus.RECEIVED,
            subId = subId,
            isRead = false,
            contentHash = hash,
            // Key on the SMSC time when known: that is what the 1.x receiver stored in raw_sms.
            dedupeKey = MessageKeys.dedupeKey(address, dateSent.takeIf { it > 0 } ?: receivedAt, hash),
        )
        return insert(entity)
    }

    /** Stores an outgoing SMS in PENDING state. Returns the stored row (never null for a fresh send). */
    suspend fun insertOutgoing(
        address: String,
        body: String,
        createdAt: Long,
        threadId: Long?,
        providerId: Long?,
        subId: Int,
    ): MessageEntity? {
        val hash = MessageKeys.contentHash(address, body)
        val entity = MessageEntity(
            providerId = providerId,
            threadId = threadId ?: MessageKeys.syntheticThreadId(address),
            address = address,
            body = body,
            timestamp = createdAt,
            direction = MessageDirection.OUT,
            status = MessageStatus.PENDING,
            subId = subId,
            isRead = true,
            contentHash = hash,
            // Outgoing: include millis so two identical texts sent within a second both persist.
            dedupeKey = "out|" + MessageKeys.dedupeKey(address, createdAt, hash) + "|" + createdAt,
        )
        return insert(entity)
    }

    private suspend fun insert(entity: MessageEntity): MessageEntity? = db.withTransaction {
        val id = messageDao.insertIgnore(entity)
        if (id == -1L) return@withTransaction null
        conversationDao.insertIgnore(
            ConversationEntity(threadId = entity.threadId, addresses = entity.address),
        )
        conversationDao.refreshSummary(entity.threadId)
        entity.copy(id = id)
    }

    suspend fun getById(id: Long): MessageEntity? = messageDao.getById(id)

    suspend fun updateStatus(messageId: Long, status: String) = messageDao.updateStatus(messageId, status)

    suspend fun updateCategory(messageId: Long, category: String?) = messageDao.updateCategory(messageId, category)

    suspend fun updateOtpId(messageId: Long, otpId: Long?) = messageDao.updateOtpId(messageId, otpId)

    suspend fun markThreadRead(threadId: Long) = db.withTransaction {
        messageDao.markThreadRead(threadId)
        conversationDao.refreshSummary(threadId)
    }

    /** Links messages to raw_sms / transactions; pass [contentHash] to restrict to one SMS. */
    suspend fun linkFinance(contentHash: String? = null): Int =
        if (contentHash != null) messageDao.linkRawSmsFor(contentHash) else messageDao.linkRawSms()

    suspend fun maxProviderId(): Long? = messageDao.maxProviderId()

    /**
     * Applies a Telephony sync batch atomically: attaches provider ids to orphan rows, inserts
     * new rows, then rebuilds conversation summaries and drops emptied synthetic threads.
     */
    suspend fun applySyncPlan(plan: SyncPlan): Int = db.withTransaction {
        plan.attachments.forEach { a ->
            messageDao.attachProvider(a.messageId, a.providerId, a.threadId, a.subId)
        }
        val inserted = if (plan.inserts.isEmpty()) 0 else messageDao.insertAllIgnore(plan.inserts).count { it != -1L }
        if (inserted > 0 || plan.attachments.isNotEmpty()) {
            conversationDao.insertMissingFromMessages()
            conversationDao.refreshAllSummaries()
            conversationDao.deleteEmpty()
        }
        inserted
    }

    /** Snapshot used by the sync planner. */
    suspend fun syncSnapshot(): SyncSnapshot = SyncSnapshot(
        knownProviderIds = messageDao.allProviderIds().toHashSet(),
        orphanKeys = messageDao.orphanKeys().associate { it.dedupeKey to it.id },
    )

    fun observeInbox(): Flow<List<ConversationEntity>> = conversationDao.observeInbox()

    fun observeThread(threadId: Long): Flow<List<MessageEntity>> = messageDao.observeThread(threadId)

    /** Full-text search over body / address / displayName. Empty or symbol-only input → empty list. */
    suspend fun search(query: String, limit: Int = 100): List<MessageEntity> {
        val fts = MessageSearch.toFtsQuery(query) ?: return emptyList()
        return messageDao.search(fts, limit)
    }

    suspend fun count(): Int = messageDao.count()

    // ---- P0-b messaging UI ----

    fun observeConversations(): Flow<List<ConversationWithTxn>> = conversationDao.observeAllWithTxn()

    fun observeConversation(threadId: Long): Flow<ConversationEntity?> = conversationDao.observe(threadId)

    fun observeThreadWithTxn(threadId: Long): Flow<List<MessageWithTxn>> = messageDao.observeThreadWithTxn(threadId)

    fun observeOffers(limit: Int): Flow<List<OfferMessage>> = messageDao.observeOffers(limit)

    suspend fun getConversation(threadId: Long): ConversationEntity? = conversationDao.get(threadId)

    suspend fun getWithTxn(messageId: Long): MessageWithTxn? = messageDao.getWithTxn(messageId)

    suspend fun unreadIncoming(threadId: Long, limit: Int = 6): List<MessageEntity> =
        messageDao.unreadIncoming(threadId, limit)

    /** Writes a message's category and re-derives its thread's category. */
    suspend fun applyCategory(message: MessageEntity, category: String) = db.withTransaction {
        messageDao.updateCategory(message.id, category)
        conversationDao.refreshCategory(message.threadId)
    }

    /** Re-files every incoming message of a thread (user moved the sender, INB-4 / "Not spam"). */
    suspend fun setThreadCategory(threadId: Long, category: String) = db.withTransaction {
        messageDao.updateThreadCategory(threadId, category)
        conversationDao.refreshCategory(threadId)
    }

    suspend fun unclassified(afterId: Long, limit: Int): List<MessageEntity> = messageDao.unclassified(afterId, limit)

    suspend fun unclassifiedCount(): Int = messageDao.unclassifiedCount()

    suspend fun updateCategories(updates: Map<Long, String>) = db.withTransaction {
        updates.forEach { (id, category) -> messageDao.updateCategory(id, category) }
    }

    suspend fun refreshAllCategories() = conversationDao.refreshAllCategories()

    suspend fun conversationsWithoutName(): List<ConversationEntity> = conversationDao.withoutDisplayName()

    suspend fun setDisplayName(threadId: Long, name: String?) = conversationDao.setDisplayName(threadId, name)

    suspend fun setPinned(threadId: Long, pinned: Boolean) = conversationDao.setPinned(threadId, pinned)

    suspend fun setMuted(threadId: Long, muted: Boolean) = conversationDao.setMuted(threadId, muted)

    suspend fun setArchived(threadId: Long, archived: Boolean) = conversationDao.setArchived(threadId, archived)

    suspend fun setBlocked(threadId: Long, blocked: Boolean) = conversationDao.setBlocked(threadId, blocked)

    suspend fun markThreadUnread(threadId: Long) = db.withTransaction {
        messageDao.markLatestUnread(threadId)
        conversationDao.refreshSummary(threadId)
    }

    suspend fun setStarred(messageId: Long, starred: Boolean) = messageDao.setStarred(messageId, starred)

    /** Provider ids of a thread, read before [deleteThread] so the provider rows can go too. */
    suspend fun providerIdsOfThread(threadId: Long): List<Long> = messageDao.providerIdsOfThread(threadId)

    suspend fun deleteThread(threadId: Long) = db.withTransaction {
        messageDao.deleteThread(threadId)
        conversationDao.delete(threadId)
    }

    /** Deletes one message; drops the conversation when it was the last one. */
    suspend fun deleteMessage(message: MessageEntity) = db.withTransaction {
        messageDao.deleteById(message.id)
        conversationDao.refreshSummary(message.threadId)
        conversationDao.refreshCategory(message.threadId)
        conversationDao.deleteEmpty()
    }
}

data class SyncSnapshot(
    val knownProviderIds: Set<Long>,
    /** dedupeKey → messages.id for rows without a providerId. */
    val orphanKeys: Map<String, Long>,
)

/** Builds safe FTS4 MATCH expressions from free text. Pure Kotlin. */
object MessageSearch {
    /** "hdfc  debit!" → `hdfc* debit*` (implicit AND, prefix match). Null when nothing searchable. */
    fun toFtsQuery(input: String): String? {
        val tokens = input.split(Regex("\\s+"))
            .map { t -> t.filter { it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { "$it*" }
    }
}
