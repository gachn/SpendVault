package online.velozen.spendvault.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2

/**
 * The one header every bottom-nav tab draws (design artboard "One header for every tab"):
 * title on the left, round contextual actions, then the avatar that always opens Settings.
 * Tabs never carry their own settings, toggles or a brand bar.
 */
@Composable
fun TabHeader(
    title: String,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().background(LL2.Bg)
            .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 26.sp,
            letterSpacing = (-0.5).sp,
            color = LL2.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
        Box(
            Modifier.size(LL2.TouchTarget).clip(CircleShape).background(AvatarBg)
                .clickable(role = Role.Button, onClickLabel = "Open settings", onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Person, contentDescription = "Profile and settings", tint = LL2.Primary, modifier = Modifier.size(22.dp))
        }
    }
}

/** Round outlined action button for [TabHeader]. */
@Composable
fun HeaderAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        Modifier.size(LL2.TouchTarget).clip(CircleShape).background(LL2.Surface1)
            .border(BorderStroke(1.dp, LL2.Outline), CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = LL2.Text, modifier = Modifier.size(20.dp))
    }
}

/**
 * The one header every pushed (non-tab) screen draws: back arrow, title, optional one-line
 * subtitle, then trailing actions. Screens never build their own back bar — use this so every
 * secondary screen has the same height, type and colours.
 *
 * It does not pad for the status bar: screens under the main scaffold get that from the
 * scaffold's top bar; edge-to-edge screens (messaging) pass `Modifier.statusBarsPadding()`.
 */
@Composable
fun SubScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().background(LL2.Bg).heightIn(min = 64.dp)
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = LL2.Text)
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 22.sp,
                letterSpacing = (-0.3).sp,
                color = LL2.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = LL2.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

private val AvatarBg = Color(0xFF2D3B39)
