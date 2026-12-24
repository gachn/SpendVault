package online.velozen.spendvault.ui.otp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.otp.OtpDetector
import online.velozen.spendvault.otp.OtpFormat
import online.velozen.spendvault.otp.isActive

/** Codes shown on top of the OTP tab at [now]: not deleted, not expired, soonest to expire first. */
fun activeOtps(otps: List<OtpEntity>, now: Long): List<OtpEntity> =
    otps.filter { it.deletedAt == null && it.isActive(now) }.sortedBy { it.expiresAt }

/** Text of the inbox code chip. With the biometric lock on, the code itself stays behind the lock. */
fun otpChipLabel(code: String, requireBiometric: Boolean): String =
    if (requireBiometric) "OTP" else OtpFormat.group(code)

/** Whether the inbox window must be `FLAG_SECURE` (SEC-3): the OTP tab or a detail sheet is showing. */
fun secureOtpWindow(blockScreenshots: Boolean, otpTabSelected: Boolean, detailOpen: Boolean): Boolean =
    blockScreenshots && (otpTabSelected || detailOpen)

/**
 * The OTP behind the opened id, read by id so a code that has just arrived is found too. Null while
 * nothing is open, and as soon as the OTP is deleted or purged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Long?>.openedOtp(observe: (Long) -> Flow<OtpEntity?>): Flow<OtpEntity?> =
    flatMapLatest { id -> if (id == null) flowOf(null) else observe(id) }
        .map { otp -> otp?.takeIf { it.deletedAt == null } }

/** Code found in [snippet]; null when the detector found none. */
private class DetectedCode(val snippet: String, val code: String?)

/**
 * Fills in the code of conversations filed as OTP whose newest message has no OTP row (imported
 * history, or the row was purged), so they are highlighted too. Detection runs on [dispatcher]: the
 * list is emitted at once and again when the codes are known, and each snippet is read only once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<List<ConversationWithTxn>>.withDetectedOtps(
    dispatcher: CoroutineDispatcher,
    detect: (body: String, sender: String, at: Long) -> String? = { body, sender, at ->
        OtpDetector.detect(body, sender, at)?.code
    },
): Flow<List<ConversationWithTxn>> {
    val source = this
    return flow {
        val known = HashMap<Long, DetectedCode>()
        emitAll(
            source.transformLatest { list ->
                val unlinked = list.filter { it.hasUnlinkedOtp() }
                if (unlinked.isEmpty()) {
                    emit(list)
                    return@transformLatest
                }
                emit(list.withCodes(known))
                val missing = unlinked.filter { it.detected(known) == null }
                if (missing.isEmpty()) return@transformLatest
                withContext(dispatcher) {
                    missing.forEach { c ->
                        ensureActive()
                        val conv = c.conversation
                        val sender = conv.addresses.substringBefore(ConversationEntity.ADDRESS_SEPARATOR)
                        val body = conv.snippet.orEmpty()
                        known[conv.threadId] = DetectedCode(body, detect(body, sender, conv.lastMessageAt))
                    }
                }
                emit(list.withCodes(known))
            },
        )
    }
}

/** A linked OTP never gets here, so a code the user deleted is not brought back. */
private fun ConversationWithTxn.hasUnlinkedOtp(): Boolean =
    otpId == null && txnAmountMinor == null &&
        conversation.category == MessageCategory.OTP && !conversation.snippet.isNullOrBlank()

private fun ConversationWithTxn.detected(known: Map<Long, DetectedCode>): DetectedCode? =
    known[conversation.threadId]?.takeIf { it.snippet == conversation.snippet }

private fun List<ConversationWithTxn>.withCodes(known: Map<Long, DetectedCode>): List<ConversationWithTxn> = map { c ->
    val code = if (c.hasUnlinkedOtp()) c.detected(known)?.code else null
    if (code == null) c else c.copy(otpCode = code)
}
