package online.velozen.spendvault.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpDetectorTest {

    private val t0 = 1_765_000_000_000L

    private fun detect(body: String, sender: String = "VM-HDFCBK-S", source: OtpSource = OtpSource.Sms) =
        OtpDetector.detect(body, sender, t0, source)

    @Test
    fun statedValidityDrivesExpiry() {
        val r = detect("482913 is your OTP for login. Valid for 3 mins.")!!
        assertEquals(3, r.validityMinutes)
        assertEquals(t0 + 3 * 60_000L, r.expiresAt)
    }

    @Test
    fun defaultExpiryIsTenMinutes() {
        val r = detect("482913 is your OTP. Do not share it.")!!
        assertNull(r.validityMinutes)
        assertEquals(t0 + 10 * 60_000L, r.expiresAt)
    }

    @Test
    fun secondsAndHoursAreConvertedToMinutes() {
        assertEquals(2, detect("Your OTP is 482913. It expires in 90 seconds.")!!.validityMinutes)
        assertEquals(1440, detect("Your OTP is 482913, valid for 24 hours.")!!.validityMinutes)
    }

    @Test
    fun transactionOtpCarriesAmountAndMerchant() {
        val r = detect("OTP for transaction of Rs. 2,499.00 at FLIPKART using HDFC Bank Credit Card XX1234 is 482913. Valid for 5 mins.")!!
        assertEquals("482913", r.code)
        assertEquals(OtpPurpose.TRANSACTION, r.purpose)
        assertEquals(2499.0, r.amount!!, 0.001)
        assertEquals("INR", r.currency)
        assertEquals("FLIPKART", r.merchant)
        assertEquals("HDFC Bank", r.issuer)
        assertTrue(r.isTransaction)
    }

    @Test
    fun amountsMasksDatesAndPhonesAreNeverCodes() {
        assertNull(detect("Rs 4821 debited from A/c XX4821 on 12-03-2025 14:22. Call 18002586161. Never share OTP."))
        assertNull(detect("Avl Bal: 482913.50. Do not share your OTP with anyone."))
        assertNull(detect("OTP sent to mobile 98XXXXXX10. Report fraud on 1930."))
    }

    @Test
    fun devanagariDigitsAreNormalised() {
        assertEquals("482913", detect("आपका OTP ४८२९१३ है। किसी के साथ साझा न करें।", "AD-SBIOTP-S")!!.code)
    }

    @Test
    fun splitAndPrefixedCodesAreJoined() {
        assertEquals("482913", detect("Your OTP is 482 913.")!!.code)
        assertEquals("482913", detect("G-482913 is your Google verification code.", "+12025550143")!!.code)
    }

    @Test
    fun promoCodesAreIgnored() {
        assertNull(detect("Use code SAVE50 to get 50% off on your next order!", "VM-OFFERS-P"))
    }

    @Test
    fun issuerFallsBackToPackageForAppNotifications() {
        val r = detect("Your delivery OTP is 4821.", "Amazon Shopping", OtpSource.AppNotification("in.amazon.mShop.android.shopping"))
        assertNotNull(r)
        assertEquals("Amazon", r!!.issuer)
        assertEquals(OtpPurpose.DELIVERY, r.purpose)
    }

    @Test
    fun confidenceIsHighForStrongCues() {
        assertTrue(detect("482913 is your OTP for login to NetBanking.")!!.confidence > 0.8f)
    }

    @Test fun singleDigitSpacedCode() =
        assertEquals("482913", detect("Your one time password is 4 8 2 9 1 3. Do not share it.")?.code)

    @Test fun useCodeToConfirmWithoutOtpWord() =
        assertEquals("52918374", detect("Use 52918374 to confirm your account. Do not share it.", "VM-ACMEAP")?.code)

    @Test fun otpForRequestIsCode() =
        assertEquals("7731", detect("OTP for your card PIN change request is 7731. Do not share.")?.code)

    @Test fun singleUseCodeIsNotPromo() =
        assertEquals("6620", detect("Your single-use code is 6620. Only enter this code on the official app.")?.code)

    @Test fun meetingPasscodeIsNotOtp() =
        assertNull(detect("Team sync on Zoom. Meeting ID: 912 4410 337, Passcode: 551204", "VM-ZOOMUS"))
}
