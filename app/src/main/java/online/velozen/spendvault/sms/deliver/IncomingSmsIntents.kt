package online.velozen.spendvault.sms.deliver

import android.content.BroadcastReceiver
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import online.velozen.spendvault.messaging.IncomingSms
import online.velozen.spendvault.util.AppLog

/** Shared helpers for SMS_DELIVER / SMS_RECEIVED receivers. */
internal object IncomingSmsIntents {

    /** Extra carrying the SIM subscription id on SMS broadcasts (SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX). */
    private const val EXTRA_SUBSCRIPTION_INDEX = "android.telephony.extra.SUBSCRIPTION_INDEX"
    private const val EXTRA_SUBSCRIPTION_LEGACY = "subscription"

    /** Reassembles a (possibly multipart) SMS. Null for malformed / empty broadcasts. */
    fun parse(intent: Intent, now: Long = System.currentTimeMillis()): IncomingSms? {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return null
        if (parts.isEmpty()) return null
        val first = parts.first()
        val address = first.displayOriginatingAddress ?: first.originatingAddress.orEmpty()
        val body = parts.joinToString("") { it.messageBody.orEmpty() }
        val subId = intent.getIntExtra(EXTRA_SUBSCRIPTION_INDEX, intent.getIntExtra(EXTRA_SUBSCRIPTION_LEGACY, -1))
        return IncomingSms(
            address = address,
            body = body,
            sentAt = first.timestampMillis.takeIf { it > 0 } ?: 0L,
            receivedAt = now,
            subId = subId,
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs [block] off the main thread while keeping the broadcast alive (goAsync, ~10 s budget). */
    fun BroadcastReceiver.runAsync(tag: String, block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try {
                block()
            } catch (t: Throwable) {
                AppLog.e("$tag failed", throwable = t)
            } finally {
                pending.finish()
            }
        }
    }
}
