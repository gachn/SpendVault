package online.velozen.spendvault.ui.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.messaging.ConversationStore
import online.velozen.spendvault.messaging.SimInfo
import online.velozen.spendvault.messaging.SmsGateway
import online.velozen.spendvault.ui.txn.SmartBubble
import online.velozen.spendvault.ui.txn.SmartBubbleMapper
import online.velozen.spendvault.ui.txn.SmartTxnStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A row of the conversation list: a day separator or a message bubble (SPEC MSG-5). */
sealed interface ThreadItem {
    val key: String

    data class DayHeader(val day: LocalDate) : ThreadItem {
        override val key: String get() = "day-$day"
    }

    data class Bubble(val item: MessageWithTxn) : ThreadItem {
        val message: MessageEntity get() = item.message
        val outgoing: Boolean get() = item.message.direction == MessageDirection.OUT
        override val key: String get() = "msg-${item.message.id}"
    }
}

object ThreadGrouping {
    /** Inserts a [ThreadItem.DayHeader] before the first message of each local day. */
    fun group(messages: List<MessageWithTxn>, zone: ZoneId = ZoneId.systemDefault()): List<ThreadItem> {
        val out = ArrayList<ThreadItem>(messages.size + 8)
        var lastDay: LocalDate? = null
        for (m in messages) {
            val day = Instant.ofEpochMilli(m.message.timestamp).atZone(zone).toLocalDate()
            if (day != lastDay) {
                out += ThreadItem.DayHeader(day)
                lastDay = day
            }
            out += ThreadItem.Bubble(m)
        }
        return out
    }
}

/**
 * Where the conversation list sits. Rows are newest first in a reversed list, so row 0 is the last
 * message, at the bottom of the screen, and a row's offset is how far it is scrolled below the edge.
 */
object ThreadScroll {
    fun newestFirst(items: List<ThreadItem>): List<ThreadItem> = items.asReversed()

    /** Row of message [messageId], or null when it is not in the thread (any more). */
    fun rowOf(rows: List<ThreadItem>, messageId: Long?): Int? =
        rows.indexOfFirst { it is ThreadItem.Bubble && it.message.id == messageId }.takeIf { it >= 0 }

    /**
     * Row to pin after newer rows were added below the one the reader is at, or null to leave the
     * list alone. [row] and [offset] are the position before the change, [lastNewestKey] is the
     * newest row at that time. At the bottom the new message comes into view; anywhere else the
     * list keeps its place by key, except when it was just restored ([laidOut] = false) and only
     * remembers a row number.
     */
    fun rowAfterArrival(
        rows: List<ThreadItem>,
        lastNewestKey: String?,
        row: Int,
        offset: Int,
        bottomSlop: Int,
        laidOut: Boolean,
    ): Int? {
        val added = rows.indexOfFirst { it.key == lastNewestKey }
        return when {
            added <= 0 -> null
            row == 0 && offset <= bottomSlop -> 0
            laidOut -> null
            else -> row + added
        }
    }
}

data class ConversationUiState(
    val threadId: Long,
    val title: String = "",
    val address: String = "",
    val conversation: ConversationEntity? = null,
    val items: List<ThreadItem> = emptyList(),
    val draft: String = "",
    val segments: Int = 0,
    val sims: List<SimInfo> = emptyList(),
    val selectedSubId: Int? = null,
    val canSendDirectly: Boolean = false,
    val loaded: Boolean = false,
) {
    /** Business senders (DLT ids, short codes) can't receive replies. */
    val canReply: Boolean get() = address.any { it.isDigit() } && address.none { it.isLetter() }
    val showSimPicker: Boolean get() = sims.size > 1
}

sealed interface ConversationEvent {
    /** Companion mode: hand the message to the system SMS app (ACTION_SENDTO). */
    data class SendViaSystemApp(val address: String, val body: String) : ConversationEvent
    data class Copy(val text: String) : ConversationEvent
    data object Closed : ConversationEvent
    data class Error(val message: String) : ConversationEvent
}

