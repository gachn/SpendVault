package online.velozen.spendvault.otp

import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import online.velozen.spendvault.messaging.IncomingMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpIngestorTest {

    private val t0 = 1_765_000_000_000L
    private val dao = FakeOtpDao()
    private val repo = OtpRepository(dao) { t0 }
    private val alerts = mutableListOf<OtpEntity>()
    private var settings = OtpSettings()
    private var detectCalls = 0
    private val countingDetect: OtpDetect = { body, sender, ts, source ->
        detectCalls++
        OtpDetector.detect(body, sender, ts, source)
    }
    private val ingestor = OtpIngestor(repo, { otp, _ -> alerts += otp }, { settings }, countingDetect)
    private val hook = OtpDetectorHook(ingestor)

    private fun sms(body: String, id: Long = 7, at: Long = t0) =
        IncomingMessage(messageId = id, threadId = 3, address = "VM-HDFCBK", body = body, receivedAt = at, subId = -1)

    @Test
    fun smsOtpIsStoredAndAlertedOnce() = runTest {
        val id = hook.onIncomingMessage(sms("482913 is your OTP for login. Valid for 3 mins."))
        assertNotNull(id)
        val row = dao.row(id!!)!!
        assertEquals("482913", row.code)
        assertEquals(7L, row.messageId)
        assertEquals(OtpSourceKind.SMS, row.source)
        assertEquals(listOf(row), alerts)

        // The same code again (e.g. resent) returns the same id without a second popup.
        val again = hook.onIncomingMessage(sms("482913 is your OTP for login. Valid for 3 mins.", id = 8, at = t0 + 10_000))
        assertEquals(id, again)
        assertEquals(1, alerts.size)
    }

    @Test
    fun nonOtpSmsReturnsNull() = runTest {
        assertNull(hook.onIncomingMessage(sms("Dinner tonight at 8?")))
        assertTrue(dao.rows.isEmpty())
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun smsDetectionOffSkipsDetector() = runTest {
        settings = settings.copy(detectSms = false)
        assertNull(hook.onIncomingMessage(sms("482913 is your OTP.")))
        assertEquals(0, detectCalls)
    }

    @Test
    fun notificationFromAllowedAppIsStoredWithoutText() = runTest {
        settings = settings.copy(readAppNotifications = true, allowedPackages = setOf("com.bank.app"))
        val id = ingestor.ingestNotification("com.bank.app", "HDFC Bank", "Your OTP is 551234. Do not share.", t0)
        val row = dao.row(id!!)!!
        assertEquals("551234", row.code)
        assertEquals(OtpSourceKind.APP, row.source)
        assertEquals("com.bank.app", row.sourcePackage)
        assertNull(row.messageId)
        // SEC-6: the entity has no field that could hold the notification text.
        assertFalse(row.toString().contains("Do not share"))
        assertEquals(1, alerts.size)
    }

    @Test
    fun notificationFromAppNotAllowedIsIgnored() = runTest {
        settings = settings.copy(readAppNotifications = true, allowedPackages = setOf("com.bank.app"))
        assertNull(ingestor.ingestNotification("com.other", "Other", "Your OTP is 551234.", t0))
        assertEquals(0, detectCalls)
    }

    @Test
    fun notificationReadingOffIgnoresEverything() = runTest {
        settings = settings.copy(readAppNotifications = false, allowedPackages = setOf("com.bank.app"))
        assertNull(ingestor.ingestNotification("com.bank.app", "HDFC", "Your OTP is 551234.", t0))
        assertEquals(0, detectCalls)
    }

    @Test
    fun gateRules() {
        val on = OtpSettings(readAppNotifications = true, allowedPackages = setOf("a", "me"))
        assertTrue(NotificationGate.shouldInspect("a", on, ownPackage = "me"))
        assertFalse(NotificationGate.shouldInspect("b", on, ownPackage = "me"))
        assertFalse(NotificationGate.shouldInspect("me", on, ownPackage = "me"))
        assertFalse(NotificationGate.shouldInspect("a", on.copy(readAppNotifications = false), ownPackage = "me"))
    }
}
