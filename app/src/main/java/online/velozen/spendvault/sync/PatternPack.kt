package online.velozen.spendvault.sync

import org.json.JSONObject

/**
 * Shared pattern packs, served as static files (Firebase Hosting):
 *
 * - `<base>/<COUNTRY>/manifest.json`
 *   `{"format":1,"country":"IN","senders":{"HDFCBK":{"v":3,"sha256":"…"}}}`
 * - `<base>/<COUNTRY>/<SENDERKEY>.json`
 *   `{"format":1,"senderKey":"HDFCBK","v":3,"patterns":[{"id":"…","name":"…","template":"…","fields":{…}}]}`
 *
 * A pack carries masked PRIV-1 templates, never regexes: the device builds each regex itself with
 * [online.velozen.spendvault.privacy.PatternTemplate.toBodyRegex], so the server cannot push an
 * arbitrary (or catastrophically backtracking) expression.
 */
data class PackManifest(val country: String, val senders: Map<String, Entry>) {
    data class Entry(val version: Int, val sha256: String)

    companion object {
        const val FORMAT = 1
        private val KEY = Regex("^[A-Z0-9]{3,11}$")
        private val HEX64 = Regex("^[0-9a-f]{64}$")

        fun parse(json: String): PackManifest? = runCatching {
            val o = JSONObject(json)
            if (o.optInt("format") != FORMAT) return null
            val senders = o.getJSONObject("senders")
            val map = LinkedHashMap<String, Entry>()
            for (key in senders.keys()) {
                if (!KEY.matches(key)) continue
                val e = senders.getJSONObject(key)
                val v = e.getInt("v")
                val sha = e.getString("sha256").lowercase()
                if (v > 0 && HEX64.matches(sha)) map[key] = Entry(v, sha)
            }
            PackManifest(o.getString("country"), map)
        }.getOrNull()
    }
}

data class PackPattern(
    val id: String,
    val name: String,
    val template: String,
    val fields: Map<String, String>,
)

data class PatternPack(val senderKey: String, val version: Int, val patterns: List<PackPattern>) {
    companion object {
        const val MAX_PATTERNS = 64
        const val MAX_TEMPLATE_CHARS = 640

        /** Parse a pack, rejecting it unless it is the [senderKey] / [version] the manifest promised. */
        fun parse(json: String, senderKey: String, version: Int): PatternPack? = runCatching {
            val o = JSONObject(json)
            if (o.optInt("format") != PackManifest.FORMAT) return null
            if (o.getString("senderKey") != senderKey || o.getInt("v") != version) return null
            val arr = o.getJSONArray("patterns")
            val patterns = (0 until minOf(arr.length(), MAX_PATTERNS)).mapNotNull { i ->
                runCatching {
                    val p = arr.getJSONObject(i)
                    val template = p.getString("template")
                    if (template.length > MAX_TEMPLATE_CHARS) return@runCatching null
                    val f = p.getJSONObject("fields")
                    PackPattern(
                        id = p.getString("id").take(64),
                        name = p.optString("name").ifBlank { "Shared: $senderKey" }.take(80),
                        template = template,
                        fields = f.keys().asSequence().associateWith { f.getString(it) },
                    )
                }.getOrNull()
            }
            PatternPack(senderKey, version, patterns)
        }.getOrNull()
    }
}

/** What a sync should change, given the inbox, the manifest and what is installed. */
data class PackPlan(val fetch: List<String>, val drop: List<String>) {
    companion object {
        /**
         * Fetch packs for senders in the inbox whose installed version differs from the manifest.
         * Drop installed packs the manifest no longer lists (withdrawn by the server).
         */
        fun of(inboxKeys: Set<String>, manifest: PackManifest, installed: Map<String, Int>): PackPlan {
            val fetch = inboxKeys.filter { key ->
                val entry = manifest.senders[key] ?: return@filter false
                installed[key] != entry.version
            }.sorted()
            val drop = installed.keys.filter { it !in manifest.senders }.sorted()
            return PackPlan(fetch, drop)
        }
    }
}
