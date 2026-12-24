package online.velozen.spendvault.ui.components

import online.velozen.spendvault.ui.theme.SheetBarIcons
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import online.velozen.spendvault.ai.AiBridgeHelper
import online.velozen.spendvault.ai.PromptGenerator
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import online.velozen.spendvault.data.db.CardBillEntity
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.data.db.TransactionSplitEntity
import online.velozen.spendvault.data.db.RawSmsEntity
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.util.Money
import online.velozen.spendvault.ui.viewmodel.TransactionDetailViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionDetailSheet(
    txn: TransactionEntity,
    vm: TransactionDetailViewModel,
    onDismiss: () -> Unit,
    onMerchantHistory: (String) -> Unit = {},
) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val merchantNames by vm.merchantNames.collectAsStateWithLifecycle()
    val knownAccountKeys by vm.knownAccountKeys.collectAsStateWithLifecycle()
    var current by remember(txn.id) { mutableStateOf(txn) }
    var smsBody by remember(txn.id) { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showSplit by remember { mutableStateOf(false) }
    var showAccountPicker by remember { mutableStateOf(false) }
    var showCardPicker by remember { mutableStateOf(false) }
    var pendingScope by remember { mutableStateOf<PendingScopeEdit?>(null) }
    val cardBills by vm.cards.collectAsStateWithLifecycle()
    var matchingBill by remember(current.id) { mutableStateOf<CardBillEntity?>(null) }
    LaunchedEffect(current.id, current.cardPaymentKey, current.amountMinor) {
        matchingBill = vm.matchingUnpaidCardBill(current)
    }
    val coroutineScope = rememberCoroutineScope()
    val splits by remember(current.id) { vm.splitsFlow(current.id) }
        .collectAsState(initial = emptyList<TransactionSplitEntity>())
    LaunchedEffect(txn.id) { smsBody = vm.smsBody(txn.rawSmsId) }

    val senderMap by vm.senderMap.collectAsStateWithLifecycle()
    val accountNames by vm.accountNames.collectAsStateWithLifecycle()
    val bankName = remember(current.accountKey, senderMap) {
        BankBranding.detectedBankName(senderMap[current.accountKey])
    }
    // Friendly account/card label: user name → detected bank → raw key (last 4).
    val accountDisplayName = remember(current.accountKey, accountNames, senderMap) {
        accountNames[current.accountKey]
            ?: BankBranding.detectedBankName(senderMap[current.accountKey])
            ?: current.accountKey
    }

    val debugEnabled by vm.debugInfoEnabled.collectAsStateWithLifecycle()
    var aiDebug by remember(txn.id) { mutableStateOf<TransactionDetailViewModel.AiDebugInfo?>(null) }
    LaunchedEffect(current.id, current.categoryId, current.aiCategorizeAttempted, debugEnabled) {
        aiDebug = if (debugEnabled) vm.aiDebug(current) else null
    }

    val pickReceipt = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.attachReceipt(current, uri) { current = it }
    }

    val isDebit = current.direction == "DEBIT"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        shape = online.velozen.spendvault.ui.theme.LL2.RadiusSheet,
        containerColor = online.velozen.spendvault.ui.theme.LL2.Surface1,
    ) {
        SheetBarIcons()
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    current.counterparty,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showRename = true }) { Text("Rename") }
            }
            Text(
                (if (isDebit) "-" else "+") + Money.format(current.amountMinor, current.currency),
                style = MaterialTheme.typography.headlineMedium,
                color = if (isDebit) MaterialTheme.colorScheme.onSurface else SpendVaultTheme.colors.credit,
                fontWeight = FontWeight.Bold,
            )
            Text(
                Dates.dateTime(current.occurredAt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { onMerchantHistory(current.counterparty) }) {
                Text("📈 View merchant history")
            }
            Spacer(Modifier.height(12.dp))
            val primaryCurrency = LocalPrimaryCurrency.current
            if (current.currency != primaryCurrency && current.amountBaseMinor > 0) {
                DetailLine("In $primaryCurrency", Money.format(current.amountBaseMinor, primaryCurrency))
            }
            bankName?.takeIf { it != accountDisplayName }?.let { DetailLine("Bank", it) }
            if (current.accountKey != "Unknown") {
                DetailLine(
                    "Account",
                    if (accountDisplayName == current.accountKey) accountDisplayName else "$accountDisplayName ${current.accountKey}",
                )
            } else {
                TextButton(onClick = { showAccountPicker = true }) { Text("Tag with account...") }
            }
            DetailLine("Channel", current.channel)
            current.referenceId?.let { DetailLine("Reference", it) }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))

            // Count-as-expense toggle.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Count as expense", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Turn off for transfers, salary or refunds you don't want in spending.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = !current.excludedFromExpense,
                    onCheckedChange = { checked ->
                        current = current.copy(excludedFromExpense = !checked, userVerified = true)
                        vm.update(current)
                    },
                )
            }
            Spacer(Modifier.height(12.dp))

            if (isDebit) {
                val cardNameFor: (String) -> String = { key ->
                    accountNames[key] ?: BankBranding.detectedBankName(senderMap[key]) ?: key
                }
                CardPaymentSection(
                    txn = current,
                    matchingBill = matchingBill,
                    nameFor = cardNameFor,
                    onAccept = { cardKey ->
                        vm.markAsCardPayment(current, cardKey) { current = it }
                    },
                    onTag = { showCardPicker = true },
                    onRemove = { vm.clearCardPayment(current) { current = it } },
                )
                Spacer(Modifier.height(12.dp))
            }

            Text("Category", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = current.categoryId == cat.id,
                        onClick = { pendingScope = PendingScopeEdit.Category(cat.id) },
                        label = { Text("${cat.icon} ${cat.name}") },
                    )
                }
                AssistChip(
                    onClick = { showCreate = true },
                    label = { Text("➕ New") },
                    colors = AssistChipDefaults.assistChipColors(),
                )
            }

            if (isDebit) {
                Spacer(Modifier.height(16.dp))
                SplitSection(
                    splits = splits,
                    currency = current.currency,
                    categories = categories,
                    onEdit = { showSplit = true },
                    onClear = { vm.clearSplit(current) { current = it } },
                )
            }

            Spacer(Modifier.height(16.dp))
            NotesAndTags(
                note = current.note.orEmpty(),
                tags = current.tags.orEmpty(),
                onSave = { newNote, newTags ->
                    val normNote = newNote.trim().ifBlank { null }
                    val normTags = newTags.split(",").map { it.trim().lowercase() }
                        .filter { it.isNotEmpty() }.distinct().joinToString(",").ifBlank { null }
                    pendingScope = PendingScopeEdit.Tags(normNote, normTags)
                },
            )

            Spacer(Modifier.height(16.dp))
            ReceiptSection(
                receiptPath = current.receiptUri,
                loadBitmap = { vm.loadReceipt(it) },
                onPick = { pickReceipt.launch("image/*") },
                onRemove = { vm.removeReceipt(current) { current = it } },
            )

            smsBody?.let { body ->
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Original SMS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val context = androidx.compose.ui.platform.LocalContext.current
                    var teaching by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    TextButton(enabled = !teaching, onClick = {
                        coroutineScope.launch {
                            val raw = vm.rawSms(current.rawSmsId) ?: return@launch
                            teaching = true
                            try {
                                when (val res = vm.teachWithAi(listOf(raw))) {
                                    is online.velozen.spendvault.ai.AiPatternTeacher.TeachResult.Fallback -> {
                                        val prompt = vm.generatePrompt(listOf(raw))
                                        AiBridgeHelper.copyAndLaunch(context, prompt)
                                    }
                                    is online.velozen.spendvault.ai.AiPatternTeacher.TeachResult.Applied -> {
                                        val msg = if (res.patternCount > 0) {
                                            "\uD83E\uDD16 Pattern saved! Applying to all SMS in background\u2026"
                                        } else {
                                            "\uD83E\uDD16 AI returned no valid patterns."
                                        }
                                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                    }
                                    is online.velozen.spendvault.ai.AiPatternTeacher.TeachResult.Error ->
                                        android.widget.Toast.makeText(
                                            context,
                                            "\u26A0\uFE0F AI failed: ${res.message}",
                                            android.widget.Toast.LENGTH_LONG,
                                        ).show()
                                }
                            } finally {
                                teaching = false
                            }
                        }
                    }) {
                        Text(
                            if (teaching) "🤖 Asking AI…" else "🤖 Teach with AI",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                }
            }

            if (debugEnabled) {
                aiDebug?.let { dbg ->
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "🐞 Debug — AI categorisation",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    DetailLine("AI analysed", if (dbg.analysed) "Yes" else "No")
                    DetailLine("Outcome", dbg.outcome)
                    DetailLine("Current category", dbg.categoryName ?: "Uncategorised")
                    DetailLine("Category id", current.categoryId?.toString() ?: "null")
                    DetailLine("Via AI rule", if (dbg.viaAiRule) "Yes" else "No")
                    DetailLine("Model", dbg.model)

                    if (dbg.parsePrompt != null || dbg.parseResponse != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "AI SMS parsing call",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        dbg.parsePrompt?.let { AiDebugTextBlock("Prompt sent", it) }
                        dbg.parseResponse?.let { AiDebugTextBlock("Response received", it) }
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "No AI call was made for this SMS (parsed on-device).",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showCreate) {
        CategoryCreateDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, icon, color ->
                showCreate = false
                vm.createCategory(name, icon, color) { newId ->
                    current = current.copy(categoryId = newId)
                    vm.update(current)
                }
            },
        )
    }

    if (showSplit) {
        SplitDialog(
            txn = current,
            existing = splits,
            categories = categories,
            onDismiss = { showSplit = false },
            onSave = { parts ->
                showSplit = false
                vm.splitTransaction(current, parts) { current = it }
            },
        )
    }

    if (showRename) {
        RenameMerchantDialog(
            initial = current.counterparty,
            suggestions = merchantNames,
            onDismiss = { showRename = false },
            onRename = { newName ->
                showRename = false
                pendingScope = PendingScopeEdit.Rename(newName)
            },
        )
    }

    pendingScope?.let { edit ->
        ApplyScopeDialog(
            merchant = current.counterparty,
            onDismiss = { pendingScope = null },
            onChoice = { applyToAll ->
                when (edit) {
                    is PendingScopeEdit.Rename -> {
                        vm.renameMerchant(current, edit.newName, applyToAll) { match ->
                            current = current.copy(
                                counterparty = edit.newName.trim(),
                                categoryId = match?.categoryId ?: current.categoryId,
                                excludedFromExpense = match?.excluded ?: current.excludedFromExpense,
                            )
                        }
                    }
                    is PendingScopeEdit.Category -> {
                        current = current.copy(categoryId = edit.categoryId)
                        vm.setCategory(current, edit.categoryId, applyToAll)
                    }
                    is PendingScopeEdit.Tags -> {
                        current = current.copy(note = edit.note, tags = edit.tags)
                        vm.setTags(current, applyToAll)
                    }
                }
                pendingScope = null
            },
        )
    }

    if (showCardPicker) {
        val cardKeys = remember(cardBills, knownAccountKeys) {
            (cardBills.map { it.cardKey } + knownAccountKeys).distinct()
        }
        AccountPickerDialog(
            keys = cardKeys,
            nameFor = { key ->
                accountNames[key]
                    ?: BankBranding.detectedBankName(senderMap[key])
                    ?: key
            },
            onPick = { key ->
                vm.markAsCardPayment(current, key) { current = it }
                showCardPicker = false
            },
            onDismiss = { showCardPicker = false },
            title = "Tag as card payment",
        )
    }

    if (showAccountPicker) {
        AccountPickerDialog(
            keys = knownAccountKeys,
            nameFor = { key ->
                accountNames[key]
                    ?: BankBranding.detectedBankName(senderMap[key])
                    ?: key
            },
            onPick = { key ->
                vm.updateAccountKey(current, key)
                current = current.copy(accountKey = key)
                showAccountPicker = false
            },
            onDismiss = { showAccountPicker = false },
        )
    }
}

