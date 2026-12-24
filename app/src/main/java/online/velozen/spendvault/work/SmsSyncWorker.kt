package online.velozen.spendvault.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.sms.TransactionNotifier

/**
 * Background parser. Two modes: parse a single freshly-received SMS, or import the
 * whole inbox. Idempotent and crash-safe (WorkManager retry). docs/DESIGN.md §6.
 */
class SmsSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as SpendVaultApp).container
        container.seed() // no-op once seeded; guarantees patterns/categories exist
        runCatching { container.fxRepository.refresh() } // best-effort; keeps cached rates on failure

        return when (inputData.getString(KEY_MODE)) {
            MODE_IMPORT -> {
                runCatching {
                    // Incremental import: only pull inbox messages received after the latest
                    // timestamp already stored in the database. On a fresh install this is 0,
                    // so the entire inbox is scanned exactly once.
                    val since = container.rawSmsDao.maxReceivedAt() ?: 0L
                    container.smsImporter.importAll(since = since) { done, total ->
                        setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                    }
                    // Finish rows an earlier run left in PENDING (killed mid-parse); the import
                    // above can't, since it skips already-stored messages.
                    container.smsProcessor.resumeStranded()
                    // Once per parser upgrade, re-read stored history; otherwise only pair up
                    // card payments and transfers between the user's own accounts.
                    val parserVersion = online.velozen.spendvault.sms.SmsProcessor.PARSER_VERSION
                    if (since > 0L && container.settingsStore.historyParserVersion() < parserVersion) {
                        container.smsProcessor.refreshHistory { done, total ->
                            setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                        }
                    } else {
                        container.smsProcessor.linkMoneyFlows()
                    }
                    container.settingsStore.setHistoryParserVersion(parserVersion)
                    // Link the 2.0 message store to freshly imported raw_sms / transactions.
                    runCatching { container.messageRepository.linkFinance() }
                    // Backfill balances on rows parsed before balance enrichment existed, and
                    // capture standalone balance-notification snapshots from the full history.
                    container.smsProcessor.backfillBalances()
                    container.smsProcessor.backfillBalanceSnapshots()
                    // Refresh recurring-bill detection over the freshly-imported history.
                    container.billRepository.refresh()
                }.fold(
                    onSuccess = {
                        // Whole inbox parsed — classify any new senders and scan for promotional SMS.
                        // AI auto-categorisation is NOT kicked off here: it runs only when the
                        // user opens the app (see MainActivity) so background syncs don't burn calls.
                        SenderClassifyWorker.enqueue(applicationContext)
                        PromotionalCheckWorker.enqueue(applicationContext)
                        Result.success()
                    },
                    onFailure = { Result.retry() },
                )
            }
            else -> {
                val sender = inputData.getString(KEY_SENDER) ?: return Result.success()
                val body = inputData.getString(KEY_BODY) ?: return Result.success()
                val ts = inputData.getLong(KEY_TS, System.currentTimeMillis())
                runCatching { container.smsProcessor.processAndLink(SmsMessage(sender, body, ts)) }
                    .onSuccess { txn ->
                        // Link the stored message (if any) to its raw_sms / transaction rows.
                        runCatching {
                            container.messageRepository.linkFinance(
                                online.velozen.spendvault.data.Hashing.contentHash(sender, body),
                            )
                        }
                        txn?.let {
                            notifyTransaction(container, sender, body, it)
                            container.savingsGoalRepository.onCreditCommitted(applicationContext, it)
                        }
                        WidgetRefreshWorker.enqueue(applicationContext)
                        // Classify the new sender if unknown, then scan for promotional content.
                        // AI auto-categorisation is deferred to next app launch (MainActivity).
                        SenderClassifyWorker.enqueue(applicationContext)
                        PromotionalCheckWorker.enqueue(applicationContext)
                    }
                    .fold(onSuccess = { Result.success() }, onFailure = { Result.retry() })
            }
        }
    }

    /**
     * Full mode: the message notification already exists, so refresh it — it now carries the
     * coloured signed amount (SPEC MSG-8 / TXN-2). Otherwise (Companion mode, or the message is
     * not in the store) post the 1.x transaction notification.
     */
    private suspend fun notifyTransaction(
        container: online.velozen.spendvault.di.AppContainer,
        sender: String,
        body: String,
        txn: online.velozen.spendvault.data.db.TransactionEntity,
    ) {
        if (container.smsRoleManager.isRoleHeld()) {
            val hash = online.velozen.spendvault.data.Hashing.contentHash(sender, body)
            val threadId = container.database.messageDao().threadIdForHash(hash)
            if (threadId != null) {
                container.messageNotifier.notifyThread(threadId, alert = false)
                return
            }
        }
        TransactionNotifier.notify(applicationContext, txn)
    }

    companion object {
        private const val KEY_MODE = "mode"
        private const val KEY_SENDER = "sender"
        private const val KEY_BODY = "body"
        private const val KEY_TS = "ts"
        private const val MODE_IMPORT = "import"
        const val IMPORT_WORK = "sms_import"

        fun enqueueSingle(context: Context, sender: String, body: String, ts: Long) {
            val data = workDataOf(KEY_SENDER to sender, KEY_BODY to body, KEY_TS to ts)
            val request = OneTimeWorkRequestBuilder<SmsSyncWorker>().setInputData(data).build()
            WorkManager.getInstance(context).enqueue(request)
        }

        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"

        fun enqueueImport(context: Context) {
            val data = workDataOf(KEY_MODE to MODE_IMPORT)
            val request = OneTimeWorkRequestBuilder<SmsSyncWorker>().setInputData(data).build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMPORT_WORK,
                androidx.work.ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
