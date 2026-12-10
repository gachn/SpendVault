package online.velozen.spendvault.otp

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/** How long an OTP stays in the vault after it arrived (SPEC OTP-7: 1 h – 7 d, or never). */
enum class OtpRetention(val millis: Long?, val label: String) {
    ONE_HOUR(TimeUnit.HOURS.toMillis(1), "1h"),
    ONE_DAY(TimeUnit.DAYS.toMillis(1), "24h"),
    SEVEN_DAYS(TimeUnit.DAYS.toMillis(7), "7d"),
    NEVER(null, "Never"),
}

/**
 * User-facing OTP options (OtpSettings artboard). Pure value so hooks, the cleanup and the
 * listener can be unit-tested without Android.
 */
data class OtpSettings(
    /** Run [OtpDetector] on incoming SMS. */
    val detectSms: Boolean = true,
    /** Read OTPs from other apps' notifications (OTP-5). Also needs system notification access. */
    val readAppNotifications: Boolean = false,
    /** Packages the listener may inspect. Empty = none: the user picks each app (OTP-5). */
    val allowedPackages: Set<String> = emptySet(),
    /** Copy new codes to the clipboard on arrival (OTP-4, off by default). */
    val autoCopy: Boolean = false,
    /** Clear a copied code from the clipboard after this many seconds; 0 = never. */
    val clipboardClearSeconds: Int = DEFAULT_CLIPBOARD_CLEAR_SECONDS,
    /** Post the heads-up popup (OTP-3). */
    val headsUp: Boolean = true,
    /** Notification visibility PRIVATE: code hidden on the lock screen (OTP-7). */
    val hideOnLockScreen: Boolean = true,
    /** FLAG_SECURE on vault and detail (SEC-3, default on). */
    val blockScreenshots: Boolean = true,
    /** Biometric / device credential before showing the vault (SEC-2, separate from app lock). */
    val requireBiometric: Boolean = false,
    val retention: OtpRetention = OtpRetention.ONE_DAY,
    /** Also delete the OTP SMS from the inbox when its vault entry is purged. */
    val deleteOtpSms: Boolean = false,
) {
    companion object {
        const val DEFAULT_CLIPBOARD_CLEAR_SECONDS = 60
        val CLIPBOARD_CLEAR_CHOICES = listOf(30, 60, 120, 0)
    }
}

/** SharedPreferences-backed [OtpSettings]. Values are preferences, not secrets. */
class OtpSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<OtpSettings> = _settings.asStateFlow()

    fun current(): OtpSettings = _settings.value

    fun update(transform: (OtpSettings) -> OtpSettings) {
        val next = transform(_settings.value)
        write(next)
        _settings.value = next
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) = update {
        it.copy(allowedPackages = if (allowed) it.allowedPackages + packageName else it.allowedPackages - packageName)
    }

    private fun read(): OtpSettings {
        val d = OtpSettings()
        return OtpSettings(
            detectSms = prefs.getBoolean(K_DETECT_SMS, d.detectSms),
            readAppNotifications = prefs.getBoolean(K_READ_APPS, d.readAppNotifications),
            allowedPackages = prefs.getStringSet(K_ALLOWED, d.allowedPackages)?.toSet() ?: d.allowedPackages,
            autoCopy = prefs.getBoolean(K_AUTO_COPY, d.autoCopy),
            clipboardClearSeconds = prefs.getInt(K_CLEAR_SECS, d.clipboardClearSeconds),
            headsUp = prefs.getBoolean(K_HEADS_UP, d.headsUp),
            hideOnLockScreen = prefs.getBoolean(K_HIDE_LOCK, d.hideOnLockScreen),
            blockScreenshots = prefs.getBoolean(K_SECURE, d.blockScreenshots),
            requireBiometric = prefs.getBoolean(K_BIOMETRIC, d.requireBiometric),
            retention = prefs.getString(K_RETENTION, null)
                ?.let { name -> OtpRetention.entries.firstOrNull { it.name == name } } ?: d.retention,
            deleteOtpSms = prefs.getBoolean(K_DELETE_SMS, d.deleteOtpSms),
        )
    }

    private fun write(s: OtpSettings) {
        prefs.edit()
            .putBoolean(K_DETECT_SMS, s.detectSms)
            .putBoolean(K_READ_APPS, s.readAppNotifications)
            .putStringSet(K_ALLOWED, s.allowedPackages)
            .putBoolean(K_AUTO_COPY, s.autoCopy)
            .putInt(K_CLEAR_SECS, s.clipboardClearSeconds)
            .putBoolean(K_HEADS_UP, s.headsUp)
            .putBoolean(K_HIDE_LOCK, s.hideOnLockScreen)
            .putBoolean(K_SECURE, s.blockScreenshots)
            .putBoolean(K_BIOMETRIC, s.requireBiometric)
            .putString(K_RETENTION, s.retention.name)
            .putBoolean(K_DELETE_SMS, s.deleteOtpSms)
            .apply()
    }

    private companion object {
        const val PREFS = "spendvault_otp_settings"
        const val K_DETECT_SMS = "detect_sms"
        const val K_READ_APPS = "read_app_notifications"
        const val K_ALLOWED = "allowed_packages"
        const val K_AUTO_COPY = "auto_copy"
        const val K_CLEAR_SECS = "clipboard_clear_seconds"
        const val K_HEADS_UP = "heads_up"
        const val K_HIDE_LOCK = "hide_on_lock_screen"
        const val K_SECURE = "block_screenshots"
        const val K_BIOMETRIC = "require_biometric"
        const val K_RETENTION = "retention"
        const val K_DELETE_SMS = "delete_otp_sms"
    }
}