/** A pending edit awaiting the user's "this one vs. all from this merchant" choice. */
private sealed class PendingScopeEdit {
    data class Rename(val newName: String) : PendingScopeEdit()
    data class Category(val categoryId: Long) : PendingScopeEdit()
    data class Tags(val note: String?, val tags: String?) : PendingScopeEdit()
}

@Composable
private fun ApplyScopeDialog(
    merchant: String,
    onDismiss: () -> Unit,
    onChoice: (applyToAll: Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onChoice(true) }) { Text("All from $merchant") } },
        dismissButton = { TextButton(onClick = { onChoice(false) }) { Text("Just this one") } },
        title = { Text("Apply to which transactions?") },
        text = {
            Text(
                "Update only this transaction, or every transaction from $merchant " +
                    "and remember it for future ones?",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
    )
}

@Composable
private fun RenameMerchantDialog(
    initial: String,
    suggestions: List<String>,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onRename(name.trim()) },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Rename merchant") },
        text = {
            Column {
                Text(
                    "Pick a known merchant to also apply its category and expense setting, or type a " +
                        "new name. You'll choose whether this applies to just this transaction or all.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                MerchantSuggestField(
                    value = name,
                    onValueChange = { name = it },
                    suggestions = suggestions,
                    onPick = { name = it },
                    label = "Merchant name",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesAndTags(
    note: String,
    tags: String,
    onSave: (note: String, tags: String) -> Unit,
) {
    var noteDraft by remember(note) { mutableStateOf(note) }
    var tagsDraft by remember(tags) { mutableStateOf(tags) }
    val changed = noteDraft != note || tagsDraft != tags

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Notes & tags", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (changed) {
            TextButton(onClick = { onSave(noteDraft, tagsDraft) }) { Text("Save") }
        }
    }
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = noteDraft,
        onValueChange = { noteDraft = it },
        label = { Text("Note") },
        minLines = 1,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = tagsDraft,
        onValueChange = { tagsDraft = it },
        label = { Text("Tags (comma separated)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    val chips = tagsDraft.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (chips.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            chips.forEach { tag -> AssistChip(onClick = {}, label = { Text("#$tag") }) }
        }
    }
}

@Composable
private fun ReceiptSection(
    receiptPath: String?,
    loadBitmap: suspend (String) -> android.graphics.Bitmap?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    Text("Receipt", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(6.dp))
    if (receiptPath == null) {
        OutlinedButton(onClick = onPick) { Text("📎 Attach receipt") }
    } else {
        var bmp by remember(receiptPath) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(receiptPath) { bmp = loadBitmap(receiptPath)?.asImageBitmap() }
        bmp?.let { image ->
            Image(
                bitmap = image,
                contentDescription = "Attached receipt",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(12.dp)),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onPick) { Text("Replace") }
            TextButton(onClick = onRemove) { Text("Remove") }
        }
    }
}

