package online.velozen.spendvault.messaging

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import online.velozen.spendvault.inbox.SenderId
import online.velozen.spendvault.inbox.SenderRule
import org.json.JSONObject

/**
 * User sender rules (SPEC INB-4: "Always show X in Offers"). Kept in SharedPreferences rather
 * than a new Room table so P0-b needs no schema migration; keyed by [SenderId.key] so one rule
 * covers every operator prefix of a DLT header.
 */
class SenderRuleStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("sender_rules", Context.MODE_PRIVATE)
    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<List<SenderRule>> = _rules.asStateFlow()

    fun current(): List<SenderRule> = _rules.value

    /** Files every future message from [sender] under [category] (a [MessageCategory] const). */
    fun setRule(sender: String, category: String) {
        val inbox = InboxCategories.fromStored(category) ?: return
        val key = SenderId.parse(sender).key
        if (key.isEmpty()) return
        val map = _rules.value.associate { it.key to it }.toMutableMap()
        map[key] = SenderRule(sender, inbox)
        save(map.values.toList())
    }

    fun removeRule(sender: String) {
        val key = SenderId.parse(sender).key
        save(_rules.value.filterNot { it.key == key })
    }

    private fun save(list: List<SenderRule>) {
        val json = JSONObject()
        list.forEach { json.put(it.sender, it.category.name) }
        prefs.edit().putString(KEY, json.toString()).apply()
        _rules.value = list
    }

    private fun load(): List<SenderRule> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val json = JSONObject(raw)
            json.keys().asSequence().mapNotNull { sender ->
                val cat = runCatching {
                    online.velozen.spendvault.inbox.InboxCategory.valueOf(json.getString(sender))
                }.getOrNull() ?: return@mapNotNull null
                SenderRule(sender, cat)
            }.toList()
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY = "rules"
    }
}
