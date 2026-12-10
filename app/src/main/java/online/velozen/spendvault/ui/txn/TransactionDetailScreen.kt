package online.velozen.spendvault.ui.txn

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import online.velozen.spendvault.data.db.CategoryEntity
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2

/**
 * Route entry for Transaction Detail (SPEC FIN-3): builds its ViewModel from [container].
 * [onOpenMessage] receives (threadId, messageId) of the source SMS.
 */
@Composable
fun TransactionDetailRoute(
    container: AppContainer,
    transactionId: Long,
    onBack: () -> Unit,
    onOpenMessage: (threadId: Long, messageId: Long) -> Unit,
) {
    val vm = viewModel<TransactionDetailViewModel>(
        key = "txn-$transactionId",
        factory = TransactionDetailViewModelFactory(RoomSmartTxnStore(container.database), transactionId),
    )
    TransactionDetail(vm = vm, onBack = onBack, onOpenMessage = onOpenMessage)
}

class TransactionDetailViewModelFactory(
    private val store: SmartTxnStore,
    private val transactionId: Long,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = TransactionDetailViewModel(transactionId, store) as T
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetail(
    vm: TransactionDetailViewModel,
    onBack: () -> Unit,
    onOpenMessage: (threadId: Long, messageId: Long) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Transaction", fontFamily = JakartaSans, fontWeight = FontWeight.Bold, color = LL2.Text) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = LL2.Text) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = LL2.Bg),
            )
        },
    ) { padding ->
        val model = state.model
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                !state.loaded -> Unit
                model == null -> Text(
                    "This transaction was deleted.",
                    color = LL2.TextMuted,
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> DetailBody(
                    model = model,
                    source = state.source,
                    onEditCategory = { picking = true },
                    onOpenMessage = onOpenMessage,
                )
            }
        }
    }
    if (picking) {
        ModalBottomSheet(onDismissRequest = { picking = false }, containerColor = LL2.Surface1, shape = LL2.RadiusSheet) {
            CategoryPicker(
                categories = state.categories,
                selectedId = state.model?.categoryId,
                onPick = { vm.setCategory(it); picking = false },
            )
        }
    }
}

@Composable
private fun DetailBody(
    model: TxnDetailModel,
    source: MessageEntity?,
    onEditCategory: () -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
) {
    val fg = toneColor(model.tone)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Hero: badge, big signed amount, label, counterparty, date.
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ToneBadge(model.tone, model.outcome, size = 48)
            Text(
                model.amountText,
                color = fg,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 36.sp,
                textDecoration = if (model.tone == TxnTone.FAILED) TextDecoration.LineThrough else null,
                modifier = Modifier.padding(top = 12.dp).semantics { contentDescription = "${model.label} ${model.amountText}" },
            )
            Text(
                model.label,
                color = fg,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp).clip(LL2.RadiusChip).background(fg.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            )
            Text(
                model.title,
                color = LL2.Text,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(model.dateText, color = LL2.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        }

        // Category (editable, TXN-5).
        Card {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onEditCategory).heightIn(min = LL2.TouchTarget).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Category", color = LL2.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (model.categoryName != null) {
                    CategoryChip(model.categoryName, model.categoryIcon, model.categoryColor)
                } else {
                    Text("Uncategorised", color = LL2.TextMuted, fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Filled.Edit, "Change category", tint = LL2.TextMuted, modifier = Modifier.size(16.dp))
            }
        }

        Card {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                val rows = listOfNotNull(
                    model.accountMask?.let { "Account" to it },
                    model.channel?.let { "Paid via" to it },
                    model.balanceText?.let { "Balance after" to it },
                    model.referenceId?.let { "Reference" to it },
                    model.note?.let { "Note" to it },
                    if (model.excludedFromTotals) "Totals" to "Not counted in spend / income" else null,
                    if (model.isManual) "Source" to "Added manually" else null,
                )
                rows.forEachIndexed { i, (k, v) ->
                    if (i > 0) HorizontalDivider(color = LL2.Outline)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        Text(k, color = LL2.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(0.4f))
                        Text(v, color = LL2.Text, fontSize = 14.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.6f))
                    }
                }
            }
        }

        // Link back to the source message (FIN-3).
        if (source != null) {
            Card {
                Column(Modifier.padding(14.dp)) {
                    Text("Source message", color = LL2.TextMuted, fontSize = 13.sp)
                    Text(
                        source.displayName ?: source.address,
                        color = LL2.Text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        source.body,
                        color = LL2.Text.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    TextButton(onClick = { onOpenMessage(source.threadId, source.id) }, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("View in conversation", color = LL2.Primary)
                    }
                }
            }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1)) { content() }
}

@Composable
private fun CategoryPicker(categories: List<CategoryEntity>, selectedId: Long?, onPick: (Long?) -> Unit) {
    Column(Modifier.padding(bottom = 24.dp)) {
        Text("Category", color = LL2.TextMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            items(categories, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(c.id) }.heightIn(min = 48.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(28.dp).clip(LL2.RadiusChip).background(Color(c.color.toInt()).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) { Text(c.icon, fontSize = 14.sp) }
                    Spacer(Modifier.width(14.dp))
                    Text(c.name, color = LL2.Text, modifier = Modifier.weight(1f))
                    if (c.id == selectedId) Icon(Icons.Filled.Check, "Selected", tint = LL2.Primary)
                }
            }
        }
    }
}
