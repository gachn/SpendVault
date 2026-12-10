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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.LocalPrimaryCurrency
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.AccountsViewModel
import online.velozen.spendvault.ui.viewmodel.CreditCardSummary
import online.velozen.spendvault.ui.viewmodel.CreditCardTile

private val PaidColor = Color(0xFFFFE2A1)

/**
 * Credit cards (SPEC §10 P0-e): its own screen, separate from bank accounts. Header total
 * outstanding + next due, then one gradient tile per card with outstanding, min due, due date and
 * a limit-used bar. Tapping a tile opens the shared account detail (statement day, payments).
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
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = LL2.Text)
            }
            Text(
                "Credit cards",
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 26.sp,
                color = LL2.Text,
            )
        }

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
                    Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Total outstanding", color = LL2.TextMuted, fontSize = 13.sp)
                    Text(
                        Money.format(summary.totalOutstandingMinor, currency),
                        fontFamily = JakartaSans,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 34.sp,
                        color = if (summary.totalOutstandingMinor > 0) LL2.Warning else LL2.Credit,
                    )
                    val next = summary.nextDueDate?.let { " · Next due ${Dates.day(it)}" } ?: ""
                    Text(
                        "${summary.count} card${if (summary.count == 1) "" else "s"}$next",
                        color = LL2.TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
            items(summary.tiles, key = { it.accountKey }) { tile ->
                CreditCardTileView(tile, currency, Modifier.fillMaxWidth().height(196.dp)) { openKey = tile.accountKey }
            }
            smartInsight(state.cards, currency)?.let { insight ->
                item { SmartInsightModule(insight) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Gradient card tile used on the Credit cards screen (full size) and Finance home (compact). */
@Composable
fun CreditCardTileView(
    tile: CreditCardTile,
    currency: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val brand = BankBranding.forAccount(tile.accountKey, tile.topSender)
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(brand.primary, brand.secondary),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                ),
            )
            .clickable(onClick = onClick)
            .padding(if (compact) 14.dp else 18.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    tile.displayName,
                    color = brand.onCard,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 13.sp else 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                tile.mask?.let {
                    Text("•••• $it", color = brand.onCard.copy(alpha = 0.8f), fontSize = 12.sp)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (tile.isEstimated) "Outstanding (est.)" else "Outstanding",
                    color = brand.onCard.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                )
                Text(
                    Money.format(tile.outstandingMinor, currency),
                    color = if (compact && tile.dueSoon) LL2.Warning else brand.onCard,
                    fontFamily = JakartaSans,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = if (compact) 20.sp else 28.sp,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!compact) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            tile.minDueMinor?.let { "Min due ${Money.format(it, currency)}" } ?: "",
                            color = brand.onCard.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                        Text(dueText(tile), color = PaidColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Text(dueText(tile), color = PaidColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                LimitBar(tile.utilisation, height = if (compact) 4.dp else 6.dp)
                if (!compact) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            tile.utilisation?.let { "${(it * 100).toInt()}% of limit used" } ?: "Limit unknown",
                            color = brand.onCard.copy(alpha = 0.75f),
                            fontSize = 11.sp,
                        )
                        tile.limitMinor?.let {
                            Text("Limit ${Money.format(it, currency)}", color = brand.onCard.copy(alpha = 0.75f), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun dueText(tile: CreditCardTile): String = when {
    tile.paidInFull -> "Paid in full"
    tile.dueDate != null -> "Due ${Dates.day(tile.dueDate)}"
    else -> "No statement yet"
}

@Composable
private fun LimitBar(utilisation: Float?, height: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.25f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(utilisation ?: 0f)
                .height(height)
                .clip(RoundedCornerShape(50))
                .background(Color.White),
        )
    }
}
