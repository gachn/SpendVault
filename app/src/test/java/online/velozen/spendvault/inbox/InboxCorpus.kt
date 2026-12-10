package online.velozen.spendvault.inbox

/**
 * Labelled synthetic SMS corpus for [InboxClassifier]. Every name, number, account mask,
 * VPA and URL is invented; nothing is copied from a real inbox.
 *
 * Each template is expanded into a few variants with rotating senders and filler values
 * so the same wording is tested against different operator prefixes, DLT suffixes,
 * amounts and codes.
 */
object InboxCorpus {

    data class Sample(
        val expected: InboxCategory,
        val sender: String,
        val body: String,
        val isContact: Boolean = false,
    ) {
        override fun toString(): String = "$expected <- $sender${if (isContact) " (contact)" else ""}: ${body.take(60)}"
    }

    private val amounts = listOf("1,250.00", "499", "12,000", "86.50", "3,999", "250", "15,750.75", "720", "2,100", "64,000")
    private val amounts2 = listOf("45,210.33", "1,02,334.00", "8,760.12", "560.00", "23,415.90", "3,10,000.00", "9,999.99")
    private val accts = listOf("4821", "0937", "7710", "3356", "9012", "6648", "1179", "5503")
    private val dates = listOf("10-12-26", "03Dec26", "28/11/2026", "15-Jan-27", "07.12.2026", "21 Nov", "02-12-2026")
    private val refs = listOf("634512098871", "735100294612", "502233871190", "819944210037", "611208734455")
    private val codes6 = listOf("482913", "570264", "913057", "208741", "665190", "341882", "790315", "126458")
    private val codes4 = listOf("4821", "7395", "1064", "8852", "3317", "5940")
    private val names = listOf("RAHUL SHARMA", "Priya Nair", "ANKIT VERMA", "Meera Iyer", "SUNIL K", "Fatima Shaikh", "Arjun Rao")
    private val merchants = listOf("SWIGGY", "AMAZON PAY", "BIGBASKET", "UBER INDIA", "ZOMATO", "IRCTC", "DMART", "PVR CINEMAS")
    private val vpas = listOf("rahul.s@okaxis", "priya99@ybl", "shop.kirana@paytm", "ankit.v@oksbi", "meera.i@ibl")
    private val banks = listOf("HDFC Bank", "ICICI Bank", "SBI", "Axis Bank", "Kotak Bank", "IDFC FIRST Bank")
    private val apps = listOf("Swiggy", "Flipkart", "Zerodha", "PhonePe", "Myntra", "Ola", "Instagram", "Paytm")
    private val pcts = listOf("40", "60", "25", "70", "50", "80")
    private val phones = listOf("9876501234", "8123409876", "7012345698", "9988012345", "6201987345")
    private val promoUrls = listOf("https://myntr.in/s8Kd2", "https://amzn.in/d/2xYz", "www.ajio.com/sale", "https://flpkrt.co/Xs91")
    private val scamUrls = listOf("http://bit.ly/3kYcUpd", "https://kyc-update-now.xyz/sbi", "http://tinyurl.com/claim-prize", "http://103.21.58.9/verify")

    private fun fill(template: String, n: Int): String = template
        .replace("{amt}", amounts[n % amounts.size])
        .replace("{amt2}", amounts2[n % amounts2.size])
        .replace("{acct}", accts[n % accts.size])
        .replace("{date}", dates[n % dates.size])
        .replace("{ref}", refs[n % refs.size])
        .replace("{code}", codes6[n % codes6.size])
        .replace("{code4}", codes4[n % codes4.size])
        .replace("{name}", names[n % names.size])
        .replace("{merchant}", merchants[n % merchants.size])
        .replace("{vpa}", vpas[n % vpas.size])
        .replace("{bank}", banks[n % banks.size])
        .replace("{app}", apps[n % apps.size])
        .replace("{pct}", pcts[n % pcts.size])
        .replace("{phone}", phones[n % phones.size])
        .replace("{purl}", promoUrls[n % promoUrls.size])
        .replace("{surl}", scamUrls[n % scamUrls.size])

