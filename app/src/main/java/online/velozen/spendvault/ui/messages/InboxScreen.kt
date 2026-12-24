package online.velozen.spendvault.ui.messages

import online.velozen.spendvault.ui.theme.SheetBarIcons
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.MarkChatRead
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.messaging.InboxCategories
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.ui.offers.OffersFeed
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.txn.InboxOtpChip
import online.velozen.spendvault.ui.txn.InboxTxnChip

/** Messages tab root: smart-tab inbox (SPEC §6 screen 4). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    vm: InboxViewModel,
    isDefaultSmsApp: Boolean,
    onOpenThread: (Long) -> Unit,
    onCompose: () -> Unit,
    onSearch: () -> Unit,
    onArchived: () -> Unit,
    onSpamBlocked: () -> Unit,
    onSettings: () -> Unit,
    onMakeDefault: () -> Unit,
    onOpenTransaction: ((Long) -> Unit)? = null,
    /** Active one-time codes, shown above the conversations while the OTP chip is selected. */
    activeOtps: @Composable () -> Unit = {},
    /** Opens a thread at one message (offer cards). */
    onOpenMessage: (threadId: Long, messageId: Long) -> Unit = { threadId, _ -> onOpenThread(threadId) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }

    UndoDeleteSnackbar(state.pendingDeleteThreadId, snackbar, vm)

    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            online.velozen.spendvault.ui.components.TabHeader(title = "Messages", onOpenSettings = onSettings, modifier = Modifier.statusBarsPadding()) {
                online.velozen.spendvault.ui.components.HeaderAction(Icons.Filled.Search, "Search messages", onSearch)
                Box {
                    online.velozen.spendvault.ui.components.HeaderAction(Icons.Filled.MoreVert, "More") { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Mark all as read") },
                            leadingIcon = { Icon(Icons.Filled.MarkChatRead, null) },
                            enabled = state.unreadInView > 0,
                            onClick = { menuOpen = false; vm.markAllRead() },
                        )
                        DropdownMenuItem(text = { Text("Archived") }, onClick = { menuOpen = false; onArchived() })
                        DropdownMenuItem(text = { Text("Spam & blocked") }, onClick = { menuOpen = false; onSpamBlocked() })
                    }
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCompose, containerColor = LL2.Primary, contentColor = LL2.OnPrimary) {
                Icon(Icons.Filled.Edit, contentDescription = "New message")
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            online.velozen.spendvault.ui.components.SyncStatusBanner()
            if (!isDefaultSmsApp) CompanionBanner(onMakeDefault)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "unread-only") {
                    FilterChip(
                        selected = state.unreadOnly,
                        onClick = { vm.setUnreadOnly(!state.unreadOnly) },
                        label = { Text("Unread") },
                        leadingIcon = { Icon(Icons.Filled.MarkChatUnread, null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape,
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = LL2.Surface1,
                            labelColor = LL2.TextMuted,
                            iconColor = LL2.TextMuted,
                            selectedContainerColor = LL2.Primary,
                            selectedLabelColor = LL2.OnPrimary,
                            selectedLeadingIconColor = LL2.OnPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 36.dp),
                    )
                }
                items(state.tabs, key = { it.tab.name }) { tc ->
                    val selected = tc.tab == state.selectedTab
                    FilterChip(
                        selected = selected,
                        onClick = { vm.selectTab(tc.tab) },
                        label = { Text(if (tc.unread > 0) "${tc.tab.label} · ${tc.unread}" else tc.tab.label) },
                        shape = CircleShape,
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = LL2.Surface1,
                            labelColor = LL2.TextMuted,
                            selectedContainerColor = LL2.Primary,
                            selectedLabelColor = LL2.OnPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 36.dp),
                    )
                }
            }
            if (state.selectedTab == InboxTab.OFFERS) {
                OffersFeed(state.unreadOnly, state.pendingDeleteThreadId, onOpenMessage) { row, dismiss -> ThreadActionSheet(row, vm, dismiss) }
            } else ConversationList(
                rows = state.rows,
                loaded = state.loaded,
                emptyText = when {
                    state.unreadOnly && state.selectedTab == InboxTab.ALL -> "No unread conversations"
                    state.unreadOnly -> "Nothing unread in ${state.selectedTab.label}"
                    state.selectedTab == InboxTab.ALL -> "No conversations yet"
                    else -> "Nothing in ${state.selectedTab.label}"
                },
                vm = vm,
                onOpenThread = onOpenThread,
                onOpenTransaction = onOpenTransaction,
                header = if (state.selectedTab == InboxTab.OTP) activeOtps else null,
            )
        }
    }
}

