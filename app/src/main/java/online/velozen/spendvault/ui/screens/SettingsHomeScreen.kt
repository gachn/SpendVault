package online.velozen.spendvault.ui.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.BuildConfig
import online.velozen.spendvault.data.prefs.Plan
import online.velozen.spendvault.data.prefs.ThemeMode
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.viewmodel.SettingsViewModel

/**
 * Settings: one flat page. Simple choices (theme, currency, plan, re-lock delay) open a dialog
 * and toggles switch in place; only screens with real content of their own (OTP, spam, categories,
 * merchants, privacy explainer) are separate pages. Power-user and developer tools live behind
 * "Advanced", shown in debug builds only.
 */
@Composable
fun SettingsHomeScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit,
    onOpenOtpSettings: () -> Unit,
    onOpenSpamFilter: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenMerchants: () -> Unit,
    onOpenSection: (SettingsSubScreen) -> Unit,
    onOpenPrivacyData: () -> Unit,
) {
    val context = LocalContext.current
    val privacy by vm.privacy.collectAsStateWithLifecycle()
    val security by vm.security.collectAsStateWithLifecycle()
    val lastBackupAt by vm.lastBackupAt.collectAsStateWithLifecycle()
    val backupState by vm.backupState.collectAsStateWithLifecycle()
    val appearance by vm.appearance.collectAsStateWithLifecycle()
    val plan by vm.plan.collectAsStateWithLifecycle()
    val currencyPrefs by vm.currencyPrefs.collectAsStateWithLifecycle()
    val resolvedCurrency by vm.resolvedPrimaryCurrency.collectAsStateWithLifecycle()
    val recomputeState by vm.recomputeState.collectAsStateWithLifecycle()

    // Bumped after the role dialog returns so the "Default SMS app" value re-reads the role.
    val roleTick = remember { mutableIntStateOf(0) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        roleTick.intValue++
    }
    val isDefault = remember(roleTick.intValue) { vm.isDefaultSmsApp() }

    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }

    // Encrypted backup / restore: a picked file opens the password dialog.
    var pendingExportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null) pendingExportUri = uri }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingImportUri = uri
    }
    val backupWorking = backupState is SettingsViewModel.BackupState.Working

    LaunchedEffect(backupState) {
        when (val s = backupState) {
            is SettingsViewModel.BackupState.Done -> {
                Toast.makeText(context, s.message, Toast.LENGTH_SHORT).show()
                vm.consumeBackupState()
            }
            is SettingsViewModel.BackupState.Failed -> {
                Toast.makeText(context, s.message, Toast.LENGTH_LONG).show()
                vm.consumeBackupState()
            }
            else -> {}
        }
    }
    LaunchedEffect(recomputeState) {
        if (recomputeState is SettingsViewModel.CurrencyRecomputeState.Done) vm.consumeRecomputeState()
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

    when (dialog) {
        SettingsDialog.THEME -> ChoiceDialog(
            title = "Theme",
            options = ThemeMode.entries,
            selected = appearance.themeMode,
            label = { it.label },
            onSelect = { vm.setThemeMode(it); dialog = null },
            onDismiss = { dialog = null },
        )
        SettingsDialog.CURRENCY -> CurrencyPickerDialog(
            detected = vm.detectedCurrency(),
            current = currencyPrefs.primaryCurrencyOverride,
            onSelect = { vm.setPrimaryCurrency(it); dialog = null },
            onDismiss = { dialog = null },
        )
        SettingsDialog.RELOCK -> ChoiceDialog(
            title = "Lock again after",
            options = GRACE_OPTIONS,
            selected = GRACE_OPTIONS.firstOrNull { it.first == security.gracePeriodSec } ?: GRACE_OPTIONS[1],
            label = { it.second },
            onSelect = { vm.setGracePeriod(it.first); dialog = null },
            onDismiss = { dialog = null },
        )
        SettingsDialog.PLAN -> ChoiceDialog(
            title = "Plan",
            options = Plan.entries,
            selected = plan,
            label = { it.label },
            sublabel = {
                when (it) {
                    Plan.FREE -> "Everything is read on your phone"
                    Plan.PREMIUM -> "AI reads bank messages your phone can't"
                }
            },
            onSelect = { vm.setPlan(it); dialog = null },
            onDismiss = { dialog = null },
        )
        null -> {}
    }

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
        online.velozen.spendvault.ui.components.SubScreenHeader(title = "Settings", onBack = onBack)

        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { GroupHeader("General") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.Sms, "Default SMS app",
                        value = { if (isDefault) Pill("Active", LL2.Credit, LL2.CreditBg) else ValueText("Set") },
                        onClick = { vm.defaultSmsRoleIntent()?.let { roleLauncher.launch(it) } },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Notifications, "Notifications", onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                    })
                    RowDivider()
                    SettingsRow(Icons.Filled.Password, "OTPs", onClick = onOpenOtpSettings)
                    RowDivider()
                    SettingsRow(Icons.Filled.Report, "Spam filter", onClick = onOpenSpamFilter)
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.DarkMode, "Theme",
                        value = { ValueText(appearance.themeMode.label) },
                        onClick = { dialog = SettingsDialog.THEME },
                    )
                }
            }

            item { GroupHeader("Money") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.CurrencyExchange, "Currency",
                        value = {
                            if (recomputeState is SettingsViewModel.CurrencyRecomputeState.Working) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LL2.Primary)
                            } else {
                                ValueText(resolvedCurrency + if (currencyPrefs.primaryCurrencyOverride == null) " · auto" else "")
                            }
                        },
                        onClick = { dialog = SettingsDialog.CURRENCY },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Category, "Categories & budgets", onClick = onOpenCategories)
                    RowDivider()
                    SettingsRow(Icons.Filled.Storefront, "Merchants", onClick = onOpenMerchants)
                }
            }

            item { GroupHeader("Privacy & security") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.Lock, "App lock",
                        subtitle = "Fingerprint, face or PIN to open",
                        value = {
                            ToggleSwitch(security.appLockEnabled) { enable -> setAppLock(context, vm, enable) }
                        },
                        showChevron = false,
                        onClick = { setAppLock(context, vm, !security.appLockEnabled) },
                    )
                    if (security.appLockEnabled) {
                        RowDivider()
                        SettingsRow(
                            Icons.Filled.Timer, "Lock again after",
                            value = {
                                ValueText(GRACE_OPTIONS.firstOrNull { it.first == security.gracePeriodSec }?.second ?: "30s")
                            },
                            onClick = { dialog = SettingsDialog.RELOCK },
                        )
                    }
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.WorkspacePremium, "Plan",
                        value = { ValueText(plan.label) },
                        onClick = { dialog = SettingsDialog.PLAN },
                    )
                    if (plan == Plan.PREMIUM) {
                        RowDivider()
                        SettingsRow(
                            Icons.Filled.AutoAwesome, "AI parsing",
                            subtitle = "Sends masked text only, never your values",
                            value = { ToggleSwitch(privacy.aiParsingEnabled, vm::setAiParsingEnabled) },
                            showChevron = false,
                            onClick = { vm.setAiParsingEnabled(!privacy.aiParsingEnabled) },
                        )
                    }
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Share, "Help improve bank support",
                        subtitle = "Share message templates, never your values",
                        value = { ToggleSwitch(privacy.sharePatternsEnabled, vm::setSharePatternsEnabled) },
                        showChevron = false,
                        onClick = { vm.setSharePatternsEnabled(!privacy.sharePatternsEnabled) },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Shield, "How your data is used", onClick = onOpenPrivacyData)
                }
            }

            item { GroupHeader("Backup") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.Backup, "Back up now",
                        subtitle = lastBackupAt?.let { "Last backup ${Dates.day(it)}" } ?: "Encrypted file, stays with you",
                        value = if (backupWorking) {
                            { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LL2.Primary) }
                        } else null,
                        onClick = {
                            if (backupWorking) return@SettingsRow
                            val date = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                            exportPicker.launch("spendvault-backup-$date.slb")
                        },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Restore, "Restore from backup", onClick = {
                        if (!backupWorking) importPicker.launch(arrayOf("*/*"))
                    })
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Refresh, "Re-scan SMS inbox",
                        subtitle = "Find transactions in older messages",
                        onClick = {
                            vm.reimport(context)
                            Toast.makeText(context, "Re-scanning your inbox…", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }

            if (BuildConfig.DEBUG) {
                item {
                    SettingsGroup(Modifier.padding(top = 8.dp)) {
                        SettingsRow(
                            Icons.Filled.BugReport, "Advanced",
                            subtitle = "Patterns, senders, AI and developer tools",
                            onClick = { onOpenSection(SettingsSubScreen.ADVANCED) },
                        )
                    }
                }
            }

            item {
                Text(
                    "SpendVault ${BuildConfig.VERSION_NAME}",
                    color = LL2.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private enum class SettingsDialog { THEME, CURRENCY, RELOCK, PLAN }

/** Turns app lock on only when a fingerprint/face/PIN is enrolled; otherwise opens enrolment. */
private fun setAppLock(context: android.content.Context, vm: SettingsViewModel, enable: Boolean) {
    if (!enable) {
        vm.setAppLockEnabled(false)
        return
    }
    val authenticators =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK
    if (BiometricManager.from(context).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS) {
        vm.setAppLockEnabled(true)
        return
    }
    val enroll = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_BIOMETRIC_ENROLL)
            .putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, authenticators)
    } else {
        @Suppress("DEPRECATION")
        Intent(Settings.ACTION_SECURITY_SETTINGS)
    }
    runCatching { context.startActivity(enroll) }
}

