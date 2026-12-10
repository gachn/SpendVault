package online.velozen.spendvault.sms.sync

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony

/**
 * Watches `content://sms` and schedules an incremental [TelephonySyncWorker] run on any change
 * (SPEC MSG-3). Debouncing is done by the worker's unique REPLACE + initial delay, so a burst of
 * notifications (multipart SMS, bulk deletes) costs one sync.
 *
 * Lives as long as the process: registered from SpendVaultApp.onCreate when READ_SMS is held.
 * Messages that arrive while the process is dead are picked up by the next incremental run
 * (app start enqueues one).
 */
class SmsContentObserver(
    private val context: Context,
) : ContentObserver(Handler(Looper.getMainLooper())) {

    @Volatile
    private var registered = false

    /** Registers once; no-op without READ_SMS (call again after the permission is granted). */
    fun register() {
        if (registered || !TelephonySyncWorker.hasReadSms(context)) return
        context.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, this)
        registered = true
    }

    fun unregister() {
        if (!registered) return
        context.contentResolver.unregisterContentObserver(this)
        registered = false
    }

    override fun onChange(selfChange: Boolean) = onChange(selfChange, null)

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        TelephonySyncWorker.enqueueIncremental(context)
    }
}
