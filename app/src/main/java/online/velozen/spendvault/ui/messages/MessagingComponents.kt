package online.velozen.spendvault.ui.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.inbox.SenderId
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.ui.theme.BankBranding
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import online.velozen.spendvault.ui.util.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Contact initials / bank brand tile / business tile (SPEC MSG-4). */
@Composable
fun SenderAvatar(title: String, address: String, size: Dp = 44.dp) {
    val brand = if (address.any { it.isLetter() }) BankBranding.forSender(address) else null
    val sender = SenderId.parse(address)
    val isBusiness = sender.kind == SenderId.Kind.ALPHANUMERIC || sender.kind == SenderId.Kind.SHORT_CODE
    val bg: Brush = when {
        brand != null -> Brush.linearGradient(listOf(brand.primary, brand.secondary))
        isBusiness -> Brush.linearGradient(listOf(LL2.Surface2, LL2.Surface2))
        else -> Brush.linearGradient(listOf(avatarColor(title), avatarColor(title).copy(alpha = 0.7f)))
    }
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        if (brand == null && isBusiness && sender.header.isEmpty()) {
            Icon(Icons.Filled.AccountBalance, contentDescription = null, tint = LL2.TextMuted, modifier = Modifier.size(size / 2))
        } else {
            Text(
                text = initials(if (isBusiness) sender.header.ifEmpty { title } else title),
                color = if (brand != null) brand.onCard else LL2.Text,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp,
            )
        }
    }
}

private val avatarPalette = listOf(
    Color(0xFF2B6E66), Color(0xFF5B4B9A), Color(0xFF8A4F2A), Color(0xFF2F5D8A), Color(0xFF7A3A5A), Color(0xFF4A6A2E),
)

private fun avatarColor(seed: String): Color = avatarPalette[(seed.hashCode() and 0x7fffffff) % avatarPalette.size]

fun initials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "?"
    if (parts.first().any { it.isDigit() } && parts.first().none { it.isLetter() }) return "#"
    return parts.take(2).joinToString("") { it.first().uppercase() }
}

/** Signed, coloured amount chip with arrow + label (SPEC TXN-2/3: colour is never the only signal). */
@Composable
fun AmountChip(amountMinor: Long, direction: String?, currency: String?, modifier: Modifier = Modifier) {
    val credit = direction == "CREDIT"
    val debit = direction == "DEBIT"
    if (!credit && !debit) return
    val fg = if (credit) LL2.Credit else LL2.Debit
    val bg = if (credit) LL2.CreditBg else LL2.DebitBg
    val amount = Money.format(amountMinor, currency ?: "INR")
    val label = if (credit) "Credited" else "Debited"
    Row(
        modifier = modifier
            .clip(LL2.RadiusChip)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics { contentDescription = "$label $amount" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            if (credit) Icons.AutoMirrored.Filled.CallReceived else Icons.AutoMirrored.Filled.CallMade,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = (if (credit) "+ " else "\u2212 ") + amount,
            color = fg,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
        )
    }
}

/** Outgoing status glyph (SPEC MSG-5). */
@Composable
fun SendStatusIcon(status: String, modifier: Modifier = Modifier) {
    val (icon, tint, label) = when (status) {
        MessageStatus.PENDING -> Triple(Icons.Filled.Schedule, LL2.TextMuted, "Sending")
        MessageStatus.SENT -> Triple(Icons.Filled.Done, LL2.TextMuted, "Sent")
        MessageStatus.DELIVERED -> Triple(Icons.Filled.DoneAll, LL2.Primary, "Delivered")
        MessageStatus.FAILED -> Triple(Icons.Filled.ErrorOutline, LL2.Debit, "Failed")
        else -> return
    }
    Icon(icon, contentDescription = label, tint = tint, modifier = modifier.size(14.dp))
}

fun statusLabel(status: String): String = when (status) {
    MessageStatus.PENDING -> "Sending…"
    MessageStatus.SENT -> "Sent"
    MessageStatus.DELIVERED -> "Delivered"
    MessageStatus.FAILED -> "Not sent · Tap to retry"
    else -> ""
}

fun categoryColor(category: String?): Color = when (category) {
    MessageCategory.TRANSACTIONS -> LL2.Credit
    MessageCategory.OTP -> LL2.Otp
    MessageCategory.OFFERS -> LL2.Warning
    MessageCategory.BILLS -> Color(0xFF8AB4F8)
    MessageCategory.SPAM -> LL2.Debit
    else -> LL2.Primary
}

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val yearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val weekdayFmt = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())

/** Inbox row time: 4:05 PM today, Mon this week, 3 Dec this year, else 3 Dec 2024. */
fun shortTime(epochMillis: Long, now: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMillis <= 0) return ""
    val dt = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val d = dt.toLocalDate()
    return when {
        d == now -> dt.format(timeFmt)
        d.isAfter(now.minusDays(7)) -> dt.format(weekdayFmt)
        d.year == now.year -> dt.format(dayFmt)
        else -> dt.format(yearFmt)
    }
}

fun bubbleTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(epochMillis).atZone(zone).format(timeFmt)

fun dayLabel(day: LocalDate, now: LocalDate = LocalDate.now()): String = when (day) {
    now -> "Today"
    now.minusDays(1) -> "Yesterday"
    else -> if (day.year == now.year) day.format(DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.getDefault()))
    else day.format(yearFmt)
}
