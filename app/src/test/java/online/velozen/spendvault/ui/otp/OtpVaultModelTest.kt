package online.velozen.spendvault.ui.otp

import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class OtpVaultModelTest {

    private val zone = ZoneOffset.UTC
    // 2026-12-10T12:00:00Z
    private val now = LocalDate.of(2026, 12, 10).atTime(12, 0).toInstant(zone).toEpochMilli()
    private val min = 60_000L
    private val hour = 60 * min

    private var nextId = 1L
    private fun otp(
        receivedAt: Long,
        validityMin: Long = 10,
        source: String = OtpSourceKind.SMS,
        pkg: String? = null,
        deleted: Boolean = false,
    ) = OtpEntity(
        id = nextId++,
        code = "123456",
        issuer = "Bank",
        purpose = "LOGIN",
        amountMinor = null,
        currency = null,
        merchant = null,
        source = source,
        sourcePackage = pkg,
        sender = "VM-BANK",
        messageId = null,
        receivedAt = receivedAt,
        expiresAt = receivedAt + validityMin * min,
        copiedAt = null,
        deletedAt = if (deleted) receivedAt else null,
    )

    @Test
    fun splitsActiveAndExpiredByDay() {
        val activeSoon = otp(now - 8 * min) // expires in 2 min
        val activeLater = otp(now - 1 * min) // expires in 9 min
        val earlierToday = otp(now - 2 * hour)
        val yesterday = otp(now - 20 * hour)
        val older = otp(now - 72 * hour)
        val deleted = otp(now - 1 * min, deleted = true)

        val s = buildVaultSections(listOf(older, activeLater, yesterday, activeSoon, earlierToday, deleted), now, zone = zone)

        assertEquals(listOf(activeSoon, activeLater), s.active)
        assertEquals(listOf("Earlier today", "Yesterday"), s.expired.take(2).map { it.title })
        assertEquals(listOf(earlierToday), s.expired[0].items)
        assertEquals(listOf(yesterday), s.expired[1].items)
        assertEquals(listOf(older), s.expired[2].items)
        assertEquals(3, s.expired.size)
    }

    @Test
    fun codeExpiringNowIsExpired() {
        val o = otp(now - 10 * min)
        val s = buildVaultSections(listOf(o), now, zone = zone)
        assertTrue(s.active.isEmpty())
        assertEquals(listOf(o), s.expired.single().items)
    }

    @Test
    fun filtersBySource() {
        val sms = otp(now - min)
        val gmail = otp(now - min, source = OtpSourceKind.APP, pkg = "com.google.android.gm")
        val wa = otp(now - min, source = OtpSourceKind.APP, pkg = "com.whatsapp")
        val all = listOf(sms, gmail, wa)

        assertEquals(3, buildVaultSections(all, now, OtpFilter.All, zone).active.size)
        assertEquals(listOf(sms), buildVaultSections(all, now, OtpFilter.Sms, zone).active)
        assertEquals(listOf(wa), buildVaultSections(all, now, OtpFilter.App("com.whatsapp", "WhatsApp"), zone).active)
        assertTrue(buildVaultSections(emptyList(), now, zone = zone).isEmpty)
    }

    @Test
    fun filterChipsListAppsWithOtps() {
        val list = listOf(
            otp(now, source = OtpSourceKind.APP, pkg = "com.whatsapp"),
            otp(now, source = OtpSourceKind.APP, pkg = "com.google.android.gm"),
            otp(now, source = OtpSourceKind.APP, pkg = "com.whatsapp"),
            otp(now),
        )
        val labels = mapOf("com.whatsapp" to "WhatsApp", "com.google.android.gm" to "Gmail")
        val chips = buildFilters(list) { labels.getValue(it) }
        assertEquals(listOf("All", "SMS", "Gmail", "WhatsApp"), chips.map { it.label })
    }

    @Test
    fun dayTitles() {
        val today = LocalDate.of(2026, 12, 10)
        assertEquals("Earlier today", dayTitle(today, today))
        assertEquals("Yesterday", dayTitle(today.minusDays(1), today))
    }
}
