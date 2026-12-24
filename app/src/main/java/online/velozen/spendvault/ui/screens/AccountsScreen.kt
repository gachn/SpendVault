package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.ui.components.ElevatedSurfaceCard
import online.velozen.spendvault.ui.components.GlassCard
import online.velozen.spendvault.ui.components.LocalPrimaryCurrency
import online.velozen.spendvault.ui.components.MonthDropdown
import online.velozen.spendvault.ui.components.SectionHeader
import online.velozen.spendvault.ui.components.SubScreenHeader
import online.velozen.spendvault.ui.components.SummaryStat
import online.velozen.spendvault.ui.components.TransactionRow
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.AccountSummary
import online.velozen.spendvault.ui.viewmodel.AccountsViewModel

@Composable
fun AccountsScreen(
    vm: AccountsViewModel,
    onTransactionClick: (TransactionEntity) -> Unit = {},
    /** Opens the separate Credit cards screen (P0-e: Accounts lists bank accounts only). */
    onOpenCreditCards: () -> Unit = {},
    /** Pre-opens one account's detail (deep link from a Finance-home tile). */
    initialOpenKey: String? = null,
    onBack: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var openKey by remember(initialOpenKey) { mutableStateOf(initialOpenKey) }
    val open = openKey?.let { key ->
        (state.bankAccounts + state.cards).firstOrNull { it.accountKey == key }
    }

    if (open != null) {
        BackHandler { openKey = null }
        AccountDetail(
            account = open,
            monthLabel = Dates.label(state.selectedMonth),
            categories = state.categories,
            onBack = { openKey = null },
            onTransactionClick = onTransactionClick,
            onSetStatementCycleDay = { day -> vm.setStatementCycleDay(open.accountKey, day) },
            onSetBalance = { minor -> vm.setManualBalance(open.accountKey, minor, open.isCard) },
            onRecordPayment = { minor, occurredAt -> vm.recordCardPayment(open.accountKey, minor, occurredAt) },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        SubScreenHeader(title = "Accounts", onBack = onBack)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AccountsList(vm = vm, onOpenAccount = { openKey = it }, onOpenCreditCards = onOpenCreditCards)
        }
    }
}

