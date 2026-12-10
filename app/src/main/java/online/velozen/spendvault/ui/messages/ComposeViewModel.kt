package online.velozen.spendvault.ui.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import online.velozen.spendvault.messaging.ContactInfo
import online.velozen.spendvault.messaging.ContactsGateway
import online.velozen.spendvault.messaging.SimInfo
import online.velozen.spendvault.messaging.SmsGateway

data class Recipient(val address: String, val name: String? = null) {
    val label: String get() = name ?: address
}

data class ComposeUiState(
    val query: String = "",
    val suggestions: List<ContactInfo> = emptyList(),
    val recipients: List<Recipient> = emptyList(),
    val body: String = "",
    val segments: Int = 0,
    val sims: List<SimInfo> = emptyList(),
    val selectedSubId: Int? = null,
    val hasContactsPermission: Boolean = false,
    val sending: Boolean = false,
) {
    val canSend: Boolean get() = !sending && body.isNotBlank() &&
        (recipients.isNotEmpty() || ComposeViewModel.isDialable(query))
    val showSimPicker: Boolean get() = sims.size > 1
}

sealed interface ComposeEvent {
    data class OpenThread(val threadId: Long) : ComposeEvent
    data object Done : ComposeEvent
    data class SendViaSystemApp(val addresses: List<String>, val body: String) : ComposeEvent
    data class Error(val message: String) : ComposeEvent
}

/**
 * Compose / new chat (SPEC §6 screen 7; MSG-7). Multiple recipients are sent as individual SMS.
 */
@OptIn(FlowPreview::class)
class ComposeViewModel(
    private val sms: SmsGateway,
    private val contacts: ContactsGateway,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ComposeUiState(
            sims = sms.subscriptions(),
            hasContactsPermission = contacts.hasPermission(),
        ).let { it.copy(selectedSubId = it.sims.firstOrNull()?.subId) },
    )
    val state: StateFlow<ComposeUiState> = _state.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private val events = Channel<ComposeEvent>(Channel.BUFFERED)
    val eventFlow: Flow<ComposeEvent> = events.receiveAsFlow()

    init {
        viewModelScope.launch {
            queryFlow.debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged().collect { q ->
                val results = if (contacts.hasPermission()) runCatching { contacts.search(q) }.getOrDefault(emptyList()) else emptyList()
                _state.update { it.copy(suggestions = results) }
            }
        }
    }

    /** Prefill from an `sms:` / `smsto:` intent. */
    fun prefill(addresses: List<String>, body: String) {
        _state.update { s ->
            s.copy(
                recipients = (s.recipients + addresses.filter(::isDialable).map { Recipient(it) }).distinctBy { norm(it.address) },
                body = body.ifEmpty { s.body },
                segments = sms.segmentCount(body.ifEmpty { s.body }),
            )
        }
    }

    fun onContactsPermissionChanged(granted: Boolean) {
        _state.update { it.copy(hasContactsPermission = granted) }
        if (granted) refreshSuggestions()
    }

    private fun refreshSuggestions() {
        viewModelScope.launch {
            val results = runCatching { contacts.search(queryFlow.value) }.getOrDefault(emptyList())
            _state.update { it.copy(suggestions = results) }
        }
    }

    fun onQueryChange(q: String) {
        // Typing a separator commits a raw number as a recipient.
        if (q.endsWith(",") || q.endsWith(";")) {
            addRaw(q.dropLast(1))
            return
        }
        _state.update { it.copy(query = q) }
        queryFlow.value = q
    }

    fun addContact(contact: ContactInfo) = addRecipient(Recipient(contact.number, contact.name))

    /** Commits the typed text as a raw number when it is dialable. */
    fun addRaw(text: String = _state.value.query) {
        val t = text.trim()
        if (!isDialable(t)) return
        addRecipient(Recipient(t))
    }

    private fun addRecipient(r: Recipient) {
        _state.update { s ->
            if (s.recipients.any { norm(it.address) == norm(r.address) }) s.copy(query = "")
            else s.copy(recipients = s.recipients + r, query = "")
        }
        queryFlow.value = ""
    }

    fun removeRecipient(r: Recipient) = _state.update { s -> s.copy(recipients = s.recipients - r) }

    fun onBodyChange(text: String) = _state.update { it.copy(body = text, segments = if (text.isEmpty()) 0 else sms.segmentCount(text)) }

    fun selectSim(subId: Int) = _state.update { it.copy(selectedSubId = subId) }

    fun send() {
        val pendingRaw = _state.value.query
        if (isDialable(pendingRaw)) addRaw(pendingRaw)
        val s = _state.value
        val body = s.body.trim()
        if (body.isEmpty() || s.recipients.isEmpty() || s.sending) return
        val addresses = s.recipients.map { it.address }
        if (!sms.canSendDirectly()) {
            events.trySend(ComposeEvent.SendViaSystemApp(addresses, body))
            return
        }
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            var firstThread: Long? = null
            var failures = 0
            for (address in addresses) {
                val msg = runCatching { sms.send(address, body, s.selectedSubId) }.getOrNull()
                if (msg == null) failures++ else if (firstThread == null) firstThread = msg.threadId
            }
            _state.update { it.copy(sending = false, body = if (failures == addresses.size) it.body else "", segments = 0) }
            when {
                failures == addresses.size -> events.send(ComposeEvent.Error("Couldn't send message"))
                addresses.size == 1 && firstThread != null -> events.send(ComposeEvent.OpenThread(firstThread))
                else -> {
                    if (failures > 0) events.send(ComposeEvent.Error("$failures of ${addresses.size} messages failed"))
                    events.send(ComposeEvent.Done)
                }
            }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 200L

        /** A raw recipient: optional +, then 3–15 digits (spaces, dashes, brackets allowed). */
        fun isDialable(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty()) return false
            if (!t.all { it.isDigit() || it in "+ -()" }) return false
            if (t.indexOf('+') > 0) return false
            val digits = t.count { it.isDigit() }
            return digits in 3..15
        }

        fun norm(address: String): String = address.filter { it.isDigit() }.takeLast(10)
    }
}
