package online.velozen.spendvault.otp

import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.messaging.IncomingMessage
import online.velozen.spendvault.messaging.OtpMessageHook

/** What happens when a new code is stored: heads-up, auto-copy. Implemented by [OtpNotifier]. */
fun interface OtpAlerts {
    fun onNewOtp(otp: OtpEntity, settings: OtpSettings)
}

/** [OtpDetector.detect]'s shape, injectable for tests. */
typealias OtpDetect = (body: String, sender: String, timestamp: Long, source: OtpSource) -> OtpResult?

/**
 * Single entry for both OTP sources (SMS hook, notification listener): detect → store → alert.
 * Pure apart from its collaborators, so it is unit-tested with fakes.
 */
class OtpIngestor(
    private val repository: OtpRepository,
    private val alerts: OtpAlerts,
    private val settings: () -> OtpSettings,
    private val detect: OtpDetect = OtpDetector::detect,
) {

    /** SMS path. Returns the stored OTP id, or null when SMS detection is off or no code was found. */
    suspend fun ingestSms(message: IncomingMessage): Long? {
        val s = settings()
        if (!s.detectSms) return null
        val result = detect(message.body, message.address, message.receivedAt, OtpSource.Sms) ?: return null
        return store(result, message.messageId, s)
    }

    /**
     * Notification path (OTP-5). The caller has already checked [NotificationGate.shouldInspect];
     * [title] and [text] are only parsed here, never stored (SEC-6) — the entity keeps the code
     * and parsed fields alone.
     */
    suspend fun ingestNotification(packageName: String, title: String, text: String, postedAt: Long): Long? {
        val s = settings()
        if (!NotificationGate.shouldInspect(packageName, s, ownPackage = null)) return null
        val result = detect(text, title, postedAt, OtpSource.AppNotification(packageName)) ?: return null
        return store(result, messageId = null, s)
    }

    private suspend fun store(result: OtpResult, messageId: Long?, s: OtpSettings): Long {
        val saved = repository.save(result, messageId)
        if (saved.isNew) alerts.onNewOtp(saved.otp, s)
        return saved.id
    }
}

/** The pipeline's OTP step (SPEC §8.3), registered in AppContainer. */
class OtpDetectorHook(private val ingestor: OtpIngestor) : OtpMessageHook {
    override suspend fun onIncomingMessage(message: IncomingMessage): Long? = ingestor.ingestSms(message)
}

/** Which notifications the listener may look at (OTP-5 per-app allowlist, SEC-6). */
object NotificationGate {
    fun shouldInspect(packageName: String, settings: OtpSettings, ownPackage: String?): Boolean =
        settings.readAppNotifications &&
            packageName != ownPackage &&
            packageName in settings.allowedPackages
}