/** Personal conversation (SPEC §6 screen 5; MSG-5, MSG-6, MSG-9). */
class ConversationViewModel(
    private val threadId: Long,
    private val store: ConversationStore,
    private val sms: SmsGateway,
    /** P0-d smart transactions; null renders every message as a plain bubble. */
    private val txns: SmartTxnStore? = null,
) : ViewModel() {

    private val draft = MutableStateFlow("")
    private val selectedSub = MutableStateFlow<Int?>(null)
    private val sims = MutableStateFlow(sms.subscriptions())
    private val events = Channel<ConversationEvent>(Channel.BUFFERED)
    val eventFlow: Flow<ConversationEvent> = events.receiveAsFlow()

    private val _unreadOnOpen = MutableStateFlow(0)
    /** Messages that were unread when the thread was opened; back to 0 after [UNREAD_PILL_MS]. */
    val unreadOnOpen: StateFlow<Int> = _unreadOnOpen.asStateFlow()

    private var lastSeenIncoming = -1L
    /** Set by [markUnread] so the auto-read observer doesn't undo it before the screen closes. */
    @Volatile private var autoReadSuspended = false

    val state: StateFlow<ConversationUiState> = combine(
        store.observeConversation(threadId),
        store.observeThread(threadId),
        draft,
        selectedSub,
        sims,
    ) { conv, messages, text, sub, simList ->
        val address = conv?.addresses?.substringBefore(ConversationEntity.ADDRESS_SEPARATOR)
            ?: messages.firstOrNull()?.message?.address.orEmpty()
        ConversationUiState(
            threadId = threadId,
            title = conv?.displayName?.takeIf { it.isNotBlank() } ?: address,
            address = address,
            conversation = conv,
            items = ThreadGrouping.group(messages),
            draft = text,
            segments = if (text.isEmpty()) 0 else sms.segmentCount(text),
            sims = simList,
            selectedSubId = sub ?: defaultSub(messages, simList),
            canSendDirectly = sms.canSendDirectly(),
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ConversationUiState(threadId))

    /** Transaction / bill / balance bubbles keyed by message id (SPEC TXN-4, TXN-6, TXN-7). */
    val smartBubbles: StateFlow<Map<Long, SmartBubble>> = if (txns == null) {
        MutableStateFlow(emptyMap())
    } else {
        combine(
            store.observeThread(threadId),
            txns.observeThreadTxns(threadId),
            txns.observeCardBills(),
        ) { messages, rows, bills ->
            SmartBubbleMapper.mapThread(messages.map { it.message }, rows, bills)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    }

    init {
        // Opening the thread marks it read; so does any message that arrives while it is open.
        viewModelScope.launch {
            var opened = false
            store.observeThread(threadId).collect { list ->
                val unread = list.filter { it.message.direction == MessageDirection.IN && !it.message.isRead }
                if (!opened) {
                    opened = true
                    showUnreadOnOpen(unread.size)
                }
                val newest = unread.lastOrNull()
                if (newest != null && newest.message.id != lastSeenIncoming && !autoReadSuspended) {
                    lastSeenIncoming = newest.message.id
                    store.markRead(threadId)
                }
            }
        }
    }

    private fun showUnreadOnOpen(count: Int) {
        if (count == 0) return
        _unreadOnOpen.value = count
        viewModelScope.launch {
            delay(UNREAD_PILL_MS)
            dismissUnreadOnOpen()
        }
    }

    /** Also called when the reader leaves for another screen, so the pill isn't back on return. */
    fun dismissUnreadOnOpen() { _unreadOnOpen.value = 0 }

    fun onDraftChange(text: String) { draft.value = text }

    fun selectSim(subId: Int) { selectedSub.value = subId }

    fun refreshSims() { sims.value = sms.subscriptions() }

    fun send() {
        val s = state.value
        val body = draft.value.trim()
        if (body.isEmpty() || s.address.isBlank()) return
        if (!sms.canSendDirectly()) {
            events.trySend(ConversationEvent.SendViaSystemApp(s.address, body))
            draft.value = ""
            return
        }
        draft.value = ""
        viewModelScope.launch {
            val result = runCatching { sms.send(s.address, body, s.selectedSubId) }
            if (result.isFailure || result.getOrNull() == null) {
                events.send(ConversationEvent.Error("Couldn't send message"))
            }
        }
    }

    /** Failed bubble → "Retry": drops the failed row and sends the same text again (MSG-5). */
    fun retry(message: MessageEntity) {
        if (message.direction != MessageDirection.OUT) return
        viewModelScope.launch {
            store.deleteMessage(message)
            runCatching { sms.send(message.address, message.body, message.subId.takeIf { it >= 0 }) }
                .onFailure { events.send(ConversationEvent.Error("Couldn't send message")) }
        }
    }

    fun copy(message: MessageEntity) { events.trySend(ConversationEvent.Copy(message.body)) }

    fun toggleStar(message: MessageEntity) = launch { store.setStarred(message.id, !message.isStarred) }

    fun deleteMessage(message: MessageEntity) = launch { store.deleteMessage(message) }

    fun setPinned(pinned: Boolean) = launch { store.setPinned(threadId, pinned) }
    fun setMuted(muted: Boolean) = launch { store.setMuted(threadId, muted) }

    fun setArchived(archived: Boolean) = launch {
        store.setArchived(threadId, archived)
        if (archived) events.send(ConversationEvent.Closed)
    }

    fun setBlocked(blocked: Boolean) = launch { store.setBlocked(threadId, blocked) }

    fun markUnread() = launch {
        autoReadSuspended = true
        store.markUnread(threadId)
        events.send(ConversationEvent.Closed)
    }

    fun moveTo(category: String) = launch { store.moveSender(threadId, state.value.address, category) }

    fun deleteThread() = launch {
        store.deleteThread(threadId)
        events.send(ConversationEvent.Closed)
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    companion object {
        const val UNREAD_PILL_MS = 5_000L

        /** SIM of the newest message in the thread when it is still active, else the first SIM. */
        fun defaultSub(messages: List<MessageWithTxn>, sims: List<SimInfo>): Int? {
            if (sims.isEmpty()) return null
            val ids = sims.map { it.subId }.toSet()
            val recent = messages.asReversed().firstOrNull { it.message.subId in ids }?.message?.subId
            return recent ?: sims.first().subId
        }
    }
}
