package online.velozen.spendvault.sync

import android.content.Context
import java.util.UUID

/**
 * Local state for pattern sync. [installId] is a random id used only to count distinct installs
 * voting for a template; it is not derived from the device and [resetInstallId] replaces it.
 */
class PatternSyncPrefs(context: Context) : PatternSyncService.Prefs {
    private val prefs = context.getSharedPreferences("pattern_sync", Context.MODE_PRIVATE)

    override fun installId(): String = prefs.getString(KEY_INSTALL_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_INSTALL_ID, it).apply() }

    /** New install id; templates already submitted are offered again under the new one. */
    fun resetInstallId() {
        prefs.edit().remove(KEY_INSTALL_ID).remove(KEY_UPLOADED).apply()
    }

    override fun uploadedIds(): Set<String> = prefs.getStringSet(KEY_UPLOADED, emptySet()).orEmpty().toSet()

    override fun markUploaded(ids: Collection<String>) {
        if (ids.isEmpty()) return
        prefs.edit().putStringSet(KEY_UPLOADED, uploadedIds() + ids).apply()
    }

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC, value).apply()

    /** Hash of the inbox's sender keys at the last scheduling check. */
    var senderKeysFingerprint: String?
        get() = prefs.getString(KEY_SENDER_KEYS, null)
        set(value) = prefs.edit().putString(KEY_SENDER_KEYS, value).apply()

    private companion object {
        const val KEY_INSTALL_ID = "install_id"
        const val KEY_UPLOADED = "uploaded_ids"
        const val KEY_LAST_SYNC = "last_sync_at"
        const val KEY_SENDER_KEYS = "sender_keys_fingerprint"
    }
}
