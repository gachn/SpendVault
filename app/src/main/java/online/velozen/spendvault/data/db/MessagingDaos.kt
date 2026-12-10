package online.velozen.spendvault.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Messages (SPEC §8.2). The FTS index is maintained by Room triggers — see [MessageFtsEntity]. */
@Dao
interface MessageDao {

    /** Returns the new row id, or -1 when a row with the same providerId / dedupeKey exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(messages: List<MessageEntity>): List<Long>

    @Update
    suspend fun update(message: MessageEntity)

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE providerId = :providerId")
    suspend fun getByProviderId(providerId: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE dedupeKey IN (:keys)")
    suspend fun findByDedupeKeys(keys: List<String>): List<MessageEntity>

    @Query("SELECT MAX(providerId) FROM messages")
    suspend fun maxProviderId(): Long?

    @Query("SELECT providerId FROM messages WHERE providerId IS NOT NULL")
    suspend fun allProviderIds(): List<Long>

    /** Rows not yet linked to a provider `_id` (1.x backfill, companion-mode captures). */
    @Query("SELECT id, dedupeKey FROM messages WHERE providerId IS NULL")
    suspend fun orphanKeys(): List<OrphanKey>

    @Query(
        "UPDATE messages SET providerId = :providerId, threadId = :threadId, " +
            "subId = CASE WHEN :subId >= 0 THEN :subId ELSE subId END WHERE id = :id",
    )
    suspend fun attachProvider(id: Long, providerId: Long, threadId: Long, subId: Int)

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE messages SET category = :category WHERE id = :id")
    suspend fun updateCategory(id: Long, category: String?)

    @Query("UPDATE messages SET otpId = :otpId WHERE id = :id")
    suspend fun updateOtpId(id: Long, otpId: Long?)

    @Query("UPDATE messages SET isRead = 1 WHERE threadId = :threadId AND isRead = 0")
    suspend fun markThreadRead(threadId: Long): Int

    @Query("SELECT DISTINCT threadId FROM messages WHERE id IN (:ids)")
    suspend fun threadIdsOf(ids: List<Long>): List<Long>

    /**
     * Links messages to the finance pipeline's `raw_sms` row (same contentHash) and to the
     * transaction parsed from it. Idempotent; cheap thanks to the contentHash indices.
     */
    @Query(
        "UPDATE messages SET " +
            "rawSmsId = (SELECT r.id FROM raw_sms r WHERE r.contentHash = messages.contentHash), " +
            "transactionId = (SELECT t.id FROM transactions t JOIN raw_sms r ON t.rawSmsId = r.id " +
            "WHERE r.contentHash = messages.contentHash ORDER BY t.id LIMIT 1) " +
            "WHERE direction = 'IN' AND (rawSmsId IS NULL OR transactionId IS NULL) " +
            "AND contentHash IN (SELECT contentHash FROM raw_sms)",
    )
    suspend fun linkRawSms(): Int

    /** [linkRawSms] restricted to one SMS — used after the single-message finance step. */
    @Query(
        "UPDATE messages SET " +
            "rawSmsId = (SELECT r.id FROM raw_sms r WHERE r.contentHash = :contentHash), " +
            "transactionId = (SELECT t.id FROM transactions t JOIN raw_sms r ON t.rawSmsId = r.id " +
            "WHERE r.contentHash = :contentHash ORDER BY t.id LIMIT 1) " +
            "WHERE contentHash = :contentHash AND direction = 'IN'",
    )
    suspend fun linkRawSmsFor(contentHash: String): Int

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    fun observeThread(threadId: Long): Flow<List<MessageEntity>>

    /** Full-text search; [ftsQuery] uses FTS4 MATCH syntax (see MessageRepository.search). */
    @Query(
        "SELECT messages.* FROM messages JOIN message_fts ON messages.id = message_fts.rowid " +
            "WHERE message_fts MATCH :ftsQuery ORDER BY messages.timestamp DESC LIMIT :limit",
    )
    suspend fun search(ftsQuery: String, limit: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int
}

data class OrphanKey(val id: Long, val dedupeKey: String)

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations WHERE threadId = :threadId")
    suspend fun get(threadId: Long): ConversationEntity?

    @Query(
        "SELECT * FROM conversations WHERE isArchived = 0 AND isBlocked = 0 " +
            "ORDER BY isPinned DESC, lastMessageAt DESC",
    )
    fun observeInbox(): Flow<List<ConversationEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(conversation: ConversationEntity): Long

    /** Creates a conversation row for every thread in `messages` that has none yet. */
    @Query(
        "INSERT OR IGNORE INTO conversations (threadId, addresses, isPinned, isMuted, isArchived, " +
            "isBlocked, lastMessageAt, unreadCount) " +
            "SELECT threadId, MIN(address), 0, 0, 0, 0, MAX(timestamp), 0 FROM messages GROUP BY threadId",
    )
    suspend fun insertMissingFromMessages()

    /** Recomputes lastMessageAt / snippet / unreadCount of one thread from `messages`. */
    @Query(
        "UPDATE conversations SET " +
            "lastMessageAt = COALESCE((SELECT MAX(m.timestamp) FROM messages m WHERE m.threadId = :threadId), 0), " +
            "snippet = (SELECT m.body FROM messages m WHERE m.threadId = :threadId " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1), " +
            "unreadCount = (SELECT COUNT(*) FROM messages m WHERE m.threadId = :threadId " +
            "AND m.isRead = 0 AND m.direction = 'IN') " +
            "WHERE threadId = :threadId",
    )
    suspend fun refreshSummary(threadId: Long)

    /** [refreshSummary] for every thread at once (used after bulk sync). */
    @Query(
        "UPDATE conversations SET " +
            "lastMessageAt = COALESCE((SELECT MAX(m.timestamp) FROM messages m " +
            "WHERE m.threadId = conversations.threadId), 0), " +
            "snippet = (SELECT m.body FROM messages m WHERE m.threadId = conversations.threadId " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1), " +
            "unreadCount = (SELECT COUNT(*) FROM messages m WHERE m.threadId = conversations.threadId " +
            "AND m.isRead = 0 AND m.direction = 'IN')",
    )
    suspend fun refreshAllSummaries()

    /** Drops conversations left without messages (e.g. synthetic threads merged by sync). */
    @Query("DELETE FROM conversations WHERE threadId NOT IN (SELECT DISTINCT threadId FROM messages)")
    suspend fun deleteEmpty(): Int

    @Query("UPDATE conversations SET isPinned = :pinned WHERE threadId = :threadId")
    suspend fun setPinned(threadId: Long, pinned: Boolean)

    @Query("UPDATE conversations SET isMuted = :muted WHERE threadId = :threadId")
    suspend fun setMuted(threadId: Long, muted: Boolean)

    @Query("UPDATE conversations SET isArchived = :archived WHERE threadId = :threadId")
    suspend fun setArchived(threadId: Long, archived: Boolean)
}
