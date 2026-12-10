package online.velozen.spendvault.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import online.velozen.spendvault.data.db.CloudPackVersion
import online.velozen.spendvault.data.db.PatternDao
import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.SmsPatternEntity

/** In-memory [PatternDao] mirroring the SQL of the queries sync uses. */
class FakePatternDao : PatternDao {
    val rows = mutableListOf<SmsPatternEntity>()
    private var nextId = 1L
    private val flow = MutableStateFlow<List<SmsPatternEntity>>(emptyList())

    override suspend fun enabledOrdered() = rows.filter { it.enabled }.sortedByDescending { it.priority }
    override fun observeAll(): Flow<List<SmsPatternEntity>> = flow
    override suspend fun insert(pattern: SmsPatternEntity): Long {
        val id = nextId++
        rows += pattern.copy(id = id)
        return id
    }
    override suspend fun incrementMatch(id: Long, at: Long) {
        rows.replaceAll { if (it.id == id) it.copy(matchCount = it.matchCount + 1, lastMatchedAt = at) else it }
    }
    override suspend fun setEnabled(id: Long, enabled: Boolean) {
        rows.replaceAll { if (it.id == id) it.copy(enabled = enabled) else it }
    }
    override suspend fun delete(id: Long) { rows.removeAll { it.id == id } }
    override suspend fun count() = rows.size
    override suspend fun countBySource(source: String) = rows.count { it.source == source }
    override suspend fun names() = rows.map { it.name }
    override suspend fun clear() = rows.clear()
    override suspend fun cloudPackVersions() = rows
        .filter { it.source == PatternSource.CLOUD && it.senderKey != null && it.cloudVersion != null }
        .groupBy { it.senderKey!! }
        .map { (k, v) -> CloudPackVersion(k, v.maxOf { it.cloudVersion!! }) }
    override suspend fun cloudPack(senderKey: String) =
        rows.filter { it.source == PatternSource.CLOUD && it.senderKey == senderKey }
    override suspend fun deleteCloudPack(senderKey: String) {
        rows.removeAll { it.source == PatternSource.CLOUD && it.senderKey == senderKey }
    }
    override suspend fun withTemplate() =
        rows.filter { it.template != null && it.source in setOf(PatternSource.HEURISTIC, PatternSource.AI) }
}
