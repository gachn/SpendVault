package online.velozen.spendvault.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.sms.sync.TelephonySyncWorker
import online.velozen.spendvault.work.SmsSyncWorker
import online.velozen.spendvault.ui.theme.LL2

/**
 * One status for all background SMS work, so the user sees a single banner instead of an import
 * card plus a parsing popup with different numbers:
 *
 *  1. [Importing]: copying the phone's SMS into SpendVault (TelephonySyncWorker, copy phase).
 *  2. [Organizing]: linking and sorting the imported messages (same worker, organize phase).
 *  3. [Reading]: the finance pipeline working through raw SMS (PENDING / PENDING_AI rows).
 */
sealed interface SyncStage {
    val step: Int
    data class Importing(val done: Int, val total: Int) : SyncStage { override val step = 1 }
    data class Organizing(val done: Int, val total: Int) : SyncStage { override val step = 2 }
    data class Reading(val done: Int, val total: Int) : SyncStage { override val step = 3 }

    companion object {
        const val STEPS = 3

        /** The few messages picked up on a normal app start are done before a banner could be read. */
        private const val MIN_SCAN = 20

        /**
         * Pure mapping, unit-tested. [import] is null when no full Telephony import is running;
         * [scan] (done, total) is the finance SmsSyncWorker scan, null when it is not running.
         */
        fun from(
            import: Triple<String?, Int, Int>?,
            rawTotal: Int,
            rawUnfinished: Int,
            scan: Pair<Int, Int>? = null,
        ): SyncStage? {
            if (import != null) {
                val (phase, done, total) = import
                return if (phase == TelephonySyncWorker.PHASE_ORGANIZE) Organizing(done, total) else Importing(done, total)
            }
            if (scan != null && scan.second >= MIN_SCAN && scan.first < scan.second) return Reading(scan.first, scan.second)
            if (rawTotal > 0 && rawUnfinished > 0) return Reading(rawTotal - rawUnfinished, rawTotal)
            return null
        }
    }
}

/** Hidden for the rest of the process once the user closes it (per stage). */
private object SyncBannerDismissal {
    var dismissedStep by mutableStateOf(0)
}

@Composable
fun rememberSyncStage(): SyncStage? {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as SpendVaultApp).container }
    val infos by remember(context) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(TelephonySyncWorker.FULL_WORK)
    }.collectAsState(initial = emptyList())
    val scanInfos by remember(context) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(SmsSyncWorker.IMPORT_WORK)
    }.collectAsState(initial = emptyList())
    val scan = scanInfos.firstOrNull { it.state == WorkInfo.State.RUNNING }?.progress?.let {
        it.getInt(SmsSyncWorker.KEY_DONE, 0) to it.getInt(SmsSyncWorker.KEY_TOTAL, 0)
    }
    val total by remember { container.rawSmsDao.observeTotalCount() }.collectAsState(initial = 0)
    val unfinished by remember { container.rawSmsDao.observeUnfinishedCount() }.collectAsState(initial = 0)
    val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
    val import = running?.progress?.let {
        Triple(
            it.getString(TelephonySyncWorker.KEY_PHASE),
            it.getInt(TelephonySyncWorker.KEY_DONE, 0),
            it.getInt(TelephonySyncWorker.KEY_TOTAL, 0),
        )
    }
    return SyncStage.from(import, total, unfinished, scan)
}

/** The single SMS sync banner, shown inline at the top of Messages and Finance. */
@Composable
fun SyncStatusBanner(modifier: Modifier = Modifier) {
    val stage = rememberSyncStage()
    val visible = stage != null && stage.step > SyncBannerDismissal.dismissedStep
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier,
    ) {
        val s = stage ?: return@AnimatedVisibility
        val (title, detail, fraction) = when (s) {
            is SyncStage.Importing -> Triple(
                "Importing your messages",
                if (s.total > 0) "${s.done.fmt()} of ${s.total.fmt()}" else null,
                if (s.total > 0) s.done.toFloat() / s.total else null,
            )
            is SyncStage.Organizing -> Triple(
                "Organizing your inbox",
                if (s.total > 0) "${s.done.fmt()} of ${s.total.fmt()}" else null,
                if (s.total > 0) s.done.toFloat() / s.total else null,
            )
            is SyncStage.Reading -> Triple(
                "Finding transactions",
                if (s.total > 0) "${s.done.fmt()} of ${s.total.fmt()}" else null,
                if (s.total > 0) s.done.toFloat() / s.total else null,
            )
        }
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .fillMaxWidth()
                .clip(LL2.RadiusCard)
                .background(LL2.Surface1)
                .padding(start = 14.dp, top = 6.dp, end = 4.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Step ${s.step} of ${SyncStage.STEPS}",
                        color = LL2.TextMuted,
                        fontSize = 11.sp,
                        letterSpacing = 0.4.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        Text(title, color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        if (detail != null) Text(detail, color = LL2.Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                IconButton(onClick = { SyncBannerDismissal.dismissedStep = s.step }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Hide", tint = LL2.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.padding(end = 10.dp)) {
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = LL2.Primary,
                        trackColor = LL2.Surface2,
                        drawStopIndicator = {},
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = LL2.Primary, trackColor = LL2.Surface2)
                }
            }
        }
    }
}

private fun Int.fmt(): String = "%,d".format(this)
