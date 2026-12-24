package online.velozen.spendvault.messaging

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.Flow
import online.velozen.spendvault.data.db.ConversationEntity
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.MessageEntity
import online.velozen.spendvault.data.db.MessageWithTxn
import online.velozen.spendvault.data.db.OfferMessage
import online.velozen.spendvault.sms.deliver.TelephonyProviderWriter
import online.velozen.spendvault.sms.role.DefaultSmsRoleManager
import online.velozen.spendvault.sms.send.SmsSender

/** Room-backed [ConversationStore]; mirrors read / delete into the provider in Full mode. */
class RoomConversationStore(
    private val repository: MessageRepository,
    private val providerWriter: TelephonyProviderWriter,
    private val roleManager: DefaultSmsRoleManager,
    private val senderRules: SenderRuleStore,
    private val notifier: MessageNotifier,
) : ConversationStore {

    override fun observeConversations(): Flow<List<ConversationWithTxn>> = repository.observeConversations()
    override fun observeConversation(threadId: Long): Flow<ConversationEntity?> = repository.observeConversation(threadId)
    override fun observeThread(threadId: Long): Flow<List<MessageWithTxn>> = repository.observeThreadWithTxn(threadId)
    override fun observeOffers(limit: Int): Flow<List<OfferMessage>> = repository.observeOffers(limit)

    override suspend fun setPinned(threadId: Long, pinned: Boolean) = repository.setPinned(threadId, pinned)
    override suspend fun setMuted(threadId: Long, muted: Boolean) = repository.setMuted(threadId, muted)
    override suspend fun setArchived(threadId: Long, archived: Boolean) = repository.setArchived(threadId, archived)

    override suspend fun setBlocked(threadId: Long, blocked: Boolean) {
        repository.setBlocked(threadId, blocked)
        if (blocked) notifier.cancel(threadId)
    }

    override suspend fun markRead(threadId: Long) {
        repository.markThreadRead(threadId)
        notifier.cancel(threadId)
        if (roleManager.isRoleHeld()) providerWriter.markThreadRead(threadId)
    }

    override suspend fun markUnread(threadId: Long) = repository.markThreadUnread(threadId)

    override suspend fun deleteThread(threadId: Long) {
        val providerIds = repository.providerIdsOfThread(threadId)
        repository.deleteThread(threadId)
        notifier.cancel(threadId)
        if (roleManager.isRoleHeld()) providerWriter.deleteMessages(providerIds)
    }

    override suspend fun deleteMessage(message: MessageEntity) {
        repository.deleteMessage(message)
        val pid = message.providerId
        if (pid != null && roleManager.isRoleHeld()) providerWriter.deleteMessages(listOf(pid))
    }

    override suspend fun setStarred(messageId: Long, starred: Boolean) = repository.setStarred(messageId, starred)

    override suspend fun moveSender(threadId: Long, address: String, category: String) {
        senderRules.setRule(address, category)
        repository.setThreadCategory(threadId, category)
    }

    override suspend fun search(query: String): List<MessageEntity> = repository.search(query)
}

/** [SmsGateway] over [SmsSender] + [SubscriptionManager]. */
class AndroidSmsGateway(
    context: Context,
    private val sender: SmsSender,
    private val providerWriter: TelephonyProviderWriter,
    private val roleManager: DefaultSmsRoleManager,
) : SmsGateway {

    private val appContext = context.applicationContext

    override fun canSendDirectly(): Boolean = roleManager.isRoleHeld()

    @SuppressLint("MissingPermission")
    override fun subscriptions(): List<SimInfo> {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        val sm = appContext.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        return runCatching {
            sm.activeSubscriptionInfoList.orEmpty().map {
                SimInfo(
                    subId = it.subscriptionId,
                    label = (it.displayName?.toString()?.takeIf { n -> n.isNotBlank() } ?: "SIM ${it.simSlotIndex + 1}"),
                    slotIndex = it.simSlotIndex,
                )
            }.sortedBy { it.slotIndex }
        }.getOrDefault(emptyList())
    }

    override fun segmentCount(body: String): Int =
        runCatching { sender.segmentCount(body) }.getOrElse { SmsSegments.estimate(body) }

    override suspend fun send(address: String, body: String, subId: Int?): MessageEntity? =
        sender.send(address, body, subId)

    override suspend fun threadIdFor(address: String): Long? = providerWriter.threadIdFor(address)
}

class AndroidContactsGateway(private val resolver: ContactResolver) : ContactsGateway {
    override fun hasPermission(): Boolean = resolver.hasPermission()
    override suspend fun search(query: String): List<ContactInfo> = resolver.search(query)
    override suspend fun lookup(address: String): ContactInfo? = resolver.lookup(address)
}

/** GSM-7 / UCS-2 segment estimate (used when SmsManager is unavailable, and in tests). */
object SmsSegments {
    private const val GSM7 =
        "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    private const val GSM7_EXT = "^{}\\[~]|€\u000C"

    fun estimate(body: String): Int {
        if (body.isEmpty()) return 0
        val gsm = body.all { it in GSM7 || it in GSM7_EXT }
        return if (gsm) {
            val units = body.fold(0) { acc, c -> acc + if (c in GSM7_EXT) 2 else 1 }
            if (units <= 160) 1 else (units + 152) / 153
        } else {
            val units = body.length
            if (units <= 70) 1 else (units + 66) / 67
        }
    }
}
