package online.velozen.spendvault.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One LL2 colour set; [LL2] switches between [Dark] and [Light] with the app theme. */
class LL2Palette(
    val bg: Color, val surface1: Color, val surface2: Color, val outline: Color,
    val text: Color, val textMuted: Color, val primary: Color, val onPrimary: Color,
    val credit: Color, val creditBg: Color, val debit: Color, val debitBg: Color,
    val otp: Color, val otpBg: Color, val warning: Color,
) {
    companion object {
        val Dark = LL2Palette(
            bg = Color(0xFF131313), surface1 = Color(0xFF1C1B1B), surface2 = Color(0xFF232222),
            outline = Color(0x14FFFFFF), text = Color(0xFFE5E2E1), textMuted = Color(0xFFA3A3A3),
            primary = Color(0xFF57F1DB), onPrimary = Color(0xFF00201C),
            credit = Color(0xFF34D399), creditBg = Color(0x1F34D399),
            debit = Color(0xFFFF6B6B), debitBg = Color(0x1FFF6B6B),
            otp = Color(0xFFD7D6FF), otpBg = Color(0x14D7D6FF), warning = Color(0xFFFFC56B),
        )
        val Light = LL2Palette(
            bg = Color(0xFFF6F6F4), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFEDEDEA),
            outline = Color(0x1A000000), text = Color(0xFF1B1C1C), textMuted = Color(0xFF5F6366),
            primary = Color(0xFF00796B), onPrimary = Color(0xFFFFFFFF),
            credit = Color(0xFF047857), creditBg = Color(0x1F059669),
            debit = Color(0xFFC62828), debitBg = Color(0x1FDC2626),
            otp = Color(0xFF4F46E5), otpBg = Color(0x144F46E5), warning = Color(0xFFB45309),
        )
    }
}

/**
 * "Luminous Ledger 2" tokens (docs/revamp/SPEC.md §7), used by the 2.0 screens. Colours follow
 * [palette], which [SpendVaultTheme] sets from the chosen theme; it is snapshot state, so every
 * composable reading a token recomposes when the theme changes.
 */
object LL2 {
    var palette: LL2Palette by mutableStateOf(LL2Palette.Dark)

    val Bg get() = palette.bg
    val Surface1 get() = palette.surface1
    val Surface2 get() = palette.surface2
    val Outline get() = palette.outline
    val Text get() = palette.text
    val TextMuted get() = palette.textMuted
    val Primary get() = palette.primary
    val OnPrimary get() = palette.onPrimary
    val Credit get() = palette.credit
    val CreditBg get() = palette.creditBg
    val Debit get() = palette.debit
    val DebitBg get() = palette.debitBg
    val Otp get() = palette.otp
    val OtpBg get() = palette.otpBg
    val Warning get() = palette.warning

    val RadiusChip = RoundedCornerShape(12.dp)
    val RadiusCard = RoundedCornerShape(18.dp)
    val RadiusSheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val TouchTarget = 44.dp
}