@Composable
private fun AccountsList(
    vm: AccountsViewModel,
    onOpenAccount: (String) -> Unit,
    onOpenCreditCards: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showEmpty by remember { mutableStateOf(false) }
    val banks = if (showEmpty) state.bankAccounts else state.bankAccounts.filter { it.hasActivity }
    val hiddenCount = state.bankAccounts.count { !it.hasActivity }

    var showAllBanks by remember { mutableStateOf(true) }

    if (banks.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Activity in", style = MaterialTheme.typography.titleMedium)
                MonthDropdown(state.selectedMonth, state.months, vm::setMonth)
            }
            if (state.cards.isNotEmpty()) CreditCardsLinkRow(state.cards, onOpenCreditCards)
            EmptyHint(
                if (state.bankAccounts.isEmpty()) {
                    "No accounts yet. They appear once transactions are parsed."
                } else {
                    "No account activity in ${Dates.label(state.selectedMonth)}."
                },
            )
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Activity in", style = MaterialTheme.typography.titleMedium)
                MonthDropdown(state.selectedMonth, state.months, vm::setMonth)
            }
        }
        item {
            NetLiquidBalanceCard(
                bankAccounts = state.bankAccounts,
                cards = emptyList(),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (banks.isNotEmpty()) {
            item {
                AccountCarouselSection(
                    title = "Bank accounts",
                    count = banks.size,
                    expanded = showAllBanks,
                    onToggle = { showAllBanks = !showAllBanks },
                    cardWidth = 252.dp,
                    items = banks,
                ) { acct, mod ->
                    BankAccountRow(
                        acct = acct,
                        modifier = mod,
                        onClick = { onOpenAccount(acct.accountKey) },
                        onRename = { vm.setAccountName(acct.accountKey, it) },
                    )
                }
            }
        }
        if (hiddenCount > 0) {
            item {
                TextButton(
                    onClick = { showEmpty = !showEmpty },
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    Text(if (showEmpty) "Hide $hiddenCount inactive" else "Show $hiddenCount inactive")
                }
            }
        }
        if (state.cards.isNotEmpty()) {
            item {
                CreditCardsLinkRow(state.cards, onOpenCreditCards, Modifier.padding(horizontal = 16.dp))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun AccountCarouselSection(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    cardWidth: Dp,
    items: List<AccountSummary>,
    itemContent: @Composable (AccountSummary, Modifier) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        TextButton(onClick = onToggle) {
            Text(if (expanded) "Show less" else "View all ($count)")
        }
    }
    if (expanded) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items.forEach { acct -> itemContent(acct, Modifier.fillMaxWidth()) }
        }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(items) { listState.scrollToItem(0) }
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(items, key = { it.accountKey }) { acct ->
                itemContent(acct, Modifier.width(cardWidth).wrapContentHeight())
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Net Liquid Balance — hero summary card (mock: "Net Liquid Balance")
// ---------------------------------------------------------------------------

@Composable
private fun NetLiquidBalanceCard(
    bankAccounts: List<AccountSummary>,
    cards: List<AccountSummary>,
    modifier: Modifier = Modifier,
) {
    val primaryCurrency = LocalPrimaryCurrency.current
    val cashMinor = bankAccounts.mapNotNull { it.effectiveBalanceMinor }.sum()
    val outstandingMinor = cards.mapNotNull { it.outstandingMinor }.sum()
    val netMinor = cashMinor - outstandingMinor
    val hasCash = bankAccounts.any { it.effectiveBalanceMinor != null }
    val hasOutstanding = cards.any { it.billTotalDueMinor != null }
    if (!hasCash && !hasOutstanding) return

    Column(modifier.padding(horizontal = 4.dp)) {
        Text(if (hasOutstanding) "Balance after card dues" else "Total balance", color = LL2.TextMuted, fontSize = 14.sp)
        Text(
            Money.whole(netMinor, primaryCurrency),
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 40.sp,
            letterSpacing = (-1).sp,
            color = LL2.Text,
            maxLines = 1,
        )
        if (hasOutstanding) {
            Text(
                "${Money.whole(cashMinor, primaryCurrency)} in banks · ${Money.whole(outstandingMinor, primaryCurrency)} owed",
                color = LL2.TextMuted,
                fontSize = 13.sp,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Rename dialog — shared by bank rows and card rows
// ---------------------------------------------------------------------------

@Composable
private fun RenameDialog(
    current: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename account") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Display name") },
                placeholder = { Text(placeholder) },
                singleLine = true,
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onConfirm(text.takeIf { it.isNotBlank() }) }) {
                Text("Save")
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

// ---------------------------------------------------------------------------
// Bank account row — branded icon tile + name + balance
// ---------------------------------------------------------------------------

@Composable
private fun BankAccountRow(
    acct: AccountSummary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRename: (String?) -> Unit,
) {
    val brand = BankBranding.forAccount(acct.accountKey, acct.topSender)
    val displayName = acct.customName ?: acct.detectedBankName ?: acct.accountKey
    val primaryCurrency = LocalPrimaryCurrency.current
    var showRename by remember { mutableStateOf(false) }

    if (showRename) {
        RenameDialog(
            current = acct.customName ?: "",
            placeholder = acct.detectedBankName ?: acct.accountKey,
            onDismiss = { showRename = false },
            onConfirm = { onRename(it); showRename = false },
        )
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = LL2.RadiusCard,
        color = LL2.Surface1,
    ) {
        Column(Modifier.padding(12.dp)) {
            // ── Top row: avatar + name + edit ──────────────────────────────
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(brand.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        displayName.filter { it.isLetter() }.take(2).uppercase()
                            .ifEmpty { acct.accountKey.filter { it.isLetterOrDigit() }.take(2).uppercase() },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = brand.onCard,
                    )
                }
                Column(
                    Modifier.weight(1f).padding(start = 10.dp, end = 4.dp),
                ) {
                    Text(
                        displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        acct.accountKey,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                androidx.compose.material3.IconButton(
                    onClick = { showRename = true },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Rename",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            // ── Bottom row: balance + channel/txns ─────────────────────────
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        Money.whole(acct.effectiveBalanceMinor ?: acct.totalDebitMinor, primaryCurrency),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        if (acct.effectiveBalanceMinor != null) "Balance" else "Spent this month",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "${acct.txnCount} transaction${if (acct.txnCount == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Smart insight
// ---------------------------------------------------------------------------

internal data class Insight(val text: String)

internal fun smartInsight(cards: List<AccountSummary>, primaryCurrency: String, now: Long = System.currentTimeMillis()): Insight? {
    // Due dates are stored as the start of the day, and the bill can still be paid that day.
    val due = cards.filter { (it.outstandingMinor ?: 0L) > 0 && (it.billDueDate ?: 0L) > now - 86_400_000L && !it.isStatementPaid }
        .minWithOrNull(compareBy({ it.billDueDate }, { -it.outstandingMinor!! })) ?: return null
    return Insight(
        "Pay ${Money.whole(due.outstandingMinor!!, primaryCurrency)} on ${due.customName ?: due.detectedBankName ?: due.accountKey} " +
            "by ${Dates.day(due.billDueDate!!)} to avoid interest.",
    )
}

@Composable
internal fun SmartInsightModule(insight: Insight, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(20.dp))
        Text(insight.text, color = LL2.Text, fontSize = 14.sp)
    }
}

@Composable
internal fun AccountDetail(
    account: AccountSummary,
    monthLabel: String,
    categories: Map<Long, CategoryEntity>,
    onBack: () -> Unit,
    onTransactionClick: (TransactionEntity) -> Unit,
    onSetStatementCycleDay: (Int) -> Unit = {},
    onSetBalance: (Long) -> Unit = {},
    onRecordPayment: (Long, Long) -> Unit = { _, _ -> },
) {
    var showCyclePicker by remember { mutableStateOf(false) }
    var showBalanceEditor by remember { mutableStateOf(false) }
    var showPaymentDialog by remember { mutableStateOf(false) }

    if (showPaymentDialog) {
        RecordPaymentDialog(
            defaultMinor = account.outstandingMinor ?: account.billTotalDueMinor ?: 0L,
            onDismiss = { showPaymentDialog = false },
            onConfirm = { minor, occurredAt ->
                onRecordPayment(minor, occurredAt)
                showPaymentDialog = false
            },
        )
    }

    if (showBalanceEditor) {
        BalanceEditDialog(
            isCard = account.isCard,
            currentMinor = account.effectiveBalanceMinor,
            onDismiss = { showBalanceEditor = false },
            onConfirm = { minor -> onSetBalance(minor); showBalanceEditor = false },
        )
    }

    // Prompt the user to set a statement date the first time a card with no detected cycle is opened.
    LaunchedEffect(account.accountKey) {
        if (account.isCard && account.statementCycleDay == null) showCyclePicker = true
    }

    if (showCyclePicker) {
        StatementDayPickerDialog(
            currentDay = account.statementCycleDay,
            onDismiss = { showCyclePicker = false },
            onConfirm = { day -> onSetStatementCycleDay(day); showCyclePicker = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        SubScreenHeader(
            title = account.customName ?: account.detectedBankName ?: account.accountKey,
            subtitle = "${account.accountKey} · $monthLabel",
            onBack = onBack,
        )
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)) {

            // Payment reminder banner — shown when due within 7 days and not yet paid
            if (account.isCard && !account.isStatementPaid) {
                val dueDate = account.billDueDate
                val daysUntilDue = dueDate?.let { Dates.daysUntil(it) }
                if (daysUntilDue != null && daysUntilDue in 0L..7L) {
                    Spacer(Modifier.height(4.dp))
                    PaymentReminderBanner(
                        daysUntilDue = daysUntilDue,
                        dueDate = dueDate,
                        totalDue = account.outstandingMinor,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            ElevatedSurfaceCard {
                AccountStats(
                    acct = account,
                    onEditCycleDay = { showCyclePicker = true },
                    onEditBalance = { showBalanceEditor = true },
                    onRecordPayment = { showPaymentDialog = true },
                )
            }
            Spacer(Modifier.height(8.dp))
            SectionHeader("Transactions (${account.txnCount})")
            if (account.transactions.isEmpty()) {
                EmptyHint("No transactions on this account in $monthLabel.")
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(account.transactions, key = { it.id }) { txn ->
                        TransactionRow(txn, categories, onClick = { onTransactionClick(txn) })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun AccountStats(
    acct: AccountSummary,
    onEditCycleDay: () -> Unit = {},
    onEditBalance: () -> Unit = {},
    onRecordPayment: () -> Unit = {},
) {
    val primaryCurrency = LocalPrimaryCurrency.current
    Column {
        if (acct.isCard && acct.billTotalDueMinor != null) {
            // Latest credit-card statement summary.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SummaryStat(
                    label = when {
                        acct.isStatementPaid -> "Last bill (paid)"
                        acct.isEstimatedBill -> "Est. outstanding"
                        else -> "Total due"
                    },
                    value = Money.format(acct.billTotalDueMinor, primaryCurrency),
                    accent = if (acct.isStatementPaid) SpendVaultTheme.colors.credit else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                SummaryStat(
                    label = "Due date",
                    value = acct.billDueDate?.let { Dates.date(it) } ?: "—",
                    accent = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SummaryStat(
                    label = "Min due",
                    value = acct.billMinDueMinor?.let { Money.format(it, primaryCurrency) } ?: "—",
                    accent = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                SummaryStat(
                    label = "Cycle spend",
                    value = Money.format(acct.cycleSpendMinor, primaryCurrency),
                    accent = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SummaryStat(
                    label = "Paid",
                    value = Money.format(acct.paidTotalMinor, primaryCurrency),
                    accent = SpendVaultTheme.colors.credit,
                    modifier = Modifier.weight(1f),
                )
                SummaryStat(
                    label = "Outstanding",
                    value = Money.format(acct.outstandingMinor ?: acct.billTotalDueMinor, primaryCurrency),
                    accent = if ((acct.outstandingMinor ?: 0L) == 0L)
                        SpendVaultTheme.colors.credit else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedButton(
                onClick = onRecordPayment,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Record payment") }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        "Statement date",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        acct.statementCycleDay?.let { "${Dates.ordinal(it)} of each month" } ?: "Not detected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                androidx.compose.material3.IconButton(onClick = onEditCycleDay) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Set statement date",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    SummaryStat(
                        label = if (acct.isCard) "Avl. balance" else "Current balance",
                        value = acct.effectiveBalanceMinor?.let { Money.format(it, primaryCurrency) } ?: "—",
                        accent = MaterialTheme.colorScheme.onSurface,
                    )
                }
                SummaryStat(
                    label = "Spent",
                    value = Money.format(acct.totalDebitMinor, primaryCurrency),
                    accent = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onEditBalance) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Edit balance",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            // Both sources present and differing → show the other one (live txn vs. periodic SMS).
            acct.secondaryBalance?.let { (amountMinor, observedAt) ->
                Spacer(Modifier.height(4.dp))
                Text(
                    "Also ${Money.format(amountMinor, primaryCurrency)} as on ${Dates.date(observedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Payment reminder banner
// ---------------------------------------------------------------------------

@Composable
private fun PaymentReminderBanner(daysUntilDue: Long, dueDate: Long, totalDue: Long?) {
    val primaryCurrency = LocalPrimaryCurrency.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("⚠️", style = MaterialTheme.typography.titleMedium)
            Column {
                Text(
                    when (daysUntilDue) {
                        0L -> "Payment due today"
                        1L -> "Payment due tomorrow"
                        else -> "Payment due in $daysUntilDue days"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                if (totalDue != null) {
                    Text(
                        "Pay ${Money.format(totalDue, primaryCurrency)} by ${Dates.date(dueDate)} to avoid interest.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Statement day picker dialog (1-28)
// ---------------------------------------------------------------------------

@Composable
private fun StatementDayPickerDialog(
    currentDay: Int?,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var selected by remember { mutableStateOf(currentDay ?: 1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Statement date") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Select the day of month when your credit card statement is generated.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = selected.toString(),
                    onValueChange = { v -> v.toIntOrNull()?.takeIf { it in 1..28 }?.let { selected = it } },
                    label = { Text("Day (1–28)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

// ---------------------------------------------------------------------------
// Manual balance editor dialog
// ---------------------------------------------------------------------------

@Composable
private fun BalanceEditDialog(
    isCard: Boolean,
    currentMinor: Long?,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    var text by remember {
        mutableStateOf(currentMinor?.let { (it / 100.0).toString() } ?: "")
    }
    val parsedMinor: Long? = text.trim().replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(2)?.toLong()?.takeIf { it >= 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isCard) "Update available balance" else "Update current balance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter the latest balance shown in your bank/card app. This overrides the " +
                        "balance read from SMS.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Balance (₹)") },
                    singleLine = true,
                    isError = text.isNotBlank() && parsedMinor == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedMinor?.let(onConfirm) },
                enabled = parsedMinor != null,
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Record a manual credit-card payment. Amount pre-fills to the current outstanding; the payment is
 * dated today. Excluded from spend and filed under "Card Payment" by the ViewModel.
 */
@Composable
private fun RecordPaymentDialog(
    defaultMinor: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long, Long) -> Unit,
) {
    var text by remember {
        mutableStateOf(if (defaultMinor > 0L) (defaultMinor / 100.0).toString() else "")
    }
    val parsedMinor: Long? = text.trim().replace(",", "").toBigDecimalOrNull()
        ?.movePointRight(2)?.toLong()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record card payment") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Log a payment made toward this card. It is excluded from spending and reduces " +
                        "the card's outstanding.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Amount (₹)") },
                    singleLine = true,
                    isError = text.isNotBlank() && parsedMinor == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedMinor?.let { onConfirm(it, System.currentTimeMillis()) } },
                enabled = parsedMinor != null,
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Row on the Accounts screen that links to the separate Credit cards screen. */
@Composable
private fun CreditCardsLinkRow(
    cards: List<AccountSummary>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryCurrency = LocalPrimaryCurrency.current
    val summary = online.velozen.spendvault.ui.viewmodel.CreditCardSummary.from(cards)
    Row(
        modifier
            .fillMaxWidth()
            .clip(LL2.RadiusCard)
            .background(LL2.Surface1)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(LL2.RadiusChip).background(LL2.Surface2),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.CreditCard, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f)) {
            Text("Credit cards", color = LL2.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "${summary.count} card${if (summary.count == 1) "" else "s"} · " +
                    Money.whole(summary.totalOutstandingMinor, primaryCurrency) + " to pay",
                color = LL2.TextMuted,
                fontSize = 12.sp,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open credit cards", tint = LL2.TextMuted)
    }
}
