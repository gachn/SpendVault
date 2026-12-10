package online.velozen.spendvault.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Where an OTP came from (SPEC §8.2 `OtpEntity.source`). */
object OtpSourceKind {
    const val SMS = "SMS"
    const val APP = "APP"
}

/**
 * One detected one-time code (SPEC §5.3, §8.2). Only the code and the parsed fields are stored —
 * never the text of an app notification (SEC-6). For SMS OTPs the full text stays in `messages`
 * and is reachable through [messageId].
 *
 * Never leaves the device: not part of [online.velozen.spendvault.data.backup.BackupManager]'s
 * export (SEC-5 / OTP-7) and never handed to any AI call (SEC-4).
 *
 * Column order matters: [AppDatabase.MIGRATION_22_23_SQL] mirrors Room's generated CREATE.
 */
@Entity(
    tableName = "otps",
    indices = [
        Index("receivedAt"),
        Index("expiresAt"),
        Index("messageId"),
    ],
)
data class OtpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Code as the user types it (digits, or alphanumerics). */
    val code: String,
    /** Service the code is for ("HDFC Bank"), null when unknown. */
    val issuer: String?,
    /** [online.velozen.spendvault.otp.OtpPurpose] name. */
    val purpose: String,
    /** Amount authorised by a transaction OTP, in minor units. */
    val amountMinor: Long?,
    val currency: String?,
    val merchant: String?,
    /** [OtpSourceKind]. */
    val source: String,
    /** Package that posted the notification when [source] is APP. */
    val sourcePackage: String?,
    /** SMS sender address / DLT id, or the app label for notification OTPs. */
    val sender: String,
    /** `messages.id` of the SMS carrying the code (SMS source only). */
    val messageId: Long?,
    val receivedAt: Long,
    val expiresAt: Long,
    /** Last time the user (or auto-copy) put the code on the clipboard. */
    val copiedAt: Long?,
    /** Set when the user deletes it from the vault; the row is purged by the cleanup worker. */
    val deletedAt: Long?,
)

@Dao
interface OtpDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(otp: OtpEntity): Long

    @Query("SELECT * FROM otps WHERE id = :id")
    suspend fun getById(id: Long): OtpEntity?

    @Query("SELECT * FROM otps WHERE id = :id")
    fun observeById(id: Long): Flow<OtpEntity?>

    /** Every visible OTP, newest first. Active / expired split happens in the UI with a ticking clock. */
    @Query("SELECT * FROM otps WHERE deletedAt IS NULL ORDER BY receivedAt DESC, id DESC")
    fun observeVisible(): Flow<List<OtpEntity>>

    /** Same code from the same place within [since]..now — used to dedupe SMS vs. app notification. */
    @Query(
        "SELECT * FROM otps WHERE code = :code AND receivedAt >= :since AND deletedAt IS NULL " +
            "ORDER BY receivedAt DESC LIMIT 1",
    )
    suspend fun findRecentByCode(code: String, since: Long): OtpEntity?

    @Query("UPDATE otps SET copiedAt = :at WHERE id = :id")
    suspend fun markCopied(id: Long, at: Long)

    @Query("UPDATE otps SET deletedAt = :at WHERE id = :id")
    suspend fun markDeleted(id: Long, at: Long)

    /** Rows due for purge: soft-deleted, or received before [receivedBefore] (retention). */
    @Query("SELECT * FROM otps WHERE deletedAt IS NOT NULL OR receivedAt < :receivedBefore")
    suspend fun listPurgeable(receivedBefore: Long): List<OtpEntity>

    @Query("DELETE FROM otps WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("SELECT COUNT(*) FROM otps WHERE deletedAt IS NULL AND expiresAt > :now")
    fun observeActiveCount(now: Long): Flow<Int>

    // ---- links into the messaging tables (owned by the messaging foundation) ----

    /** Drops the `messages.otpId` back-link of purged OTPs whose SMS is kept. */
    @Query("UPDATE messages SET otpId = NULL WHERE otpId IN (:otpIds)")
    suspend fun clearMessageLinks(otpIds: List<Long>): Int

    @Query("SELECT providerId FROM messages WHERE id IN (:messageIds) AND providerId IS NOT NULL")
    suspend fun providerIdsOf(messageIds: List<Long>): List<Long>

    @Query("SELECT DISTINCT threadId FROM messages WHERE id IN (:messageIds)")
    suspend fun threadIdsOf(messageIds: List<Long>): List<Long>

    @Query("DELETE FROM messages WHERE id IN (:messageIds)")
    suspend fun deleteMessages(messageIds: List<Long>): Int

    /** Re-derives snippet / last time of conversations that lost messages to OTP auto-delete. */
    @Query(
        "UPDATE conversations SET " +
            "snippet = (SELECT m.body FROM messages m WHERE m.threadId = conversations.threadId " +
            "ORDER BY m.timestamp DESC, m.id DESC LIMIT 1), " +
            "lastMessageAt = COALESCE((SELECT MAX(m.timestamp) FROM messages m " +
            "WHERE m.threadId = conversations.threadId), lastMessageAt), " +
            "unreadCount = (SELECT COUNT(*) FROM messages m WHERE m.threadId = conversations.threadId " +
            "AND m.isRead = 0 AND m.direction = 'IN') " +
            "WHERE threadId IN (:threadIds)",
    )
    suspend fun refreshConversations(threadIds: List<Long>): Int
}
