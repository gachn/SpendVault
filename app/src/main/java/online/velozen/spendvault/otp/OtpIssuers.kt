package online.velozen.spendvault.otp

/**
 * Brand catalogue used to name the issuer of an OTP: DLT sender headers ("VM-HDFCBK-S"),
 * brand names in the body, and package names of apps whose notifications carry their own OTPs.
 */
internal object OtpIssuers {

    private class Brand(val name: String, val headers: List<String>, val aliases: List<String>)

    private fun b(name: String, headers: List<String>, vararg aliases: String) =
        Brand(name, headers, aliases.toList().ifEmpty { listOf(name) })

    private val BRANDS: List<Brand> = listOf(
        // Banks
        b("HDFC Bank", listOf("HDFCBK", "HDFCBN", "HDFCCC", "HDFCPL"), "HDFC Bank", "HDFC"),
        b("ICICI Bank", listOf("ICICIB", "ICICIT", "ICICIO", "ICICBK"), "ICICI Bank", "ICICI"),
        b("SBI Card", listOf("SBICRD", "SBICAR"), "SBI Card", "SBICard"),
        b("SBI", listOf("SBIINB", "SBIOTP", "SBIPSG", "CBSSBI", "ATMSBI", "SBIUPI", "SBIBNK", "SBMSMS", "YONOSB"),
            "State Bank of India", "SBI", "YONO SBI", "YONO"),
        b("Axis Bank", listOf("AXISBK", "AXISBN", "AXISCC"), "Axis Bank", "Axis"),
        b("Kotak Mahindra Bank", listOf("KOTAKB", "KMBANK", "KOTAKM"), "Kotak Mahindra Bank", "Kotak Bank", "Kotak"),
        b("Punjab National Bank", listOf("PNBSMS", "PUNBNK", "PNBOTP"), "Punjab National Bank", "PNB"),
        b("Bank of Baroda", listOf("BOBTXN", "BOBSMS", "BARODA", "BOBOTP"), "Bank of Baroda", "BoB", "bob World"),
        b("Canara Bank", listOf("CANBNK", "CNRBNK"), "Canara Bank"),
        b("Union Bank of India", listOf("UNIONB", "UBOIIN"), "Union Bank of India", "Union Bank"),
        b("IDFC FIRST Bank", listOf("IDFCFB", "IDFCBK"), "IDFC FIRST Bank", "IDFC First", "IDFC"),
        b("IndusInd Bank", listOf("INDUSB", "IBLBNK"), "IndusInd Bank", "IndusInd"),
        b("Yes Bank", listOf("YESBNK", "YESBK"), "Yes Bank"),
        b("Federal Bank", listOf("FEDBNK", "FEDFIB"), "Federal Bank"),
        b("AU Small Finance Bank", listOf("AUBANK", "AUSFBL"), "AU Small Finance Bank", "AU Bank"),
        b("RBL Bank", listOf("RBLBNK", "RBLCRD"), "RBL Bank"),
        b("Bank of India", listOf("BOIIND", "BOISMS"), "Bank of India"),
        b("Indian Bank", listOf("INDBNK", "INDBKO"), "Indian Bank"),
        b("Indian Overseas Bank", listOf("IOBCHN", "IOBBNK"), "Indian Overseas Bank", "IOB"),
        b("Standard Chartered", listOf("SCBANK", "STANCB"), "Standard Chartered", "StanChart"),
        b("HSBC", listOf("HSBCIN", "HSBCBK"), "HSBC"),
        b("Citibank", listOf("CITIBK", "CITIBA"), "Citibank", "Citi"),
        b("American Express", listOf("AMEXIN", "AMEXCC"), "American Express", "AmEx"),
        b("OneCard", listOf("ONECRD", "ONECAR"), "OneCard"),
        b("Jupiter", listOf("JUPITR", "JUPTER"), "Jupiter"),
        b("Fi", listOf("FIMONY", "FIBANK"), "Fi Money"),
        b("Airtel Payments Bank", listOf("AIRBNK", "AIRPAY"), "Airtel Payments Bank", "Airtel Bank"),
        b("India Post Payments Bank", listOf("IPBMSG", "IPPBNK"), "India Post Payments Bank", "IPPB"),
        // UPI apps & wallets
        b("PhonePe", listOf("PHONPE", "PHNPE"), "PhonePe"),
        b("Google Pay", listOf("GPAYIN", "GOOGPY"), "Google Pay", "GPay"),
        b("Paytm", listOf("PAYTMB", "PYTMBK", "IPAYTM", "PAYTM", "PYTMPB"), "Paytm Payments Bank", "Paytm"),
        b("BHIM", listOf("BHIMUP", "NPCIBH"), "BHIM UPI", "BHIM"),
        b("Amazon Pay", listOf("AMZPAY", "AMAZPY"), "Amazon Pay"),
        b("MobiKwik", listOf("MOBIKW", "MBKWIK"), "MobiKwik"),
        b("Freecharge", listOf("FRCHRG", "FCHRGE"), "Freecharge"),
        b("CRED", listOf("CREDIN", "CREDCL"), "CRED"),
        b("Slice", listOf("SLICEI", "SLCEIT"), "slice"),
        b("Navi", listOf("NAVIAP", "NAVIFN"), "Navi"),
        // E-commerce, food, travel, investing
        b("Amazon", listOf("AMAZON", "AMZNIN", "AMZNSM"), "Amazon.in", "Amazon"),
        b("Flipkart", listOf("FLPKRT", "FKRTIN", "FLIPKT"), "Flipkart"),
        b("Myntra", listOf("MYNTRA", "MYNTRI"), "Myntra"),
        b("Meesho", listOf("MEESHO", "MESHOO"), "Meesho"),
        b("AJIO", listOf("AJIOIN", "AJIOCM"), "AJIO"),
        b("Nykaa", listOf("NYKAAC", "NYKAA"), "Nykaa"),
        b("Swiggy", listOf("SWIGGY", "SWIGGI"), "Swiggy"),
        b("Zomato", listOf("ZOMATO", "ZOMATI"), "Zomato"),
        b("Zepto", listOf("ZEPTON", "ZEPTOO"), "Zepto"),
        b("Blinkit", listOf("BLNKIT", "BLINKT"), "Blinkit"),
        b("BigBasket", listOf("BIGBKT", "BGBSKT"), "BigBasket", "bigbasket"),
        b("JioMart", listOf("JIOMRT", "JMRTIN"), "JioMart"),
        b("Tata Neu", listOf("TATNEU", "TATANU"), "Tata Neu"),
        b("Croma", listOf("CROMAR", "CROMA"), "Croma"),
        b("Uber", listOf("UBERIN", "UBER"), "Uber"),
        b("Ola", listOf("OLACAB", "OLAAPP"), "Ola"),
        b("Rapido", listOf("RAPIDO", "RAPIDB"), "Rapido"),
        b("IRCTC", listOf("IRCTCI", "IRCTCS"), "IRCTC"),
        b("MakeMyTrip", listOf("MMTRIP", "MAKEMT"), "MakeMyTrip"),
        b("Zerodha", listOf("ZERODH", "ZRODHA"), "Zerodha", "Kite"),
        b("Groww", listOf("GROWWS", "GROWWI"), "Groww"),
        b("Upstox", listOf("UPSTOX", "UPSTXA"), "Upstox"),
        b("Dream11", listOf("DREAMX", "DRMELE"), "Dream11"),
        b("Jio", listOf("JIOINF", "JIOPAY", "JIOSVC"), "Jio"),
        b("Airtel", listOf("AIRTEL", "AIRTLX"), "Airtel"),
        b("Vi", listOf("VICARE", "VIINFO"), "Vodafone Idea"),
        b("LIC", listOf("LICIND", "LICHFL"), "LIC"),
        b("Policybazaar", listOf("PLCYBZ", "POLBAZ"), "Policybazaar"),
        // Government
        b("UIDAI (Aadhaar)", listOf("UIDAI", "AADHAR", "UIDAIG"), "UIDAI", "Aadhaar", "Aadhar", "mAadhaar", "आधार"),
        b("DigiLocker", listOf("DGLOCK", "DIGILK", "DGLKER"), "DigiLocker"),
        b("Income Tax Department", listOf("ITDEFL", "ITDCPC", "INCMTX"), "Income Tax", "e-Filing"),
        b("EPFO", listOf("EPFOHO", "EPFIND"), "EPFO", "UAN"),
        b("UMANG", listOf("UMANGG", "UMANGA"), "UMANG"),
        b("CoWIN", listOf("COWIN", "NHCWIN"), "CoWIN"),
        b("Passport Seva", listOf("PSPSEV", "MEAPSP"), "Passport Seva"),
        b("GSTN", listOf("GSTIND", "GSTNIN"), "GSTN"),
        b("Parivahan", listOf("VAHAAN", "PARIVA", "NICSMS"), "Parivahan", "Sarathi", "VAHAN"),
        b("NSDL", listOf("NSDLCR", "NSDLEG"), "NSDL", "NPS"),
        b("ABHA", listOf("ABHAID", "NHAABH"), "ABHA", "Ayushman Bharat"),
        // International
        b("Google", listOf("GOOGLE", "GOOGL"), "Google"),
        b("Microsoft", listOf("MSFTIN", "MICROS"), "Microsoft", "Outlook", "Xbox"),
        b("Apple", listOf("APPLE", "APPLID"), "Apple ID", "Apple"),
        b("Facebook", listOf("FACEBK", "FBOOK"), "Facebook", "FB"),
        b("Instagram", listOf("INSTGM", "INSTAG"), "Instagram"),
        b("WhatsApp", listOf("WHTSAP", "WAPPIN"), "WhatsApp"),
        b("Telegram", listOf("TELEGM", "TGRAM"), "Telegram"),
        b("X (Twitter)", listOf("TWITTR", "XCORP"), "Twitter"),
        b("LinkedIn", listOf("LNKDIN", "LINKDN"), "LinkedIn"),
        b("Netflix", listOf("NETFLX", "NFLXIN"), "Netflix"),
        b("PayPal", listOf("PAYPAL", "PYPLIN"), "PayPal"),
        b("Airbnb", listOf("AIRBNB"), "Airbnb"),
        b("Discord", listOf("DSCORD"), "Discord"),
        b("Steam", listOf("STEAMG"), "Steam"),
        b("Snapchat", listOf("SNAPCH"), "Snapchat"),
        b("Signal", listOf("SIGNAL"), "Signal"),
        b("Zoom", listOf("ZOOMVC"), "Zoom"),
        b("Dropbox", listOf("DRPBOX"), "Dropbox"),
        b("GitHub", listOf("GITHUB"), "GitHub"),
        b("Slack", listOf("SLACKT"), "Slack"),
        b("Stripe", listOf("STRIPE"), "Stripe"),
        b("Wise", listOf("WISEPY"), "Wise"),
        b("Revolut", listOf("REVLUT"), "Revolut"),
        b("Binance", listOf("BINANC"), "Binance"),
        b("Coinbase", listOf("COINBS"), "Coinbase"),
        b("Tinder", listOf("TINDER"), "Tinder"),
        b("Truecaller", listOf("TRUECL"), "Truecaller"),
    )

