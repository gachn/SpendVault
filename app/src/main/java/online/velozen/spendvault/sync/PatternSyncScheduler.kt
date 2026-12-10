package online.velozen.spendvault.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.velozen.spendvault.data.db.RawSmsDao
import online.velozen.spendvault.parser.SenderPattern
import online.velozen.spendvault.work.PatternSyncWorker

/**
 * Keeps pattern sync scheduled: a daily periodic run, plus an immediate run when the inbox holds a
 * bank sender key it did not hold at the last check (a new bank should not wait a day).
 */
object PatternSyncScheduler {

    suspend fun onAppStart(context: Context, rawSmsDao: RawSmsDao) = withContext(Dispatchers.IO) {
        PatternSyncWorker.enqueuePeriodic(context)
        val prefs = PatternSyncPrefs(context)
        val keys = rawSmsDao.distinctSenders().mapNotNull { SenderPattern.forSender(it)?.key }.toSortedSet()
        val fingerprint = keys.joinToString(",").hashCode().toString()
        if (fingerprint != prefs.senderKeysFingerprint || prefs.lastSyncAt == 0L) {
            prefs.senderKeysFingerprint = fingerprint
            PatternSyncWorker.enqueueNow(context)
        }
    }
}
