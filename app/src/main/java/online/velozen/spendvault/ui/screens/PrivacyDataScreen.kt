package online.velozen.spendvault.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.privacy.PrivacyExample
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.viewmodel.SettingsViewModel

/**
 * Settings → "Privacy & data sharing" (SPEC §5.7): what stays on the device, what can leave it
 * and under which toggle, plus a live example produced by the real outbound masker.
 */
@Composable
fun PrivacyDataScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val privacy by vm.privacy.collectAsStateWithLifecycle()
    val example = remember { PrivacyExample.build() }

    Column(Modifier.fillMaxSize().background(LL2.Bg)) {
        // Header pinned above the list so it does not scroll away.
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = LL2.Text)
            }
            Text(
                "Privacy & data sharing",
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 22.sp,
                color = LL2.Text,
            )
        }

        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { GroupHeader("Stays on this device") }
            item {
                InfoCard(
                    "Your messages, OTPs, contacts, amounts, balances and account numbers are stored only " +
                        "in the encrypted database on this phone. Personal, OTP and promotional messages " +
                        "are never sent anywhere.",
                )
            }

            item { GroupHeader("Can leave this device") }
            item {
                InfoCard(
                    "AI parsing — ${onOff(privacy.aiParsingEnabled)}\n" +
                        "Bank and card alerts the on-device patterns can't read are masked first: numbers, " +
                        "account and reference IDs, names, UPI IDs and links are replaced by tokens. Values " +
                        "are restored only on this phone.",
                )
            }
            item {
                InfoCard(
                    "Share message patterns — ${onOff(privacy.sharePatternsEnabled)}\n" +
                        "Learned patterns are uploaded as templates (sender + masked text + field names) so " +
                        "other users' banks parse instantly. A template contains no amounts or IDs.",
                )
            }
            item {
                InfoCard(
                    "Merchant names\nA cleaned merchant name (e.g. \"swiggy\") may be looked up to show its " +
                        "brand name. Looked-up names are cached locally.",
                )
            }

            if (example != null) {
                item { GroupHeader("Example") }
                item { CodeCard("Bank SMS on your phone", example.original, LL2.Text) }
                item { CodeCard("What AI parsing receives (${example.sender})", example.maskedText, LL2.Primary) }
                item { CodeCard("What a shared pattern contains", example.patternJson, LL2.Otp) }
            }
        }
    }
}

private fun onOff(on: Boolean) = if (on) "On" else "Off"

@Composable
private fun InfoCard(text: String) {
    val lines = text.split("\n", limit = 2)
    Column(
        Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (lines.size == 2) {
            Text(lines[0], color = LL2.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(lines[1], color = LL2.TextMuted, fontSize = 13.sp)
        } else {
            Text(text, color = LL2.TextMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun CodeCard(label: String, body: String, color: Color) {
    Column(
        Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = LL2.TextMuted, fontSize = 12.sp)
        Text(body, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
    }
}
