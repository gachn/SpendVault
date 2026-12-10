package online.velozen.spendvault.sync

import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.parser.SenderPattern
import online.velozen.spendvault.util.AppLog

/**
 * Two-way sync with the shared pattern registry. docs: project memory "Pattern Registry".
 *
 * Download: read the manifest, then fetch packs only for DLT sender keys that appear in this
 * inbox and whose installed version differs. Each pack is verified locally ([PackVerifier]) and
 * swapped in as [online.velozen.spendvault.data.db.PatternSource.CLOUD] rows; packs the manifest
 * withdrew are removed. A device never downloads the whole registry.
 *
 * Upload (only when "Share message patterns" is on): learned patterns that kept a masked template
 * and have parsed a few messages are offered as [TemplateSubmission]s, each once per install.
 */
class PatternSyncService(
    private val patterns: PatternRepository,
    private val inboxSenders: suspend () -> List<String>,
    private val source: PackSource,
    private val sink: SubmissionSink,
    private val prefs: Prefs,
    private val sharingAllowed: suspend () -> Boolean,
    /** Called with new CLOUD pattern ids so unparsed SMS can be re-run against them. */
    private val onPatternsAdded: suspend (List<Long>) -> Unit = {},
    private val country: String = "IN",
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String, Throwable?) -> Unit = { msg, e -> if (e == null) AppLog.d(msg, TAG) else AppLog.e(msg, TAG, e) },
) {
    /** The bits of [PatternSyncPrefs] sync needs; an interface so tests can fake it. */
    interface Prefs {
        fun installId(): String
        fun uploadedIds(): Set<String>
        fun markUploaded(ids: Collection<String>)
    }

    suspend fun syncPatterns(): SyncResult {
        val start = now()
        return try {
            val down = download()
            val uploaded = if (sharingAllowed()) upload() else 0
            SyncResult(
                sendersScanned = down.inboxKeys,
                patternsDownloaded = down.packsFetched,
                patternsMerged = down.accepted,
                patternsSkipped = down.rejected,
                firebasePatternsParsed = down.packsInstalled,
                patternsUploaded = uploaded,
                durationMs = now() - start,
                error = down.error,
            )
        } catch (e: Exception) {
            log("Pattern sync failed", e)
            SyncResult(durationMs = now() - start, error = e.message ?: e.javaClass.simpleName)
        }
    }

    private class Download(
        val inboxKeys: Int = 0,
        val packsFetched: Int = 0,
        val accepted: Int = 0,
        val rejected: Int = 0,
        val packsInstalled: Int = 0,
        val error: String? = null,
    )

    private suspend fun download(): Download {
        val keys = inboxSenders().mapNotNull { SenderPattern.forSender(it)?.key }.toSet()
        val installed = patterns.cloudPackVersions()
        val manifest = source.manifest(country)
            ?: return Download(keys.size, packsInstalled = installed.size, error = "manifest unavailable")

        val plan = PackPlan.of(keys, manifest, installed)
        plan.drop.forEach { patterns.dropCloudPack(it) }

        var fetched = 0
        var accepted = 0
        var rejected = 0
        val newIds = mutableListOf<Long>()
        for (key in plan.fetch) {
            val entry = manifest.senders.getValue(key)
            val pack = source.pack(country, key, entry)
            if (pack == null) {
                log("pack $key v${entry.version} unavailable or failed its hash", null)
                continue
            }
            fetched++
            val result = PackVerifier.verify(pack)
            rejected += result.rejected
            accepted += result.accepted.size
            newIds += patterns.replaceCloudPack(key, result.accepted)
        }
        if (newIds.isNotEmpty()) onPatternsAdded(newIds)
        log("inbox keys=${keys.size} fetch=${plan.fetch.size} drop=${plan.drop.size} accepted=$accepted rejected=$rejected", null)
        val installedNow = installed.size - plan.drop.size + plan.fetch.count { it !in installed }
        return Download(keys.size, fetched, accepted, rejected, installedNow)
    }

    private suspend fun upload(): Int {
        val done = prefs.uploadedIds()
        val pending = patterns.shareableRows()
            .mapNotNull { TemplateSubmission.from(it) }
            .distinctBy { it.id }
            .filter { it.id !in done }
            .take(MAX_UPLOADS_PER_RUN)
        if (pending.isEmpty()) return 0
        val installId = prefs.installId()
        val sent = mutableListOf<String>()
        for (s in pending) {
            runCatching { sink.submit(s, installId, country) }
                .onSuccess { sent += s.id }
                .onFailure { log("submit ${s.senderKey} failed", it) }
        }
        prefs.markUploaded(sent)
        return sent.size
    }

    companion object {
        private const val TAG = "PatternSync"
        const val MAX_UPLOADS_PER_RUN = 20
    }
}
