package online.velozen.spendvault.ui.messages

import online.velozen.spendvault.ui.theme.SheetBarIcons
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.messaging.InboxCategories
import online.velozen.spendvault.messaging.SimInfo
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.txn.SmartBubble
import online.velozen.spendvault.ui.txn.SmartBubbleView

/** Personal conversation (SPEC §6 screen 5; MSG-5, MSG-6, MSG-8, MSG-9). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    vm: ConversationViewModel,
    onBack: () -> Unit,
    /** Tap on a transaction bubble (TXN-5) → Transaction Detail. */
    onOpenTransaction: (Long) -> Unit = {},
    /** Open at this message instead of the last one (link back from Transaction Detail, FIN-3). */
    focusMessageId: Long? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val smart by vm.smartBubbles.collectAsStateWithLifecycle()
    val unreadOnOpen by vm.unreadOnOpen.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var sheetFor by remember { mutableStateOf<ThreadItem.Bubble?>(null) }
    var infoFor by remember { mutableStateOf<ThreadItem.Bubble?>(null) }
    val listState = rememberLazyListState()
    val rows = remember(state.items) { ThreadScroll.newestFirst(state.items) }
    val openTransaction: (Long) -> Unit = { vm.dismissUnreadOnOpen(); onOpenTransaction(it) }

    LaunchedEffect(vm) {
        vm.refreshSims()
        vm.eventFlow.collect { e ->
            when (e) {
                is ConversationEvent.Closed -> onBack()
                is ConversationEvent.Copy -> {
                    clipboard.setText(AnnotatedString(e.text))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
                is ConversationEvent.Error -> Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
                is ConversationEvent.SendViaSystemApp -> {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(e.address)))
                        .putExtra("sms_body", e.body)
                    runCatching { context.startActivity(intent) }
                        .onFailure { Toast.makeText(context, "No SMS app found", Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    val conv = state.conversation
    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            BackBar(state.title, onBack) {
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More", tint = LL2.Text) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        val pinned = conv?.isPinned == true
                        val muted = conv?.isMuted == true
                        val archived = conv?.isArchived == true
                        val blocked = conv?.isBlocked == true
                        DropdownMenuItem(text = { Text(if (pinned) "Unpin" else "Pin") }, onClick = { menuOpen = false; vm.setPinned(!pinned) })
                        DropdownMenuItem(text = { Text(if (muted) "Unmute" else "Mute") }, onClick = { menuOpen = false; vm.setMuted(!muted) })
                        DropdownMenuItem(text = { Text("Mark as unread") }, onClick = { menuOpen = false; vm.markUnread() })
                        DropdownMenuItem(text = { Text(if (archived) "Unarchive" else "Archive") }, onClick = { menuOpen = false; vm.setArchived(!archived) })
                        DropdownMenuItem(text = { Text("Move to category…") }, onClick = { menuOpen = false; moving = true })
                        DropdownMenuItem(text = { Text(if (blocked) "Unblock" else "Block") }, onClick = { menuOpen = false; vm.setBlocked(!blocked) })
                        DropdownMenuItem(text = { Text("Delete conversation", color = LL2.Debit) }, onClick = { menuOpen = false; confirmDelete = true })
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().then(Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                KeepThreadPosition(listState, rows, focusMessageId)
                // Reversed, so the list starts out on the last message and stays on it when the keyboard opens.
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                ) {
                    items(rows, key = { it.key }) { item ->
                        when (item) {
                            is ThreadItem.DayHeader -> DayChip(item)
                            is ThreadItem.Bubble -> MessageBubble(
                                bubble = item,
                                smart = if (item.outgoing) null else smart[item.message.id],
                                onOpenTransaction = openTransaction,
                                onClick = {
                                    val linked = item.message.transactionId
                                    when {
                                        item.message.status == MessageStatus.FAILED -> {
                                            vm.retry(item.message)
                                            listState.requestScrollToItem(0)
                                        }
                                        linked != null -> openTransaction(linked)
                                    }
                                },
                                onLongClick = { sheetFor = item },
                            )
                        }
                    }
                }
                UnreadPill(unreadOnOpen, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
            }
            if (conv?.isBlocked == true) {
                Text(
                    "You blocked this sender.",
                    color = LL2.TextMuted,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            } else if (state.canReply) {
                Composer(
                    draft = state.draft,
                    segments = state.segments,
                    sims = if (state.showSimPicker) state.sims else emptyList(),
                    selectedSubId = state.selectedSubId,
                    onDraftChange = vm::onDraftChange,
                    onSelectSim = vm::selectSim,
                    onSend = {
                        vm.send()
                        listState.requestScrollToItem(0)
                    },
                )
            } else {
                Text(
                    "This sender doesn't accept replies.",
                    color = LL2.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        }
    }

    sheetFor?.let { bubble ->
        val msg = bubble.message
        ModalBottomSheet(onDismissRequest = { sheetFor = null }, containerColor = LL2.Surface1, shape = LL2.RadiusSheet) {
            SheetBarIcons()
            Column(Modifier.padding(bottom = 24.dp)) {
                SheetAction(Icons.Filled.ContentCopy, "Copy text") { vm.copy(msg); sheetFor = null }
                SheetAction(if (msg.isStarred) Icons.Filled.StarBorder else Icons.Filled.Star, if (msg.isStarred) "Unstar" else "Star") {
                    vm.toggleStar(msg); sheetFor = null
                }
                SheetAction(Icons.Filled.Info, "Details") { infoFor = bubble; sheetFor = null }
                SheetAction(Icons.Filled.Delete, "Delete message", destructive = true) { vm.deleteMessage(msg); sheetFor = null }
            }
        }
    }
    if (moving) {
        ModalBottomSheet(onDismissRequest = { moving = false }, containerColor = LL2.Surface1, shape = LL2.RadiusSheet) {
            SheetBarIcons()
            Column(Modifier.padding(bottom = 24.dp)) {
                Text("Always show this sender in…", color = LL2.TextMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                MOVABLE_CATEGORIES.forEach { cat ->
                    SheetAction(Icons.Filled.Label, InboxCategories.label(cat)) { vm.moveTo(cat); moving = false }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete conversation?") },
            text = { Text("All messages with ${state.title} will be deleted from this phone. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteThread() }) { Text("Delete", color = LL2.Debit) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = LL2.Surface1,
        )
    }
    infoFor?.let { bubble ->
        val msg = bubble.message
        AlertDialog(
            onDismissRequest = { infoFor = null },
            title = { Text("Message details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (bubble.outgoing) "To: ${msg.address}" else "From: ${msg.address}")
                    Text("Time: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(msg.timestamp))}")
                    if (bubble.outgoing) Text("Status: ${statusLabel(msg.status)}")
                    msg.category?.let { Text("Category: ${InboxCategories.label(it)}") }
                }
            },
            confirmButton = { TextButton(onClick = { infoFor = null }) { Text("OK") } },
            containerColor = LL2.Surface1,
        )
    }
}

/**
 * Keeps the reader's place in the reversed list without ever animating (see [ThreadScroll]). Must be
 * composed next to the LazyColumn: the side effect then runs before the new [rows] are measured,
 * while [listState] still holds the old position.
 */
@Composable
private fun KeepThreadPosition(listState: LazyListState, rows: List<ThreadItem>, focusMessageId: Long?) {
    // Saved, so coming back from Transaction Detail or rotating doesn't jump to the focus again.
    var focusDone by rememberSaveable(focusMessageId) { mutableStateOf(focusMessageId == null) }
    var newestKey by rememberSaveable { mutableStateOf<String?>(null) }
    val bottomSlop = with(LocalDensity.current) { 24.dp.roundToPx() }
    SideEffect {
        val newest = rows.firstOrNull()?.key ?: return@SideEffect
        if (!focusDone) {
            focusDone = true
            ThreadScroll.rowOf(rows, focusMessageId)?.let { listState.requestScrollToItem(it) }
        } else if (newest != newestKey) {
            val offset = listState.firstVisibleItemScrollOffset
            ThreadScroll.rowAfterArrival(
                rows = rows,
                lastNewestKey = newestKey,
                row = listState.firstVisibleItemIndex,
                offset = offset,
                bottomSlop = bottomSlop,
                laidOut = listState.layoutInfo.totalItemsCount > 0,
            )?.let { row -> listState.requestScrollToItem(row, if (row == 0) 0 else offset) }
        }
        newestKey = newest
    }
}

/** "3 unread" toast over the top of the thread; [count] 0 fades it out. */
@Composable
private fun UnreadPill(count: Int, modifier: Modifier = Modifier) {
    Crossfade(count, modifier, label = "unreadPill") { n ->
        if (n > 0) {
            Text(
                "$n unread",
                color = LL2.OnPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = unreadDescription(n)
                    }
                    .clip(LL2.RadiusChip)
                    .background(LL2.Primary)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

internal fun unreadDescription(count: Int): String = if (count == 1) "1 unread message" else "$count unread messages"

@Composable
private fun DayChip(item: ThreadItem.DayHeader) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            dayLabel(item.day),
            color = LL2.TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.clip(LL2.RadiusChip).background(LL2.Surface1).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    bubble: ThreadItem.Bubble,
    smart: SmartBubble?,
    onOpenTransaction: (Long) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val msg = bubble.message
    val out = bubble.outgoing
    val failed = msg.status == MessageStatus.FAILED
    val shape = if (out) RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp) else RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (out) Arrangement.End else Arrangement.Start) {
        Column(
            horizontalAlignment = if (out) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = if (smart != null) 320.dp else 300.dp),
        ) {
            if (smart != null) {
                SmartBubbleView(smart, msg.body, onOpenTransaction = onOpenTransaction, onLongClick = onLongClick)
            } else Column(
                Modifier
                    .clip(shape)
                    .background(if (out) LL2.BubbleSent else LL2.BubbleReceived)
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                val amount = bubble.item.txnAmountMinor
                if (amount != null) {
                    // The chip is translucent; Surface1 under it keeps the amount readable on the bubble.
                    AmountChip(
                        amount, bubble.item.txnDirection, bubble.item.txnCurrency,
                        Modifier.padding(bottom = 4.dp).background(LL2.Surface1, LL2.RadiusChip),
                    )
                }
                Text(msg.body, color = if (out) LL2.OnBubbleSent else LL2.OnBubbleReceived, fontSize = 15.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                if (msg.isStarred) Icon(Icons.Filled.Star, "Starred", tint = LL2.Warning, modifier = Modifier.size(12.dp))
                Text(bubbleTime(msg.timestamp), color = LL2.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                if (out) {
                    SendStatusIcon(msg.status)
                    if (failed) Text(statusLabel(msg.status), color = LL2.Debit, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
internal fun Composer(
    draft: String,
    segments: Int,
    sims: List<SimInfo>,
    selectedSubId: Int?,
    onDraftChange: (String) -> Unit,
    onSelectSim: (Int) -> Unit,
    onSend: () -> Unit,
) {
    var simMenu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(LL2.Bg).padding(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (sims.isNotEmpty()) {
            Box {
                val current = sims.firstOrNull { it.subId == selectedSubId } ?: sims.first()
                IconButton(onClick = { simMenu = true }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.SimCard, "Choose SIM", tint = LL2.Primary, modifier = Modifier.size(18.dp))
                        Text("SIM ${current.slotIndex + 1}", color = LL2.TextMuted, fontSize = 9.sp)
                    }
                }
                DropdownMenu(expanded = simMenu, onDismissRequest = { simMenu = false }) {
                    sims.forEach { sim ->
                        DropdownMenuItem(
                            text = { Text("SIM ${sim.slotIndex + 1} · ${sim.label}", fontWeight = if (sim.subId == current.subId) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { simMenu = false; onSelectSim(sim.subId) },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            placeholder = { Text("Text message", color = LL2.TextMuted) },
            modifier = Modifier.weight(1f),
            maxLines = 5,
            shape = LL2.RadiusCard,
            supportingText = if (segments > 1 || draft.length > 120) {
                { Text("${draft.length} chars · $segments SMS", color = LL2.TextMuted, fontSize = 11.sp) }
            } else null,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = LL2.Surface1,
                unfocusedContainerColor = LL2.Surface1,
                focusedBorderColor = LL2.Primary,
                unfocusedBorderColor = LL2.Outline,
                focusedTextColor = LL2.Text,
                unfocusedTextColor = LL2.Text,
                cursorColor = LL2.Primary,
            ),
        )
        Spacer(Modifier.size(6.dp))
        IconButton(
            onClick = onSend,
            enabled = draft.isNotBlank(),
            modifier = Modifier.padding(bottom = 4.dp).size(48.dp),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = LL2.Primary,
                contentColor = LL2.OnPrimary,
                disabledContainerColor = LL2.Surface2,
                disabledContentColor = LL2.TextMuted,
            ),
        ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
    }
}
