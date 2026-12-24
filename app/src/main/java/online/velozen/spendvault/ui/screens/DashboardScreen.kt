package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.ShareBar
import online.velozen.spendvault.ui.components.SpendLineChart
import online.velozen.spendvault.ui.components.TransactionRow
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.util.SpendCurve
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.text.style.TextOverflow
import online.velozen.spendvault.parser.MoneyFlowSummary
import online.velozen.spendvault.ui.components.LocalPrimaryCurrency
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.viewmodel.AccountSummary
import online.velozen.spendvault.ui.viewmodel.AccountsViewModel
import online.velozen.spendvault.ui.viewmodel.BillsViewModel
import online.velozen.spendvault.ui.viewmodel.CreditCardSummary
import online.velozen.spendvault.ui.viewmodel.BudgetsViewModel
import online.velozen.spendvault.ui.viewmodel.DashboardViewModel
import online.velozen.spendvault.ui.viewmodel.DashboardUiState

/**
 * Finance home (SPEC §10 P0-e, direction "Night desk"): the month's spend as the headline with
 * its running line against last month, four figures, money that is not spending, card payments, bank
 * balances, quick links, upcoming bills, budget health and recent transactions. Review queue entry points are deliberately absent (deferred).
 */
@Composable
fun DashboardScreen(
    vm: DashboardViewModel,
    budgetVm: BudgetsViewModel,
    accountsVm: AccountsViewModel,
    billsVm: BillsViewModel,
    onTransactionClick: (TransactionEntity) -> Unit = {},
    onOpenBills: () -> Unit = {},
    onOpenSubscriptions: () -> Unit = {},
    onViewAll: () -> Unit = {},
    onOpenAccounts: () -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    onOpenCreditCards: () -> Unit = {},
    onOpenCard: (String) -> Unit = {},
    onOpenBudgets: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onOpenInsights: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val budgetState by budgetVm.state.collectAsStateWithLifecycle()
    val accounts by accountsVm.state.collectAsStateWithLifecycle()
    val bills by billsVm.state.collectAsStateWithLifecycle()
    val recap by vm.recap.collectAsStateWithLifecycle()
    val currency = LocalPrimaryCurrency.current

    // Derived lists are recomputed only when their source state changes, not on every recomposition.
    val banks = remember(accounts.bankAccounts) {
        accounts.bankAccounts.filter { it.hasActivity || it.effectiveBalanceMinor != null }
    }
    val cardSummary = remember(accounts.cards) { CreditCardSummary.from(accounts.cards) }
    val budgeted = remember(budgetState.rows) {
        budgetState.rows.filter { it.effectiveLimitMinor > 0 }
            .sortedByDescending { it.spentMinor.toFloat() / it.effectiveLimitMinor }
            .take(3)
    }
    val flows = remember(state.monthTxns, accounts.cards) {
        MoneyFlowSummary.of(state.monthTxns, accounts.cards.mapTo(HashSet()) { it.accountKey })
    }
    val upcoming = remember(bills.items) { bills.items.filter { it.daysUntil in 0..14 }.take(3) }

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
        // Header: pinned above the list so it stays put while the content scrolls.
        online.velozen.spendvault.ui.components.TabHeader(title = "Finance", onOpenSettings = onOpenSettings) {
            online.velozen.spendvault.ui.components.HeaderAction(
                Icons.Filled.Search, "Search transactions", onViewAll,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // SMS import / transaction-reading progress (shared with Messages)
            item { online.velozen.spendvault.ui.components.SyncStatusBanner() }

            // Month
            item {
                val idx = state.monthOptions.indexOf(state.selectedMonth)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    IconButton(
                        onClick = { state.monthOptions.getOrNull(idx + 1)?.let(vm::setMonth) },
                        enabled = idx >= 0 && idx + 1 < state.monthOptions.size,
                    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month", tint = if (idx >= 0 && idx + 1 < state.monthOptions.size) LL2.Text else LL2.TextMuted.copy(alpha = 0.35f)) }
                    Text(
                        Dates.label(state.selectedMonth),
                        color = LL2.Text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    IconButton(
                        onClick = { state.monthOptions.getOrNull(idx - 1)?.let(vm::setMonth) },
                        enabled = idx > 0,
                    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month", tint = if (idx > 0) LL2.Text else LL2.TextMuted.copy(alpha = 0.35f)) }
                }
            }

            item { SpendHeadline(state, currency) }

            item { MonthFigures(state, flows.cardSpendMinor, currency) }

            if (flows.hasUncounted) {
                item { UncountedPanel(flows, currency) }
            }

            // Credit cards: what is left to pay, soonest first
            if (cardSummary.tiles.isNotEmpty()) {
                item { HomeSectionHeader("Credit cards", "See all", onOpenCreditCards) }
                item { CardPaymentsPanel(cardSummary, currency, onOpenCard) }
            }

            // Bank accounts row
            if (banks.isNotEmpty()) {
                item { HomeSectionHeader("Bank accounts", "See all", onOpenAccounts) }
                item {
                    LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(banks, key = { it.accountKey }) { acct -> BankTile(acct, currency) { onOpenAccount(acct.accountKey) } }
                    }
                }
            }

            // Quick links 3×2: Transactions, Accounts, Budgets, Bills, Goals, Cards (Cards replaces Review)
            item {
                val links = listOf(
                    Triple("Transactions", Icons.AutoMirrored.Filled.ReceiptLong, onViewAll),
                    Triple("Accounts", Icons.Filled.AccountBalance, onOpenAccounts),
                    Triple("Budgets", Icons.Filled.PieChart, onOpenBudgets),
                    Triple("Bills", Icons.Filled.Event, onOpenBills),
                    Triple("Goals", Icons.Filled.Savings, onOpenGoals),
                    Triple("Cards", Icons.Filled.CreditCard, onOpenCreditCards),
                )
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    links.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (label, icon, onClick) ->
                                Column(
                                    Modifier.weight(1f).height(60.dp).clip(LL2.RadiusChip).background(LL2.Surface1)
                                        .clickable(onClick = onClick),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Icon(icon, contentDescription = null, tint = LL2.TextMuted, modifier = Modifier.size(20.dp))
                                    Text(label, color = LL2.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }

            // Upcoming bills
            if (upcoming.isNotEmpty()) {
                item { HomeSectionHeader("Upcoming bills", "Subscriptions", onOpenSubscriptions) }
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard).background(LL2.Surface1)
                            .clickable(onClick = onOpenBills),
                    ) {
                        upcoming.forEachIndexed { i, b ->
                            if (i > 0) HorizontalDivider(color = LL2.Outline)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(b.bill.counterparty, color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (b.daysUntil == 0L) "Due today" else "Due ${b.dueLabel} · in ${b.daysUntil}d",
                                        color = LL2.Warning,
                                        fontSize = 12.sp,
                                    )
                                }
                                Text(Money.whole(b.bill.typicalAmountMinor, currency), color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Budget health
            if (budgeted.isNotEmpty()) {
                item { HomeSectionHeader("Budget health", "See all", onOpenBudgets) }
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard).background(LL2.Surface1)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        budgeted.forEach { row ->
                            val pct = (row.spentMinor.toFloat() / row.effectiveLimitMinor).coerceAtLeast(0f)
                            val color = when {
                                pct >= 1f -> LL2.Debit
                                pct >= 0.8f -> LL2.Warning
                                else -> LL2.Primary
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${row.category.icon} ${row.category.name}", color = LL2.Text, fontSize = 13.sp)
                                    Text(
                                        "${Money.whole(row.spentMinor, currency)} of ${Money.whole(row.effectiveLimitMinor, currency)}",
                                        color = if (pct >= 0.8f) color else LL2.TextMuted,
                                        fontSize = 12.sp,
                                    )
                                }
                                ShareBar(pct, color)
                            }
                        }
                    }
                }
            }

            // Recent transactions
            item { HomeSectionHeader("Recent", "See all", onViewAll) }
            if (state.recent.isEmpty()) {
                item { Box(Modifier.padding(horizontal = 16.dp)) { EmptyHint("No transactions yet for ${state.monthLabel}.") } }
            } else {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard).background(LL2.Surface1),
                    ) {
                        state.recent.take(5).forEachIndexed { i, txn ->
                            if (i > 0) HorizontalDivider(color = LL2.Outline)
                            TransactionRow(
                                txn,
                                state.categories,
                                merchantEmojis = state.merchantEmojis,
                                onClick = { onTransactionClick(txn) },
                            )
                        }
                    }
                }
            }

            // AI recap (kept from the previous dashboard; gated by AI availability inside the card)
            item {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SmartInsightCard(recap, onGenerateRecap = vm::generateRecap, state = state)
                }
            }
        }
    }
}

