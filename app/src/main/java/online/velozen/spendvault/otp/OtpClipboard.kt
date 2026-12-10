package online.velozen.spendvault.otp

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Puts OTP codes on the clipboard marked sensitive (OTP-3: Android 13+ hides sensitive clips in
 * the copy preview and keyboard suggestions) and clears them again after a delay.
 */
class OtpClipboard(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Copies [code]; schedules a clear after [clearAfterSeconds] (0 = keep). */
    fun copy(code: String, clearAfterSeconds: Int) {
        val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(CLIP_LABEL, code)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(clip)
        val token = System.nanoTime()
        prefs.edit().putLong(K_TOKEN, token).apply()
        if (clearAfterSeconds > 0) {
            val request = OneTimeWorkRequestBuilder<OtpClipboardClearWorker>()
                .setInitialDelay(clearAfterSeconds.toLong(), TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_TOKEN to token))
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }

    /**
     * Clears the clipboard if it still holds the copy identified by [token]: skipped when we have
     * copied again since, or when the clip visibly belongs to someone else (when the OS lets a
     * background app see the clip description at all).
     */
    internal fun clearIfStillOurs(token: Long) {
        if (prefs.getLong(K_TOKEN, 0L) != token) return
        val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return
        val description = runCatching { cm.primaryClipDescription }.getOrNull()
        if (description != null && description.label != CLIP_LABEL) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cm.clearPrimaryClip()
        } else {
            cm.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        prefs.edit().remove(K_TOKEN).apply()
    }

    companion object {
        const val CLIP_LABEL = "SpendVault OTP"
        private const val PREFS = "spendvault_otp_clipboard"
        private const val K_TOKEN = "token"
        internal const val KEY_TOKEN = "token"
        private const val WORK_NAME = "otp_clipboard_clear"

        /** [ClipDescription.EXTRA_IS_SENSITIVE] (API 33); the same key is harmless before 33. */
        val EXTRA_IS_SENSITIVE: String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                "android.content.extra.IS_SENSITIVE"
            }
    }
}

/** Delayed clipboard clear scheduled by [OtpClipboard.copy]. */
class OtpClipboardClearWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val token = inputData.getLong(OtpClipboard.KEY_TOKEN, 0L)
        runCatching { OtpClipboard(applicationContext).clearIfStillOurs(token) }
        return Result.success()
    }
}
