package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.LocalPrimaryCurrency
import online.velozen.spendvault.ui.components.ShareBar
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.AccountsViewModel
import online.velozen.spendvault.ui.viewmodel.CreditCardSummary
import online.velozen.spendvault.ui.viewmodel.CreditCardTile

/**
 * Credit cards (SPEC §10 P0-e): its own screen, separate from bank accounts. Total to pay
 * and next due date, then one tile per card with what is owed, new spend, due date and a
 * limit-used bar. Tapping a tile opens the shared account detail (statement day, payments).
 */
@Composable
fun CreditCardsScreen(
    vm: AccountsViewModel,
    onBack: () -> Unit,
    onTransactionClick: (TransactionEntity) -> Unit = {},
    initialOpenKey: String? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val currency = LocalPrimaryCurrency.current
    var openKey by remember(initialOpenKey) { mutableStateOf(initialOpenKey) }
    val open = openKey?.let { key -> state.cards.firstOrNull { it.accountKey == key } }

    if (open != null) {
        BackHandler { openKey = null }
        AccountDetail(
            account = open,
            monthLabel = Dates.label(state.selectedMonth),
            categories = state.categories,
            onBack = { openKey = null },
            onTransactionClick = onTransactionClick,
            onSetStatementCycleDay = { day -> vm.setStatementCycleDay(open.accountKey, day) },
            onSetBalance = { minor -> vm.setManualBalance(open.accountKey, minor, true) },
            onRecordPayment = { minor, at -> vm.recordCardPayment(open.accountKey, minor, at) },
        )
        return
    }

    val summary = remember(state.cards) { CreditCardSummary.from(state.cards) }

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
        // Header pinned above the list so it does not scroll away.
        online.velozen.spendvault.ui.components.SubScreenHeader(title = "Credit cards", onBack = onBack)

        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (summary.tiles.isEmpty()) {
                item { EmptyHint("No credit cards yet. They appear once a card SMS is parsed.") }
                return@LazyColumn
            }
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("Total to pay", color = LL2.TextMuted, fontSize = 14.sp)
                            Text(
                                Money.whole(summary.totalOutstandingMinor, currency),
                                fontFamily = JakartaSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 40.sp,
                                letterSpacing = (-1).sp,
                                color = LL2.Text,
                                maxLines = 1,
                            )
                        }
                        summary.nextDueDate?.let {
                            Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End) {
                                Text("Next due", color = LL2.TextMuted, fontSize = 13.sp)
                                Text(Dates.day(it), color = LL2.Warning, fontFamily = JakartaSans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                            }
                        }
                    }
                    if (summary.totalUnbilledMinor > 0) {
                        Text(
                            "${Money.whole(summary.totalUnbilledMinor, currency)} new since the last statements",
                            color = LL2.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            items(summary.tiles, key = { it.accountKey }) { tile ->
                CreditCardTileView(tile, currency) { openKey = tile.accountKey }
            }
            smartInsight(state.cards, currency)?.let { insight ->
                item { SmartInsightModule(insight) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** One card: what is owed, what is new, when it is due, and how much of the limit is used. */
@Composable
private fun CreditCardTileView(tile: CreditCardTile, currency: String, onClick: () -> Unit) {
    val due = dueLabel(tile)
    Column(
        Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1).clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BankChip(tile.displayName, BankBranding.forAccount(tile.accountKey, tile.topSender))
            Text(
                tile.displayName,
                color = LL2.Text,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            tile.mask?.let { Text("ends $it", color = LL2.TextMuted, fontSize = 13.sp, maxLines = 1) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CardFigure(if (tile.isEstimated) "To pay (est.)" else "To pay", Money.whole(tile.outstandingMinor, currency), LL2.Text, Modifier.weight(1.2f))
            CardFigure("New spend", Money.whole(tile.unbilledMinor, currency), LL2.Text, Modifier.weight(1f))
            CardFigure(due.heading, due.value, due.color, Modifier.weight(0.9f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tile.utilisation?.let {
                ShareBar(it, if (it >= HIGH_USE) LL2.Warning else LL2.Primary, height = 5.dp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    tile.limitMinor?.let { "Limit ${Money.whole(it, currency)}" } ?: "Limit not known yet",
                    color = LL2.TextMuted,
                    fontSize = 12.sp,
                )
                tile.utilisation?.let { Text("${(it * 100).toInt()}% used", color = LL2.TextMuted, fontSize = 12.sp) }
            }
            if (!tile.paidInFull && (tile.minDueMinor ?: 0L) > 0) {
                Text("Minimum due ${Money.whole(tile.minDueMinor!!, currency)}", color = LL2.TextMuted, fontSize = 12.sp)
            }
        }
    }
}

/** Share of the limit from which the gauge turns amber. */
private const val HIGH_USE = 0.8f

@Composable
private fun CardFigure(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = LL2.TextMuted, fontSize = 12.sp, maxLines = 1)
        Text(value, color = color, fontFamily = JakartaSans, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, maxLines = 1)
    }
}

/** A card's payment state as one line ([text]) or as a labelled figure ([heading] + [value]). */
internal data class DueLabel(val text: String, val heading: String, val value: String, val color: Color)

/** Amber while a payment is coming, red once it is late, green when the bill is paid. */
internal fun dueLabel(tile: CreditCardTile, now: Long = System.currentTimeMillis()): DueLabel {
    val due = tile.dueDate
    return when {
        tile.paidInFull -> DueLabel("Paid ✓", "Last bill", "Paid ✓", LL2.Credit)
        due == null -> DueLabel("No statement yet", "Due", "–", LL2.TextMuted)
        tile.outstandingMinor > 0 && due < now - 86_400_000L ->
            DueLabel("Was due ${Dates.day(due)}", "Was due", Dates.day(due), LL2.Debit)
        else -> DueLabel("Due ${Dates.day(due)}", "Due", Dates.day(due), LL2.Warning)
    }
}
