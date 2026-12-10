package online.velozen.spendvault.otp

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import online.velozen.spendvault.data.db.OtpDao
import online.velozen.spendvault.data.db.OtpEntity

/** In-memory [OtpDao] mirroring the SQL semantics of the Room queries. */
class FakeOtpDao : OtpDao {

    /** A `messages` row as far as the OTP queries see it. */
    data class Msg(val id: Long, val threadId: Long, val providerId: Long?, var otpId: Long?)

    private val state = MutableStateFlow<List<OtpEntity>>(emptyList())
    val rows: List<OtpEntity> get() = state.value
    val messages = mutableMapOf<Long, Msg>()
    val refreshedThreads = mutableListOf<Long>()
    private var nextId = 1L

    fun row(id: Long): OtpEntity? = rows.firstOrNull { it.id == id }

    private fun replace(id: Long, f: (OtpEntity) -> OtpEntity) {
        state.value = rows.map { if (it.id == id) f(it) else it }
    }

    override suspend fun insert(otp: OtpEntity): Long {
        val id = if (otp.id != 0L) otp.id else nextId
        nextId = maxOf(nextId, id + 1)
        state.value = rows + otp.copy(id = id)
        return id
    }

    override suspend fun getById(id: Long): OtpEntity? = row(id)

    override fun observeById(id: Long): Flow<OtpEntity?> = state.map { list -> list.firstOrNull { it.id == id } }

    override fun observeVisible(): Flow<List<OtpEntity>> = state.map { list ->
        list.filter { it.deletedAt == null }.sortedWith(compareByDescending<OtpEntity> { it.receivedAt }.thenByDescending { it.id })
    }

    override suspend fun findRecentByCode(code: String, since: Long): OtpEntity? =
        rows.filter { it.code == code && it.receivedAt >= since && it.deletedAt == null }.maxByOrNull { it.receivedAt }

    override suspend fun markCopied(id: Long, at: Long) = replace(id) { it.copy(copiedAt = at) }

    override suspend fun markDeleted(id: Long, at: Long) = replace(id) { it.copy(deletedAt = at) }

    override suspend fun listPurgeable(receivedBefore: Long): List<OtpEntity> =
        rows.filter { it.deletedAt != null || it.receivedAt < receivedBefore }

    override suspend fun deleteByIds(ids: List<Long>): Int {
        val before = rows.size
        state.value = rows.filterNot { it.id in ids }
        return before - rows.size
    }

    override fun observeActiveCount(now: Long): Flow<Int> =
        state.map { list -> list.count { it.deletedAt == null && it.expiresAt > now } }

    override suspend fun clearMessageLinks(otpIds: List<Long>): Int {
        val linked = messages.values.filter { it.otpId in otpIds }
        linked.forEach { it.otpId = null }
        return linked.size
    }

    override suspend fun providerIdsOf(messageIds: List<Long>): List<Long> =
        messageIds.mapNotNull { messages[it]?.providerId }

    override suspend fun threadIdsOf(messageIds: List<Long>): List<Long> =
        messageIds.mapNotNull { messages[it]?.threadId }.distinct()

    override suspend fun deleteMessages(messageIds: List<Long>): Int =
        messageIds.count { messages.remove(it) != null }

    override suspend fun refreshConversations(threadIds: List<Long>): Int {
        refreshedThreads += threadIds
        return threadIds.size
    }
}

internal fun otpResult(
    code: String = "482913",
    issuer: String? = "HDFC Bank",
    receivedAt: Long = 1_765_000_000_000L,
    validityMinutes: Int = 10,
    source: OtpSource = OtpSource.Sms,
    purpose: OtpPurpose = OtpPurpose.LOGIN,
    amount: Double? = null,
    merchant: String? = null,
    sender: String = "VM-HDFCBK",
) = OtpResult(
    code = code,
    issuer = issuer,
    purpose = purpose,
    validityMinutes = validityMinutes,
    expiresAt = receivedAt + validityMinutes * 60_000L,
    amount = amount,
    currency = amount?.let { "INR" },
    merchant = merchant,
    confidence = 0.95f,
    source = source,
    sender = sender,
    receivedAt = receivedAt,
)
