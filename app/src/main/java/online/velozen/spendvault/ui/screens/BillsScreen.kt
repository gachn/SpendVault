package online.velozen.spendvault.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.parser.BillCadence
import online.velozen.spendvault.parser.BillStatus
import online.velozen.spendvault.ui.components.ElevatedSurfaceCard
import online.velozen.spendvault.ui.components.SectionHeader
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.BillItem
import online.velozen.spendvault.ui.viewmodel.BillsViewModel

@Composable
fun BillsScreen(vm: BillsViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Refresh detection when the screen opens so newly-imported transactions surface bills.
    LaunchedEffect(Unit) { vm.rescan() }
    var showStopped by rememberSaveable { mutableStateOf(false) }
    val nothing = state.items.isEmpty() && state.overdue.isEmpty() && state.stopped.isEmpty()

    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            OutlinedButton(onClick = { vm.rescan() }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("🔄 Re-scan for recurring bills")
            }
        }
        if (nothing) {
            item {
                EmptyHint(
                    "No recurring bills detected yet. SpendLens looks for charges of the same amount " +
                        "repeating on a schedule — rent, Wi-Fi, subscriptions, insurance, EMIs. They show " +
                        "up after 2–3 payments.",
                )
            }
        }
        if (state.monthlyTotalMinor > 0) {
            item { CommittedCard(state.monthlyTotalMinor, state.items.size + state.overdue.size, state.currency) }
        }
        if (state.overdue.isNotEmpty()) {
            item { SectionHeader("Payment not seen yet") }
            items(state.overdue, key = { it.bill.id }) { item ->
                BillCard(item, state.currency, { vm.setReminder(item.bill.id, it) }, { vm.dismiss(item.bill.id) })
            }
        }
        if (state.items.isNotEmpty()) {
            item { SectionHeader("Upcoming") }
            items(state.items, key = { it.bill.id }) { item ->
                BillCard(item, state.currency, { vm.setReminder(item.bill.id, it) }, { vm.dismiss(item.bill.id) })
            }
        }
        if (state.stopped.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { showStopped = !showStopped }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Stopped (${state.stopped.size}) · no reminders",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(if (showStopped) "Hide" else "Show", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (showStopped) {
                items(state.stopped, key = { it.bill.id }) { item ->
                    BillCard(item, state.currency, onToggleReminder = null, onDismiss = { vm.dismiss(item.bill.id) })
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun CommittedCard(totalMinor: Long, count: Int, currency: String) {
    ElevatedSurfaceCard {
        Column {
            Text(
                "FIXED COMMITMENTS / MONTH",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(Money.format(totalMinor, currency), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "across $count active bill${if (count == 1) "" else "s"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun cadenceLabel(c: BillCadence): String = when (c) {
    BillCadence.WEEKLY -> "Weekly"
    BillCadence.MONTHLY -> "Monthly"
    BillCadence.QUARTERLY -> "Quarterly"
    BillCadence.HALF_YEARLY -> "Every 6 months"
    BillCadence.YEARLY -> "Yearly"
}

internal fun billAmount(item: BillItem, currency: String): String =
    (if (item.bill.fixedAmount) "" else "~") + Money.format(item.bill.typicalAmountMinor, currency)

/** @param onToggleReminder null hides the reminder switch (stopped bills never remind). */
@Composable
private fun BillCard(
    item: BillItem,
    currency: String,
    onToggleReminder: ((Boolean) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val due = item.daysUntil
    val statusText = when (item.status) {
        BillStatus.ACTIVE -> when {
            due <= 0L -> "Due today"
            due == 1L -> "Due tomorrow"
            else -> "Due ${item.dueLabel} · in $due days"
        }
        BillStatus.OVERDUE -> "Was due ${item.dueLabel} · payment not seen"
        BillStatus.STOPPED -> "Last paid ${item.lastPaidLabel} · stopped"
    }
    val urgent = item.status == BillStatus.ACTIVE && due <= 3L || item.status == BillStatus.OVERDUE
    val stopped = item.status == BillStatus.STOPPED
    ElevatedSurfaceCard {
        Column(Modifier.alpha(if (stopped) 0.6f else 1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(item.kind.icon, style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(item.bill.counterparty, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (urgent) SpendVaultTheme.colors.debit else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (urgent) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(
                        "${item.kind.label} · ${cadenceLabel(item.cadence)} · ${item.bill.occurrences} payments",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(billAmount(item, currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onToggleReminder != null) {
                    Text("Remind me", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = item.bill.reminderEnabled, onCheckedChange = onToggleReminder)
                } else {
                    Spacer(Modifier.weight(1f))
                }
                TextButton(onClick = onDismiss) { Text("Not a bill") }
            }
        }
    }
}
