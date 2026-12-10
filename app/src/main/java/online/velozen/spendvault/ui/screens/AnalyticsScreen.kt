package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.DonutChart
import online.velozen.spendvault.ui.components.GlassCard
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
import kotlin.math.absoluteValue

@Composable
fun AnalyticsScreen(
    vm: AnalyticsViewModel,
    onViewAllMerchants: () -> Unit = {},
    onMerchantClick: (String) -> Unit = {},
    onCategoryClick: (Long) -> Unit = {},
    onTransactionClick: (TransactionEntity) -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val anomalies by vm.anomalies.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { Spacer(Modifier.height(8.dp)) }

        // ── Header ───────────────────────────────────────────────────────────
        item {
            Column {
                Text(
                    "Financial Insights",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Analyze your cash flow and spending patterns.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ── Tab selector ─────────────────────────────────────────────────────
        item {
            AnalyticsTabRow(
                activeTab = state.activeTab,
                onTabSelected = vm::setTab,
            )
        }

        if (state.activeTab == AnalyticsTab.Spend) {
            // ── Cash Flow chart (Main chart card) ────────────────────────────
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        // Section label
                        Text(
                            "LAST 6 MONTHS",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.5.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Spent vs Received",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        // Legend row
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            LegendDot(color = MaterialTheme.colorScheme.primary, label = "Spent")
                            LegendDot(color = MaterialTheme.colorScheme.secondary, label = "Received")
                        }
                        Spacer(Modifier.height(16.dp))
                        // Grouped bar chart
                        GroupedBarChart(
                            labels = state.months.map { it.label },
                            series1 = state.months.map { it.debitMinor.toFloat() },
                            series2 = state.months.map { it.creditMinor.toFloat() },
                            color1 = MaterialTheme.colorScheme.primary,
                            color2 = MaterialTheme.colorScheme.secondary,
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
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // ── Category Breakdown Card ──────────────────────────────────────
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Section label
                        Text(
                            "CATEGORY BREAKDOWN",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                Dates.label(state.selectedMonth),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MonthDropdown(state.selectedMonth, state.monthOptions, vm::setMonth)
                        }
                        Spacer(Modifier.height(16.dp))

                        if (state.slices.isEmpty()) {
                            Text(
                                "No spending recorded yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val totalSpend = state.slices.sumOf { it.amountMinor }
                            // Donut chart with total in center
                            DonutChart(
                                values = state.slices.map { it.amountMinor.toFloat() },
                                colors = state.slices.map { it.color },
                                diameter = 160.dp,
                                strokeWidth = 28.dp,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        Money.format(totalSpend, state.currency),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        "total",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(20.dp))
                            // Legend items
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                state.slices.sortedByDescending { it.amountMinor }.forEach { slice ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                slice.categoryId?.let { id ->
                                                    Modifier.clickable { onCategoryClick(id) }
                                                } ?: Modifier
                                            ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = slice.color,
                                            modifier = Modifier.size(10.dp),
                                        ) {}
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            slice.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            Money.format(slice.amountMinor, state.currency),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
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
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    "COMPARE MONTHS",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    letterSpacing = 1.5.sp,
                                )
                                Text(
                                    "See where spending changed by category",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    Text("From", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    MonthDropdown(state.compareMonthA, state.monthOptions, vm::setCompareMonthA)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("To", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "TOP MERCHANTS",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                letterSpacing = 1.5.sp,
                            )
                            TextButton(onClick = onViewAllMerchants) {
                                Text(
                                    "View All",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        if (state.topMerchants.isEmpty()) {
                            Text(
                                "No merchants yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            // Merchant cards in a 2-column grid
                            val merchantChunks = state.topMerchants.chunked(2)
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                merchantChunks.forEach { pair ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        pair.forEach { merchant ->
                                            MerchantCard(
                                                merchant = merchant,
                                                currency = state.currency,
                                                modifier = Modifier.weight(1f),
                                                onClick = { onMerchantClick(merchant.name) },
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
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
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column {
                                Text(
                                    "INCOME",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    letterSpacing = 1.5.sp,
                                )
                                Text(
                                    "Last 6 months",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "TOTAL INCOME",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    letterSpacing = 0.5.sp,
                                )
                                val totalIncome = state.months.sumOf { it.creditMinor }
                                Text(
                                    Money.format(totalIncome, state.currency),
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
                            series2 = state.months.map { 0f },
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
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

            // Income sources donut chart + breakdown
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "INCOME SOURCES",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                letterSpacing = 1.5.sp,
                            )
                            MonthDropdown(state.selectedMonth, state.monthOptions, vm::setMonth)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (state.incomeSlices.isEmpty()) {
                            Text(
                                "No income recorded for ${Dates.label(state.selectedMonth)}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val totalIncome = state.incomeSlices.sumOf { it.amountMinor }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DonutChart(
                                    values = state.incomeSlices.map { it.amountMinor.toFloat() },
                                    colors = state.incomeSlices.map { it.color },
                                    diameter = 140.dp,
                                    strokeWidth = 24.dp,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            Money.format(totalIncome, state.currency),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center,
                                        )
                                        Text(
                                            "total",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    state.incomeSlices.take(5).forEach { slice ->
                                        val pct = if (totalIncome > 0) (slice.amountMinor * 100f / totalIncome) else 0f
                                        IncomeSourceRow(slice, pct, state.currency)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Savings rate per month
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "SAVINGS RATE",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.5.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        if (state.months.all { it.creditMinor == 0L }) {
                            Text(
                                "No income data to compute savings rate.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f),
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

// ── Tab row ──────────────────────────────────────────────────────────────────

@Composable
private fun AnalyticsTabRow(
    activeTab: AnalyticsTab,
    onTabSelected: (AnalyticsTab) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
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
                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                ) {
                    Text(
                        text = tab.name,
                        modifier = Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ── Income tab sub-components ────────────────────────────────────────────────

@Composable
private fun IncomeSourceRow(slice: CategorySlice, percentage: Float, currency: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(shape = CircleShape, color = slice.color, modifier = Modifier.size(8.dp)) {}
        Text(
            slice.name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${percentage.toInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        !hasIncome -> MaterialTheme.colorScheme.onSurfaceVariant
        savingsRate >= 20f -> SpendVaultTheme.colors.credit
        savingsRate >= 0f -> MaterialTheme.colorScheme.onSurface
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
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(40.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (hasIncome) {
                Text(
                    "Income ${Money.format(incomeMinor, currency)}  ·  Spend ${Money.format(spendMinor, currency)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text("No income", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

// ── Merchant card (grid layout) ──────────────────────────────────────────────

@Composable
private fun MerchantCard(
    merchant: CategorySlice,
    currency: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
        ) {
            // Merchant icon
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = merchant.color.copy(alpha = 0.15f),
                border = BorderStroke(0.5.dp, merchant.color.copy(alpha = 0.2f)),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("🏪", style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.height(10.dp))
            // Merchant name
            Text(
                merchant.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            // Category label
            Text(
Money.format(merchant.amountMinor, currency),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column {
        // Header row.
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("Category", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.4f))
            Text("From", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            Text("To", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            Text("Δ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1.1f))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f))
        rows.forEach { row ->
            ComparisonRow(row, currency, onCategoryClick)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f))
        }
    }
}

@Composable
private fun ComparisonRow(
    row: CategoryComparisonRow,
    currency: String,
    onCategoryClick: (Long) -> Unit,
) {
    // Spending going down is good → green; going up → red. Zero delta is neutral.
    val deltaColor = when {
        row.deltaMinor < 0 -> SpendVaultTheme.colors.credit
        row.deltaMinor > 0 -> SpendVaultTheme.colors.debit
        else -> MaterialTheme.colorScheme.onSurfaceVariant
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
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            Money.format(row.amountAMinor, currency),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Text(
            Money.format(row.amountBMinor, currency),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$deltaPrefix${Money.format(row.deltaMinor, currency)}$pctText",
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
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, SpendVaultTheme.colors.debit.copy(alpha = 0.2f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = SpendVaultTheme.colors.debit, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("UNUSUAL ACTIVITY", style = MaterialTheme.typography.labelSmall, color = SpendVaultTheme.colors.debit, letterSpacing = 0.8.sp)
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
                        Text(row.txn.counterparty, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Text(row.score.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        Money.format(row.txn.amountBaseMinor, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = SpendVaultTheme.colors.debit,
                    )
                }
                if (i < rows.size - 1) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.05f))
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
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
