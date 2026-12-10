package online.velozen.spendvault.sms.deliver

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.velozen.spendvault.messaging.IncomingSms
import online.velozen.spendvault.messaging.ProviderRef
import online.velozen.spendvault.messaging.SmsProviderWriter
import online.velozen.spendvault.sms.sync.ProviderSmsType

/**
 * Telephony provider writes. Only the default SMS app may write `content://sms`; as default
 * app we *must* persist every SMS_DELIVER message there, otherwise it is lost for every other
 * app (and for us after a reinstall).
 */
class TelephonyProviderWriter(context: Context) : SmsProviderWriter {

    private val resolver = context.applicationContext.contentResolver
    private val appContext = context.applicationContext

    override suspend fun writeInbox(sms: IncomingSms): ProviderRef? = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sms.address)
            put(Telephony.Sms.BODY, sms.body)
            put(Telephony.Sms.DATE, sms.receivedAt)
            put(Telephony.Sms.DATE_SENT, sms.sentAt)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, ProviderSmsType.INBOX)
            if (sms.subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, sms.subId)
        }
        val uri = resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) ?: return@withContext null
        refFor(uri)
    }

    /**
     * Writes an outgoing message (type OUTBOX) before handing it to SmsManager; [markSent]/
     * [markFailed] move it on. Returns null when not permitted (not default app).
     */
    suspend fun writeOutbox(address: String, body: String, createdAt: Long, subId: Int): ProviderRef? =
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, createdAt)
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.TYPE, ProviderSmsType.OUTBOX)
                if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
            }
            val uri = runCatching { resolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values) }.getOrNull()
                ?: return@withContext null
            refFor(uri)
        }

    /** Moves an outbox row to SENT / FAILED and records the delivery status. Best effort. */
    suspend fun updateOutgoing(providerId: Long, type: Int?, status: Int?) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            type?.let { put(Telephony.Sms.TYPE, it) }
            status?.let { put(Telephony.Sms.STATUS, it) }
        }
        if (values.size() == 0) return@withContext
        runCatching {
            resolver.update(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, providerId), values, null, null)
        }
    }

    /** Marks every message of a provider thread read + seen (default app only). Best effort. */
    suspend fun markThreadRead(threadId: Long) = withContext(Dispatchers.IO) {
        if (threadId <= 0) return@withContext
        val values = ContentValues().apply {
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        runCatching {
            resolver.update(
                Telephony.Sms.CONTENT_URI, values,
                "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0", arrayOf(threadId.toString()),
            )
        }
    }

    /** Deletes the given provider rows (default app only). Best effort. */
    suspend fun deleteMessages(providerIds: List<Long>) = withContext(Dispatchers.IO) {
        providerIds.forEach { id ->
            runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id), null, null) }
        }
    }

    override suspend fun threadIdFor(address: String): Long? = withContext(Dispatchers.IO) {
        if (address.isBlank()) return@withContext null
        runCatching { Telephony.Threads.getOrCreateThreadId(appContext, address) }.getOrNull()
    }

    private fun refFor(uri: Uri): ProviderRef? {
        val id = runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it > 0 } ?: return null
        val thread = resolver.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } ?: return null
        return ProviderRef(providerId = id, threadId = thread)
    }
}
