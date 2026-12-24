package online.velozen.spendvault.ui.offers

import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.OfferMessage
import online.velozen.spendvault.inbox.OfferBrief
import online.velozen.spendvault.ui.messages.ConversationRow
import online.velozen.spendvault.ui.messages.InboxFilter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One card of the Offers tab: the newest message carrying [brief] from [brand]. */
data class OfferCard(
    val messageId: Long,
    val brand: OfferBrand,
    val brief: OfferBrief,
    val timestamp: Long,
    val isUnread: Boolean,
    /** The card's thread, for the long-press actions. */
    val thread: ConversationRow,
)

data class ExpiryLabel(val text: String, val isClose: Boolean, val hasEnded: Boolean)

/** Pure logic of the Offers tab. */
object OfferFeed {

    fun card(offer: OfferMessage, brief: OfferBrief): OfferCard = OfferCard(
        messageId = offer.message.id,
        brand = OfferBrands.forSender(offer.message.address, offer.conversation.displayName),
        brief = brief,
        timestamp = offer.message.timestamp,
        isUnread = !offer.message.isRead,
        thread = InboxFilter.toRow(ConversationWithTxn(offer.conversation, txnAmountMinor = null, txnDirection = null, txnCurrency = null)),
    )

    /**
     * Cards to show from [cards] (newest first). Filters before collapsing repeats, so an unread
     * repeat in another thread of the brand still shows up under the Unread filter.
     */
    fun visible(cards: List<OfferCard>, unreadOnly: Boolean, hiddenThreadId: Long?): List<OfferCard> = cards
        .filter { (!unreadOnly || it.isUnread) && it.thread.threadId != hiddenThreadId }
        .distinctBy(::sameOffer)

    /** Expiry is left out: reminders repeat an offer as "ends 24 Dec", "ends tomorrow", "ends tonight". */
    private fun sameOffer(card: OfferCard): List<String?> =
        listOf(card.brand.key, card.brief.headline.lowercase(), card.brief.detail?.lowercase(), card.brief.code?.uppercase())

    fun expiry(expiresOn: LocalDate, today: LocalDate): ExpiryLabel {
        val days = ChronoUnit.DAYS.between(today, expiresOn)
        val date = expiresOn.format(if (days > 300) yearFmt else dayFmt)
        return when {
            days < 0 -> ExpiryLabel("Ended $date", isClose = false, hasEnded = true)
            days == 0L -> ExpiryLabel("Ends today", isClose = true, hasEnded = false)
            days == 1L -> ExpiryLabel("Ends tomorrow", isClose = true, hasEnded = false)
            else -> ExpiryLabel("Ends $date", isClose = days <= CLOSE_DAYS, hasEnded = false)
        }
    }

    private const val CLOSE_DAYS = 3
    private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val yearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
}
