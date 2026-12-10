package online.velozen.spendvault.ui.otp

import androidx.compose.ui.graphics.Color
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.theme.LL2Palette

/**
 * SPEC §7 tokens used by the OTP screens, mapped onto [LL2] so they follow the light/dark theme.
 */
internal object OtpColors {
    val Bg get() = LL2.Bg
    val Surface1 get() = LL2.Surface1
    val Surface2 get() = LL2.Surface2
    val Text get() = LL2.Text
    val Muted get() = LL2.TextMuted
    val Faint get() = LL2.TextMuted
    val Primary get() = LL2.Primary
    val OnPrimary get() = LL2.OnPrimary
    val Credit get() = LL2.Credit
    val CreditBg get() = LL2.CreditBg
    val Debit get() = LL2.Debit
    val Otp get() = LL2.Otp
    val OnOtp get() = if (LL2.palette === LL2Palette.Light) Color.White else Color(0xFF1A1A3A)
    val OtpBg get() = LL2.OtpBg
    val Warning get() = LL2.Warning
    val WarningBg get() = LL2.Warning.copy(alpha = 0.08f)
    val Divider get() = LL2.Outline
}
