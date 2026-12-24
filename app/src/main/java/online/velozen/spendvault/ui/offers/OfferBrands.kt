package online.velozen.spendvault.ui.offers

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import online.velozen.spendvault.inbox.SenderId
import online.velozen.spendvault.ui.messages.initials
import online.velozen.spendvault.ui.theme.BankBranding

/** Who sent an offer, and how its tile looks. */
data class OfferBrand(
    /** Same for every header of the brand (`AX-MYNTRA-P`, `AD-MYNTRA`); used to spot repeats. */
    val key: String,
    val name: String,
    /** 1-4 characters drawn on the tile when there is no [logo]. */
    val monogram: String,
    val color: Color,
    /** Bundled logo, replaces the monogram. Never loaded from the network. */
    @DrawableRes val logo: Int? = null,
) {
    /** Black or white, whichever reads better on [color]. */
    val onColor: Color get() = if (contrast(color, Color.White) >= contrast(color, INK)) Color.White else INK

    companion object {
        private val INK = Color(0xFF14171C)

        /** WCAG contrast ratio, 1..21. */
        internal fun contrast(a: Color, b: Color): Float {
            val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (hi + 0.05f) / (lo + 0.05f)
        }
    }
}

/**
 * Common Indian brands by SMS header. The app ships no logo files, so each brand gets a tile in
 * its own colour. To use a real logo, add the drawable and `logo = R.drawable.…` to its line.
 */
object OfferBrands {

    private class Entry(val codes: List<String>, val brand: OfferBrand)

    private fun brand(name: String, monogram: String, color: Long, vararg codes: String, @DrawableRes logo: Int? = null) =
        Entry(codes.asList(), OfferBrand(name.lowercase(), name, monogram, Color(color), logo))

