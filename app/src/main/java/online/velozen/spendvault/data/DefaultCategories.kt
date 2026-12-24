package online.velozen.spendvault.data

import online.velozen.spendvault.data.db.CategoryEntity

/**
 * Seed categories + keyword rules. Ids are assigned explicitly so rules can reference
 * them deterministically on first run.
 */
object DefaultCategories {

    val categories = listOf(
        CategoryEntity(1, "Food & Dining", "🍽️", 0xFFEF6C50),
        CategoryEntity(2, "Groceries", "🛒", 0xFF66BB6A),
        CategoryEntity(3, "Transport", "🚕", 0xFF42A5F5),
        CategoryEntity(4, "Shopping", "🛍️", 0xFFAB47BC),
        CategoryEntity(5, "Bills & Utilities", "💡", 0xFFFFB300),
        CategoryEntity(6, "Entertainment", "🎬", 0xFFEC407A),
        CategoryEntity(7, "Health", "🩺", 0xFF26C6DA),
        CategoryEntity(8, "Travel", "✈️", 0xFF7E57C2),
        CategoryEntity(9, "Income", "💰", 0xFF2E9E7B),
        CategoryEntity(10, "Transfers", "🔁", 0xFF8D9CA8),
        CategoryEntity(11, "Other", "📦", 0xFF90A4AE),
        CategoryEntity(CARD_PAYMENT_ID, "Card Payment", "💳", 0xFF5C6BC0),
        CategoryEntity(INVESTMENT_ID, "Investments", "📈", 0xFF26A69A),
    )

    /** Category for credit-card bill payments — assigned only when a txn is tagged as a card payment. */
    const val CARD_PAYMENT_ID = 12L

    const val INCOME_ID = 9L

    /** Money moved between the user's own accounts. */
    const val TRANSFERS_ID = 10L

    /** Far above the auto-generated ids of user-created categories, which start right after 12. */
    const val INVESTMENT_ID = 1013L