/**
 * Credit-card-payment controls for a debit. Shows a suggestion when the amount exactly matches an
 * unpaid statement, the current tag (with a Remove action) when already tagged, or a "Tag as card
 * payment" button otherwise. Tagging excludes the row from spend and reduces the card's outstanding.
 */
@Composable
private fun CardPaymentSection(
    txn: TransactionEntity,
    matchingBill: CardBillEntity?,
    nameFor: (String) -> String,
    onAccept: (String) -> Unit,
    onTag: () -> Unit,
    onRemove: () -> Unit,
) {
    if (txn.cardPaymentKey != null) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Credit card payment", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "→ ${nameFor(txn.cardPaymentKey)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onRemove) { Text("Remove") }
            }
        }
        return
    }

    if (matchingBill != null) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(
                    "This matches the ${nameFor(matchingBill.cardKey)} statement of " +
                        "${Money.format(matchingBill.totalDueMinor, matchingBill.currency)}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Mark it as a credit card payment?",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onAccept(matchingBill.cardKey) }) { Text("Yes, it's a payment") }
                    TextButton(onClick = onTag) { Text("Other card…") }
                }
            }
        }
        return
    }

    OutlinedButton(onClick = onTag) { Text("💳 Tag as card payment") }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

/** Scrollable, selectable (for copy) block for a long AI prompt/response — see debug section. */
@Composable
private fun AiDebugTextBlock(label: String, text: String) {
    Spacer(Modifier.height(8.dp))
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(max = 160.dp),
    ) {
        SelectionContainer {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryCreateDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, icon: String, color: Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf(EMOJIS.first()) }
    var color by remember { mutableStateOf(COLORS.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim(), icon, color) },
                enabled = name.isNotBlank(),
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("New category") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text("Icon", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    EMOJIS.forEach { e ->
                        val selected = e == icon
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(40.dp).clip(CircleShape).clickable { icon = e },
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Text(e)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Colour", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    COLORS.forEach { c ->
                        val selected = c == color
                        Spacer(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (selected) 3.dp else 0.dp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    shape = CircleShape,
                                )
                                .clickable { color = c },
                        )
                    }
                }
            }
        },
    )
}