    private val catalog = listOf(
        // ── Shopping ───────────────────────────────────────────────────────────
        brand("Amazon", "A", 0xFFFF9900, "AMAZON", "AMZNIN", "AMAZIN"),
        brand("Flipkart", "F", 0xFF266FE6, "FLPKRT", "FLIPKT", "FKMAIL"),
        brand("Myntra", "M", 0xFFE02642, "MYNTRA"),
        brand("AJIO", "AJ", 0xFF2C4152, "AJIOIN", "AJIO"),
        brand("Nykaa", "N", 0xFFE3006F, "NYKAA"),
        brand("Meesho", "Me", 0xFF9F2089, "MEESHO"),
        brand("Snapdeal", "Sd", 0xFFE40046, "SNPDEL", "SNAPDL"),
        brand("Tata CLiQ", "TQ", 0xFFB5123B, "TATACQ", "TCLIQ"),
        brand("Tata Neu", "Neu", 0xFF4B1E78, "TATNEU", "TATANU"),
        brand("FirstCry", "FC", 0xFFF47B20, "FSTCRY", "FRSCRY"),
        brand("Croma", "Cr", 0xFF0DA5A0, "CROMA"),
        brand("Reliance Digital", "RD", 0xFFD3222A, "RELDIG", "RDIGTL"),
        brand("Vijay Sales", "VS", 0xFFD71920, "VJSALE", "VIJAYS"),
        brand("boAt", "bo", 0xFFE0202B, "BOATLF", "BOAT"),
        brand("Lenskart", "LK", 0xFF11235A, "LENSKT", "LNSKRT"),
        brand("Mamaearth", "ME", 0xFF2B8FA3, "MAMAER"),
        brand("Purplle", "Pu", 0xFF7B2D8E, "PURPLL", "PRPLLE"),
        brand("Pepperfry", "Pf", 0xFFF16521, "PEPFRY", "PEPPER"),
        brand("IKEA", "IKEA", 0xFF0058A3, "IKEAIN", "IKEA"),
        brand("Big Bazaar", "BB", 0xFFF37021, "BIGBZR"),
        // ── Fashion and sports ─────────────────────────────────────────────────
        brand("Decathlon", "De", 0xFF3643BA, "DECATH", "DCTHLN"),
        brand("Puma", "Pu", 0xFF1A1A1A, "PUMAIN", "PUMASP"),
        brand("adidas", "ad", 0xFF1A1A1A, "ADIDAS"),
        brand("Bata", "Ba", 0xFFD3122A, "BATAIN"),
        brand("Pantaloons", "Pa", 0xFF00958F, "PANTLN", "PANTAL"),
        brand("Lifestyle", "Ls", 0xFFE8731C, "LIFSTL", "LIFEST"),
        brand("Shoppers Stop", "SS", 0xFF1A1A1A, "SHPSTP", "SSTOPP"),
        brand("Westside", "Ws", 0xFF2B2B2B, "WESTSD"),
        brand("Tanishq", "Tq", 0xFF832729, "TANISQ", "TNSHQ"),
        brand("Titan", "Ti", 0xFF3B2A20, "TITANC", "TITANW"),
        // ── Food and groceries ─────────────────────────────────────────────────
        brand("Swiggy", "S", 0xFFFC8019, "SWIGGY"),
        brand("Zomato", "Z", 0xFFD93541, "ZOMATO"),
        brand("Blinkit", "Bl", 0xFFF8CB46, "BLNKIT", "BLINKT", "GROFRS"),
        brand("Zepto", "Ze", 0xFF5E17A0, "ZEPTO"),
        brand("BigBasket", "BB", 0xFF56801C, "BIGBKT", "BIGBSK", "BGBSKT"),
        brand("JioMart", "JM", 0xFF0C5273, "JIOMRT", "JIOMAR"),
        brand("DMart", "DM", 0xFF00813E, "DMART"),
        brand("Domino's", "D", 0xFF006491, "DOMINO", "DOMINZ"),
        brand("Pizza Hut", "PH", 0xFFC8102E, "PIZZAH", "PZAHUT"),
        brand("KFC", "KFC", 0xFFC8102E, "KFCIND", "KFCOFR"),
        brand("McDonald's", "Mc", 0xFFFFC72C, "MCDIND", "MCDLVR", "MCDONA"),
        brand("Burger King", "BK", 0xFFD62300, "BKINDI", "BRGRKG"),
        brand("Starbucks", "SB", 0xFF00704A, "STRBKS", "TSTARB"),
        // ── Travel and going out ───────────────────────────────────────────────
        brand("Ola", "Ola", 0xFFC8D62B, "OLACAB", "OLACBS"),
        brand("Uber", "U", 0xFF111111, "UBERIN", "UBER"),
        brand("Rapido", "R", 0xFFF9C935, "RAPIDO"),
        brand("redBus", "rB", 0xFFD13F44, "REDBUS"),
        brand("MakeMyTrip", "MMT", 0xFFD8232A, "MMTRIP", "MKMYTP"),
        brand("Goibibo", "go", 0xFF2172DC, "GOIBIB"),
        brand("Cleartrip", "Ct", 0xFFE8601C, "CLRTRP"),
        brand("ixigo", "ix", 0xFFC84D1C, "IXIGO"),
        brand("EaseMyTrip", "EMT", 0xFF1B75BC, "EMTRIP", "EASEMT"),
        brand("IndiGo", "6E", 0xFF10208E, "INDIGO"),
        brand("Air India", "AI", 0xFFB3122B, "AIRIND"),
        brand("IRCTC", "IR", 0xFF213D77, "IRCTC"),
        brand("OYO", "OYO", 0xFFE01E2B, "OYORMS", "OYOHTL", "OYO"),
        brand("BookMyShow", "BMS", 0xFFC4242B, "BMSHOW", "BKMYSH", "BOOKMY"),
        brand("PVR INOX", "PVR", 0xFFFFCB05, "PVRCIN", "PVRINX"),
        // ── Telecom, payments, services ────────────────────────────────────────
        brand("Jio", "Jio", 0xFF0A2885, "JIOINF", "JIONET", "JIOPAY", "JIOFBR", "JIO"),
        brand("Airtel", "Ai", 0xFFD40D12, "AIRTEL"),
        brand("Vi", "Vi", 0xFFD8172A, "VICARE", "VIINFO", "VODAFN"),
        brand("BSNL", "BSNL", 0xFF0056A4, "BSNL"),
        brand("Tata Play", "TP", 0xFF8C1D82, "TATAPL", "TATASK"),
        brand("Amazon Pay", "AP", 0xFF232F3E, "AMAZPAY", "AMZPAY"),
        brand("Paytm", "Pt", 0xFF002970, "PAYTM", "IPAYTM"),
        brand("PhonePe", "Pe", 0xFF5F259F, "PHONEP", "PHNEPE", "PHONPE"),
        brand("MobiKwik", "MK", 0xFF0A5BC4, "MOBIKW"),
        brand("CRED", "CR", 0xFF101010, "CREDCL", "CREDIN", "CREDAP"),
        brand("Urban Company", "UC", 0xFF111111, "URBNCO", "URBCLP"),
        brand("Apollo", "Ap", 0xFF007C9D, "APOLLO"),
        brand("PharmEasy", "PE", 0xFF10837D, "PHARME", "PHRMES"),
        brand("Tata 1mg", "1mg", 0xFFD23E38, "TATA1M", "ONEMGS"),
        brand("Netmeds", "Nm", 0xFF24AEB1, "NETMED"),
        brand("cult.fit", "cf", 0xFF1A1A1A, "CULTFT", "CUREFT"),
        brand("JioHotstar", "JH", 0xFF0F1B4C, "HTSTAR", "HOTSTR"),
    )

