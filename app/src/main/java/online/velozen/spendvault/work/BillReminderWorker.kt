package online.velozen.spendvault.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import online.velozen.spendvault.MainActivity
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.parser.BillCadence
import online.velozen.spendvault.parser.BillDetector
import online.velozen.spendvault.parser.BillStatus
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.util.NotificationHelper
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Daily check that posts one local notification per recurring bill per billing cycle, shortly
 * before it's due. Bills are re-detected first so a payment made since the last sync moves the
 * due date. Only ACTIVE bills remind: an overdue or stopped bill (payments ceased — cancelled
 * subscription, moved house…) stays silent. Reminders only — SpendLens never moves money.
 */
class BillReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as SpendVaultApp).container
        runCatching { container.billRepository.refresh() }
        if (!NotificationHelper.canPost(applicationContext)) return Result.success()

        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        container.billRepository.allWithReminders().forEach { bill ->
            val cadence = BillCadence.parse(bill.cadence)
            if (BillDetector.statusOf(bill.lastPaidAt, cadence, now, zone) != BillStatus.ACTIVE) return@forEach
            val days = BillDetector.daysUntilDue(bill.lastPaidAt, cadence, now, zone)
            if (days !in 0..REMIND_WITHIN_DAYS) return@forEach
            val dueAt = BillDetector.nextDueDate(bill.lastPaidAt, cadence, zone)
                .atStartOfDay(zone).toInstant().toEpochMilli()
            if (bill.lastRemindedDueAt == dueAt) return@forEach

            val whenText = when {
                days <= 0L -> "due today"
                days == 1L -> "due tomorrow"
                else -> "due in $days days"
            }
            val amount = Money.format(bill.typicalAmountMinor, "INR")
            val intent = Intent(applicationContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(
                applicationContext,
                bill.id.toInt(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(applicationContext, SpendVaultApp.CHANNEL_BILLS)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Upcoming: ${bill.counterparty}")
                .setContentText("${if (bill.fixedAmount) "" else "~"}$amount $whenText")
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            NotificationHelper.notify(applicationContext, NOTIF_BASE + bill.id.toInt(), notification)
            container.billRepository.markReminded(bill.id, dueAt)
        }
        return Result.success()
    }

    companion object {
        const val WORK = "bill_reminders"
        private const val NOTIF_BASE = 20_000
        private const val REMIND_WITHIN_DAYS = 2L

        /** Schedule the daily reminder check. Safe to call repeatedly (KEEP). */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BillReminderWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