    private fun gen(
        label: InboxCategory,
        senders: List<String>,
        templates: List<String>,
        variants: Int,
        contact: Boolean = false,
    ): List<Sample> = templates.flatMapIndexed { i, t ->
        (0 until variants).map { j ->
            val n = i * 7 + j * 3 + label.ordinal
            Sample(label, senders[(i + j * 3) % senders.size], fill(t, n), contact)
        }
    }

    // ------------------------------------------------------------------ senders
    private val bankSenders = listOf(
        "VM-HDFCBK", "AX-ICICIB-T", "JD-SBIINB", "VK-AXISBK-S", "BZ-KOTAKB", "AD-IDFCFB-T",
        "JM-SBIINB-S", "VD-HDFCBK-T", "TX-PNBSMS", "CP-CANBNK-T", "BP-YESBNK",
    )
    private val walletSenders = listOf("VM-PAYTMB", "AX-PHONEP-T", "JD-AMAZPAY", "VK-MOBIKWK", "AD-CREDCLUB-S")
    private val otpSenders = listOf(
        "AX-SWIGGY", "VM-FLPKRT-T", "JD-ZERODH", "BZ-MYNTRA-S", "VK-OLACAB", "AD-INSTAG", "TM-NOBRKR-T",
        "Google", "57575", "JK-PAYTMB", "VM-HDFCBK-T", "AX-ICICIB",
    )
    private val promoSendersP = listOf(
        "AX-AMAZON-P", "VM-MYNTRA-P", "JD-FLPKRT-P", "BZ-AJIOIN-P", "VK-SWIGGY-P", "AD-DOMINO-P",
        "TM-JIOMRT-P", "CP-HDFCBK-P", "BP-NYKAA-P",
    )
    private val promoSendersOld = listOf("AD-MYNTRA", "BW-LENSKT", "VM-BOATLF", "TD-DECATH", "JX-BIGBZR", "AX-MAMAER")
    private val serviceSenders = listOf(
        "AX-AMAZON-S", "VM-FLPKRT-S", "JD-JIOINF-S", "BZ-AIRTEL", "VK-IRCTCI-S", "AD-BESCOM-S",
        "TM-INDANE", "CP-DELHVY-S", "VM-BLUDRT", "AX-INDIGO-T", "JD-LICIND-S", "BZ-TATAPW",
    )
    private val govSenders = listOf("VM-UIDAI-G", "AX-EPFOHO-G", "JD-ITDEPT-G", "VK-MYGOVT-G", "BZ-COWIN-G", "AD-PARIVA-G")
    private val scamSenders = listOf(
        "+919812345670", "8299013475", "7400912368", "+91 93210 44871", "6377120984", "9001276543",
        "AB-KYCUPD", "VX-SBIKYC", "+447700900321",
    )
    private val personalSenders = listOf(
        "+919876543210", "9812004455", "+91 98450 12399", "07045123987", "8800112233", "+917358901234",
        "9123456780", "+14155550123",
    )

