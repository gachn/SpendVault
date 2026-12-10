package online.velozen.spendvault.sms.deliver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.sms.deliver.IncomingSmsIntents.runAsync

/**
 * `SMS_DELIVER` — delivered only to the default SMS app (Full mode, SPEC MSG-2 / §8.3).
 * Writes the SMS to the Telephony provider, then runs [IncomingMessagePipeline]
 * (messages → OTP hook → classifier hook → finance).
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val sms = IncomingSmsIntents.parse(intent) ?: return
        val container = (context.applicationContext as SpendVaultApp).container
        runAsync("SmsDeliverReceiver") {
            container.incomingMessagePipeline.onIncoming(sms, writeToProvider = true)
        }
    }
}
