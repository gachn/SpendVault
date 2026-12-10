package online.velozen.spendvault.otp

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpCleanupTest {

    private val hour = 3_600_000L
    private val now = 1_765_000_000_000L
    private val dao = FakeOtpDao()

    private class FakeDeleter(var allowed: Boolean) : OtpSmsDeleter {
        val deleted = mutableListOf<Long>()
        override fun canDelete() = allowed
        override suspend fun deleteFromProvider(providerIds: List<Long>) {
            deleted += providerIds
        }
    }

    private val deleter = FakeDeleter(allowed = true)
    private var transactions = 0
    private val cleanup = OtpCleanup(dao, deleter, clock = { now }, inTransaction = { transactions++; it() })

    /** Inserts an SMS OTP received [ageHours] ago, linked to message [msgId]. */
    private suspend fun sms(ageHours: Long, msgId: Long, code: String = "$msgId$msgId$msgId"): Long {
        val id = dao.insert(otpResult(code = code, receivedAt = now - ageHours * hour).toEntity(msgId))
        dao.messages[msgId] = FakeOtpDao.Msg(msgId, threadId = 100 + msgId, providerId = 1000 + msgId, otpId = id)
        return id
    }

    @Test
    fun purgesOtpsOlderThanRetention() = runTest {
        val old = sms(ageHours = 30, msgId = 1)
        val fresh = sms(ageHours = 2, msgId = 2)
        val report = cleanup.run(OtpSettings(retention = OtpRetention.ONE_DAY))
        assertEquals(1, report.otpsPurged)
        assertNull(dao.row(old))
        assertNotNull(dao.row(fresh))
        // Message stays (deleteOtpSms off) but loses its link to the purged OTP.
        assertNull(dao.messages[1]!!.otpId)
        assertEquals(0, report.messagesDeleted)
        assertTrue(deleter.deleted.isEmpty())
    }

    @Test
    fun softDeletedOtpsArePurgedRegardlessOfAge() = runTest {
        val id = sms(ageHours = 0, msgId = 1)
        dao.markDeleted(id, now)
        val report = cleanup.run(OtpSettings(retention = OtpRetention.SEVEN_DAYS, deleteOtpSms = true))
        assertEquals(1, report.otpsPurged)
        // A vault delete never deletes the conversation message.
        assertNotNull(dao.messages[1])
        assertTrue(deleter.deleted.isEmpty())
    }

    @Test
    fun neverRetentionKeepsOldOtps() = runTest {
        val old = sms(ageHours = 24 * 365, msgId = 1)
        val deleted = sms(ageHours = 1, msgId = 2)
        dao.markDeleted(deleted, now)
        val report = cleanup.run(OtpSettings(retention = OtpRetention.NEVER, deleteOtpSms = true))
        assertEquals(1, report.otpsPurged)
        assertNotNull(dao.row(old))
        assertNull(dao.row(deleted))
        assertEquals(2, dao.messages.size)
    }

    @Test
    fun deletesAgedOtpSmsWhenEnabledAndDefaultApp() = runTest {
        sms(ageHours = 2, msgId = 1)
        sms(ageHours = 3, msgId = 2)
        sms(ageHours = 0, msgId = 3)
        val report = cleanup.run(OtpSettings(retention = OtpRetention.ONE_HOUR, deleteOtpSms = true))
        assertEquals(2, report.otpsPurged)
        assertEquals(2, report.messagesDeleted)
        assertEquals(listOf(1001L, 1002L), deleter.deleted)
        assertEquals(setOf(3L), dao.messages.keys)
        assertEquals(listOf(101L, 102L), dao.refreshedThreads)
        assertEquals(1, transactions)
    }

    @Test
    fun companionModeNeverDeletesSms() = runTest {
        deleter.allowed = false
        sms(ageHours = 2, msgId = 1)
        val report = cleanup.run(OtpSettings(retention = OtpRetention.ONE_HOUR, deleteOtpSms = true))
        assertEquals(1, report.otpsPurged)
        assertEquals(0, report.messagesDeleted)
        assertTrue(deleter.deleted.isEmpty())
        assertNotNull(dao.messages[1])
    }

    @Test
    fun appNotificationOtpsHaveNoMessageToDelete() = runTest {
        dao.insert(otpResult(receivedAt = now - 2 * hour, source = OtpSource.AppNotification("com.bank")).toEntity(5))
        val report = cleanup.run(OtpSettings(retention = OtpRetention.ONE_HOUR, deleteOtpSms = true))
        assertEquals(1, report.otpsPurged)
        assertEquals(0, report.messagesDeleted)
        assertTrue(deleter.deleted.isEmpty())
    }

    @Test
    fun nothingToDoSkipsTransaction() = runTest {
        sms(ageHours = 0, msgId = 1)
        assertEquals(OtpCleanup.Report(0, 0), cleanup.run(OtpSettings()))
        assertEquals(0, transactions)
    }
}
