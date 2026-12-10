package online.velozen.spendvault.ui.screens

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.ui.theme.InterSans
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2

/**
 * SpendVault 2.0 first-run flow (SPEC §10 P0-f, Onboarding + DefaultSmsRole artboards):
 * a three-step intro (inbox, OTPs, privacy), then the default-SMS-app setup step. Declining the
 * role falls back to Companion mode (SPEC §3): read-only SMS access, sending goes through the
 * system SMS app. Either way the flow marks onboarding and the 2.0 intro complete.
 */
@Composable
fun OnboardingV2Flow(container: AppContainer, onOpenPrivacy: () -> Unit) {
    var stage by rememberSaveable { mutableStateOf(0) } // 0 = intro, 1 = setup
    val finish = {
        container.settingsStore.setOnboardingCompleted(true)
        container.settingsStore.setV2IntroSeen(true)
    }
    if (stage == 0) {
        OnboardingIntro(onOpenPrivacy = onOpenPrivacy, onDone = { stage = 1 })
    } else {
        BackHandler { stage = 0 }
        DefaultSmsRoleScreen(
            container = container,
            stepLabel = "Step 2 of 2 · Setup",
            onBack = { stage = 0 },
            onFinished = finish,
        )
    }
}

/**
 * 1.x → 2.0 upgrade: a short "what's new" plus the default-app prompt instead of the full
 * onboarding. 1.x users already granted READ_SMS, so declining leaves them in Companion mode.
 */
