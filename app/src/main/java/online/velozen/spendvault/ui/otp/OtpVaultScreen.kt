package online.velozen.spendvault.ui.otp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.CallMade
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import online.velozen.spendvault.otp.OtpFormat
import online.velozen.spendvault.otp.OtpPurpose
import online.velozen.spendvault.otp.OtpRetention
import online.velozen.spendvault.otp.isActive
import online.velozen.spendvault.otp.purposeEnum
import online.velozen.spendvault.ui.theme.JakartaSans
import java.text.DateFormat
import java.util.Date

/** Ticks every second so countdowns stay live. */
@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return now
}

@Composable
internal fun OtpVaultScreen(
    vm: OtpVaultViewModel,
    initialOtpId: Long?,
    onInitialOtpConsumed: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConversation: ((Long) -> Unit)?,
) {
    val otps by vm.otps.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val now = rememberNow()
    var filterKey by rememberSaveable { mutableStateOf("all") }
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var copiedId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(initialOtpId) {
        if (initialOtpId != null) {
            openId = initialOtpId
            onInitialOtpConsumed()
        }
    }
    LaunchedEffect(copiedId) {
        if (copiedId != null) {
            delay(2_000)
            copiedId = null
        }
    }

    val filters = remember(otps) { buildFilters(otps, vm::appLabel) }
    val filter = filters.firstOrNull { it.key() == filterKey } ?: OtpFilter.All
    val sections = remember(otps, now / 1_000, filter) { buildVaultSections(otps, now, filter) }
    val copy: (OtpEntity) -> Unit = {
        vm.copy(it)
        copiedId = it.id
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "OTPs",
                    color = OtpColors.Text,
                    fontFamily = JakartaSans,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 28.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.clip(CircleShape).background(OtpColors.Surface1),
                ) {
                    Icon(Icons.Outlined.Shield, contentDescription = "OTP settings", tint = OtpColors.Otp)
                }
            }
        }
        item(key = "filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters, key = { it.key() }) { f ->
                    FilterChip(f.label, selected = f.key() == filter.key()) { filterKey = f.key() }
                }
            }
        }

        if (sections.isEmpty) {
            item(key = "empty") { EmptyVault(settings.detectSms) }
        }
        if (sections.active.isNotEmpty()) {
            item(key = "active-title") { SectionTitle("ACTIVE · ${sections.active.size}") }
            items(sections.active, key = { "a${it.id}" }) { otp ->
                ActiveOtpCard(
                    otp = otp,
                    now = now,
                    sourceLabel = sourceLabel(otp, vm),
                    copied = copiedId == otp.id,
                    onCopy = { copy(otp) },
                    onClick = { openId = otp.id },
                )
            }
        }
        sections.expired.forEach { group ->
            item(key = "g-${group.title}") { SectionTitle(group.title.uppercase()) }
            items(group.items, key = { "e${it.id}" }) { otp ->
                ExpiredOtpRow(otp, sourceLabel(otp, vm)) { openId = otp.id }
            }
        }
        item(key = "footer") {
            val retention = settings.retention
            Text(
                if (retention == OtpRetention.NEVER) "OTPs are kept until you delete them · Settings"
                else "OTPs auto-delete after ${retention.label.replace("h", " h").replace("d", " d")} · Settings",
                color = OtpColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(vertical = 12.dp),
            )
        }
    }

    val open = openId?.let { id -> otps.firstOrNull { it.id == id } }
    if (openId != null && open == null && otps.isNotEmpty()) {
        // Deleted or purged while open.
        LaunchedEffect(openId) { openId = null }
    }
    if (open != null) {
        OtpDetailSheet(
            otp = open,
            now = now,
            sourceLabel = sourceLabel(open, vm),
            copied = copiedId == open.id,
            vm = vm,
            onCopy = { copy(open) },
            onDelete = {
                vm.delete(open.id)
                openId = null
            },
            onOpenConversation = onOpenConversation,
            onDismiss = { openId = null },
        )
    }
}

private fun OtpFilter.key(): String = when (this) {
    OtpFilter.All -> "all"
    OtpFilter.Sms -> "sms"
    is OtpFilter.App -> "app:$packageName"
}

private fun sourceLabel(otp: OtpEntity, vm: OtpVaultViewModel): String =
    if (otp.source == OtpSourceKind.APP && otp.sourcePackage != null) vm.appLabel(otp.sourcePackage) else "SMS"

private fun subtitle(otp: OtpEntity): String {
    val purpose = OtpFormat.purposeLabel(otp.purposeEnum)
    val amount = OtpFormat.amount(otp)
    return when {
        amount != null && otp.merchant != null -> "$purpose $amount at ${otp.merchant}"
        amount != null -> "$purpose $amount"
        else -> purpose
    }
}

private fun initials(title: String): String {
    val words = title.split(' ', '-', '_').filter { it.isNotBlank() }
    return when {
        words.size >= 2 -> "${words[0][0]}${words[1][0]}"
        title.length >= 2 -> title.take(2)
        else -> title.ifEmpty { "#" }
    }.uppercase()
}

private fun time(at: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) OtpColors.OnOtp else OtpColors.Text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) OtpColors.Otp else OtpColors.Surface1)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = OtpColors.Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun InitialsTile(title: String, size: Int, active: Boolean) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) OtpColors.OtpBg else OtpColors.Surface2),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials(title),
            color = if (active) OtpColors.Otp else OtpColors.Muted,
            fontWeight = FontWeight.Bold,
            fontSize = (size / 3).sp,
        )
    }
}

