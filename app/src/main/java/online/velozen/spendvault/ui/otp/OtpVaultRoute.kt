package online.velozen.spendvault.ui.otp

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.ui.theme.JakartaSans

private enum class OtpPage { Vault, Settings, Disclosure }

/**
 * Entry point of the OTP Vault (SPEC §5.3): vault list, detail sheet, OTP settings and the
 * notification-access disclosure. Applies `FLAG_SECURE` while shown (default on) and the
 * optional vault-only biometric lock.
 *
 * @param initialOtpId opens that OTP's detail sheet (e.g. from a notification tap,
 *   [online.velozen.spendvault.otp.OtpNotifier.EXTRA_OPEN_OTP_ID]).
 * @param onOpenConversation opens a message thread; when null the detail sheet hides
 *   "Open conversation".
 */
@Composable
fun OtpVaultRoute(
    modifier: Modifier = Modifier,
    initialOtpId: Long? = null,
    onInitialOtpConsumed: () -> Unit = {},
    onOpenConversation: ((threadId: Long) -> Unit)? = null,
    startInSettings: Boolean = false,
    onExit: (() -> Unit)? = null,
    onOpenAppSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as SpendVaultApp).container }
    val vm: OtpVaultViewModel = viewModel(factory = OtpVaultViewModel.factory(container))
    val settings by vm.settings.collectAsStateWithLifecycle()

    SecureWindow(enabled = settings.blockScreenshots)

    BiometricGate(enabled = settings.requireBiometric, modifier = modifier) {
        var page by rememberSaveable { mutableStateOf(if (startInSettings) OtpPage.Settings else OtpPage.Vault) }
        // Opened straight on settings (Settings → OTP settings): leaving settings leaves the route.
        val leaveSettings = {
            if (startInSettings && onExit != null) onExit() else page = OtpPage.Vault
        }
        BackHandler(enabled = page != OtpPage.Vault) {
            if (page == OtpPage.Disclosure) page = OtpPage.Settings else leaveSettings()
        }
        Box(Modifier.fillMaxSize().background(OtpColors.Bg)) {
            when (page) {
                OtpPage.Vault -> OtpVaultScreen(
                    vm = vm,
                    initialOtpId = initialOtpId,
                    onInitialOtpConsumed = onInitialOtpConsumed,
                    onOpenSettings = { page = OtpPage.Settings },
                    onOpenConversation = onOpenConversation,
                    onOpenAppSettings = onOpenAppSettings,
                )
                OtpPage.Settings -> OtpSettingsScreen(
                    vm = vm,
                    onBack = leaveSettings,
                    onRequestNotificationAccess = { page = OtpPage.Disclosure },
                )
                OtpPage.Disclosure -> NotificationAccessDisclosure(
                    onContinue = { page = OtpPage.Settings },
                    onCancel = { page = OtpPage.Settings },
                    vm = vm,
                )
            }
        }
    }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Blocks screenshots and the recents thumbnail while the vault is on screen. */
@Composable
private fun SecureWindow(enabled: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(enabled, activity) {
        if (enabled) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (enabled) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private val AUTHENTICATORS =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else {
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    }

/** True when the device can run the vault lock; without a screen lock it cannot. */
internal fun canUseVaultLock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

/**
 * Separate lock for the vault, independent of the app lock. Relocks whenever the app goes to
 * the background. Devices that cannot authenticate pass straight through.
 */
@Composable
private fun BiometricGate(enabled: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var unlocked by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) unlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activity = context.findActivity() as? FragmentActivity
    if (!enabled || unlocked || activity == null || !canUseVaultLock(context)) {
        Box(modifier) { content() }
        return
    }

    val prompt = remember(activity) {
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                }
            },
        )
    }
    val authenticate = {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock OTP Vault")
            .setSubtitle("Confirm it's you to see your codes")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .apply { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) setNegativeButtonText("Cancel") }
            .build()
        runCatching { prompt.authenticate(info) }
        Unit
    }
    LaunchedEffect(Unit) { authenticate() }

    Column(
        modifier.fillMaxSize().background(OtpColors.Bg).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            "OTP Vault is locked",
            color = OtpColors.Text,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Unlock to view your one-time codes.",
            color = OtpColors.Muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = authenticate,
            colors = ButtonDefaults.buttonColors(containerColor = OtpColors.Primary, contentColor = OtpColors.OnPrimary),
        ) { Text("Unlock", fontWeight = FontWeight.SemiBold) }
    }
}
