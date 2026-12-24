package online.velozen.spendvault.messaging

import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.inbox.InboxCategory
import online.velozen.spendvault.inbox.SenderRule
import online.velozen.spendvault.ui.messages.MessagingLaunch
import online.velozen.spendvault.ui.messages.MessagingRoutes
import online.velozen.spendvault.ui.messages.keepsScreenOnOtpTap
import online.velozen.spendvault.ui.nav.Dest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagingUiLogicTest {

    @Test fun launch_notificationThreadWins() {
        assertEquals(MessagingLaunch.OpenThread(7), MessagingLaunch.from(null, null, 7, null))
    }

    @Test fun launch_parsesSmstoWithBodyAndMultipleRecipients() {
        val l = MessagingLaunch.from("android.intent.action.SENDTO", "smsto:+919876543210;9988776655?body=hi%20there", null, null)
        assertEquals(MessagingLaunch.Compose(listOf("+919876543210", "9988776655"), "hi there"), l)
    }

    @Test fun launch_extraBodyBeatsUriBody_andIgnoresOtherSchemes() {
        assertEquals(
            MessagingLaunch.Compose(listOf("123"), "extra"),
            MessagingLaunch.from("android.intent.action.VIEW", "sms:123?body=uri", null, "extra"),
        )
        assertNull(MessagingLaunch.from("android.intent.action.VIEW", "https://x.y", null, null))
        assertNull(MessagingLaunch.from("android.intent.action.MAIN", null, null, null))
    }

    @Test fun routes_messagingDetection() {
        assertTrue(MessagingRoutes.isMessaging(MessagingRoutes.INBOX))
        assertTrue(MessagingRoutes.isMessaging("msg/thread/{threadId}"))
        assertFalse(MessagingRoutes.isMessaging("dashboard"))
        assertFalse(MessagingRoutes.isMessaging(null))
    }

    @Test fun notificationPolicy_channels() {
        assertNull(NotificationPolicy.channelFor(MessageCategory.SPAM))
        assertEquals(NotificationPolicy.CHANNEL_PERSONAL, NotificationPolicy.channelFor(null))
        assertEquals(NotificationPolicy.CHANNEL_TRANSACTIONS, NotificationPolicy.channelFor(MessageCategory.TRANSACTIONS))
        assertEquals(NotificationPolicy.CHANNEL_OTP, NotificationPolicy.channelFor(MessageCategory.OTP))
        assertEquals(NotificationPolicy.CHANNEL_OFFERS, NotificationPolicy.channelFor(MessageCategory.OFFERS))
        assertEquals(NotificationPolicy.CHANNEL_BILLS, NotificationPolicy.channelFor(MessageCategory.BILLS))
    }

    @Test fun notificationPolicy_shouldNotify() {
        val c = online.velozen.spendvault.data.db.ConversationEntity(threadId = 1, addresses = "x")
        assertTrue(NotificationPolicy.shouldNotify(c, MessageCategory.PERSONAL, otpHandled = false))
        assertFalse(NotificationPolicy.shouldNotify(c, MessageCategory.OTP, otpHandled = true))
        assertFalse(NotificationPolicy.shouldNotify(c.copy(isMuted = true), MessageCategory.PERSONAL, false))
        assertFalse(NotificationPolicy.shouldNotify(c.copy(isBlocked = true), MessageCategory.PERSONAL, false))
        assertFalse(NotificationPolicy.shouldNotify(c, MessageCategory.SPAM, false))
    }

    @Test fun notificationPolicy_amounts() {
        assertEquals("₹10 credited", NotificationPolicy.amountLabel("CREDIT", 1000, "INR"))
        assertEquals("₹2,340 debited", NotificationPolicy.amountLabel("DEBIT", 234000, "INR"))
        assertEquals("₹499 refunded", NotificationPolicy.amountLabel("CREDIT", 49900, "INR", "Refund of Rs 499 processed"))
        assertNull(NotificationPolicy.amountLabel(null, 1000, "INR"))
        assertNull(NotificationPolicy.amountColor(null))
        assertTrue(NotificationPolicy.canReply("+919876543210"))
        assertFalse(NotificationPolicy.canReply("VM-HDFCBK"))
        assertEquals(0xFF34D399.toInt(), NotificationPolicy.amountColor("CREDIT"))
        assertEquals(0xFFFF6B6B.toInt(), NotificationPolicy.amountColor("DEBIT"))
        assertNotEquals(NotificationPolicy.notificationId(1), NotificationPolicy.notificationId(2))
    }

    @Test fun notificationPolicy_counterpartyLine() {
        assertEquals("from Asha", NotificationPolicy.counterpartyLine("CREDIT", "Asha", "HDFC Bank"))
        assertEquals("to Swiggy", NotificationPolicy.counterpartyLine("DEBIT", " Swiggy ", "HDFC Bank"))
        assertEquals("HDFC Bank", NotificationPolicy.counterpartyLine("DEBIT", "Unknown", "HDFC Bank"))
        assertEquals("HDFC Bank", NotificationPolicy.counterpartyLine("CREDIT", null, "HDFC Bank"))
    }

    @Test fun smsSegments() {
        assertEquals(1, SmsSegments.estimate("a".repeat(160)))
        assertEquals(2, SmsSegments.estimate("a".repeat(161)))
        assertEquals(1, SmsSegments.estimate("अ".repeat(70)))
        assertEquals(2, SmsSegments.estimate("अ".repeat(71)))
    }

    @Test fun inboxCategories_roundTrip() {
        InboxCategory.entries.forEach { assertEquals(it, InboxCategories.fromStored(InboxCategories.toStored(it))) }
        assertEquals("Bills & Updates", InboxCategories.label(MessageCategory.BILLS))
    }

    @Test fun classifierAdapter_appliesSenderRule() = runTest {
        val adapter = InboxClassifierAdapter(
            rules = { listOf(SenderRule("AD-FOOMRT", InboxCategory.OFFER)) },
            isContact = { false },
        )
        assertEquals(MessageCategory.OFFERS, adapter.classify("VM-FOOMRT-P", "hello there"))
    }

    @Test fun classifierAdapter_contactIsPersonal() = runTest {
        val adapter = InboxClassifierAdapter(rules = { emptyList() }, isContact = { true })
        assertEquals(MessageCategory.PERSONAL, adapter.classify("+919876543210", "dinner at 8?"))
    }

    @Test fun launch_notificationDeepLinks_otpThenTransactionThenThread() {
        assertEquals(MessagingLaunch.OpenOtp(5), MessagingLaunch.from(null, null, 7, null, otpId = 5, transactionId = 9))
        assertEquals(MessagingLaunch.OpenTransaction(9), MessagingLaunch.from(null, null, 7, null, otpId = null, transactionId = 9))
        assertEquals(MessagingLaunch.OpenThread(7), MessagingLaunch.from(null, null, 7, null, otpId = -1, transactionId = 0))
        assertNull(MessagingLaunch.from(null, null, null, null, otpId = 0, transactionId = -1))
    }

    @Test fun otpsHaveNoBottomTab() {
        assertEquals(listOf("Messages", "Finance", "Insights"), Dest.entries.filter { it.tabOf == null }.map { it.label })
    }

    @Test fun otpTap_leavesTabsButKeepsScreensBelowTheInbox() {
        // Cold start (no destination yet) and every tab: the inbox at the bottom of the stack is shown.
        assertFalse(keepsScreenOnOtpTap(null))
        Dest.entries.forEach { assertFalse(it.route, keepsScreenOnOtpTap(it.route)) }
        // A draft or a half-filled form must survive: Back returns to it.
        listOf(MessagingRoutes.THREAD, MessagingRoutes.COMPOSE, MessagingRoutes.TRANSACTION, "settings").forEach {
            assertTrue(it, keepsScreenOnOtpTap(it))
        }
    }
}