/** The month's spend, how it compares with the same day last month, and its running line. */
@Composable
private fun SpendHeadline(state: DashboardUiState, currency: String) {
    val amount = Money.whole(state.spendMinor, currency)
    val month = Dates.monthName(state.selectedMonth)
    val previous = Dates.monthName(state.selectedMonth.minusMonths(1))
    val isCurrent = state.selectedMonth == java.time.YearMonth.now()
    val ahead = SpendCurve.aheadBy(state.spendCurve, state.previousSpendCurve)
    val comparison = ahead?.let {
        val than = if (isCurrent) "than by this day in $previous" else "than $previous"
        when {
            kotlin.math.abs(it) < 100 -> "Same as $previous"
            it < 0 -> "${Money.whole(-it, currency)} less $than"
            else -> "${Money.whole(it, currency)} more $than"
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            amount,
            color = LL2.Text,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            // Lakhs still fit on one line next to the page margins.
            fontSize = when {
                amount.length <= 8 -> 56.sp
                amount.length <= 10 -> 48.sp
                else -> 38.sp
            },
            letterSpacing = (-1.5).sp,
            maxLines = 1,
        )
        Text(if (isCurrent) "Spent this month" else "Spent in $month", color = LL2.TextMuted, fontSize = 14.sp)
        comparison?.let {
            Text(it, color = LL2.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if ((state.spendCurve.lastOrNull() ?: 0L) > 0 || (state.previousSpendCurve.lastOrNull() ?: 0L) > 0) {
            Spacer(Modifier.height(12.dp))
            SpendLineChart(
                current = state.spendCurve,
                previous = state.previousSpendCurve,
                days = state.selectedMonth.lengthOfMonth(),
                description = "Running spend in $month, $amount. " + (comparison ?: ""),
            )
            Row(
                Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChartKey(month, LL2.Primary, dashed = false)
                ChartKey(previous, LL2.Bar, dashed = true)
            }
        }
    }
}

@Composable
private fun ChartKey(label: String, color: Color, dashed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(if (dashed) 3 else 1) {
            Box(Modifier.width(if (dashed) 5.dp else 21.dp).height(2.dp).background(color))
        }
        Text(label, color = LL2.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 5.dp))
    }
}

