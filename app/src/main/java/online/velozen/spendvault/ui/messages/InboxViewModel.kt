package online.velozen.spendvault.ui.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.messaging.ConversationStore
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.ui.otp.withDetectedOtps

/** Smart-inbox tabs (SPEC INB-3). [category] null = All (everything except spam). */
enum class InboxTab(val category: String?, val label: String) {
    ALL(null, "All"),
    PERSONAL(MessageCategory.PERSONAL, "Personal"),
    TRANSACTIONS(MessageCategory.TRANSACTIONS, "Transactions"),
    OTP(MessageCategory.OTP, "OTP"),
    OFFERS(MessageCategory.OFFERS, "Offers"),
    BILLS(MessageCategory.BILLS, "Bills & Updates"),
    SPAM(MessageCategory.SPAM, "Spam"),
}

/** Which conversation list a screen shows (SPEC §6 screens 4, 9, 10). */
enum class InboxFolder { INBOX, ARCHIVED, SPAM_BLOCKED }

/** One inbox row (SPEC MSG-4, TXN-3). */
data class ConversationRow(
    val threadId: Long,
    val title: String,
    val address: String,
    val snippet: String,
    val timestamp: Long,
    val unreadCount: Int,
    val isPinned: Boolean,
    val isMuted: Boolean,
    val isArchived: Boolean,
    val isBlocked: Boolean,
    val category: String?,
    val txnAmountMinor: Long?,
    val txnDirection: String?,
    val txnCurrency: String?,
    /** Linked transaction of the newest message; the amount chip opens it. */
    val txnId: Long? = null,
    /** One-time code in the newest message, highlighted like the amount. */
    val otpCode: String? = null,
)

data class TabCount(val tab: InboxTab, val unread: Int)

data class InboxUiState(
    val folder: InboxFolder = InboxFolder.INBOX,
    val selectedTab: InboxTab = InboxTab.ALL,
    /** Inbox shows only conversations with unread messages (combined with [selectedTab]). */
    val unreadOnly: Boolean = false,
    /** Unread conversations in the current list before the unread filter; drives "Mark all as read". */
    val unreadInView: Int = 0,
    val tabs: List<TabCount> = InboxTab.entries.map { TabCount(it, 0) },
    val rows: List<ConversationRow> = emptyList(),
    /** Spam & blocked screen: the blocked section (rows holds the spam section). */
    val blockedRows: List<ConversationRow> = emptyList(),
    /** Thread whose deletion is waiting for the undo window to pass. */
    val pendingDeleteThreadId: Long? = null,
    val loaded: Boolean = false,
)

/** Pure list logic of the inbox, shared by every folder. */
object InboxFilter {

    fun toRow(c: ConversationWithTxn): ConversationRow {
        val conv = c.conversation
        val address = conv.addresses.substringBefore(ConversationEntity.ADDRESS_SEPARATOR)
        return ConversationRow(
            threadId = conv.threadId,
            title = conv.displayName?.takeIf { it.isNotBlank() } ?: address.ifBlank { "Unknown" },
            address = address,
            snippet = conv.snippet.orEmpty(),
            timestamp = conv.lastMessageAt,
            unreadCount = conv.unreadCount,
            isPinned = conv.isPinned,
            isMuted = conv.isMuted,
            isArchived = conv.isArchived,
            isBlocked = conv.isBlocked,
            category = conv.category,
            txnAmountMinor = c.txnAmountMinor,
            txnDirection = c.txnDirection,
            txnCurrency = c.txnCurrency,
            txnId = c.txnId,
            otpCode = c.otpCode,
        )
    }

    /** Rows of the main inbox under [tab]: not archived, not blocked; All hides spam. */
    fun inbox(rows: List<ConversationRow>, tab: InboxTab): List<ConversationRow> =
        rows.filter { !it.isArchived && !it.isBlocked && matches(it, tab) }

    fun unread(rows: List<ConversationRow>): List<ConversationRow> = rows.filter { it.unreadCount > 0 }

    fun archived(rows: List<ConversationRow>): List<ConversationRow> =
        rows.filter { it.isArchived && !it.isBlocked }

    fun spam(rows: List<ConversationRow>): List<ConversationRow> =
        rows.filter { !it.isBlocked && it.category == MessageCategory.SPAM }

    fun blocked(rows: List<ConversationRow>): List<ConversationRow> = rows.filter { it.isBlocked }

    fun matches(row: ConversationRow, tab: InboxTab): Boolean = when (tab.category) {
        null -> row.category != MessageCategory.SPAM
        // Unclassified threads count as Personal until the classifier has run.
        MessageCategory.PERSONAL -> row.category == MessageCategory.PERSONAL || row.category == null
        else -> row.category == tab.category
    }

    /** Unread conversations per tab (badge counts, INB-3). */
    fun tabCounts(rows: List<ConversationRow>): List<TabCount> {
        val visible = rows.filter { !it.isArchived && !it.isBlocked }
        return InboxTab.entries.map { tab -> TabCount(tab, visible.count { it.unreadCount > 0 && matches(it, tab) }) }
    }

    /** Pinned first, then newest. */
    fun sorted(rows: List<ConversationRow>): List<ConversationRow> =
        rows.sortedWith(compareByDescending<ConversationRow> { it.isPinned }.thenByDescending { it.timestamp })
}

