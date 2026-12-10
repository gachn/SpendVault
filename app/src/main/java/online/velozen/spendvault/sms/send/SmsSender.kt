package online.velozen.spendvault.sms.send

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.messaging.MessageRepository
import online.velozen.spendvault.sms.deliver.TelephonyProviderWriter
import online.velozen.spendvault.sms.role.DefaultSmsRoleManager
import online.velozen.spendvault.sms.sync.ProviderSmsType
import online.velozen.spendvault.util.AppLog

/**
 * Sends SMS through [SmsManager] (SPEC MSG-6).
 *
 *  - Multipart: bodies longer than one segment are split with [SmsManager.divideMessage] and
 *    sent with `sendMultipartTextMessage`; one sent (and optionally delivered) PendingIntent per
 *    part, each tagged with messageId/part index so [SmsStatusReceiver] can track them.
 *  - Per-SIM: pass [subId] (from SubscriptionManager); null/-1 = system default SMS SIM.
 *  - Status: the message is stored PENDING, then [SmsStatusReceiver] moves it to SENT /
 *    FAILED (and DELIVERED when [requestDeliveryReport]). See [SendStatusTracker].
 *  - Provider: as default SMS app we write the OUTBOX row ourselves; when not default the
 *    platform writes the sent message to the provider automatically.
 */
class SmsSender(
    context: Context,
    private val repository: MessageRepository,
    private val providerWriter: TelephonyProviderWriter,
    private val roleManager: DefaultSmsRoleManager,
) {
    private val appContext = context.applicationContext

    /** Returns the stored outgoing message (status PENDING, or FAILED if handing off threw). */
    suspend fun send(
        address: String,
        body: String,
        subId: Int? = null,
        requestDeliveryReport: Boolean = false,
    ): MessageEntity? = withContext(Dispatchers.IO) {
        require(address.isNotBlank()) { "address is blank" }
        require(body.isNotEmpty()) { "body is empty" }
        val sub = subId?.takeIf { it >= 0 } ?: -1
        val now = System.currentTimeMillis()

        val ref = if (roleManager.isRoleHeld()) providerWriter.writeOutbox(address, body, now, sub) else null
        val threadId = ref?.threadId ?: providerWriter.threadIdFor(address)
        val message = repository.insertOutgoing(
            address = address,
            body = body,
            createdAt = now,
            threadId = threadId,
            providerId = ref?.providerId,
            subId = sub,
        ) ?: return@withContext null

        try {
            val manager = smsManagerFor(sub)
            val parts = manager.divideMessage(body)
            val count = parts.size
            val sentIntents = ArrayList<PendingIntent>(count)
            val deliveredIntents = if (requestDeliveryReport) ArrayList<PendingIntent>(count) else null
            for (i in 0 until count) {
                sentIntents += statusIntent(SmsStatusReceiver.ACTION_SENT, message, i, count)
                deliveredIntents?.add(statusIntent(SmsStatusReceiver.ACTION_DELIVERED, message, i, count))
            }
            if (count > 1) {
                manager.sendMultipartTextMessage(address, null, parts, sentIntents, deliveredIntents)
            } else {
                manager.sendTextMessage(address, null, body, sentIntents.first(), deliveredIntents?.first())
            }
            message
        } catch (t: Throwable) {
            AppLog.e("SmsSender: send failed", throwable = t)
            repository.updateStatus(message.id, MessageStatus.FAILED)
            message.providerId?.let {
                providerWriter.updateOutgoing(it, type = ProviderSmsType.FAILED, status = null)
            }
            message.copy(status = MessageStatus.FAILED)
        }
    }

    /** Segment count for a body — for the compose char/segment counter (MSG-6). */
    fun segmentCount(body: String, subId: Int? = null): Int =
        if (body.isEmpty()) 0 else smsManagerFor(subId ?: -1).divideMessage(body).size

    @Suppress("DEPRECATION")
    private fun smsManagerFor(subId: Int): SmsManager {
        val sub = if (subId >= 0) subId else SubscriptionManager.getDefaultSmsSubscriptionId()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = appContext.getSystemService(SmsManager::class.java)
            if (sub >= 0) base.createForSubscriptionId(sub) else base
        } else {
            if (sub >= 0) SmsManager.getSmsManagerForSubscriptionId(sub) else SmsManager.getDefault()
        }
    }

    private fun statusIntent(action: String, message: MessageEntity, part: Int, count: Int): PendingIntent {
        val intent = Intent(appContext, SmsStatusReceiver::class.java)
            .setAction(action)
            .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, message.id)
            .putExtra(SmsStatusReceiver.EXTRA_PROVIDER_ID, message.providerId ?: -1L)
            .putExtra(SmsStatusReceiver.EXTRA_PART, part)
            .putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, count)
        // Unique per (message, part, action) so PendingIntents never collapse into each other.
        val requestCode = (message.id * 1000 + part * 2 + if (action == SmsStatusReceiver.ACTION_SENT) 0 else 1).toInt()
        // Delivery reports carry the status PDU as a fill-in extra → must stay mutable (explicit
        // intent, so that is safe). Sent results arrive as the result code → immutable is fine.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or when {
            action == SmsStatusReceiver.ACTION_SENT -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
        return PendingIntent.getBroadcast(appContext, requestCode, intent, flags)
    }
}
