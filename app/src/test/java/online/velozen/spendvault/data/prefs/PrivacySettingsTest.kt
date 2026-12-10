package online.velozen.spendvault.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacySettingsTest {

    private class MemPrefs : BooleanPrefs {
        val map = mutableMapOf<String, Boolean>()
        override fun getBoolean(key: String, default: Boolean) = map[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    }

    @Test
    fun defaultsAreOn() {
        val s = PrivacySettings(MemPrefs())
        assertEquals(PrivacyPrefs(aiParsingEnabled = true, sharePatternsEnabled = true), s.prefs.value)
        assertTrue(s.aiParsingEnabled())
        assertTrue(s.sharePatternsEnabled())
    }

    @Test
    fun togglesPersistAndUpdateFlow() {
        val store = MemPrefs()
        val s = PrivacySettings(store)
        s.setAiParsingEnabled(false)
        s.setSharePatternsEnabled(false)
        assertFalse(s.prefs.value.aiParsingEnabled)
        assertFalse(s.prefs.value.sharePatternsEnabled)
        assertEquals(false, store.map[PrivacySettings.KEY_AI_PARSING])
        assertEquals(false, store.map[PrivacySettings.KEY_SHARE_PATTERNS])

        // A fresh instance (app restart) reads the persisted values.
        val reloaded = PrivacySettings(store)
        assertFalse(reloaded.aiParsingEnabled())
        assertFalse(reloaded.prefs.value.sharePatternsEnabled)
    }

    @Test
    fun togglesAreIndependent() {
        val s = PrivacySettings(MemPrefs())
        s.setAiParsingEnabled(false)
        assertTrue(s.sharePatternsEnabled())
        s.setAiParsingEnabled(true)
        assertTrue(s.prefs.value.aiParsingEnabled)
    }
}
