package online.velozen.spendvault.ui.txn

import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.db.TxnWithCategory
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.ui.messages.msg
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

fun txn(
    id: Long,
    amountMinor: Long = 234_000,
    direction: String = "DEBIT",
    counterparty: String = "Swiggy",
    account: String = "••••1234",
    balance: Long? = null,
    channel: String = "UPI",
    categoryId: Long? = 3,
    rawSmsId: Long? = 77,
) = TransactionEntity(
    id = id,
    rawSmsId = rawSmsId,
    amountMinor = amountMinor,
    currency = "INR",
    direction = direction,
    accountKey = account,
    counterparty = counterparty,
    balanceMinor = balance,
    occurredAt = 0,
    channel = channel,
    categoryId = categoryId,
)

fun row(t: TransactionEntity, cat: String? = "Food") = TxnWithCategory(t, cat, if (cat != null) "🍔" else null, if (cat != null) 0xFFFFA000 else null)

class SmartBubbleMapperTest {
    private lateinit var saved: Locale
    private val zone = ZoneOffset.UTC
    private val day = 86_400_000L

    @Before fun setUp() { saved = Locale.getDefault(); Locale.setDefault(Locale.US) }
    @After fun tearDown() { Locale.setDefault(saved) }

    @Test fun txnBubble_mapsAllFields() {
        val m = msg(1, body = "Rs 2340 debited from A/c XX1234 to Swiggy. Avl bal Rs 12400.50", address = "VM-HDFCBK")
            .copy(transactionId = 10)
        val out = SmartBubbleMapper.mapThread(listOf(m), listOf(row(txn(10, balance = 1_240_050))), emptyList(), 0, zone)
        val b = out[1] as SmartBubble.Txn
        assertEquals(10L, b.transactionId)
        assertEquals(TxnTone.DEBIT, b.tone)
        assertEquals("\u2212 ₹2,340", b.amountText)
        assertEquals("Debited", b.label)
        assertEquals("Swiggy", b.counterparty)
        assertEquals("••••1234", b.accountMask)
        assertEquals("UPI", b.channel)
        assertEquals("Food", b.categoryName)
        assertEquals("Bal ₹12,400.50", b.balanceText)
    }

    @Test fun txnBubble_creditRefundFailed() {
        val credit = SmartBubbleMapper.txnBubble(row(txn(1, 8_500_000, "CREDIT", counterparty = "Unknown"), null), "Salary credited")
        assertEquals(TxnTone.CREDIT, credit.tone)
        assertEquals("+ ₹85,000", credit.amountText)
        assertNull(credit.counterparty)
        assertNull(credit.categoryName)

        val refund = SmartBubbleMapper.txnBubble(row(txn(2, 49_900, "CREDIT")), "Refund of Rs 499 credited")
        assertEquals("Refund", refund.label)
        assertEquals(TxnTone.CREDIT, refund.tone)

        val failed = SmartBubbleMapper.txnBubble(row(txn(3)), "Txn of Rs 2340 failed")
        assertEquals(TxnTone.FAILED, failed.tone)
        assertEquals("₹2,340", failed.amountText)
        assertEquals("Failed", failed.label)
    }

    @Test fun outgoingAndPersonal_stayPlain() {
        val out = msg(1, direction = MessageDirection.OUT, body = "Total Amount Due Rs.5,250.00").copy(transactionId = 10)
        val personal = msg(2, body = "Total Amount Due Rs.5,250.00 Due Date 05-12-2024", address = "+919876543210")
        val personalCat = msg(3, body = "Avl Bal: Rs.100 in A/c XX1234", address = "VM-HDFCBK", category = MessageCategory.PERSONAL)
        val map = SmartBubbleMapper.mapThread(listOf(out, personal, personalCat), listOf(row(txn(10))), emptyList(), 0, zone)
        assertTrue(map.isEmpty())
    }

