package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import online.velozen.spendvault.ui.viewmodel.BillItem
import online.velozen.spendvault.ui.components.ElevatedSurfaceCard
import online.velozen.spendvault.ui.components.SectionHeader
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.SubscriptionsViewModel

@Composable
fun SubscriptionsScreen(vm: SubscriptionsViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    if (!state.isPremium) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            item { Spacer(Modifier.height(8.dp)) }
            item {
                EmptyHint(
                    "Subscriptions is a Premium insight. Switch to Premium in Settings → Plan to see " +
                        "every recurring merchant SpendVault has detected and how much you're spending " +
                        "on them each month.",
                )
            }
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { Spacer(Modifier.height(8.dp)) }
        if (state.items.isEmpty()) {
            item {
                EmptyHint(
                    "No active subscriptions detected yet. Once a merchant charges you the same " +
                        "amount on a regular schedule, it'll show up here.",
                )
            }
        } else {
            item {
                ElevatedSurfaceCard {
                    Column {
                        Text(
                            "TOTAL RECURRING SPEND / MONTH",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            Money.format(state.totalMonthlyMinor, state.currency),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "across ${state.items.size} active recurring charge${if (state.items.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { SectionHeader("Active") }
            items(state.items, key = { it.bill.id }) { item ->
                SubscriptionCard(item, state.currency)
            }
        }
        if (state.stopped.isNotEmpty()) {
            item { SectionHeader("Stopped") }
            items(state.stopped, key = { it.bill.id }) { item ->
                SubscriptionCard(item, state.currency)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SubscriptionCard(item: BillItem, currency: String) {
    val stopped = item.status == online.velozen.spendvault.parser.BillStatus.STOPPED
    ElevatedSurfaceCard {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${item.kind.icon}  ${item.bill.counterparty}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (stopped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (stopped) "stopped" else "~${Money.format(item.monthlyEquivalentMinor, currency)}/mo",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        cadenceLabel(item.cadence),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "${billAmount(item, currency)} × ${item.bill.occurrences} · last paid ${item.lastPaidLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
