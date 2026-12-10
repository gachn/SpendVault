package online.velozen.spendvault.data.prefs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Privacy & security toggles from Settings (SPEC §5.7 PRIV-5, §5.8).
 *
 * - [aiParsingEnabled]: off means on-device patterns only; every AI call site is gated through
 *   [AiConfigStore.isUsable], which consults this flag.
 * - [sharePatternsEnabled]: off means learned message patterns are never uploaded to the shared
 *   pattern library (downloads still happen).
 */
data class PrivacyPrefs(
    val aiParsingEnabled: Boolean = true,
    val sharePatternsEnabled: Boolean = true,
)

/** Minimal boolean key-value store so the toggle logic is testable without Android. */
interface BooleanPrefs {
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

/** Persists [PrivacyPrefs] and exposes them as a flow plus synchronous getters for workers. */
class PrivacySettings(private val store: BooleanPrefs) {

    private val _prefs = MutableStateFlow(load())
    val prefs: StateFlow<PrivacyPrefs> = _prefs.asStateFlow()

    fun aiParsingEnabled(): Boolean = store.getBoolean(KEY_AI_PARSING, true)
    fun sharePatternsEnabled(): Boolean = store.getBoolean(KEY_SHARE_PATTERNS, true)

    fun setAiParsingEnabled(enabled: Boolean) {
        store.putBoolean(KEY_AI_PARSING, enabled)
        _prefs.value = _prefs.value.copy(aiParsingEnabled = enabled)
    }

    fun setSharePatternsEnabled(enabled: Boolean) {
        store.putBoolean(KEY_SHARE_PATTERNS, enabled)
        _prefs.value = _prefs.value.copy(sharePatternsEnabled = enabled)
    }

    private fun load() = PrivacyPrefs(
        aiParsingEnabled = aiParsingEnabled(),
        sharePatternsEnabled = sharePatternsEnabled(),
    )

    companion object {
        const val KEY_AI_PARSING = "privacy_ai_parsing_enabled"
        const val KEY_SHARE_PATTERNS = "privacy_share_patterns_enabled"
    }
}