@Composable
fun WhatsNewScreen(container: AppContainer, onOpenPrivacy: () -> Unit) {
    val actions = rememberSmsSetupActions(container) { container.settingsStore.setV2IntroSeen(true) }
    OnboardingSurface {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Text("NEW IN 2.0", color = LL2.Primary, fontFamily = InterSans, fontSize = 12.sp, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(8.dp))
            Heading("SpendVault is now your SMS app")
            Spacer(Modifier.height(10.dp))
            Body("Everything you had is still here. Your texts now live next to your money.")
            Spacer(Modifier.height(20.dp))
            BenefitCard(
                listOf(
                    Benefit(Icons.Outlined.Inbox, "One inbox, sorted", "Chats, bank alerts and OTPs in their own tabs"),
                    Benefit(Icons.Outlined.Sms, "Money in colour", "Spent in red, received in green, right in the chat"),
                    Benefit(Icons.Outlined.ContentCopy, "OTP vault", "Codes pulled out with a countdown, copied in one tap"),
                ),
            )
            Spacer(Modifier.height(16.dp))
            PrivacyFooter(onOpenPrivacy)
        }
        SetupButtons(
            primary = "Set as default SMS app",
            onPrimary = actions.makeDefault,
            secondary = "Not now — keep read-only mode",
            onSecondary = actions.useCompanion,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Intro carousel
// ---------------------------------------------------------------------------------------------

private const val PRIVACY_COPY =
    "Your messages are stored encrypted on this phone. We share only message patterns, never your " +
        "texts. Unknown bank SMS may be read by AI, with names and numbers masked."

@Composable
private fun OnboardingIntro(onOpenPrivacy: () -> Unit, onDone: () -> Unit) {
    val pager = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    BackHandler(enabled = pager.currentPage > 0) {
        scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
    }
    OnboardingSurface {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(LL2.Primary),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Lock, null, tint = LL2.OnPrimary, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Text("SpendVault", color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text(
                "Skip",
                color = LL2.TextMuted,
                fontFamily = InterSans,
                fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onDone)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(16.dp))
                when (page) {
                    0 -> InboxPreview()
                    1 -> OtpPreview()
                    else -> PrivacyPreview()
                }
                Spacer(Modifier.height(28.dp))
                when (page) {
                    0 -> {
                        Heading("Your SMS, finally sorted")
                        Spacer(Modifier.height(10.dp))
                        Body("Chats, bank alerts and OTPs land in their own tabs. Money shows in red and green, codes are ready to copy.")
                    }
                    1 -> {
                        Heading("OTPs, one tap away")
                        Spacer(Modifier.height(10.dp))
                        Body("Codes are pulled out of your messages and shown with a countdown. Copy them in one tap, then they clean up after themselves.")
                    }
                    else -> {
                        Heading("Private by design")
                        Spacer(Modifier.height(10.dp))
                        Body(PRIVACY_COPY)
                        Spacer(Modifier.height(12.dp))
                        PrivacyLink(onOpenPrivacy)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            repeat(3) { i ->
                val active = i == pager.currentPage
                Box(
                    Modifier.padding(horizontal = 3.dp).height(6.dp).width(if (active) 20.dp else 6.dp)
                        .clip(CircleShape).background(if (active) LL2.Primary else LL2.Surface2),
                )
            }
        }
        val last = pager.currentPage == 2
        SetupButtons(
            primary = if (last) "Get started" else "Next",
            onPrimary = {
                if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
            },
        )
    }
}

@Composable
private fun InboxPreview() {
    PreviewCard {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Personal", "Money", "OTPs").forEachIndexed { i, label ->
                Text(
                    label,
                    color = if (i == 0) LL2.OnPrimary else LL2.TextMuted,
                    fontFamily = InterSans,
                    fontSize = 12.sp,
                    modifier = Modifier.clip(LL2.RadiusChip)
                        .background(if (i == 0) LL2.Primary else LL2.Surface2)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        PreviewRow("Priya Sharma", "See you at 7?", null, LL2.TextMuted)
        PreviewRow("HDFC Bank", "Spent at Swiggy", "− ₹2,340", LL2.Debit)
        PreviewRow("ICICI Bank", "Salary credited", "+ ₹85,000", LL2.Credit)
        PreviewRow("Axis Bank", "Your OTP", "482 913", LL2.Otp)
    }
}

@Composable
private fun PreviewRow(name: String, snippet: String, chip: String?, chipColor: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(LL2.Surface2),
            contentAlignment = Alignment.Center,
        ) { Text(name.take(1), color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = LL2.Text, fontFamily = InterSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(snippet, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp)
        }
        if (chip != null) {
            Text(
                chip,
                color = chipColor,
                fontFamily = InterSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                modifier = Modifier.clip(LL2.RadiusChip).background(chipColor.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun OtpPreview() {
    PreviewCard {
        Text("OTP · HDFC Bank · expires in 4:12", color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "482 913",
                color = LL2.Otp,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.Bold,
                fontSize = 36.sp,
                letterSpacing = 2.sp,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(LL2.OtpBg),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code", tint = LL2.Otp) }
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(LL2.Surface2)) {
            Box(Modifier.fillMaxWidth(0.7f).height(4.dp).clip(CircleShape).background(LL2.Otp))
        }
    }
}

@Composable
private fun PrivacyPreview() {
    PreviewCard {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(LL2.Primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Shield, null, tint = LL2.Primary, modifier = Modifier.size(30.dp)) }
        Spacer(Modifier.height(14.dp))
        listOf(
            "Encrypted database, on this phone only",
            "Only message patterns are shared",
            "Names and numbers masked before any AI",
        ).forEach {
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(LL2.Primary))
                Spacer(Modifier.width(10.dp))
                Text(it, color = LL2.Text, fontFamily = InterSans, fontSize = 13.sp)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Default SMS role setup
// ---------------------------------------------------------------------------------------------

/** The two setup actions, shared by first-run setup and the 1.x what's-new prompt. */
private class SmsSetupActions(val makeDefault: () -> Unit, val useCompanion: () -> Unit)

/**
 * "Set as default" launches the system role dialog. When granted, SMS permissions come with the
 * role; contacts and notifications are asked next. When declined (or the role is unavailable on
 * this device), falls back to Companion mode by asking only for read-only SMS access.
 * [onFinished] runs once the permission dialogs are answered, whatever the answers were.
 */
@Composable
private fun rememberSmsSetupActions(container: AppContainer, onFinished: () -> Unit): SmsSetupActions {
    val roleManager = container.smsRoleManager
    val done = {
        roleManager.refresh()
        container.startMessagingSync()
        onFinished()
    }
    val extrasLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { done() }
    val companionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { done() }
    val extras = buildList {
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val companion = (listOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS) + extras).toTypedArray()
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        roleManager.refresh()
        if (result.resultCode == Activity.RESULT_OK || roleManager.isRoleHeld()) {
            extrasLauncher.launch(extras)
        } else {
            companionLauncher.launch(companion)
        }
    }
    return remember(container) {
        SmsSetupActions(
            makeDefault = {
                val intent = roleManager.createRequestRoleIntent()
                when {
                    intent != null -> roleLauncher.launch(intent)
                    roleManager.isRoleHeld() -> extrasLauncher.launch(extras)
                    else -> companionLauncher.launch(companion)
                }
            },
            useCompanion = { companionLauncher.launch(companion) },
        )
    }
}

@Composable
private fun DefaultSmsRoleScreen(
    container: AppContainer,
    stepLabel: String,
    onBack: () -> Unit,
    onFinished: () -> Unit,
) {
    val actions = rememberSmsSetupActions(container, onFinished)
    OnboardingSurface {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(LL2.TouchTarget).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = LL2.Text) }
            Spacer(Modifier.width(4.dp))
            Text(stepLabel, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 13.sp)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Heading("Set SpendVault as your SMS app")
            Spacer(Modifier.height(10.dp))
            Body("Android only lets one app send and manage texts. Making SpendVault the default unlocks the full experience.")
            Spacer(Modifier.height(20.dp))
            BenefitCard(
                listOf(
                    Benefit(Icons.AutoMirrored.Outlined.Chat, "Send and reply", "Chat from SpendVault, with dual-SIM choice"),
                    Benefit(Icons.Outlined.Inbox, "Organize your inbox", "Pin, archive, mute and mark read in one place"),
                    Benefit(Icons.Outlined.Block, "Block spam", "Silence unwanted senders before they reach you"),
                ),
            )
            Spacer(Modifier.height(20.dp))
            Text("PERMISSIONS", color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(8.dp))
            PermissionRow("SMS", "Read, receive and send messages", "Required", LL2.Debit)
            PermissionRow("Contacts", "Show names instead of numbers", "For names", LL2.Credit)
            PermissionRow("Notifications", "Alerts for new messages and OTPs", "For OTP alerts", LL2.Credit)
            PermissionRow("Notification access", "Read OTPs from other apps", "Optional", LL2.TextMuted)
            Spacer(Modifier.height(16.dp))
        }
        SetupButtons(
            primary = "Set as default SMS app",
            onPrimary = actions.makeDefault,
            secondary = "Not now — use read-only mode",
            onSecondary = actions.useCompanion,
            note = "Companion mode reads and organizes your SMS and tracks spending. Sending opens your current SMS app.",
        )
    }
}

@Composable
private fun PermissionRow(title: String, subtitle: String, chip: String, chipColor: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = LL2.Text, fontFamily = InterSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp)
        }
        Text(
            chip,
            color = chipColor,
            fontFamily = InterSans,
            fontSize = 11.sp,
            modifier = Modifier.clip(LL2.RadiusChip).background(chipColor.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------------------------

private data class Benefit(val icon: ImageVector, val title: String, val subtitle: String)

@Composable
private fun BenefitCard(items: List<Benefit>) {
    Column(
        Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1)
            .border(1.dp, LL2.Outline, LL2.RadiusCard).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items.forEach { b ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(LL2.Primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(b.icon, null, tint = LL2.Primary, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(b.title, color = LL2.Text, fontFamily = InterSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(b.subtitle, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PrivacyFooter(onOpenPrivacy: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Shield, null, tint = LL2.Primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(PRIVACY_COPY, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(6.dp))
            PrivacyLink(onOpenPrivacy)
        }
    }
}

@Composable
private fun PrivacyLink(onOpenPrivacy: () -> Unit) {
    Text(
        "Privacy & data sharing",
        color = LL2.Primary,
        fontFamily = InterSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onOpenPrivacy)
            .padding(vertical = 6.dp),
    )
}

@Composable
private fun OnboardingSurface(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(LL2.Bg).statusBarsPadding().navigationBarsPadding(),
        content = content,
    )
}

@Composable
private fun PreviewCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(LL2.RadiusCard).background(LL2.Surface1)
            .border(1.dp, LL2.Outline, LL2.RadiusCard).padding(16.dp),
        content = content,
    )
}

@Composable
private fun Heading(text: String) =
    Text(text, color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp)

@Composable
private fun Body(text: String) =
    Text(text, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 15.sp, lineHeight = 22.sp)

@Composable
private fun SetupButtons(
    primary: String,
    onPrimary: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
    note: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Box(
            Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(18.dp)).background(LL2.Primary)
                .clickable(role = Role.Button, onClick = onPrimary),
            contentAlignment = Alignment.Center,
        ) { Text(primary, color = LL2.OnPrimary, fontFamily = JakartaSans, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        if (secondary != null) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp))
                    .border(1.dp, LL2.Outline, RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button, onClick = onSecondary),
                contentAlignment = Alignment.Center,
            ) { Text(secondary, color = LL2.Text, fontFamily = InterSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        }
        if (note != null) {
            Spacer(Modifier.height(10.dp))
            Text(note, color = LL2.TextMuted, fontFamily = InterSans, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