    // ------------------------------------------------------------------ TRANSACTION
    private val txn = gen(
        InboxCategory.TRANSACTION, bankSenders,
        listOf(
            "Rs.{amt} debited from A/c XX{acct} on {date} to VPA {vpa}. UPI Ref {ref}. Not you? Call 18002586161 to block. -{bank}",
            "INR {amt} spent on {bank} Credit Card XX{acct} at {merchant} on {date}. Avl Lmt: INR {amt2}. Not you? SMS BLOCK {acct} to 5676791",
            "Your A/c XX{acct} is credited with Rs {amt} on {date} by NEFT from {name}. Avl Bal Rs {amt2}",
            "Rs {amt} withdrawn at ATM using card XX{acct} on {date}. Avl bal: Rs {amt2}. Never share your card PIN or OTP with anyone.",
            "Dear Customer, Rs.{amt} has been credited to your account XX{acct} towards SALARY on {date}. -{bank}",
            "Sent Rs.{amt} from {bank} A/C *{acct} To {name} On {date} Ref {ref}. Not You? Call 18002586161",
            "Update! INR {amt} debited from A/c no. XX{acct} on {date} for IMPS to {name}. Avl Bal INR {amt2}.",
            "Payment of Rs {amt} received towards your {bank} Credit Card XX{acct} on {date}. Thank you.",
            "Refund of Rs {amt} from {merchant} has been credited to your card XX{acct} on {date}.",
            "Avl bal in A/c XX{acct} is INR {amt2} as on {date}. Never share OTP/PIN with anyone. -{bank}",
            "Transaction of INR {amt} declined on card XX{acct} at {merchant} due to incorrect PIN.",
            "Acct XX{acct} debited for Rs {amt} on {date}; {name} credited. UPI:{ref}. Call 18001080 if not done by you.",
            "Your EMI of Rs {amt} for loan a/c XX{acct} has been debited on {date}. Thank you for banking with us.",
        ),
        variants = 4,
    ) + gen(
        InboxCategory.TRANSACTION, walletSenders,
        listOf(
            "You have received Rs {amt} from {name} via UPI in your wallet. Ref {ref}",
            "Paid Rs.{amt} to {merchant} from wallet. Updated balance Rs {amt2}. Txn ID {ref}",
            "Rs {amt} cashback has been credited to your wallet for txn {ref}.",
            "Money sent! Rs {amt} transferred to {vpa} from your bank a/c XX{acct}. UPI Ref No {ref}",
        ),
        variants = 3,
    ) + gen(
        InboxCategory.TRANSACTION, listOf("VM-CAMSPL", "AX-KFINTK-T", "JD-ZERODH"),
        listOf(
            "SIP Purchase of Rs.{amt} in Axis Bluechip Fund Folio 9812345 processed at NAV 54.21 on {date}.",
            "Your redemption of Rs {amt} has been credited to bank a/c XX{acct} on {date}.",
        ),
        variants = 2,
    )

    // ------------------------------------------------------------------ OTP
    private val otp = gen(
        InboxCategory.OTP, otpSenders,
        listOf(
            "{code} is your OTP to login to {app}. Valid for 10 minutes. Do not share it with anyone.",
            "Your verification code is {code}. It expires in 5 mins.",
            "Use OTP {code} to verify your mobile number on {app}. Never share this code.",
            "OTP for txn of Rs {amt} at {merchant} on your card XX{acct} is {code}. Valid 3 mins. Do not share OTP with anyone. -{bank}",
            "<#> {code} is your {app} verification code. Do not share. aB3dEf9GhIk",
            "G-{code} is your Google verification code.",
            "Dear user, {code4} is the one time password for your {app} account. Valid till 10 mins.",
            "Your {app} code is {code4}. Don't share it with anyone, including our staff.",
            "{code} is your one-time password to reset your password. If you didn't request this, ignore.",
            "Enter {code} to confirm your sign in. This login code expires in 10 minutes.",
            "Your delivery OTP is {code4}. Share it with the delivery partner only after receiving the order.",
            "Never share your OTP. OTP for adding beneficiary {name} is {code}. -{bank}",
        ),
        variants = 4,
    ) + gen(
        InboxCategory.OTP, listOf("VM-UIDAI-G", "AX-EPFOHO-G", "9876012345"),
        listOf(
            "{code} is the OTP for Aadhaar authentication. Valid for 10 mins. -UIDAI",
            "OTP to verify your request is {code}. Do not share with anyone.",
        ),
        variants = 2,
    ) + listOf(
        Sample(InboxCategory.OTP, "+919900112233", "My OTP for the cab login is 482913, can you enter it on your phone?", isContact = true),
    )

