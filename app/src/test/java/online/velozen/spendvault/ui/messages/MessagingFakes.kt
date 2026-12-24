package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.data.db.OfferMessage
import online.velozen.spendvault.messaging.ContactInfo
import online.velozen.spendvault.messaging.ContactsGateway
import online.velozen.spendvault.messaging.ConversationStore
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.messaging.SimInfo
import online.velozen.spendvault.messaging.SmsGateway
import online.velozen.spendvault.messaging.SmsSegments

fun conv(
    threadId: Long,
    address: String = "+9198765432$threadId",
    category: String? = null,
    unread: Int = 0,
    pinned: Boolean = false,
    archived: Boolean = false,
    blocked: Boolean = false,
    muted: Boolean = false,
    at: Long = threadId * 1000,
    name: String? = null,
) = ConversationEntity(
    threadId = threadId,
    addresses = address,
    displayName = name,
    category = category,
    isPinned = pinned,
    isMuted = muted,
    isArchived = archived,
    isBlocked = blocked,
    lastMessageAt = at,
    snippet = "hi $threadId",
    unreadCount = unread,
)

fun msg(
    id: Long,
    threadId: Long = 1,
    body: String = "body $id",
    direction: String = MessageDirection.IN,
    status: String = MessageStatus.RECEIVED,
    at: Long = id * 1000,
    read: Boolean = true,
    subId: Int = -1,
    address: String = "+919876543210",
    category: String? = null,
) = MessageEntity(
    id = id,
    threadId = threadId,
    address = address,
    body = body,
    timestamp = at,
    direction = direction,
    status = status,
    subId = subId,
    isRead = read,
    category = category,
    contentHash = "hash$id",
    dedupeKey = "key$id",
)

class FakeStore : ConversationStore {
    val conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
    val messages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val calls = mutableListOf<String>()
    var searchResults: List<MessageEntity> = emptyList()

    override fun observeConversations(): Flow<List<ConversationWithTxn>> =
        conversations.map { list -> list.map { ConversationWithTxn(it, null, null, null) } }

    override fun observeConversation(threadId: Long): Flow<ConversationEntity?> =
        conversations.map { list -> list.firstOrNull { it.threadId == threadId } }

    override fun observeThread(threadId: Long): Flow<List<MessageWithTxn>> =
        messages.map { list -> list.filter { it.threadId == threadId }.sortedBy { it.timestamp }.map { MessageWithTxn(it, null, null, null) } }

    /** Same filter and order as the DAO's OFFER_MESSAGES_SQL. */
    override fun observeOffers(limit: Int): Flow<List<OfferMessage>> = combine(messages, conversations) { msgs, convs ->
        val threads = convs.filter { !it.isArchived && !it.isBlocked && it.category != MessageCategory.SPAM }.associateBy { it.threadId }
        msgs.filter { it.category == MessageCategory.OFFERS && it.direction == MessageDirection.IN && it.threadId in threads }
            .sortedWith(compareByDescending<MessageEntity> { it.timestamp }.thenByDescending { it.id })
            .take(limit)
            .map { OfferMessage(it, threads.getValue(it.threadId)) }
    }

    private fun update(threadId: Long, f: (ConversationEntity) -> ConversationEntity) {
        conversations.value = conversations.value.map { if (it.threadId == threadId) f(it) else it }
    }

    override suspend fun setPinned(threadId: Long, pinned: Boolean) { calls += "pin $threadId $pinned"; update(threadId) { it.copy(isPinned = pinned) } }
    override suspend fun setMuted(threadId: Long, muted: Boolean) { calls += "mute $threadId $muted"; update(threadId) { it.copy(isMuted = muted) } }
    override suspend fun setArchived(threadId: Long, archived: Boolean) { calls += "archive $threadId $archived"; update(threadId) { it.copy(isArchived = archived) } }
    override suspend fun setBlocked(threadId: Long, blocked: Boolean) { calls += "block $threadId $blocked"; update(threadId) { it.copy(isBlocked = blocked) } }
    override suspend fun markRead(threadId: Long) {
        calls += "read $threadId"
        update(threadId) { it.copy(unreadCount = 0) }
        messages.value = messages.value.map { if (it.threadId == threadId) it.copy(isRead = true) else it }
    }
    override suspend fun markUnread(threadId: Long) { calls += "unread $threadId"; update(threadId) { it.copy(unreadCount = 1) } }
    override suspend fun deleteThread(threadId: Long) {
        calls += "delete $threadId"
        conversations.value = conversations.value.filter { it.threadId != threadId }
        messages.value = messages.value.filter { it.threadId != threadId }
    }
    override suspend fun deleteMessage(message: MessageEntity) {
        calls += "deleteMessage ${message.id}"
        messages.value = messages.value.filter { it.id != message.id }
    }
    override suspend fun setStarred(messageId: Long, starred: Boolean) {
        calls += "star $messageId $starred"
        messages.value = messages.value.map { if (it.id == messageId) it.copy(isStarred = starred) else it }
    }
    override suspend fun moveSender(threadId: Long, address: String, category: String) {
        calls += "move $threadId $address $category"
        update(threadId) { it.copy(category = category) }
    }
    override suspend fun search(query: String): List<MessageEntity> = searchResults.filter { it.body.contains(query, ignoreCase = true) }
}

class FakeSms(
    var direct: Boolean = true,
    var sims: List<SimInfo> = emptyList(),
    private val store: FakeStore? = null,
) : SmsGateway {
    val sent = mutableListOf<Triple<String, String, Int?>>()
    var failFor: Set<String> = emptySet()
    var threadFor: (String) -> Long = { 1L }
    private var nextId = 1000L

    override fun canSendDirectly() = direct
    override fun subscriptions() = sims
    override fun segmentCount(body: String) = SmsSegments.estimate(body)
    override suspend fun send(address: String, body: String, subId: Int?): MessageEntity? {
        sent += Triple(address, body, subId)
        if (address in failFor) return null
        val m = msg(nextId++, threadId = threadFor(address), body = body, direction = MessageDirection.OUT,
            status = MessageStatus.PENDING, address = address, at = nextId * 1000)
        store?.let { it.messages.value = it.messages.value + m }
        return m
    }
    override suspend fun threadIdFor(address: String): Long? = threadFor(address)
}

class FakeContacts(var granted: Boolean = true, var book: List<ContactInfo> = emptyList()) : ContactsGateway {
    var searches = 0
    override fun hasPermission() = granted
    override suspend fun search(query: String): List<ContactInfo> {
        searches++
        return book.filter { query.isBlank() || it.name.contains(query, true) || it.number.contains(query) }
    }
    override suspend fun lookup(address: String): ContactInfo? = book.firstOrNull { it.number == address }
}
