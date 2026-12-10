package online.velozen.spendvault.otp

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import online.velozen.spendvault.MainActivity
import online.velozen.spendvault.R
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.util.AppLog

/**
 * OTP heads-up notification (SPEC OTP-3/4/7, design artboard OtpPopup — simplified to issuer,
 * validity, code and an inline copy icon). Codes are hidden on the lock screen unless the user
 * turns that off; the notification removes itself when the code expires.
 */
class OtpNotifier(
    context: Context,
    private val clipboard: OtpClipboard,
    private val clock: () -> Long = System::currentTimeMillis,
) : OtpAlerts {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override fun onNewOtp(otp: OtpEntity, settings: OtpSettings) {
        if (settings.autoCopy) {
            clipboard.copy(otp.code, settings.clipboardClearSeconds)
            main.post { Toast.makeText(appContext, R.string.otp_copied_toast, Toast.LENGTH_SHORT).show() }
        }
        if (settings.headsUp) post(otp, settings, copied = settings.autoCopy)
    }

    /** Posts (or refreshes, after Copy) the notification for [otp]. */
    fun post(otp: OtpEntity, settings: OtpSettings, copied: Boolean) {
        val now = clock()
        if (otp.expiresAt <= now) return
        if (!canNotify()) return
        ensureChannel(appContext)

        val title = OtpFormat.title(otp)
        val meta = "$title · ${OtpFormat.validity(otp)}"
        val grouped = OtpFormat.group(otp.code)
        val copyIntent = actionIntent(otp.id, ACTION_COPY)

        val view = RemoteViews(appContext.packageName, R.layout.notification_otp).apply {
            setTextViewText(R.id.otp_meta, meta)
            setTextViewText(R.id.otp_code, grouped)
            setImageViewResource(R.id.otp_copy, if (copied) R.drawable.ic_otp_check else R.drawable.ic_otp_copy)
            setContentDescription(
                R.id.otp_copy,
                appContext.getString(if (copied) R.string.otp_copied else R.string.otp_copy_code),
            )
            setOnClickPendingIntent(R.id.otp_copy, copyIntent)
        }

        // Lock-screen stand-in: no code (OTP-7).
        val publicVersion = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("One-time code")
            .setContentText("From $title — unlock to view")
            .build()

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(meta)
            .setContentText(grouped)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(view)
            .setCustomHeadsUpContentView(view)
            .setCustomBigContentView(view)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(
                if (settings.hideOnLockScreen) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC,
            )
            .setPublicVersion(publicVersion)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setTimeoutAfter(otp.expiresAt - now)
            .setContentIntent(openIntent(otp.id))
            .addAction(
                if (copied) R.drawable.ic_otp_check else R.drawable.ic_otp_copy,
                appContext.getString(if (copied) R.string.otp_copied else R.string.otp_copy),
                copyIntent,
            )
        runCatching { NotificationManagerCompat.from(appContext).notify(notificationId(otp.id), builder.build()) }
            .onFailure { AppLog.e("OtpNotifier: notify failed", throwable = it) }
    }

    fun cancel(otpId: Long) = NotificationManagerCompat.from(appContext).cancel(notificationId(otpId))

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun actionIntent(otpId: Long, action: String): PendingIntent {
        val intent = Intent(appContext, OtpActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_OTP_ID, otpId)
        return PendingIntent.getBroadcast(
            appContext, notificationId(otpId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openIntent(otpId: Long): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_OTP_ID, otpId)
        return PendingIntent.getActivity(
            appContext, notificationId(otpId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_ID = "otp_codes"
        const val ACTION_COPY = "online.velozen.spendvault.otp.COPY"
        const val EXTRA_OTP_ID = "otp_id"

        /** MainActivity extra: open the OTP vault on this OTP (nav wiring is the coordinator's). */
        const val EXTRA_OPEN_OTP_ID = "open_otp_id"

        private const val ID_BASE = 0x07_00_00_00

        fun notificationId(otpId: Long): Int = ID_BASE + (otpId and 0xFF_FFFF).toInt()

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.otp_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.otp_channel_desc)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }
    }
}

/** Copy action of the OTP notification: clipboard (sensitive) → mark copied → refresh as "Copied". */
class OtpActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OtpNotifier.ACTION_COPY) return
        val otpId = intent.getLongExtra(OtpNotifier.EXTRA_OTP_ID, -1L)
        if (otpId < 0) return
        val container = (context.applicationContext as SpendVaultApp).container
        val pending = goAsync()
        scope.launch {
            try {
                val otp = container.otpRepository.get(otpId) ?: return@launch
                val settings = container.otpSettingsStore.current()
                container.otpClipboard.copy(otp.code, settings.clipboardClearSeconds)
                container.otpRepository.markCopied(otpId)
                container.otpNotifier.post(otp, settings, copied = true)
            } catch (e: Exception) {
                AppLog.e("OtpActionReceiver: copy failed", throwable = e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