    // ------------------------------------------------------------------ OFFER
    private val offer = gen(
        InboxCategory.OFFER, promoSendersP,
        listOf(
            "Flat {pct}% OFF on winter wear! Shop now at {purl} T&C apply.",
            "Your exclusive coupon code SAVE{pct} is waiting. Use it before midnight!",
            "Get Rs 100 cashback on your first UPI payment of Rs 500 or more. Pay now.",
            "Pre-approved Personal Loan of Rs 5,00,000 for you at 10.5% p.a. Apply now: {purl}",
            "The Big Weekend Sale is LIVE! Up to {pct}% off on electronics. {purl}",
            "Missed us? Your favourite dishes are waiting. Order now and get 2 free desserts.",
            "Upgrade to unlimited 5G plans starting at Rs 299. Recharge now via the app.",
            "New arrivals just dropped. Grab yours before they're gone: {purl}",
        ),
        variants = 4,
    ) + gen(
        InboxCategory.OFFER, promoSendersOld,
        listOf(
            "Hurry! Flat {pct}% off on sneakers ends tonight. Shop now {purl}",
            "Buy 1 Get 1 FREE on all eyeglasses this weekend. Book a free eye test today!",
            "Mega Sale: Up to {pct}% off + extra 10% cashback on cards. T&C apply.",
            "Exclusive deal for you: use code FEST{pct} for Rs 500 off on orders above Rs 1999.",
            "Festive bonanza! Lowest prices of the year on headphones. Limited stock, shop now.",
        ),
        variants = 3,
    ) + gen(
        InboxCategory.OFFER, listOf("9845012345", "+918800765432"),
        listOf(
            "Visit our new store at MG Road. Flat {pct}% off on all sarees this weekend only!",
            "Grand opening offer: buy 2 get 1 free at Fresh Bites Cafe. Limited period deal, hurry!",
        ),
        variants = 2,
    )

    // ------------------------------------------------------------------ BILL_UPDATE
    private val billUpdate = gen(
        InboxCategory.BILL_UPDATE, bankSenders,
        listOf(
            "Statement for {bank} Credit Card XX{acct}: Total Amt Due Rs {amt2}, Min Amt Due Rs {amt}. Pay by {date} to avoid late fee.",
            "Your cheque book request for A/c XX{acct} has been dispatched. Track with ref {ref}.",
            "Rs {amt} will be debited from your A/c XX{acct} on {date} towards your Netflix autopay mandate.",
            "Reminder: EMI of Rs {amt} for loan XX{acct} is due on {date}. Please maintain sufficient balance.",
        ),
        variants = 3,
    ) + gen(
        InboxCategory.BILL_UPDATE, serviceSenders,
        listOf(
            "Your order #{ref} for boAt Airdopes has been shipped and will be delivered by {date}.",
            "Delivered: Your package with tracking ID {ref} was delivered today. Rate your experience.",
            "Your electricity bill for consumer no 1234567 for Rs {amt} is due on {date}. Pay online to avoid disconnection charges.",
            "Your Jio plan expires on {date}. Recharge to continue enjoying uninterrupted services.",
            "PNR 4521873390: Train 12627 on {date}, coach B2 berth 34. Booking confirmed. Happy journey!",
            "90% of your daily data quota has been used. Data speed will reduce after 1.5GB.",
            "Your LPG cylinder booking no {ref} is confirmed. Delivery expected within 2 days.",
            "Your complaint {ref} regarding slow internet has been resolved. Thank you for your patience.",
            "Web check-in is open for flight 6E 2134 on {date}. Boarding gate closes 25 min before departure.",
            "Your policy 7712345 premium of Rs {amt} is due on {date}. Renew now to stay protected.",
            "Your appointment with Dr. Kumar is scheduled for {date} at 4:30 PM.",
            "Out for delivery: Your parcel will arrive today between 2 PM and 6 PM.",
        ),
        variants = 4,
    ) + gen(
        InboxCategory.BILL_UPDATE, govSenders,
        listOf(
            "Your Aadhaar has been successfully updated. Download e-Aadhaar from the official portal.",
            "Your PF claim has been settled. Amount will reach your bank account in 3 working days.",
            "Income tax return for AY 2026-27 has been processed. Refund status will be updated soon.",
            "Your vehicle registration certificate has been issued. Check status on the Parivahan portal.",
        ),
        variants = 3,
    ) + gen(
        InboxCategory.BILL_UPDATE, listOf("121", "199", "51234", "57575"),
        listOf(
            "Your current balance is Rs 23.50. Validity till {date}. Dial *121# for offers.",
            "Your number is now registered for DND full block. Changes take effect in 7 days.",
        ),
        variants = 2,
    )

