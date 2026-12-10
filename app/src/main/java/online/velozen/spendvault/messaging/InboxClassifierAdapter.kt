package online.velozen.spendvault.messaging

import online.velozen.spendvault.inbox.InboxClassifier
import online.velozen.spendvault.inbox.SenderRule

/**
 * [InboxClassifierHook] backed by [InboxClassifier] (SPEC §5.2 INB-2). Pure apart from the
 * injected lookups, so it is unit-tested directly.
 *
 * @param rules current user sender rules (INB-4); the classifier is rebuilt only when they change.
 * @param isContact whether an address is a saved phonebook contact (false without READ_CONTACTS).
 */
class InboxClassifierAdapter(
    private val rules: () -> List<SenderRule>,
    private val isContact: suspend (address: String) -> Boolean,
) : InboxClassifierHook {

    @Volatile private var cached: Pair<List<SenderRule>, InboxClassifier>? = null

    private fun classifier(): InboxClassifier {
        val current = rules()
        cached?.let { (r, c) -> if (r == current) return c }
        return InboxClassifier(current).also { cached = current to it }
    }

    override suspend fun classify(message: IncomingMessage, otpDetected: Boolean): String =
        classify(message.address, message.body, otpDetected)

    /** Stored [MessageCategory] for one message. */
    suspend fun classify(address: String, body: String, otpDetected: Boolean = false): String {
        val contact = runCatching { isContact(address) }.getOrDefault(false)
        val result = classifier().classify(address, body, isContact = contact, otpDetected = otpDetected)
        return InboxCategories.toStored(result.category)
    }
}
