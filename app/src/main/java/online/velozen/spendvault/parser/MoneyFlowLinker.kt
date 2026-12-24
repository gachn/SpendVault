package online.velozen.spendvault.parser

import online.velozen.spendvault.data.DefaultCategories
import online.velozen.spendvault.data.db.TransactionEntity
import kotlin.math.abs

/** A stored transaction together with the SMS it came from. */
data class FlowInput(val txn: TransactionEntity, val body: String)

/**
 * What the user's own SMS reveal about them: which accounts are theirs and which names and
 * payment handles they move money under. Learned on-device from transfers whose two legs carry
 * the same bank reference; held in memory only.
 */
data class OwnIdentity(
    val accounts: Set<String> = emptySet(),
    val names: Set<String> = emptySet(),
    val handles: Set<String> = emptySet(),
) {
    operator fun plus(o: OwnIdentity) = OwnIdentity(accounts + o.accounts, names + o.names, handles + o.handles)
}

/**
 * Decides which money only moved around rather than being spent or earned:
 *  - credit-card bill payments: the bank debit and the card's "payment received" are linked to the
 *    card, repeats of the same confirmation are hidden, and neither counts as spend or income;
 *  - self-transfers: a debit and a credit on two of the user's accounts, matched on evidence
 *    (shared reference, named account, own name) before falling back to timing.
 *
 * Only ever returns rows that need changing, never touches rows the user has verified, and gives
 * the same answer when run again. Pure Kotlin.
 */
object MoneyFlowLinker {

    private const val DAY = 86_400_000L
    private const val REFERENCE_WINDOW = 7 * DAY
    private const val EVIDENCE_WINDOW = 3 * DAY
    private const val CARD_WINDOW = 5 * DAY

    /** How far around a new transaction the caller must load rows for the result to be stable. */
    const val LOOKBACK_MS = REFERENCE_WINDOW

    /** Timing alone is not proof for tiny amounts: ₹1 mandate checks coincide constantly. */
    private const val MIN_TIMING_ONLY_MINOR = 100_00L

    /** Whether [body] records nothing itself but can show that another transaction was the user's own. */
    fun confirmsOwnTransfer(body: String): Boolean =
        sentConfirmation.containsMatchIn(body) || ownAccountConfirmation.containsMatchIn(body)

    private class Flow(val txn: TransactionEntity, body: String) {
        val read: BankRead? = BankSmsReader.read(body)
        val refs: Set<String> = BankReference.all(body) + setOfNotNull(read?.reference, txn.referenceId?.takeIf { it.length >= 10 })
        val party: String = read?.party ?: txn.counterparty.takeIf { it != "Unknown" }.orEmpty()
        val debit = txn.direction == "DEBIT"
        val editable = !txn.userVerified && txn.rawSmsId != null
        val onCard = read?.kind == SmsKind.CARD_SPEND || read?.kind == SmsKind.CARD_REFUND || read?.kind == SmsKind.CARD_PAYMENT_IN
        val isRefund = refundCue.containsMatchIn(body)
        var result: TransactionEntity = txn
        var linked = false
    }

    data class Result(val changed: List<TransactionEntity>, val identity: OwnIdentity)

    /**
     * [inputs] are all non-duplicate SMS transactions in the period. [confirmations] are bodies of
     * messages that recorded no transaction but may name the user's own accounts.
     */
    fun link(
        inputs: List<FlowInput>,
        confirmations: List<String> = emptyList(),
        known: OwnIdentity = OwnIdentity(),
    ): Result {
        val flows = inputs.filter { !it.txn.isDuplicate }.map { Flow(it.txn, it.body) }.sortedBy { it.txn.occurredAt }
        hideRepeatedAlerts(flows)
        linkCardPayments(flows)
        val identity = known + learnIdentity(flows, confirmations, known)
        linkSelfTransfers(flows, identity, confirmations)
        return Result(flows.filter { it.result != it.txn }.map { it.result }, identity)
    }

    // ── Repeats ────────────────────────────────────────────────────────────────────────────

