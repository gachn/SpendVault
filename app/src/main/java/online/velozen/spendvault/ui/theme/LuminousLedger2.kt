package online.velozen.spendvault.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** "Luminous Ledger 2" tokens (docs/revamp/SPEC.md §7). Dark-first; used by the 2.0 screens. */
object LL2 {
    val Bg = Color(0xFF131313)
    val Surface1 = Color(0xFF1C1B1B)
    val Surface2 = Color(0xFF232222)
    val Outline = Color(0x14FFFFFF)
    val Text = Color(0xFFE5E2E1)
    val TextMuted = Color(0xFFA3A3A3)
    val Primary = Color(0xFF57F1DB)
    val OnPrimary = Color(0xFF00201C)
    val Credit = Color(0xFF34D399)
    val CreditBg = Color(0x1F34D399)
    val Debit = Color(0xFFFF6B6B)
    val DebitBg = Color(0x1FFF6B6B)
    val Otp = Color(0xFFD7D6FF)
    val OtpBg = Color(0x14D7D6FF)
    val Warning = Color(0xFFFFC56B)

    val RadiusChip = RoundedCornerShape(12.dp)
    val RadiusCard = RoundedCornerShape(18.dp)
    val RadiusSheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val TouchTarget = 44.dp
}