/** Archived conversations (SPEC §6 screen 10). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedScreen(vm: InboxViewModel, onBack: () -> Unit, onOpenThread: (Long) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    UndoDeleteSnackbar(state.pendingDeleteThreadId, snackbar, vm)
    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { BackBar("Archived", onBack) },
    ) { padding ->
        Box(Modifier.padding(padding).navigationBarsPadding()) {
            ConversationList(state.rows, state.loaded, "No archived conversations", vm, onOpenThread)
        }
    }
}

/** Spam & blocked (SPEC §6 screen 9; MSG-11). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamBlockedScreen(vm: InboxViewModel, onBack: () -> Unit, onOpenThread: (Long) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    UndoDeleteSnackbar(state.pendingDeleteThreadId, snackbar, vm)
    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { BackBar("Spam & blocked", onBack) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().navigationBarsPadding()) {
            item { SectionHeader("Spam") }
            if (state.rows.isEmpty()) item { EmptyLine("No spam") }
            items(state.rows, key = { "s${it.threadId}" }) { row ->
                ConversationRowItem(row, onClick = { onOpenThread(row.threadId) }, onLongClick = {}) {
                    TextButton(onClick = { vm.notSpam(row) }) { Text("Not spam", color = LL2.Primary) }
                }
            }
            item { SectionHeader("Blocked") }
            if (state.blockedRows.isEmpty()) item { EmptyLine("No blocked senders") }
            items(state.blockedRows, key = { "b${it.threadId}" }) { row ->
                ConversationRowItem(row, onClick = { onOpenThread(row.threadId) }, onLongClick = {}) {
                    TextButton(onClick = { vm.setBlocked(row.threadId, false) }) { Text("Unblock", color = LL2.Primary) }
                }
            }
        }
    }
}

@Composable
private fun UndoDeleteSnackbar(pending: Long?, snackbar: SnackbarHostState, vm: InboxViewModel) {
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        val result = snackbar.showSnackbar("Conversation deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) vm.undoDelete()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    // Messaging screens are edge-to-edge, so the shared header clears the status bar here.
    online.velozen.spendvault.ui.components.SubScreenHeader(
        title = title,
        onBack = onBack,
        modifier = Modifier.background(LL2.Bg).statusBarsPadding(),
        actions = { actions() },
    )
}

@Composable
private fun CompanionBanner(onMakeDefault: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(LL2.RadiusCard)
            .background(LL2.Surface1)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Companion mode: replies open your SMS app. Make CleanSMS the default to send and get notifications here.",
            color = LL2.TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onMakeDefault) { Text("Set default", color = LL2.Primary) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationList(
    rows: List<ConversationRow>,
    loaded: Boolean,
    emptyText: String,
    vm: InboxViewModel,
    onOpenThread: (Long) -> Unit,
    onOpenTransaction: ((Long) -> Unit)? = null,
    /** Scrolls with the rows, above them. */
    header: (@Composable () -> Unit)? = null,
) {
    var sheetFor by remember { mutableStateOf<ConversationRow?>(null) }
    // A list with a header starts at its top instead of keeping the scroll position of another tab.
    val listState = key(header != null) { rememberLazyListState() }
    if (loaded && rows.isEmpty() && header == null) {
        EmptyConversations(emptyText, Modifier.fillMaxSize())
    } else {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 88.dp)) {
            if (header != null) {
                // Never zero-height: the list would skip it and later content would open off screen.
                item(key = "header") { Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) { header() } }
                if (loaded && rows.isEmpty()) {
                    item(key = "empty") { EmptyConversations(emptyText, Modifier.fillParentMaxWidth().fillParentMaxHeight(0.6f)) }
                }
            }
            items(rows, key = { it.threadId }) { row ->
                ConversationRowItem(
                    row,
                    onClick = { onOpenThread(row.threadId) },
                    onLongClick = { sheetFor = row },
                    onOpenTransaction = onOpenTransaction,
                )
                HorizontalDivider(Modifier.padding(start = 72.dp), thickness = 0.5.dp, color = LL2.Outline)
            }
        }
    }
    sheetFor?.let { row ->
        ModalBottomSheet(onDismissRequest = { sheetFor = null }, containerColor = LL2.Surface1, shape = LL2.RadiusSheet) {
            SheetBarIcons()
            ThreadActionSheet(row, vm) { sheetFor = null }
        }
    }
}

