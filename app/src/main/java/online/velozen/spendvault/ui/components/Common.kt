package online.velozen.spendvault.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import java.time.YearMonth

/**
 * The user's resolved primary currency (override or device-locale auto-detect), provided once at
 * the [online.velozen.spendvault.ui.nav.SpendLensRoot] and read by [TransactionRow] to decide whether to
 * show the original-currency amount alongside the converted one. Falls back to "INR" only if
 * nothing provides it (e.g. a `@Preview`).
 */
val LocalPrimaryCurrency = staticCompositionLocalOf { "INR" }

// ---------------------------------------------------------------------------
// Glass card — surface with subtle border, the base panel for all new screens
// ---------------------------------------------------------------------------

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ProGlassCard(modifier = modifier, content = content)
}

// Keep for backward compat — maps to GlassCard
@Composable
fun ElevatedSurfaceCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    GlassCard(modifier, content)
}

// ---------------------------------------------------------------------------
// Transaction row — redesigned to match Luminous Ledger history screen
// ---------------------------------------------------------------------------

@Composable
fun TransactionRow(
    txn: TransactionEntity,
    categories: Map<Long, CategoryEntity>,
    modifier: Modifier = Modifier,
    merchantEmojis: Map<String, String> = emptyMap(),
    onClick: (() -> Unit)? = null,
) {
    val category = txn.categoryId?.let { categories[it] }
    val logoEmoji = merchantEmojis[txn.counterparty] ?: category?.icon ?: "💳"
    val isDebit = txn.direction == "DEBIT"
    val primaryCurrency = LocalPrimaryCurrency.current
    val amountAlpha = if (txn.excludedFromExpense) 0.4f else 1f
    val amountColor = if (isDebit) SpendVaultTheme.colors.debit else SpendVaultTheme.colors.credit

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Icon circle
        // LL2: 44dp tile tinted red (debit) / green (credit) so direction never relies on colour alone
        // — the amount also carries a sign (SPEC §7).
        val iconBg = if (isDebit) online.velozen.spendvault.ui.theme.LL2.DebitBg else online.velozen.spendvault.ui.theme.LL2.CreditBg
        val iconBorder = Color.Transparent

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = iconBg,
            border = BorderStroke(1.dp, iconBorder),
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(logoEmoji, style = MaterialTheme.typography.titleMedium)
            }
        }

        // Text content
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    txn.counterparty,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!txn.note.isNullOrBlank()) Text("  📝", style = MaterialTheme.typography.labelMedium)
                if (!txn.receiptUri.isNullOrBlank()) Text("  📎", style = MaterialTheme.typography.labelMedium)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (category != null) {
                    val chipColor = if (isDebit)
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    else
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    val chipTextColor = if (isDebit)
                        MaterialTheme.colorScheme.onSurfaceVariant
                    else
                        MaterialTheme.colorScheme.primary
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = chipColor,
                        border = BorderStroke(1.dp, online.velozen.spendvault.ui.theme.LL2.Outline),
                    ) {
                        Text(
                            category.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = chipTextColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (txn.channel == online.velozen.spendvault.data.db.TransactionChannel.MANUAL) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f)),
                    ) {
                        Text(
                            "✍ Manual",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    Dates.day(txn.occurredAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        }

        // Amount column
        Column(horizontalAlignment = Alignment.End) {
            Text(
                (if (isDebit) "− " else "+ ") + Money.format(txn.amountMinor, txn.currency),
                style = MaterialTheme.typography.bodyLarge,
                color = amountColor.copy(alpha = amountAlpha),
                fontWeight = FontWeight.SemiBold,
            )
            if (txn.currency != primaryCurrency && txn.amountBaseMinor > 0) {
                Text(
                    "≈ ${Money.format(txn.amountBaseMinor, primaryCurrency)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                txn.excludedFromExpense -> TinyBadge(
                    "excluded",
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
                txn.dupGroupId != null && !txn.userVerified -> TinyBadge(
                    "duplicate?",
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun TinyBadge(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// Helpers reused across screens
// ---------------------------------------------------------------------------

@Composable
fun SummaryStat(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, color = accent, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        trailing()
    }
}

@Composable
fun LegendDot(color: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(
            "  $label",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(end = 8.dp).fillMaxWidth(0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Merchant text field with type-ahead. As the user types, [suggestions] containing the text are
 * offered in a floating dropdown; picking one calls [onPick] with the chosen name (caller then
 * auto-fills category/expense). [onPick] is also fired when the typed text exactly matches a known
 * merchant.
 *
 * Uses a plain [Box] + [DropdownMenu] with [PopupProperties.focusable] = false so the suggestion
 * overlay never hijacks the TextField's focus or triggers layout animations on the TextField itself.
 */
@Composable
fun MerchantSuggestField(
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Description / merchant",
    singleLine: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val filtered = remember(value, suggestions) {
        if (value.isBlank()) emptyList()
        else suggestions.filter {
            it.contains(value, ignoreCase = true) && !it.equals(value, ignoreCase = true)
        }.take(6)
    }
    Box(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { typed ->
                onValueChange(typed)
                expanded = true
                // Exact match while typing → treat like a pick so the form auto-fills.
                suggestions.firstOrNull { it.equals(typed.trim(), ignoreCase = true) }?.let(onPick)
            },
            label = { Text(label) },
            singleLine = singleLine,
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = expanded && filtered.isNotEmpty(),
            onDismissRequest = { expanded = false },
            // focusable = false keeps the TextField focused while the suggestion list is visible,
            // preventing the dropdown from stealing focus and causing TextField layout redraws.
            properties = PopupProperties(focusable = false),
        ) {
            filtered.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        onValueChange(name)
                        onPick(name)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
fun MonthDropdown(selected: YearMonth, options: List<YearMonth>, onSelect: (YearMonth) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, online.velozen.spendvault.ui.theme.LL2.Outline),
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Dates.label(selected), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { ym ->
                DropdownMenuItem(
                    text = { Text(Dates.label(ym)) },
                    onClick = { onSelect(ym); expanded = false },
                )
            }
        }
    }
}
