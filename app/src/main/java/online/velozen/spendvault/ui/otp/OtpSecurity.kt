package online.velozen.spendvault.ui.otp

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Counts who needs a window secure. During a screen transition two screens can hold the same window
 * (OTP settings and the inbox opened by an OTP tap); the one leaving must not clear the other's flag.
 */
internal class SecureHolds<T : Any> {
    private val holds = WeakHashMap<T, Int>()

    fun acquire(target: T) { holds[target] = (holds[target] ?: 0) + 1 }

    /** True when nobody holds [target] any more. */
    fun release(target: T): Boolean {
        val left = (holds[target] ?: 0) - 1
        if (left > 0) holds[target] = left else holds.remove(target)
        return left <= 0
    }
}

private val secureHolds = SecureHolds<Activity>()

/** Blocks screenshots and the recents thumbnail while [enabled] and on screen. */
@Composable
internal fun SecureWindow(enabled: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(enabled, activity) {
        if (enabled) {
            secureHolds.acquire(activity)
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (enabled && secureHolds.release(activity)) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private val AUTHENTICATORS =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else {
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    }

/** True when the device can run the OTP lock; without a screen lock it cannot. */
internal fun canUseOtpLock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

/** State of the OTP lock: [unlock] shows the system prompt. */
internal class OtpLock(val locked: Boolean, val unlock: () -> Unit)

/**
 * Separate lock for one-time codes, independent of the app lock. Relocks whenever the app goes to
 * the background or the screen is left. Devices that cannot authenticate are never locked.
 */
@Composable
internal fun rememberOtpLock(enabled: Boolean): OtpLock {
    val context = LocalContext.current
    var unlocked by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) unlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activity = context.findActivity() as? FragmentActivity
    if (!enabled || unlocked || activity == null || !canUseOtpLock(context)) return OtpLock(locked = false) {}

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
    return OtpLock(locked = true) {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock one-time codes")
            .setSubtitle("Confirm it's you to see your codes")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .apply { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) setNegativeButtonText("Cancel") }
            .build()
        runCatching { prompt.authenticate(info) }
    }
}
