package online.velozen.spendvault.ui.offers

import androidx.compose.ui.graphics.Color
import online.velozen.spendvault.ui.theme.BankBranding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfferBrandsTest {

    @Test fun headers_resolveToBrands() {
        val expected = mapOf(
            "AX-AMAZON-P" to "Amazon", "JD-FLPKRT-P" to "Flipkart", "BZ-AJIOIN-P" to "AJIO", "VK-SWIGGY-P" to "Swiggy",
            "AD-DOMINO-P" to "Domino's", "TM-JIOMRT-P" to "JioMart", "BZ-JIOINF" to "Jio", "BP-NYKAA-P" to "Nykaa",
            "BW-LENSKT" to "Lenskart", "VM-BOATLF" to "boAt", "TD-DECATH" to "Decathlon", "JD-AMAZPAY" to "Amazon Pay",
            "vm-myntra-p" to "Myntra", "AD-NYKAAF-P" to "Nykaa",
        )
        expected.forEach { (sender, name) -> assertEquals(sender, name, OfferBrands.forSender(sender).name) }
    }

    @Test fun sameBrand_hasOneKeyAcrossHeaders() {
        assertEquals(OfferBrands.forSender("AD-MYNTRA").key, OfferBrands.forSender("VM-MYNTRA-P").key)
        assertEquals(OfferBrands.forSender("AD-FRSHBT").key, OfferBrands.forSender("VM-FRSHBT-P").key)
    }

    @Test fun banks_comeFromBankBranding() {
        val hdfc = OfferBrands.forSender("CP-HDFCBK-P")
        assertEquals("HDFC Bank", hdfc.name)
        assertEquals("HDFC", hdfc.monogram)
        assertEquals(BankBranding.forSender("CP-HDFCBK-P")!!.primary, hdfc.color)
        assertEquals("PNB", OfferBrands.forSender("TX-PNBSMS").monogram)
        assertEquals("BoB", OfferBrands.forSender("TX-BOBSMS").monogram)
        assertEquals("Ax", OfferBrands.forSender("VK-AXISBK-S").monogram)
    }

    @Test fun unknownSenders_getAStableTile() {
        val shop = OfferBrands.forSender("AD-FRSHBT-P")
        assertEquals("FRSHBT" to "FR", shop.name to shop.monogram)
        assertEquals(shop, OfferBrands.forSender("AD-FRSHBT-P"))
        val phone = OfferBrands.forSender("+918800765432")
        assertEquals("+918800765432" to "#", phone.name to phone.monogram)
        val contact = OfferBrands.forSender("+918800765432", contactName = "Fresh Bites")
        assertEquals("Fresh Bites" to "FB", contact.name to contact.monogram)
        assertEquals("Unknown", OfferBrands.forSender("").name)
    }

    @Test fun tiles_areReadable() {
        val tiles = OfferBrands.all + listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J").map { OfferBrands.forSender("AD-${it}SHOPX") }
        tiles.forEach { b ->
            assertTrue("${b.name} ${b.monogram}", b.monogram.length in 1..4)
            assertTrue("${b.name} contrast", OfferBrand.contrast(b.color, b.onColor) >= 4.5f)
        }
        assertEquals(Color.White, OfferBrands.forSender("AD-MYNTRA").onColor)
        assertNotEquals(Color.White, OfferBrands.forSender("AD-BLNKIT").onColor)
    }
}
