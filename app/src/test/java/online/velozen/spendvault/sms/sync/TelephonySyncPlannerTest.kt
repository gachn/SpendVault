package online.velozen.spendvault.sms.sync

import online.velozen.spendvault.data.db.MessageDirection
import online.velozen.spendvault.data.db.MessageKeys
import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.messaging.SyncSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelephonySyncPlannerTest {

    private fun row(
        id: Long,
        type: Int = ProviderSmsType.INBOX,
        address: String = "VM-HDFCBK",
        body: String = "body $id",
        date: Long = 1_700_000_000_000L + id * 1000,
        dateSent: Long = 0,
        status: Int = -1,
        read: Boolean = false,
    ) = ProviderSms(id, threadId = 9, address = address, body = body, date = date, dateSent = dateSent,
        type = type, read = read, status = status, subId = 1)

    private val empty = SyncSnapshot(emptySet(), emptyMap())

    @Test
    fun mapsTypesToDirectionAndStatus() {
        fun map(type: Int, status: Int = -1) = TelephonySyncPlanner.toEntity(row(1, type = type, status = status))
        assertEquals(MessageDirection.IN to MessageStatus.RECEIVED, map(ProviderSmsType.INBOX)!!.let { it.direction to it.status })
        assertEquals(MessageStatus.SENT, map(ProviderSmsType.SENT)!!.status)
        assertEquals(MessageStatus.DELIVERED, map(ProviderSmsType.SENT, ProviderSmsType.STATUS_COMPLETE)!!.status)
        assertEquals(MessageStatus.FAILED, map(ProviderSmsType.SENT, ProviderSmsType.STATUS_FAILED)!!.status)
        assertEquals(MessageStatus.PENDING, map(ProviderSmsType.OUTBOX)!!.status)
        assertEquals(MessageStatus.PENDING, map(ProviderSmsType.QUEUED)!!.status)
        assertEquals(MessageStatus.FAILED, map(ProviderSmsType.FAILED)!!.status)
        assertNull(map(ProviderSmsType.DRAFT))
        assertTrue("outgoing is always read", map(ProviderSmsType.SENT)!!.isRead)
    }

    @Test
    fun skipsKnownProviderIdsAndInsertsNew() {
        val plan = TelephonySyncPlanner.plan(listOf(row(1), row(2), row(3)), SyncSnapshot(setOf(2L), emptyMap()))
        assertEquals(listOf(1L, 3L), plan.inserts.map { it.providerId })
        assertTrue(plan.attachments.isEmpty())
        assertEquals(9L, plan.inserts.first().threadId)
    }

    @Test
    fun attachesBackfilledOrphanByDateOrDateSent() {
        val byDate = row(10, body = "a")
        val byDateSent = row(11, body = "b", dateSent = 1_600_000_000_999L)
        val orphans = mapOf(
            MessageKeys.dedupeKey(byDate.address, byDate.date, MessageKeys.contentHash(byDate.address, "a")) to 100L,
            MessageKeys.dedupeKey(byDateSent.address, byDateSent.dateSent, MessageKeys.contentHash(byDateSent.address, "b")) to 101L,
        )
        val plan = TelephonySyncPlanner.plan(listOf(byDate, byDateSent, row(12)), SyncSnapshot(emptySet(), orphans))
        assertEquals(
            listOf(ProviderAttachment(100, 10, 9, 1), ProviderAttachment(101, 11, 9, 1)),
            plan.attachments,
        )
        assertEquals(listOf(12L), plan.inserts.map { it.providerId })
    }

    @Test
    fun orphanIsAttachedAtMostOnce() {
        // Two identical provider rows (same address, body, second) — only the first claims the orphan.
        val a = row(20, body = "same", date = 1_700_000_000_100L)
        val b = row(21, body = "same", date = 1_700_000_000_900L)
        val key = MessageKeys.dedupeKey(a.address, a.date, MessageKeys.contentHash(a.address, "same"))
        val plan = TelephonySyncPlanner.plan(listOf(a, b), SyncSnapshot(emptySet(), mapOf(key to 5L)))
        assertEquals(listOf(ProviderAttachment(5, 20, 9, 1)), plan.attachments)
        assertEquals(listOf(21L), plan.inserts.map { it.providerId })
    }

    @Test
    fun outgoingRowsNeverClaimOrphans() {
        val sent = row(30, type = ProviderSmsType.SENT, body = "hi")
        val key = MessageKeys.dedupeKey(sent.address, sent.date, MessageKeys.contentHash(sent.address, "hi"))
        val plan = TelephonySyncPlanner.plan(listOf(sent), SyncSnapshot(emptySet(), mapOf(key to 7L)))
        assertTrue(plan.attachments.isEmpty())
        assertEquals(1, plan.inserts.size)
    }

    @Test
    fun insertedDedupeKeysAreUniquePerProviderRow() {
        val plan = TelephonySyncPlanner.plan(
            listOf(row(40, body = "x", date = 5000), row(41, body = "x", date = 5000)),
            empty,
        )
        assertEquals(2, plan.inserts.map { it.dedupeKey }.toSet().size)
    }
}
