package online.velozen.spendvault.sms.sync

import android.content.Context

/** Small persistent state of the Telephony → `messages` mirror. */
class MessagingSyncStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("messaging_sync", Context.MODE_PRIVATE)

    /** True once [TelephonySyncWorker] completed a full import. */
    fun isInitialSyncDone(): Boolean = prefs.getBoolean(KEY_INITIAL_DONE, false)

    fun setInitialSyncDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_INITIAL_DONE, done).apply()
    }

    private companion object {
        const val KEY_INITIAL_DONE = "initial_sync_done"
    }
}
