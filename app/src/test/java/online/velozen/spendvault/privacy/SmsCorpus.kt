package online.velozen.spendvault.privacy

import kotlin.random.Random

/**
 * Synthetic Indian bank / UPI / card SMS for masking tests. Every message is generated from a
 * realistic template with seeded random values, and records the values it used so tests can
 * check they were masked and restored. No real people, accounts or references.
 */
object SmsCorpus {

    data class Sample(
        val sender: String,
        val body: String,
        val amount: String,
        val accountDigits: String?,
        val names: List<String>,
        val template: Int,
    )

    val NAMES = listOf(
        "Rahul Sharma", "PRIYA PATEL", "Amit Kumar", "Sneha Reddy", "VIKRAM SINGH", "Anjali Gupta",
        "Rohan Mehta", "KAVYA NAIR", "Arjun Iyer", "Pooja Desai", "Suresh Babu", "MEERA JOSHI",
        "Karthik Rao", "Neha Agarwal", "Imran Khan", "Fatima Shaikh", "Gurpreet Kaur", "Deepak Verma",
        "Lakshmi Narayanan", "Sanjay Mishra",
    )

    private val MERCHANTS = listOf(
        "SWIGGY", "ZOMATO LTD", "AMAZON PAY INDIA", "FLIPKART INTERNET", "Reliance Retail", "BIGBASKET",
        "UBER INDIA", "IRCTC", "DMART SUPERMARTS", "HP PETROL PUMP", "Apollo Pharmacy", "NETFLIX.COM",
    )
    private val EMPLOYERS = listOf("ACME TECHNOLOGIES PVT LTD", "INFOSYS LIMITED", "BLUE DART SERVICES LTD")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    const val TEMPLATE_COUNT = 28

    fun generate(perTemplate: Int = 4, seed: Int = 20261210): List<Sample> {
        val rnd = Random(seed)
        return (0 until TEMPLATE_COUNT).flatMap { t -> (0 until perTemplate).map { sample(t, rnd) } }
    }

    private fun digits(rnd: Random, n: Int) = buildString { append(rnd.nextInt(1, 10)); repeat(n - 1) { append(rnd.nextInt(10)) } }

    private fun amount(rnd: Random): String {
        val whole = when (rnd.nextInt(4)) {
            0 -> rnd.nextInt(10, 999)
            1 -> rnd.nextInt(1_000, 9_999)
            2 -> rnd.nextInt(10_000, 99_999)
            else -> rnd.nextInt(100_000, 999_999)
        }
        val paise = rnd.nextInt(100)
        return when (rnd.nextInt(3)) {
            0 -> "$whole"
            1 -> "$whole.${paise.toString().padStart(2, '0')}"
            else -> indian(whole) + ".${paise.toString().padStart(2, '0')}"
        }
    }

    private fun indian(n: Int): String {
        val s = n.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        return "$rest,$last3"
    }

    private fun dd(rnd: Random) = rnd.nextInt(1, 29).toString().padStart(2, '0')
    private fun mm(rnd: Random) = rnd.nextInt(1, 13).toString().padStart(2, '0')
    private fun mon(rnd: Random) = MONTHS[rnd.nextInt(12)]
    private fun time(rnd: Random) = "${rnd.nextInt(0, 24).toString().padStart(2, '0')}:${rnd.nextInt(60).toString().padStart(2, '0')}"
    private fun upiOf(name: String, rnd: Random) =
        name.lowercase().replace(" ", ".") + listOf("@okicici", "@okaxis", "@ybl", "@paytm", "@okhdfcbank")[rnd.nextInt(5)]

