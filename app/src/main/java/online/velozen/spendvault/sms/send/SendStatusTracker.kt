package online.velozen.spendvault.sms.send

import online.velozen.spendvault.data.db.MessageStatus

/**
 * Pure status transitions for an outgoing (possibly multipart) SMS. One sent / delivered event
 * arrives per part; we don't persist per-part state, so:
 *  - any failed part ⇒ FAILED (sticky — a later part's success never clears it);
 *  - the last part's success ⇒ SENT / DELIVERED;
 *  - DELIVERED never regresses to SENT (events can arrive out of order).
 */
object SendStatusTracker {

    enum class Kind { SENT, DELIVERED }

    data class Event(val kind: Kind, val success: Boolean, val part: Int, val partCount: Int)

    /** New status for a message currently in [current], or null to leave it unchanged. */
    fun next(current: String, event: Event): String? {
        if (current == MessageStatus.FAILED) return null
        if (!event.success) return MessageStatus.FAILED
        val isLast = event.part >= event.partCount - 1
        if (!isLast) return null
        return when (event.kind) {
            Kind.SENT -> if (current == MessageStatus.DELIVERED) null else MessageStatus.SENT
            Kind.DELIVERED -> MessageStatus.DELIVERED
        }.takeIf { it != current }
    }
}
