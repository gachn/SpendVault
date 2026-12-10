package online.velozen.spendvault.otp

import android.content.ContentUris
import android.content.Context
import android.provider.Telephony
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.data.db.OtpDao
import online.velozen.spendvault.sms.role.SmsMode
import online.velozen.spendvault.util.AppLog
import java.util.concurrent.TimeUnit

/** Deletes OTP SMS from the system SMS store. Only possible while SpendVault is the default SMS app. */
interface OtpSmsDeleter {
    /** True when deleting is allowed (Full mode). In companion mode a mirror delete would be re-imported. */
    fun canDelete(): Boolean

    suspend fun deleteFromProvider(providerIds: List<Long>)
}

/**
 * Vault retention (SPEC OTP-7): purges OTPs the user deleted, and OTPs older than the chosen
 * retention; optionally deletes the OTP SMS itself with them. Expiry needs no job — a code is
 * shown as expired from its `expiresAt`, and its notification times out on its own.
 */
class OtpCleanup(
    private val dao: OtpDao,
    private val smsDeleter: OtpSmsDeleter,
    private val clock: () -> Long = System::currentTimeMillis,
    private val inTransaction: suspend (suspend () -> Unit) -> Unit = { it() },
) {

    data class Report(val otpsPurged: Int, val messagesDeleted: Int)

    suspend fun run(settings: OtpSettings): Report {
        val now = clock()
        val cutoff = settings.retention.millis?.let { now - it } ?: Long.MIN_VALUE
        val rows = dao.listPurgeable(cutoff)
        if (rows.isEmpty()) return Report(0, 0)

        val otpIds = rows.map { it.id }
        // Only retention-aged SMS OTPs take their message along; a user's "Delete" in the vault
        // removes the vault entry, not the conversation history.
        val messageIds = if (settings.deleteOtpSms && settings.retention.millis != null && smsDeleter.canDelete()) {
            rows.filter { it.receivedAt < cutoff }.mapNotNull { it.messageId }.distinct()
        } else {
            emptyList()
        }
        if (messageIds.isNotEmpty()) {
            val providerIds = dao.providerIdsOf(messageIds)
            if (providerIds.isNotEmpty()) smsDeleter.deleteFromProvider(providerIds)
        }

        var deletedMessages = 0
        inTransaction {
            if (messageIds.isNotEmpty()) {
                val threads = dao.threadIdsOf(messageIds)
                deletedMessages = dao.deleteMessages(messageIds)
                if (threads.isNotEmpty()) dao.refreshConversations(threads)
            }
            dao.clearMessageLinks(otpIds)
            dao.deleteByIds(otpIds)
        }
        return Report(otpsPurged = otpIds.size, messagesDeleted = deletedMessages)
    }
}

/** Telephony-provider implementation of [OtpSmsDeleter]. */
class TelephonyOtpSmsDeleter(
    context: Context,
    private val mode: () -> SmsMode,
) : OtpSmsDeleter {
    private val resolver = context.applicationContext.contentResolver

    override fun canDelete(): Boolean = mode() == SmsMode.FULL

    override suspend fun deleteFromProvider(providerIds: List<Long>) = withContext(Dispatchers.IO) {
        providerIds.forEach { id ->
            runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id), null, null) }
                .onFailure { AppLog.w("OtpCleanup: provider delete failed for $id: ${it.message}") }
        }
    }
}

/** Hourly [OtpCleanup] run. */
class OtpCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as SpendVaultApp).container
        val db = container.database
        val cleanup = OtpCleanup(
            dao = db.otpDao(),
            smsDeleter = container.otpSmsDeleter,
            inTransaction = { block -> db.withTransaction { block() } },
        )
        return runCatching { cleanup.run(container.otpSettingsStore.current()) }
            .onSuccess { if (it.otpsPurged > 0) AppLog.i("OtpCleanup: purged ${it.otpsPurged}, sms ${it.messagesDeleted}") }
            .fold(onSuccess = { Result.success() }, onFailure = {
                AppLog.e("OtpCleanup failed", throwable = it)
                Result.retry()
            })
    }

    companion object {
        private const val PERIODIC = "otp_cleanup"
        private const val NOW = "otp_cleanup_now"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<OtpCleanupWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** One-off run, e.g. after the retention setting changed. */
        fun runNow(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<OtpCleanupWorker>().build())
        }
    }
}
