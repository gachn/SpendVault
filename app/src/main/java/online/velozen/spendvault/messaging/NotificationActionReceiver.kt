package online.velozen.spendvault.messaging

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.sms.deliver.IncomingSmsIntents.runAsync

/** Inline Reply / Mark read actions of message notifications (SPEC MSG-8). Not exported. */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } ?: return
        val container = (context.applicationContext as SpendVaultApp).container
        when (intent.action) {
            ACTION_MARK_READ -> runAsync("NotificationMarkRead") {
                container.conversationStore.markRead(threadId)
            }
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.trim()
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                if (text.isNullOrEmpty() || address.isNullOrBlank()) return
                // Role revoked since the notification was posted (SPEC §3): a non-default app must
                // not write the provider; drop the reply and clear the stale notification. The
                // thread still opens on tap, where Companion mode sends through the system app.
                if (!container.smsRoleManager.isRoleHeld()) {
                    android.util.Log.w("NotificationReply", "not the default SMS app any more; reply dropped")
                    androidx.core.app.NotificationManagerCompat.from(context)
                        .cancel(NotificationPolicy.notificationId(threadId))
                    android.widget.Toast.makeText(
                        context,
                        "SpendVault is no longer your default SMS app. Open the chat to reply.",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                    return
                }
                runAsync("NotificationReply") {
                    container.smsSender.send(address, text, subId = null)
                    // Marking read also cancels the notification, which clears the reply spinner.
                    container.conversationStore.markRead(threadId)
                }
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "online.velozen.spendvault.NOTIF_REPLY"
        const val ACTION_MARK_READ = "online.velozen.spendvault.NOTIF_MARK_READ"
        const val EXTRA_THREAD_ID = "threadId"
        const val EXTRA_ADDRESS = "address"
        const val KEY_REPLY = "reply_text"
    }
}
