package online.velozen.spendvault.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Shapes for the SpendVault minimalist design system.
 */
val SpendLensShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp), // sm
    small = RoundedCornerShape(8.dp),      // DEFAULT
    medium = RoundedCornerShape(12.dp),    // LL2 chips/tiles
    large = RoundedCornerShape(18.dp),     // LL2 cards
    extraLarge = RoundedCornerShape(24.dp) // xl
)