    @Test fun billCard_parsedFromStatement() {
        val at = LocalDate.of(2024, 11, 20).atStartOfDay(zone).toInstant().toEpochMilli()
        val m = msg(5, at = at, address = "VM-HDFCBK",
            body = "HDFC Bank Credit Card XX1234: Total Amount Due Rs.5,250.00. Min Due Rs.525.00. Due Date 05-12-2024.")
        val now = LocalDate.of(2024, 11, 25).atStartOfDay(zone).toInstant().toEpochMilli()
        val b = SmartBubbleMapper.mapThread(listOf(m), emptyList(), emptyList(), now, zone)[5] as SmartBubble.Bill
        assertEquals("••••1234", b.cardMask)
        assertEquals("₹5,250", b.totalDueText)
        assertEquals("₹525", b.minDueText)
        assertTrue(b.dueDateText!!.contains("Dec"))
        assertEquals(BillStatus.DUE, b.status)
    }

    @Test fun billStatus_paidOverdueAndSuperseded() {
        val m = msg(5, at = 10 * day).copy(rawSmsId = 50)
        val stored = CardBillEntity(cardKey = "••••1234", totalDueMinor = 1, statementAt = 10 * day, rawSmsId = 50, updatedAt = 0)
        assertEquals(BillStatus.PAID, SmartBubbleMapper.billStatus(20 * day, m, stored.copy(paidAt = 12 * day), 13 * day, zone))
        assertEquals(BillStatus.OVERDUE, SmartBubbleMapper.billStatus(20 * day, m, stored, 21 * day, zone))
        assertEquals(BillStatus.DUE, SmartBubbleMapper.billStatus(20 * day, m, stored, 20 * day, zone))
        val newer = stored.copy(statementAt = 40 * day, rawSmsId = 99, paidAt = 41 * day)
        assertNull(SmartBubbleMapper.billStatus(20 * day, m, newer, 45 * day, zone))
    }

    @Test fun balanceBubble_neutral() {
        val m = msg(6, address = "VM-HDFCBK", body = "Dear Customer, Avl Bal: Rs.12,345.67 in A/c XX1234.")
        val b = SmartBubbleMapper.mapThread(listOf(m), emptyList(), emptyList(), 0, zone)[6] as SmartBubble.Balance
        assertEquals("₹12,345.67", b.balanceText)
        assertEquals("••••1234", b.accountMask)
    }

    @Test fun otpBubble_fromLinkedOrOtpCategoryMessage() {
        val body = "482913 is your OTP to login to HDFC Bank NetBanking. Valid for 10 mins."
        val filed = msg(1, address = "VM-HDFCBK", body = body, category = MessageCategory.OTP)
        val linked = msg(2, address = "VM-HDFCBK", body = body, category = MessageCategory.TRANSACTIONS).copy(otpId = 4)
        val map = SmartBubbleMapper.mapThread(listOf(filed, linked), emptyList(), emptyList(), 0, zone)
        val b = map[1] as SmartBubble.Otp
        assertEquals("482913", b.code)
        assertEquals("HDFC Bank", b.issuer)
        assertEquals("Login", b.purpose)
        assertEquals(b, map[2])
    }

    @Test fun otpBubble_transactionWins() {
        val m = msg(1, address = "VM-HDFCBK", body = "482913 is your OTP for login.", category = MessageCategory.OTP)
            .copy(transactionId = 10, otpId = 4)
        assertTrue(SmartBubbleMapper.mapThread(listOf(m), listOf(row(txn(10))), emptyList(), 0, zone)[1] is SmartBubble.Txn)
    }

    @Test fun otpBubble_notForChatsOutgoingOrMessagesWithoutCode() {
        val body = "482913 is your OTP for login."
        val chat = msg(1, body = body, category = MessageCategory.PERSONAL)
        val sent = msg(2, body = body, direction = MessageDirection.OUT, category = MessageCategory.OTP)
        val noCode = msg(3, address = "VM-HDFCBK", body = "Never share your OTP with anyone.", category = MessageCategory.OTP)
        assertTrue(SmartBubbleMapper.mapThread(listOf(chat, sent, noCode), emptyList(), emptyList(), 0, zone).isEmpty())
    }

    @Test fun unlinkedTxnId_fallsBackToParsing() {
        // Transaction row not loaded (deleted / not yet synced): plain bubble unless bill/balance.
        val m = msg(7, address = "VM-HDFCBK", body = "Rs 500 debited to Zomato").copy(transactionId = 99)
        assertTrue(SmartBubbleMapper.mapThread(listOf(m), emptyList(), emptyList(), 0, zone).isEmpty())
    }
}