/**
 * Inbox / Archived / Spam & blocked (SPEC §6 screens 4, 9, 10; MSG-4, MSG-9, MSG-11, INB-3/4).
 * Deletion is deferred for [UNDO_WINDOW_MS] so the snackbar can undo it.
 */
class InboxViewModel(
    private val store: ConversationStore,
    folder: InboxFolder = InboxFolder.INBOX,
    otpDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val folderFlow = MutableStateFlow(folder)
    private val tab = MutableStateFlow(InboxTab.ALL)
    private val unreadOnly = MutableStateFlow(false)
    private val hidden = MutableStateFlow<Set<Long>>(emptySet())
    private val pendingDelete = MutableStateFlow<Long?>(null)
    private var deleteJob: Job? = null

    val state: StateFlow<InboxUiState> = combine(
        store.observeConversations().withDetectedOtps(otpDispatcher),
        folderFlow,
        combine(tab, unreadOnly, ::Pair),
        hidden,
        pendingDelete,
    ) { all, folder, (selected, onlyUnread), hiddenIds, pending ->
        val rows = InboxFilter.sorted(all.map(InboxFilter::toRow).filter { it.threadId !in hiddenIds })
        when (folder) {
            InboxFolder.INBOX -> {
                val tabRows = InboxFilter.inbox(rows, selected)
                InboxUiState(
                    folder = folder,
                    selectedTab = selected,
                    unreadOnly = onlyUnread,
                    unreadInView = tabRows.count { it.unreadCount > 0 },
                    tabs = InboxFilter.tabCounts(rows),
                    rows = if (onlyUnread) InboxFilter.unread(tabRows) else tabRows,
                    pendingDeleteThreadId = pending,
                    loaded = true,
                )
            }
            InboxFolder.ARCHIVED -> InboxUiState(
                folder = folder,
                rows = InboxFilter.archived(rows),
                pendingDeleteThreadId = pending,
                loaded = true,
            )
            InboxFolder.SPAM_BLOCKED -> InboxUiState(
                folder = folder,
                rows = InboxFilter.spam(rows),
                blockedRows = InboxFilter.blocked(rows),
                pendingDeleteThreadId = pending,
                loaded = true,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, InboxUiState(folder = folder))

    fun selectTab(t: InboxTab) { tab.value = t }

    fun setUnreadOnly(only: Boolean) { unreadOnly.value = only }

    /**
     * Marks every unread conversation of the current tab read. Goes through [ConversationStore.markRead]
     * per thread so notifications are cleared and the telephony provider stays in sync.
     */
    fun markAllRead() {
        // rows is the current tab (optionally unread-filtered); its unread subset is the same either way.
        val ids = InboxFilter.unread(state.value.rows).map { it.threadId }
        if (ids.isEmpty()) return
        launch { ids.forEach { store.markRead(it) } }
    }

    fun setPinned(threadId: Long, pinned: Boolean) = launch { store.setPinned(threadId, pinned) }
    fun setMuted(threadId: Long, muted: Boolean) = launch { store.setMuted(threadId, muted) }
    fun setArchived(threadId: Long, archived: Boolean) = launch { store.setArchived(threadId, archived) }
    fun setBlocked(threadId: Long, blocked: Boolean) = launch { store.setBlocked(threadId, blocked) }
    fun markRead(threadId: Long) = launch { store.markRead(threadId) }
    fun markUnread(threadId: Long) = launch { store.markUnread(threadId) }

    /** "Always show this sender in …" (INB-4). */
    fun moveTo(row: ConversationRow, category: String) = launch { store.moveSender(row.threadId, row.address, category) }

    /** "Not spam" (MSG-11): trains a Personal rule for the sender. */
    fun notSpam(row: ConversationRow) = moveTo(row, MessageCategory.PERSONAL)

    /** Hides the thread now, deletes it after the undo window unless [undoDelete] is called. */
    fun requestDelete(threadId: Long) {
        commitPendingDelete()
        hidden.value = hidden.value + threadId
        pendingDelete.value = threadId
        deleteJob = viewModelScope.launch {
            delay(UNDO_WINDOW_MS)
            store.deleteThread(threadId)
            pendingDelete.value = null
            hidden.value = hidden.value - threadId
        }
    }

    fun undoDelete() {
        val id = pendingDelete.value ?: return
        deleteJob?.cancel()
        deleteJob = null
        pendingDelete.value = null
        hidden.value = hidden.value - id
    }

    /** Runs a still-pending delete immediately (a second delete, or leaving the screen). */
    fun commitPendingDelete() {
        val id = pendingDelete.value ?: return
        deleteJob?.cancel()
        deleteJob = null
        pendingDelete.value = null
        viewModelScope.launch {
            store.deleteThread(id)
            hidden.value = hidden.value - id
        }
    }

    override fun onCleared() {
        // Leaving with a pending delete keeps the user's intent: delete without waiting.
        val id = pendingDelete.value
        if (id != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { store.deleteThread(id) }
        }
        super.onCleared()
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    companion object {
        const val UNDO_WINDOW_MS = 5_000L
    }
}