/** Money in and what is left of it, then where the spend was paid from. */
@Composable
private fun MonthFigures(state: DashboardUiState, cardSpendMinor: Long, currency: String) {
    val left = state.incomeMinor - state.spendMinor
    Column(Modifier.padding(horizontal = 20.dp)) {
        HorizontalDivider(color = LL2.Outline)
        FigureRow {
            Figure("In", Money.whole(state.incomeMinor, currency), LL2.Credit, Modifier.weight(1f))
            if (left >= 0) Figure("Left", Money.whole(left, currency), LL2.Text, Modifier.weight(1f))
            else Figure("Spent beyond income", Money.whole(-left, currency), LL2.Text, Modifier.weight(1f))
        }
        HorizontalDivider(color = LL2.Outline)
        FigureRow {
            Figure("Credit cards", Money.whole(cardSpendMinor, currency), LL2.Text, Modifier.weight(1f))
            Figure("Bank & UPI", Money.whole((state.spendMinor - cardSpendMinor).coerceAtLeast(0L), currency), LL2.Text, Modifier.weight(1f))
        }
        HorizontalDivider(color = LL2.Outline)
    }
}

@Composable
private fun FigureRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), content = content)
}

@Composable
private fun Figure(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = LL2.TextMuted, fontSize = 13.sp, maxLines = 1)
        Text(value, color = color, fontFamily = JakartaSans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, maxLines = 1)
    }
}

/** Money that moved without being spent. */
@Composable
private fun UncountedPanel(flows: MoneyFlowSummary, currency: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard).background(LL2.Surface1).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Not counted as spending", color = LL2.TextMuted, fontSize = 13.sp)
        if (flows.movedMinor > 0) FlowRow("Moved between your accounts", flows.movedMinor, currency)
        if (flows.cardBillsPaidMinor > 0) FlowRow("Card bills paid", flows.cardBillsPaidMinor, currency)
        if (flows.investedMinor > 0) FlowRow("Invested", flows.investedMinor, currency)
    }
}

