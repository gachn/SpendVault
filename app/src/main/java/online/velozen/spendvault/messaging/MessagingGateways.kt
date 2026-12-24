package online.velozen.spendvault.messaging

import kotlinx.coroutines.flow.Flow
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.data.db.OfferMessage

/*
 * Narrow interfaces the messaging ViewModels depend on, so they are unit-tested with fakes
 * (no Room, no Android). Production implementations: [RoomConversationStore], [AndroidSmsGateway],
 * [AndroidContactsGateway].
 */

/** Conversations + messages + thread actions (SPEC MSG-4/5/9/10/11, INB-4). */
interface ConversationStore {
    fun observeConversations(): Flow<List<ConversationWithTxn>>
    fun observeConversation(threadId: Long): Flow<ConversationEntity?>
    fun observeThread(threadId: Long): Flow<List<MessageWithTxn>>

    /** Newest [limit] promotional messages outside archived, blocked and spam threads. */
    fun observeOffers(limit: Int): Flow<List<OfferMessage>>

    suspend fun setPinned(threadId: Long, pinned: Boolean)
    suspend fun setMuted(threadId: Long, muted: Boolean)
    suspend fun setArchived(threadId: Long, archived: Boolean)
    suspend fun setBlocked(threadId: Long, blocked: Boolean)
    suspend fun markRead(threadId: Long)
    suspend fun markUnread(threadId: Long)
    suspend fun deleteThread(threadId: Long)
    suspend fun deleteMessage(message: MessageEntity)
    suspend fun setStarred(messageId: Long, starred: Boolean)

    /** "Always show [address] in [category]": stores a sender rule and re-files the thread. */
    suspend fun moveSender(threadId: Long, address: String, category: String)

    /** FTS search over bodies / addresses / names (MSG-10). */
    suspend fun search(query: String): List<MessageEntity>
}

/** A SIM the user can send from (SPEC MSG-6). */
data class SimInfo(val subId: Int, val label: String, val slotIndex: Int)

/** Outgoing SMS (SPEC MSG-6). */
interface SmsGateway {
    /** True in Full mode (default SMS app): send in-app; otherwise hand off to the system app. */
    fun canSendDirectly(): Boolean
    fun subscriptions(): List<SimInfo>
    fun segmentCount(body: String): Int
    suspend fun send(address: String, body: String, subId: Int?): MessageEntity?
    suspend fun threadIdFor(address: String): Long?
}

/** Phonebook (SPEC MSG-7). */
interface ContactsGateway {
    fun hasPermission(): Boolean
    suspend fun search(query: String): List<ContactInfo>
    suspend fun lookup(address: String): ContactInfo?
}
