package online.velozen.spendvault.sms.deliver

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.util.AppLog

/**
 * `RESPOND_VIA_MESSAGE` — "reply with a message" from the incoming-call screen (required for the
 * default SMS role, SPEC MSG-2). Sends [Intent.EXTRA_TEXT] to every recipient in the
 * `sms:/smsto:/mms:/mmsto:` data URI through [online.velozen.spendvault.sms.send.SmsSender].
 */
class HeadlessSmsSendService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val recipients = intent?.data?.let(::recipientsOf).orEmpty()
        if (intent?.action != ACTION_RESPOND_VIA_MESSAGE || text.isNullOrBlank() || recipients.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val sender = (application as SpendVaultApp).container.smsSender
        scope.launch {
            try {
                recipients.forEach { sender.send(it, text) }
            } catch (t: Throwable) {
                AppLog.e("HeadlessSmsSendService: send failed", throwable = t)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_RESPOND_VIA_MESSAGE = "android.intent.action.RESPOND_VIA_MESSAGE"

        /** "smsto:+911234,+915678" → ["+911234", "+915678"]. */
        fun recipientsOf(uri: Uri): List<String> =
            Uri.decode(uri.schemeSpecificPart.orEmpty())
                .substringBefore('?')
                .split(',', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
