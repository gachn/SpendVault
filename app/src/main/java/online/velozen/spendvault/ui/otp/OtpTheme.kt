package online.velozen.spendvault.ui.otp

import androidx.compose.ui.graphics.Color

/**
 * SPEC §7 tokens used by the OTP screens. Kept local so this package does not depend on the
 * messaging theme living on another branch.
 */
internal object OtpColors {
    val Bg = Color(0xFF131313)
    val Surface1 = Color(0xFF1C1B1B)
    val Surface2 = Color(0xFF232222)
    val Text = Color(0xFFE5E2E1)
    val Muted = Color(0xFFA3A3A3)
    val Faint = Color(0xFF8F8F8F)
    val Primary = Color(0xFF57F1DB)
    val OnPrimary = Color(0xFF00201C)
    val Credit = Color(0xFF34D399)
    val CreditBg = Color(0x2934D399)
    val Debit = Color(0xFFFF6B6B)
    val Otp = Color(0xFFD7D6FF)
    val OnOtp = Color(0xFF1A1A3A)
    val OtpBg = Color(0x14D7D6FF)
    val Warning = Color(0xFFFFC56B)
    val WarningBg = Color(0x14FFC56B)
    val Divider = Color(0x14FFFFFF)
}
