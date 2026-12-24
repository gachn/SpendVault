package online.velozen.spendvault.ui.otp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.velozen.spendvault.otp.OtpNotificationListener
import online.velozen.spendvault.otp.OtpRetention
import online.velozen.spendvault.otp.OtpSettings
import online.velozen.spendvault.ui.theme.JakartaSans

/** Notification access, re-read on every resume (the user may grant or revoke it in Settings). */
@Composable
private fun rememberNotificationAccess(): Boolean {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(OtpNotificationListener.isAccessGranted(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = OtpNotificationListener.isAccessGranted(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return granted
}

@Composable
internal fun OtpSettingsScreen(
    vm: OtpVaultViewModel,
    onBack: () -> Unit,
    onRequestNotificationAccess: () -> Unit,
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val accessGranted = rememberNotificationAccess()
    val lockAvailable = remember { canUseOtpLock(context) }
    var showAllApps by remember { mutableStateOf(false) }

    LaunchedEffect(settings.readAppNotifications) {
        if (settings.readAppNotifications) vm.loadApps()
    }

    Column(Modifier.fillMaxSize()) {
        online.velozen.spendvault.ui.components.SubScreenHeader(title = "OTP settings", onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Group("Detection") {
                ToggleRow("Detect OTPs in SMS", null, settings.detectSms) { on -> vm.updateSettings { it.copy(detectSms = on) } }
                ToggleRow(
                    title = "Read OTPs from app notifications",
                    subtitle = when {
                        !settings.readAppNotifications -> "Gmail, WhatsApp, bank apps"
                        accessGranted -> "Notification access granted"
                        else -> "Notification access needed — tap to grant"
                    },
                    checked = settings.readAppNotifications && accessGranted,
                    subtitleColor = if (settings.readAppNotifications && !accessGranted) OtpColors.Warning else OtpColors.Muted,
                    onRowClick = if (settings.readAppNotifications && !accessGranted) onRequestNotificationAccess else null,
                ) { on ->
                    if (on && !accessGranted) {
                        onRequestNotificationAccess()
                    } else {
                        vm.updateSettings { it.copy(readAppNotifications = on) }
                    }
                }
                if (settings.readAppNotifications && accessGranted) {
                    AppAllowlist(settings, apps, showAllApps, onShowAll = { showAllApps = true }, vm = vm)
                }
            }

            Group("When a code arrives") {
                ToggleRow("Auto-copy new OTP", "Copies silently and shows a toast", settings.autoCopy) { on ->
                    vm.updateSettings { it.copy(autoCopy = on) }
                }
                ToggleRow("Show heads-up popup", null, settings.headsUp) { on -> vm.updateSettings { it.copy(headsUp = on) } }
                ToggleRow("Hide OTP on lock screen", null, settings.hideOnLockScreen) { on ->
                    vm.updateSettings { it.copy(hideOnLockScreen = on) }
                }
                Text("Clear clipboard after", color = OtpColors.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
                Segmented(
                    options = OtpSettings.CLIPBOARD_CLEAR_CHOICES,
                    selected = settings.clipboardClearSeconds,
                    label = { if (it == 0) "Never" else if (it < 60) "${it}s" else "${it / 60} min" },
                ) { secs -> vm.updateSettings { it.copy(clipboardClearSeconds = secs) } }
            }

            Group("Privacy") {
                ToggleRow("Block screenshots of OTPs", "While codes are on screen in Messages › OTP", settings.blockScreenshots) { on ->
                    vm.updateSettings { it.copy(blockScreenshots = on) }
                }
                ToggleRow(
                    "Require biometric to see OTPs",
                    if (lockAvailable) "Separate from the app lock" else "Set up a screen lock to use this",
                    settings.requireBiometric && lockAvailable,
                    enabled = lockAvailable,
                ) { on -> vm.updateSettings { it.copy(requireBiometric = on) } }
            }

            Group("Retention") {
                Text("Delete OTPs after", color = OtpColors.Text, fontSize = 15.sp)
                Segmented(OtpRetention.entries, settings.retention, label = { it.label }) { vm.setRetention(it) }
                ToggleRow(
                    "Also delete OTP SMS",
                    "Removes the original message too. Only when CleanSMS is your default SMS app.",
                    settings.deleteOtpSms,
                    enabled = settings.retention != OtpRetention.NEVER,
                ) { on -> vm.setDeleteOtpSms(on) }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(OtpColors.OtpBg)
                    .padding(16.dp),
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Only codes are saved. Other notification text is never stored. OTPs never leave this device and are excluded from backup.",
                    color = OtpColors.Muted,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AppAllowlist(
    settings: OtpSettings,
    apps: List<OtpApp>,
    showAll: Boolean,
    onShowAll: () -> Unit,
    vm: OtpVaultViewModel,
) {
    // Allowed apps first, then the rest alphabetically.
    val ordered = remember(apps, settings.allowedPackages) {
        val allowedMissing = settings.allowedPackages
            .filter { pkg -> apps.none { it.packageName == pkg } }
            .map { OtpApp(it, vm.appLabel(it)) }
        (apps + allowedMissing).sortedWith(
            compareByDescending<OtpApp> { it.packageName in settings.allowedPackages }.thenBy { it.label.lowercase() },
        )
    }
    val shown = if (showAll) ordered else ordered.take(8)
    Column(Modifier.padding(start = 16.dp)) {
        Text(
            "Only the apps you turn on are read. Pick apps that send you codes.",
            color = OtpColors.Muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (apps.isEmpty()) {
            Text("Loading apps…", color = OtpColors.Faint, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        shown.forEach { app ->
            ToggleRow(app.label, null, app.packageName in settings.allowedPackages) { on ->
                vm.setAppAllowed(app.packageName, on)
            }
        }
        if (!showAll && ordered.size > shown.size) {
            TextButton(onClick = onShowAll) { Text("Show all ${ordered.size} apps", color = OtpColors.Otp) }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(
        title.uppercase(),
        color = OtpColors.Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(OtpColors.Surface1)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) { content() }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    subtitleColor: androidx.compose.ui.graphics.Color = OtpColors.Muted,
    onRowClick: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onRowClick?.invoke() ?: onChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) OtpColors.Text else OtpColors.Faint, fontSize = 15.sp)
            subtitle?.let { Text(it, color = subtitleColor, fontSize = 12.sp) }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OtpColors.OnPrimary,
                checkedTrackColor = OtpColors.Primary,
                uncheckedThumbColor = OtpColors.Muted,
                uncheckedTrackColor = OtpColors.Surface2,
            ),
        )
    }
}

@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(OtpColors.Surface2)
            .padding(4.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Text(
                label(option),
                color = if (isSelected) OtpColors.OnOtp else OtpColors.Text,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) OtpColors.Otp else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(option) }
                    .padding(vertical = 8.dp),
            )
        }
    }
}

/**
 * Prominent disclosure shown before sending the user to the system's notification-access page
 * (Play policy for NotificationListenerService; SPEC SEC-6).
 */
@Composable
internal fun NotificationAccessDisclosure(
    onContinue: () -> Unit,
    onCancel: () -> Unit,
    vm: OtpVaultViewModel,
) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Icon(Icons.Outlined.NotificationsActive, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(48.dp))
        Text(
            "Read OTPs from app notifications",
            color = OtpColors.Text,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
        )
        Text(
            "To collect codes that arrive through other apps (for example Gmail, WhatsApp or your bank's app), " +
                "CleanSMS needs Notification access. With it, Android lets CleanSMS see the notifications " +
                "those apps post.",
            color = OtpColors.Text,
            fontSize = 15.sp,
        )
        Bullet("CleanSMS only looks at notifications from apps you choose in OTP settings.")
        Bullet("Only the one-time code, its issuer and expiry are saved. The rest of the notification text is never stored.")
        Bullet("Nothing is uploaded. Codes stay encrypted on this device and are excluded from backup.")
        Bullet("You can turn this off at any time here or in Android Settings.")
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                vm.updateSettings { it.copy(readAppNotifications = true) }
                try {
                    context.startActivity(OtpNotificationListener.settingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                onContinue()
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = OtpColors.Primary, contentColor = OtpColors.OnPrimary),
        ) { Text("Continue to Android Settings", fontWeight = FontWeight.SemiBold) }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text("Not now", color = OtpColors.Muted)
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Row {
        Text("•", color = OtpColors.Otp, fontSize = 15.sp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = OtpColors.Muted, fontSize = 14.sp)
    }
}
