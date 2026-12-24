package online.velozen.spendvault.ui.offers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import online.velozen.spendvault.inbox.OfferBriefParser
import online.velozen.spendvault.messaging.ConversationStore
import java.time.Instant
import java.time.ZoneId

data class OffersUiState(
    /** Every recent offer, newest first; the screen narrows it with [OfferFeed.visible]. */
    val cards: List<OfferCard> = emptyList(),
    val loaded: Boolean = false,
)

/** Offers tab: parses promotional messages into cards, off the main thread. */
class OffersViewModel(
    store: ConversationStore,
    parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {

    val state: StateFlow<OffersUiState> = store.observeOffers(MAX_OFFERS)
        .runningFold(OffersUiState()) { previous, offers ->
            // Reading or pinning a thread re-emits the whole list; only new messages need parsing.
            val known = previous.cards.associateBy({ it.messageId }, { it.brief })
            val cards = offers.map { offer ->
                val m = offer.message
                val brief = known[m.id]
                    ?: OfferBriefParser.parse(m.body, receivedOn = Instant.ofEpochMilli(m.timestamp).atZone(zone).toLocalDate())
                OfferFeed.card(offer, brief)
            }
            OffersUiState(cards, loaded = true)
        }
        .flowOn(parseDispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OffersUiState())

    companion object {
        /** Messages read for the feed; older offers have expired and stay reachable in their threads. */
        const val MAX_OFFERS = 200
    }
}
