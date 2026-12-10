package online.velozen.spendvault.ui.otp

import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import online.velozen.spendvault.otp.isActive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Source filter chips of the vault (OTP-6). */
sealed interface OtpFilter {
    val label: String

    data object All : OtpFilter { override val label = "All" }
    data object Sms : OtpFilter { override val label = "SMS" }

    /** OTPs read from one app's notifications. */
    data class App(val packageName: String, override val label: String) : OtpFilter

    fun matches(otp: OtpEntity): Boolean = when (this) {
        All -> true
        Sms -> otp.source == OtpSourceKind.SMS
        is App -> otp.source == OtpSourceKind.APP && otp.sourcePackage == packageName
    }
}

/** A titled group of expired codes ("Earlier today", "Yesterday", "Mon, 7 Dec"). */
data class ExpiredGroup(val title: String, val items: List<OtpEntity>)

data class VaultSections(val active: List<OtpEntity>, val expired: List<ExpiredGroup>) {
    val isEmpty: Boolean get() = active.isEmpty() && expired.isEmpty()
}

/**
 * Splits [otps] at [now]: active codes first (soonest to expire on top), then expired codes
 * newest first, grouped by the local day they arrived.
 */
fun buildVaultSections(
    otps: List<OtpEntity>,
    now: Long,
    filter: OtpFilter = OtpFilter.All,
    zone: ZoneId = ZoneId.systemDefault(),
): VaultSections {
    val visible = otps.filter { it.deletedAt == null && filter.matches(it) }
    val active = visible.filter { it.isActive(now) }.sortedBy { it.expiresAt }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val expired = visible.filterNot { it.isActive(now) }
        .sortedByDescending { it.receivedAt }
        .groupBy { Instant.ofEpochMilli(it.receivedAt).atZone(zone).toLocalDate() }
        .map { (day, items) -> ExpiredGroup(dayTitle(day, today), items) }
    return VaultSections(active, expired)
}

/** Chips: All, SMS, then one per app that has OTPs, labelled by [appLabel]. */
fun buildFilters(otps: List<OtpEntity>, appLabel: (String) -> String): List<OtpFilter> {
    val apps = otps.asSequence()
        .filter { it.source == OtpSourceKind.APP && it.sourcePackage != null }
        .map { it.sourcePackage!! }
        .distinct()
        .map { OtpFilter.App(it, appLabel(it)) }
        .sortedBy { it.label.lowercase(Locale.ROOT) }
        .toList()
    return listOf(OtpFilter.All, OtpFilter.Sms) + apps
}

internal fun dayTitle(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Earlier today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()))
}
