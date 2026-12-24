package online.velozen.spendvault.ui.offers

import online.velozen.spendvault.ui.theme.SheetBarIcons
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import online.velozen.spendvault.SpendVaultApp
import online.velozen.spendvault.ui.messages.ConversationRow
import online.velozen.spendvault.ui.messages.MessagingViewModelFactory
import online.velozen.spendvault.ui.messages.shortTime
import online.velozen.spendvault.ui.theme.JakartaSans
import online.velozen.spendvault.ui.theme.LL2
import java.time.LocalDate

/**
 * Offers tab of the inbox: one card per offer instead of conversation rows.
 *
 * @param hiddenThreadId thread being deleted (undo window), left out of the feed.
 * @param threadActions content of the long-press sheet for a card's thread.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OffersFeed(
    unreadOnly: Boolean,
    hiddenThreadId: Long?,
    onOpenMessage: (threadId: Long, messageId: Long) -> Unit,
    vm: OffersViewModel = viewModel(
        factory = MessagingViewModelFactory((LocalContext.current.applicationContext as SpendVaultApp).container),
    ),
    threadActions: @Composable (row: ConversationRow, dismiss: () -> Unit) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cards = remember(state.cards, unreadOnly, hiddenThreadId) { OfferFeed.visible(state.cards, unreadOnly, hiddenThreadId) }
    var sheetFor by remember { mutableStateOf<ConversationRow?>(null) }
    val today = LocalDate.now()

    if (state.loaded && cards.isEmpty()) {
        EmptyOffers(unreadOnly)
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            // Bottom: room for the compose button, as in the conversation list.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(cards, key = { it.messageId }) { card ->
                OfferCardItem(
                    card,
                    today,
                    onClick = { onOpenMessage(card.thread.threadId, card.messageId) },
                    onLongClick = { sheetFor = card.thread },
                )
            }
        }
    }
    sheetFor?.let { row ->
        ModalBottomSheet(onDismissRequest = { sheetFor = null }, containerColor = LL2.Surface1, shape = LL2.RadiusSheet) {
            SheetBarIcons()
            threadActions(row) { sheetFor = null }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun OfferCardItem(card: OfferCard, today: LocalDate, onClick: () -> Unit, onLongClick: () -> Unit) {
    val expiry = card.brief.expiresOn?.let { OfferFeed.expiry(it, today) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LL2.RadiusCard)
            .background(LL2.Surface1)
            .border(1.dp, LL2.Outline, LL2.RadiusCard)
            .combinedClickable(
                onClickLabel = "Open message",
                onLongClickLabel = "Conversation options",
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrandTile(card.brand)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    card.brand.name,
                    color = if (card.isUnread) LL2.Text else LL2.TextMuted,
                    fontFamily = JakartaSans,
                    fontWeight = if (card.isUnread) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(shortTime(card.timestamp, today), color = LL2.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
                if (card.isUnread) {
                    Box(
                        Modifier
                            .padding(start = 8.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(LL2.Primary)
                            .semantics { contentDescription = "Unread" },
                    )
                }
            }
            Text(
                card.brief.headline,
                color = if (expiry?.hasEnded == true) LL2.TextMuted else LL2.Text,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            card.brief.detail?.let {
                Text(
                    it,
                    color = LL2.TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (card.brief.code != null || expiry != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    card.brief.code?.let { CodeChip(it, Modifier.align(Alignment.CenterVertically)) }
                    expiry?.let { ExpiryText(it, Modifier.align(Alignment.CenterVertically)) }
                }
            }
        }
    }
}

/** Rounded tile in the brand's colour: its bundled logo when there is one, else a monogram. */
@Composable
private fun BrandTile(brand: OfferBrand) {
    val shape = RoundedCornerShape(14.dp)
    // Shades away from the text colour, so the gradient never lowers its contrast.
    val shade = if (brand.onColor == Color.White) Color.Black else Color.White
    Box(
        modifier = Modifier
            .size(TILE)
            .clip(shape)
            .background(Brush.linearGradient(listOf(brand.color, lerp(brand.color, shade, 0.18f))))
            .border(1.dp, brand.onColor.copy(alpha = 0.14f), shape)
            // The brand name stands right next to it.
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (brand.logo != null) {
            Image(painterResource(brand.logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.padding(8.dp))
        } else {
            val size = when (brand.monogram.length) {
                1 -> 22.dp
                2 -> 18.dp
                3 -> 14.dp
                else -> 12.dp
            }
            Text(
                brand.monogram,
                color = brand.onColor,
                fontFamily = JakartaSans,
                fontWeight = FontWeight.Bold,
                // The tile does not grow with the font scale, so neither does its text.
                fontSize = with(LocalDensity.current) { size.toSp() },
                maxLines = 1,
            )
        }
    }
}

/** Coupon code in a dashed outline; a tap copies it. */
@Composable
private fun CodeChip(code: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val outline = LL2.Primary
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Copy code", role = Role.Button) {
                clipboard.setText(AnnotatedString(code))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
            .drawBehind {
                drawRoundRect(
                    color = outline,
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    // The clip above cuts the outer half away.
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .heightIn(min = 32.dp)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .semantics { contentDescription = "Coupon code $code" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            code,
            color = LL2.Text,
            fontFamily = JakartaSans,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = LL2.Primary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun ExpiryText(expiry: ExpiryLabel, modifier: Modifier = Modifier) {
    val color = if (expiry.isClose) LL2.Warning else LL2.TextMuted
    Row(
        modifier = modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Filled.Schedule, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(
            expiry.text,
            color = color,
            fontFamily = JakartaSans,
            fontWeight = if (expiry.isClose) FontWeight.Bold else FontWeight.Medium,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun EmptyOffers(unreadOnly: Boolean) {
    Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.LocalOffer, null, tint = LL2.TextMuted, modifier = Modifier.size(40.dp))
            Spacer(Modifier.size(8.dp))
            Text(if (unreadOnly) "No unread offers" else "No offers yet", color = LL2.TextMuted)
        }
    }
}

private val TILE = 48.dp
