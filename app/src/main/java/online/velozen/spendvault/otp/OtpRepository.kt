package online.velozen.spendvault.otp

import kotlinx.coroutines.flow.Flow
import online.velozen.spendvault.data.db.OtpDao
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** Outcome of [OtpRepository.save]: the row the code lives in, and whether it was new. */
data class SavedOtp(val otp: OtpEntity, val isNew: Boolean) {
    val id: Long get() = otp.id
}

/**
 * Storage of detected OTPs (SPEC §5.3). Everything stays in the encrypted DB; nothing here is
 * exported, backed up or sent anywhere.
 */
class OtpRepository(
    private val dao: OtpDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * Stores [result]. The same code arriving twice within [DEDUPE_WINDOW_MS] — typically the
     * SMS and a bank app's notification, or the default SMS app's own notification in companion
     * mode — is kept once: the existing row is returned with `isNew = false`.
     */
    suspend fun save(result: OtpResult, messageId: Long?): SavedOtp {
        dao.findRecentByCode(result.code, result.receivedAt - DEDUPE_WINDOW_MS)?.let { existing ->
            val sameIssuer = existing.issuer == null || result.issuer == null || existing.issuer == result.issuer
            if (sameIssuer) return SavedOtp(existing, isNew = false)
        }
        val entity = result.toEntity(messageId)
        val id = dao.insert(entity)
        return SavedOtp(entity.copy(id = id), isNew = true)
    }

    fun observeVisible(): Flow<List<OtpEntity>> = dao.observeVisible()

    fun observe(id: Long): Flow<OtpEntity?> = dao.observeById(id)

    suspend fun get(id: Long): OtpEntity? = dao.getById(id)

    suspend fun markCopied(id: Long) = dao.markCopied(id, clock())

    /** Hides the OTP from the vault now; the cleanup worker purges the row. */
    suspend fun delete(id: Long) = dao.markDeleted(id, clock())

    companion object {
        val DEDUPE_WINDOW_MS: Long = TimeUnit.MINUTES.toMillis(3)
    }
}

internal fun OtpResult.toEntity(messageId: Long?): OtpEntity {
    val app = source as? OtpSource.AppNotification
    return OtpEntity(
        code = code,
        issuer = issuer,
        purpose = purpose.name,
        amountMinor = amount?.let { (it * 100).roundToLong() },
        currency = currency,
        merchant = merchant,
        source = if (app != null) OtpSourceKind.APP else OtpSourceKind.SMS,
        sourcePackage = app?.packageName,
        sender = sender,
        messageId = if (app != null) null else messageId,
        receivedAt = receivedAt,
        expiresAt = expiresAt,
        copiedAt = null,
        deletedAt = null,
    )
}

/** Parsed [OtpEntity.purpose], tolerant of unknown names. */
val OtpEntity.purposeEnum: OtpPurpose
    get() = OtpPurpose.entries.firstOrNull { it.name == purpose } ?: OtpPurpose.UNKNOWN

fun OtpEntity.isActive(now: Long): Boolean = expiresAt > now
