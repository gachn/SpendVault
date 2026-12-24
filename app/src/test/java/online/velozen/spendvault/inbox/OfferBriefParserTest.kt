package online.velozen.spendvault.inbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.system.measureTimeMillis

class OfferBriefParserTest {
    /** A Sunday. */
    private val today = LocalDate.of(2026, 12, 20)

    private fun parse(body: String, on: LocalDate = today) = OfferBriefParser.parse(body, on)

    /** Headline and supporting line. */
    private fun card(body: String) = parse(body).let { it.headline to it.detail }

    // ---- Corpus templates ----

    @Test fun corpus_percentOff() {
        assertEquals("Flat 40% off" to "On winter wear", card("Flat 40% OFF on winter wear! Shop now at https://myntr.in/s8Kd2 T&C apply."))
        assertEquals("Up to 60% off" to "On electronics", card("The Big Weekend Sale is LIVE! Up to 60% off on electronics. https://amzn.in/d/2xYz"))
        assertEquals("Flat 25% off" to "On all sarees", card("Visit our new store at MG Road. Flat 25% off on all sarees this weekend only!"))
        val sneakers = parse("Hurry! Flat 70% off on sneakers ends tonight. Shop now www.ajio.com/sale")
        assertEquals("Flat 70% off" to "On sneakers", sneakers.headline to sneakers.detail)
        assertEquals(70, sneakers.percent)
        assertEquals(today, sneakers.expiresOn)
    }

    @Test fun corpus_percentOffPlusCashback() {
        assertEquals(
            "Up to 50% off" to "Extra 10% cashback on cards",
            card("Mega Sale: Up to 50% off + extra 10% cashback on cards. T&C apply."),
        )
    }

    @Test fun corpus_amountOffWithCodeAndMinimum() {
        val b = parse("Exclusive deal for you: use code FEST60 for Rs 500 off on orders above Rs 1999.")
        assertEquals(OfferKind.DISCOUNT, b.kind)
        assertEquals("₹500 off" to "On orders above ₹1,999", b.headline to b.detail)
        assertEquals("FEST60", b.code)
        assertEquals(50_000L, b.amountMinor)
        assertEquals(199_900L, b.minOrderMinor)
        assertNull(b.percent)
    }

    @Test fun corpus_cashback() {
        val b = parse("Get Rs 100 cashback on your first UPI payment of Rs 500 or more. Pay now.")
        assertEquals(OfferKind.CASHBACK, b.kind)
        assertEquals("₹100 cashback" to "On your first UPI payment of ₹500+", b.headline to b.detail)
    }

    @Test fun corpus_buyGet() {
        val b = parse("Buy 1 Get 1 FREE on all eyeglasses this weekend. Book a free eye test today!")
        assertEquals("Buy 1 get 1 free" to "On all eyeglasses", b.headline to b.detail)
        assertEquals(
            "Buy 2 get 1 free" to "At Fresh Bites Cafe",
            card("Grand opening offer: buy 2 get 1 free at Fresh Bites Cafe. Limited period deal, hurry!"),
        )
    }

    @Test fun corpus_codeOnly_doesNotGuessThePercentage() {
        val b = parse("Your exclusive coupon code SAVE60 is waiting. Use it before midnight!")
        assertEquals(OfferBrief(OfferKind.COUPON, "Coupon for you", code = "SAVE60", expiresOn = today), b)
    }

    @Test fun corpus_loan_isNotADiscount() {
        val b = parse("Pre-approved Personal Loan of Rs 5,00,000 for you at 10.5% p.a. Apply now: https://amzn.in/d/2xYz")
        assertEquals(OfferKind.LOAN, b.kind)
        assertEquals("Pre-approved personal loan · ₹5,00,000" to "At 10.5% p.a.", b.headline to b.detail)
        assertNull(b.percent)
    }

    @Test fun corpus_withoutANumber_fallsBackToTheFirstUsefulSentence() {
        assertEquals("2 free desserts", parse("Missed us? Your favourite dishes are waiting. Order now and get 2 free desserts.").headline)
        assertEquals(
            "Upgrade to unlimited 5G plans starting at ₹299",
            parse("Upgrade to unlimited 5G plans starting at Rs 299. Recharge now via the app.").headline,
        )
        assertEquals("New arrivals just dropped", parse("New arrivals just dropped. Grab yours before they're gone: https://flpkrt.co/Xs91").headline)
        assertEquals(
            "Festive bonanza! Lowest prices of the year on headphones",
            parse("Festive bonanza! Lowest prices of the year on headphones. Limited stock, shop now.").headline,
        )
    }

