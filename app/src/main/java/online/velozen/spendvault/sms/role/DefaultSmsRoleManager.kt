package online.velozen.spendvault.sms.role

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the app may do with SMS right now (SPEC §3). */
enum class SmsMode {
    /** Default SMS app: read/send/write provider, receives SMS_DELIVER. */
    FULL,
    /** Not default, but READ_SMS granted: read-only inbox + finance tracking (1.x behaviour). */
    COMPANION,
    /** Neither: nothing SMS-related works until the user grants something. */
    NONE,
}

/**
 * Wrapper around [RoleManager.ROLE_SMS] (API 29+) with the pre-Q
 * `Telephony.Sms.getDefaultSmsPackage` fallback. SPEC MSG-1.
 *
 * Usage (no onboarding UI yet — P0-f will call this):
 * ```
 * val launcher = registerForActivityResult(StartActivityForResult()) { roleManager.refresh() }
 * roleManager.createRequestRoleIntent()?.let(launcher::launch)
 * ```
 * Call [refresh] from every Activity.onResume: the user can revoke the role at any time from
 * system settings (or pick another SMS app), and no broadcast reliably tells us — [mode] then
 * drops to COMPANION/NONE and observers (UI, pipeline) adapt.
 */
class DefaultSmsRoleManager(context: Context) {

    private val appContext = context.applicationContext

    private val _mode = MutableStateFlow(computeMode())
    val mode: StateFlow<SmsMode> = _mode.asStateFlow()

    /** True when this app is currently the default SMS app. */
    fun isRoleHeld(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = appContext.getSystemService(RoleManager::class.java)
            rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS) && rm.isRoleHeld(RoleManager.ROLE_SMS)
        } else {
            Telephony.Sms.getDefaultSmsPackage(appContext) == appContext.packageName
        }

    /** False on devices without telephony / where the SMS role does not exist (tablets, ChromeOS). */
    fun isRoleAvailable(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContext.getSystemService(RoleManager::class.java)?.isRoleAvailable(RoleManager.ROLE_SMS) == true
        } else {
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        }

    /**
     * Intent that shows the system "Set SpendVault as default SMS app?" dialog. Launch it with
     * `startActivityForResult` / an ActivityResultLauncher, then call [refresh] in the callback
     * (RESULT_OK = granted). Null when the role is unavailable or already held.
     */
    fun createRequestRoleIntent(): Intent? {
        if (!isRoleAvailable() || isRoleHeld()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContext.getSystemService(RoleManager::class.java)?.createRequestRoleIntent(RoleManager.ROLE_SMS)
        } else {
            @Suppress("DEPRECATION")
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, appContext.packageName)
        }
    }

    /**
     * Re-evaluates [mode] (grant, deny, revoke, permission changes). Returns the new mode.
     * [onChange] fires only when the mode actually changed.
     */
    fun refresh(onChange: ((old: SmsMode, new: SmsMode) -> Unit)? = null): SmsMode {
        val new = computeMode()
        val old = _mode.value
        if (old != new) {
            _mode.value = new
            onChange?.invoke(old, new)
        }
        return new
    }

    private fun computeMode(): SmsMode = when {
        isRoleHeld() -> SmsMode.FULL
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED -> SmsMode.COMPANION
        else -> SmsMode.NONE
    }
}
