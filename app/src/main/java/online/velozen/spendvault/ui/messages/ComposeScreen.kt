package online.velozen.spendvault.ui.messages

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import online.velozen.spendvault.ui.theme.LL2

/** New chat with contact picker (SPEC §6 screen 7; MSG-7). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class, ExperimentalLayoutApi::class)
@Composable
fun ComposeScreen(
    vm: ComposeViewModel,
    onBack: () -> Unit,
    onOpenThread: (Long) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val contactsPermission = rememberPermissionState(Manifest.permission.READ_CONTACTS)

    LaunchedEffect(contactsPermission.status.isGranted) {
        vm.onContactsPermissionChanged(contactsPermission.status.isGranted)
    }
    LaunchedEffect(vm) {
        vm.eventFlow.collect { e ->
            when (e) {
                is ComposeEvent.OpenThread -> onOpenThread(e.threadId)
                ComposeEvent.Done -> onBack()
                is ComposeEvent.Error -> Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
                is ComposeEvent.SendViaSystemApp -> {
                    val uri = Uri.parse("smsto:" + e.addresses.joinToString(";") { Uri.encode(it) })
                    runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", e.body)) }
                        .onFailure { Toast.makeText(context, "No SMS app found", Toast.LENGTH_LONG).show() }
                    onBack()
                }
            }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = LL2.Surface1,
        unfocusedContainerColor = LL2.Surface1,
        focusedBorderColor = LL2.Primary,
        unfocusedBorderColor = LL2.Outline,
        focusedTextColor = LL2.Text,
        unfocusedTextColor = LL2.Text,
        cursorColor = LL2.Primary,
    )

    Scaffold(containerColor = LL2.Bg, contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = { BackBar("New message", onBack) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().then(Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))) {
            if (state.recipients.isNotEmpty()) {
                FlowRow(
                    Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.recipients.forEach { r ->
                        InputChip(
                            selected = true,
                            onClick = { vm.removeRecipient(r) },
                            label = { Text(r.label) },
                            trailingIcon = { Icon(Icons.Filled.Close, "Remove ${r.label}", modifier = Modifier.size(16.dp)) },
                            shape = LL2.RadiusChip,
                            colors = InputChipDefaults.inputChipColors(
                                selectedContainerColor = LL2.Surface2,
                                selectedLabelColor = LL2.Text,
                            ),
                        )
                    }
                }
            }
            OutlinedTextField(
                value = state.query,
                onValueChange = vm::onQueryChange,
                label = { Text("To: name or number") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { vm.addRaw() }),
                trailingIcon = {
                    if (ComposeViewModel.isDialable(state.query)) {
                        TextButton(onClick = { vm.addRaw() }) { Text("Add", color = LL2.Primary) }
                    }
                },
                colors = fieldColors,
                shape = LL2.RadiusCard,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (!state.hasContactsPermission) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.PersonAdd, null, tint = LL2.TextMuted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Allow contacts to search by name.", color = LL2.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { contactsPermission.launchPermissionRequest() }) { Text("Allow", color = LL2.Primary) }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(state.suggestions, key = { it.number }) { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { vm.addContact(c) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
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
            Composer(
                draft = state.body,
                segments = state.segments,
                sims = if (state.showSimPicker) state.sims else emptyList(),
                selectedSubId = state.selectedSubId,
                onDraftChange = vm::onBodyChange,
                onSelectSim = vm::selectSim,
                onSend = { if (state.canSend) vm.send() },
            )
        }
    }
}