    /** Notifications from these apps carry the app's own OTPs. Mail and chat apps are left out. */
    private val PACKAGES: Map<String, String> = mapOf(
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.hdfcbank.payzapp" to "HDFC Bank",
        "com.csam.icici.bank.imobile" to "ICICI Bank",
        "com.sbi.lotusintouch" to "SBI",
        "com.sbi.SBIFreedomPlus" to "SBI",
        "com.axis.mobile" to "Axis Bank",
        "com.msf.kbank.mobile" to "Kotak Mahindra Bank",
        "com.phonepe.app" to "PhonePe",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.dreamplug.androidapp" to "CRED",
        "in.amazon.mShop.android.shopping" to "Amazon",
        "com.flipkart.android" to "Flipkart",
        "in.swiggy.android" to "Swiggy",
        "com.application.zomato" to "Zomato",
        "in.gov.uidai.mAadhaarPlus" to "UIDAI (Aadhaar)",
        "com.digilocker.android" to "DigiLocker",
        "in.gov.umang.negd.g2c" to "UMANG",
        "com.zerodha.kite3" to "Zerodha",
        "com.nextbillion.groww" to "Groww",
    )

    private val headerIndex: Map<String, String> = buildMap {
        for (brand in BRANDS) for (h in brand.headers) put(h.uppercase(), brand.name)
    }

