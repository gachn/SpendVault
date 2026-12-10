package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import online.velozen.spendvault.data.prefs.Plan
import online.velozen.spendvault.data.prefs.ThemeMode
import online.velozen.spendvault.ui.components.ElevatedSurfaceCard
import online.velozen.spendvault.ui.components.SectionHeader
import online.velozen.spendvault.ui.viewmodel.SettingsViewModel
import online.velozen.spendvault.config.RemoteConfigManager

/** Grace-period choices (seconds → label) for the app-lock re-lock delay. */
internal val GRACE_OPTIONS = listOf(
    0 to "Instant",
    30 to "30s",
    60 to "1 min",
    300 to "5 min",
)

/** Groups of the pre-2.0 settings list, now shown as sub-screens of the two-group Settings home. */
enum class SettingsSection { PLAN, APPEARANCE, SECURITY, MERCHANTS, SAVINGS, BACKUP, DATA, SMS_FILTER, CURRENCY, AI, PRIVACY, PATTERNS, DEVELOPER }

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit = {},
    onOpenMerchants: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onOpenPatterns: () -> Unit = {},
    onOpenSenders: () -> Unit = {},
    onOpenDebug: () -> Unit = {},
    /** Which legacy groups to show; the two-group Settings home opens subsets of this list. */
    sections: Set<SettingsSection> = SettingsSection.entries.toSet(),
    title: String = "Settings",
) {
    val patterns by vm.patterns.collectAsStateWithLifecycle()
    val appearance by vm.appearance.collectAsStateWithLifecycle()
    val security by vm.security.collectAsStateWithLifecycle()
    val smsFilter by vm.smsFilter.collectAsStateWithLifecycle()
    val plan by vm.plan.collectAsStateWithLifecycle()
    val ai by vm.aiPrefs.collectAsStateWithLifecycle()
    val aiModels by vm.aiModels.collectAsStateWithLifecycle()
    val backupState by vm.backupState.collectAsStateWithLifecycle()
    val lastBackupAt by vm.lastBackupAt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val remoteConfig = RemoteConfigManager.getInstance()

    LaunchedEffect(Unit) { remoteConfig.fetchAndActivate() }

    // Encrypted backup/restore (issue #13). A picked file uri + mode opens the password dialog.
    var pendingExportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val exportPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null) pendingExportUri = uri }
    val importPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) pendingImportUri = uri }

    androidx.compose.runtime.LaunchedEffect(backupState) {
        when (val s = backupState) {
            is SettingsViewModel.BackupState.Done -> {
                android.widget.Toast.makeText(context, s.message, android.widget.Toast.LENGTH_SHORT).show()
                vm.consumeBackupState()
            }
            is SettingsViewModel.BackupState.Failed -> {
                android.widget.Toast.makeText(context, s.message, android.widget.Toast.LENGTH_LONG).show()
                vm.consumeBackupState()
            }
            else -> {}
        }
    }

    pendingExportUri?.let { uri ->
        BackupPasswordDialog(
            confirm = true,
            onDismiss = { pendingExportUri = null },
            onConfirm = { pwd -> pendingExportUri = null; vm.exportBackup(context, uri, pwd) },
        )
    }
    pendingImportUri?.let { uri ->
        BackupPasswordDialog(
            confirm = false,
            onDismiss = { pendingImportUri = null },
            onConfirm = { pwd -> pendingImportUri = null; vm.importBackup(context, uri, pwd) },
        )
    }


    Column(Modifier.fillMaxSize()) {
        online.velozen.spendvault.ui.components.SubScreenHeader(title = title, onBack = onBack)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {

            if (SettingsSection.PLAN in sections) {
                item { SectionHeader("Plan") }
                item {
                    ElevatedSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SegmentedChoice(
                                options = Plan.entries,
                                selected = plan,
                                label = { it.label },
                                onSelect = { vm.setPlan(it) },
                            )
                            Text(
                                if (plan == Plan.FREE) {
                                    "Free parses SMS entirely on-device with pattern matching — no message " +
                                        "ever leaves your phone. Switch to Premium to let an AI model recognise " +
                                        "message patterns it doesn't already know, using a stronger model."
                                } else {
                                    "Premium tries an AI model first for SMS pattern recognition, categorisation " +
                                        "and sender/promo checks, falling back to the same on-device heuristics " +
                                        "Free uses if AI is unavailable. No payment is required yet — this is a " +
                                        "preview switch."
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.APPEARANCE in sections) {
                item { SectionHeader("Appearance") }
                item {
                    ElevatedSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Theme", style = MaterialTheme.typography.titleSmall)
                            SegmentedChoice(
                                options = ThemeMode.entries,
                                selected = appearance.themeMode,
                                label = { it.label },
                                onSelect = { vm.setThemeMode(it) },
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text("Dynamic colour", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            "Match your wallpaper (Material You) instead of the SpendVault palette.",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = appearance.dynamicColor,
                                        onCheckedChange = { vm.setDynamicColor(it) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (SettingsSection.SECURITY in sections) {
                item { SectionHeader("Security") }
                item {
                    ElevatedSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text("App lock", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "Require fingerprint, face or device PIN to open SpendLens.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = security.appLockEnabled,
                                    onCheckedChange = { enable ->
                                        if (!enable) {
                                            vm.setAppLockEnabled(false)
                                            return@Switch
                                        }
                                        val authenticators =
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                                                BIOMETRIC_STRONG or DEVICE_CREDENTIAL
                                            else BIOMETRIC_WEAK
                                        val bmResult = BiometricManager.from(context)
                                            .canAuthenticate(authenticators)
                                        if (bmResult == BiometricManager.BIOMETRIC_SUCCESS) {
                                            vm.setAppLockEnabled(true)
                                        } else {
                                            // No biometric / PIN enrolled — send user to system enrollment.
                                            val enrollIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                                                    putExtra(
                                                        Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                                        authenticators,
                                                    )
                                                }
                                            } else {
                                                @Suppress("DEPRECATION")
                                                Intent(Settings.ACTION_SECURITY_SETTINGS)
                                            }
                                            context.startActivity(enrollIntent)
                                        }
                                    },
                                )
                            }
                            if (security.appLockEnabled) {
                                Text("Re-lock after", style = MaterialTheme.typography.titleSmall)
                                SegmentedChoice(
                                    options = GRACE_OPTIONS,
                                    selected = GRACE_OPTIONS.firstOrNull { it.first == security.gracePeriodSec } ?: GRACE_OPTIONS[1],
                                    label = { it.second },
                                    onSelect = { vm.setGracePeriod(it.first) },
                                )
                            }
                        }
                    }
                }
            }

            if (SettingsSection.MERCHANTS in sections) {
                item { SectionHeader("Merchants") }
                item {
                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenMerchants() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Manage merchants", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Edit names, categories, expense setting and matched tokens.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.SAVINGS in sections) {
                item { SectionHeader("Savings") }
                item {
                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenGoals() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Savings goals", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Track progress toward a target like a vacation or emergency fund.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.BACKUP in sections) {
                item { SectionHeader("Backup & restore") }
                item {
                    val working = backupState is SettingsViewModel.BackupState.Working
                    val tsFmt = remember { java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()) }
                    ElevatedSurfaceCard {
                        Column {
                            Text(
                                "Encrypted, offline backup. Choose a password — it's the only way to restore, " +
                                    "and SpendLens can't recover it. Nothing is uploaded.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    val name = "spendlens-backup-${java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())}.slb"
                                    exportPicker.launch(name)
                                },
                                enabled = !working,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Create encrypted backup") }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { importPicker.launch(arrayOf("*/*")) },
                                enabled = !working,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Restore from backup") }
                            if (working) {
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Working…", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                lastBackupAt?.let { "Last backup: ${tsFmt.format(java.util.Date(it))}" } ?: "No backup yet",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.DATA in sections) {
                item { SectionHeader("Data") }
                item {
                    ElevatedSurfaceCard {
                        Column {
                            Button(onClick = { vm.reimport(context) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Re-scan SMS inbox")
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { vm.clearTransactions() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Clear parsed transactions")
                            }
                        }
                    }
                }
            }

            if (SettingsSection.SMS_FILTER in sections) {
                item { SectionHeader("SMS Filtering") }
                item {
                    ElevatedSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        "Financial senders only",
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        "Only treat SMS from recognised banks and financial services " +
                                            "as transactions. Messages from other senders are ignored.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = smsFilter.financialSendersOnly,
                                    onCheckedChange = { vm.setFinancialSendersOnly(it) },
                                )
                            }
                            if (smsFilter.financialSendersOnly) {
                                Text(
                                    "Re-scan your inbox after changing this setting to apply it to " +
                                        "previously received messages.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            HorizontalDivider()

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        "Predict merchant names",
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        "Look up unknown merchants against an online company directory to " +
                                            "guess a brand name. Off by default — it can invent names with no " +
                                            "reference in the SMS. Sends the merchant token off-device.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = smsFilter.merchantPredictionEnabled,
                                    onCheckedChange = { vm.setMerchantPrediction(it) },
                                )
                            }
                        }
                    }
                }

                item {
                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenSenders() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("SMS senders", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "View all senders classified as financial or non-financial by the system.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.CURRENCY in sections) {
                item { SectionHeader("Currency") }
                item {
                    var showCurrencyDialog by remember { mutableStateOf(false) }
                    val resolvedCurrency by vm.resolvedPrimaryCurrency.collectAsStateWithLifecycle()
                    val currencyPrefs by vm.currencyPrefs.collectAsStateWithLifecycle()
                    val recomputeState by vm.recomputeState.collectAsStateWithLifecycle()

                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { showCurrencyDialog = true },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Primary currency", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "$resolvedCurrency — ${online.velozen.spendvault.ui.util.Money.currencyName(resolvedCurrency)}" +
                                        if (currencyPrefs.primaryCurrencyOverride == null) " (auto-detected)" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "Foreign-currency SMS are converted to this currency for totals.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (recomputeState is SettingsViewModel.CurrencyRecomputeState.Working) {
                                CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (showCurrencyDialog) {
                        CurrencyPickerDialog(
                            detected = vm.detectedCurrency(),
                            current = currencyPrefs.primaryCurrencyOverride,
                            onSelect = { code ->
                                vm.setPrimaryCurrency(code)
                                showCurrencyDialog = false
                            },
                            onDismiss = { showCurrencyDialog = false },
                        )
                    }

                    LaunchedEffect(recomputeState) {
                        if (recomputeState is SettingsViewModel.CurrencyRecomputeState.Done) {
                            vm.consumeRecomputeState()
                        }
                    }
                }
            }

            if (SettingsSection.AI in sections) {
                item { SectionHeader("AI") }
                item {
                    ElevatedSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text("Use AI (OpenRouter) - Managed by Remote Config", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "Generate SMS parsing patterns and consolidate merchant names with an " +
                                            "AI model. When off, SpendLens uses the on-device / copy-to-clipboard " +
                                            "flow. Sends SMS templates and merchant names to OpenRouter. " +
                                            "AI enablement is managed via Firebase Remote Config.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = ai.enabled,
                                    enabled = false,
                                    onCheckedChange = { },
                                )
                            }

                            if (plan == Plan.FREE) {
                                Text(
                                    "AI features require the Premium plan (see the Plan section above).",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else if (ai.enabled) {
                                // Pull the catalogue once so the Model field can autocomplete slugs.
                                LaunchedEffect(Unit) { vm.loadAiModels() }

                                var model by remember { mutableStateOf(remoteConfig.getAiModel()) }
                                OutlinedTextField(
                                    value = model,
                                    onValueChange = { },
                                    singleLine = true,
                                    readOnly = true,
                                    label = { Text("Model - Managed by Remote Config") },
                                    placeholder = { Text("provider/model-slug") },
                                    supportingText = {
                                        Text(
                                            "AI model is managed via Firebase Remote Config. Current model: ${remoteConfig.getAiModel()}",
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )

                                var apiKey by remember { mutableStateOf("") }
                                OutlinedTextField(
                                    value = apiKey,
                                    onValueChange = { apiKey = it },
                                    singleLine = true,
                                    label = { Text("API key") },
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                                    ),
                                    supportingText = {
                                        Text(
                                            when {
                                                ai.hasOverrideKey -> "Using your saved key. Type a new one to replace, or clear it below."
                                                ai.buildKeyPresent -> "Using the built-in key. Enter your own to override it."
                                                else -> "No key set. Enter your OpenRouter API key to enable AI calls."
                                            },
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { vm.setAiApiKey(apiKey); apiKey = "" },
                                        enabled = apiKey.isNotBlank(),
                                    ) { Text("Save key") }
                                    if (ai.hasOverrideKey) {
                                        OutlinedButton(onClick = { vm.setAiApiKey(null); apiKey = "" }) {
                                            Text("Clear key")
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Auto-categorise with AI", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "AI assigns a category to transactions no keyword rule could classify. " +
                                            "Runs automatically after SMS are parsed; each transaction is tried once. " +
                                            "Tap to re-run over everything still uncategorised. Sends only merchant names.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Button(
                                    onClick = {
                                        vm.recategorizeWithAi(context)
                                        android.widget.Toast.makeText(
                                            context,
                                            "Auto-categorising uncategorised transactions…",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Auto-categorise now") }

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text("Show analysis banner", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            "Display a small banner while AI is categorising your transactions.",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = appearance.aiBannerEnabled,
                                        onCheckedChange = { vm.setAiBannerEnabled(it) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (SettingsSection.PRIVACY in sections) {
                item { SectionHeader("Privacy") }
                item {
                    ElevatedSurfaceCard {
                        Text(
                            "SMS are parsed on this device and stored in an encrypted database. " +
                                "The only data that leaves your phone is the cleaned merchant name " +
                                "(e.g. \"swiggy\"), sent to look up its proper brand name — never amounts, " +
                                "account numbers or full messages. Looked-up names are cached locally.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (SettingsSection.PATTERNS in sections) {
                item { SectionHeader("Patterns") }
                item {
                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenPatterns() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("SMS patterns (${patterns.size})", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "View, toggle, test and add the rules that read your SMS.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (SettingsSection.DEVELOPER in sections) {
                item { SectionHeader("Developer") }
                item {
                    ElevatedSurfaceCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenDebug() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Developer options", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Debug export, AI request tuning and diagnostic flags.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/**
 * A small, dependency-stable segmented control (pill row) for a single choice.
 * Avoids the experimental SegmentedButton API while matching its look.
 */
@Composable
private fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(4.dp)) {
            options.forEach { option ->
                val isSelected = option == selected
                Surface(
                    onClick = { onSelect(option) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        label(option),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * Lets the user pick a primary currency, or revert to auto-detect (the majority currency across
 * their own transactions, falling back to the device locale before any transaction exists).
 * [current] is the stored override (null = auto-detect); [detected] is what auto-detect resolves
 * to right now, shown so the auto-detect row is self-explanatory.
 */
@Composable
internal fun CurrencyPickerDialog(
    detected: String,
    current: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Primary currency") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    CurrencyOptionRow(
                        label = "Auto-detect",
                        sublabel = "Currently $detected — ${online.velozen.spendvault.ui.util.Money.currencyName(detected)}",
                        selected = current == null,
                        onClick = { onSelect(null) },
                    )
                    HorizontalDivider()
                }
                items(online.velozen.spendvault.parser.Normalize.CURRENCY_CODES.sorted()) { code ->
                    CurrencyOptionRow(
                        label = code,
                        sublabel = online.velozen.spendvault.ui.util.Money.currencyName(code),
                        selected = current == code,
                        onClick = { onSelect(code) },
                    )
                }
            }
        },
    )
}

@Composable
private fun CurrencyOptionRow(label: String, sublabel: String? = null, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (sublabel != null) {
                Text(
                    sublabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Prompts for the backup password. [confirm] = true (create) requires a second matching entry and a
 * minimum length; false (restore) accepts a single password. The password is handed back as a
 * CharArray the caller wipes after use.
 */
@Composable
internal fun BackupPasswordDialog(
    confirm: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val tooShort = confirm && password.length < 6
    val mismatch = confirm && repeat.isNotEmpty() && password != repeat
    val valid = password.isNotEmpty() && !tooShort && (!confirm || password == repeat)

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(password.toCharArray()) }) {
                Text(if (confirm) "Encrypt & save" else "Restore", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(if (confirm) "Set backup password" else "Enter backup password") },
        text = {
            Column {
                if (confirm) {
                    Text(
                        "This password encrypts your backup. There's no recovery if you forget it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                    ),
                    isError = tooShort,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (confirm) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = repeat,
                        onValueChange = { repeat = it },
                        singleLine = true,
                        label = { Text("Confirm password") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                        ),
                        isError = mismatch,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (tooShort) {
                        Text("At least 6 characters.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    } else if (mismatch) {
                        Text("Passwords don't match.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
    )
}