/**
 * Developer-only sub-screen (debug builds): every legacy settings group, including the ones
 * trimmed from the main page.
 */
enum class SettingsSubScreen(val route: String, val title: String, val sections: Set<SettingsSection>) {
    ADVANCED("advanced", "Advanced", SettingsSection.entries.toSet()),
    ;

    companion object {
        fun fromRoute(route: String?): SettingsSubScreen = entries.firstOrNull { it.route == route } ?: ADVANCED
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    sublabel: ((T) -> String)? = null,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LL2.Surface1,
        title = { Text(title, color = LL2.Text) },
        text = {
            Column {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clip(LL2.RadiusChip).clickable { onSelect(option) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option == selected,
                            onClick = { onSelect(option) },
                            colors = RadioButtonDefaults.colors(selectedColor = LL2.Primary, unselectedColor = LL2.TextMuted),
                        )
                        Column {
                            Text(label(option), color = LL2.Text, fontSize = 15.sp)
                            sublabel?.let { Text(it(option), color = LL2.TextMuted, fontSize = 12.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = LL2.Primary) } },
    )
}

@Composable
internal fun GroupHeader(text: String) {
    Text(
        text.uppercase(),
        color = LL2.TextMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    )
}

@Composable
internal fun SettingsGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1)) { content() }
}

@Composable
private fun RowDivider() = HorizontalDivider(color = LL2.Outline, modifier = Modifier.padding(start = 64.dp))

@Composable
internal fun SettingsRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    value: (@Composable () -> Unit)? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(LL2.RadiusChip).background(LL2.Surface2),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label, color = LL2.Text, fontSize = 15.sp)
            subtitle?.let { Text(it, color = LL2.TextMuted, fontSize = 12.sp) }
        }
        value?.invoke()
        if (showChevron) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = LL2.TextMuted)
        }
    }
}

@Composable
private fun ValueText(text: String) = Text(text, color = LL2.TextMuted, fontSize = 13.sp)

@Composable
private fun Pill(text: String, fg: Color, bg: Color) {
    Text(
        text,
        color = fg,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun ToggleSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = LL2.OnPrimary,
            checkedTrackColor = LL2.Primary,
            uncheckedThumbColor = LL2.TextMuted,
            uncheckedTrackColor = LL2.Surface2,
        ),
    )
}