    /** Longest aliases first so "HDFC Bank" wins over "HDFC" and "Amazon Pay" over "Amazon". */
    private val aliasPatterns: List<Pair<Regex, String>> = BRANDS
        .flatMap { brand -> brand.aliases.map { it to brand.name } }
        .sortedByDescending { it.first.length }
        .map { (alias, name) ->
            // As written or in capitals ("Swiggy", "SWIGGY"); not lower case, so that brands that
            // are also words ("signal", "slack", "wise") do not match ordinary text.
            val forms = setOf(alias, alias.uppercase()).joinToString("|") { Regex.escape(it) }
            Regex("(?<![A-Za-z0-9])(?:$forms)(?![A-Za-z0-9])") to name
        }

    private val HEADER = Regex("^(?:[A-Z]{2}-)?([A-Z0-9]{4,9})(?:-[A-Z])?$")

    /** Sender ID of an Indian DLT header, e.g. "VM-HDFCBK-S" → "HDFCBK"; null for phone numbers. */
    fun headerCode(sender: String): String? {
        val s = sender.trim().uppercase()
        if (s.isEmpty() || s.count { it.isDigit() } >= 6) return null
        return HEADER.matchEntire(s)?.groupValues?.get(1)?.takeIf { it.any(Char::isLetter) }
    }

    fun fromHeader(sender: String): String? {
        val code = headerCode(sender) ?: return null
        headerIndex[code]?.let { return it }
        // Some banks append a digit or letter variant ("HDFCBK1"); try the 6-char stem.
        if (code.length > 6) headerIndex[code.take(6)]?.let { return it }
        return null
    }

    fun fromPackage(packageName: String): String? = PACKAGES[packageName]

    /** Brand mentions in [text], each with its start offset. */
    fun mentions(text: String): List<Pair<Int, String>> {
        val taken = BooleanArray(text.length)
        val out = mutableListOf<Pair<Int, String>>()
        for ((re, name) in aliasPatterns) {
            for (m in re.findAll(text)) {
                if ((m.range).any { taken[it] }) continue
                m.range.forEach { taken[it] = true }
                out += m.range.first to name
            }
        }
        return out.sortedBy { it.first }
    }

    /** [text] with brand names blanked out, so "Google Pay" does not read as a payment. */
    fun stripBrands(text: String): String {
        val chars = text.toCharArray()
        for ((re, _) in aliasPatterns) for (m in re.findAll(text)) for (i in m.range) chars[i] = ' '
        return String(chars)
    }

    fun normalizeName(raw: String): String? {
        val t = raw.trim().trim('.', ',', '-', ':')
        if (t.length < 2) return null
        mentions(t).firstOrNull()?.let { return it.second }
        return t
    }
}
