package online.velozen.spendvault.sms.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.SystemClock
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.messaging.SyncSnapshot
import online.velozen.spendvault.util.AppLog
import java.util.concurrent.TimeUnit

/**
 * Mirrors `content://sms` into `messages` (SPEC MSG-3).
 *
 *  - [MODE_FULL]: initial import of every SMS, threaded by provider `thread_id`, oldest first,
 *    in batches of [BATCH_SIZE] with progress ([KEY_DONE] / [KEY_TOTAL]). Also attaches provider
 *    ids to 1.x backfilled rows (dedupeKey match) instead of duplicating them.
 *  - [MODE_INCREMENTAL]: only rows with `_id` above the highest stored providerId. Enqueued
 *    (debounced) by [SmsContentObserver].
 *
 * Both are idempotent: known provider ids are skipped and inserts ignore conflicts.
 * Not handled yet (P0-b): deletions and read-state changes made by other apps.
 */
class TelephonySyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!hasReadSms(applicationContext)) return Result.success()
        val container = (applicationContext as SpendVaultApp).container
        val repo = container.messageRepository
        val full = inputData.getString(KEY_MODE) == MODE_FULL

        return runCatching {
            val started = SystemClock.elapsedRealtime()
            val minId = if (full) 0L else (repo.maxProviderId() ?: 0L)
            val snapshot = repo.syncSnapshot()
            val known = snapshot.knownProviderIds.toHashSet()
            val orphans = snapshot.orphanKeys.toMutableMap()
            var done = 0
            var inserted = 0

            query(minId)?.use { cursor ->
                val total = cursor.count
                setProgress(workDataOf(KEY_PHASE to PHASE_COPY, KEY_DONE to 0, KEY_TOTAL to total))
                val reader = RowReader(cursor)
                val batch = ArrayList<ProviderSms>(BATCH_SIZE)
                suspend fun flush() {
                    if (batch.isEmpty()) return
                    val plan = TelephonySyncPlanner.plan(batch, SyncSnapshot(known, orphans))
                    inserted += repo.applySyncPlan(plan)
                    plan.inserts.mapNotNullTo(known) { it.providerId }
                    plan.attachments.forEach { a ->
                        known += a.providerId
                        orphans.values.remove(a.messageId)
                    }
                    done += batch.size
                    batch.clear()
                    setProgress(workDataOf(KEY_PHASE to PHASE_COPY, KEY_DONE to done, KEY_TOTAL to total))
                }
                while (cursor.moveToNext()) {
                    batch += reader.read()
                    if (batch.size >= BATCH_SIZE) flush()
                }
                flush()
            }
            val copyMs = SystemClock.elapsedRealtime() - started
            // Copy done: switch the UI from "N of N" to an "organising" step for the tail work.
            setProgress(workDataOf(KEY_PHASE to PHASE_ORGANIZE, KEY_DONE to 0, KEY_TOTAL to 0))
            // Link newly mirrored SMS to the finance pipeline's raw_sms / transactions.
            val linkStart = SystemClock.elapsedRealtime()
            repo.linkFinance()
            val linkMs = SystemClock.elapsedRealtime() - linkStart
            // Smart-inbox categories for imported / 1.x-backfilled rows (SPEC §5.2), best effort.
            val sortStart = SystemClock.elapsedRealtime()
            val toSort = runCatching { repo.unclassifiedCount() }.getOrDefault(0)
            runCatching {
                container.categoryBackfill.run { sorted ->
                    setProgress(workDataOf(KEY_PHASE to PHASE_ORGANIZE, KEY_DONE to sorted, KEY_TOTAL to toSort))
                }
            }.onFailure { AppLog.e("TelephonySyncWorker: category backfill failed", throwable = it) }
            AppLog.i(
                "TelephonySyncWorker: timings copy=${copyMs}ms link=${linkMs}ms " +
                    "sort=${SystemClock.elapsedRealtime() - sortStart}ms (sorted=$toSort)",
            )
            if (full) container.messagingSyncStore.setInitialSyncDone(true)
            AppLog.i("TelephonySyncWorker: mode=${if (full) "full" else "incremental"} scanned=$done inserted=$inserted")
            inserted
        }.fold(
            onSuccess = { Result.success(workDataOf(KEY_DONE to it)) },
            onFailure = {
                AppLog.e("TelephonySyncWorker failed", throwable = it)
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
            },
        )
    }

    private fun query(minProviderId: Long): Cursor? = applicationContext.contentResolver.query(
        Telephony.Sms.CONTENT_URI,
        PROJECTION,
        "${Telephony.Sms._ID} > ? AND ${Telephony.Sms.TYPE} != ?",
        arrayOf(minProviderId.toString(), ProviderSmsType.DRAFT.toString()),
        "${Telephony.Sms._ID} ASC",
    )

    private class RowReader(private val c: Cursor) {
        private val id = c.getColumnIndexOrThrow(Telephony.Sms._ID)
        private val thread = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
        private val address = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        private val body = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
        private val date = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
        private val dateSent = c.getColumnIndex(Telephony.Sms.DATE_SENT)
        private val type = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
        private val read = c.getColumnIndex(Telephony.Sms.READ)
        private val status = c.getColumnIndex(Telephony.Sms.STATUS)
        private val subId = c.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

        fun read() = ProviderSms(
            providerId = c.getLong(id),
            threadId = c.getLong(thread),
            address = c.getString(address).orEmpty(),
            body = c.getString(body).orEmpty(),
            date = c.getLong(date),
            dateSent = if (dateSent >= 0) c.getLong(dateSent) else 0L,
            type = c.getInt(type),
            read = read >= 0 && c.getInt(read) != 0,
            status = if (status >= 0) c.getInt(status) else -1,
            subId = if (subId >= 0 && !c.isNull(subId)) c.getInt(subId) else -1,
        )
    }

    companion object {
        const val KEY_MODE = "mode"
        const val MODE_FULL = "full"
        const val MODE_INCREMENTAL = "incremental"
        const val KEY_DONE = "done"
        /** [PHASE_COPY] while rows are copied (done/total = messages), then [PHASE_ORGANIZE]. */
        const val KEY_PHASE = "phase"
        const val PHASE_COPY = "copy"
        const val PHASE_ORGANIZE = "organize"
        const val KEY_TOTAL = "total"

        /** Unique-work names; observe [FULL_WORK] with WorkManager for the import progress UI. */
        const val FULL_WORK = "telephony_sync_full"
        const val INCREMENTAL_WORK = "telephony_sync_incremental"

        private const val BATCH_SIZE = 500
        private const val MAX_ATTEMPTS = 3
        private const val INCREMENTAL_DEBOUNCE_MS = 1500L

        private val PROJECTION = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.DATE_SENT,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.STATUS,
            Telephony.Sms.SUBSCRIPTION_ID,
        )

        fun hasReadSms(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED

        /** Initial import. KEEP: a running import is never restarted. */
        fun enqueueFull(context: Context) {
            val request = OneTimeWorkRequestBuilder<TelephonySyncWorker>()
                .setInputData(workDataOf(KEY_MODE to MODE_FULL))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(FULL_WORK, ExistingWorkPolicy.KEEP, request)
        }

        /** Incremental sync, debounced: bursts of provider changes collapse into one run. */
        fun enqueueIncremental(context: Context) {
            val request = OneTimeWorkRequestBuilder<TelephonySyncWorker>()
                .setInputData(workDataOf(KEY_MODE to MODE_INCREMENTAL))
                .setInitialDelay(INCREMENTAL_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(INCREMENTAL_WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
