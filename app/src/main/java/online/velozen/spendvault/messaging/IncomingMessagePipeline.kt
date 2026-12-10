package online.velozen.spendvault.messaging

import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.util.AppLog

/** A received SMS, reassembled from its PDUs. */
data class IncomingSms(
    val address: String,
    val body: String,
    /** SMSC timestamp from the PDU (provider `date_sent`); 0 when unknown. */
    val sentAt: Long,
    /** Local receive time, epoch millis. */
    val receivedAt: Long,
    val subId: Int,
)

/** Where a just-written provider row landed. */
data class ProviderRef(val providerId: Long, val threadId: Long)

/** Telephony provider access the pipeline needs. Android implementation: [TelephonyProviderWriter]. */
interface SmsProviderWriter {
    /** Writes an incoming SMS to the inbox (Full mode only). Null when the write failed. */
    suspend fun writeInbox(sms: IncomingSms): ProviderRef?

    /** Best-effort lookup of the provider thread for [address] without writing a message. */
    suspend fun threadIdFor(address: String): Long?
}

/**
 * The incoming-SMS pipeline of SPEC §8.3:
 *
 * ```
 * SMS_DELIVER  ─▶ provider write ─▶ messages ─▶ OTP hook ─▶ classifier hook ─▶ finance
 * SMS_RECEIVED ─▶ (no provider write: companion mode) ─▶ same steps
 * ```
 * The finance step is the existing SmsProcessor, run through SmsSyncWorker (it may call the
 * network and must not run inside a receiver); SmsSyncWorker then links the message to its
 * raw_sms / transaction rows. Notifications for non-finance messages arrive in P0-b
 * (NotificationBuilder).
 */
class IncomingMessagePipeline(
    private val repository: MessageRepository,
    private val providerWriter: SmsProviderWriter,
    private val otpHook: () -> OtpMessageHook,
    private val classifierHook: () -> InboxClassifierHook,
    /** Hands the SMS to the 1.x finance pipeline (SmsProcessor via SmsSyncWorker). */
    private val enqueueFinance: (address: String, body: String, timestamp: Long) -> Unit,
    /**
     * Posts the message notification (P0-b, MessageNotifier). Called in Full mode only — in
     * Companion mode the system SMS app notifies. [otpHandled] = the OTP hook stored an OTP.
     */
    private val notify: suspend (message: MessageEntity, otpHandled: Boolean) -> Unit = { _, _ -> },
) {

    /**
     * Runs every step for one SMS. Returns the stored message, or null when it was a duplicate
     * (then hooks are skipped; the finance step still runs because SmsProcessor dedupes itself
     * and the 1.x receiver path relied on it).
     */
    suspend fun onIncoming(sms: IncomingSms, writeToProvider: Boolean): MessageEntity? {
        val ref = if (writeToProvider) {
            runCatching { providerWriter.writeInbox(sms) }
                .onFailure { AppLog.e("Pipeline: provider write failed", throwable = it) }
                .getOrNull()
        } else {
            null
        }
        val threadId = ref?.threadId ?: runCatching { providerWriter.threadIdFor(sms.address) }.getOrNull()

        val stored = runCatching {
            repository.insertIncoming(
                address = sms.address,
                body = sms.body,
                receivedAt = sms.receivedAt,
                dateSent = sms.sentAt,
                threadId = threadId,
                providerId = ref?.providerId,
                subId = sms.subId,
            )
        }.onFailure { AppLog.e("Pipeline: message insert failed", throwable = it) }.getOrNull()

        if (stored != null) {
            val otpHandled = runHooks(stored)
            if (writeToProvider) {
                runCatching { notify(stored, otpHandled) }
                    .onFailure { AppLog.e("Pipeline: notification failed", throwable = it) }
            }
        }

        // Finance step keeps the 1.x timestamp semantics (PDU time) so raw_sms stays comparable.
        enqueueFinance(sms.address, sms.body, sms.sentAt.takeIf { it > 0 } ?: sms.receivedAt)
        return stored
    }

    /** Runs the OTP and classifier hooks; returns true when the OTP hook stored an OTP. */
    private suspend fun runHooks(stored: MessageEntity): Boolean {
        val incoming = IncomingMessage(
            messageId = stored.id,
            threadId = stored.threadId,
            address = stored.address,
            body = stored.body,
            receivedAt = stored.timestamp,
            subId = stored.subId,
        )
        val otpId = runCatching { otpHook().onIncomingMessage(incoming) }
            .onFailure { AppLog.e("Pipeline: OTP hook failed", throwable = it) }
            .getOrNull()
        if (otpId != null) repository.updateOtpId(stored.id, otpId)

        val category = runCatching { classifierHook().classify(incoming, otpDetected = otpId != null) }
            .onFailure { AppLog.e("Pipeline: classifier hook failed", throwable = it) }
            .getOrNull()
        if (category != null) repository.applyCategory(stored, category)
        return otpId != null
    }
}
