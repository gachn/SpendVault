package online.velozen.spendvault.ui.otp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.ui.theme.JakartaSans

/**
 * OTP settings and the notification-access disclosure (SPEC §5.3), opened from Settings. Applies
 * `FLAG_SECURE` while shown (default on) and the optional OTP lock.
 */
@Composable
fun OtpSettingsRoute(onExit: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as SpendVaultApp).container }
    val vm: OtpVaultViewModel = viewModel(factory = OtpVaultViewModel.factory(container))
    val settings by vm.settings.collectAsStateWithLifecycle()

    SecureWindow(enabled = settings.blockScreenshots)

    BiometricGate(enabled = settings.requireBiometric, modifier = modifier) {
        var disclosure by rememberSaveable { mutableStateOf(false) }
        BackHandler(enabled = disclosure) { disclosure = false }
        Box(Modifier.fillMaxSize().background(OtpColors.Bg)) {
            if (disclosure) {
                NotificationAccessDisclosure(
                    onContinue = { disclosure = false },
                    onCancel = { disclosure = false },
                    vm = vm,
                )
            } else {
                OtpSettingsScreen(
                    vm = vm,
                    onBack = onExit,
                    onRequestNotificationAccess = { disclosure = true },
                )
            }
        }
    }
}

/** Shows [content] once the OTP lock is open; asks for it right away. */
@Composable
private fun BiometricGate(enabled: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val lock = rememberOtpLock(enabled)
    if (!lock.locked) {
        Box(modifier) { content() }
        return
    }
    LaunchedEffect(Unit) { lock.unlock() }

    Column(
        modifier.fillMaxSize().background(OtpColors.Bg).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            "OTP settings are locked",
            color = OtpColors.Text,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Unlock to change how your one-time codes are handled.",
            color = OtpColors.Muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = lock.unlock,
            colors = ButtonDefaults.buttonColors(containerColor = OtpColors.Primary, contentColor = OtpColors.OnPrimary),
        ) { Text("Unlock", fontWeight = FontWeight.SemiBold) }
    }
}
