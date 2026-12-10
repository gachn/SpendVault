package online.velozen.spendvault.ui.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.messaging.ContactInfo
import online.velozen.spendvault.messaging.ContactsGateway
import online.velozen.spendvault.messaging.ConversationStore

/** A message search hit with the title of its thread. */
data class MessageHit(val message: MessageEntity, val threadTitle: String)

data class SearchUiState(
    val query: String = "",
    /** Category filter (a MessageCategory const); null = any. */
    val category: String? = null,
    val conversations: List<ConversationRow> = emptyList(),
    val messages: List<MessageHit> = emptyList(),
    val contacts: List<ContactInfo> = emptyList(),
    val searching: Boolean = false,
) {
    val isEmpty: Boolean get() = conversations.isEmpty() && messages.isEmpty() && contacts.isEmpty()
}

/**
 * Global search (SPEC §6 screen 8; MSG-10): message bodies through FTS, senders / thread
 * names, and phonebook contacts, with a category filter.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val store: ConversationStore,
    private val contacts: ContactsGateway,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private val query = MutableStateFlow("")
    private val category = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            combine(
                query.debounce(DEBOUNCE_MS).distinctUntilChanged(),
                category,
                store.observeConversations(),
            ) { q, cat, convs -> Triple(q, cat, convs) }.collect { (q, cat, convs) ->
                if (q.isBlank()) {
                    _state.update { it.copy(conversations = emptyList(), messages = emptyList(), contacts = emptyList(), searching = false) }
                    return@collect
                }
                _state.update { it.copy(searching = true) }
                val rows = convs.map(InboxFilter::toRow).filter { !it.isBlocked }
                val titles = rows.associate { it.threadId to it.title }
                val needle = q.trim().lowercase()
                val convHits = rows.filter { r ->
                    (cat == null || r.category == cat) &&
                        (r.title.lowercase().contains(needle) || r.address.lowercase().contains(needle))
                }.take(MAX_CONVERSATIONS)
                val msgHits = runCatching { store.search(q) }.getOrDefault(emptyList())
                    .filter { cat == null || it.category == cat }
                    .filter { titles.containsKey(it.threadId) }
                    .map { MessageHit(it, titles[it.threadId] ?: it.address) }
                val contactHits = if (cat == null && contacts.hasPermission()) {
                    runCatching { contacts.search(q) }.getOrDefault(emptyList()).take(MAX_CONTACTS)
                } else emptyList()
                _state.update {
                    it.copy(conversations = convHits, messages = msgHits, contacts = contactHits, searching = false)
                }
            }
        }
    }

    fun onQueryChange(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
    }

    fun setCategory(c: String?) {
        _state.update { it.copy(category = c) }
        category.value = c
    }

    companion object {
        const val DEBOUNCE_MS = 250L
        const val MAX_CONVERSATIONS = 5
        const val MAX_CONTACTS = 5
    }
}