@Composable
private fun OtpCode(code: String, size: TextUnit, color: Color = OtpColors.Text, struck: Boolean = false) {
    Text(
        OtpFormat.group(code),
        color = color,
        fontFamily = JakartaSans,
        fontWeight = FontWeight.ExtraBold,
        fontSize = size,
        letterSpacing = 4.sp,
        textDecoration = if (struck) TextDecoration.LineThrough else null,
        maxLines = 1,
    )
}

@Composable
private fun CountdownRing(otp: OtpEntity, now: Long) {
    val fraction = OtpFormat.remainingFraction(otp, now)
    val low = otp.expiresAt - now < 60_000
    val color = if (low) OtpColors.Warning else OtpColors.Otp
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
            drawArc(OtpColors.Surface2, 0f, 360f, useCenter = false, style = stroke)
            drawArc(color, -90f, 360f * fraction, useCenter = false, style = stroke)
        }
        Text(OtpFormat.countdown(otp.expiresAt, now), color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CopyPill(copied: Boolean, onCopy: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (copied) OtpColors.CreditBg else OtpColors.Otp)
            .clickable(onClick = onCopy)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (copied) OtpColors.Credit else OtpColors.OnOtp
        Icon(
            if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(if (copied) "Copied" else "Copy", color = tint, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable
private fun ActiveOtpCard(
    otp: OtpEntity,
    now: Long,
    sourceLabel: String,
    copied: Boolean,
    onCopy: () -> Unit,
    onClick: () -> Unit,
) {
    val title = OtpFormat.title(otp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(OtpColors.Surface1)
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            InitialsTile(title, 48, active = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = OtpColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle(otp), color = OtpColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sourceLabel, color = OtpColors.Faint, fontSize = 12.sp)
            }
            CountdownRing(otp, now)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { OtpCode(otp.code, 34.sp) }
            CopyPill(copied, onCopy)
        }
    }
}

@Composable
private fun ExpiredOtpRow(otp: OtpEntity, sourceLabel: String, onClick: () -> Unit) {
    val title = OtpFormat.title(otp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialsTile(title, 40, active = false)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = OtpColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${OtpFormat.purposeLabel(otp.purposeEnum)} · $sourceLabel",
                color = OtpColors.Muted,
                fontSize = 12.sp,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            OtpCode(otp.code, 15.sp, color = OtpColors.Faint, struck = true)
            Text("Expired · ${time(otp.expiresAt)}", color = OtpColors.Faint, fontSize = 11.sp)
        }
    }
}

@Composable
private fun EmptyVault(detectSms: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Shield, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text("No codes yet", color = OtpColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            if (detectSms) "One-time codes from your SMS show up here." else "OTP detection is off. Turn it on in Settings.",
            color = OtpColors.Muted,
            fontSize = 13.sp,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtpDetailSheet(
    otp: OtpEntity,
    now: Long,
    sourceLabel: String,
    copied: Boolean,
    vm: OtpVaultViewModel,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onOpenConversation: ((Long) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val origin by produceState<OtpOrigin?>(null, otp.messageId) {
        value = otp.messageId?.let { vm.origin(it) }
    }
    val active = otp.isActive(now)
    val title = OtpFormat.title(otp)
    val purpose = otp.purposeEnum

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = OtpColors.Surface1,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialsTile(title, 44, active = active)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = OtpColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(
                        "${OtpFormat.purposeLabel(purpose)} OTP · $sourceLabel · ${time(otp.receivedAt)}",
                        color = OtpColors.Muted,
                        fontSize = 13.sp,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close", tint = OtpColors.Muted)
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(OtpColors.OtpBg)
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OtpCode(otp.code, 52.sp, color = if (active) OtpColors.Text else OtpColors.Faint, struck = !active)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (active) "Expires in ${OtpFormat.countdown(otp.expiresAt, now)}" else "Expired · ${time(otp.expiresAt)}",
                    color = if (active && otp.expiresAt - now < 60_000) OtpColors.Warning else OtpColors.Muted,
                    fontSize = 13.sp,
                )
                if (active) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { OtpFormat.remainingFraction(otp, now) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = OtpColors.Otp,
                        trackColor = OtpColors.Surface2,
                    )
                }
            }

            val amount = OtpFormat.amount(otp)
            if (purpose == OtpPurpose.TRANSACTION && amount != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OtpColors.Surface2).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.CallMade, contentDescription = null, tint = OtpColors.Debit, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Payment · Debit", color = OtpColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        otp.merchant?.let { Text(it, color = OtpColors.Muted, fontSize = 12.sp) }
                    }
                    Text("− $amount", color = OtpColors.Debit, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OtpColors.WarningBg).padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = OtpColors.Warning, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Never share this code. ${otp.issuer ?: "Your bank"} will never call to ask for it.",
                    color = OtpColors.Warning,
                    fontSize = 13.sp,
                )
            }

            origin?.let {
                Column {
                    Text("ORIGINAL SMS", color = OtpColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(OtpColors.Otp.copy(alpha = 0.4f)))
                        Spacer(Modifier.width(10.dp))
                        Text(it.body, color = OtpColors.Muted, fontSize = 13.sp)
                    }
                }
            }

            Button(
                onClick = onCopy,
                enabled = active,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = OtpColors.Primary, contentColor = OtpColors.OnPrimary),
            ) {
                Icon(if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (copied) "Copied" else "Copy code", fontWeight = FontWeight.SemiBold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, OtpColors.Debit),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OtpColors.Debit),
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Delete")
                }
                val threadId = origin?.threadId
                if (onOpenConversation != null && threadId != null) {
                    TextButton(onClick = { onOpenConversation(threadId) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Forum, contentDescription = null, tint = OtpColors.Text, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open conversation", color = OtpColors.Text)
                    }
                }
            }
        }
    }
}