    /** An autopay confirmation next to the normal alert for the same purchase. */
    private fun hideRepeatedAlerts(flows: List<Flow>) {
        val originals = flows.filter { it.debit && it.read?.mayRepeatAlert != true }.groupBy { it.txn.accountKey to it.txn.amountMinor }
        val used = HashSet<Long>()
        for (f in flows) {
            if (!f.editable || f.read?.mayRepeatAlert != true) continue
            val original = originals[f.txn.accountKey to f.txn.amountMinor].orEmpty()
                .filter { it.txn.id !in used && abs(it.txn.occurredAt - f.txn.occurredAt) <= DAY }
                .minByOrNull { abs(it.txn.occurredAt - f.txn.occurredAt) } ?: continue
            used += original.txn.id
            f.markDuplicateOf(original)
        }
    }

    private fun Flow.markDuplicateOf(original: Flow) {
        result = result.copy(isDuplicate = true, dupGroupId = original.txn.dupGroupId ?: "grp-${original.txn.id}")
        linked = true
    }

    // ── Card bill payments ─────────────────────────────────────────────────────────────────

    private fun linkCardPayments(flows: List<Flow>) {
        val received = ArrayList<Flow>()
        for (f in flows) {
            if (f.linked || f.read?.kind != SmsKind.CARD_PAYMENT_IN) continue
            // Issuers send two or three messages per payment (received, credited, limit restored).
            val first = received.lastOrNull {
                it.txn.accountKey == f.txn.accountKey && it.txn.amountMinor == f.txn.amountMinor &&
                    f.txn.occurredAt - it.txn.occurredAt <= CARD_WINDOW &&
                    (it.read?.reference == null || f.read.reference == null || it.read.reference == f.read.reference)
            }
            if (first != null && f.editable) {
                f.markDuplicateOf(first)
            } else {
                f.markCardPayment(f.txn.accountKey)
                received += f
            }
        }

        val payers = flows.filter { it.debit && !it.linked && !it.onCard }
        val byAmount = payers.groupBy { it.txn.amountMinor }
        for (credit in received) {
            val payer = byAmount[credit.txn.amountMinor].orEmpty()
                .filter { !it.linked && paidCard(it, credit) }
                .minByOrNull { abs(it.txn.occurredAt - credit.txn.occurredAt) } ?: continue
            payer.markCardPayment(credit.txn.accountKey)
        }
        for (f in payers) {
            if (f.linked) continue
            if (f.read?.kind == SmsKind.CARD_PAYMENT_OUT) f.markCardPayment(f.read.otherAccount)
            else if (CardBillPayee.matches(f.party) || CardBillPayee.matches(f.txn.counterparty)) f.markCardPayment(null)
        }
    }

    private fun paidCard(debit: Flow, credit: Flow): Boolean {
        val gap = credit.txn.occurredAt - debit.txn.occurredAt
        if (gap !in -DAY..CARD_WINDOW) return false
        if (debit.refs.any { it in credit.refs }) return true
        if (debit.read?.kind == SmsKind.CARD_PAYMENT_OUT) return debit.read.otherAccount == credit.txn.accountKey
        if (CardBillPayee.matches(debit.party) || CardBillPayee.matches(debit.txn.counterparty)) return true
        // Unknown payment app: an odd amount matching to the paisa is proof enough, a round one isn't.
        return abs(gap) <= DAY && debit.txn.amountMinor % 100_00L != 0L
    }

    private fun Flow.markCardPayment(cardKey: String?) {
        linked = true
        if (!editable) return
        result = result.copy(
            cardPaymentKey = cardKey ?: result.cardPaymentKey,
            excludedFromExpense = true,
            categoryId = DefaultCategories.CARD_PAYMENT_ID,
        )
    }

    // ── Self-transfers ─────────────────────────────────────────────────────────────────────

