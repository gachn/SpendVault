package online.velozen.spendvault.sms.send

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.sms.deliver.IncomingSmsIntents.runAsync
import online.velozen.spendvault.sms.sync.ProviderSmsType

/**
 * Receives the sent / delivered PendingIntents created by [SmsSender] and updates the message
 * status (and the provider row when we own it). Not exported.
 */
class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val kind = when (intent.action) {
            ACTION_SENT -> SendStatusTracker.Kind.SENT
            ACTION_DELIVERED -> SendStatusTracker.Kind.DELIVERED
            else -> return
        }
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L).takeIf { it > 0 } ?: return
        val providerId = intent.getLongExtra(EXTRA_PROVIDER_ID, -1L)
        val success = when (kind) {
            SendStatusTracker.Kind.SENT -> resultCode == Activity.RESULT_OK
            SendStatusTracker.Kind.DELIVERED -> deliverySucceeded(intent)
        }
        val event = SendStatusTracker.Event(
            kind = kind,
            success = success,
            part = intent.getIntExtra(EXTRA_PART, 0),
            partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1),
        )
        val container = (context.applicationContext as SpendVaultApp).container
        runAsync("SmsStatusReceiver") {
            val repo = container.messageRepository
            val current = repo.getById(messageId) ?: return@runAsync
            val next = SendStatusTracker.next(current.status, event) ?: return@runAsync
            repo.updateStatus(messageId, next)
            if (providerId > 0) {
                when (next) {
                    MessageStatus.SENT -> container.telephonyProviderWriter.updateOutgoing(providerId, ProviderSmsType.SENT, null)
                    MessageStatus.DELIVERED -> container.telephonyProviderWriter.updateOutgoing(
                        providerId, ProviderSmsType.SENT, ProviderSmsType.STATUS_COMPLETE,
                    )
                    MessageStatus.FAILED -> container.telephonyProviderWriter.updateOutgoing(providerId, ProviderSmsType.FAILED, null)
                }
            }
        }
    }

    /** Delivery report: status PDU in the "pdu" extra; TP-Status < 0x20 means delivered. */
    private fun deliverySucceeded(intent: Intent): Boolean {
        val pdu = intent.getByteArrayExtra("pdu") ?: return true
        val format = intent.getStringExtra("format")
        @Suppress("DEPRECATION")
        val msg = runCatching {
            if (format != null) SmsMessage.createFromPdu(pdu, format) else SmsMessage.createFromPdu(pdu)
        }.getOrNull() ?: return true
        return msg.status < STATUS_FAILED_THRESHOLD
    }

    companion object {
        const val ACTION_SENT = "online.velozen.spendvault.SMS_SENT"
        const val ACTION_DELIVERED = "online.velozen.spendvault.SMS_DELIVERED"
        const val EXTRA_MESSAGE_ID = "messageId"
        const val EXTRA_PROVIDER_ID = "providerId"
        const val EXTRA_PART = "part"
        const val EXTRA_PART_COUNT = "partCount"
        private const val STATUS_FAILED_THRESHOLD = 0x20
    }
}