    private fun sample(t: Int, rnd: Random): Sample {
        val amt = amount(rnd)
        val bal = amount(rnd)
        val a4 = digits(rnd, 4)
        val a4b = digits(rnd, 4)
        val ref = digits(rnd, 12)
        val name = NAMES[rnd.nextInt(NAMES.size)]
        val name2 = NAMES[rnd.nextInt(NAMES.size)]
        val merchant = MERCHANTS[rnd.nextInt(MERCHANTS.size)]
        val d1 = "${dd(rnd)}/${mm(rnd)}/${rnd.nextInt(23, 27)}"
        val d2 = "${dd(rnd)}-${mon(rnd)}-${rnd.nextInt(23, 27)}"
        val d3 = "${dd(rnd)}-${mm(rnd)}-20${rnd.nextInt(23, 27)}"
        val tm = time(rnd)
        val phone = "9" + digits(rnd, 9)

        fun s(sender: String, body: String, acct: String? = a4, names: List<String> = emptyList()) =
            Sample(sender, body, amt, acct, names, t)

        return when (t) {
            0 -> s("VM-HDFCBK-S", "Sent Rs.$amt From HDFC Bank A/C *$a4 To $name On $d1 Ref $ref Not You? Call 18002586161/SMS BLOCK UPI to 7308080808", names = listOf(name))
            1 -> s("AD-SBIUPI", "Dear UPI user A/C X$a4 debited by $amt on date ${dd(rnd)}${mon(rnd)}${rnd.nextInt(23, 27)} trf to $name Refno $ref. If not u? call 1800111109. -SBI", names = listOf(name))
            2 -> s("JD-ICICIB", "ICICI Bank Acct XX${a4.take(3)} debited for Rs $amt on $d2; $name credited. UPI:$ref. Call 18002662 for dispute. SMS BLOCK ${a4.take(3)} to 9215676766.", acct = a4.take(3), names = listOf(name))
            3 -> s("VK-ICICIT", "INR $amt spent using ICICI Bank Card XX$a4 on $d2 on $merchant. Avl Limit: INR $bal. If not you, call 1800 2662/SMS BLOCK $a4 to 9215676766.")
            4 -> s("AX-AXISBK", "Spent INR $amt\nAxis Bank Card no. XX$a4\n$d3 $tm:${rnd.nextInt(10, 60)} IST\n$merchant\nAvl Limit: INR $bal\nNot you? Call 18001035577")
            5 -> s("BZ-KOTAKB", "Sent Rs.$amt from Kotak Bank AC X$a4 to ${upiOf(name, rnd)} on $d3.UPI Ref $ref. Not you, https://kotak.com/KBANKT/Fraud", names = listOf(name))
            6 -> s("VM-HDFCBK", "Update! INR $amt deposited in HDFC Bank A/c XX$a4 on $d2 for NEFT Cr-HDFC000${digits(rnd, 4)}-$name. Avl bal INR $bal. Cheque deposits in A/C are subject to clearing", names = listOf(name))
            7 -> s("VM-SBIINB", "Your A/c XXXXXXXX$a4 is credited with INR $amt on $d3 by ${EMPLOYERS[rnd.nextInt(EMPLOYERS.size)]} (Salary). Avl Bal INR $bal")
            8 -> s("BP-PNBSMS", "A/c XX$a4 debited INR $amt Dt $d3 $tm:${rnd.nextInt(10, 60)} thru UPI:$ref.Bal INR $bal Not u?Fwd this SMS to 9264092640 to block UPI.-PNB")
            9 -> s("AD-BOBTXN", "Rs.$amt Credited to A/c ...$a4 thru UPI/$ref by ${upiOf(name, rnd)}. Total Bal:Rs.${bal}CR. Avlbl Amt:Rs.$bal($d3 $tm:${rnd.nextInt(10, 60)}) - Bank of Baroda", names = listOf(name))
            10 -> s("VM-PAYTMB", "Paid Rs.$amt to $merchant from Paytm Balance. Updated Balance: Paytm Wallet- Rs $bal. Txn ID ${digits(rnd, 11)}. More details: https://m.paytm.me/x${digits(rnd, 5)}", acct = null)
            11 -> s("AX-AMAZON", "You have paid Rs.$amt to $merchant using Amazon Pay UPI. UPI Ref: $ref.", acct = null)
            12 -> s("AD-GPAYIN", "$name has sent you Rs.$amt via Google Pay to your SBI account XX$a4. UPI Ref No. $ref", names = listOf(name))
            13 -> s("VM-SBIATM", "Rs.$amt withdrawn at ATM SBIN${digits(rnd, 5)} from A/c XX$a4 on ${dd(rnd)}-${mon(rnd)}-20${rnd.nextInt(23, 27)} $tm. Avl Bal: Rs.$bal. Not you? Call 1800 425 3800")
            14 -> s("VM-SBICRD", "Payment of Rs $amt received towards your SBI Card ending $a4 on ${dd(rnd)}/${mm(rnd)}/20${rnd.nextInt(23, 27)}. Total Due: Rs $bal")
            15 -> s("VM-CANBNK", "IMPS: Rs.$amt debited from A/c XX$a4 to $name A/c XX$a4b on $d3. Ref $ref. Avl Bal Rs.$bal -Canara Bank", names = listOf(name))
            16 -> s("VM-HDFCCC", "Refund of Rs.$amt from $merchant has been credited to your HDFC Bank Credit Card ending $a4 on $d3.")
            17 -> s("VM-UNIONB", "Your a/c no. XXXXXXXX$a4 is debited for Rs.$amt on $d3 and credited to a/c no. XXXXXXXX$a4b (UPI Ref no $ref)")
            18 -> s("VM-FEDBNK", "Txn of INR $amt done on Card XX$a4 at $merchant on $d2 $tm. Avl Lmt INR $bal. Call 18004254438 if not done by you - Federal Bank")
            19 -> s("VM-IDFCFB", "Dear $name, Rs $amt paid to ${upiOf(name2, rnd)} on $d3. Ref ${digits(rnd, 10)}. For queries mail care.${digits(rnd, 4)}@idfcbank.com", acct = null, names = listOf(name, name2))
            20 -> s("VM-BAJAJF", "EMI of Rs $amt for Loan A/c ${digits(rnd, 10)} debited on $d3. Thank you. -Bajaj Finance", acct = null)
            21 -> s("VM-YESBNK", "Your card ${digits(rnd, 4)} ${digits(rnd, 4)} ${digits(rnd, 4)} $a4 was used for Rs.$amt at $merchant on $d3.")
            22 -> s("JD-ICICIB", "Acct XX${a4.take(3)} is credited with Rs $amt on $d2 from $name. UPI:$ref-ICICI Bank.", acct = a4.take(3), names = listOf(name))
            23 -> s("VM-KOTAKB", "Your A/c XX$a4 debited with INR $amt on $d3. Info: UPI/P2A/$ref/$name. Avl Bal INR $bal", names = listOf(name))
            24 -> s("VM-INDUSB", "Dear Mr. $name, your account XX$a4 has been credited with Rs.$amt on $d3 at $tm by $name2.", names = listOf(name, name2))
            25 -> s("VM-TSSPDC", "Rs.$amt paid for electricity bill CA No ${digits(rnd, 10)} at H.No ${rnd.nextInt(1, 20)}-${rnd.nextInt(1, 9)}-${rnd.nextInt(10, 99)}, Ameerpet Hyderabad. Ref ${digits(rnd, 4)}ABC${digits(rnd, 3)}", acct = null)
            26 -> s("VM-HDFCBK", "OTP ${digits(rnd, 6)} for txn of Rs $amt at $merchant on card XX$a4. Valid 10 mins. Do not share.")
            else -> s("VM-AIRBNK", "Rs $amt received from $name ($phone) in your Airtel Payments Bank a/c on $d3.", acct = null, names = listOf(name))
        }
    }
}