    private fun learnIdentity(flows: List<Flow>, confirmations: List<String>, known: OwnIdentity): OwnIdentity {
        // Banks alert only the account holder, so any account that was debited is the user's.
        val accounts = known.accounts + flows.filter { it.debit && !it.onCard && it.txn.accountKey != "Unknown" }.map { it.txn.accountKey }
        val names = HashSet<String>()
        val handles = HashSet<String>()
        fun learn(party: String) {
            if (party.isBlank()) return
            if (party.any { it.isDigit() || it == '@' }) handles += handle(party)
            else PersonName.normalize(party).takeIf { n -> n.split(' ').count { it.length > 2 } >= 2 }?.let(names::add)
        }

        val creditsByRef = HashMap<String, MutableList<Flow>>()
        for (f in flows) if (!f.debit && !f.onCard) f.refs.forEach { creditsByRef.getOrPut(it) { ArrayList() } += f }
        for (d in flows) {
            if (!d.debit || d.onCard || d.linked) continue
            if (d.read?.otherAccount != null && accounts.any { sameTail(it, d.read.otherAccount) }) learn(d.party)
            for (ref in d.refs) for (c in creditsByRef[ref].orEmpty()) {
                if (isPossiblePair(d, c)) { learn(d.party); learn(c.party) }
            }
        }
        for (body in confirmations) {
            val m = ownAccountConfirmation.find(body) ?: continue
            if (accounts.any { sameTail(it, "••••" + m.groupValues[1].takeLast(4)) }) learn(m.groupValues[2])
        }
        for (body in confirmations) {
            val payee = sentConfirmation.find(body)?.groupValues?.get(1) ?: continue
            if (BankReference.all(body).any { it in creditsByRef }) learn(payee)
        }
        return OwnIdentity(accounts, names, handles)
    }

    private fun linkSelfTransfers(flows: List<Flow>, own: OwnIdentity, confirmations: List<String>) {
        class Pair(val debit: Flow, val credit: Flow, val score: Int, val gap: Long)

        val open = flows.filter { !it.linked && !it.onCard && !it.isRefund }
        val creditsByAmount = open.filter { !it.debit }.groupBy { it.txn.amountMinor }
        val pairs = ArrayList<Pair>()
        for (d in open) {
            if (!d.debit) continue
            for (c in creditsByAmount[d.txn.amountMinor].orEmpty()) {
                if (!isPossiblePair(d, c)) continue
                val gap = abs(d.txn.occurredAt - c.txn.occurredAt)
                val score = evidence(d, c, gap, own)
                if (score > 0) pairs += Pair(d, c, score, gap)
            }
        }
        for (p in pairs.sortedWith(compareByDescending<Pair> { it.score }.thenBy { it.gap })) {
            if (p.debit.linked || p.credit.linked) continue
            p.debit.markSelfTransfer()
            p.credit.markSelfTransfer()
        }
        // The other bank may not send alerts, so one leg naming the user is enough on its own.
        for (f in open) if (!f.linked && namesUser(f, own)) f.markSelfTransfer()
        // Some banks only confirm "your NEFT was credited" and never alert the debit. A credit
        // carrying the reference of a transfer the user sent is their own money arriving.
        val sent = confirmations.filter { sentConfirmation.containsMatchIn(it) }.flatMapTo(HashSet()) { BankReference.all(it) }
        for (f in open) if (!f.linked && !f.debit && f.refs.any { it in sent }) f.markSelfTransfer()
    }

    private fun isPossiblePair(d: Flow, c: Flow): Boolean =
        d.txn.amountMinor == c.txn.amountMinor && d.txn.currency == c.txn.currency &&
            d.txn.accountKey != "Unknown" && c.txn.accountKey != "Unknown" &&
            differentAccounts(d, c) &&
            abs(d.txn.occurredAt - c.txn.occurredAt) <= REFERENCE_WINDOW

    /** Two accounts can share an ending ("••••234", "••••1234"); a common bank reference tells them apart. */
    private fun differentAccounts(d: Flow, c: Flow): Boolean =
        !sameTail(d.txn.accountKey, c.txn.accountKey) ||
            (d.txn.accountKey != c.txn.accountKey && d.refs.any { it in c.refs })