// ── Split transaction across categories (issue #11) ─────────────────────────

private fun splitAmountToMinor(text: String): Long =
    ((text.trim().toDoubleOrNull() ?: 0.0) * 100).toLong()

private fun minorToSplitField(minor: Long): String =
    if (minor % 100 == 0L) (minor / 100).toString() else (minor / 100.0).toString()

@Composable
private fun SplitSection(
    splits: List<TransactionSplitEntity>,
    currency: String,
    categories: List<CategoryEntity>,
    onEdit: () -> Unit,
    onClear: () -> Unit,
) {
    fun catLabel(id: Long?): String =
        categories.firstOrNull { it.id == id }?.let { "${it.icon} ${it.name}" } ?: "Uncategorized"

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Split across categories", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (splits.isEmpty()) {
            TextButton(onClick = onEdit) { Text("Split") }
        } else {
            TextButton(onClick = onEdit) { Text("Edit") }
            TextButton(onClick = onClear) { Text("Remove") }
        }
    }
    if (splits.isEmpty()) {
        Text(
            "Divide this transaction into category portions. Analytics and budgets count the portions.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Spacer(Modifier.height(6.dp))
        splits.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(catLabel(s.categoryId), style = MaterialTheme.typography.bodyMedium)
                Text(Money.format(s.amountMinor, currency), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SplitDialog(
    txn: TransactionEntity,
    existing: List<TransactionSplitEntity>,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (List<Pair<Long?, Long>>) -> Unit,
) {
    // Each row: selected categoryId + amount text (major units, in the txn's display currency).
    val rows = remember {
        mutableStateListOf<Pair<Long?, String>>().apply {
            if (existing.isNotEmpty()) {
                existing.forEach { add(it.categoryId to minorToSplitField(it.amountMinor)) }
            } else {
                add(txn.categoryId to "")
                add((null as Long?) to "")
            }
        }
    }
    val totalMinor = txn.amountMinor
    val enteredMinor = rows.sumOf { splitAmountToMinor(it.second) }
    val remaining = totalMinor - enteredMinor
    val valid = remaining == 0L && rows.size >= 2 && rows.all { it.second.isNotBlank() }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { onSave(rows.map { it.first to splitAmountToMinor(it.second) }) },
            ) { Text("Save", color = MaterialTheme.colorScheme.primary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Split ${Money.format(totalMinor, txn.currency)}") },
        text = {
            Column {
                Text(
                    if (remaining == 0L) "Allocated in full."
                    else if (remaining > 0L) "Remaining ${Money.format(remaining, txn.currency)}"
                    else "Over by ${Money.format(-remaining, txn.currency)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (remaining == 0L) MaterialTheme.colorScheme.primary else SpendVaultTheme.colors.debit,
                )
                Spacer(Modifier.height(8.dp))
                rows.forEachIndexed { i, row ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SplitCategoryPicker(
                            categories = categories,
                            selectedId = row.first,
                            onSelect = { rows[i] = it to row.second },
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = row.second,
                            onValueChange = { new -> rows[i] = row.first to new.filter { it.isDigit() || it == '.' } },
                            singleLine = true,
                            label = { Text(txn.currency) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(96.dp),
                        )
                        if (rows.size > 2) {
                            TextButton(onClick = { rows.removeAt(i) }) { Text("✕") }
                        }
                    }
                }
                TextButton(onClick = { rows.add((null as Long?) to "") }) { Text("➕ Add category") }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SplitCategoryPicker(
    categories: List<CategoryEntity>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = categories.firstOrNull { it.id == selectedId }?.let { "${it.icon} ${it.name}" } ?: "Uncategorized"
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Uncategorized") }, onClick = { onSelect(null); expanded = false })
            categories.forEach { cat ->
                DropdownMenuItem(
                    text = { Text("${cat.icon} ${cat.name}") },
                    onClick = { onSelect(cat.id); expanded = false },
                )
            }
        }
    }
}

@Composable
private fun AccountPickerDialog(
    keys: List<String>,
    nameFor: (String) -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Tag with account",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(title) },
        text = {
            if (keys.isEmpty()) {
                Text("No known accounts found.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Column {
                    keys.forEach { key ->
                        TextButton(
                            onClick = { onPick(key) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val label = nameFor(key)
                            Text(
                                if (label != key) "$label  ·  $key" else key,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
    )
}

private val EMOJIS = listOf(
    "📦", "🛒", "🍽️", "🚕", "🛍️", "💡", "🎬", "🩺", "✈️", "💰", "🔁", "🏠", "🎓", "🐾", "💪", "🎁",
)
private val COLORS = listOf(
    0xFFEF6C50, 0xFF66BB6A, 0xFF42A5F5, 0xFFAB47BC, 0xFFFFB300,
    0xFFEC407A, 0xFF26C6DA, 0xFF7E57C2, 0xFF8D9CA8, 0xFF90A4AE,
)
