package online.velozen.spendvault.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Where pattern packs come from. [HttpPackSource] in the app; a fake in tests. */
interface PackSource {
    suspend fun manifest(country: String): PackManifest?
    suspend fun pack(country: String, senderKey: String, entry: PackManifest.Entry): PatternPack?
}

/**
 * Reads packs from static hosting. A pack is accepted only if its bytes hash to the manifest's
 * sha256, so a stale CDN copy or a truncated download is ignored rather than half-applied.
 */
class HttpPackSource(private val baseUrl: String) : PackSource {

    override suspend fun manifest(country: String): PackManifest? =
        get("$baseUrl/$country/manifest.json", MAX_MANIFEST_BYTES)?.let { PackManifest.parse(String(it, Charsets.UTF_8)) }

    override suspend fun pack(country: String, senderKey: String, entry: PackManifest.Entry): PatternPack? {
        val bytes = get("$baseUrl/$country/$senderKey.json", MAX_PACK_BYTES) ?: return null
        if (sha256(bytes) != entry.sha256) return null
        return PatternPack.parse(String(bytes, Charsets.UTF_8), senderKey, entry.version)
    }

    private suspend fun get(url: String, maxBytes: Int): ByteArray? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) return@withContext null
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://spendlens-95211.web.app/packs"
        private const val MAX_MANIFEST_BYTES = 512 * 1024
        private const val MAX_PACK_BYTES = 256 * 1024

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