    @Test fun corpus_everyOfferFitsACard() {
        InboxCorpus.samples.filter { it.expected == InboxCategory.OFFER }.forEach { s ->
            val b = parse(s.body)
            assertTrue(s.body, b.headline.length in 5..65)
            assertTrue(s.body, (b.detail?.length ?: 0) <= 80)
            assertFalse(s.body, b.headline.contains("http") || b.headline.contains("T&C"))
        }
    }

    // ---- Discounts ----

    @Test fun capAndMinimum() {
        val b = parse("Flat 50% off upto Rs.100 on your first order above Rs.199/-. Code: TRYNEW")
        assertEquals("Flat 50% off · up to ₹100" to "On your first order above ₹199", b.headline to b.detail)
        assertEquals(10_000L, b.capMinor)
        assertEquals(19_900L, b.minOrderMinor)
        assertEquals("TRYNEW", b.code)
        assertEquals(
            "20% off · up to ₹150" to "Min. order ₹499",
            card("Get 20% discount. Max discount Rs 150. Min order value Rs 499."),
        )
        assertEquals("10% cashback · up to ₹50", parse("Get 10% cashback up to ₹50 on recharge").headline)
    }

    @Test fun severalAmounts_keepTheirRoles() {
        val b = parse("Save Rs 1,500 on orders above Rs 9,999 at Croma. Plans from Rs 299. Delivery Rs 49.")
        assertEquals("₹1,500 off" to "On orders above ₹9,999", b.headline to b.detail)
        assertEquals(150_000L, b.amountMinor)
        assertEquals("20% off + up to ₹100 cashback", parse("20% off + up to Rs 100 cashback. Shop today").headline)
        assertEquals("40–60% off" to "On footwear", card("40-60% off on footwear"))
    }

    @Test fun orderLimit_isNotACap() {
        val b = parse("Flat 50% off on orders up to Rs 500")
        assertEquals("Flat 50% off", b.headline)
        assertNull(b.capMinor)
    }

    @Test fun conditionalDiscount_keepsItsCondition() {
        assertEquals("50% off" to "When you buy 2", card("Buy 2 get 50% off. Today only"))
        // Wording this in a few words would promise too much: quote the message instead.
        assertEquals("Buy 2 get 1 at 50% off on all shoes", parse("Buy 2 get 1 at 50% off on all shoes. Hurry").headline)
    }

    @Test fun numbersThatAreNotDiscounts() {
        listOf(
            "Earn 7.5% p.a. interest on your savings with us today",
            "Join 5000 happy customers at our store in Pune",
            "Our helpline 1800 123 4567 is now open 24x7 for you",
            "Get iPhone starting Rs 49,900 at your nearest store",
        ).forEach {
            val b = parse(it)
            assertEquals(it, OfferKind.OTHER, b.kind)
            assertNull(it, b.percent ?: b.amountMinor)
            assertNull(it, b.code)
        }
    }

    @Test fun amounts_areReadInIndianUnits() {
        assertEquals("Personal loan offer · ₹5,00,000" to "From 11% p.a.", card("Rs 5 lakh personal loan for you. Rates from 11% p.a."))
        assertEquals("₹5,00,000", OfferBriefParser.rupees(5_00_000_00))
        assertEquals("₹1,23,45,678.50", OfferBriefParser.rupees(1_23_45_678_50))
        assertEquals("₹99", OfferBriefParser.rupees(99_00))
    }

    // ---- Loans and cards ----

    @Test fun lending_winsOverAnyDiscountInTheSameText() {
        val b = parse("Instant loan up to Rs.2,00,000! 50% off on processing fee. Apply now")
        assertEquals(OfferKind.LOAN, b.kind)
        assertEquals("Instant loan offer · up to ₹2,00,000", b.headline)
        assertNull(b.percent)
        val card = parse("Your lifetime free HDFC Credit Card is pre-approved. Get Rs 500 cashback on approval.")
        assertEquals(OfferKind.CREDIT_CARD, card.kind)
        assertEquals("Lifetime free credit card", card.headline)
        assertNull(card.amountMinor)
    }

    @Test fun discountPaidByCard_isADiscount() {
        assertEquals("10% off" to "On HDFC Credit Cards", card("Get 10% instant discount on HDFC Credit Cards. Shop now"))
    }

    // ---- Coupon codes ----

    @Test fun codes() {
        assertEquals("WELCOME50", parse("Use WELCOME50 at checkout for 50% off").code)
        assertEquals("diwali25", parse("Flat 25% off. Coupon code: diwali25").code)
        assertEquals("SAVE-50", parse("Apply code \"SAVE-50\" now").code)
        assertEquals("FIRST", parse("Use code FIRST to get Rs 100 off").code)
    }

