package online.velozen.spendvault.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageSearchTest {
    @Test
    fun buildsPrefixAndQuery() {
        assertEquals("hdfc* debit*", MessageSearch.toFtsQuery("  hdfc   debit "))
    }

    @Test
    fun stripsFtsOperatorsAndQuotes() {
        assertEquals("rs500* OR* swiggy*", MessageSearch.toFtsQuery("\"rs.500\" OR -swiggy*"))
    }

    @Test
    fun nothingSearchable() {
        assertNull(MessageSearch.toFtsQuery(""))
        assertNull(MessageSearch.toFtsQuery(" *** \"\" "))
    }
}
