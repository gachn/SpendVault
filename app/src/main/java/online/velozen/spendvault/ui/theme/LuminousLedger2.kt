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
    /** Neutral chart bars, next to [primary] ones. */
    val bar: Color,
    val bubbleSent: Color, val onBubbleSent: Color, val bubbleReceived: Color, val onBubbleReceived: Color,
) {
    companion object {
        val Dark = LL2Palette(
            bg = Color(0xFF0F1312), surface1 = Color(0xFF181E1C), surface2 = Color(0xFF232B28),
            outline = Color(0x1AFFFFFF), text = Color(0xFFECEFEA), textMuted = Color(0xFF9BA7A1),
            primary = Color(0xFF6FE3C4), onPrimary = Color(0xFF04211A),
            credit = Color(0xFF6FE3C4), creditBg = Color(0x1F6FE3C4),
            debit = Color(0xFFFF7A70), debitBg = Color(0x1FFF7A70),
            otp = Color(0xFFD7D6FF), otpBg = Color(0x14D7D6FF), warning = Color(0xFFF2B85C),
            bar = Color(0xFF7E8A84),
            bubbleSent = Color(0xFF00685A), onBubbleSent = Color(0xFFFFFFFF),
            bubbleReceived = Color(0xFF29322F), onBubbleReceived = Color(0xFFECEFEA),
        )
        val Light = LL2Palette(
            bg = Color(0xFFF1F4F2), surface1 = Color(0xFFFFFFFF), surface2 = Color(0xFFE6EBE8),
            outline = Color(0x1A0F1312), text = Color(0xFF121816), textMuted = Color(0xFF55605B),
            primary = Color(0xFF0B7A62), onPrimary = Color(0xFFFFFFFF),
            credit = Color(0xFF0B7A62), creditBg = Color(0x1F0B7A62),
            debit = Color(0xFFBF2C24), debitBg = Color(0x1ABF2C24),
            otp = Color(0xFF4F46E5), otpBg = Color(0x144F46E5), warning = Color(0xFF8A5300),
            bar = Color(0xFF8A958F),
            bubbleSent = Color(0xFF0B7A62), onBubbleSent = Color(0xFFFFFFFF),
            bubbleReceived = Color(0xFFDCE3DF), onBubbleReceived = Color(0xFF121816),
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
    val Bar get() = palette.bar
    val BubbleSent get() = palette.bubbleSent
    val OnBubbleSent get() = palette.onBubbleSent
    val BubbleReceived get() = palette.bubbleReceived
    val OnBubbleReceived get() = palette.onBubbleReceived

    val RadiusChip = RoundedCornerShape(12.dp)
    val RadiusCard = RoundedCornerShape(14.dp)
    val RadiusSheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val TouchTarget = 44.dp
}
