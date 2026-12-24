package online.velozen.spendvault.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {

    @Test fun `rupees use lakh grouping`() {
        assertEquals("₹0.00", Money.format(0, "INR"))
        assertEquals("₹0.05", Money.format(5, "INR"))
        assertEquals("₹999.00", Money.format(999_00, "INR"))
        assertEquals("₹1,000.00", Money.format(1_000_00, "INR"))
        assertEquals("₹99,999.50", Money.format(99_999_50, "INR"))
        assertEquals("₹1,25,033.01", Money.format(125_033_01, "INR"))
        assertEquals("₹1,23,45,678.90", Money.format(12_345_678_90, "INR"))
        assertEquals("₹-1,25,033.01", Money.format(-125_033_01, "INR"))
    }

    @Test fun `whole amounts round to the nearest unit`() {
        assertEquals("₹0", Money.whole(49, "INR"))
        assertEquals("₹1,25,033", Money.whole(125_033_01, "INR"))
        assertEquals("₹1,00,000", Money.whole(99_999_50, "INR"))
        assertEquals("₹-1,25,033", Money.whole(-125_033_01, "INR"))
    }

    @Test fun `day ordinals`() {
        assertEquals(
            listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "31st"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 23, 31).map(Dates::ordinal),
        )
    }
}