@Composable
private fun FlowRow(label: String, minor: Long, currency: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = LL2.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(Money.whole(minor, currency), color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CardPaymentsPanel(summary: CreditCardSummary, currency: String, onOpenCard: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard).background(LL2.Surface1)) {
        summary.tiles.take(4).forEachIndexed { i, tile ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = LL2.Outline)
            val due = dueLabel(tile)
            Row(
                Modifier.fillMaxWidth().clickable { onOpenCard(tile.accountKey) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BankChip(tile.displayName, BankBranding.forAccount(tile.accountKey, tile.topSender))
                Column(Modifier.weight(1f)) {
                    Text(
                        tile.displayName, color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(due.text, color = due.color, fontSize = 13.sp, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        Money.whole(tile.outstandingMinor, currency),
                        color = LL2.Text, fontFamily = JakartaSans, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    if (tile.unbilledMinor > 0) {
                        Text("+ ${Money.whole(tile.unbilledMinor, currency)} new", color = LL2.TextMuted, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Small brand-coloured initials square; the only place a bank's own colour appears. */
@Composable
internal fun BankChip(name: String, brand: online.velozen.spendvault.ui.theme.BankBrand, modifier: Modifier = Modifier) {
    val initials = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
    Box(
        modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(brand.primary),
        contentAlignment = Alignment.Center,
    ) { Text(initials, color = brand.onCard, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun HomeSectionHeader(title: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        if (action != null) {
            TextButton(onClick = onAction) { Text(action, color = LL2.Primary, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun BankTile(acct: AccountSummary, currency: String, onClick: () -> Unit) {
    val name = acct.customName ?: acct.detectedBankName ?: "Bank account"
    val balance = acct.effectiveBalanceMinor
    Column(
        Modifier.width(168.dp).clip(LL2.RadiusCard).background(LL2.Surface1).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BankChip(name, BankBranding.forAccount(acct.accountKey, acct.topSender))
            Column {
                Text(name, color = LL2.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Some banks mask to three digits; the line is always drawn so all tiles have one height.
                Text("ends " + acct.accountKey.filter(Char::isDigit).takeLast(4), color = LL2.TextMuted, fontSize = 12.sp, maxLines = 1)
            }
        }
        Column {
            Text(
                Money.whole(balance ?: acct.totalDebitMinor, currency),
                color = LL2.Text,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                maxLines = 1,
            )
            Text(if (balance != null) "Balance" else "Spent this month", color = LL2.TextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SmartInsightCard(
    recap: DashboardViewModel.RecapState,
    onGenerateRecap: () -> Unit,
    state: DashboardUiState
) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = LL2.RadiusCard, color = LL2.Surface1) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Smart insight", color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                
                // Show refresh button for AI recap when available
                if (recap is DashboardViewModel.RecapState.Ready || recap is DashboardViewModel.RecapState.Error) {
                    IconButton(onClick = onGenerateRecap, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Regenerate", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            
            Spacer(Modifier.height(12.dp))
            
            // Show AI recap content when available, otherwise show basic insights
            when (recap) {
                is DashboardViewModel.RecapState.Ready -> {
                    Text(
                        recap.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                is DashboardViewModel.RecapState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Generating AI insight…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is DashboardViewModel.RecapState.Error -> {
                    Column {
                        Text(
                            "Couldn't generate AI insight (${recap.message}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = SpendVaultTheme.colors.debit,
                        )
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = onGenerateRecap, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text("Retry", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                is DashboardViewModel.RecapState.Unavailable -> {
                    // Show basic insight when AI is unavailable
                    BasicInsight(state)
                }
                is DashboardViewModel.RecapState.NoData -> {
                    Text(
                        "Not enough transactions this month yet to generate insights.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is DashboardViewModel.RecapState.Idle -> {
                    Column {
                        BasicInsight(state)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onGenerateRecap, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text("Generate AI insight", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BasicInsight(state: DashboardUiState) {
    val hasIncome = state.incomeMinor > 0
    val insightText = when {
        !hasIncome -> "Import your SMS messages to unlock personalised spending insights."
        state.spendMinor == 0L -> "No spending recorded yet this month."
        else -> {
            val savingsRate = if (state.incomeMinor > 0) {
                ((state.incomeMinor - state.spendMinor) * 100L) / state.incomeMinor
            } else 0L
            when {
                savingsRate > 20 -> "Great job! You're saving ${savingsRate.toInt()}% of your income this month."
                savingsRate > 0 -> "You're saving ${savingsRate.toInt()}% of your income this month."
                savingsRate == 0L -> "Your spending matches your income this month."
                else -> "You spent more than came in this month."
            }
        }
    }
    Text(
        insightText,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        lineHeight = MaterialTheme.typography.bodyMedium.lineHeight,
    )
}

@Composable
fun EmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
    )
}
