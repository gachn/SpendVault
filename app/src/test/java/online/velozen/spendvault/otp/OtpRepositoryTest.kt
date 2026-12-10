package online.velozen.spendvault.otp

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.data.db.OtpSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpRepositoryTest {

    private val t0 = 1_765_000_000_000L
    private var now = t0
    private val dao = FakeOtpDao()
    private val repo = OtpRepository(dao) { now }

    @Test
    fun savesNewOtp() = runTest {
        val saved = repo.save(otpResult(receivedAt = t0), messageId = 42)
        assertTrue(saved.isNew)
        val row = dao.row(saved.id)!!
        assertEquals("482913", row.code)
        assertEquals(OtpSourceKind.SMS, row.source)
        assertEquals(42L, row.messageId)
        assertEquals(t0 + 10 * 60_000L, row.expiresAt)
    }

    @Test
    fun sameCodeWithinWindowIsDeduped() = runTest {
        val first = repo.save(otpResult(receivedAt = t0), messageId = 1)
        val second = repo.save(
            otpResult(receivedAt = t0 + 60_000, source = OtpSource.AppNotification("com.bank")),
            messageId = null,
        )
        assertFalse(second.isNew)
        assertEquals(first.id, second.id)
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun unknownIssuerStillDedupes() = runTest {
        repo.save(otpResult(issuer = null, receivedAt = t0), messageId = 1)
        assertFalse(repo.save(otpResult(issuer = "HDFC Bank", receivedAt = t0 + 1_000), 2).isNew)
    }

    @Test
    fun differentIssuerIsNotDeduped() = runTest {
        repo.save(otpResult(issuer = "HDFC Bank", receivedAt = t0), messageId = 1)
        assertTrue(repo.save(otpResult(issuer = "Swiggy", receivedAt = t0 + 1_000), 2).isNew)
    }

    @Test
    fun sameCodeOutsideWindowIsNew() = runTest {
        repo.save(otpResult(receivedAt = t0), messageId = 1)
        val later = t0 + OtpRepository.DEDUPE_WINDOW_MS + 1
        assertTrue(repo.save(otpResult(receivedAt = later), 2).isNew)
    }

    @Test
    fun deletedOtpDoesNotSwallowRepeat() = runTest {
        val first = repo.save(otpResult(receivedAt = t0), messageId = 1)
        repo.delete(first.id)
        assertTrue(repo.save(otpResult(receivedAt = t0 + 1_000), 2).isNew)
    }

    @Test
    fun deleteIsSoftAndHidesFromVault() = runTest {
        val saved = repo.save(otpResult(receivedAt = t0), messageId = 1)
        now = t0 + 5_000
        repo.delete(saved.id)
        assertEquals(t0 + 5_000, dao.row(saved.id)!!.deletedAt)
        assertTrue(repo.observeVisible().first().isEmpty())
    }

    @Test
    fun markCopiedStampsTime() = runTest {
        val saved = repo.save(otpResult(receivedAt = t0), messageId = 1)
        now = t0 + 7_000
        repo.markCopied(saved.id)
        assertEquals(t0 + 7_000, repo.get(saved.id)!!.copiedAt)
    }

    @Test
    fun appNotificationEntityDropsMessageIdAndKeepsPackage() {
        val e = otpResult(source = OtpSource.AppNotification("com.google.android.gm")).toEntity(messageId = 99)
        assertEquals(OtpSourceKind.APP, e.source)
        assertEquals("com.google.android.gm", e.sourcePackage)
        assertNull(e.messageId)
    }

    @Test
    fun amountIsStoredInMinorUnits() {
        val e = otpResult(purpose = OtpPurpose.TRANSACTION, amount = 2340.5, merchant = "Swiggy").toEntity(1)
        assertEquals(234050L, e.amountMinor)
        assertEquals("INR", e.currency)
        assertEquals("Swiggy", e.merchant)
        assertEquals(OtpPurpose.TRANSACTION, e.purposeEnum)
    }

    @Test
    fun unknownPurposeNameFallsBack() {
        val e = otpResult().toEntity(1).copy(purpose = "SOMETHING_NEW")
        assertEquals(OtpPurpose.UNKNOWN, e.purposeEnum)
    }

    @Test
    fun activeUntilExpiry() {
        val e = otpResult(receivedAt = t0, validityMinutes = 1).toEntity(1)
        assertTrue(e.isActive(t0 + 59_999))
        assertFalse(e.isActive(t0 + 60_000))
    }
}
