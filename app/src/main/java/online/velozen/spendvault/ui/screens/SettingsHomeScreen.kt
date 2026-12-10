package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.BuildConfig
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Dates
import online.velozen.spendvault.ui.viewmodel.SettingsViewModel

/**
 * Settings home (SPEC §5.8, design artboard "Settings"): two groups only. Everything from the
 * pre-2.0 list is still reachable: each row opens a focused sub-screen, and "More settings" opens
 * the remaining groups (plan, appearance, currency, SMS filtering, merchants, savings, patterns,
 * developer).
 */
@Composable
fun SettingsHomeScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit,
    onOpenOtpSettings: () -> Unit,
    onOpenSpamFilter: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenSection: (SettingsSubScreen) -> Unit,
    onOpenPrivacyData: () -> Unit,
) {
    val context = LocalContext.current
    val privacy by vm.privacy.collectAsStateWithLifecycle()
    val security by vm.security.collectAsStateWithLifecycle()
    val lastBackupAt by vm.lastBackupAt.collectAsStateWithLifecycle()
    val appearance by vm.appearance.collectAsStateWithLifecycle()
    val currencyPrefs by vm.currencyPrefs.collectAsStateWithLifecycle()
    val resolvedCurrency by vm.resolvedPrimaryCurrency.collectAsStateWithLifecycle()
    // Bumped after the role dialog returns so the "Default SMS app" value re-reads the role.
    val roleTick = remember { mutableIntStateOf(0) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        roleTick.intValue++
    }
    val isDefault = remember(roleTick.intValue) { vm.isDefaultSmsApp() }

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
        // Header pinned above the list so it does not scroll away.
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = LL2.Text)
            }
            Text("Settings", fontFamily = JakartaSans, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, color = LL2.Text)
        }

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
                    SettingsRow(Icons.Filled.Password, "OTP settings", onClick = onOpenOtpSettings)
                    RowDivider()
                    SettingsRow(Icons.Filled.Report, "Spam filter", onClick = onOpenSpamFilter)
                }
            }

            // Everything the Finance and Insights tabs used to configure on their own.
            item { GroupHeader("Finance & insights") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.CurrencyExchange, "Primary currency",
                        value = {
                            ValueText(resolvedCurrency + if (currencyPrefs.primaryCurrencyOverride == null) " · auto" else "")
                        },
                        onClick = { onOpenSection(SettingsSubScreen.CURRENCY) },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Category, "Categories & budgets", onClick = onOpenCategories)
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Storefront, "Merchants & SMS senders",
                        subtitle = "Rename merchants, pick which senders count",
                        onClick = { onOpenSection(SettingsSubScreen.MERCHANTS) },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Savings, "Savings goals", onClick = onOpenGoals)
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Insights, "AI analysis banner",
                        subtitle = "Show progress while AI categorises",
                        value = { ToggleSwitch(appearance.aiBannerEnabled, vm::setAiBannerEnabled) },
                        onClick = { vm.setAiBannerEnabled(!appearance.aiBannerEnabled) },
                    )
                }
            }

            item { GroupHeader("Privacy & security") }
            item {
                SettingsGroup {
                    SettingsRow(
                        Icons.Filled.Lock, "App lock",
                        value = { ValueText(if (security.appLockEnabled) "On" else "Off") },
                        onClick = { onOpenSection(SettingsSubScreen.APP_LOCK) },
                    )
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.AutoAwesome, "AI parsing",
                        subtitle = if (privacy.aiParsingEnabled) "Masked text only" else "On-device patterns only",
                        value = { ToggleSwitch(privacy.aiParsingEnabled, vm::setAiParsingEnabled) },
                        onClick = { onOpenSection(SettingsSubScreen.AI) },
                    )
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Share, "Share message patterns",
                        subtitle = "Templates only, never your values",
                        value = { ToggleSwitch(privacy.sharePatternsEnabled, vm::setSharePatternsEnabled) },
                        onClick = { vm.setSharePatternsEnabled(!privacy.sharePatternsEnabled) },
                    )
                    RowDivider()
                    SettingsRow(Icons.Filled.Shield, "Privacy & data sharing", onClick = onOpenPrivacyData)
                    RowDivider()
                    SettingsRow(
                        Icons.Filled.Backup, "Backup & export",
                        value = { lastBackupAt?.let { ValueText(Dates.day(it)) } },
                        onClick = { onOpenSection(SettingsSubScreen.BACKUP) },
                    )
                }
            }

            item {
                SettingsGroup(Modifier.padding(top = 8.dp)) {
                    SettingsRow(Icons.Filled.Tune, "More settings", subtitle = "Plan, appearance, patterns, developer…", onClick = {
                        onOpenSection(SettingsSubScreen.MORE)
                    })
                }
            }

            item {
                Text(
                    "SpendVault ${BuildConfig.VERSION_NAME}",
                    color = LL2.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** Sub-screens of Settings home; each shows a subset of the legacy [SettingsScreen] groups. */
enum class SettingsSubScreen(val route: String, val title: String, val sections: Set<SettingsSection>) {
    APP_LOCK("app_lock", "App lock", setOf(SettingsSection.SECURITY)),
    AI("ai", "AI parsing", setOf(SettingsSection.AI, SettingsSection.PLAN)),
    BACKUP("backup", "Backup & export", setOf(SettingsSection.BACKUP, SettingsSection.DATA)),
    CURRENCY("currency", "Primary currency", setOf(SettingsSection.CURRENCY)),
    MERCHANTS("merchants", "Merchants & SMS senders", setOf(SettingsSection.MERCHANTS, SettingsSection.SMS_FILTER)),
    MORE(
        "more",
        "More settings",
        setOf(
            SettingsSection.PLAN, SettingsSection.APPEARANCE, SettingsSection.PATTERNS, SettingsSection.PRIVACY,
            SettingsSection.DEVELOPER,
        ),
    ),
    ;

    companion object {
        fun fromRoute(route: String?): SettingsSubScreen = entries.firstOrNull { it.route == route } ?: MORE
    }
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
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = LL2.TextMuted)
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
