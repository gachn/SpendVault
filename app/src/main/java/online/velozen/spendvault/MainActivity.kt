package online.velozen.spendvault

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.analytics.FirebaseAnalytics
import online.velozen.spendvault.data.prefs.ThemeMode
import online.velozen.spendvault.ui.nav.SpendVaultRoot
import online.velozen.spendvault.ui.theme.SpendVaultTheme
import online.velozen.spendvault.util.AppLog
import online.velozen.spendvault.util.FirebaseHelper
import online.velozen.spendvault.work.AiCategorizeWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val pendingMessaging = MutableStateFlow<online.velozen.spendvault.ui.messages.MessagingLaunch?>(null)
    private val locked = MutableStateFlow(false)

    /** Guards against firing a second prompt while one is already on screen. */
    private var authInProgress = false

    private val settingsStore by lazy { (application as SpendVaultApp).container.settingsStore }

    /** Theme on screen, or null before the first frame. */
    private var shownDark: Boolean? = null

    /** Dark bar icons on the light theme, light ones on the dark theme. */
    private fun applyBarIcons() {
        val dark = shownDark ?: return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Exit: the mark lifts and fades while the splash dissolves into the first screen.
        // iconView is null when the system hands over a splash without an icon (e.g. warm start),
        // so the icon animation is best effort and the fade always runs.
        splash.setOnExitAnimationListener { provider ->
            provider.view.animate().alpha(0f).setDuration(260L).withEndAction {
                provider.remove()
                // remove() resets the bar icons to the XML theme's (white); put the app theme's back.
                applyBarIcons()
            }.start()
            runCatching { provider.iconView }.getOrNull()?.let { icon ->
                icon.animate().scaleX(1.12f).scaleY(1.12f).translationY(-icon.height * 0.08f).setDuration(260L).start()
            }
        }

        FirebaseApp.initializeApp(this)
        FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(true)
        FirebaseAnalytics.getInstance(this).setAnalyticsCollectionEnabled(true)
        FirebaseHelper.initialize(this)
        AppLog.i("Firebase Crashlytics and Analytics initialized")
        
        val container = (application as SpendVaultApp).container
        // Check for Firebase sync on app startup
        lifecycleScope.launch {
            try {
                online.velozen.spendvault.sync.PatternSyncScheduler.onAppStart(
                    context = applicationContext,
                    rawSmsDao = container.rawSmsDao,
                )
            } catch (e: Exception) {
                AppLog.e("Firebase sync check failed on startup", "MainActivity", e)
            }
        }

        enableEdgeToEdge()
        pendingMessaging.value = messagingLaunchOf(intent)
        // Cold start: lock immediately if the feature is on.
        locked.value = settingsStore.isAppLockEnabled()
        // AI auto-categorisation runs only on app launch (never from background SMS workers), and is
        // itself throttled + capped, so opening the app spends at most one off-device call per minute.
        AiCategorizeWorker.enqueue(applicationContext)
        setContent {
            val appearance by container.settingsStore.appearance.collectAsStateWithLifecycle()
            val darkTheme = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            androidx.compose.runtime.SideEffect {
                shownDark = darkTheme
                applyBarIcons()
            }
            val messagingLaunch by pendingMessaging.collectAsStateWithLifecycle()
            val isLocked by locked.collectAsStateWithLifecycle()
            SpendVaultTheme(darkTheme = darkTheme, dynamicColor = appearance.dynamicColor) {
                if (isLocked) {
                    LockScreen(onUnlock = ::promptUnlock)
                } else {
                    SpendVaultRoot(
                        container = container,
                        messagingLaunch = messagingLaunch,
                        onMessagingLaunchConsumed = { pendingMessaging.value = null },
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        lastBackgroundElapsed = SystemClock.elapsedRealtime()
    }

    /**
     * Auto-prompt only once the window actually has focus. BiometricPrompt rejects
     * authenticate() with "Caller is not foreground" if fired during composition/onResume
     * on a cold start (window not yet focused), which silently swallowed the prompt.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyBarIcons()
        if (hasFocus && locked.value && !authInProgress) promptUnlock()
    }

    override fun onResume() {
        super.onResume()
        // SPEC §3: SMS mode is re-evaluated on every resume (role grant / revoke, READ_SMS changes).
        val container = (application as SpendVaultApp).container
        container.smsRoleManager.refresh { old, new ->
            container.startMessagingSync()
            // Role revoked at runtime (user picked another SMS app): degrade to Companion mode.
            // Sending already routes through the system app and the inbox shows the companion
            // banner; tell the user once why replies now leave SpendVault.
            if (old == online.velozen.spendvault.sms.role.SmsMode.FULL &&
                new != online.velozen.spendvault.sms.role.SmsMode.FULL
            ) {
                android.widget.Toast.makeText(
                    this,
                    "CleanSMS is no longer your default SMS app. Switched to read-only mode.",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!settingsStore.isAppLockEnabled()) return
        // Re-lock only if backgrounded longer than the grace period (ignores rotation re-creates).
        val graceMs = settingsStore.gracePeriodSec() * 1000L
        if (lastBackgroundElapsed != 0L &&
            SystemClock.elapsedRealtime() - lastBackgroundElapsed > graceMs
        ) {
            locked.value = true
        }
    }

    /** Prompt for biometric / device-credential auth. Clears [locked] on success. */
    private fun promptUnlock() {
        if (authInProgress) return
        val authenticators =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL
            else BIOMETRIC_WEAK
        // No secure lock configured at all — don't trap the user out of their own app.
        val canAuth = BiometricManager.from(this).canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            AppLog.w("canAuthenticate($authenticators) returned $canAuth — unlocking without prompt", TAG)
            locked.value = false
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authInProgress = false
                    locked.value = false
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // User cancelled / hardware error / lockout: keep locked so the
                    // LockScreen's Unlock button lets them retry.
                    authInProgress = false
                    AppLog.w("auth error $errorCode: $errString", TAG)
                }
            },
        )
        authInProgress = true
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock CleanSMS")
            .setSubtitle("Authenticate to view your finances")
            .setAllowedAuthenticators(authenticators)
            .apply {
                // A negative button is required (and only allowed) when device credential is not an option.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) setNegativeButtonText("Cancel")
            }
            .build()
        prompt.authenticate(info)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        messagingLaunchOf(intent)?.let { pendingMessaging.value = it }
    }

    private fun messagingLaunchOf(intent: Intent?): online.velozen.spendvault.ui.messages.MessagingLaunch? {
        intent ?: return null
        return online.velozen.spendvault.ui.messages.MessagingLaunch.from(
            action = intent.action,
            data = intent.dataString,
            threadId = if (intent.hasExtra(EXTRA_THREAD_ID)) intent.getLongExtra(EXTRA_THREAD_ID, 0L) else null,
            bodyExtra = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT),
            otpId = intent.getLongExtra(online.velozen.spendvault.otp.OtpNotifier.EXTRA_OPEN_OTP_ID, -1L).takeIf { it > 0 },
            transactionId = intent.getLongExtra(EXTRA_TXN_ID, -1L).takeIf { it > 0 },
        )
    }

    companion object {
        private const val TAG = "SpendVaultLock"
        const val EXTRA_TXN_ID = "txn_id"
        const val EXTRA_THREAD_ID = "thread_id"

        /**
         * Process-level timestamp ([SystemClock.elapsedRealtime]) of when the activity last stopped.
         * Static so it survives activity re-creation (e.g. rotation) and the grace check stays correct.
         */
        @Volatile
        private var lastBackgroundElapsed = 0L
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    // Auto-prompt is driven by Activity.onWindowFocusChanged (the window must have focus
    // before BiometricPrompt will show). The button below is the manual retry path.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Text(
                "CleanSMS is locked",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                "Authenticate to view your finances.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
            )
            Button(onClick = onUnlock) { Text("Unlock") }
        }
    }
}
