package online.velozen.spendvault.otp

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.util.AppLog

/**
 * Reads OTPs from other apps' notifications (SPEC OTP-5).
 *
 * Privacy contract (SEC-6): only notifications from packages the user allowlisted are looked at;
 * their title/text is handed to [OtpDetector] in memory and dropped. Nothing is stored, logged or
 * sent unless the detector finds a code — and then only the code and parsed fields are kept.
 */
class OtpNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val container = (applicationContext as? SpendVaultApp)?.container ?: return
        val settings = container.otpSettingsStore.current()
        if (!NotificationGate.shouldInspect(sbn.packageName, settings, ownPackage = packageName)) return
        val n = sbn.notification ?: return
        // Group summaries repeat a child's content; ongoing ones are media / progress.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (text.isBlank()) return
        val postedAt = sbn.postTime
        val pkg = sbn.packageName
        scope.launch {
            runCatching { container.otpIngestor.ingestNotification(pkg, title, text, postedAt) }
                .onFailure { AppLog.e("OtpNotificationListener: ingest failed", throwable = it) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun component(context: Context) = ComponentName(context, OtpNotificationListener::class.java)

        /** Whether the user granted notification access to this listener in system settings. */
        fun isAccessGranted(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /**
         * System settings screen for granting access. Only open it after the in-app prominent
         * disclosure (Play policy, SPEC §9) — see ui/otp/OtpNotificationDisclosure.
         */
        fun settingsIntent(context: Context): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
            } else {
                Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
            }
    }
}
