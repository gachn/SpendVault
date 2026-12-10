package online.velozen.spendvault.inbox

/**
 * Parsed SMS sender address.
 *
 * Indian commercial SMS headers are registered on TRAI DLT and arrive as
 * `<operator+circle 2 chars>-<header 3..11 chars>[-<suffix>]`, e.g. `VM-HDFCBK`,
 * `AX-AMAZON-S`, `JD-JIOINF-T`. Since 2025 the trailing suffix marks the message type:
 * `-S` service, `-P` promotional, `-T` transactional, `-G` government.
 *
 * Phone numbers (`+919876543210`, `09876543210`, `9876543210`) are personal-looking senders;
 * short numeric codes (`121`, `57575`, `199`) are operator/service short codes.
 */
data class SenderId(
    val raw: String,
    val kind: Kind,
    /** Upper-case header (`HDFCBK`) for alphanumeric senders, last 10 digits for phones. */
    val header: String,
    /** DLT message-type suffix, or null when absent / not a DLT header. */
    val dltType: DltType?,
    /** True when [raw] has the `XX-HEADER` DLT shape (registered commercial sender). */
    val isDltRegistered: Boolean,
) {
    enum class Kind { PHONE, SHORT_CODE, ALPHANUMERIC, EMPTY }

    enum class DltType { SERVICE, PROMOTIONAL, TRANSACTIONAL, GOVERNMENT }

    /** Stable key for sender rules: same brand across operator prefixes and suffixes. */
    val key: String get() = header

    companion object {
        private val dltShape = Regex("^[A-Z]{2}-([A-Z0-9]{3,11})(?:-([SPTG]))?$")
        private val bareSuffix = Regex("^([A-Z0-9]{3,11})-([SPTG])$")
        private val phoneChars = Regex("[\\s\\-().]")

        fun parse(sender: String): SenderId {
            val raw = sender.trim()
            if (raw.isEmpty()) return SenderId(raw, Kind.EMPTY, "", null, false)

            val digitsOnly = raw.replace(phoneChars, "")
            if (digitsOnly.matches(Regex("^\\+?\\d+$"))) {
                val digits = digitsOnly.removePrefix("+")
                return if (digits.length >= 7) {
                    SenderId(raw, Kind.PHONE, digits.takeLast(10), null, false)
                } else {
                    SenderId(raw, Kind.SHORT_CODE, digits, null, false)
                }
            }

            val upper = raw.uppercase()
            dltShape.matchEntire(upper)?.let { m ->
                return SenderId(raw, Kind.ALPHANUMERIC, m.groupValues[1], dltOf(m.groupValues[2]), true)
            }
            bareSuffix.matchEntire(upper)?.let { m ->
                return SenderId(raw, Kind.ALPHANUMERIC, m.groupValues[1], dltOf(m.groupValues[2]), true)
            }
            val header = upper.filter { it.isLetterOrDigit() }
            return SenderId(raw, Kind.ALPHANUMERIC, header, null, false)
        }

        private fun dltOf(s: String): DltType? = when (s) {
            "S" -> DltType.SERVICE
            "P" -> DltType.PROMOTIONAL
            "T" -> DltType.TRANSACTIONAL
            "G" -> DltType.GOVERNMENT
            else -> null
        }
    }
}
