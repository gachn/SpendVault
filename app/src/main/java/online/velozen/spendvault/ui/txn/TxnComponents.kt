package online.velozen.spendvault.ui.txn

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Password
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.otp.OtpFormat
import online.velozen.spendvault.ui.otp.CopyPill
import online.velozen.spendvault.ui.otp.otpChipLabel
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2

/** Money out is plain ink, money in green, failed or informational amounts muted. Follows the theme. */
fun toneColor(tone: TxnTone): Color = when (tone) {
    TxnTone.DEBIT -> LL2.Text
    TxnTone.CREDIT -> LL2.Credit
    TxnTone.NEUTRAL, TxnTone.FAILED -> LL2.TextMuted
}

fun toneIcon(tone: TxnTone, outcome: TxnOutcome = TxnOutcome.NORMAL): ImageVector = when {
    tone == TxnTone.FAILED -> Icons.Filled.Block
    outcome == TxnOutcome.REFUND || outcome == TxnOutcome.REVERSAL -> Icons.AutoMirrored.Filled.Undo
    tone == TxnTone.DEBIT -> Icons.Filled.ArrowDownward
    tone == TxnTone.CREDIT -> Icons.Filled.ArrowUpward
    else -> Icons.Filled.AccountBalanceWallet
}

/** Round tinted arrow badge used by bubbles and Transaction Detail. */
@Composable
fun ToneBadge(tone: TxnTone, outcome: TxnOutcome, size: Int = 32) {
    val fg = toneColor(tone)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(fg.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(toneIcon(tone, outcome), contentDescription = null, tint = fg, modifier = Modifier.size((size * 0.55f).dp))
    }
}

/**
 * Inbox row chip (TXN-3): "₹2,340 debited" in ink / "₹85,000 credited" in green with an arrow.
 * Plain wording, no sign (design review).
 */
