package online.velozen.spendvault.ui.components

import online.velozen.spendvault.sms.sync.TelephonySyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncStageTest {

    @Test fun `copy phase is importing`() {
        val s = SyncStage.from(Triple(TelephonySyncWorker.PHASE_COPY, 500, 9900), rawTotal = 9000, rawUnfinished = 4000)
        assertEquals(SyncStage.Importing(500, 9900), s)
    }

    @Test fun `all rows copied moves to organizing instead of sitting at N of N`() {
        val s = SyncStage.from(Triple(TelephonySyncWorker.PHASE_ORGANIZE, 0, 0), rawTotal = 0, rawUnfinished = 0)
        assertEquals(SyncStage.Organizing(0, 0), s)
    }

    @Test fun `no import - reading counts ignored and unparsed rows as done`() {
        // 9092 raw SMS, 300 still PENDING / PENDING_AI: everything else (PARSED, UNPARSED, IGNORED) is done.
        val s = SyncStage.from(null, rawTotal = 9092, rawUnfinished = 300)
        assertEquals(SyncStage.Reading(8792, 9092), s)
    }

    @Test fun `finance scan shows as finding transactions`() {
        assertEquals(SyncStage.Reading(120, 9092), SyncStage.from(null, rawTotal = 0, rawUnfinished = 0, scan = 120 to 9092))
    }

    @Test fun `short or finished scans stay hidden`() {
        assertNull(SyncStage.from(null, rawTotal = 9092, rawUnfinished = 0, scan = 0 to 1))
        assertNull(SyncStage.from(null, rawTotal = 9092, rawUnfinished = 0, scan = 0 to 0))
        assertNull(SyncStage.from(null, rawTotal = 9092, rawUnfinished = 0, scan = 9092 to 9092))
    }

    @Test fun `nothing left hides the banner`() {
        assertNull(SyncStage.from(null, rawTotal = 9092, rawUnfinished = 0))
        assertNull(SyncStage.from(null, rawTotal = 0, rawUnfinished = 0))
    }
}