    @Test fun wordsAndNumbersThatAreNotCodes() {
        listOf(
            "USE CODE BELOW TO GET 50% OFF",
            "NO CODE NEEDED. FLAT 50% OFF",
            "Coupon expires today. Flat 20% off",
            "PROMO SALE IS LIVE",
            "Use your coupon now and get 10% off",
            "Call 9876543210 with code 482913 to claim",
            "Use code 482913. It is your OTP for login",
            "Your OTP code AB12CD is valid for 10 min",
            "Offer on A/c code XX4821",
            "Use code SAVE-NOW today",
            "Coupon 24th Dec onwards",
        ).forEach { assertNull(it, parse(it).code) }
    }

    @Test fun cutOffCode_isNotShown() {
        val b = parse("Deal ".repeat(238) + "code SAVE50EXTRA")
        assertNull(b.code)
    }

    // ---- Fallback ----

    @Test fun fallback_dropsGreetingLinksOptOutAndSignature() {
        assertEquals(
            "Your wishlist is back in stock",
            parse("Dear Customer, your wishlist is back in stock - Myntra\nTo opt out SMS STOP to 56161").headline,
        )
        assertEquals("Explore our winter collection", parse("Hi Asha! Explore our winter collection at bit.ly/3kYx. T&C apply").headline)
        assertEquals("New offer", parse("https://myntr.in/s8Kd2").headline)
        assertEquals("New offer", parse("").headline)
    }

    @Test fun fallback_isShortened() {
        val b = parse("We have put together a very special selection of products from all over the country just for our members")
        assertEquals("We have put together a very special selection of products from…", b.headline)
    }

    @Test fun veryLongInput_staysFast() {
        val bodies = listOf(
            "a".repeat(200_000),
            "up to ".repeat(30_000),
            "buy 1 get ".repeat(20_000),
            "₹1,11,11,11".repeat(20_000),
            "valid till min order of ".repeat(10_000),
            "loan of credit card ".repeat(10_000),
            " ".repeat(200_000) + "50% off",
            "a.b-c.".repeat(40_000),
        )
        bodies.forEach { parse(it) } // Warm up.
        val ms = measureTimeMillis { bodies.forEach { parse(it) } }
        assertTrue("took $ms ms", ms < 2_000)
    }

    // ---- Expiry ----

    private fun expiry(text: String, on: LocalDate = today) = parse("Flat 20% off. $text", on).expiresOn

    @Test fun expiry_dateFormats() {
        val dec24 = LocalDate.of(2026, 12, 24)
        listOf(
            "Valid till 24 Dec", "Valid till 24th December 2026.", "Offer ends on 24-Dec-26", "Expires 24/12/2026", "Ends 24.12.26",
            "Valid until Dec 24, 2026", "Valid till 2026-12-24", "Last date: 24/12", "Offer valid from 20 Dec to 24 Dec",
            "Valid 20-24 Dec", "Sale ends Thursday", "Expires in 4 days",
        ).forEach { assertEquals(it, dec24, expiry(it)) }
    }

    @Test fun expiry_relativeWords() {
        assertEquals(today, expiry("Ends tonight!"))
        assertEquals(today, expiry("Today only."))
        assertEquals(today.plusDays(1), expiry("Offer ends tomorrow"))
        assertEquals(LocalDate.of(2026, 12, 27), expiry("This weekend only", on = LocalDate.of(2026, 12, 24)))
        assertEquals(LocalDate.of(2026, 12, 23), expiry("Order before 24 Dec"))
    }

    @Test fun expiry_withoutYear_aroundNewYear() {
        assertEquals(LocalDate.of(2027, 1, 5), expiry("Valid till 5 Jan", on = LocalDate.of(2026, 12, 28)))
        assertEquals(LocalDate.of(2026, 12, 31), expiry("Valid till 31 Dec", on = LocalDate.of(2027, 1, 2)))
        assertEquals(LocalDate.of(2027, 12, 31), expiry("Valid till 31 Dec", on = LocalDate.of(2027, 1, 20)))
    }

    @Test fun expiry_notFound() {
        listOf(
            "Sale starts 24 Dec", "Valid from 24 Dec", "Valid on orders above Rs 24", "Valid till 31 Feb", "Call before noon",
            "Your plan expires on 24 Dec. Recharge now", "Shop by category",
        ).forEach { assertNull(it, expiry(it)) }
    }
}