@Composable
fun InboxTxnChip(
    amountMinor: Long,
    direction: String?,
    currency: String?,
    snippet: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val outcome = TxnFormat.outcomeOf(snippet)
    val text = TxnFormat.shortText(amountMinor, currency, direction, outcome) ?: return
    val tone = TxnFormat.tone(direction, outcome)
    val fg = toneColor(tone)
    Row(
        modifier = modifier
            .clip(LL2.RadiusChip)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .background(if (tone == TxnTone.DEBIT) LL2.Surface2 else fg.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(toneIcon(tone, outcome), contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
        Text(
            text,
            color = fg,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            maxLines = 1,
            textDecoration = if (tone == TxnTone.FAILED) TextDecoration.LineThrough else null,
        )
    }
}

/**
 * Inbox row chip for a one-time code (OTP-6), styled like [InboxTxnChip] in the OTP colour. Shows
 * only "OTP" while codes are behind the biometric lock.
 */
@Composable
fun InboxOtpChip(code: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settingsStore = remember(context) { (context.applicationContext as SpendVaultApp).container.otpSettingsStore }
    val settings by settingsStore.settings.collectAsStateWithLifecycle()
    val text = otpChipLabel(code, settings.requireBiometric)
    Row(
        modifier = modifier
            .clip(LL2.RadiusChip)
            .background(LL2.OtpBg)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics { contentDescription = if (settings.requireBiometric) "One-time code" else "One-time code $text" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(Icons.Filled.Password, contentDescription = null, tint = LL2.Otp, modifier = Modifier.size(12.dp))
        Text(
            text,
            color = LL2.Otp,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

private val bubbleShape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)

/**
 * Shared frame of smart bubbles: card + "View original" raw-SMS expander (TXN-4). With
 * [collapseOriginal] off the SMS is always shown instead.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmartFrame(
    rawBody: String,
    accent: Color,
    onClick: (() -> Unit)?,
    onLongClick: () -> Unit,
    collapseOriginal: Boolean = true,
    content: @Composable () -> Unit,
) {
    var showOriginal by rememberSaveable(rawBody) { mutableStateOf(false) }
    Column(
        Modifier
            .clip(bubbleShape)
            .background(LL2.Surface2)
            .border(1.dp, accent.copy(alpha = 0.28f), bubbleShape)
            .combinedClickable(onClick = { onClick?.invoke() ?: run { showOriginal = !showOriginal } }, onLongClick = onLongClick)
            .animateContentSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
        if (collapseOriginal) Row(
            Modifier
                .padding(top = 8.dp)
                .clip(LL2.RadiusChip)
                .clickable { showOriginal = !showOriginal }
                .heightIn(min = 28.dp)
                .padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (showOriginal) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = LL2.TextMuted,
                modifier = Modifier.size(16.dp),
            )
            Text(if (showOriginal) "Hide original" else "View original", color = LL2.TextMuted, fontSize = 12.sp)
        }
        if (showOriginal || !collapseOriginal) {
            Text(rawBody, color = LL2.Text.copy(alpha = 0.85f), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** TXN-4 transaction bubble: big signed amount, merchant, account mask, category chip, balance. */
@Composable
fun TxnBubble(
    model: SmartBubble.Txn,
    rawBody: String,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
) {
    val fg = toneColor(model.tone)
    val failed = model.tone == TxnTone.FAILED
    SmartFrame(rawBody, fg, onClick = onOpen, onLongClick = onLongClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToneBadge(model.tone, model.outcome)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    model.amountText,
                    color = fg,
                    fontFamily = JakartaSans,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 24.sp,
                    textDecoration = if (failed) TextDecoration.LineThrough else null,
                    modifier = Modifier.semantics { contentDescription = "${model.label} ${model.amountText}" },
                )
                Text(model.label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        model.counterparty?.let {
            Text(
                it,
                color = LL2.Text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        val meta = listOfNotNull(model.accountMask, model.channel).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, color = LL2.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        if (model.categoryName != null || model.balanceText != null) {
            Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                model.categoryName?.let { CategoryChip(it, model.categoryIcon, model.categoryColor) }
                model.balanceText?.let { Text(it, color = LL2.TextMuted, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun CategoryChip(name: String, icon: String?, color: Long?, modifier: Modifier = Modifier) {
    val c = color?.let { Color(it.toInt()) } ?: LL2.Primary
    Row(
        modifier
            .clip(LL2.RadiusChip)
            .background(c.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!icon.isNullOrBlank()) Text(icon, fontSize = 12.sp, modifier = Modifier.padding(end = 4.dp))
        Text(name, color = LL2.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** TXN-6 bill card: amount due, min due, due date, status. */
@Composable
fun BillBubble(model: SmartBubble.Bill, rawBody: String, onLongClick: () -> Unit) {
    val statusColor = when (model.status) {
        BillStatus.PAID -> LL2.Credit
        BillStatus.OVERDUE -> LL2.Debit
        BillStatus.DUE -> LL2.Warning
        null -> LL2.TextMuted
    }
    SmartFrame(rawBody, statusColor, onClick = null, onLongClick = onLongClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CreditCard, contentDescription = null, tint = LL2.TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                listOfNotNull("Card bill", model.cardMask).joinToString(" · "),
                color = LL2.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f, fill = false),
            )
            model.status?.let {
                Spacer(Modifier.width(8.dp))
                Text(
                    it.label,
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(LL2.RadiusChip).background(statusColor.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Text("Amount due", color = LL2.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        Text(model.totalDueText, color = LL2.Text, fontFamily = JakartaSans, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            model.minDueText?.let { LabeledValue("Min due", it) }
            model.dueDateText?.let { LabeledValue("Due date", it) }
        }
    }
}

/** TXN-7 neutral blue-grey balance bubble. */
@Composable
fun BalanceBubble(model: SmartBubble.Balance, rawBody: String, onLongClick: () -> Unit) {
    val fg = toneColor(TxnTone.NEUTRAL)
    SmartFrame(rawBody, fg, onClick = null, onLongClick = onLongClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToneBadge(TxnTone.NEUTRAL, TxnOutcome.NORMAL, size = 28)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    listOfNotNull(if (model.isCard) "Available limit" else "Balance", model.accountMask).joinToString(" · "),
                    color = LL2.TextMuted,
                    fontSize = 12.sp,
                )
                Text(model.balanceText, color = fg, fontFamily = JakartaSans, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
            }
        }
    }
}

/** One-time code: issuer and purpose, the code with a copy button, and the SMS itself below. */
@Composable
fun OtpBubble(model: SmartBubble.Otp, rawBody: String, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as SpendVaultApp).container }
    var copied by remember(model.code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    SmartFrame(rawBody, LL2.Otp, onClick = null, onLongClick = onLongClick, collapseOriginal = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Password, contentDescription = null, tint = LL2.TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(listOfNotNull(model.issuer, model.purpose).joinToString(" · "), color = LL2.TextMuted, fontSize = 12.sp)
        }
        Row(
            Modifier
                .padding(top = 8.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(LL2.OtpBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                OtpFormat.group(model.code),
                color = LL2.Otp,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 24.sp,
                letterSpacing = 2.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(12.dp))
            CopyPill(copied) {
                container.otpClipboard.copy(model.code, container.otpSettingsStore.current().clipboardClearSeconds)
                copied = true
            }
        }
    }
}

@Composable
internal fun LabeledValue(label: String, value: String) {
    Column {
        Text(label, color = LL2.TextMuted, fontSize = 11.sp)
        Text(value, color = LL2.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Dispatches a [SmartBubble] to its composable; width-capped like a normal bubble. */
@Composable
fun SmartBubbleView(
    bubble: SmartBubble,
    rawBody: String,
    onOpenTransaction: (Long) -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        when (bubble) {
            is SmartBubble.Txn -> TxnBubble(bubble, rawBody, onOpen = { onOpenTransaction(bubble.transactionId) }, onLongClick = onLongClick)
            is SmartBubble.Bill -> BillBubble(bubble, rawBody, onLongClick)
            is SmartBubble.Balance -> BalanceBubble(bubble, rawBody, onLongClick)
            is SmartBubble.Otp -> OtpBubble(bubble, rawBody, onLongClick)
        }
    }
}
