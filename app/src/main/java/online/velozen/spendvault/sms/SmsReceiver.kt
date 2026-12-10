package online.velozen.spendvault.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.sms.deliver.IncomingSmsIntents
import online.velozen.spendvault.sms.deliver.IncomingSmsIntents.runAsync
import online.velozen.spendvault.work.SmsSyncWorker

/**
 * `SMS_RECEIVED` — companion mode (SPEC §3 / §8.3): every app with RECEIVE_SMS gets this.
 *
 * When SpendVault is the default SMS app, [online.velozen.spendvault.sms.deliver.SmsDeliverReceiver]
 * handles the same SMS via SMS_DELIVER, so this receiver steps aside to avoid double processing.
 * Otherwise it runs the incoming pipeline without the provider write (the real default app
 * writes it): messages → hooks → SmsProcessor via [SmsSyncWorker] (the 1.x behaviour).
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val sms = IncomingSmsIntents.parse(intent) ?: return
        val container = (context.applicationContext as? SpendVaultApp)?.container
        if (container == null) {
            SmsSyncWorker.enqueueSingle(context, sms.address, sms.body, sms.sentAt.takeIf { it > 0 } ?: sms.receivedAt)
            return
        }
        if (container.smsRoleManager.isRoleHeld()) return
        runAsync("SmsReceiver") {
            container.incomingMessagePipeline.onIncoming(sms, writeToProvider = false)
        }
    }
}