    /** Lowercase keyword → categoryId. The longest keyword found in the merchant name wins; see [Categorizer]. */
    val rules: List<Pair<String, Long>> = listOf(
        // Food
        "swiggy" to 1, "zomato" to 1, "restaurant" to 1, "cafe" to 1, "pizza" to 1, "dominos" to 1, "domino's" to 1,
        "bundl" to 1, "jubilant" to 1, "barbeque" to 1, "eazydiner" to 1, "kulfi" to 1, "bakery" to 1, "bakers" to 1,
        "biryani" to 1, "starbucks" to 1, "mcdonald" to 1, "kfc" to 1, "burger" to 1, "coffee" to 1, "chai" to 1,
        "tea" to 1, "sweets" to 1, "kitchen" to 1, "dhaba" to 1, "foods" to 1, "dining" to 1, "bar and" to 1,
        "brewery" to 1, "brewing" to 1, "ice cream" to 1, "subway" to 1, "haldiram" to 1, "hatti" to 1, "juice" to 1,
        "canteen" to 1, "bistro" to 1, "eatery" to 1, "theobroma" to 1, "third wave" to 1, "chaayos" to 1,
        // Groceries
        "instamart" to 2, "bigbasket" to 2, "big basket" to 2, "innovative retail" to 2, "blinkit" to 2,
        "blink comme" to 2, "grofers" to 2, "dmart" to 2, "avenue supe" to 2, "avenue e co" to 2, "supermarket" to 2,
        "super market" to 2, "hypermarket" to 2, "hyper market" to 2, "zepto" to 2, "go happy hy" to 2,
        "reliance fresh" to 2, "reliance smart" to 2, "reliance re" to 2, "more retail" to 2, "spencers" to 2,
        "ratnadeep" to 2, "provision" to 2, "kirana" to 2, "vegetable" to 2, "fruits" to 2, "dairy" to 2, "milk" to 2,
        "grocery" to 2, "groceries" to 2, "licious" to 2, "country delight" to 2, "nature's basket" to 2,
        "star bazaar" to 2,
        // Transport
        "uber" to 3, "ola" to 3, "rapido" to 3, "namma yatri" to 3, "metro" to 3, "bmtc" to 3, "fuel" to 3,
        "petrol" to 3, "petr" to 3, "petroleum" to 3, "filling" to 3, "bpcl" to 3, "hpcl" to 3, "iocl" to 3,
        "indian oil" to 3, "indianoil" to 3, "hp pay" to 3, "shell" to 3, "fastag" to 3, "toll" to 3, "parking" to 3,
        "service station" to 3, "blusmart" to 3,
        // Shopping
        "amazon" to 4, "flipkart" to 4, "myntra" to 4, "ajio" to 4, "mall" to 4, "nykaa" to 4, "caratlane" to 4,
        "carat lane" to 4, "asspl" to 4, "westside" to 4, "trent" to 4, "shoppers sto" to 4, "max retail" to 4,
        "fossil" to 4, "raymond" to 4, "lulu" to 4, "hm in" to 4, "h&m" to 4, "zara" to 4, "tanishq" to 4, "dufry" to 4,
        "voucher plat" to 4, "decathlon" to 4, "croma" to 4, "reliance digital" to 4, "vijay sales" to 4, "ikea" to 4,
        "lifestyle" to 4, "pantaloons" to 4, "meesho" to 4, "tatacliq" to 4, "tata cliq" to 4, "firstcry" to 4,
        "lenskart" to 4, "life style" to 4, "infiniti" to 4, "wakefit" to 4, "diamond" to 4, "gold" to 4,
        "sarees" to 4, "uniqlo" to 4, "jewel" to 4, "jewellers" to 4, "titan" to 4, "miniso" to 4, "pepperfry" to 4,
        "bookstore" to 4, "garments" to 4, "textiles" to 4, "fashion" to 4, "footwear" to 4, "bata" to 4,
        // Bills, insurance and subscriptions
        "electricity" to 5, "recharge" to 5, "airtel" to 5, "jio" to 5, "reliance ji" to 5, "vodafone" to 5, "vi" to 5,
        "bsnl" to 5, "act fibernet" to 5, "atria conve" to 5, "broadband" to 5, "gas" to 5, "indane" to 5,
        "bescom" to 5, "tata power" to 5, "billdesk" to 5, "mygate" to 5, "my gate" to 5, "nobroker" to 5,
        "linkedin" to 5, "insurance" to 5, "acko" to 5, "icici lombard" to 5, "icici prudent" to 5, "lic" to 5,
        "policybazaar" to 5, "hdfc life" to 5, "hdfc ergo" to 5, "star health" to 5, "life insurance" to 5, "sbi life" to 5, "cbdt" to 5, "income tax" to 5,
        "nextdoor" to 5, "rent" to 5, "water" to 5,
        "society" to 5, "anthropic" to 5, "claude" to 5, "openai" to 5, "chatgpt" to 5, "cursor" to 5, "github" to 5,
        "wix" to 5, "leetcode" to 5, "google clou" to 5, "google one" to 5, "microsoft" to 5, "adobe" to 5,
        "icloud" to 5, "godaddy" to 5, "aws" to 5, "jetbrains" to 5, "notion" to 5, "canva" to 5, "urban company" to 5,
        // Entertainment
        "netflix" to 6, "spotify" to 6, "hotstar" to 6, "jiohotstar" to 6, "bookmyshow" to 6, "prime" to 6, "pvr" to 6,
        "pvrcin" to 6, "inox" to 6, "playstation" to 6, "sony interactive" to 6, "googleplay" to 6, "google play" to 6,
        "playstore" to 6, "apple media" to 6, "apple services" to 6, "itunes" to 6, "youtube" to 6, "steam" to 6,
        "district" to 6, "sonyliv" to 6, "zee5" to 6, "gaming" to 6, "cinema" to 6, "cinemas" to 6, "movies" to 6,
        "wonderla" to 6, "smaaash" to 6, "nintendo" to 6, "xbox" to 6,
        // Health
        "pharmacy" to 7, "pharma" to 7, "apollo" to 7, "hospital" to 7, "clinic" to 7, "medical" to 7, "medicals" to 7,
        "medicos" to 7, "chemist" to 7, "dental" to 7, "dentist" to 7, "smile" to 7, "diagnostic" to 7,
        "diagnostics" to 7, "lab" to 7, "labs" to 7, "practo" to 7, "1mg" to 7, "pharmeasy" to 7, "netmeds" to 7,
        "cult" to 7, "cure fi" to 7, "cultfit" to 7, "cure.fit" to 7, "fitness" to 7, "gym" to 7, "health" to 7, "wellness" to 7,
        "optical" to 7, "doctor" to 7, "physio" to 7,
        // Travel
        "makemytrip" to 8, "goibibo" to 8, "ibibo" to 8, "cleartrip" to 8, "easemytrip" to 8, "ease my trip" to 8,
        "yatra" to 8, "ixigo" to 8, "indigo" to 8, "interglobe" to 8, "vistara" to 8, "spicejet" to 8, "akasa" to 8,
        "air india" to 8, "wwwairindia" to 8, "airlines" to 8, "airways" to 8, "emirates" to 8, "redbus" to 8, "flixbus" to 8, "flight" to 8, "tata sia" to 8,
        "abhibus" to 8, "irctc" to 8, "railway" to 8, "confirmtkt" to 8, "hotel" to 8, "hotels" to 8, "oyo" to 8,
        "airbnb" to 8, "booking" to 8, "agoda" to 8, "ibis" to 8, "marriott" to 8, "resort" to 8, "resorts" to 8,
        "lounge" to 8, "airport" to 8, "expedia" to 8, "trivago" to 8, "zoomcar" to 8, "visa fee" to 8,
        // Income
        "salary" to 9, "interest" to 9, "dividend" to 9,
    )
}
