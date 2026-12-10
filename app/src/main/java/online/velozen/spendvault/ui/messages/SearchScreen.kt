package online.velozen.spendvault.ui.messages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2

/** Global search over conversations, messages (FTS) and contacts (SPEC §6 screen 8; MSG-10). */
@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onBack: () -> Unit,
    onOpenThread: (Long) -> Unit,
    onComposeTo: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Scaffold(
        containerColor = LL2.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = LL2.Text) }
                TextField(
                    value = state.query,
                    onValueChange = vm::onQueryChange,
                    placeholder = { Text("Search messages", color = LL2.TextMuted) },
                    singleLine = true,
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { vm.onQueryChange("") }) { Icon(Icons.Filled.Close, "Clear", tint = LL2.TextMuted) }
                        }
                    },
                    shape = LL2.RadiusCard,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = LL2.Surface1,
                        unfocusedContainerColor = LL2.Surface1,
                        focusedIndicatorColor = LL2.Bg.copy(alpha = 0f),
                        unfocusedIndicatorColor = LL2.Bg.copy(alpha = 0f),
                        focusedTextColor = LL2.Text,
                        unfocusedTextColor = LL2.Text,
                        cursorColor = LL2.Primary,
                    ),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(InboxTab.entries.toList(), key = { it.name }) { tab ->
                    FilterChip(
                        selected = state.category == tab.category,
                        onClick = { vm.setCategory(tab.category) },
                        label = { Text(tab.label) },
                        shape = LL2.RadiusChip,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = LL2.Surface1,
                            labelColor = LL2.TextMuted,
                            selectedContainerColor = LL2.Primary,
                            selectedLabelColor = LL2.OnPrimary,
                        ),
                    )
                }
            }
            if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth(), color = LL2.Primary)
            when {
                state.query.isBlank() -> Hint("Search names, numbers and message text. Everything stays on this phone.")
                !state.searching && state.isEmpty -> Hint("No results for “${state.query}”")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    if (state.conversations.isNotEmpty()) {
                        item { Header("Conversations") }
                        items(state.conversations, key = { "c${it.threadId}" }) { row ->
                            ConversationRowItem(row, onClick = { onOpenThread(row.threadId) }, onLongClick = {})
                        }
                    }
                    if (state.messages.isNotEmpty()) {
                        item { Header("Messages") }
                        items(state.messages, key = { "m${it.message.id}" }) { hit ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onOpenThread(hit.message.threadId) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                SenderAvatar(hit.threadTitle, hit.message.address, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(hit.threadTitle, color = LL2.Text, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text(shortTime(hit.message.timestamp), color = LL2.TextMuted, fontSize = 12.sp)
                                    }
                                    Text(hit.message.body, color = LL2.TextMuted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (state.contacts.isNotEmpty()) {
                        item { Header("Contacts") }
                        items(state.contacts, key = { "p${it.number}" }) { c ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onComposeTo(c.number) }.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SenderAvatar(c.name, c.number, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(c.name, color = LL2.Text, fontWeight = FontWeight.SemiBold)
                                    Text(c.number, color = LL2.TextMuted, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, color = LL2.TextMuted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = LL2.TextMuted)
    }
}

/** OTPs tab placeholder until the OTP vault (P0-c) lands. */
@Composable
fun OtpPlaceholderScreen() {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Lock, null, tint = LL2.Otp, modifier = Modifier.size(48.dp))
            Text("OTP vault", color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(
                "One-time codes will collect here, ready to copy, and expire on their own.",
                color = LL2.TextMuted,
            )
        }
    }
}
