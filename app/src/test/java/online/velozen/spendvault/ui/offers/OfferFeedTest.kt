package online.velozen.spendvault.ui.offers

import online.velozen.spendvault.data.db.OfferMessage
import online.velozen.spendvault.inbox.OfferBriefParser
import online.velozen.spendvault.ui.messages.conv
import online.velozen.spendvault.ui.messages.msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OfferFeedTest {
    private val today = LocalDate.of(2026, 12, 20)

    private fun card(id: Long, body: String, sender: String = "VM-MYNTRA-P", threadId: Long = 1, read: Boolean = true): OfferCard {
        val m = msg(id, threadId = threadId, body = body, address = sender, read = read)
        return OfferFeed.card(OfferMessage(m, conv(threadId, address = sender)), OfferBriefParser.parse(body, today))
    }

    private fun ids(cards: List<OfferCard>, unreadOnly: Boolean = false, hidden: Long? = null) =
        OfferFeed.visible(cards, unreadOnly, hidden).map { it.messageId }

    @Test fun card_carriesMessageAndThread() {
        val c = card(7, "Flat 50% off on shoes", threadId = 3, read = false)
        assertEquals(7L, c.messageId)
        assertEquals(3L, c.thread.threadId)
        assertEquals("VM-MYNTRA-P", c.thread.address)
        assertEquals("Myntra", c.brand.name)
        assertEquals("Flat 50% off", c.brief.headline)
        assertTrue(c.isUnread)
    }

    @Test fun repeatsOfOneOffer_collapseIntoTheNewest() {
        val cards = listOf(
            card(5, "Flat 50% off on shoes ends tonight! https://myntr.in/a1", sender = "AD-MYNTRA", threadId = 2),
            card(4, "Flat 40% off on shoes"),
            card(3, "FLAT 50% OFF on shoes. Valid till 24 Dec. https://myntr.in/b2"),
            card(2, "Flat 50% off on shoes", sender = "AX-AMAZON-P", threadId = 9),
            card(1, "Flat 50% off on shoes. Use code SHOE50"),
        )
        // Not repeats: another percentage, another brand, a coupon.
        assertEquals(listOf(5L, 4L, 2L, 1L), ids(cards))
    }

    @Test fun unreadFilter_appliesBeforeCollapsing() {
        val cards = listOf(
            card(3, "Flat 50% off", sender = "AD-MYNTRA", threadId = 2, read = true),
            card(2, "Flat 50% off", threadId = 1, read = false),
            card(1, "Up to 20% off", threadId = 1, read = true),
        )
        assertEquals(listOf(3L, 1L), ids(cards))
        assertEquals(listOf(2L), ids(cards, unreadOnly = true))
    }

    @Test fun threadBeingDeleted_isHidden() {
        val cards = listOf(card(2, "Flat 50% off", threadId = 1), card(1, "Up to 20% off", threadId = 2))
        assertEquals(listOf(1L), ids(cards, hidden = 1))
    }

    @Test fun expiry_labels() {
        fun label(day: LocalDate) = OfferFeed.expiry(day, today)
        assertEquals(ExpiryLabel("Ends today", isClose = true, hasEnded = false), label(today))
        assertEquals("Ends tomorrow", label(today.plusDays(1)).text)
        assertTrue(label(today.plusDays(3)).isClose)
        assertFalse(label(today.plusDays(4)).isClose)
        assertTrue(label(today.plusDays(4)).text.startsWith("Ends 24 "))
        val past = label(today.minusDays(1))
        assertTrue(past.hasEnded && !past.isClose && past.text.startsWith("Ended 19 "))
    }
}