    /** Longest code first, so `JIOMRT` is JioMart and not Jio. */
    private val byCode = catalog.flatMap { e -> e.codes.map { it to e.brand } }.sortedByDescending { it.first.length }

    internal val all: List<OfferBrand> = catalog.map { it.brand }

    /** [contactName] is the saved contact, if any; it only names senders outside the catalogue. */
    fun forSender(address: String, contactName: String? = null): OfferBrand {
        val sender = SenderId.parse(address)
        val contact = contactName?.takeIf { it.isNotBlank() }
        if (sender.kind != SenderId.Kind.ALPHANUMERIC) {
            return generated(sender.key, contact ?: address.ifBlank { "Unknown" }, initials(contact ?: address))
        }
        byCode.firstOrNull { (code, _) -> sender.header == code || code.length >= MIN_PREFIX && sender.header.startsWith(code) }
            ?.let { return it.second }
        // BankBranding expects an operator prefix.
        val dlt = "XX-${sender.header}"
        val bank = BankBranding.detectedBankName(dlt)
        val bankColors = BankBranding.forSender(dlt)
        if (bank != null && bankColors != null) {
            return OfferBrand(bank.lowercase(), bank, bankMonogram(bank), bankColors.primary)
        }
        return generated(sender.key, contact ?: sender.header, contact?.let(::initials) ?: sender.header.take(2))
    }

    /** "HDFC Bank" → HDFC, "Punjab National Bank" → PNB, "Axis Bank" → Ax. */
    private fun bankMonogram(name: String): String {
        val words = name.split(' ')
        val own = words.filter { it != "Bank" && it != "India" }
        return when {
            words[0] == words[0].uppercase() -> words[0].take(4)
            words.size > 2 -> words.joinToString("") { it.take(1) }.take(4)
            own.size > 1 -> own.joinToString("") { it.take(1) }
            else -> words[0].take(2)
        }
    }

    private fun generated(key: String, name: String, monogram: String): OfferBrand =
        OfferBrand(key, name, monogram, tileColors[(key.hashCode() and 0x7fffffff) % tileColors.size])

    private const val MIN_PREFIX = 5

    private val tileColors = listOf(
        0xFF2B6E66, 0xFF5B4B9A, 0xFF8A4F2A, 0xFF2F5D8A, 0xFF7A3A5A, 0xFF4A6A2E, 0xFF3E5A73, 0xFF8A3B3B,
    ).map { Color(it) }
}
