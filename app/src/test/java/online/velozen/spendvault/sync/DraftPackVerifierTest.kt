package online.velozen.spendvault.sync

import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Server-side gate, run by the pattern-registry workflow (firebase/registry): the app's own
 * [PackVerifier] checks every drafted pack before it is published, so the server never ships a
 * template the app would refuse. Writes `rejected.json` (`["IN/HDFCBK/<patternId>", …]`) next to
 * the drafts; `registry.mjs publish` leaves those out and refuses to run without the file.
 *
 * Skipped unless PACK_DRAFTS_DIR is set.
 */
class DraftPackVerifierTest {

    @Test
    fun `verify drafted packs`() {
        val dir = System.getenv("PACK_DRAFTS_DIR")?.let(::File)
        assumeTrue("PACK_DRAFTS_DIR not set", dir != null && dir.isDirectory)
        File(dir, "rejected.json").writeText(JSONArray(rejected(dir!!)).toString())
    }

    companion object {
        fun rejected(dir: File): List<String> {
            val out = mutableListOf<String>()
            dir.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.forEach { country ->
                country.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }.forEach { file ->
                    val key = file.nameWithoutExtension
                    val json = file.readText()
                    val pack = PatternPack.parse(json, key, 0)
                    val ids = runCatching {
                        val arr = org.json.JSONObject(json).getJSONArray("patterns")
                        (0 until arr.length()).map { arr.getJSONObject(it).getString("id") }
                    }.getOrDefault(emptyList())
                    if (pack == null) {
                        ids.forEach { out += "${country.name}/$key/$it" }
                        return@forEach
                    }
                    val parsedIds = pack.patterns.map { it.id }.toSet()
                    ids.filter { it !in parsedIds }.forEach { out += "${country.name}/$key/$it" }
                    for (p in pack.patterns) {
                        val one = PackVerifier.verify(pack.copy(patterns = listOf(p)))
                        if (one.accepted.isEmpty()) out += "${country.name}/$key/${p.id}"
                    }
                }
            }
            return out
        }
    }
}
