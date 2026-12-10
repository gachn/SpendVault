package online.velozen.spendvault.otp

import org.junit.Assert.assertEquals
import org.junit.Test

class OtpFormatTest {

    private val t0 = 1_765_000_000_000L

    @Test
    fun groupsCodes() {
        assertEquals("482 913", OtpFormat.group("482913"))
        assertEquals("1234 5678", OtpFormat.group("12345678"))
        assertEquals("4829", OtpFormat.group("4829"))
        assertEquals("12345", OtpFormat.group("12345"))
    }

    @Test
    fun countdownFormats() {
        assertEquals("3:58", OtpFormat.countdown(t0 + 238_000, t0))
        assertEquals("0:01", OtpFormat.countdown(t0 + 1, t0))
        assertEquals("0:00", OtpFormat.countdown(t0 - 5_000, t0))
        assertEquals("1:00:00", OtpFormat.countdown(t0 + 3_600_000, t0))
    }

    @Test
    fun remainingFractionAndValidity() {
        val e = otpResult(receivedAt = t0, validityMinutes = 10).toEntity(1)
        assertEquals(0.5f, OtpFormat.remainingFraction(e, t0 + 300_000), 0.001f)
        assertEquals(0f, OtpFormat.remainingFraction(e, t0 + 900_000), 0f)
        assertEquals("valid 10 min", OtpFormat.validity(e))
        assertEquals("valid 24 h", OtpFormat.validity(otpResult(receivedAt = t0, validityMinutes = 1440).toEntity(1)))
    }

    @Test
    fun amountAndTitle() {
        val e = otpResult(purpose = OtpPurpose.TRANSACTION, amount = 2340.0).toEntity(1)
        assertEquals("₹2,340", OtpFormat.amount(e))
        assertEquals("₹12.50", OtpFormat.amount(e.copy(amountMinor = 1250)))
        assertEquals(null, OtpFormat.amount(e.copy(amountMinor = null)))
        assertEquals("HDFC Bank", OtpFormat.title(e))
        assertEquals("VM-HDFCBK", OtpFormat.title(e.copy(issuer = null)))
    }
}