    private fun evidence(d: Flow, c: Flow, gap: Long, own: OwnIdentity): Int {
        if (d.refs.any { it in c.refs }) return 4
        if (gap > EVIDENCE_WINDOW) return 0
        val named = listOf(d.read?.otherAccount to c.txn.accountKey, c.read?.otherAccount to d.txn.accountKey)
        if (named.any { (other, account) -> other != null && sameTail(other, account) }) return 3
        if (named.any { (other, account) -> other != null && !sameTail(other, account) }) return 0
        if (namesUser(d, own) || namesUser(c, own)) return 2
        if (PersonName.mayBeOwn(d.party, own.names) || PersonName.mayBeOwn(c.party, own.names)) return 1
        val anonymous = d.party.isBlank() && c.party.isBlank()
        return if (anonymous && gap <= SelfTransferDetector.WINDOW_MS && d.txn.amountMinor >= MIN_TIMING_ONLY_MINOR) 1 else 0
    }

    private fun namesUser(f: Flow, own: OwnIdentity): Boolean {
        val other = f.read?.otherAccount
        if (other != null && own.accounts.any { sameTail(it, other) && !sameTail(it, f.txn.accountKey) }) return true
        return handle(f.party) in own.handles || PersonName.isOwn(f.party, own.names)
    }

    private fun Flow.markSelfTransfer() {
        linked = true
        if (editable) result = result.copy(excludedFromExpense = true, categoryId = DefaultCategories.TRANSFERS_ID)
    }

    private fun handle(party: String) = party.lowercase().filterNot(Char::isWhitespace)

    /** Banks mask to three or four digits, so "••••234" and "••••1234" are the same account. */
    fun sameTail(a: String, b: String): Boolean {
        val x = a.filter(Char::isDigit)
        val y = b.filter(Char::isDigit)
        if (x.length < 3 || y.length < 3) return a == b
        return x.endsWith(y) || y.endsWith(x)
    }

    private val refundCue = Regex("(?i)\\b(?:refund(?:ed)?|reversed|reversal|cashback|chargeback)\\b")
    private val sentConfirmation =
        Regex("(?is)\\bNEFT\\s+money\\s+transfer\\s+Txn\\s+No\\b.{0,120}?\\bcredited\\s+to\\s+([A-Za-z .]+?)\\s+on\\b")
    private val ownAccountConfirmation =
        Regex("(?i)\\bcredited\\s+to\\s+(?:the\\s+)?[^\\n]{0,16}?A/c\\s+[xX*]*(\\d{3,})\\s+of\\s+([A-Za-z .]+?)\\s+on\\b")
}

/** Payees that exist to pay credit-card bills. */
object CardBillPayee {
    private val pattern = Regex(
        "(?i)^(?:cred|cred\\s*club|credclub|cred\\.club@.*|dreamplug.*|indmoney\\s*credit.*|indmoney\\d+|finzoom.*|savesage.*|" +
            "american\\s*expres.*|amex.*|aebc\\d+@.*|.*\\bcredit\\s*card\\s*(?:bill|payment|repay).*|cheq(?:\\s+digital.*)?)$",
    )

    fun matches(party: String): Boolean = pattern.matches(party.trim())
}

/** Compares payee names as banks print them: upper-cased, titled, truncated, initials swapped. */
internal object PersonName {
    private val titles = setOf("MR", "MRS", "MS", "DR", "SHRI", "SMT")

    fun normalize(raw: String): String = tokens(raw).joinToString(" ")

    private fun tokens(raw: String): List<String> =
        raw.uppercase().split(Regex("[^A-Z]+")).filter { it.isNotBlank() && it !in titles }

    /** Same full name; the last word may be cut short. */
    fun isOwn(party: String, names: Set<String>): Boolean {
        if (party.any { it.isDigit() || it == '@' }) return false
        val p = tokens(party)
        if (p.size < 2) return false
        return names.any { own ->
            val o = own.split(' ')
            o.size == p.size && p.dropLast(1) == o.dropLast(1) && p.last().length >= 3 && o.last().startsWith(p.last())
        }
    }

    /** Could be the user's name (initials, heavy truncation): only trusted next to a matching leg. */
    fun mayBeOwn(party: String, names: Set<String>): Boolean {
        if (party.any { it.isDigit() || it == '@' }) return false
        val p = tokens(party)
        if (p.isEmpty() || p.all { it.length < 3 }) return false
        return names.any { own ->
            val rest = own.split(' ').toMutableList()
            p.all { t -> rest.firstOrNull { it.startsWith(t) }?.also(rest::remove) != null }
        }
    }
}