    // ------------------------------------------------------------------ SPAM
    private val spam = gen(
        InboxCategory.SPAM, scamSenders,
        listOf(
            "Congratulations! You have won Rs 25,00,000 in KBC lucky draw. Call {phone} to claim your prize money.",
            "Dear customer your SBI account will be blocked today. Update your PAN/KYC immediately: {surl}",
            "Instant loan approved Rs 50,000 without CIBIL check. Get money in 5 minutes: {surl}",
            "Earn Rs 5000 daily from home! Part time job, just like YouTube videos. WhatsApp {phone}",
            "Dear consumer your electricity power will be disconnected tonight at 9:30 PM as previous bill was not updated. Call officer {phone}",
            "Your parcel is on hold at customs due to unpaid duty. Pay Rs 49 now at {surl} to release it.",
            "Your KYC has expired. Your account is suspended. Click {surl} to reactivate within 24 hours.",
            "You've won an iPhone 17 in our anniversary lucky draw! Claim your prize: {surl}",
        ),
        variants = 4,
    ) + gen(
        InboxCategory.SPAM, listOf("+919123400876", "7766554433", "+918765012399"),
        listOf(
            "URGENT: Your SIM card will be deactivated within 24 hours. Complete e-KYC now at {surl}",
            "Rs 15,000 has been credited to your account as reward. Click {surl} to claim before it expires.",
            "Telegram task job: earn Rs 3000 per day reviewing hotels. Contact {phone}",
            "Low CIBIL? No problem! Easy personal loan up to Rs 2 lakh, no documents. Apply {surl}",
        ),
        variants = 3,
    )

    // ------------------------------------------------------------------ PERSONAL
    private val personal = gen(
        InboxCategory.PERSONAL, personalSenders,
        listOf(
            "Hey, are you coming for dinner tonight?",
            "Call me when you're free, need to discuss the trip plan.",
            "Happy birthday! Have a great year ahead 🎉",
            "Reached home safely. Will message tomorrow.",
            "Can you send me Rs 500 for the cab? Will return on Monday.",
            "I paid Rs 1,200 for the movie tickets, your share is 400.",
            "Check this out https://youtu.be/dQw4w9WgXcQ haha",
            "Meeting moved to 4:30. Room 302 on the 3rd floor.",
            "Mom says pick up milk and bread on the way back",
            "Running 10 mins late, traffic near Silk Board",
            "Sent you the PDF on mail, please review by evening.",
            "Did you get the OTP thing sorted with the bank?",
        ),
        variants = 3,
    ) + gen(
        InboxCategory.PERSONAL, personalSenders,
        listOf(
            "Bro I won the office cricket match today!!",
            "The gate code for the building is 4521, come up to 7th floor.",
            "Flat 302 rent is due on the 5th, please transfer before that.",
            "Urgent - call me back asap",
            "Sale at the mall this weekend, want to go?",
            "Pay me back Rs 2000 when you can, no hurry",
        ),
        variants = 3,
        contact = true,
    )

    val samples: List<Sample> = txn + otp + offer + billUpdate + spam + personal

    /** Blind held-out set: `src/test/resources/inbox/heldout.tsv` (label, sender, isContact, body). */
    fun heldOut(): List<Sample> {
        val stream = InboxCorpus::class.java.classLoader!!.getResourceAsStream("inbox/heldout.tsv")
            ?: return emptyList()
        return stream.bufferedReader(Charsets.UTF_8).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val f = line.split('\t', limit = 4)
                Sample(InboxCategory.valueOf(f[0].trim()), f[1].trim(), f[3].trim(), f[2].trim().toBoolean())
            }
    }
}
