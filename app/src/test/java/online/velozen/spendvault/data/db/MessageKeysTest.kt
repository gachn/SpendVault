package online.velozen.spendvault.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageKeysTest {

    @Test
    fun dedupeKeyTruncatesToSeconds() {
        assertEquals("A|1700000000|h", MessageKeys.dedupeKey("A", 1_700_000_000_999L, "h"))
        assertEquals(MessageKeys.dedupeKey("A", 1_000L, "h"), MessageKeys.dedupeKey("A", 1_999L, "h"))
    }

    @Test
    fun candidateKeysSkipMissingDateSentAndDuplicates() {
        assertEquals(listOf("A|5|h"), MessageKeys.candidateKeys("A", 5_000, 0, "h"))
        assertEquals(listOf("A|5|h"), MessageKeys.candidateKeys("A", 5_000, 5_500, "h"))
        assertEquals(listOf("A|5|h", "A|4|h"), MessageKeys.candidateKeys("A", 5_000, 4_000, "h"))
    }

    @Test
    fun syntheticThreadIdIsNegativeStableAndCaseInsensitive() {
        val id = MessageKeys.syntheticThreadId("VM-HDFCBK")
        assertTrue(id < 0)
        assertEquals(id, MessageKeys.syntheticThreadId(" vm-hdfcbk "))
        assertTrue(id >= -(Int.MAX_VALUE.toLong() + 1))
    }
}
