package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.GlassCard
import online.velozen.spendvault.ui.components.ProChip
import online.velozen.spendvault.ui.components.ProProgressBar
import online.velozen.spendvault.ui.components.TransactionRow
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Money
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.text.style.TextOverflow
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
 * Finance home (SPEC §10 P0-e, design artboard "FinanceHome"): month switcher, simplified net card
 * (total + In/Out), bank-account and credit-card tile rows, quick links, upcoming bills, budget
 * health and recent transactions. Review queue entry points are deliberately absent (deferred).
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
    val upcoming = remember(bills.items) { bills.items.filter { it.daysUntil in 0..14 }.take(3) }

    Column(Modifier.fillMaxSize().background(LL2.Bg).statusBarsPadding()) {
        // Header: pinned above the list so it stays put while the content scrolls.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Finance",
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 26.sp,
                color = LL2.Text,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onOpenInsights) {
                Icon(Icons.Filled.Insights, contentDescription = "Insights", tint = LL2.Text)
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = LL2.Text)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // SMS import / transaction-reading progress (shared with Messages)
            item { online.velozen.spendvault.ui.components.SyncStatusBanner() }

            // Month switcher
            item {
                val idx = state.monthOptions.indexOf(state.selectedMonth)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = { state.monthOptions.getOrNull(idx + 1)?.let(vm::setMonth) },
                        enabled = idx >= 0 && idx + 1 < state.monthOptions.size,
                    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month", tint = LL2.Text) }
                    Text(
                        Dates.label(state.selectedMonth),
                        color = LL2.Text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(LL2.Surface1)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    IconButton(
                        onClick = { state.monthOptions.getOrNull(idx - 1)?.let(vm::setMonth) },
                        enabled = idx > 0,
                    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month", tint = LL2.Text) }
                }
            }

            // Net card: total + In (green) / Out (red)
            item {
                val net = state.incomeMinor - state.spendMinor
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(LL2.RadiusCard)
                        .background(LL2.Surface1).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Net this month", color = LL2.TextMuted, fontSize = 13.sp)
                    Text(
                        signed(net, currency),
                        fontFamily = JakartaSans,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 34.sp,
                        color = if (net >= 0) LL2.Credit else LL2.Debit,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Text("In ${Money.format(state.incomeMinor, currency)}", color = LL2.Credit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Out ${Money.format(state.spendMinor, currency)}", color = LL2.Debit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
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

            // Credit cards row
            if (cardSummary.tiles.isNotEmpty()) {
                item { HomeSectionHeader("Credit cards", "See all", onOpenCreditCards) }
                item {
                    LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(cardSummary.tiles, key = { it.accountKey }) { tile ->
                            CreditCardTileView(
                                tile,
                                currency,
                                Modifier.width(168.dp).height(128.dp),
                                compact = true,
                            ) { onOpenCard(tile.accountKey) }
                        }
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
                                    Icon(icon, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(20.dp))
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
                                Text("− " + Money.format(b.bill.typicalAmountMinor, currency), color = LL2.Debit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
                                        "${Money.format(row.spentMinor, currency)} / ${Money.format(row.effectiveLimitMinor, currency)}",
                                        color = if (pct >= 0.8f) color else LL2.TextMuted,
                                        fontSize = 12.sp,
                                    )
                                }
                                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(LL2.Surface2)) {
                                    Box(
                                        Modifier.fillMaxWidth(pct.coerceAtMost(1f)).height(6.dp)
                                            .clip(RoundedCornerShape(50)).background(color),
                                    )
                                }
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

private fun signed(minor: Long, currency: String): String =
    (if (minor < 0) "− " else "+ ") + Money.format(kotlin.math.abs(minor), currency)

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
    val brand = BankBranding.forAccount(acct.accountKey, acct.topSender)
    val name = acct.customName ?: acct.detectedBankName ?: acct.accountKey
    val initials = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
    Column(
        Modifier.width(152.dp).clip(LL2.RadiusCard).background(LL2.Surface1).clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(brand.primary, brand.secondary))),
                contentAlignment = Alignment.Center,
            ) { Text(initials, color = brand.onCard, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            Column {
                Text(name, color = LL2.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                CreditCardSummary.maskOf(acct.accountKey)?.let { Text("•• $it", color = LL2.TextMuted, fontSize = 11.sp) }
            }
        }
        val balance = acct.effectiveBalanceMinor
        Text(
            balance?.let { Money.format(it, currency) } ?: "− " + Money.format(acct.totalDebitMinor, currency),
            color = if (balance != null) LL2.Text else LL2.Debit,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 18.sp,
            maxLines = 1,
        )
        Text(
            if (balance != null) "Balance" else "Spent this month",
            color = LL2.TextMuted,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun SmartInsightCard(
    recap: DashboardViewModel.RecapState,
    onGenerateRecap: () -> Unit,
    state: DashboardUiState
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Left accent bar (4dp wide)
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(40.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(12.dp))
                    // 40dp icon container
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "Smart Insight",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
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
        state.spendMinor == 0L -> "No spending recorded yet this month. Tap the bell to review pending SMS."
        else -> {
            val savingsRate = if (state.incomeMinor > 0) {
                ((state.incomeMinor - state.spendMinor) * 100L) / state.incomeMinor
            } else 0L
            when {
                savingsRate > 20 -> "Great job! You're saving ${savingsRate.toInt()}% of your income this month."
                savingsRate > 0 -> "You're saving ${savingsRate.toInt()}% of your income this month."
                else -> "Your spending matches your income this month. Consider reviewing your expenses."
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
