package online.velozen.spendvault.ui.otp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.velozen.spendvault.data.db.MessageDao
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.otp.OtpCleanupWorker
import online.velozen.spendvault.otp.OtpClipboard
import online.velozen.spendvault.otp.OtpRepository
import online.velozen.spendvault.otp.OtpRetention
import online.velozen.spendvault.otp.OtpSettings
import online.velozen.spendvault.otp.OtpSettingsStore
import java.util.concurrent.ConcurrentHashMap

/** A launchable app the user can allow OTP reading for. */
data class OtpApp(val packageName: String, val label: String)

/** The original SMS an OTP came from (detail sheet). */
data class OtpOrigin(val body: String, val threadId: Long)

class OtpVaultViewModel(
    private val appContext: Context,
    private val repository: OtpRepository,
    private val settingsStore: OtpSettingsStore,
    private val clipboard: OtpClipboard,
    private val messageDao: MessageDao,
) : ViewModel() {

    val otps: StateFlow<List<OtpEntity>> = repository.observeVisible()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val openedId = MutableStateFlow<Long?>(null)

    /** The OTP whose detail sheet is open, or null. */
    val opened: StateFlow<OtpEntity?> = openedId.openedOtp(repository::observe)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val settings: StateFlow<OtpSettings> = settingsStore.settings

    private val _apps = MutableStateFlow<List<OtpApp>>(emptyList())
    val apps: StateFlow<List<OtpApp>> = _apps.asStateFlow()

    private val labels = ConcurrentHashMap<String, String>()

    /** Opens the detail sheet of OTP [id]; null closes it. */
    fun open(id: Long?) { openedId.value = id }

    fun copy(otp: OtpEntity) {
        clipboard.copy(otp.code, settingsStore.current().clipboardClearSeconds)
        viewModelScope.launch { repository.markCopied(otp.id) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun updateSettings(transform: (OtpSettings) -> OtpSettings) = settingsStore.update(transform)

    fun setAppAllowed(packageName: String, allowed: Boolean) = settingsStore.setAppAllowed(packageName, allowed)

    /** Changing retention applies at once rather than at the next hourly run. */
    fun setRetention(retention: OtpRetention) {
        settingsStore.update { it.copy(retention = retention) }
        OtpCleanupWorker.runNow(appContext)
    }

    fun setDeleteOtpSms(enabled: Boolean) {
        settingsStore.update { it.copy(deleteOtpSms = enabled) }
        if (enabled) OtpCleanupWorker.runNow(appContext)
    }

    suspend fun origin(messageId: Long): OtpOrigin? = withContext(Dispatchers.IO) {
        messageDao.getById(messageId)?.let { OtpOrigin(it.body, it.threadId) }
    }

    /** Human label of [packageName], cached; falls back to the package name. */
    fun appLabel(packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            val pm = appContext.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
    }

    /** Loads the launcher apps (once) for the per-app allowlist. */
    fun loadApps() {
        if (_apps.value.isNotEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val pm = appContext.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val own = appContext.packageName
            _apps.value = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .asSequence()
                .map { it.activityInfo.packageName }
                .filter { it != own }
                .distinct()
                .map { OtpApp(it, appLabel(it)) }
                .sortedBy { it.label.lowercase() }
                .toList()
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                OtpVaultViewModel(
                    appContext = container.appContext,
                    repository = container.otpRepository,
                    settingsStore = container.otpSettingsStore,
                    clipboard = container.otpClipboard,
                    messageDao = container.database.messageDao(),
                )
            }
        }
    }
}
