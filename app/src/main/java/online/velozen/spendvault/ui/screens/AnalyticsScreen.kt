package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.ShareBar
import online.velozen.spendvault.ui.components.GroupedBarChart
import online.velozen.spendvault.ui.components.LocalPrimaryCurrency
import online.velozen.spendvault.ui.components.MonthDropdown
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.AnalyticsTab
import online.velozen.spendvault.ui.viewmodel.AnalyticsViewModel
import online.velozen.spendvault.ui.viewmodel.CategoryComparisonRow
import online.velozen.spendvault.ui.viewmodel.CategorySlice
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.components.TabHeader
import online.velozen.spendvault.ui.components.HeaderAction
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.background
import kotlin.math.absoluteValue

@Composable
fun AnalyticsScreen(
    vm: AnalyticsViewModel,
    onViewAllMerchants: () -> Unit = {},
    onMerchantClick: (String) -> Unit = {},
    onCategoryClick: (Long) -> Unit = {},
    onTransactionClick: (TransactionEntity) -> Unit = {},
    onSearch: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val anomalies by vm.anomalies.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
    TabHeader(title = "Insights", onOpenSettings = onOpenSettings) {
        HeaderAction(Icons.Filled.Search, "Search transactions", onSearch)
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // ── Tab selector ─────────────────────────────────────────────────────
        item {
            AnalyticsTabRow(
                activeTab = state.activeTab,
                onTabSelected = vm::setTab,
            )
        }

        if (state.activeTab == AnalyticsTab.Spend) {
            // ── Where it went ────────────────────────────────────────────────
            item {
                Surface(modifier = Modifier.fillMaxWidth(), shape = LL2.RadiusCard, color = LL2.Surface1) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Where it went", fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = LL2.Text)
                            MonthDropdown(state.selectedMonth, state.monthOptions, vm::setMonth)
                        }
                        Spacer(Modifier.height(12.dp))
                        if (state.slices.isEmpty()) {
                            Text("No spending recorded yet.", style = MaterialTheme.typography.bodyMedium, color = LL2.TextMuted)
                        } else {
                            SliceBars(state.slices, state.currency, onCategoryClick)
                        }
                    }
                }
            }

            // ── Cash Flow chart (Main chart card) ────────────────────────────
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        // Section label
                        Text(
                            "Six months",
                            fontFamily = JakartaSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = LL2.Text,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Spent and received",
                            style = MaterialTheme.typography.bodySmall,
                            color = LL2.TextMuted,
                        )
                        Spacer(Modifier.height(12.dp))
                        // Legend row
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            LegendDot(color = LL2.Primary, label = "Spent")
                            LegendDot(color = LL2.Bar, label = "Received")
                        }
                        Spacer(Modifier.height(16.dp))
                        // Grouped bar chart
                        GroupedBarChart(
                            labels = state.months.map { it.label },
                            series1 = state.months.map { it.debitMinor.toFloat() },
                            series2 = state.months.map { it.creditMinor.toFloat() },
                            color1 = LL2.Primary,
                            color2 = LL2.Bar,
                            modifier = Modifier.fillMaxWidth(),
                            height = 180.dp,
                            series1Label = "Spent",
                            series2Label = "Received",
                            formatValue = { Money.format(it.toLong(), state.currency) },
                        )
                        Spacer(Modifier.height(8.dp))
                        // Month labels
                        Row(Modifier.fillMaxWidth()) {
                            state.months.forEach { m ->
                                Text(
                                    m.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LL2.TextMuted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // ── Unusual activity (Premium) ──────────────────────────────────────
            if (anomalies.isNotEmpty()) {
                item { UnusualActivityCard(anomalies, state.currency, onTransactionClick) }
            }

            // ── Month-over-month comparison (issue #15) ───────────────────────
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    "Compare months",
                                    fontFamily = JakartaSans,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    color = LL2.Text,
                                )
                                Text(
                                    "See where spending changed by category",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LL2.TextMuted,
                                )
                            }
                            Switch(checked = state.compareMode, onCheckedChange = vm::setCompareMode)
                        }
                        if (state.compareMode) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("From", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted)
                                    MonthDropdown(state.compareMonthA, state.monthOptions, vm::setCompareMonthA)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("To", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted)
                                    MonthDropdown(state.compareMonthB, state.monthOptions, vm::setCompareMonthB)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            ComparisonTable(
                                rows = state.comparisonRows,
                                currency = state.currency,
                                onCategoryClick = onCategoryClick,
                            )
                        }
                    }
                }
            }

            // ── Top Merchants ─────────────────────────────────────────────────
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Top merchants",
                                fontFamily = JakartaSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = LL2.Text,
                            )
                            TextButton(onClick = onViewAllMerchants) {
                                Text(
                                    "See all",
                                    color = LL2.Primary,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        if (state.topMerchants.isEmpty()) {
                            Text(
                                "No merchants yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LL2.TextMuted,
                            )
                        } else {
                            state.topMerchants.forEachIndexed { i, merchant ->
                                if (i > 0) HorizontalDivider(color = LL2.Outline)
                                Row(
                                    Modifier.fillMaxWidth().clickable { onMerchantClick(merchant.name) }.padding(vertical = 13.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        merchant.name, color = LL2.Text, fontSize = 15.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                    )
                                    Text(Money.whole(merchant.amountMinor, state.currency), color = LL2.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // ── Income tab ────────────────────────────────────────────────────

            // 6-month income bar chart
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column {
                                Text(
                                    "Income",
                                    fontFamily = JakartaSans,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                    color = LL2.Text,
                                )
                                Text(
                                    "Last 6 months",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LL2.TextMuted,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "Total",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LL2.TextMuted,
                                )
                                val totalIncome = state.months.sumOf { it.creditMinor }
                                Text(
                                    Money.whole(totalIncome, state.currency),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = SpendVaultTheme.colors.credit,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        GroupedBarChart(
                            labels = state.months.map { it.label },
                            series1 = state.months.map { it.creditMinor.toFloat() },
                            series2 = emptyList(),
                            color1 = SpendVaultTheme.colors.credit,
                            color2 = Color.Transparent,
                            modifier = Modifier.fillMaxWidth(),
                            height = 160.dp,
                            series1Label = "Income",
                            series2Label = "",
                            formatValue = { Money.format(it.toLong(), state.currency) },
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            state.months.forEach { m ->
                                Text(
                                    m.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LL2.TextMuted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            LegendDot(color = SpendVaultTheme.colors.credit, label = "Income")
                        }
                    }
                }
            }

            // Income sources
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Income sources",
                                fontFamily = JakartaSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = LL2.Text,
                            )
                            MonthDropdown(state.selectedMonth, state.monthOptions, vm::setMonth)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (state.incomeSlices.isEmpty()) {
                            Text(
                                "No income recorded for ${Dates.label(state.selectedMonth)}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LL2.TextMuted,
                            )
                        } else {
                            SliceBars(state.incomeSlices, state.currency)
                        }
                    }
                }
            }

            // Savings rate per month
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = LL2.RadiusCard,
                    color = LL2.Surface1,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Savings rate",
                            fontFamily = JakartaSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = LL2.Text,
                        )
                        Spacer(Modifier.height(12.dp))
                        if (state.months.all { it.creditMinor == 0L }) {
                            Text(
                                "No income data to compute savings rate.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LL2.TextMuted,
                            )
                        } else {
                            Column {
                                state.months.zip(state.monthlySavingsRates).forEachIndexed { i, (month, rate) ->
                                    SavingsRateRow(
                                        month = month.label,
                                        incomeMinor = month.creditMinor,
                                        spendMinor = month.debitMinor,
                                        savingsRate = rate,
                                        currency = state.currency,
                                    )
                                    if (i < state.months.size - 1) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 0.dp),
                                            color = LL2.Outline,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
    }
}

// ── Tab row ──────────────────────────────────────────────────────────────────

@Composable
private fun AnalyticsTabRow(
    activeTab: AnalyticsTab,
    onTabSelected: (AnalyticsTab) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = LL2.RadiusChip,
        color = LL2.Surface1,
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AnalyticsTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onTabSelected(tab) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) LL2.Primary else Color.Transparent,
                ) {
                    Text(
                        text = tab.name,
                        modifier = Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) LL2.OnPrimary else LL2.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ── Income tab sub-components ────────────────────────────────────────────────

/** Categories by amount as bars over one scale; the largest carries the accent, the rest stay quiet. */
@Composable
private fun SliceBars(slices: List<CategorySlice>, currency: String, onClick: ((Long) -> Unit)? = null) {
    val sorted = slices.sortedByDescending { it.amountMinor }
    val max = sorted.first().amountMinor.coerceAtLeast(1L)
    val total = sorted.sumOf { it.amountMinor }.coerceAtLeast(1L)
    Column {
        sorted.forEachIndexed { i, slice ->
            val id = slice.categoryId
            Column(
                Modifier.fillMaxWidth()
                    .then(if (id != null && onClick != null) Modifier.clickable { onClick(id) } else Modifier)
                    .padding(vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        slice.name, color = LL2.Text, fontSize = 14.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Text("${slice.amountMinor * 100 / total}%", color = LL2.TextMuted, fontSize = 13.sp)
                    Text(Money.whole(slice.amountMinor, currency), color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                ShareBar(slice.amountMinor.toFloat() / max, if (i == 0) LL2.Primary else LL2.Bar, height = 8.dp)
            }
        }
    }
}

@Composable
private fun SavingsRateRow(
    month: String,
    incomeMinor: Long,
    spendMinor: Long,
    savingsRate: Float,
    currency: String,
) {
    val hasIncome = incomeMinor > 0L
    val rateColor = when {
        !hasIncome -> LL2.TextMuted
        savingsRate >= 20f -> SpendVaultTheme.colors.credit
        savingsRate >= 0f -> LL2.Text
        else -> SpendVaultTheme.colors.debit
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            month,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = LL2.Text,
            modifier = Modifier.width(40.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (hasIncome) {
                Text(
                    "In ${Money.whole(incomeMinor, currency)} · Spent ${Money.whole(spendMinor, currency)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LL2.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text("No income", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (hasIncome) "${if (savingsRate >= 0) "+" else ""}${savingsRate.toInt()}%" else "—",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = rateColor,
        )
    }
}

// ── Month-over-month comparison table (issue #15) ────────────────────────────

@Composable
private fun ComparisonTable(
    rows: List<CategoryComparisonRow>,
    currency: String,
    onCategoryClick: (Long) -> Unit,
) {
    if (rows.isEmpty()) {
        Text(
            "No spending in either month.",
            style = MaterialTheme.typography.bodyMedium,
            color = LL2.TextMuted,
        )
        return
    }
    Column {
        // Header row.
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("Category", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted, modifier = Modifier.weight(1.4f))
            Text("From", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            Text("To", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            Text("Δ", style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(1.1f))
        }
        HorizontalDivider(color = LL2.Outline)
        rows.forEach { row ->
            ComparisonRow(row, currency, onCategoryClick)
            HorizontalDivider(color = LL2.Outline)
        }
    }
}

@Composable
private fun ComparisonRow(
    row: CategoryComparisonRow,
    currency: String,
    onCategoryClick: (Long) -> Unit,
) {
    // Spending less is good news, so it is green; more stays plain ink.
    val deltaColor = when {
        row.deltaMinor < 0 -> SpendVaultTheme.colors.credit
        row.deltaMinor > 0 -> LL2.Text
        else -> LL2.TextMuted
    }
    val deltaPrefix = if (row.deltaMinor > 0) "+" else ""
    val pctText = row.deltaPercent?.let { " (${if (it >= 0) "+" else ""}${it.toInt()}%)" }
        ?: if (row.amountBMinor > 0) " (new)" else ""
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(row.categoryId?.let { id -> Modifier.clickable { onCategoryClick(id) } } ?: Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1.4f), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = row.color, modifier = Modifier.size(8.dp)) {}
            Spacer(Modifier.width(6.dp))
            Text(
                row.name,
                style = MaterialTheme.typography.bodySmall,
                color = LL2.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            Money.whole(row.amountAMinor, currency),
            style = MaterialTheme.typography.bodySmall,
            color = LL2.TextMuted,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Text(
            Money.whole(row.amountBMinor, currency),
            style = MaterialTheme.typography.bodySmall,
            color = LL2.Text,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$deltaPrefix${Money.whole(row.deltaMinor, currency)}$pctText",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = deltaColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.1f),
        )
    }
}

// ── Unusual activity (Premium) ───────────────────────────────────────────────

@Composable
private fun UnusualActivityCard(
    rows: List<AnalyticsViewModel.AnomalyRow>,
    currency: String,
    onTransactionClick: (TransactionEntity) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = LL2.RadiusCard,
        color = LL2.Surface1,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = LL2.Warning, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Unusual activity", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LL2.Warning)
            }
            Spacer(Modifier.height(4.dp))
            rows.forEachIndexed { i, row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onTransactionClick(row.txn) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(row.txn.counterparty, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LL2.Text)
                        Text(row.score.reason, style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        Money.format(row.txn.amountBaseMinor, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = LL2.Text,
                    )
                }
                if (i < rows.size - 1) {
                    HorizontalDivider(color = online.velozen.spendvault.ui.theme.LL2.Outline)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = color, modifier = Modifier.size(10.dp)) {}
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = LL2.TextMuted)
    }
}
