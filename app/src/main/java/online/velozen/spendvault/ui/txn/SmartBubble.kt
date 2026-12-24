package online.velozen.spendvault.ui.txn

import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.TxnWithCategory
import online.velozen.spendvault.inbox.SenderId
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.otp.OtpDetector
import online.velozen.spendvault.otp.OtpFormat
import online.velozen.spendvault.parser.BalanceUpdateParser
import online.velozen.spendvault.parser.CardBillParser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How a bank / merchant message is drawn in a conversation instead of a plain text bubble (SPEC §5.4). */
sealed interface SmartBubble {

    /** TXN-4: parsed transaction. */
    data class Txn(
        val transactionId: Long,
        val tone: TxnTone,
        val outcome: TxnOutcome,
        /** "− ₹2,340" / "+ ₹85,000" / "₹499" (failed). */
        val amountText: String,
        /** "Debited" / "Credited" / "Refund" / "Reversed" / "Failed". */
        val label: String,
        val counterparty: String?,
        val accountMask: String?,
        val channel: String?,
        val categoryName: String?,
        val categoryIcon: String?,
        val categoryColor: Long?,
        /** "Bal ₹12,400.50" when the SMS stated the balance after. */
        val balanceText: String?,
    ) : SmartBubble

    /** TXN-6: card bill / statement. */
    data class Bill(
        val cardMask: String?,
        val totalDueText: String,
        val minDueText: String?,
        val dueDateText: String?,
        val status: BillStatus?,
    ) : SmartBubble

    /** TXN-7: standalone balance message, neutral blue-grey. */
    data class Balance(
        val accountMask: String?,
        val balanceText: String,
        val isCard: Boolean,
    ) : SmartBubble

    /** OTP-1: one-time code, lavender. */
    data class Otp(
        val code: String,
        val issuer: String?,
        /** "Login" / "Payment" / "Delivery" ... */
        val purpose: String,
    ) : SmartBubble
}

enum class BillStatus(val label: String) { DUE("Due"), PAID("Paid"), OVERDUE("Overdue") }

/** Pure message → [SmartBubble] mapping; unit-tested. */
object SmartBubbleMapper {

    private val dueFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

    /**
     * Bubble per message id for a thread. Only incoming messages are considered; bill / balance
     * parsing runs only for business senders or messages filed as transactions / bills, so a
     * personal chat that mentions "due date" stays a plain bubble.
     */
    fun mapThread(
        messages: List<MessageEntity>,
        txns: List<TxnWithCategory>,
        cardBills: List<CardBillEntity>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<Long, SmartBubble> {
        if (messages.isEmpty()) return emptyMap()
        val byId = txns.associateBy { it.txn.id }
        val bills = cardBills.associateBy { it.cardKey }
        val out = HashMap<Long, SmartBubble>()
        for (m in messages) {
            map(m, m.transactionId?.let(byId::get), bills, now, zone)?.let { out[m.id] = it }
        }
        return out
    }

    fun map(
        message: MessageEntity,
        txn: TxnWithCategory?,
        cardBills: Map<String, CardBillEntity>,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): SmartBubble? {
        if (message.direction != MessageDirection.IN) return null
        if (txn != null) return txnBubble(txn, message.body)
        otpBubble(message)?.let { return it }
        if (!isFinancialSender(message)) return null
        CardBillParser.parse(message.address, message.body, message.timestamp)?.let { bill ->
            if (bill.totalDueMinor <= 0) return@let
            val stored = cardBills[bill.cardKey]
            return SmartBubble.Bill(
                cardMask = TxnFormat.accountMask(bill.cardKey.takeIf { it != message.address }),
                totalDueText = TxnFormat.amount(bill.totalDueMinor, bill.currency),
                minDueText = bill.minDueMinor?.takeIf { it > 0 }?.let { TxnFormat.amount(it, bill.currency) },
                dueDateText = bill.dueDate?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().format(dueFmt) },
                status = billStatus(bill.dueDate, message, stored, now, zone),
            )
        }
        BalanceUpdateParser.parse(message.address, message.body, message.timestamp)?.let { snap ->
            return SmartBubble.Balance(
                accountMask = TxnFormat.accountMask(snap.accountKey),
                balanceText = TxnFormat.amount(snap.balanceMinor, snap.currency),
                isCard = snap.isCard,
            )
        }
        return null
    }

    fun txnBubble(row: TxnWithCategory, body: String?): SmartBubble.Txn {
        val t = row.txn
        val outcome = TxnFormat.outcomeOf(body)
        val tone = TxnFormat.tone(t.direction, outcome)
        return SmartBubble.Txn(
            transactionId = t.id,
            tone = tone,
            outcome = outcome,
            amountText = TxnFormat.signedAmount(t.amountMinor, t.currency, tone),
            label = TxnFormat.label(t.direction, outcome) ?: "Transaction",
            counterparty = TxnFormat.counterparty(t.counterparty),
            accountMask = TxnFormat.accountMask(t.accountKey),
            channel = TxnFormat.channelLabel(t.channel),
            categoryName = row.categoryName,
            categoryIcon = row.categoryIcon,
            categoryColor = row.categoryColor,
            balanceText = t.balanceMinor?.let { "Bal " + TxnFormat.amount(it, t.currency) },
        )
    }

    /**
     * Only for messages saved as an OTP or filed as one, so a PIN code in a chat stays plain. The
     * code is read from the text: the thread keeps it after the OTP itself has been cleaned up.
     */
    private fun otpBubble(message: MessageEntity): SmartBubble.Otp? {
        if (message.otpId == null && message.category != MessageCategory.OTP) return null
        val otp = OtpDetector.detect(message.body, message.address, message.timestamp) ?: return null
        return SmartBubble.Otp(code = otp.code, issuer = otp.issuer, purpose = OtpFormat.purposeLabel(otp.purpose))
    }

    /**
     * Paid when the stored bill for this card is this statement and a payment was detected;
     * otherwise Due / Overdue from the due date — but only for the card's current statement
     * (older statements were superseded, so their state is unknown and no status is shown).
     */
    internal fun billStatus(
        dueDate: Long?,
        message: MessageEntity,
        stored: CardBillEntity?,
        now: Long,
        zone: ZoneId,
    ): BillStatus? {
        val isCurrent = stored == null ||
            (message.rawSmsId != null && stored.rawSmsId == message.rawSmsId) ||
            stored.statementAt <= message.timestamp
        if (!isCurrent) return null
        if (stored != null && stored.paidAt != null && stored.paidAt >= stored.statementAt && stored.isFullyPaid) return BillStatus.PAID
        val due = dueDate ?: return BillStatus.DUE
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val dueDay = Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
        return if (dueDay.isBefore(today)) BillStatus.OVERDUE else BillStatus.DUE
    }

    private fun isFinancialSender(m: MessageEntity): Boolean {
        if (m.category == MessageCategory.TRANSACTIONS || m.category == MessageCategory.BILLS) return true
        if (m.category == MessageCategory.PERSONAL || m.category == MessageCategory.OTP || m.category == MessageCategory.SPAM) return false
        val kind = SenderId.parse(m.address).kind
        return kind == SenderId.Kind.ALPHANUMERIC || kind == SenderId.Kind.SHORT_CODE
    }
}
