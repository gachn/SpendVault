package online.velozen.spendvault.sms.send

import online.velozen.spendvault.data.db.MessageStatus
import online.velozen.spendvault.sms.send.SendStatusTracker.Event
import online.velozen.spendvault.sms.send.SendStatusTracker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendStatusTrackerTest {

    @Test
    fun singlePartSentThenDelivered() {
        assertEquals(MessageStatus.SENT, SendStatusTracker.next(MessageStatus.PENDING, Event(Kind.SENT, true, 0, 1)))
        assertEquals(MessageStatus.DELIVERED, SendStatusTracker.next(MessageStatus.SENT, Event(Kind.DELIVERED, true, 0, 1)))
    }

    @Test
    fun multipartWaitsForLastPart() {
        assertNull(SendStatusTracker.next(MessageStatus.PENDING, Event(Kind.SENT, true, 0, 3)))
        assertNull(SendStatusTracker.next(MessageStatus.PENDING, Event(Kind.SENT, true, 1, 3)))
        assertEquals(MessageStatus.SENT, SendStatusTracker.next(MessageStatus.PENDING, Event(Kind.SENT, true, 2, 3)))
    }

    @Test
    fun anyFailureIsStickyFailed() {
        assertEquals(MessageStatus.FAILED, SendStatusTracker.next(MessageStatus.PENDING, Event(Kind.SENT, false, 0, 3)))
        assertNull(SendStatusTracker.next(MessageStatus.FAILED, Event(Kind.SENT, true, 2, 3)))
        assertNull(SendStatusTracker.next(MessageStatus.FAILED, Event(Kind.DELIVERED, true, 0, 1)))
    }

    @Test
    fun deliveredNeverRegressesToSent() {
        assertNull(SendStatusTracker.next(MessageStatus.DELIVERED, Event(Kind.SENT, true, 0, 1)))
    }

    @Test
    fun failedDeliveryMarksFailed() {
        assertEquals(MessageStatus.FAILED, SendStatusTracker.next(MessageStatus.SENT, Event(Kind.DELIVERED, false, 0, 1)))
    }
}
