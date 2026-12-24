package online.velozen.spendvault.ui.otp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.di.AppContainer

/**
 * One-time codes in the Messages tab (SPEC OTP-6). Wraps the inbox: [content] receives the section
 * of active codes and places it on top of the OTP conversations; the detail sheet, the OTP lock and
 * `FLAG_SECURE` (default on) are handled here.
 *
 * @param otpTabSelected whether the inbox currently shows its OTP tab.
 * @param openOtpId OTP whose detail sheet a notification tap asked for; reported back through
 *   [onOpenOtpConsumed] once taken over.
 */
@Composable
fun OtpInboxHost(
    container: AppContainer,
    otpTabSelected: Boolean,
    openOtpId: Long?,
    onOpenOtpConsumed: () -> Unit,
    onOpenConversation: (threadId: Long) -> Unit,
    content: @Composable (activeOtps: @Composable () -> Unit) -> Unit,
) {
    val vm: OtpVaultViewModel = viewModel(factory = OtpVaultViewModel.factory(container))
    val settings by vm.settings.collectAsStateWithLifecycle()
    val opened by vm.opened.collectAsStateWithLifecycle()
    val lock = rememberOtpLock(settings.requireBiometric)
    var copiedId by remember { mutableStateOf<Long?>(null) }

    SecureWindow(enabled = secureOtpWindow(settings.blockScreenshots, otpTabSelected, detailOpen = opened != null))

    LaunchedEffect(openOtpId) {
        if (openOtpId != null) {
            vm.open(openOtpId)
            onOpenOtpConsumed()
        }
    }
    // The sheet belongs to the OTP tab: once that is left, it neither comes back nor asks to unlock.
    DisposableEffect(otpTabSelected) {
        onDispose { if (otpTabSelected) vm.open(null) }
    }
    // A code the user asked for is waiting behind the lock: ask right away.
    LaunchedEffect(opened?.id, lock.locked) {
        if (opened != null && lock.locked) lock.unlock()
    }
    LaunchedEffect(copiedId) {
        if (copiedId != null) {
            delay(2_000)
            copiedId = null
        }
    }

    val copy = { otp: OtpEntity ->
        vm.copy(otp)
        copiedId = otp.id
    }
    content { ActiveOtpSection(vm, lock, copiedId, onCopy = copy) }

    opened?.takeIf { !lock.locked }?.let { otp ->
        OtpDetailSheet(
            otp = otp,
            sourceLabel = sourceLabel(otp, vm),
            copied = copiedId == otp.id,
            secure = settings.blockScreenshots,
            vm = vm,
            onCopy = { copy(otp) },
            onDelete = { vm.delete(otp.id); vm.open(null) },
            onOpenConversation = { threadId -> vm.open(null); onOpenConversation(threadId) },
            onDismiss = { vm.open(null) },
        )
    }
}

/** Cards of the codes that are still valid; nothing at all when there are none. */
@Composable
private fun ActiveOtpSection(vm: OtpVaultViewModel, lock: OtpLock, copiedId: Long?, onCopy: (OtpEntity) -> Unit) {
    val otps by vm.otps.collectAsStateWithLifecycle()
    val now = rememberNow(otps)
    val active = activeOtps(otps, now)
    if (active.isEmpty()) return
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (lock.locked) {
            LockedOtpCard(active.size, lock.unlock)
        } else {
            active.forEach { otp ->
                key(otp.id) {
                    ActiveOtpCard(
                        otp = otp,
                        now = now,
                        sourceLabel = sourceLabel(otp, vm),
                        copied = copiedId == otp.id,
                        onCopy = { onCopy(otp) },
                        onClick = { vm.open(otp.id) },
                    )
                }
            }
        }
    }
}

/** Stands in for the cards while the OTP lock is closed; says how many codes wait, not which. */
@Composable
private fun LockedOtpCard(count: Int, onUnlock: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(OtpColors.Surface1)
            .clickable(onClick = onUnlock)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null, tint = OtpColors.Otp, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            if (count == 1) "1 active code is locked" else "$count active codes are locked",
            color = OtpColors.Text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            modifier = Modifier.weight(1f),
        )
        Text("Unlock", color = OtpColors.Otp, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}
