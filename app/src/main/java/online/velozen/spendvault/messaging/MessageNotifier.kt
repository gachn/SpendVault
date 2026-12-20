package online.velozen.spendvault.messaging

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import online.velozen.spendvault.MainActivity
import online.velozen.spendvault.R
import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.ui.txn.TxnFormat

/**
 * Message notifications (SPEC MSG-8, §8.3 "NotificationBuilder"): one channel per category,
 * MessagingStyle with the thread's unread messages, inline Reply (RemoteInput) and Mark read.
 * A linked transaction shows a coloured, signed amount. Only posted in Full mode — in
 * Companion mode the system SMS app owns message notifications.
 */
class MessageNotifier(
    context: Context,
    private val repository: MessageRepository,
) {
    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        listOf(
            Triple(NotificationPolicy.CHANNEL_PERSONAL, "Personal messages", NotificationManager.IMPORTANCE_HIGH),
            Triple(NotificationPolicy.CHANNEL_TRANSACTIONS, "Transaction messages", NotificationManager.IMPORTANCE_HIGH),
            Triple(NotificationPolicy.CHANNEL_OTP, "OTP messages", NotificationManager.IMPORTANCE_HIGH),
            Triple(NotificationPolicy.CHANNEL_OFFERS, "Offers", NotificationManager.IMPORTANCE_LOW),
            Triple(NotificationPolicy.CHANNEL_BILLS, "Bills & updates", NotificationManager.IMPORTANCE_DEFAULT),
        ).forEach { (id, name, importance) ->
            nm.createNotificationChannel(NotificationChannel(id, name, importance).apply {
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            })
        }
    }

    /**
     * Posts / refreshes the notification of [threadId] if policy allows.
     * @param otpHandled the OTP hook already notified this message.
     * @param alert false to update silently (e.g. adding the transaction amount afterwards).
     */
    suspend fun notifyThread(threadId: Long, otpHandled: Boolean = false, alert: Boolean = true) {
        if (!canPost()) return
        val conversation = repository.getConversation(threadId)
        val unread = repository.unreadIncoming(threadId)
        if (unread.isEmpty()) { cancel(threadId); return }
        val latest = unread.last()
        val category = latest.category ?: conversation?.category
        if (!NotificationPolicy.shouldNotify(conversation, category, otpHandled)) return
        val channel = NotificationPolicy.channelFor(category) ?: return

        val title = conversation?.displayName ?: latest.address

        val txn = repository.getWithTxn(latest.id)
        val amountLabel = txn?.txnAmountMinor?.let { amt ->
            NotificationPolicy.amountLabel(txn.txnDirection, amt, txn.txnCurrency, latest.body)
        }
        val color = NotificationPolicy.amountColor(txn?.txnDirection, latest.body)
        // Finance SMS stay compact: amount + who, never the SMS text (tap opens the thread).
        val isFinance = amountLabel != null || category == MessageCategory.TRANSACTIONS
        val counterparty = TxnFormat.counterparty(txn?.txnCounterparty)

        // Transaction SMS (TXN-2): coloured "₹2,340 debited" title, "to Swiggy" / "from Asha"
        // as text, bank as sub-text. Not parsed yet (finance worker still running): sender plus
        // a neutral line, refreshed silently once the amount lands. Everything else: a
        // MessagingStyle conversation.
        val contentText: String = when {
            amountLabel != null -> NotificationPolicy.counterpartyLine(txn?.txnDirection, counterparty, title)
            isFinance -> "New transaction · tap to view"
            else -> latest.body
        }
        val style: NotificationCompat.Style? = if (isFinance) {
            null
        } else {
            val sender = Person.Builder().setName(title).setKey(latest.address).build()
            val me = Person.Builder().setName("You").build()
            NotificationCompat.MessagingStyle(me).also { ms ->
                unread.forEach { m ->
                    ms.addMessage(m.body, m.timestamp, if (m.direction == MessageDirection.IN) sender else null)
                }
            }
        }
        val contentTitle: CharSequence = if (amountLabel != null && color != null) {
            SpannableString(amountLabel).apply {
                setSpan(ForegroundColorSpan(color), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else {
            amountLabel ?: title
        }

        val id = NotificationPolicy.notificationId(threadId)
        val builder = NotificationCompat.Builder(appContext, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setStyle(style)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setWhen(latest.timestamp)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openThreadIntent(threadId))
            .setAutoCancel(true)
            .setSilent(!alert)
        if (NotificationPolicy.canReply(latest.address)) builder.addAction(replyAction(threadId, latest.address))
        builder.addAction(markReadAction(threadId))
        // Bank as sub-text only when the text line names someone else (else it'd repeat).
        if (amountLabel != null && counterparty != null) builder.setSubText(title)
        if (color != null) builder.setColor(color)
        runCatching { manager.notify(id, builder.build()) }
    }

    /** Re-posts after an inline reply so the system clears the reply spinner. */
    fun cancel(threadId: Long) = manager.cancel(NotificationPolicy.notificationId(threadId))

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openThreadIntent(threadId: Long): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_THREAD_ID, threadId)
        return PendingIntent.getActivity(
            appContext, NotificationPolicy.notificationId(threadId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun replyAction(threadId: Long, address: String): NotificationCompat.Action {
        val intent = Intent(appContext, NotificationActionReceiver::class.java)
            .setAction(NotificationActionReceiver.ACTION_REPLY)
            .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
            .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, address)
        // RemoteInput needs a mutable PendingIntent (explicit intent, so safe).
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(appContext, NotificationPolicy.notificationId(threadId) * 2, intent, flags)
        val input = RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY).setLabel("Reply").build()
        return NotificationCompat.Action.Builder(0, "Reply", pi)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
    }

    private fun markReadAction(threadId: Long): NotificationCompat.Action {
        val intent = Intent(appContext, NotificationActionReceiver::class.java)
            .setAction(NotificationActionReceiver.ACTION_MARK_READ)
            .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
        val pi = PendingIntent.getBroadcast(
            appContext, NotificationPolicy.notificationId(threadId) * 2 + 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(0, "Mark read", pi)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }
}