@Composable
private fun EmptyConversations(text: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.AutoMirrored.Filled.Chat, null, tint = LL2.TextMuted, modifier = Modifier.size(40.dp))
            Spacer(Modifier.size(8.dp))
            Text(text, color = LL2.TextMuted)
        }
    }
}

/** Long-press actions on a thread (SPEC MSG-9, INB-4). */
@Composable
private fun ThreadActionSheet(row: ConversationRow, vm: InboxViewModel, dismiss: () -> Unit) {
    var moving by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 24.dp)) {
        Text(row.title, color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (moving) {
            Text("Always show this sender in…", color = LL2.TextMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            MOVABLE_CATEGORIES.forEach { cat ->
                SheetAction(Icons.Filled.Label, InboxCategories.label(cat)) { vm.moveTo(row, cat); dismiss() }
            }
            return@Column
        }
        SheetAction(Icons.Filled.PushPin, if (row.isPinned) "Unpin" else "Pin") { vm.setPinned(row.threadId, !row.isPinned); dismiss() }
        SheetAction(
            if (row.isMuted) Icons.Outlined.NotificationsActive else Icons.Filled.NotificationsOff,
            if (row.isMuted) "Unmute" else "Mute",
        ) { vm.setMuted(row.threadId, !row.isMuted); dismiss() }
        if (row.unreadCount > 0) {
            SheetAction(Icons.Filled.MarkChatRead, "Mark as read") { vm.markRead(row.threadId); dismiss() }
        } else {
            SheetAction(Icons.Filled.MarkChatUnread, "Mark as unread") { vm.markUnread(row.threadId); dismiss() }
        }
        SheetAction(if (row.isArchived) Icons.Filled.Unarchive else Icons.Filled.Archive, if (row.isArchived) "Unarchive" else "Archive") {
            vm.setArchived(row.threadId, !row.isArchived); dismiss()
        }
        SheetAction(Icons.Filled.Label, "Move to category…") { moving = true }
        SheetAction(Icons.Filled.Block, if (row.isBlocked) "Unblock" else "Block") { vm.setBlocked(row.threadId, !row.isBlocked); dismiss() }
        SheetAction(Icons.Filled.Delete, "Delete", destructive = true) { vm.requestDelete(row.threadId); dismiss() }
    }
}

@Composable
internal fun SheetAction(icon: ImageVector, label: String, destructive: Boolean = false, onClick: () -> Unit) {
    val tint = if (destructive) LL2.Debit else LL2.Text
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, color = tint)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationRowItem(
    row: ConversationRow,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenTransaction: ((Long) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val unread = row.unreadCount > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SenderAvatar(row.title, row.address)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The title group takes all spare width so every time sits on the right edge.
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.title,
                    color = LL2.Text,
                    fontFamily = JakartaSans,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.isPinned) Icon(Icons.Filled.PushPin, "Pinned", tint = LL2.TextMuted, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                if (row.isMuted) Icon(Icons.Filled.NotificationsOff, "Muted", tint = LL2.TextMuted, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                }
                Text(shortTime(row.timestamp), modifier = Modifier.padding(start = 8.dp), color = if (unread) LL2.Primary else LL2.TextMuted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.snippet,
                    color = if (unread) LL2.Text else LL2.TextMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (row.txnAmountMinor != null) {
                    InboxTxnChip(
                        row.txnAmountMinor, row.txnDirection, row.txnCurrency, row.snippet,
                        Modifier.padding(start = 6.dp),
                        onClick = row.txnId?.let { id -> onOpenTransaction?.let { open -> { open(id) } } },
                    )
                } else if (row.otpCode != null) {
                    InboxOtpChip(row.otpCode, Modifier.padding(start = 6.dp))
                }
                if (unread) {
                    Box(
                        Modifier.padding(start = 6.dp).size(20.dp).clip(CircleShape).background(LL2.Primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (row.unreadCount > 99) "99" else row.unreadCount.toString(), color = LL2.OnPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun SectionHeader(text: String) {
    Column {
        Text(text, color = LL2.TextMuted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
        HorizontalDivider(color = LL2.Outline)
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, color = LL2.TextMuted, modifier = Modifier.padding(16.dp))
}

/** Targets of "Move to category" (INB-4). */
internal val MOVABLE_CATEGORIES = listOf(
    MessageCategory.PERSONAL,
    MessageCategory.TRANSACTIONS,
    MessageCategory.OTP,
    MessageCategory.OFFERS,
    MessageCategory.BILLS,
    MessageCategory.SPAM,
)
