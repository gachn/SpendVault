package online.velozen.spendvault.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.config.RemoteConfigManager
import online.velozen.spendvault.sync.FirestoreSubmissionSink
import online.velozen.spendvault.sync.HttpPackSource
import online.velozen.spendvault.sync.PatternSyncPrefs
import online.velozen.spendvault.sync.PatternSyncService
import online.velozen.spendvault.util.AppLog
import java.util.concurrent.TimeUnit

/** Runs [PatternSyncService]: daily, and once on demand when the inbox gains a new bank sender. */
class PatternSyncWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val container = (applicationContext as SpendVaultApp).container
            val prefs = PatternSyncPrefs(applicationContext)
            val service = PatternSyncService(
                patterns = container.patternRepository,
                inboxSenders = { container.rawSmsDao.distinctSenders() },
                source = HttpPackSource(RemoteConfigManager.getInstance().getPatternPackBaseUrl()),
                sink = FirestoreSubmissionSink(),
                prefs = prefs,
                sharingAllowed = { container.settingsStore.sharePatternsEnabled() },
                onPatternsAdded = { ids -> PatternApplyWorker.enqueue(applicationContext, ids) },
            )
            val result = service.syncPatterns()
            if (result.isSuccess) {
                prefs.lastSyncAt = System.currentTimeMillis()
                AppLog.d(
                    "fetched ${result.patternsDownloaded} packs, ${result.patternsMerged} patterns " +
                        "(${result.patternsSkipped} rejected), uploaded ${result.patternsUploaded}",
                    TAG,
                )
                Result.success()
            } else {
                AppLog.e("Pattern sync failed: ${result.error}", TAG)
                if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
            }
        } catch (e: Exception) {
            AppLog.e("Pattern sync worker crashed", TAG, e)
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        const val WORK_NAME = "pattern_sync_worker"
        private const val ONE_SHOT_NAME = "pattern_sync_now"
        private const val TAG = "PatternSyncWorker"
        private const val MAX_RETRIES = 3

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        fun enqueueNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_SHOT_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PatternSyncWorker>().setConstraints(constraints).build(),
            )
        }

        fun enqueuePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PatternSyncWorker>(24, TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        }
    }
}
